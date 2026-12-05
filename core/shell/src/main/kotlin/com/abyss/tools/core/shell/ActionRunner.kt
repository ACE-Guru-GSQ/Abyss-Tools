package com.abyss.tools.core.shell

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * VerifiedAction 执行器（SHL-009，方案 A.3）。
 *
 * 执行语义（apply → wait → verify → 失败重试 → 回滚 + 人话原因）：
 *  ① apply 抛异常 / Result.failure → [EffectState.Blocked]（E_APPLY）；
 *  ② 短延迟后读回断言（OEM 回写通常发生在秒级，300ms 首验 + 1200ms 复验）；
 *     读回非空且 expect 通过 → [EffectState.Applied]；
 *  ③ 两次读回均不一致 → 自动 rollback → [EffectState.Reverted]——
 *     **绝不静默当作成功**（方案原话），也不把半生效状态留在系统里。
 *
 * 守护（scope.needsGuard）不由本类承担：守护是长时 FGS 职责
 * （BatteryGuardService 等），执行器只负责单次动作的生效态裁决；
 * needsGuard 经 [EffectState.Applied.scope] 透出给 UI 决定是否拉起守护。
 *
 * 协程纪律：调用方取消（[CancellationException]）一律穿透，绝不吞成
 * Blocked / Reverted —— 取消不是失败。
 *
 * 工程纪律：纯 Kotlin 零 Android 依赖；诊断经 [ActionSink] 接口外抛
 * （对齐 ApkInstallGateway 的隔离模式），由 app 层桥接 DiagnosticsLog，
 * core:shell 不依赖 core:common。
 */

/** 断言时间线的阶段（诊断中心按「actionId + phase + ok」归档四元组）。 */
enum class ActionPhase { APPLY, VERIFY, ROLLBACK }

/** 一条断言事件（命令 + 阶段 + 结果 + 细节，方案 A.5.4 的诊断四元组载体）。 */
data class ActionEvent(
    val actionId: String,
    val phase: ActionPhase,
    val ok: Boolean,
    val detail: String,
)

/** 诊断出口：app 层桥接到 DiagnosticsLog；默认丢弃（单测 / 纯内核场景）。 */
fun interface ActionSink {
    fun record(event: ActionEvent)

    companion object {
        val NOOP: ActionSink = ActionSink {}
    }
}

class ActionRunner(
    private val sink: ActionSink = ActionSink.NOOP,
    private val clock: () -> Long = System::currentTimeMillis,
    /** 每次读回断言前的延迟序列（最后一个元素后仍失败 → 回滚）。 */
    private val verifyDelaysMs: List<Long> = DEFAULT_VERIFY_DELAYS_MS,
) {
    init {
        require(verifyDelaysMs.isNotEmpty()) { "verifyDelaysMs 不能为空：至少一次读回断言" }
    }

    suspend fun <T> run(action: VerifiedAction<T>): EffectState<T> {
        val startedAt = clock()
        // ① 下发
        val applied = runCatchingKeepCancellation { action.apply() }
        if (applied.isFailure) {
            val cause = applied.exceptionOrNull()
            sink.record(
                ActionEvent(
                    action.id, ActionPhase.APPLY, ok = false,
                    detail = cause?.toString() ?: "unknown",
                ),
            )
            return EffectState.Blocked(
                ActionError(
                    code = CODE_APPLY_FAILED,
                    humanMessage = "命令下发失败（Shizuku 未就绪或系统拒绝），详见诊断中心",
                    technicalDetail = cause?.message,
                ),
                action.scope,
            )
        }
        sink.record(
            ActionEvent(action.id, ActionPhase.APPLY, ok = true, detail = "下发成功，等待读回断言"),
        )

        // ② 读回断言：verify 抛异常按「读不到」处理（绝不猜）
        for ((attempt, delayMs) in verifyDelaysMs.withIndex()) {
            delay(delayMs)
            val actual = runCatchingKeepCancellation { action.verify() }.getOrNull()
            if (actual != null && action.expect(actual)) {
                sink.record(
                    ActionEvent(
                        action.id, ActionPhase.VERIFY, ok = true,
                        detail = "attempt=$attempt 读回一致 value=$actual",
                    ),
                )
                return EffectState.Applied(actual, clock(), action.scope)
            }
            sink.record(
                ActionEvent(
                    action.id, ActionPhase.VERIFY, ok = false,
                    detail = "attempt=$attempt 读回不一致 value=$actual",
                ),
            )
        }

        // ③ 回滚 + 人话（回滚失败也记录，但不掩盖读回失败本身）
        val rolledBack = runCatchingKeepCancellation { action.rollback() }
        sink.record(
            ActionEvent(
                action.id, ActionPhase.ROLLBACK, ok = rolledBack.isSuccess,
                detail = rolledBack.exceptionOrNull()?.toString() ?: "回滚完成",
            ),
        )
        val invalidatedBy = action.scope.invalidatedBy.joinToString(" / ")
        return EffectState.Reverted(
            reason = "系统未接受本次变更（常见于 $invalidatedBy），已自动回滚",
            raw = "耗时 ${clock() - startedAt}ms",
            action.scope,
        )
    }

    /**
     * runCatching 但协程取消穿透：取消不是失败，吞掉会让调用方在已取消的
     * 协程里继续走 UI 分支（与「绝不静默失败」同一纪律的反面）。内联形式
     * 让 suspend lambda（apply / verify / rollback）在调用方挂起上下文执行。
     */
    private inline fun <T> runCatchingKeepCancellation(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (t: Throwable) {
        Result.failure(t)
    }

    companion object {
        /** OEM 回写通常发生在秒级：300ms 首验 + 1200ms 复验（方案 A.3 定值）。 */
        val DEFAULT_VERIFY_DELAYS_MS: List<Long> = listOf(300L, 1200L)

        const val CODE_APPLY_FAILED = "E_APPLY"
    }
}
