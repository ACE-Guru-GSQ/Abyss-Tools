package com.abyss.tools.feature.disguise

/**
 * 开机自动恢复决策（FEAT-027 FR-001「重启后按用户选择恢复」的纯 Kotlin
 * 决策内核，零 Android 依赖可单测）。
 *
 * 决策输入 = 各引擎「用户是否 opt-in 开机恢复」+「停机前是否在运行」
 * （opt-in 是授权，active 是事实，两者缺一不恢复）+ Shizuku 授权态 +
 * 当前尝试序号。
 *
 * 为什么有重试：BOOT_COMPLETED 时 Shizuku 服务大概率尚未就绪（无线调试
 * 激活往往要等用户解锁），立即执行只会全军失败 —— 递增间隔重试至多
 * [MAX_ATTEMPTS] 次，仍不就绪则放弃并如实记录（绝不静默假装恢复成功）。
 */
enum class BootRestoreAction {
    /** 按持久 spec 重启状态栏覆盖层。 */
    START_SIGNAL_OVERLAY,

    /** 重申电量伪装链（level / status / 拔电或充电源），按需拉起守护。 */
    REAPPLY_BATTERY,

    /** SHL-008：重放 L1 门限覆盖（写后回读校验内置，未生效如实记录）。 */
    REAPPLY_THRESHOLD,
}

data class BootRestoreDecision(
    val actions: List<BootRestoreAction>,
    /** true = 有待恢复项但 Shizuku 未就绪且重试额度未耗尽，调度下一次尝试。 */
    val retry: Boolean,
)

object DisguiseBootPolicy {

    /** Shizuku 未就绪时的最大尝试次数（间隔递增，约 1 / 2.5 / 4.5 分钟）。 */
    const val MAX_ATTEMPTS = 3

    /**
     * 单条伪装命令的快速失败超时（开机链路不该被长命令拖住）。
     */
    const val PER_COMMAND_TIMEOUT_MS: Long = 5_000

    /**
     * 开机链整批总预算（自检加固）：广播接收器 goAsync 的官方红线是
     * 「under 10 seconds」（官方广播指南）—— 逐条命令超时的单纯累加
     * （最坏 4 条 × 5s = 20s）会击穿窗口触发 ANR / 进程回收。预算 8s，
     * 留 2s 收尾余量；预算耗尽即停止发起新命令并如实计失败。
     */
    const val BATCH_BUDGET_MS: Long = 8_000

    /**
     * @param attempt 本次尝试序号（1-based；BOOT_COMPLETED 后的第一次调度 = 1）。
     */
    fun decide(
        signalOptIn: Boolean,
        signalActive: Boolean,
        batteryOptIn: Boolean,
        batteryActive: Boolean,
        shizukuAuthorized: Boolean,
        attempt: Int,
        thresholdOptIn: Boolean = false,
        thresholdApplied: Boolean = false,
    ): BootRestoreDecision {
        val actions = buildList {
            if (signalOptIn && signalActive) add(BootRestoreAction.START_SIGNAL_OVERLAY)
            if (batteryOptIn && batteryActive) add(BootRestoreAction.REAPPLY_BATTERY)
            // SHL-008：opt-in（授权）× applied（事实）缺一不重放 —— 与
            // ThresholdReplayPolicy.shouldReplay 同判（此处直接内联，避免
            // 决策内核对编排层的新依赖）。
            if (thresholdOptIn && thresholdApplied) add(BootRestoreAction.REAPPLY_THRESHOLD)
        }
        if (actions.isEmpty()) return BootRestoreDecision(emptyList(), retry = false)
        if (shizukuAuthorized) return BootRestoreDecision(actions, retry = false)
        return BootRestoreDecision(emptyList(), retry = attempt < MAX_ATTEMPTS)
    }

    /** 第 [attempt] 次尝试未就绪后的下一次重试延迟（毫秒，递增）。 */
    fun retryDelayMs(attempt: Int): Long = when (attempt) {
        1 -> 60_000L
        2 -> 150_000L
        else -> 270_000L
    }
}
