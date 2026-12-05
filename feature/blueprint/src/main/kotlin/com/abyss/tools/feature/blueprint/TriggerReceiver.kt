package com.abyss.tools.feature.blueprint

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import com.abyss.tools.core.shell.ShizukuShellGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * N-BP-002 事件触发接收器（Android 侧薄壳）。
 *
 * 把系统广播化为 [TriggerEvent]（映射表见 [TriggerActions]），交给纯 JVM 判定
 * 内核（[TriggerArbiter] / [TriggerMatcher] / [TriggerCooldownGate]），命中即经
 * [BlueprintEngine] 执行。生命周期与 [ScheduleAlarmReceiver] 同构：goAsync +
 * 独立协程，try/finally 恒收尾，不持有 Compose 状态、不泄漏。
 *
 * 注册义务分两半（Android 8.0 / API 26 隐式广播限制，官方「隐式广播例外情况」）：
 *  - **清单静态**：只放系统豁免广播 —— 卸载走 `ACTION_PACKAGE_FULLY_REMOVED`
 *    （`ACTION_PACKAGE_REMOVED` 属非豁免，清单恒不投递，本版不用）；开机由
 *    [BootReceiver] 承接（FR-005，不新增重复接收器）；
 *  - **进程内动态**：充电 / 电量 / 安装均非豁免，必须由 [register] 动态注册才
 *    收得到 —— 代价是仅应用进程存活期间有效（不引入常驻前台服务换取该覆盖）。
 * 清单里对非豁免广播的静态声明不报错但永不投递，故本版清单只列豁免项。
 *
 * 诚实边界：goAsync 窗口约 10 秒（与定时执行同款约束）；冷却窗口为进程内记忆
 * （进程重启即重置 —— 「一次且不重复」保证的是同一窗口内不重复触发）。
 */
class TriggerReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val event = TriggerActions.toEvent(
            action = intent.action,
            dataPackage = intent.data?.schemeSpecificPart,
            batteryPercent = batteryPercent(context),
        ) ?: return
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                runTriggeredBlueprints(BlueprintStore.create(context), event)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {

        /** 事件冷却窗口（60 秒）：防广播风暴重复执行同一蓝图（FR-003）。 */
        const val COOLDOWN_MILLIS = 60_000L

        /** 已注册实例（进程内单例；重复 [register] 零副作用）。 */
        @Volatile
        private var registered: TriggerReceiver? = null

        /**
         * 动态注册非豁免广播接收器（充电 / 电量 / 安装）。幂等，由宿主
         * `Application.onCreate` 调用一次即可覆盖整个进程生命周期。
         *
         * 用 `RECEIVER_EXPORTED` 而非 `RECEIVER_NOT_EXPORTED`：充电 / 电量 / 安装
         * 广播由系统（system_server 等特权身份）发出，属「其他身份」来源，非导出会
         * 直接漏收。最坏情况是第三方伪造这几个 action 触发一次本地蓝图（无法借此
         * 越权执行额外动作），以换取系统事件必达 —— 取舍取必达。
         */
        fun register(context: Context) {
            if (registered != null) return
            synchronized(this) {
                if (registered != null) return
                val receiver = TriggerReceiver()
                val filter = IntentFilter().apply {
                    TriggerActions.dynamicActions.forEach { addAction(it) }
                }
                ContextCompat.registerReceiver(
                    context.applicationContext,
                    receiver,
                    filter,
                    ContextCompat.RECEIVER_EXPORTED,
                )
                registered = receiver
            }
        }

        /** 当前电量（0..100）；取不到 → null（有阈值的触发器因此不命中，绝不猜测）。 */
        private fun batteryPercent(context: Context): Int? {
            val manager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val level = manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: return null
            return level.takeIf { it in 1..100 }
        }
    }
}

/** 进程内冷却闸（跨多次接收器回调共用；进程重启即重置）。 */
private val triggerCooldownGate = TriggerCooldownGate(TriggerReceiver.COOLDOWN_MILLIS)

/**
 * 执行本次事件命中的事件蓝图（两个接收器共用：TriggerReceiver + BootReceiver 的开机事件）。
 *
 * 跳过被冷却闸拦下 / 类型不命中的蓝图；逐条经 [BlueprintEngine] 执行并落盘执行历史
 * （与定时执行同款 fail-closed：通道失败记人话原因，绝不静默跳过或假装成功）。
 */
internal suspend fun runTriggeredBlueprints(store: BlueprintStore, event: TriggerEvent) {
    val armed = TriggerArbiter.armed(store.loadAll().blueprints)
    val now = System.currentTimeMillis()
    for (manifest in TriggerArbiter.triggered(armed, event)) {
        if (!triggerCooldownGate.shouldFire(manifest.id, event.type, now)) continue
        val run = try {
            BlueprintEngine.execute(
                manifest,
                ShizukuShellGateway(),
                // N-BP-001：子蓝图解析器与前台执行同源（loadById）
                resolver = { id -> store.loadById(id) },
            )
        } catch (e: Exception) {
            channelFailureRun(manifest, e.message ?: e.javaClass.simpleName)
        }
        store.appendRun(run)
    }
}

/** 通道直接建立失败（连步骤都没跑起来）时的整链失败记录。 */
private fun channelFailureRun(manifest: BlueprintManifest, reason: String): BlueprintRun =
    BlueprintRun(
        blueprintId = manifest.id,
        startedAt = System.currentTimeMillis(),
        totalMs = 0,
        success = false,
        results = manifest.steps.mapIndexed { index, step ->
            StepResult(
                index = index,
                type = step.type,
                ok = false,
                message = "命令通道建立失败：$reason",
            )
        },
    )
