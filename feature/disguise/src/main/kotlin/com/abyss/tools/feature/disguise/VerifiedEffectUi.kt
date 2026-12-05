package com.abyss.tools.feature.disguise

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.abyss.tools.core.common.diagnostics.DiagnosticsLog
import com.abyss.tools.core.designsystem.component.EffectScopeCard
import com.abyss.tools.core.shell.ActionPhase
import com.abyss.tools.core.shell.ActionRunner
import com.abyss.tools.core.shell.ActionSink
import com.abyss.tools.core.shell.EffectScope

/**
 * 生效态断言层的 UI 接线（SHL-009）：伪装四件套共用的
 *  - 诊断桥（ActionSink → DiagnosticsLog，复用既有诊断中心，不新建）；
 *  - [rememberVerifiedRunner] Composable 记忆化执行器；
 *  - [VerifiedScopeCard]：core:shell [EffectScope] → designsystem
 *    EffectScopeCard 的参数适配（分层纪律：designsystem 不依赖 core:shell）。
 *
 * 纯文案映射在 EffectStateTexts.kt（零 Compose 依赖，可单测）。
 */

/** 断言事件 → 既有诊断中心（Kind.EFFECT_VERIFY；级别按阶段与成败映射）。 */
private val diagnosticsSink = ActionSink { event ->
    val level = when {
        event.ok -> DiagnosticsLog.Level.INFO
        event.phase == ActionPhase.ROLLBACK -> DiagnosticsLog.Level.ERROR
        else -> DiagnosticsLog.Level.WARN
    }
    DiagnosticsLog.record(
        DiagnosticsLog.Kind.EFFECT_VERIFY,
        subject = event.actionId,
        message = "[${event.phase}] ${event.detail}",
        level = level,
    )
}

/** 伪装页共用的断言执行器（诊断自动落既有诊断中心）。 */
@Composable
internal fun rememberVerifiedRunner(): ActionRunner =
    remember { ActionRunner(sink = diagnosticsSink) }

/** EffectScope 声明卡（改了什么 / 谁看得见 / 何时失效 / 是否需守护）。 */
@Composable
internal fun VerifiedScopeCard(scope: EffectScope) {
    EffectScopeCard(
        target = scope.target,
        visibleTo = scope.visibleTo,
        invalidatedBy = scope.invalidatedBy.joinToString(" / "),
        needsGuard = scope.needsGuard,
    )
}
