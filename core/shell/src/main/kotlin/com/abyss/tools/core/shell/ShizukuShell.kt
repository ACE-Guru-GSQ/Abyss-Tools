package com.abyss.tools.core.shell

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.shizuku.server.IRemoteProcess
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import rikka.sui.Sui
import java.io.FileInputStream
import kotlin.concurrent.thread

/**
 * Shizuku 运行态（新手引导 / 仪表盘徽章 / 各伪装页共用一份数据源）。
 *
 * NotRunning 同时覆盖「未安装」与「未启动」—— 对用户而言动作一致
 * （去启动 Shizuku），区分两者的成本（跨进程探测）不值得。
 *
 * v0.8.5：服务端可能是任意 Shizuku 兼容变体（Shizuku / Shevery /
 * Shizuku+ / Sui…），客户端 binder 机制对变体透明 —— 状态语义不变。
 */
sealed interface ShizukuStatus {
    val binderAlive: Boolean

    /** binder 不在：未安装或未启动。 */
    data object NotRunning : ShizukuStatus {
        override val binderAlive: Boolean get() = false
    }

    /**
     * binder 在。authorized = 是否已授权本应用。
     *
     * ARC-011 / SHL-004（v0.10.2）扇出**展示性事实**（全部带默认值，既有构造零改动）：
     *  - [serverUid]：`Shizuku.getUid()`，0 = root / 2000 = shell —— 官方 API 唯一
     *    可靠的服务端身份线索；高危动作二次门禁用，不单独升档；
     *  - [suiAvailable]：Sui（Root 集成形态）binder 已挂载；
     *  - [installedVariants]：本机已装变体的展示名 —— **已装 ≠ 活跃**：官方 API
     *    没有「当前活跃变体」查询方法，Shevery 兼容存根可冒充官方包名、Shizuku+
     *    的 per-app scope 可在授权后仍拦截调用，因此变体名只进 UI 文案且措辞
     *    用「疑似」，能力可用性靠执行前只读探针 + checkRemotePermission 兜底。
     */
    data class Running(
        val version: Int?,
        val authorized: Boolean,
        val serverUid: Int? = null,
        val suiAvailable: Boolean = false,
        val installedVariants: List<ShizukuVariant> = emptyList(),
        /**
         * SHL-006：已装变体中具备 follow-startup 能力面的 Provider 展示名
         * （Stellar 挂点提示）。仍只作 hint，不做活跃判定 —— 与 [variantHint]
         * 同纪律（SHL-004 v0.2）。
         */
        val followStartupVariants: List<String> = emptyList(),
    ) : ShizukuStatus {
        override val binderAlive: Boolean get() = true

        /** 仅展示用的变体提示：恰一个已装变体 → 「疑似 X」；未装 → 「未检测到已装变体」。 */
        val variantHint: String?
            get() = when (installedVariants.size) {
                0 -> "未检测到已装变体"
                1 -> "疑似 ${installedVariants.single().displayName}"
                else -> null
            }
    }
}

/**
 * Shizuku 状态监控：统一挂 binder 生死 + 授权结果监听，向 UI 扇出快照。
 * 单例（手动 DI 语义同 ServiceRegistry 其余成员），监听生命周期由
 * Compose DisposableEffect 管理（见 app 模块 rememberShizukuStatus）。
 *
 * API 包名注意：Maven 坐标是 dev.rikka.shizuku:api，但类包名是
 * rikka.shizuku（Shizuku 上游历史命名），AIDL 服务接口在
 * moe.shizuku.server（dev.rikka.shizuku:aidl 传递依赖）。
 */
object ShizukuMonitor {

    private val lock = Any()
    private val listeners = mutableSetOf<(ShizukuStatus) -> Unit>()
    private var hooksRegistered = false
    private var suiInitialized = false

    /** Sui（Root 集成形态）在位：ensureInit 时探测一次，状态文案引用。 */
    @Volatile
    var suiAvailable: Boolean = false
        private set

    /** 最近一次授权回调的结果（null = 本进程尚未收到任何授权结果）。 */
    @Volatile
    var lastGrantResult: Int? = null
        private set

    /** 最近一次授权回调的 requestCode（用于辨认是不是本 App 发起的那次）。 */
    @Volatile
    var lastRequestCode: Int? = null
        private set

