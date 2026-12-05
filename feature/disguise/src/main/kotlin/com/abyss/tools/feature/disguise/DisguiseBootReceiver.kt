package com.abyss.tools.feature.disguise

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.abyss.tools.core.common.diagnostics.DiagnosticsLog
import com.abyss.tools.core.shell.BatteryCommands
import com.abyss.tools.core.shell.ShellExecOptions
import com.abyss.tools.core.shell.ShizukuMonitor
import com.abyss.tools.core.shell.ShizukuShellGateway
import com.abyss.tools.core.shell.ShizukuStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 伪装开机自动恢复接收器（FEAT-027 FR-001 落地，v0.11.0）。
 *
 * 两条腿：
 *  1. BOOT_COMPLETED → 落一次「延迟尝试」闹钟（setAndAllowWhileIdle：
 *     允许 Doze 中唤醒、免精确闹钟权限）—— 立即执行无意义，Shizuku 在
 *     开机早期必然未就绪；
 *  2. 尝试动作（自定义 action）→ goAsync 后台协程跑 [DisguiseBootPolicy]
 *     决策：Shizuku 就绪 → 执行恢复；未就绪且额度未尽 → 递增间隔续约；
 *     额度耗尽 → DiagnosticsLog 如实记录放弃（绝不静默假装成功）。
 *
 * 恢复范围（诚实边界，UI 明示）：信号覆盖层 / 电量伪装（重申链 + 按守护
 * 偏好拉起守护）；机型伪装（device_name 本就持久）与定位伪装
 * （START_NOT_STICKY 诚实语义 + mock_location 重授权需交互）不参与。
 *
 * FGS 起跑语境：BOOT_COMPLETED / AlarmManager 广播处理期应用在系统临时
 * 白名单上，startForegroundService 合法（targetSdk 28 无 FGS 类型前置）。
 */
class DisguiseBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> scheduleAttempt(appContext, attempt = 1)
            ACTION_RESTORE_ATTEMPT -> {
                val attempt = intent.getIntExtra(EXTRA_ATTEMPT, 1)
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        attemptRestore(appContext, attempt)
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }

    private fun scheduleAttempt(context: Context, attempt: Int) {
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val triggerAt = System.currentTimeMillis() + DisguiseBootPolicy.retryDelayMs(attempt)
        // RTC_WAKEUP 与 retryDelayMs 的毫秒口径一致；setAndAllowWhileIdle 免
        // 精确闹钟权限（恢复是尽力而为的便利功能，不需要闹钟级确定性）。
        alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, attemptPendingIntent(context, attempt))
        DiagnosticsLog.info(
            DiagnosticsLog.Kind.SHIZUKU,
            "boot-restore",
            "已调度开机恢复第 $attempt 次尝试（+${DisguiseBootPolicy.retryDelayMs(attempt) / 1000}s）",
        )
    }

    private fun attemptPendingIntent(context: Context, attempt: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            attempt,
            Intent(context, DisguiseBootReceiver::class.java)
                .setAction(ACTION_RESTORE_ATTEMPT)
                .putExtra(EXTRA_ATTEMPT, attempt),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private suspend fun attemptRestore(context: Context, attempt: Int) {
        val settings = DisguiseSettings(context)
        val authorized = (ShizukuMonitor.current() as? ShizukuStatus.Running)?.authorized == true
        val decision = DisguiseBootPolicy.decide(
            signalOptIn = settings.signalRestoreOnBoot,
            signalActive = settings.signalActive,
            batteryOptIn = settings.batteryRestoreOnBoot,
            batteryActive = settings.batterySpoofActive,
            shizukuAuthorized = authorized,
            attempt = attempt,
            thresholdOptIn = settings.thresholdReplayOnBoot,
            thresholdApplied = settings.thresholdApplied,
        )
        when {
            decision.actions.isEmpty() && decision.retry -> {
                DiagnosticsLog.info(
                    DiagnosticsLog.Kind.SHIZUKU,
                    "boot-restore",
                    "第 $attempt 次尝试：Shizuku 未就绪，递增间隔续约",
                )
                scheduleAttempt(context, attempt + 1)
            }

            decision.actions.isEmpty() -> {
                DiagnosticsLog.warn(
                    DiagnosticsLog.Kind.SHIZUKU,
                    "boot-restore",
                    "开机恢复放弃（Shizuku 连续 $attempt 次未就绪，或无待恢复项）",
                )
            }

            else -> {
                if (BootRestoreAction.START_SIGNAL_OVERLAY in decision.actions) {
                    SignalOverlayService.start(context, settings.signalSpec)
                }
                if (BootRestoreAction.REAPPLY_BATTERY in decision.actions) {
                    reapplyBattery(context, settings)
                }
                // SHL-008：L1 门限重放（写后回读校验内置；结果如实入诊断日志）。
                if (BootRestoreAction.REAPPLY_THRESHOLD in decision.actions) {
                    val outcome = ThresholdReplayCoordinator.replay(ShizukuShellGateway.shared)
                    DiagnosticsLog.info(
                        DiagnosticsLog.Kind.SHIZUKU,
                        ThresholdReplayPolicy.REPLAY_TAG,
                        outcome,
                    )
                }
                DiagnosticsLog.info(
                    DiagnosticsLog.Kind.SHIZUKU,
                    "boot-restore",
                    "开机恢复执行：${decision.actions}",
                )
            }
        }
    }

    /**
     * 电量伪装重申（快速失败 + 整批总预算：批量命令逐条超时的单纯累加
     * （最坏 4 条 × 5s = 20s）会击穿 goAsync 的十秒窗口 —— 官方广播指南
     * 要求接收器在 10s 内收尾。每条命令的超时取「单命令上限 × 批量
     * 剩余预算」的较小值，预算耗尽即停止发起新命令并如实计失败；部分
     * 失败如实入日志，绝不假装成功）。成功后按守护偏好拉起持续保持。
     */
    private suspend fun reapplyBattery(context: Context, settings: DisguiseSettings) {
        val gateway = ShizukuShellGateway.shared
        val commands = buildList {
            add(BatteryCommands.setLevel(settings.batteryLevel))
            add(BatteryCommands.setStatus(settings.batteryStatus))
            if (settings.batteryUnplug) {
                add(BatteryCommands.unplug())
            } else {
                add(BatteryCommands.setAc(settings.batteryAc))
                add(BatteryCommands.setUsb(settings.batteryUsb))
            }
        }
        // elapsedRealtime：单调钟，不受用户改系统时间影响（开机链路基准）。
        val deadline = SystemClock.elapsedRealtime() + DisguiseBootPolicy.BATCH_BUDGET_MS
        var ok = 0
        var fail = 0
        commands.forEach { command ->
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= 0) {
                fail++ // 预算耗尽：不再发起新命令，余下如实计失败（绝不静默跳过）
                return@forEach
            }
            val options = ShellExecOptions(
                timeoutMs = minOf(DisguiseBootPolicy.PER_COMMAND_TIMEOUT_MS, remaining),
                maxStreamBytes = 64 * 1024,
            )
            gateway.exec(command, options).fold(
                onSuccess = { result -> if (result.isSuccess) ok++ else fail++ },
                onFailure = { fail++ },
            )
        }
        DiagnosticsLog.info(
            DiagnosticsLog.Kind.SHIZUKU,
            "boot-restore",
            "电量伪装重申：成功 $ok / 失败 $fail",
        )
        if (fail < commands.size && settings.batteryGuard) {
            BatteryGuardService.start(
                context,
                settings.batteryLevel,
                settings.batteryStatus,
                settings.batteryUnplug,
                settings.batteryAc,
                settings.batteryUsb,
            )
        }
    }

    companion object {
        private const val ACTION_RESTORE_ATTEMPT = "com.abyss.tools.action.DISGUISE_BOOT_RESTORE"
        private const val EXTRA_ATTEMPT = "attempt"
    }
}
