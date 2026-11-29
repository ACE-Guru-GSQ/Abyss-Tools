package com.abyss.tools.install

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import android.os.Parcelable
import com.abyss.tools.core.update.ApkInstallGateway
import com.abyss.tools.core.update.InstallExpectation
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 真实 APK 安装网关（PackageInstaller session 提交 + 结果广播等待）。
 *
 * 信任链（fail-closed 纪律，v0.6.0 起收紧）：
 *  1. 包信息可读 —— 无法解析的 APK 直接拒绝；
 *  2. 签名信息可读且非空 —— 空 / 不可读的签名集一律 SecurityException
 *     （不再放行，评审 #5：空数组门禁属 fail-open）；API 28+ 用
 *     GET_SIGNING_CERTIFICATES + SigningInfo（GET_SIGNATURES 弃用，
 *     多签名 / 密钥轮换场景会漏判），26/27 降级老常量；
 *  3. 宿主自更新（包名 = 本包）额外硬校验发布者指纹 —— 待装签名
 *     必须命中 [PublisherSignatures.PINNED_SHA256]；
 *  4. 同签名门禁 —— 目标包已在设备上时，待装签名集与在装版本一致
 *     （任一侧不可读 → 拒绝，绝不降级放行）；
 *  5. 会话写盘 → commit（PendingIntent 广播回报）→ 等待最终结果；
 *     STATUS_PENDING_USER_ACTION 时自动转发系统确认页（未知来源安装的
 *     用户授权），并继续等待确认后的最终广播；
 *  6. 超时（120s）视作失败，会话 abandon。
 *
 * 本方法为阻塞调用 —— 调用方必须 withContext(Dispatchers.IO)。
 * targetSdk=28：registerReceiver 的 RECEIVER_* 导出标志仅对 targetSdk≥34
 * 的应用强制；但 Android 13+（含 15/16）上显式声明 RECEIVER_NOT_EXPORTED
 * 可消除安全审计告警并前向兼容（本广播只收本应用 PendingIntent 的
 * 定向回调，NOT_EXPORTED 即最小暴露面）。
 */
class PackageInstallerApkGateway(private val context: Context) : ApkInstallGateway {

    override fun install(apk: File): Result<Unit> = runGatesAndInstall(apk, null)

    /**
     * v0.7.8：新增期望门禁（门禁 0）—— 自更新传通道清单 versionCode，
     * 与 APK 实际 versionCode 严格相等才放行；再核对不降级（待装版本
     * 不得低于在装版本）。清单与资产漂移（镜像错位 / 通道未滚动 /
     * 指错版本）在进入系统安装器之前就地拦截。
     */
    override fun install(apk: File, expectation: InstallExpectation): Result<Unit> =
        runGatesAndInstall(apk, expectation)