    /** 最近一次失败 / 拒绝原因（成功时清空），供 UI 与诊断日志消费。 */
    @Volatile
    var lastFailure: String? = null
        private set

    private val binderReceived = Shizuku.OnBinderReceivedListener { refresh() }
    private val binderDead = Shizuku.OnBinderDeadListener { refresh() }

    /**
     * NB-SH-001：授权结果必须留痕。旧实现把 requestCode / grantResult 全丢掉，
     * 用户点「拒绝」或请求被服务端静默吞掉时，UI 只会停在「未授权」，
     * 诊断中心也查不到任何线索。
     */
    private val permissionResult =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            lastRequestCode = requestCode
            lastGrantResult = grantResult
            lastFailure = if (grantResult == PackageManager.PERMISSION_GRANTED) {
                null
            } else {
                "服务端返回拒绝（requestCode=$requestCode, grantResult=$grantResult）"
            }
            refresh()
        }

    /**
     * 当前快照（binder 不在时安全降级 NotRunning，绝不抛）。
     *
     * v0.10.2：补齐 serverUid / suiAvailable / 已装变体三项目标公开事实；
     * 变体探测依赖 [ensureInit] 捕获的 applicationContext（未初始化时诚实留空，
     * 不猜）。**不做**「当前活跃变体」硬判定（见 [ShizukuStatus.Running] 注释）。
     */
    fun current(): ShizukuStatus = runCatching {
        if (!Shizuku.pingBinder()) {
            ShizukuStatus.NotRunning
        } else {
            val authorized = runCatching {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
            ShizukuStatus.Running(
                version = runCatching { Shizuku.getVersion() }.getOrNull(),
                authorized = authorized,
                serverUid = runCatching { Shizuku.getUid() }.getOrNull(),
                suiAvailable = suiAvailable,
                installedVariants = appContextRef?.let { ctx ->
                    runCatching { ShizukuVariants.installed(ctx) }.getOrDefault(emptyList())
                } ?: emptyList(),
                followStartupVariants = appContextRef?.let { ctx ->
                    runCatching {
                        ShizukuVariants.installed(ctx)
                            .map { it.providerId }
                            .filter { ProviderRegistry.supports(it, ProviderCapability.FOLLOW_STARTUP) }
                            .map { it.displayName }
                    }.getOrDefault(emptyList())
                } ?: emptyList(),
            )
        }
    }.getOrDefault(ShizukuStatus.NotRunning)

    fun addListener(listener: (ShizukuStatus) -> Unit) {
        synchronized(lock) {
            listeners.add(listener)
        }
        ensureHooks()
        listener(current())
    }

    fun removeListener(listener: (ShizukuStatus) -> Unit) {
        synchronized(lock) {
            listeners.remove(listener)
        }
    }

    /**
     * 进程早期的变体接线（AbyssApplication.onCreate 调用）：
     * Sui 的 binder 经 `Sui.init(packageName)` 挂载，必须在任何 Shizuku
     * API 调用前完成 —— 幂等，重复调用无害。
     */
    fun ensureInit(context: Context) {
        // applicationContext 先落位（幂等）：current() 的已装变体扇出依赖它，
        // 重复调用只覆盖为等价引用，无副作用。
        appContextRef = context.applicationContext
        if (suiInitialized) return
        suiInitialized = true
        suiAvailable = runCatching { Sui.init(context.packageName) }.getOrDefault(false)
    }

    /** 进程级 applicationContext（ensureInit 落位；仅用于只读包探测）。 */
    @Volatile
    private var appContextRef: Context? = null

    /**
     * 拉起 Shizuku 授权弹窗，并返回结构化结果（NB-SH-001）。
     *
     * 官方 `api:13.1.5` README 的 checkPermission 示例要求请求前先分流：
     * pre-v11 不支持、已授权直接返回、`shouldShowRequestPermissionRationale()`
     * 为 true（用户勾过「不再询问」）时再调 requestPermission 不会弹窗。
     * 旧实现三条全跳过且用 runCatching 吞掉 `requireService()` 抛出的
     * `IllegalStateException("binder haven't been received")` —— 点击后
     * 零反馈，就是用户口中「授予 Shizuku 权限用不了」。
     */
    fun requestPermission(): ShizukuPermissionOutcome {
        // 监听器必须先于请求注册：官方回调走 MAIN_HANDLER，晚注册会丢结果。
        ensureHooks()
        if (!runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
            lastFailure = "pingBinder=false（binder 尚未送达 / Shizuku 未运行）"
            return ShizukuPermissionOutcome.BINDER_UNAVAILABLE
        }
        // 探测失败按 pre-v11 处理（fail-closed）：旧服务端没有
        // requestPermission 事务，硬调只会 RemoteException 被静默吞掉。
        if (runCatching { Shizuku.isPreV11() }.getOrDefault(true)) {
            lastFailure = "服务端 preV11（attachApplication 版本协商失败）"
            return ShizukuPermissionOutcome.LEGACY_SERVER
        }
        if (runCatching { Shizuku.checkSelfPermission() }
                .getOrDefault(PackageManager.PERMISSION_DENIED) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            lastFailure = null
            refresh()
            return ShizukuPermissionOutcome.ALREADY_GRANTED
        }
        // 官方语义：true = 此前「拒绝且不再询问」，弹窗不会再出现。
        if (runCatching { Shizuku.shouldShowRequestPermissionRationale() }.getOrDefault(false)) {
            lastFailure = "shouldShowRequestPermissionRationale=true（此前被永久拒绝）"
            return ShizukuPermissionOutcome.DENIED_PERMANENTLY
        }
        lastFailure = null
        return runCatching {
            Shizuku.requestPermission(REQUEST_CODE)
            ShizukuPermissionOutcome.SUBMITTED
        }.getOrElse { e ->
            lastFailure = "${e.javaClass.simpleName}: ${e.message ?: "无异常消息"}"
            ShizukuPermissionOutcome.FAILED
        }
    }

    /**
     * 跳去 Shizuku App（未启动 / 配置无线调试时用）。
     *
     * v0.8.5：按变体注册表逐个探测（官方包名同时是 Shevery / Shizuku-Next
     * 等 fork 服务端 stub 的共用包名；另探测 Shevery / Shizuku+ 的独立
     * 管理器），首个命中即返回。
     */
    fun shizukuAppIntent(context: Context): Intent? =
        ShizukuVariant.entries.firstNotNullOfOrNull { variant ->
            runCatching {
                context.packageManager.getLaunchIntentForPackage(variant.packageName)
            }.getOrNull()
        }

    /**
     * 打开 Shizuku 的统一入口：已装任一变体 → 打开它；一个都没装 →
     * 兜底打开官方下载页（浏览器）。返回最终意图（调用方 startActivity）。
     */
    fun shizukuEntryIntent(context: Context): Intent =
        shizukuAppIntent(context) ?: downloadIntent()

    /** 下载页兜底意图（浏览器直开，NEW_TASK —— 兼容 Application Context）。 */
    private fun downloadIntent(): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(ShizukuVariants.DOWNLOAD_URL))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** 重算并扇出（binder / 授权事件回调线程不定，统一走这里）。 */
    fun refresh() {
        val snapshot = current()
        val snapshotListeners: List<(ShizukuStatus) -> Unit>
        synchronized(lock) {
            snapshotListeners = listeners.toList()
        }
        snapshotListeners.forEach { it(snapshot) }
    }

    /**
     * 挂系统钩子（一次性）：由 addListener 与 requestPermission 共同触发。
     * 旧实现只有 UI 监听者到来时才注册，从后台 / 快捷入口直接发起请求会丢回调。
     */
    private fun ensureHooks() {
        synchronized(lock) {
            if (hooksRegistered) return@synchronized
            runCatching {
                // 先摘后挂：requestPermission 也会调用本方法，重复注册会让
                // 授权结果回调扇出多次（refresh 幂等但诊断日志会重复）。
                Shizuku.removeBinderReceivedListener(binderReceived)
                Shizuku.removeBinderDeadListener(binderDead)
                Shizuku.removeRequestPermissionResultListener(permissionResult)
                Shizuku.addBinderReceivedListenerSticky(binderReceived)
                Shizuku.addBinderDeadListener(binderDead)
                Shizuku.addRequestPermissionResultListener(permissionResult)
                hooksRegistered = true
            }
        }
    }

    private const val REQUEST_CODE = 4200
}

