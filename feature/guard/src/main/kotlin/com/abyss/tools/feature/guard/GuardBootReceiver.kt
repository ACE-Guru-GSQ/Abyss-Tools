package com.abyss.tools.feature.guard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 多广播自愈接收器：系统开机 / 直接启动（`LOCKED_BOOT_COMPLETED`）/ 应用被
 * 更新（`MY_PACKAGE_REPLACED`）后，若「自动检查与拦截」处于开启态，拉起守护
 * 服务并按档位重新登记保活手段。
 *
 * 这是自保护的一环（重启 / 更新复活），但只在用户显式开启自动防护时生效 ——
 * 绝不静默常驻（对齐护盾的 fail-safe 缺省）。
 */
class GuardBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in ACTIONS) return
        if (!GuardSettings(context).autoGuard) return
        // 重启后 JobScheduler / AlarmManager 登记随进程消失，这里按档位重新登记。
        GuardSentinel.arm(context)
        GuardSentinel.revive(context)
    }

    companion object {
        private val ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
        )
    }
}
