package com.abyss.tools.core.shell

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.cancellation.CancellationException

/**
 * ActionRunner 执行语义单测（SHL-009）：apply → wait → verify → 回滚。
 * runTest 虚拟时钟下 delay 不真等，两次读回窗口仍按序触发。
 */
class ActionRunnerTest {

    private fun scope(needsGuard: Boolean = false) = EffectScope(
        target = "测试目标",
        visibleTo = "测试可见范围",
        invalidatedBy = setOf("重启", "ROM 回写"),
        needsGuard = needsGuard,
        honestLabel = "测试诚实标注",
    )

    @Test
    fun `apply 失败立即 Blocked 且不读回不回滚`() = runTest {
        var verified = 0
        var rolledBack = 0
        val action = VerifiedAction(
            id = "test.apply-fail",
            scope = scope(),
            apply = { throw IllegalStateException("Shizuku 未就绪") },
            verify = { verified++; "never" },
            rollback = { rolledBack++ },
        )
        val state = ActionRunner(verifyDelaysMs = listOf(1L)).run(action)

        assertTrue(state is EffectState.Blocked)
        state as EffectState.Blocked
        assertEquals(ActionRunner.CODE_APPLY_FAILED, state.error.code)
        assertEquals(0, verified)
        assertEquals(0, rolledBack)
    }

    @Test
    fun `首次读回一致即 Applied 并透出 scope`() = runTest {
        val guardScope = scope(needsGuard = true)
        val action = VerifiedAction(
            id = "test.verify-ok",
            scope = guardScope,
            apply = {},
            verify = { 85 },
            rollback = {},
        )
        val state = ActionRunner(verifyDelaysMs = listOf(10L, 20L)).run(action)

        assertTrue(state is EffectState.Applied)
        state as EffectState.Applied
        assertEquals(85, state.value)
        assertTrue(state.verifiedAtMs >= 0)
        assertEquals(guardScope, state.scope)
    }

    @Test
    fun `首次不一致第二次一致仍算 Applied（OEM 秒级回写窗口）`() = runTest {
        var reads = 0
        val action = VerifiedAction(
            id = "test.verify-retry",
            scope = scope(),
            apply = {},
            verify = { if (reads++ == 0) null else "recovered" },
            rollback = {},
        )
        val state = ActionRunner(verifyDelaysMs = listOf(10L, 20L)).run(action)

        assertTrue(state is EffectState.Applied)
        assertEquals("recovered", (state as EffectState.Applied).value)
    }

    @Test
    fun `读回全不一致则回滚并 Reverted（含人话与失效条件）`() = runTest {
        var rolledBack = 0
        val action = VerifiedAction(
            id = "test.verify-fail",
            scope = scope(),
            apply = {},
            verify = { null },
            rollback = { rolledBack++ },
        )
        val state = ActionRunner(verifyDelaysMs = listOf(10L, 20L)).run(action)

        assertTrue(state is EffectState.Reverted)
        state as EffectState.Reverted
        assertTrue(state.reason.contains("重启"))
        assertTrue(state.reason.contains("已自动回滚"))
        assertEquals(1, rolledBack)
    }

    @Test
    fun `verify 抛异常按读不到处理（runCatching 绝不把异常当成功）`() = runTest {
        val action = VerifiedAction(
            id = "test.verify-throws",
            scope = scope(),
            apply = {},
            verify = { throw SecurityException("读回被拒") },
            rollback = {},
        )
        val state = ActionRunner(verifyDelaysMs = listOf(1L, 1L)).run(action)

        assertTrue(state is EffectState.Reverted)
    }

    @Test
    fun `expect 判定不通过等同读回不一致（读回值存在但与期望不符）`() = runTest {
        var rolledBack = 0
        val action = VerifiedAction(
            id = "test.expect-fail",
            scope = scope(),
            apply = {},
            verify = { "rom-rewritten-value" },
            rollback = { rolledBack++ },
            expect = { it == "expected" },
        )
        val state = ActionRunner(verifyDelaysMs = listOf(1L, 1L)).run(action)

        assertTrue(state is EffectState.Reverted)
        assertEquals(1, rolledBack)
    }

    @Test
    fun `回滚抛异常不掩盖 Reverted 本身（状态仍如实上报）`() = runTest {
        val action = VerifiedAction(
            id = "test.rollback-throws",
            scope = scope(),
            apply = {},
            verify = { null },
            rollback = { throw IllegalStateException("回滚也失败") },
        )
        val state = ActionRunner(verifyDelaysMs = listOf(1L)).run(action)

        assertTrue(state is EffectState.Reverted)
    }

    @Test
    fun `apply 抛 CancellationException 不被吞成 Blocked（协程取消穿透）`() = runTest {
        val action = VerifiedAction(
            id = "test.cancelled",
            scope = scope(),
            apply = { throw CancellationException("调用方取消") },
            verify = { null },
            rollback = {},
        )
        var cancelled = false
        try {
            ActionRunner(verifyDelaysMs = listOf(1L)).run(action)
        } catch (e: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
    }

    @Test
    fun `诊断事件按阶段落 sink（APPLY 成功 + VERIFY 两次失败 + ROLLBACK）`() = runTest {
        val events = mutableListOf<ActionEvent>()
        val sink = ActionSink { events.add(it) }
        val action = VerifiedAction(
            id = "test.sink",
            scope = scope(),
            apply = {},
            verify = { null },
            rollback = {},
        )
        ActionRunner(sink = sink, verifyDelaysMs = listOf(1L, 1L)).run(action)

        val phases = events.map { it.phase to it.ok }
        assertEquals(
            listOf(
                (ActionPhase.APPLY to true),
                (ActionPhase.VERIFY to false),
                (ActionPhase.VERIFY to false),
                (ActionPhase.ROLLBACK to true),
            ),
            phases,
        )
        assertTrue(events.all { it.actionId == "test.sink" })
    }

    @Test
    fun `VerifiedAction 空 id 构造即拒（诊断归档键不能为空）`() {
        try {
            VerifiedAction(
                id = "  ",
                scope = scope(),
                apply = {},
                verify = { null },
                rollback = {},
            )
            throw AssertionError("空白 id 应被 require 拒绝")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("id"))
        }
    }

    @Test
    fun `EffectScope 失效条件为空即拒（声称永不失效 = 撒谎）`() {
        try {
            EffectScope(
                target = "t",
                visibleTo = "v",
                invalidatedBy = emptySet(),
                needsGuard = false,
                honestLabel = "h",
            )
            throw AssertionError("空失效条件应被 require 拒绝")
        } catch (expected: IllegalArgumentException) {
            // expected
        }
    }
}
