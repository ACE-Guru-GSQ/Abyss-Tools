package com.abyss.tools.feature.disguise

import com.abyss.tools.core.shell.ShellGateway
import com.abyss.tools.core.shell.SignalThresholdCommands
import com.abyss.tools.core.shell.SignalThresholdPolicy

/**
 * L1 阈值重放编排（SHL-008 FR-003，v0.11.14）—— 纯 Kotlin 决策内核。
 *
 * 背景（克隆研究 §九 P2）：L1 门限是会话级（重启失效）。Stellar 的
 * `follow_stellar_startup`（服务伴随启动）让本 App 在 Stellar 服务启动时
 * 被唤醒 —— 把「重启失效」从投诉变成可解释行为：
 *  - 用户 opt-in「重启后重放」+ 上次已生效（`thresholdApplied` 落盘位）
 *    → 通道就绪时自动重放门限；
 *  - 无 Stellar 时走 BOOT_COMPLETED 挂点（DisguiseBootReceiver 既有
 *    递增间隔重试链路）—— 两条腿同一决策内核；
 *  - 重放后照旧走写后回读校验（fail-closed），未生效如实记录，绝不猜。
 *
 * 与 [DisguiseBootPolicy] 同构：决策纯函数化，执行编排薄壳。
 */
object ThresholdReplayPolicy {

    /**
     * 是否应当重放：opt-in（授权）× applied（上次生效的事实）缺一不重放。
     * 与 FEAT-027 的「opt-in 是授权，active 是事实」同一纪律。
     */
    fun shouldReplay(optIn: Boolean, applied: Boolean): Boolean = optIn && applied

    /** binder 刚送达时的重放挂点名（诊断日志 tag）。 */
    const val REPLAY_TAG = "threshold-replay"
}

/** 重放执行编排（binder 就绪 / 开机恢复链共用，写后回读校验内置）。 */
object ThresholdReplayCoordinator {

    /**
     * 重放门限覆盖：写 → 回读 → 裁决，返回人话结果（诊断日志直接消费）。
     * 任一步失败如实返回失败文案（fail-closed，绝不静默假装成功）。
     */
    suspend fun replay(gateway: ShellGateway): String {
        val boost = SignalThresholdPolicy.BOOSTED_SSRSRP_THRESHOLDS
        val write = gateway.exec(SignalThresholdCommands.setSsrsrpThresholds(boost))
        val written = write.getOrNull()
        if (written == null || !written.isSuccess) {
            return "重放失败：门限写入被系统拒绝"
        }
        val readBack = gateway.exec(SignalThresholdCommands.readSsrsrpThresholds()).getOrNull()
            ?.takeIf { it.isSuccess }?.stdout?.let { SignalThresholdCommands.parseThresholds(it) }
        return if (SignalThresholdCommands.verifyApplied(boost, readBack)) {
            "重放生效（会话级门限已重新写入并回读一致）"
        } else {
            "重放未生效：回读不一致（ROM 不读此门限）—— 已如实判定" // keep-text: 结果反馈（fail-closed 重放裁决）
        }
    }
}
