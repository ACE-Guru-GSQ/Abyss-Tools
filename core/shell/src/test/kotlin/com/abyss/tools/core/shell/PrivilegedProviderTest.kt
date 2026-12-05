package com.abyss.tools.core.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SHL-006 Provider 抽象单测（纯 JVM）：探测裁决矩阵 / 静态能力面 /
 * 排序语义 / follow-startup 过滤。对齐 SHL-004 FR-001~004 纪律。
 */
class PrivilegedProviderTest {

    // ── 探测裁决：安装态 × binder 态 × 授权态正交矩阵 ──────────────────

    @Test
    fun `binder 在且已授权 - AVAILABLE 且 uid 透传`() {
        val state = ProviderDetector.probe(
            variant = ShizukuVariant.STELLAR,
            installedPackage = true,
            binderAlive = true,
            authorized = true,
            uid = 2000,
        )
        assertEquals(ProviderStatus.AVAILABLE, state.status)
        assertEquals(2000, state.uid)
        assertEquals(ProviderId.STELLAR, state.id)
        assertTrue(state.note.contains("疑似"))
    }

    @Test
    fun `binder 在未授权 - NEED_AUTH（uid 仍透传）`() {
        val state = ProviderDetector.probe(
            variant = ShizukuVariant.SHIZUKU,
            installedPackage = true,
            binderAlive = true,
            authorized = false,
            uid = 2000,
        )
        assertEquals(ProviderStatus.NEED_AUTH, state.status)
        assertEquals(2000, state.uid)
    }

    @Test
    fun `已安装未运行 - DEGRADED 且 uid 置空（不猜）`() {
        val state = ProviderDetector.probe(
            variant = ShizukuVariant.SHEVERY,
            installedPackage = true,
            binderAlive = false,
            authorized = false,
            uid = null,
        )
        assertEquals(ProviderStatus.DEGRADED, state.status)
        assertEquals(null, state.uid)
        assertTrue(state.note.contains("重新激活"))
    }

    @Test
    fun `未安装 - NOT_INSTALLED（SHL-004 FR-001 保守）`() {
        val state = ProviderDetector.probe(
            variant = ShizukuVariant.AXMANAGER,
            installedPackage = false,
            binderAlive = false,
            authorized = false,
            uid = null,
        )
        assertEquals(ProviderStatus.NOT_INSTALLED, state.status)
        assertEquals(null, state.uid)
    }

    @Test
    fun `stub 共用包名形态 - binder 在而包不可见仍判 AVAILABLE`() {
        // Shevery 兼容存根以 moe.shizuku.privileged.api 出现的场景：
        // 管理器包不可见，但客户端通道照常工作 —— 按 binder 裁决。
        val state = ProviderDetector.probe(
            variant = ShizukuVariant.SHIZUKU,
            installedPackage = false,
            binderAlive = true,
            authorized = true,
            uid = 2000,
        )
        assertEquals(ProviderStatus.AVAILABLE, state.status)
        assertTrue(state.note.contains("stub 共用包名"))
    }

    // ── 静态能力面注册表（来源注释见 ProviderRegistry）────────────────

    @Test
    fun `Stellar 独有 follow-startup - 其余基线变体不虚标`() {
        assertTrue(ProviderRegistry.supports(ProviderId.STELLAR, ProviderCapability.FOLLOW_STARTUP))
        assertFalse(ProviderRegistry.supports(ProviderId.SHIZUKU, ProviderCapability.FOLLOW_STARTUP))
        assertFalse(ProviderRegistry.supports(ProviderId.SHEVERY, ProviderCapability.FOLLOW_STARTUP))
        assertFalse(ProviderRegistry.supports(ProviderId.AXMANAGER, ProviderCapability.FOLLOW_STARTUP))
        assertFalse(ProviderRegistry.supports(ProviderId.SHIZUKU_PLUS, ProviderCapability.FOLLOW_STARTUP))
        assertFalse(ProviderRegistry.supports(ProviderId.SUI, ProviderCapability.FOLLOW_STARTUP))
    }

