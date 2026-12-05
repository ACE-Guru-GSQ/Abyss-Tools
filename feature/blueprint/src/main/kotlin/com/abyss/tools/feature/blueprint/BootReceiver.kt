package com.abyss.tools.feature.blueprint

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 开机接收器：RECEIVE_BOOT_COMPLETED → 两件事。
 *  1. 把所有带 schedule 的蓝图重新排上闹钟（AlarmManager 闹钟不随重启
 *     存活，这里是调度不丢的兜底）；
 *  2. N-BP-002（FR-005）：执行所有带 BOOT 触发器的「事件蓝图」—— 开机触发
 *     统一走本接收器，不新增重复接收器。
 *
 * 纪律：读 filesDir 蓝图目录（少量小 JSON 文件）+ 重排闹钟；开机触发部分经
 * goAsync + 独立协程执行（try/finally 恒收尾），与 ScheduleAlarmReceiver 同构。
 * 不持有任何 Compose 状态、不启前台服务。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return

        // 1) 定时调度重排（AlarmManager 闹钟不随重启存活）
        val store = BlueprintStore.create(context)
        store.loadAll().blueprints.forEach { manifest ->
            manifest.schedule?.let { schedule ->
                ScheduleAlarmReceiver.scheduleNext(context, manifest.id, schedule)
            }
        }

        // 2) N-BP-002 开机事件触发（复用本接收器，FR-005）
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                runTriggeredBlueprints(store, TriggerEvent(TriggerType.BOOT))
            } finally {
                pendingResult.finish()
            }
        }
    }
}
