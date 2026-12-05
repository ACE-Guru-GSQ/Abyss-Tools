package com.abyss.tools.feature.guard

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder

/**
 * 跨进程守卫服务（独立进程 `:shield`）—— 极限档自保护组件。
 *
 * 与主进程的 [GuardTriggerService] 互为耳目：本服务以 bindService 常连接主
 * 服务，一旦主服务断连（被单进程强杀 / 被清理工具扫掉），立即把主服务拉起；
 * 主进程在极限档下同样确保本服务在线。这样「只杀一个进程」的清理工具无法
 * 让护盾整体消失。
 *
 * 诚实边界：系统级 `am force-stop` 会杀掉本应用**全部**进程（含本服务），
 * 此后禁止自启 —— 跨进程守卫抵抗的是「单进程强杀 / 杀最近任务」，不是系统级
 * 强停（见 FEAT-043 §2）。
 */
class GuardSentinelService : Service() {

    private var mainBound = false

    private val mainConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            mainBound = true
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            mainBound = false
            // 仅在自保护仍生效时回拉 —— 用户已关闭自保护则不再拉起（防拉锯）。
            if (!GuardSentinel.isEnabled(this@GuardSentinelService)) return
            // 主服务被强杀：立即回拉（跨进程强杀无法经 onDestroy，只能靠这里感知）。
            runCatching {
                startForegroundService(Intent(this@GuardSentinelService, GuardTriggerService::class.java))
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        bindMain()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 门禁：自保护已关闭则守卫自行退场，不常驻（防被误拉）。
        if (!GuardSentinel.isEnabled(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!mainBound) bindMain()
        // START_STICKY：本进程被系统回收后拉起（跨重启由开机广播负责）。
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { unbindService(mainConnection) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun bindMain() {
        runCatching {
            bindService(
                Intent(this, GuardTriggerService::class.java),
                mainConnection,
                Context.BIND_AUTO_CREATE,
            )
        }
    }

    private fun createChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "深渊护盾 · 守卫",
            NotificationManager.IMPORTANCE_MIN,
        ).apply { description = "跨进程守卫常驻（极限档自保护）" }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val smallIcon = applicationInfo.icon.takeIf { it != 0 } ?: android.R.drawable.sym_def_app_icon
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(smallIcon)
            .setContentTitle("深渊护盾守卫运行中")
            .setContentText("跨进程守护 · 主服务断连即回拉")
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "abyss_guard_sentinel"
        private const val NOTIFICATION_ID = 4203
    }
}
