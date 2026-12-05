package com.abyss.tools.feature.guard

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.abyss.tools.core.shell.ShizukuShellGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 深渊护盾 · 拦截窗口（前台服务 + TYPE_APPLICATION_OVERLAY 应急面板）。
 *
 * 场景：病毒把屏幕包裹得无法划动时，用户五击音量键唤出本面板 —— 它是
 * 覆盖在病毒界面**之上**的系统级窗口（TYPE_APPLICATION_OVERLAY），不受
 * 病毒前台界面遮挡。面板列出「最近安装的第三方应用」（病毒通常是刚被
 * 装进来的），每个都可就地「强制停止」或「卸载并清理」，也可「全部强停」。
 *
 * 处置指令经 Shizuku adb shell 通道执行（跳转 Feature 层不持权限，指令
 * 编排在纯 Kotlin 的 [GuardCommands]）。用户点「取消」即关闭面板，不做
 * 任何处置（默认只提示不静默处置）。
 *
 * 诚实边界：免 Root 下无法从触发点自动判定「哪个是病毒」，因此面板提供
 * 候选清单由用户点选（人工确认），而非自动静默卸载 —— 这是防误杀的底线。
 */
class GuardOverlayService : Service() {

    private lateinit var settings: GuardSettings
    private val handler = Handler(Looper.getMainLooper())
    private val gateway = ShizukuShellGateway()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private var windowManager: WindowManager? = null
    private var panel: LinearLayout? = null
    private var rowsContainer: LinearLayout? = null

    override fun onCreate() {
        super.onCreate()
        settings = GuardSettings(this)
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification())

        if (!Settings.canDrawOverlays(this)) {
            toast("未授予「显示在其他应用上层」权限，无法唤出拦截窗口")
            stopSelf()
            return
        }
        showPanel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 重复触发时把已有面板带到最前（不叠窗）
        panel?.let { windowManager?.updateViewLayout(it, baseParams()) }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        panel?.let { runCatching { windowManager?.removeView(it) } }
        panel = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ── 面板构建 ──────────────────────────────────────────────────────

    private fun showPanel() {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager = wm

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#CC000000"))
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
            background = GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(Color.parseColor("#FF141418"))
            }
        }

        card.addView(titleView("深渊护盾 · 应急拦截"))
        card.addView(
            bodyView(
                "已由快捷触发唤出：选择要处置的应用，点「取消」不做处置",
            ),
        )

        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        rowsContainer = rows
        val scroll = ScrollView(this).apply {
            isFillViewport = false
            addView(rows)
        }
        card.addView(scroll, LinearLayout.LayoutParams(MATCH, dp(220)))

        card.addView(
            bodyView("加载候选应用…").also { loading = it },
        )

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(12), 0, 0)
        }
        actionRow.addView(actionButton("全部强停") { forceStopAll() })
        actionRow.addView(actionButton("取消") { stopSelf() })
        card.addView(actionRow)

        root.addView(
            card,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT),
        )
        panel = root

        runCatching { wm.addView(root, baseParams()) }

        loadCandidatesAsync()
    }

    private var loading: TextView? = null

    private fun loadCandidatesAsync() {
        scope.launch {
            val candidates = runCatching { loadCandidates() }.getOrDefault(emptyList())
            currentCandidates = candidates.map { it.pkg }
            handler.post {
                loading?.visibility = android.view.View.GONE
                val rows = rowsContainer ?: return@post
                rows.removeAllViews()
                if (candidates.isEmpty()) {
                    rows.addView(bodyView("未发现近期安装的第三方应用。"))
                    return@post
                }
                candidates.forEach { c -> rows.addView(candidateRow(c)) }
            }
        }
    }

    private data class Candidate(val pkg: String, val level: GuardRisk.Level, val signals: String)

    /** 最近安装的第三方应用（按 firstInstallTime 倒序取 5 个）。 */
    private fun loadCandidates(): List<Candidate> {
        val pm = packageManager
        val pkgs = pm.getInstalledPackages(0)
        return pkgs.asSequence()
            .filter { ((it.applicationInfo?.flags ?: 0) and android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0 }
            .sortedByDescending { it.firstInstallTime }
            .take(5)
            .map { info ->
                val pkg = info.packageName
                val perms = info.requestedPermissions?.toSet() ?: emptySet()
                val assessment = GuardRisk.assess(pkg, perms)
                Candidate(pkg, assessment.level, GuardRisk.levelLabel(assessment.level))
            }
            .toList()
    }

    private fun candidateRow(c: Candidate): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        val label = TextView(this).apply {
            text = "${c.pkg}\n[${c.signals}]"
            setTextColor(Color.parseColor("#FFE6E6E6"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        row.addView(label, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(actionButton("强停") { execute(GuardCommands.forceStop(c.pkg), "已强制停止 ${c.pkg}") })
        row.addView(actionButton("卸载") { execute(GuardCommands.purgeSequence(c.pkg), "已处置 ${c.pkg}") })
        return row
    }

    private fun forceStopAll() {
        val pkgs = currentCandidates
        if (pkgs.isEmpty()) {
            toast("暂无候选应用")
            return
        }
        pkgs.forEach { pkg -> execute(GuardCommands.forceStop(pkg), "已强制停止 $pkg") }
    }

    private var currentCandidates: List<String> = emptyList()

    private fun execute(command: String, okMessage: String) {
        scope.launch {
            val result = gateway.exec(command)
            val ok = result.getOrNull()?.isSuccess == true
            handler.post {
                toast(if (ok) okMessage else "处置未成功：请确认 Shizuku 已授权")
                if (ok && command.startsWith("pm uninstall")) stopSelf()
            }
        }
    }

    // ── 视图小工具 ────────────────────────────────────────────────────

    private fun titleView(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
    }

    private fun bodyView(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(Color.parseColor("#FFB0B0B8"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setPadding(0, dp(8), 0, dp(4))
    }

    private fun actionButton(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        setOnClickListener { onClick() }
    }

    private fun baseParams(): WindowManager.LayoutParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.CENTER }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun createChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "深渊护盾 · 拦截",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply { description = "应急拦截窗口提示" }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val smallIcon = applicationInfo.icon.takeIf { it != 0 } ?: android.R.drawable.sym_def_app_icon
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(smallIcon)
            .setContentTitle("深渊护盾 · 拦截窗口")
            .setContentText("选择要处置的应用")
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "abyss_guard_overlay"
        private const val NOTIFICATION_ID = 4202
        private const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
    }
}
