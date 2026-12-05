package com.abyss.tools.feature.disguise

import com.abyss.tools.core.designsystem.component.EffectBadgeTone
import com.abyss.tools.core.shell.EffectState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 生效态 → UI 文案 / 徽章语气的纯映射（SHL-009，可纯 JVM 单测）。
 *
 * 纪律：[EffectState.Applied] 之外一律不得映射出绿色「已生效」语气 ——
 * Reverted 是「系统没收下，已回滚」，Blocked 是「下发层失败」，
 * ProfileOnly 是「只产出档案，无消费方」，三者都不是成功。
 */

/** 生效态 → 徽章语气（APPLIED 之外一律不得用绿色「已生效」呈现）。 */
internal fun EffectState<*>.badgeTone(): EffectBadgeTone = when (this) {
    is EffectState.Applied -> EffectBadgeTone.APPLIED
    is EffectState.Reverted -> EffectBadgeTone.REVERTED
    is EffectState.Blocked -> EffectBadgeTone.BLOCKED
    is EffectState.ProfileOnly -> EffectBadgeTone.PROFILE_ONLY
}

/** 非成功态的一行人话（Applied 返回 null —— 成功文案由各页按上下文组织）。 */
internal fun EffectState<*>.failureHeadline(): String? = when (this) {
    is EffectState.Reverted -> reason
    is EffectState.Blocked -> error.humanMessage
    is EffectState.ProfileOnly -> note
    is EffectState.Applied -> null
}

/** 非成功态的技术细节（诊断回执摘要，随反馈条展示）。 */
internal fun EffectState<*>.failureDetail(): String? = when (this) {
    is EffectState.Reverted -> raw
    is EffectState.Blocked -> error.technicalDetail
    is EffectState.ProfileOnly -> null
    is EffectState.Applied -> null
}

/** 断言时刻的 HH:mm:ss（徽章「读回一致 · 16:20:05」）。 */
private val TIME_FORMAT = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue() = SimpleDateFormat("HH:mm:ss", Locale.US)
}

internal fun formatVerifiedAt(verifiedAtMs: Long): String =
    TIME_FORMAT.get()!!.format(Date(verifiedAtMs))
