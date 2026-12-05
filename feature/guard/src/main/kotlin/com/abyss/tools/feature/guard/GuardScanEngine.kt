package com.abyss.tools.feature.guard

import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.PackageInfo
import android.os.Build
import com.abyss.tools.core.common.virus.HashBlacklistChecker
import com.abyss.tools.core.common.virus.LocalRuleChecker
import com.abyss.tools.core.common.virus.ScanSubject
import com.abyss.tools.core.common.virus.UserAllowlistChecker
import com.abyss.tools.core.common.virus.Verdict
import com.abyss.tools.core.common.virus.VerdictPipeline
import com.abyss.tools.core.common.virus.VerdictReport
import java.io.File
import java.security.MessageDigest

/**
 * 深渊守护 · 深度扫描引擎（v0.11.22）。
 *
 * 与 [GuardRisk] 的权限快筛互补：
 *  - 权限快筛只读清单，零 IO，适合大列表；
 *  - 本引擎对每个第三方 APK 计算 SHA-256、读取签名证书摘要，再交给
 *    core:common 的 [VerdictPipeline]（哈希黑名单 → 本地启发式规则）判定，
 *    命中结果可审计、可加哈希白名单、可一键处置。
 *
 * 诚实边界：本地没有 ClamAV 级全量特征库（引擎级插件路线），所以未命中
 * 黑名单时结论是 UNKNOWN（不静默放行），UI 只把「有风险信号」的应用列出，
 * 不把普通应用的 UNKNOWN 当成威胁吓人。
 */
data class GuardDeepFinding(
    val packageName: String,
    val sha256: String,
    val signerSha256: String,
    val apkSizeBytes: Long,
    val verdict: VerdictReport,
    val risk: GuardRisk.Assessment,
    val whitelisted: Boolean,
)

object GuardScanEngine {

    /**
     * 扫描一组包名。每个包读取 APK 摘要 + 签名摘要后跑判定管线；
     * 读取失败（包已卸载 / 无 sourceDir / 文件不可读）就跳过该包，不中断整轮。
     *
     * @param allowlistedHashes 用户哈希白名单；命中直接跳过（视为已放行）。
     * @param onProgress 每完成一个包回调一次（UI 进度条消费）。
     */
    fun scan(
        context: Context,
        packages: List<String>,
        allowlistedHashes: Set<String>,
        onProgress: (scanned: Int, total: Int) -> Unit = { _, _ -> },
    ): List<GuardDeepFinding> {
        val pm = context.packageManager
        val allowlist = UserAllowlistChecker().apply {
            allowlistedHashes.forEach { add(it, "用户加入哈希白名单") }
        }
        val blacklist = HashBlacklistChecker()
        val localRules = LocalRuleChecker()
        val pipeline = VerdictPipeline(listOf(allowlist, blacklist, localRules))
        val findings = mutableListOf<GuardDeepFinding>()

        packages.forEachIndexed { index, pkg ->
            onProgress(index + 1, packages.size)
            val finding = scanOne(pm, pkg, allowlistedHashes, pipeline) ?: return@forEachIndexed
            findings += finding
        }
        return findings.sortedWith(
            compareByDescending<GuardDeepFinding> { it.verdict.verdict.severityWeight }
                .thenByDescending { it.risk.score },
        )
    }

    private fun scanOne(
        pm: PackageManager,
        pkg: String,
        allowlistedHashes: Set<String>,
        pipeline: VerdictPipeline,
    ): GuardDeepFinding? {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        val info = runCatching { pm.getPackageInfo(pkg, flags) }.getOrNull() ?: return null
        val perms = info.requestedPermissions?.toSet() ?: emptySet()
        val source = info.applicationInfo?.sourceDir?.takeIf { it.isNotBlank() } ?: return null
        val file = File(source)
        val sha = runCatching { sha256(file) }.getOrNull() ?: return null
        if (sha in allowlistedHashes) return null
        val risk = GuardRisk.assess(packageName = pkg, requestedPermissions = perms)
        val signer = signerSha256(info)
        val report = pipeline.scan(
            ScanSubject(
                apkPath = source,
                sha256 = sha,
                packageName = pkg,
                signerSha256 = signer,
                fileSizeBytes = file.length(),
                installSource = "manual",
                requestedPermissions = perms,
            ),
        )
        // 普通 App 的 UNKNOWN（无匹配规则）不列出；只保留有风险信号的结果。
        val interesting = report.verdict == Verdict.MALICIOUS ||
            report.verdict == Verdict.SUSPICIOUS ||
            risk.level != GuardRisk.Level.SAFE
        if (!interesting) return null
        return GuardDeepFinding(
            packageName = pkg,
            sha256 = sha,
            signerSha256 = signer,
            apkSizeBytes = file.length(),
            verdict = report,
            risk = risk,
            whitelisted = false,
        )
    }

    private fun signerSha256(info: PackageInfo): String {
        val signer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners?.firstOrNull()
        } else {
            @Suppress("DEPRECATION")
            info.signatures?.firstOrNull()
        }
        return signer?.toByteArray()?.let(::sha256Bytes) ?: ""
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return toHex(digest.digest())
    }

    private fun sha256Bytes(bytes: ByteArray): String =
        toHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    private fun toHex(bytes: ByteArray): String {
        val hex = "0123456789abcdef"
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = hex[v ushr 4]
            out[i * 2 + 1] = hex[v and 0x0F]
        }
        return String(out)
    }
}