/**
 * 真实网关：命令在 Shizuku 的 adb shell（uid 2000）上下文执行。
 *
 * 通道：Shizuku binder → IShizukuService.newProcess（Shizuku 官方 AIDL，
 * 与 Shizuku 内置终端同源）→ IRemoteProcess 的 stdin/stdout/stderr
 * ParcelFileDescriptor。
 *
 * 管道纪律（v0.6.0 起，评审 #7 —— 原顺序读 + 无上限 + 假超时的重写；
 * v0.9.18 B-08/B-17 语义收口）：
 *  - stdout / stderr 各起一条读取线程**并发消费**（先读 stdout 再读
 *    stderr 的顺序形态在大输出命令上会管道死锁：stderr 写满 ~64 KB 后
 *    子进程阻塞，父进程还在等 stdout EOF，互等）；
 *  - 每条流 [maxStreamBytes] 字节上限（截断并如实上报 truncated，
 *    绝不无界读入内存）；截断后继续排空剩余流（B-17，防子进程管道
 *    写阻塞到看门狗强杀）；
 *  - 看门狗线程在 [defaultTimeoutMs]（或调用方按次指定的 timeoutMs）后强杀
 *    进程 —— process.waitFor() 由此获得真实上界（协程取消打不断的阻塞 IO，
 *    靠 destroy 兑底）；触发即 [ShellResult.timedOut]（B-08：超时 ≠ 成功，
 *    isSuccess 恒 false）；
 *  - 读取线程 join 有界：流被孙进程继承等极端场景下放弃该流（守护
 *    线程不阻进程退出），结果如实标注 —— [ShellResult.streamAbandoned]
 *    且截断位为 true（B-08：旧实现返回 truncated=false 空文本 =
 *    fail-open，注释承诺与实现相悖）。
 */
