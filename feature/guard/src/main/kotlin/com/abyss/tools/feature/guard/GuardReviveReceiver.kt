package com.abyss.tools.feature.guard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 闹钟兜底自愈接收器（AlarmManager 到期回调）。
 *
 * 与周期自愈任务 [GuardSentinelJob] 互补：任务被系统批量延后 / 合并时，闹钟
 * 提供另一条独立唤醒通道复查守护服务是否在线，不在则拉起。防抖统一由
 * [GuardSentinel.revive] 裁决，本接收器只做转发。
 */
class GuardReviveReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_REVIVE) return
        GuardSentinel.revive(context)
    }

    companion object {
        /** 自愈唤醒动作（[GuardSentinel] 的 PendingIntent 广播目标）。 */
        const val ACTION_REVIVE = "com.abyss.tools.guard.action.REVIVE"
    }
}
