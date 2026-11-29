package com.abyss.tools.core.update

import com.abyss.tools.core.common.diagnostics.DiagnosticsLog
import java.io.File
import java.security.MessageDigest

/**
 * VCDIFF 增量补丁应用核心（N-UPD-001,纯 JVM,零 Android 依赖）。
 *
 * 职责收缩到「合成 + 双重摘要校验」这一个不可再分的原子操作；下载、
 * 安装、回退整包等编排归 [UpdateManager]/:app（既有职责,不重复）。
 *
 * 应用纪律（规格 FR-002 / FR-003 / FR-004,全部 fail-closed）：
 *  1. **基 APK 校验**：baseApk 的 SHA-256 必须等于 [expectedBaseSha256]
 *     （= 补丁 fromTag 对应 Release 的 APK 摘要）—— 基不一致绝不合成,
 *     上层回退整包；
 *  2. **目标 APK 校验**：合成产物的 SHA-256 必须等于
 *     [expectedTargetSha256]（= version.json.download.sha256）—— 目标
 *     不符的合成产物永远不会进入安装器；
 *  3. 任一环节失败抛 [VcdiffApplyException]（人话 message）,输出文件
 *     删除 —— 上层捕获后回退整包下载,不阻塞升级。
 */
class VcdiffPatchApplier(private val decoder: VcdiffDecoder = VcdiffDecoder()) {

    class VcdiffApplyException(message: String, cause: Throwable? = null) : Exception(message, cause)

    /**
     * 校验基 APK → vcdiff 合成 → 校验目标 APK。
     *
     * @param baseApk 当前已装版本的 APK 文件（如 applicationInfo.sourceDir）
     * @param expectedBaseSha256 基 APK 期望摘要（64 位 hex,小写比较）
     * @param patch vcdiff 补丁文件
     * @param expectedTargetSha256 目标 APK 期望摘要（version.json.download.sha256）
     * @param expectedTargetSize 目标 APK 期望字节数（0 = 不校验体积）
     * @param output 合成产物写入位置（必须与安装器可达）
     * @return 合成产物文件（= [output]）
     * @throws VcdiffApplyException 基不符 / 解码失败 / 目标不符（输出已清理）
     */
    fun apply(
        baseApk: File,
        expectedBaseSha256: String,
        patch: File,
        expectedTargetSha256: String,
        expectedTargetSize: Long,
        output: File,
    ): File {
        if (!baseApk.exists() || baseApk.length() == 0L) {
            throw VcdiffApplyException("基版本 APK 不可读（${baseApk.name}）—— 回退整包下载")
        }
        val baseSha = sha256Of(baseApk)
        if (!baseSha.equals(expectedBaseSha256.trim().lowercase(), ignoreCase = true)) {
            DiagnosticsLog.warn(
                DiagnosticsLog.Kind.UPDATE_DOWNLOAD, "vcdiff",
                "基 APK 摘要不符（实际 ${baseSha.take(12)}… ≠ 期望 ${expectedBaseSha256.trim().take(12)}…）",
            )
            throw VcdiffApplyException("基版本 APK 与增量补丁不匹配（设备上的安装包已被修改或版本不符）—— 回退整包下载")
        }
        output.parentFile?.mkdirs()
        if (output.exists()) output.delete()
        try {
            val decoded = decoder.decode(
                source = baseApk,
                patch = patch.readBytes(),
                output = output,
                expectedSize = if (expectedTargetSize > 0) expectedTargetSize else 0L,
            )
            val targetSha = sha256Of(output)
            if (!targetSha.equals(expectedTargetSha256.trim().lowercase(), ignoreCase = true)) {
                output.delete()
                DiagnosticsLog.error(
                    DiagnosticsLog.Kind.UPDATE_DOWNLOAD, "vcdiff",
                    "合成产物摘要不符（实际 ${targetSha.take(12)}… ≠ 期望 ${expectedTargetSha256.trim().take(12)}…）",
                )
                throw VcdiffApplyException("增量合成产物校验失败 —— 已丢弃，回退整包下载")
            }
            DiagnosticsLog.info(
                DiagnosticsLog.Kind.UPDATE_DOWNLOAD, "vcdiff",
                "增量合成成功：${decoded} bytes，sha256=${targetSha.take(12)}…",
            )
            return output
        } catch (e: VcdiffApplyException) {
            throw e
        } catch (e: Exception) {
            runCatching { if (output.exists()) output.delete() }
            DiagnosticsLog.error(
                DiagnosticsLog.Kind.UPDATE_DOWNLOAD, "vcdiff",
                "增量合成失败：${e.message}",
            )
            throw VcdiffApplyException(
                "增量合成失败（${e.message ?: "解码错误"}）—— 回退整包下载，不影响升级", e,
            )
        }
    }

    private fun sha256Of(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