    /** 门禁与会话提交的共同实现（expectation 可空：单参重载 = 无门禁）。 */
    private fun runGatesAndInstall(apk: File, expectation: InstallExpectation?): Result<Unit> = runCatching {
        if (!apk.exists() || apk.length() == 0L) {
            throw IOException("安装包不存在或为空：${apk.absolutePath}")
        }

        val pm = context.packageManager

        val archive: PackageInfo = pm.getPackageArchiveInfo(apk.path, signatureFlags())
            ?: throw IOException("无法读取 APK 包信息（文件损坏或非有效安装包）：${apk.name}")

        val packageName = archive.packageName
            ?: throw IOException("APK 缺少包名：${apk.name}")

        val archiveVersionCode = versionCodeOf(archive)

        // ── 门禁 0：期望门禁（v0.7.8，通道清单 vs 实际 APK）────────────
        if (expectation != null) {
            if (archiveVersionCode != expectation.expectedVersionCode) {
                throw IOException(
                    "APK 版本（$archiveVersionCode）与通道声明（${expectation.expectedVersionCode}）不一致 —— " +
                        "疑似镜像资产错位，拒绝安装（fail-closed）",
                )
            }
            val installedVersion = installedVersionCodeOf(pm, packageName)
            if (installedVersion != null && archiveVersionCode < installedVersion) {
                throw IOException(
                    "待装版本（$archiveVersionCode）低于在装版本（$installedVersion）—— 疑似降级包，拒绝覆盖",
                )
            }
        }

        // ── 门禁 1：待装签名集非空（fail-closed，空即拒）──────────────
        val incoming = signaturesOf(archive)
            ?: throw SecurityException("无法读取待装 APK 签名（fail-closed 拒绝）：${apk.name}")
        if (incoming.isEmpty()) {
            throw SecurityException("待装 APK 无签名信息（fail-closed 拒绝）：${apk.name}")
        }

        // ── 门禁 2：宿主自更新 → 发布者指纹硬校验 ──────────────────────
        if (packageName == context.packageName) {
            val hit = incoming.any { PublisherSignatures.matches(PublisherSignatures.sha256Fingerprint(it)) }
            if (!hit) {
                throw SecurityException(
                    "宿主自更新签名指纹不符（期望 ${PublisherSignatures.PINNED_SHA256.substring(0, 17)}…）—— 拒绝安装",
                )
            }
        }

        // ── 门禁 2.5：深渊agent 通道期望 → APK 签名证书指纹硬校验
        //（B-18：signingCertSha256 定义终于被消费 —— 清单指纹 vs APK 实际
        // 签名证书指纹逐字节比对，不符即拒；镜像/清单劫持即便同时替换
        // APK 与 sha256，也无法伪造同指纹的签名证书）────────────────────
        val expectedCert = expectation?.expectedSigningCertSha256
        if (expectedCert != null) {
            val certMatch = incoming.any {
                PublisherSignatures.sha256Fingerprint(it).equals(expectedCert, ignoreCase = true)
            }
            if (!certMatch) {
                throw SecurityException(
                    "深渊agent APK 签名证书指纹与通道清单不符" +
                        "（期望 ${expectedCert.take(17)}…）—— 拒绝安装（fail-closed）",
                )
            }
        }

        // ── 门禁 3：目标包已安装 → 同签名门禁（两侧都可读才比对）──────
        val installedInfo: PackageInfo? = try {
            pm.getPackageInfo(packageName, signatureFlags())
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
        if (installedInfo != null) {
            val current = signaturesOf(installedInfo)
            if (current == null || current.isEmpty()) {
                throw SecurityException(
                    "在装版本 $packageName 签名不可读 —— 拒绝覆盖（fail-closed）",
                )
            }
            if (!sameSignatures(current, incoming)) {
                throw SecurityException("签名不一致：拒绝覆盖已安装的 $packageName（fail-closed）")
            }
        }

        // ── 会话提交 ────────────────────────────────────────────────────
        val installer = pm.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(packageName)
            setInstallReason(PackageManager.INSTALL_REASON_USER)
        }
        val sessionId = installer.createSession(params)

        var session: PackageInstaller.Session? = null
        try {
            session = installer.openSession(sessionId)
            session.openWrite("base.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            awaitCommitResult(installer, session, sessionId, packageName)
        } finally {
            runCatching { session?.abandon() }
        }
    }

    /** 跨线程可见的安装结果持有器（广播回调主线程 ↔ 阻塞工作线程）。 */
    private class InstallStatus {
        /** EXTRA_STATUS 是否真的到达 —— 防止哨兵值 Int.MIN_VALUE 被当错误码展示。 */
        @Volatile var received = false
        @Volatile var status: Int = Int.MIN_VALUE
        @Volatile var message: String? = null
    }

    /** 注册结果广播 → commit → 等待最终状态（含用户确认页转发）。 */
    private fun awaitCommitResult(
        installer: PackageInstaller,
        session: PackageInstaller.Session,
        sessionId: Int,
        packageName: String,
    ) {
        val action = "$ACTION_RESULT.$sessionId"
        val latch = CountDownLatch(1)
        val result = InstallStatus()

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                // BUG-P0（补丁更新排查报告 §四）：无 EXTRA_STATUS 的空回调不再
                // 计为安装结果 —— 旧实现把哨兵值 Int.MIN_VALUE 原样当错误码展示
                //（用户看到「status=-2147483648」）。根因是 PendingIntent 用
                // FLAG_IMMUTABLE 挡住了系统对回调 Intent 的 extras 回填
                //（下方 FLAG_MUTABLE 修复）；修复后空回调属罕见异常路径，
                // 忽略之，等待真正的最终广播或超时兜底。
                if (!intent.hasExtra(PackageInstaller.EXTRA_STATUS)) return
                val s = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, Int.MIN_VALUE)
                if (s == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    // 未知来源安装：转发系统确认页，等待确认后的最终广播。
                    // 后台启动限制下 startActivity 可能被 ROM 拒绝 —— 兜底为
                    // 高优通知，用户点按打开确认页。
                    val confirm = extractParcelableIntent(intent)
                    if (confirm != null) {
                        val started = runCatching {
                            confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(confirm)
                        }.isSuccess
                        if (!started) notifyConfirmRequired(confirm, sessionId)
                    }
                    return
                }
                result.received = true
                result.status = s
                result.message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                latch.countDown()
            }
        }

        registerResultReceiver(action, receiver)
        try {
            val broadcast = Intent(action).setPackage(context.packageName)
            // FLAG_MUTABLE（API 31+ 必需）：系统要向回调 Intent 回填
            // EXTRA_STATUS —— IMMUTABLE 会得到无 extras 的空广播，这正是
            // 「安装失败（status=-2147483648）」的确定性根因（补丁更新排查
            // 报告 §四，公开案例一致）。
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pending = PendingIntent.getBroadcast(context, sessionId, broadcast, flags)
            session.commit(pending.intentSender)

            if (!latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                installer.abandonSession(sessionId)
                throw IOException("安装超时：系统未在 ${TIMEOUT_SECONDS}s 内回报结果（$packageName）")
            }

            when {
                !result.received -> throw IOException(
                    "未收到安装结果回调（系统未回传安装状态）—— 请在系统安装器界面查看实际结果；" +
                        "若反复出现请附设备与系统版本反馈（$packageName）"
                )
                result.status == PackageInstaller.STATUS_SUCCESS -> Unit
                else -> throw IOException(humanizeInstallFailure(result, packageName))
            }
        } finally {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    /**
     * BUG-P0（补丁更新排查报告 §五·P0-3）：STATUS_FAILURE_*（1~8）映射为
     * 人话原因，带 EXTRA_STATUS_MESSAGE 与包名。消息尾部保留系统错误码
     * 关键词（INSTALL_FAILED_* 形式由 EXTRA_STATUS_MESSAGE 自带时分类器
     * 可直接命中），供 UpdateFailureClassifier 归类为可行动提示。
     */
    private fun humanizeInstallFailure(result: InstallStatus, packageName: String): String {
        val extra = result.message?.let { " —— $it" } ?: ""
        val reason = when (result.status) {
            PackageInstaller.STATUS_FAILURE -> "安装被系统中止"
            PackageInstaller.STATUS_FAILURE_ABORTED -> "安装被用户或系统取消"
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "安装被系统拦截（请在系统设置中允许安装来源）"
            PackageInstaller.STATUS_FAILURE_CONFLICT -> "与已安装的应用冲突（版本或签名不兼容）"
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "与设备不兼容（系统版本不满足）"
            PackageInstaller.STATUS_FAILURE_INVALID -> "安装包无效（文件损坏或被篡改）"
            PackageInstaller.STATUS_FAILURE_STORAGE -> "存储空间不足"
            PackageInstaller.STATUS_FAILURE_TIMEOUT -> "安装超时"
            else -> "安装失败"
        }
        return "$reason$extra（$packageName · status=${result.status}）"
    }

    /**
     * 确认页后台启动被 ROM 拒绝时的兜底：高优通知点按打开系统安装确认页。
     * （STATUS_PENDING_USER_ACTION 的确认页 Intent 由系统封装，直接以
     * contentIntent 形式挂到通知上最稳。）POST_NOTIFICATIONS 未授权时
     * 静默失败 —— 主路径（startActivity）通常已生效。
     */
    private fun notifyConfirmRequired(confirm: Intent, sessionId: Int) {
        runCatching {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "应用更新", NotificationManager.IMPORTANCE_HIGH)
                )
            }
            val tap = PendingIntent.getActivity(
                context,
                sessionId,
                confirm.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("安装确认待处理")
                .setContentText("点按打开系统安装确认页，以完成本次更新")
                .setContentIntent(tap)
                .setAutoCancel(true)
                .build()
            nm.notify(sessionId, notification)
        }
    }

    /** Android 13+ 显式 RECEIVER_NOT_EXPORTED（本广播仅收本应用定向回调）；
     *  老系统无此重载，降级为默认注册。 */
    private fun registerResultReceiver(action: String, receiver: BroadcastReceiver) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(
                receiver,
                IntentFilter(action),
                Context.RECEIVER_NOT_EXPORTED,
            )
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(receiver, IntentFilter(action))
        }
    }

    @Suppress("DEPRECATION")
    private fun extractParcelableIntent(intent: Intent): Intent? =
        intent.getParcelableExtra<Parcelable>(Intent.EXTRA_INTENT) as? Intent

    // ── 签名读取（API 28+ SigningInfo / 26-27 老常量）────────────────

    /** 读签名的 PackageManager 标志位：API 28+ 用 SigningInfo 系。 */
    private fun signatureFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }

    /**
     * 从 PackageInfo 抽签名集：多签名者取 apkContentsSigners；单签名者取
     * 签名链历史（含轮换前任，覆盖安装比对语义正确）；不可读 → null。
     */
    private fun signaturesOf(info: PackageInfo): Array<Signature>? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return null
            return if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory
            }
        }
        @Suppress("DEPRECATION")
        return info.signatures
    }

    private fun sameSignatures(
        a: Array<Signature>,
        b: Array<Signature>,
    ): Boolean {
        if (a.size != b.size) return false
        val left = a.map { it.toCharsString() }.toSet()
        val right = b.map { it.toCharsString() }.toSet()
        return left.isNotEmpty() && left == right
    }

    private companion object {
        const val ACTION_RESULT = "com.abyss.tools.install.INSTALL_RESULT"
        const val TIMEOUT_SECONDS = 120L
        const val CHANNEL_ID = "app_update_install"
    }

    /** 版本号读取（API 28+ longVersionCode，26/27 降级 int 字段）。 */
    private fun versionCodeOf(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }

    /** 在装版本号（未安装 → null）。 */
    private fun installedVersionCodeOf(pm: PackageManager, packageName: String): Long? = try {
        versionCodeOf(pm.getPackageInfo(packageName, 0))
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }
}
