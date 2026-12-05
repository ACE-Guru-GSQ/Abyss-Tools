package com.abyss.tools.feature.disguise

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 开机自动恢复决策内核单测（FEAT-027 FR-001）：opt-in × active × Shizuku
 * 授权 × 重试额度的全矩阵。纯 JVM（策略零 Android 依赖）。
 */
class DisguiseBootPolicyTest {

    // ── opt-in 是授权 + active 是事实，缺一不恢复 ────────────────────────

    @Test
    fun `未 opt-in 或停机前未运行都不恢复`() {
        val notOptedIn = DisguiseBootPolicy.decide(
            signalOptIn = false, signalActive = true,
            batteryOptIn = false, batteryActive = true,
            shizukuAuthorized = true, attempt = 1,
        )
        assertTrue(notOptedIn.actions.isEmpty())
        assertFalse(notOptedIn.retry)

        val notActive = DisguiseBootPolicy.decide(
            signalOptIn = true, signalActive = false,
            batteryOptIn = true, batteryActive = false,
            shizukuAuthorized = true, attempt = 1,
        )
        assertTrue(notActive.actions.isEmpty())
        assertFalse(notActive.retry)
    }

    @Test
    fun `opt-in 且在运行 - Shizuku 就绪即执行全部恢复动作`() {
        val decision = DisguiseBootPolicy.decide(
            signalOptIn = true, signalActive = true,
            batteryOptIn = true, batteryActive = true,
            shizukuAuthorized = true, attempt = 1,
        )
        assertEquals(
            listOf(BootRestoreAction.START_SIGNAL_OVERLAY, BootRestoreAction.REAPPLY_BATTERY),
            decision.actions,
        )
        assertFalse(decision.retry)
    }

    @Test
    fun `恢复动作按 opt-in 范围裁剪`() {
        val signalOnly = DisguiseBootPolicy.decide(
            signalOptIn = true, signalActive = true,
            batteryOptIn = false, batteryActive = true,
            shizukuAuthorized = true, attempt = 1,
        )
        assertEquals(listOf(BootRestoreAction.START_SIGNAL_OVERLAY), signalOnly.actions)

        val batteryOnly = DisguiseBootPolicy.decide(
            signalOptIn = true, signalActive = false,
            batteryOptIn = true, batteryActive = true,
            shizukuAuthorized = true, attempt = 1,
        )
        assertEquals(listOf(BootRestoreAction.REAPPLY_BATTERY), batteryOnly.actions)
    }

    // ── Shizuku 未就绪：递增重试至额度耗尽后放弃 ─────────────────────────

    @Test
    fun `Shizuku 未就绪且额度未尽 - 不执行只续约`() {
        val decision = DisguiseBootPolicy.decide(
            signalOptIn = true, signalActive = true,
            batteryOptIn = true, batteryActive = true,
            shizukuAuthorized = false, attempt = 1,
        )
        assertTrue(decision.actions.isEmpty())
        assertTrue(decision.retry)
    }

    @Test
    fun `重试额度耗尽（第 3 次仍不就绪）- 放弃不续约`() {
        val decision = DisguiseBootPolicy.decide(
            signalOptIn = true, signalActive = true,
            batteryOptIn = true, batteryActive = true,
            shizukuAuthorized = false, attempt = DisguiseBootPolicy.MAX_ATTEMPTS,
        )
        assertTrue(decision.actions.isEmpty())
        assertFalse(decision.retry)
    }

    // ── SHL-008：L1 门限重放（opt-in × applied 缺一不重放）────────────

    @Test
    fun `门限重放 - opt-in 且上次生效才进恢复动作`() {
        val decision = DisguiseBootPolicy.decide(
            signalOptIn = false, signalActive = false,
            batteryOptIn = false, batteryActive = false,
            shizukuAuthorized = true, attempt = 1,
            thresholdOptIn = true, thresholdApplied = true,
        )
        assertEquals(listOf(BootRestoreAction.REAPPLY_THRESHOLD), decision.actions)
    }

    @Test
    fun `门限重放 - 未 opt-in 或上次未生效都不重放`() {
        val notOptedIn = DisguiseBootPolicy.decide(
            signalOptIn = false, signalActive = false,
            batteryOptIn = false, batteryActive = false,
            shizukuAuthorized = true, attempt = 1,
            thresholdOptIn = false, thresholdApplied = true,
        )
        assertTrue(notOptedIn.actions.isEmpty())

        val notApplied = DisguiseBootPolicy.decide(
            signalOptIn = false, signalActive = false,
            batteryOptIn = false, batteryActive = false,
            shizukuAuthorized = true, attempt = 1,
            thresholdOptIn = true, thresholdApplied = false,
        )
        assertTrue(notApplied.actions.isEmpty())
    }

    @Test
    fun `既有调用点零破坏 - 门限参数缺省为不重放`() {
        // 既有四个参数的调用（阈值缺省）行为不变 —— 兼容性锚点。
        val legacy = DisguiseBootPolicy.decide(
            signalOptIn = true, signalActive = true,
            batteryOptIn = false, batteryActive = false,
            shizukuAuthorized = true, attempt = 1,
        )
        assertEquals(listOf(BootRestoreAction.START_SIGNAL_OVERLAY), legacy.actions)
    }

    @Test
    fun `重试间隔递增`() {
        assertEquals(60_000L, DisguiseBootPolicy.retryDelayMs(1))
        assertTrue(DisguiseBootPolicy.retryDelayMs(2) > DisguiseBootPolicy.retryDelayMs(1))
        assertTrue(DisguiseBootPolicy.retryDelayMs(3) > DisguiseBootPolicy.retryDelayMs(2))
    }

    // ── 开机链预算守门（自检加固：goAsync 十秒窗口）──────────────────────

    @Test
    fun `整批预算严格收在 goAsync 十秒窗口内且留出余量`() {
        // 官方广播指南：goAsync 接收器须「under 10 seconds」收尾 ——
        // 预算必须严格小于 10s，且留出收尾余量（≥ 2s）防边界击穿。
        assertTrue(DisguiseBootPolicy.BATCH_BUDGET_MS < 10_000L)
        assertTrue(DisguiseBootPolicy.BATCH_BUDGET_MS <= 8_000L)
    }

    @Test
    fun `单命令快速失败超时不超过整批预算`() {
        // 预算才是真上界：单命令超时若大于整批预算，预算逻辑形同虚设。
        assertTrue(DisguiseBootPolicy.PER_COMMAND_TIMEOUT_MS >= 1)
        assertTrue(DisguiseBootPolicy.PER_COMMAND_TIMEOUT_MS <= DisguiseBootPolicy.BATCH_BUDGET_MS)
    }
}