class ShizukuShellGateway(
    private val defaultTimeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val maxStreamBytes: Int = MAX_STREAM_BYTES,
) : ShellGateway {

    /**
     * 无选项通道：构造参数即护栏（历史默认 30s / 1MB），委托到选项通道。
     * v0.11.0 起真正的入口是 [exec]（带 [ShellExecOptions]）。
     */
    override suspend fun exec(command: String): Result<ShellResult> =
        exec(command, ShellExecOptions(timeoutMs = defaultTimeoutMs, maxStreamBytes = maxStreamBytes))

    override suspend fun exec(command: String, options: ShellExecOptions): Result<ShellResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!Shizuku.pingBinder()) {
                    throw ShizukuUnavailableException(
                        "Shizuku 未运行 —— 请先启动 Shizuku（无线调试或连接电脑激活），再回来重试",
                    )
                }
                if (runCatching { Shizuku.checkSelfPermission() }.getOrDefault(-1) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    throw ShizukuUnavailableException(
                        "Shizuku 已运行但未授权深渊工具 —— 请在 Shizuku 的「授权管理」中允许",
                    )
                }
                val binder = Shizuku.getBinder()
                    ?: throw ShizukuUnavailableException("Shizuku binder 不可用（服务刚断开，稍后重试）")
                val service = IShizukuService.Stub.asInterface(binder)
                val process: IRemoteProcess =
                    service.newProcess(arrayOf("sh", "-c", command), null, null)
                try {
                    runWithGuards(process, options)
                } finally {
                    runCatching { process.destroy() }
                }
            }
        }

    /** 并发读双流 + 看门狗超时 + 有界 join + 超时/放弃如实上报（B-08）。 */
    private fun runWithGuards(process: IRemoteProcess, options: ShellExecOptions): ShellResult {
        val stdoutReader = CappedFdReader(process.inputStream, "abyss-sh-stdout", options.maxStreamBytes)
        val stderrReader = CappedFdReader(process.errorStream, "abyss-sh-stderr", options.maxStreamBytes)
        stdoutReader.start()
        stderrReader.start()

        // 看门狗：超时强杀（对已完成进程的 destroy 是无害 no-op）。
        // fired 标志在 destroy 前置位 —— 与 elapsed 双信号取或，窗口竞态
        //（刚好在预算边缘完成）也按「跑满预算」如实上报，宁严勿漏。
        val watchdogFired = java.util.concurrent.atomic.AtomicBoolean(false)
        val watchdog = thread(isDaemon = true, name = "abyss-sh-watchdog") {
            runCatching { Thread.sleep(options.timeoutMs) }
                .onFailure { return@thread } // 正常完成被打断：不杀
            watchdogFired.set(true)
            runCatching { process.destroy() }
        }

        val exitCode: Int
        val startedAt = System.nanoTime()
        try {
            exitCode = process.waitFor()
        } finally {
            watchdog.interrupt()
        }
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
        val timedOut = watchdogFired.get() || elapsedMs >= options.timeoutMs

        // 进程退出 → 流应 EOF；孙进程继承管道等极端场景给有界 join。
        // 放弃的流：truncated=true + streamAbandoned=true（B-08 语义）。
        val stdout = stdoutReader.await()
        val stderr = stderrReader.await()
        return ShellResult(
            exitCode = exitCode,
            stdout = stdout.text.text,
            stderr = stderr.text.text,
            truncated = stdout.text.truncated || stderr.text.truncated,
            timedOut = timedOut,
            streamAbandoned = stdout.abandoned || stderr.abandoned,
        )
    }

    /** 单流读取线程（守护线程 + 有界 join 语义；描述符确定性归还）。 */
    private inner class CappedFdReader(
        pfd: ParcelFileDescriptor?,
        name: String,
        private val maxBytes: Int,
    ) : Thread(name) {

        private val latch = java.util.concurrent.CountDownLatch(1)
        private val pfdRef = pfd

        @Volatile
        private var result: CappedText = CappedText("", false)

        override fun run() {
            // 本地快照：属性智能转换不跨闭包（编译器保守），local val 零歧义
            val pfd = pfdRef
            result = if (pfd == null) {
                CappedText("", false)
            } else {
                // NB-6（描述符恰好归还一次）：FileInputStream.close() 会关闭底层
                // fd —— 与外层 pfd.use 的 close 叠加即对同一 OS 描述符双重关闭，
                // 第二次 close 的归宿依赖平台吞异常行为（Android 对同
                // FileDescriptor 对象幂等，但这是实现细节而非契约）。改用
                // closeStream=false：FIS 只作读取视图，fd 由 pfd.use 唯一归还。
                pfd.use {
                    runCatching {
                        FileInputStream(it.fileDescriptor).let { input ->
                            StreamGuards.readTextCapped(input, maxBytes, closeStream = false)
                        }
                    }.getOrDefault(CappedText("", false))
                }
            }
            latch.countDown()
        }

        /**
         * 有界等待（读取卡死时放弃该流）：返回文本 + 是否放弃。
         * 放弃时截断位置 true —— 输出不完整必须如实标注（B-08：旧实现
         * 返回 truncated=false 空文本，被上层当完整成功消费 = fail-open）。
         */
        fun await(): StreamOutcome {
            val completed = latch.await(STREAM_JOIN_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
            return if (completed) {
                StreamOutcome(result, abandoned = false)
            } else {
                StreamOutcome(CappedText(result.text, truncated = true), abandoned = true)
            }
        }
    }

    /** 单流读取结果 + 是否被放弃（B-08 语义载体，纯 JVM 可测）。 */
    data class StreamOutcome(val text: CappedText, val abandoned: Boolean)

    companion object {
        /** 命令硬超时：伪装命令 / 蓝图步骤的兜底上界（30s）。 */
        const val DEFAULT_TIMEOUT_MS: Long = ShellExecOptions.DEFAULT_TIMEOUT_MS

        /** 单流上限：1 MB（dumpsys package 全量 ~ 数百 KB，截断即提示）。 */
        const val MAX_STREAM_BYTES: Int = ShellExecOptions.DEFAULT_MAX_STREAM_BYTES

        /**
         * 进程级共享通道（v0.11.0）：ServiceRegistry（app 模块手动 DI）与
         * 前台服务（电量守护等运行在 feature 模块、无法经 app DI 的场景）
         * 共取此实例 —— 同一份并发闸门（[ConcurrentShellGateway]），防后台
         * 守护重申风暴挤占 UI 命令。lazy 首取即建。
         */
        val shared: ShellGateway by lazy {
            ConcurrentShellGateway(ShizukuShellGateway())
        }

        /** 读取线程 join 上界（进程已退出后流的收尾时间）。 */
        private const val STREAM_JOIN_MS: Long = 3_000
    }
}
