package com.abyss.tools.feature.guard

/**
 * 自保护档位决策（纯 Kotlin，零 Android 依赖 —— 可单测）。
 *
 * 深渊护盾「让病毒杀不掉」的分级：
 *  - 标准档：前台常驻 + START_STICKY + 任务移除回拉 + 开机自愈（基础层）；
 *  - 极限档：在标准档之上叠加 周期自愈任务 + 闹钟兜底 + 多广播自愈 + 跨进程守卫。
 *
 * 本对象只做「档位 → 保活手段」的纯决策与防抖判定，系统 API 编排在
 * [GuardSentinel]（Android 侧），把决策从平台调用里剥离出来便于穷举单测。
 *
 * 诚实边界（见 FEAT-043 §2）：以上手段可对抗普通后台清理、单进程强杀、
 * 重启；但系统级 `am force-stop <本应用>` 之后 Android 禁止自启，且会注销
 * 本应用已登记的 Job / Alarm —— 免 Root 无解，不宣称「绝对杀不死」。
 */
object GuardSelfProtect {

    /** 标准档位标识（缺省）。 */
    const val LEVEL_STANDARD = "standard"

    /** 极限档位标识。 */
    const val LEVEL_MAXIMUM = "maximum"

    /** 周期自愈任务周期（JobScheduler 平台下限 15 分钟）。 */
    const val JOB_INTERVAL_MS = 15 * 60 * 1000L

    /** 闹钟兜底复查周期（略长于任务，避免过密唤醒）。 */
    const val ALARM_INTERVAL_MS = 20 * 60 * 1000L

    /** 自愈拉起的最小间隔（防抖：多通道同时命中时不抖动拉起）。 */
    const val MIN_REVIVE_GAP_MS = 1_500L

    /** 守护服务被销毁后延迟回拉的间隔。 */
    const val REVIVE_DELAY_MS = 1_500L

    /** JobScheduler 任务 id（应用内唯一）。 */
    const val JOB_ID = 0x4111

    /** 保活手段组合（档位决策结果）。 */
    data class RevivePlan(
        val usePeriodicJob: Boolean,
        val useAlarmFallback: Boolean,
        val useMultiBroadcast: Boolean,
        val useCrossProcessGuard: Boolean,
    )

    /** 档位 → 保活手段。未知档位一律退化为标准档（fail-safe，绝不静默升档）。 */
    fun planFor(level: String): RevivePlan = when (level) {
        LEVEL_MAXIMUM -> RevivePlan(
            usePeriodicJob = true,
            useAlarmFallback = true,
            useMultiBroadcast = true,
            useCrossProcessGuard = true,
        )
        else -> RevivePlan(
            usePeriodicJob = false,
            useAlarmFallback = false,
            useMultiBroadcast = false,
            useCrossProcessGuard = false,
        )
    }

    /** 归一化档位标识（非法值收敛为标准档）。 */
    fun normalizeLevel(level: String?): String =
        if (level == LEVEL_MAXIMUM) LEVEL_MAXIMUM else LEVEL_STANDARD

    /** 防抖：距上次自愈已达最小间隔才允许再次拉起。 */
    fun shouldRevive(nowMs: Long, lastReviveMs: Long, minGapMs: Long = MIN_REVIVE_GAP_MS): Boolean =
        nowMs - lastReviveMs >= minGapMs

    /** 档位中文标签（UI 复用）。 */
    fun levelLabel(level: String): String = when (level) {
        LEVEL_MAXIMUM -> "极限"
        else -> "标准"
    }
}
