package com.abyss.tools.core.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

/**
 * N-UPD-001 VcdiffPatchApplier 单测 —— 双重摘要校验的 fail-closed 语义。
 *
 * fixtures 与发布仓库 CI 同源：xdelta3 3.1.0 生成的三个向量 + 明文源/目标。
 * 目标摘要用真实 SHA-256 现算，不硬编码（向量即事实源）。
 */
class VcdiffPatchApplierTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val applier = VcdiffPatchApplier()

    private fun resource(name: String): ByteArray =
        javaClass.classLoader!!.getResourceAsStream("vcdiff/$name")!!.use { it.readBytes() }

    private fun resourceFile(name: String): File {
        val f = tmp.newFile(name)
        f.writeBytes(resource(name))
        return f
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private val v1Sha: String by lazy { sha256(resource("sample_v1.bin")) }
    private val v2Sha: String by lazy { sha256(resource("sample_v2.bin")) }

    @Test
    fun `applies plain patch and verifies target sha`() {
        val out = tmp.newFile("out.bin")
        val result = applier.apply(
            baseApk = resourceFile("sample_v1.bin"),
            expectedBaseSha256 = v1Sha,
            patch = resourceFile("plain_v1_to_v2.vcdiff"),
            expectedTargetSha256 = v2Sha,
            expectedTargetSize = resource("sample_v2.bin").size.toLong(),
            output = out,
        )
        assertEquals(out, result)
        assertTrue(out.exists())
        assertEquals(v2Sha, sha256(out.readBytes()))
    }

    @Test
    fun `applies lzma multi-window patch`() {
        val out = tmp.newFile("out.bin")
        applier.apply(
            baseApk = resourceFile("sample_v1.bin"),
            expectedBaseSha256 = v1Sha,
            patch = resourceFile("lzma_multi_v1_to_v3.vcdiff"),
            expectedTargetSha256 = sha256(resource("sample_v3.bin")),
            expectedTargetSize = resource("sample_v3.bin").size.toLong(),
            output = out,
        )
        assertEquals(sha256(resource("sample_v3.bin")), sha256(out.readBytes()))
    }

    @Test
    fun `base sha mismatch is rejected before decode`() {
        val out = tmp.newFile("out.bin")
        try {
            applier.apply(
                baseApk = resourceFile("sample_v2.bin"),          // 基不对(拿 v2 当 v1)
                expectedBaseSha256 = v1Sha,
                patch = resourceFile("plain_v1_to_v2.vcdiff"),
                expectedTargetSha256 = v2Sha,
                expectedTargetSize = 0,
                output = out,
            )
            fail("基摘要不符必须 fail-closed")
        } catch (e: VcdiffPatchApplier.VcdiffApplyException) {
            // 断言锚定语义(拒绝 + 人话回退指引);失败时输出实际 message 供定位
            assertTrue("actual message = " + e.message, e.message!!.contains("回退整包"))
            // tmp.newFile 已建空文件:语义 = 无产物字节(length==0),非 !exists
            assertTrue("解码前拒绝,输出不得残留", out.length() == 0L)
        }
    }

    @Test
    fun `target sha mismatch discards output`() {
        val out = tmp.newFile("out.bin")
        try {
            applier.apply(
                baseApk = resourceFile("sample_v1.bin"),
                expectedBaseSha256 = v1Sha,
                patch = resourceFile("plain_v1_to_v2.vcdiff"),
                expectedTargetSha256 = "f".repeat(64),            // 目标期望故意错
                expectedTargetSize = 0,
                output = out,
            )
            fail("目标摘要不符必须 fail-closed")
        } catch (e: VcdiffPatchApplier.VcdiffApplyException) {
            assertTrue(e.message!!.contains("校验失败"))
            assertTrue("产物必须被丢弃", !out.exists())
        }
    }

    @Test
    fun `missing base apk is rejected with human message`() {
        try {
            applier.apply(
                baseApk = tmp.newFile("not-exists.bin"),
                expectedBaseSha256 = v1Sha,
                patch = resourceFile("plain_v1_to_v2.vcdiff"),
                expectedTargetSha256 = v2Sha,
                expectedTargetSize = 0,
                output = tmp.newFile("out.bin"),
            )
            fail("基不可读必须 fail-closed")
        } catch (e: VcdiffPatchApplier.VcdiffApplyException) {
            assertTrue(e.message!!.contains("回退整包"))
        }
    }

    @Test
    fun `corrupted patch fails with fallback message`() {
        // 破坏点取文件中部(必然命中 DATA/INST/ADDR 压缩段或窗口头;offset 20
        // 落在头部冗余区 decode 会成功 —— 产物正确即安全,不算 fail-closed 缺陷)
        val corrupted = resource("plain_v1_to_v2.vcdiff")
            .also { it[it.size / 2] = (it[it.size / 2].toInt() xor 0xFF).toByte() }
        val patchFile = tmp.newFile("corrupt.vcdiff")
        patchFile.writeBytes(corrupted)
        try {
            applier.apply(
                baseApk = resourceFile("sample_v1.bin"),
                expectedBaseSha256 = v1Sha,
                patch = patchFile,
                expectedTargetSha256 = v2Sha,
                expectedTargetSize = 0,
                output = tmp.newFile("out.bin"),
            )
            fail("补丁损坏必须 fail-closed")
        } catch (e: VcdiffPatchApplier.VcdiffApplyException) {
            assertTrue(e.message!!.contains("回退整包"))
        }
    }
}
