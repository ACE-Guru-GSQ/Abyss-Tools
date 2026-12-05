package com.abyss.tools.feature.guard

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings

/**
 * 深渊护盾 · 触发守护服务（前台服务）。
 *
 * 触发通道（锁屏 / 屏幕被病毒遮罩时依然有效 —— 音量键是系统级按键，
 * 不受前台 UI 拦截）：
 *  - ContentObserver 监听各音量流（铃声 / 媒体 / 通知 / 系统 / 通话）的
 *    设置值变化 + 广播接收 VOLUME_CHANGED_ACTION（双通道，120ms 去重）；
 *  - 连击节奏识别：在 triggerWindowMs 内累计 triggerClicks 次音量变化
 *    → 唤出「拦截窗口」（GuardOverlayService）。
 *
 * 自保护（诚实边界）：START_STICKY + onTaskRemoved 回拉 + 前台常驻 + 开机
 * 广播重启 —— 可对抗普通后台清理与任务移除；但**系统级 `am force-stop`
 * 之后 Android 禁止该应用再次自启**（平台的硬红线，免 Root 无解），护盾
 * 对此如实声明，不夸大为「绝对杀不死」。
 */
class GuardTriggerService : Service() {

    private lateinit var settings: GuardSettings
    private val handler = Handler(Looper.getMainLooper())

    /** 最近音量变化时刻（elapsedRealtime）：连击节奏 + 双通道去重。 */
    private val ticks = mutableListOf<Long>()

    private val volumeObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            super.onChange(selfChange)
            onVolumeTick()
        }

        override fun onChange(selfChange: Boolean, uri: Uri?) {
            super.onChange(selfChange, uri)
            onVolumeTick()
        }
    }

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == VOLUME_CHANGED_ACTION) onVolumeTick()
        }
    }

    override fun onCreate() {
        super.onCreate()
        settings = GuardSettings(this)
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        registerVolumeChannels()
        // 自保护：按档位幂等登记周期自愈 / 闹钟（关闭态则撤销登记）。
        GuardSentinel.arm(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 门禁：总开关已关时不得常驻（可能被跨进程守卫或系统误拉），自我停止。
        if (!settings.autoGuard) {
            stopSelf()
            return START_NOT_STICKY
        }
        // 极限档：确保跨进程守卫在线（不回拉自身，避免「服务拉自己」回调环）。
        GuardSentinel.arm(this)
        GuardSentinel.ensureSentinel(this)
        // START_STICKY：进程被系统回收后拉起（规格从 prefs 恢复）—— 自保护。
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 任务被滑掉：自保护开启时立即回拉（对抗普通清理）。
        if (settings.selfProtect) {
            runCatching {
                startForegroundService(Intent(this, GuardTriggerService::class.java))
            }
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        runCatching { contentResolver.unregisterContentObserver(volumeObserver) }
        runCatching { unregisterReceiver(volumeReceiver) }
        // 自保护：被销毁（非用户关闭）时登记延迟回拉；用户关闭开关时 isEnabled 为假，不登记。
        GuardSentinel.scheduleDelayedRevive(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun registerVolumeChannels() {
        runCatching {
            VOLUME_KEYS.forEach { key ->
                contentResolver.registerContentObserver(
                    Settings.System.getUriFor(key),
                    false,
                    volumeObserver,
                )
            }
            registerReceiver(volumeReceiver, IntentFilter(VOLUME_CHANGED_ACTION))
        }
    }

    private fun onVolumeTick() {
        if (!settings.triggerEnabled) return
        val now = SystemClock.elapsedRealtime()
        val last = ticks.lastOrNull()
        // 双通道去重：同一「按键」两通道命中间隔 < DEDUP_MS，只计一次。
        if (last != null && now - last < DEDUP_MS) return
        val window = settings.triggerWindowMs.toLong()
        ticks.removeAll { now - it > window }
        ticks.add(now)
        if (ticks.size >= settings.triggerClicks) {
            ticks.clear()
            trigger()
        }
    }

    private fun trigger() {
        // 触发点无法在免 Root 下可靠定位「具体病毒包」，因此无论默认动作如何，
        // 都先弹拦截窗 —— 由用户在面板里点选要处置的应用（诚实边界）。
        runCatching {
            startForegroundService(Intent(this, GuardOverlayService::class.java))
        }
    }

    private fun createChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "深渊护盾",
            NotificationManager.IMPORTANCE_LOW,
        ).apply { description = "护盾前台常驻通知（锁机自救触发通道）" }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val smallIcon = applicationInfo.icon.takeIf { it != 0 } ?: android.R.drawable.sym_def_app_icon
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        val content = launchIntent?.let {
            PendingIntent.getActivity(
                this,
                0,
                it,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(smallIcon)
            .setContentTitle("深渊护盾运行中")
            .setContentText("五击音量键唤出拦截窗口 · 锁机自救待命")
            .setOngoing(true)
        if (content != null) builder.setContentIntent(content)
        return builder.build()
    }

    companion object {
        /** 音量流设置键（不同播放状态下正在变化的是不同流）。 */
        private val VOLUME_KEYS = listOf(
            "volume_ring",
            "volume_music",
            "volume_alarm",
            "volume_notification",
            "volume_system",
            "volume_voice",
        )

        /** 双通道命中的去重窗口（毫秒）。 */
        private const val DEDUP_MS = 120L

        private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
        private const val CHANNEL_ID = "abyss_guard"
        private const val NOTIFICATION_ID = 4201
    }
}
