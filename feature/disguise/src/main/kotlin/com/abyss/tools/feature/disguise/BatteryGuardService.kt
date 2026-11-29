package com.abyss.tools.feature.disguise

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.IBinder
import com.abyss.tools.core.shell.BatteryCommands
import com.abyss.tools.core.shell.BatteryStatus
import com.abyss.tools.core.shell.ShellGateway
import com.abyss.tools.core.shell.ShizukuShellGateway
import kotlin.concurrent.thread

/**
 * 电量伪装保持守护（前台服务）。
 *
 * 为什么需要它：部分定制 ROM 的电量管理服务会周期性把真实电量回写进
 * battery 服务，导致 dumpsys 伪装值被冲掉（读数跳回）。本守护每
 * [REASSERT_INTERVAL_MS] 重申一次伪装链（level / status / 拔电或充电源），
 * 保证「系统显示的就是伪装值」—— 用户看到的 / 全部 App 读到的恒定。
 *
 * v0.11.0 产品级深化（FEAT-028 修订）：
 *  - 充电源控制：未拔电时可重申 `set ac/usb`（配合 status=2 组成「正在充电」）；
 *  - START_STICKY：进程死亡后系统拉起，null intent 时从 [DisguiseSettings]
 *    重读上次伪装配置再上岗（NB-14 同款恢复纪律 —— companion 静态值随
 *    进程死亡清零，不恢复就会拿默认 50% 静默错伪装）；
 *  - 连续读数核验：每轮重申后读回真实读数比对，连续 [MISMATCH_LIMIT]
 *    次偏离才判定「保持被压垮」并如实停止 —— ROM 单次回写（重申前的
 *    竞窗读数）不误报，读不到（通道失败）不计数（核验缺失 ≠ 伪装失效）。
 *
 * 生命周期：START_STICKY（保持类服务，用户未叫停就应存活）；停止即静默，
 * 不额外 reset（伪装值留在系统里，直到用户点「恢复真实电量」或重启）。
 */
class BatteryGuardService : Service() {

    // v0.11.0：取 core:shell 进程级共享实例（与 ServiceRegistry 同一并发闸门）。
    // feature 模块不可依赖 :app（依赖方向 app → feature），故不经 ServiceRegistry
    // 而直接取网关的共享单例 —— 语义等价，闸门唯一。
    private val gateway: ShellGateway = ShizukuShellGateway.shared

    @Volatile
    private var loopRunning = false

    /** 连续核验偏离计数（读数匹配即归零）。 */
    @Volatile
    private var mismatchStreak = 0

