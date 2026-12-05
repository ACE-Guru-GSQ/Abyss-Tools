package com.abyss.tools.feature.disguise

import com.abyss.tools.core.shell.ShellGateway
import com.abyss.tools.core.shell.ShellResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SHL-008 重放决策单测（纯 JVM）：opt-in × applied 语义 / 决策内核 /
 * ThresholdReplayCoordinator 写后回读裁决（假网关注入，零 Android 依赖）。
 */
class ThresholdReplayTest {

    @Test
    fun `重放条件 - opt-in 与 applied 缺一不重放`() {
        assertTrue(ThresholdReplayPolicy.shouldReplay(optIn = true, applied = true))
        assertFalse(ThresholdReplayPolicy.shouldReplay(optIn = false, applied = true))
        assertFalse(ThresholdReplayPolicy.shouldReplay(optIn = true, applied = false))
        assertFalse(ThresholdReplayPolicy.shouldReplay(optIn = false, applied = false))
    }

    @Test
    fun `重放挂点名稳定（诊断日志 tag）`() {
        assertEquals("threshold-replay", ThresholdReplayPolicy.REPLAY_TAG)
    }

    // ── 协调器：写后回读裁决（假网关）────────────────────────────────

    private fun gatewayReturning(vararg results: ShellResult): ShellGateway {
        val queue = ArrayDeque(results.toList())
        return ShellGateway { _ -> Result.success(queue.removeFirst()) }
    }

    private val ok = ShellResult(exitCode = 0, stdout = "", stderr = "")

    @Test
    fun `重放生效 - 写入成功且回读一致`() = runTest {
        val boost = com.abyss.tools.core.shell.SignalThresholdPolicy.BOOSTED_SSRSRP_THRESHOLDS
        val gateway = gatewayReturning(
            ok,
            ok.copy(stdout = com.abyss.tools.core.shell.SignalThresholdCommands.formatThresholds(boost)),
        )
        val outcome = ThresholdReplayCoordinator.replay(gateway)
        assertTrue(outcome.contains("重放生效"))
    }

    @Test
    fun `重放未生效 - OEM 回读旧值如实判定`() = runTest {
        val stale = com.abyss.tools.core.shell.SignalThresholdCommands.formatThresholds(
            com.abyss.tools.core.shell.SignalThresholdPolicy.DEFAULT_SSRSRP_THRESHOLDS,
        )
        val gateway = gatewayReturning(ok, ok.copy(stdout = stale))
        val outcome = ThresholdReplayCoordinator.replay(gateway)
        assertTrue(outcome.contains("重放未生效"))
    }

    @Test
    fun `重放失败 - 写入被拒（非零退出码）`() = runTest {
        val gateway = gatewayReturning(ShellResult(exitCode = 1, stdout = "", stderr = "reject"))
        val outcome = ThresholdReplayCoordinator.replay(gateway)
        assertTrue(outcome.contains("重放失败"))
    }
}