    @Test
    fun `全部变体具备兼容基线三件套`() {
        val baseline = setOf(
            ProviderCapability.REMOTE_BINDER,
            ProviderCapability.USER_SERVICE,
            ProviderCapability.NEW_PROCESS,
        )
        ProviderId.entries.forEach { id ->
            val caps = requireNotNull(ProviderRegistry.caps[id]) { "$id 无能力面注册" }
            assertTrue("$id 缺基线能力", caps.containsAll(baseline))
        }
    }

    @Test
    fun `Stellar 还具备持久化能力 - 官方不具备`() {
        assertTrue(ProviderRegistry.supports(ProviderId.STELLAR, ProviderCapability.PERSISTENT_CONFIG))
        assertFalse(ProviderRegistry.supports(ProviderId.SHIZUKU, ProviderCapability.PERSISTENT_CONFIG))
    }

    // ── 排序：AVAILABLE 优先 - Stellar 次之 - Shevery - AxManager - 官方兜底 ──

    @Test
    fun `排序把可用放前 - 同可用级 Stellar 优先于官方`() {
        val available = ProviderState(ProviderId.SHIZUKU, ProviderStatus.AVAILABLE)
        val stellar = ProviderState(ProviderId.STELLAR, ProviderStatus.AVAILABLE)
        val degraded = ProviderState(ProviderId.SHEVERY, ProviderStatus.DEGRADED)
        val notInstalled = ProviderState(ProviderId.AXMANAGER, ProviderStatus.NOT_INSTALLED)
        val ordered = ProviderDetector.ordering(listOf(notInstalled, degraded, available, stellar))
        assertEquals(ProviderId.STELLAR, ordered[0].id)
        assertEquals(ProviderId.SHIZUKU, ordered[1].id)
        assertEquals(ProviderId.SHEVERY, ordered[2].id)
        assertEquals(ProviderId.AXMANAGER, ordered[3].id)
    }

    @Test
    fun `NEED_AUTH 不高于 AVAILABLE - 即便它是 Stellar`() {
        val needAuth = ProviderState(ProviderId.STELLAR, ProviderStatus.NEED_AUTH)
        val available = ProviderState(ProviderId.SHIZUKU, ProviderStatus.AVAILABLE)
        val ordered = ProviderDetector.ordering(listOf(needAuth, available))
        assertEquals(ProviderId.SHIZUKU, ordered[0].id)
    }

    // ── follow-startup 过滤（P2 重放引导的判定输入）────────────────────

    @Test
    fun `followStartupCapable 只收可用且形态支持的 Provider`() {
        val states = listOf(
            ProviderState(ProviderId.STELLAR, ProviderStatus.AVAILABLE),
            ProviderState(ProviderId.STELLAR, ProviderStatus.DEGRADED),
            ProviderState(ProviderId.SHIZUKU, ProviderStatus.AVAILABLE),
            ProviderState(ProviderId.SHEVERY, ProviderStatus.AVAILABLE),
        )
        val capable = ProviderDetector.followStartupCapable(states)
        assertEquals(1, capable.size)
        assertEquals(ProviderId.STELLAR, capable[0].id)
    }

    @Test
    fun `followStartupCapable 空态诚实返回空 - 不猜`() {
        assertTrue(ProviderDetector.followStartupCapable(emptyList()).isEmpty())
    }

    // ── 变体注册表：SHL-006 新增两项的包名锚点（克隆研究核实）──────────

    @Test
    fun `Stellar 与 AxManager 包名与独立 Provider 对齐官方源`() {
        assertEquals("roro.stellar.manager", ShizukuVariant.STELLAR.packageName)
        assertEquals("frb.axeron.manager", ShizukuVariant.AXMANAGER.packageName)
    }

    @Test
    fun `变体到 ProviderId 全表映射无孤儿`() {
        ShizukuVariant.entries.forEach { variant ->
            assertTrue("${variant.name} 缺 providerId 注册", ProviderRegistry.caps.containsKey(variant.providerId))
        }
    }
}