    private var loopThread: Thread? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!loopRunning) {
            loopRunning = true
            isGuarding = true
            lastError = null
            mismatchStreak = 0
            if (intent == null) {
                // START_STICKY 重启（进程死亡后系统拉起）：companion 静态值已
                // 清零 —— 从 SharedPreferences 重读上次伪装配置再上岗。
                runCatching { restoreFromSettings() }
            }
            loopThread = thread(isDaemon = true, name = "abyss-battery-guard") {
                while (loopRunning) {
                    // NB-13：reassertOnce 必须与 sleep 同受保护 —— onDestroy 的
                    // interrupt 会命中 runBlocking 内部并抛 InterruptedException，
                    // 原实现只保 sleep 不保 exec → 停守护时守护线程未捕获异常
                    // → CrashGuard 链到默认处理器 → 进程死亡。
                    runCatching { reassertOnce() }
                        .onFailure { loopRunning = false }
                    runCatching { verifyOnce() }
                        .onFailure { loopRunning = false }
                    runCatching { Thread.sleep(REASSERT_INTERVAL_MS) }
                        .onFailure { loopRunning = false }
                }
            }
        }
        // 自检加固：前台通知是守护的唯一可见运行态 —— 不论新意图（start()
        // 已更新 companion 参数）还是 STICKY 重启（刚从磁盘恢复），都要把通知
        // 对齐实际守护参数。onCreate 的首帧只在建进程瞬间有效，无此刷新则
        // 通知永远停留在旧值（重启后显示默认 50%·放电·强制拔电，误导用户）。
        runCatching { refreshNotification() }
        return START_STICKY
    }

    /** 重发前台通知（同 ID 原地更新 —— 官方 NotificationManager 通道）。 */
    private fun refreshNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification())
    }

    override fun onDestroy() {
        loopRunning = false
        loopThread?.interrupt()
        // NB-13：有界同步停止 —— sleep 被打断后线程即时退出（常态路径），
        // 「先停后 reset」的竞窗从「整轮三连」收窄到「至多一条在途 Binder 调用」；
        // exec 在 Binder waitFor 上不可中断的窄窗口由 1s 上限兜底，宁放弃
        // 等待也不长时间阻塞主线程。
        runCatching { loopThread?.join(1_000) }
        isGuarding = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** 进程死亡重启时的配置恢复（fail-closed：读取失败保持 companion 默认）。 */
    private fun restoreFromSettings() {
        val settings = DisguiseSettings(this)
        guardLevel = settings.batteryLevel
        guardStatus = settings.batteryStatus
        guardUnplug = settings.batteryUnplug
        guardAc = settings.batteryAc
        guardUsb = settings.batteryUsb
    }

    /** 重申伪装链（level / status / 拔电或充电源，逐条独立失败计数）。 */
    private fun reassertOnce() {
        val level = guardLevel
        val status = guardStatus
        val commands = buildList {
            add(BatteryCommands.setLevel(level))
            add(BatteryCommands.setStatus(status))
            if (guardUnplug) {
                add(BatteryCommands.unplug())
            } else {
                // 充电源控制：显式双向写（关 = 归零），点亮配合 status=2 组成充电态
                add(BatteryCommands.setAc(guardAc))
                add(BatteryCommands.setUsb(guardUsb))
            }
        }
        var failed = 0
        var lastMessage = ""
        for (command in commands) {
            // 停止后不再发起新命令（NB-13）：把停止竞窗收窄到单条在途调用
            if (!loopRunning) return
            val result = kotlinx.coroutines.runBlocking { gateway.exec(command) }
            result
                .onSuccess { r ->
                    if (!r.isSuccess) {
                        failed++
                        lastMessage = r.stderr.ifBlank { r.stdout }.trim()
                    }
                }
                .onFailure { e ->
                    failed++
                    lastMessage = e.message ?: e.javaClass.simpleName
                }
        }
        if (failed == commands.size) {
            // 全军覆没才报错并停守护（部分失败可能只是 unplug 幂等拒绝）
            lastError = "电量保持中断：$lastMessage"
            loopRunning = false
            isGuarding = false
            stopSelf()
        } else {
            reassertCount++
        }
    }

    /**
     * 连续读数核验：读回 dumpsys battery 比对等级。等级是伪装的主可见量；
     * powered/status 不参与比对（物理充电线会压过软件伪装，比对它们只会
     * 误报）。读不到 → 不计数（fail-closed：核验缺失 ≠ 伪装失效）。
     */
    private fun verifyOnce() {
        if (!loopRunning) return
        val result = kotlinx.coroutines.runBlocking { gateway.exec(BatteryCommands.read()) }
        val dump = result.getOrNull()
            ?.takeIf { it.isSuccess }
            ?.stdout
            ?: return
        val level = BatteryCommands.parseSnapshot(dump).level ?: return
        if (level == guardLevel) {
            mismatchStreak = 0
            return
        }
        mismatchStreak += 1
        if (mismatchStreak >= MISMATCH_LIMIT) {
            lastError = "电量伪装被系统回写（读数 $level% ≠ 伪装 $guardLevel%，" +
                "连续 $MISMATCH_LIMIT 次核验偏离），守护已停止，请重新应用伪装"
            loopRunning = false
            isGuarding = false
            stopSelf()
        }
    }

    // ── 前台通知 ──────────────────────────────────────────────────────

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "电量伪装保持",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "电量伪装守护运行状态（低打扰：无声音无横幅）"
            setShowBadge(false)
        }
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val stopIntent = PendingIntent.getService(
            this,
            0,
            Intent(this, BatteryGuardService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val mode = when {
            guardUnplug -> "强制拔电"
            guardAc && guardUsb -> "AC+USB"
            guardAc -> "AC 电源"
            guardUsb -> "USB 电源"
            else -> "无充电源"
        }
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_battery)
            .setContentTitle("电量伪装保持中")
            .setContentText("系统显示恒为 $guardLevel% · ${guardStatus.label} · $mode · 每 ${REASSERT_INTERVAL_MS / 1000}s 重申")
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_stat_battery),
                    "停止保持",
                    stopIntent,
                ).build(),
            )
            .build()
    }

    companion object {

        private const val CHANNEL_ID = "abyss_battery_guard"
        private const val NOTIFICATION_ID = 4202
        private const val ACTION_STOP = "com.abyss.tools.action.STOP_BATTERY_GUARD"

        /** 重申周期：20s —— 足够压过常见 ROM 的电量回写周期，功耗忽略不计。 */
        private const val REASSERT_INTERVAL_MS = 20_000L

        /** 连续核验偏离上限：3 次（≈ 1 分钟持续被压垮才判失效，单次回写不误报）。 */
        private const val MISMATCH_LIMIT = 3

        // ── 进程级运行态（UI 侧读取，volatile 直读）────────────────────

        @Volatile
        var isGuarding: Boolean = false
            private set

        @Volatile
        var lastError: String? = null
            private set

        @Volatile
        var reassertCount: Int = 0
            private set

        @Volatile
        var guardLevel: Int = 50

        @Volatile
        var guardStatus: BatteryStatus = BatteryStatus.DISCHARGING

        @Volatile
        var guardUnplug: Boolean = true

        @Volatile
        var guardAc: Boolean = false

        @Volatile
        var guardUsb: Boolean = false

        fun start(
            context: Context,
            level: Int,
            status: BatteryStatus,
            unplug: Boolean,
            ac: Boolean = false,
            usb: Boolean = false,
        ) {
            guardLevel = level.coerceIn(0, 100)
            guardStatus = status
            guardUnplug = unplug
            guardAc = ac
            guardUsb = usb
            context.startForegroundService(
                Intent(context, BatteryGuardService::class.java),
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, BatteryGuardService::class.java))
        }
    }
}
