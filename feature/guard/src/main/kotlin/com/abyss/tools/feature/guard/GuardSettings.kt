package com.abyss.tools.feature.guard

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 深渊护盾的配置持久化（独立 prefs 域 "abyss_guard"，与主壳设置隔离）。
 *
 * 缺省语义（fail-safe）：护盾的「自动拦截」「快捷触发」「自保护」都有
 * 明确的缺省 —— 应急能力默认**不静默处置**（[defaultAction] = confirm，
 * 只弹窗等人确认），避免误触 / 误杀；自动巡检缺省关闭，由用户显式开启。
 * 字段用 Compose `mutableStateOf`，开关改动即时驱动 UI 重组。
 */
class GuardSettings(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private var _autoGuard by mutableStateOf(prefs.getBoolean(KEY_AUTO_GUARD, false))

    /** 自动检查 / 拦截总开关：开启后前台守护服务常驻并监听触发。 */
    var autoGuard: Boolean
        get() = _autoGuard
        set(value) {
            _autoGuard = value
            prefs.edit().putBoolean(KEY_AUTO_GUARD, value).apply()
        }

    private var _triggerEnabled by mutableStateOf(prefs.getBoolean(KEY_TRIGGER, true))

    /** 音量键快捷触发（锁屏自救：被病毒包裹、屏幕无法划动时唤出拦截窗）。 */
    var triggerEnabled: Boolean
        get() = _triggerEnabled
        set(value) {
            _triggerEnabled = value
            prefs.edit().putBoolean(KEY_TRIGGER, value).apply()
        }

    private var _triggerCombo by mutableStateOf(prefs.getBoolean(KEY_TRIGGER_COMBO, true))

    /** 长按「音量 + 电源」组合键触发（需前台服务捕获按键，锁屏可用）。 */
    var triggerCombo: Boolean
        get() = _triggerCombo
        set(value) {
            _triggerCombo = value
            prefs.edit().putBoolean(KEY_TRIGGER_COMBO, value).apply()
        }

    private var _triggerClicks by mutableStateOf(prefs.getInt(KEY_CLICKS, DEFAULT_CLICKS))

    /** 连击次数（默认 5 下 —— 与游龙的「五击」对齐）；收敛 2..10。 */
    var triggerClicks: Int
        get() = _triggerClicks
        set(value) {
            _triggerClicks = value.coerceIn(2, 10)
            prefs.edit().putInt(KEY_CLICKS, _triggerClicks).apply()
        }

    private var _triggerWindowMs by mutableStateOf(prefs.getInt(KEY_WINDOW_MS, DEFAULT_WINDOW_MS))

    /** 连击时间窗（毫秒）；收敛 1000..6000。 */
    var triggerWindowMs: Int
        get() = _triggerWindowMs
        set(value) {
            _triggerWindowMs = value.coerceIn(1000, 6000)
            prefs.edit().putInt(KEY_WINDOW_MS, _triggerWindowMs).apply()
        }

    private var _overlayEnabled by mutableStateOf(prefs.getBoolean(KEY_OVERLAY, true))

    /** 拦截悬浮窗开关（触发后是否展示应急处置面板）。 */
    var overlayEnabled: Boolean
        get() = _overlayEnabled
        set(value) {
            _overlayEnabled = value
            prefs.edit().putBoolean(KEY_OVERLAY, value).apply()
        }

    private var _defaultAction by mutableStateOf(
        prefs.getString(KEY_DEFAULT_ACTION, ACTION_CONFIRM) ?: ACTION_CONFIRM,
    )

    /** 触发后的默认动作：确认窗 / 直接强停 / 直接卸载清理。 */
    var defaultAction: String
        get() = _defaultAction
        set(value) {
            _defaultAction = value
            prefs.edit().putString(KEY_DEFAULT_ACTION, value).apply()
        }

    private var _selfProtect by mutableStateOf(prefs.getBoolean(KEY_SELF_PROTECT, true))

    /** 自保护：前台常驻 + 被强杀后回拉（让病毒杀不掉护盾）。 */
    var selfProtect: Boolean
        get() = _selfProtect
        set(value) {
            _selfProtect = value
            prefs.edit().putBoolean(KEY_SELF_PROTECT, value).apply()
        }

    private var _selfProtectLevel by mutableStateOf(
        prefs.getString(KEY_SELF_PROTECT_LEVEL, GuardSelfProtect.LEVEL_STANDARD)
            ?: GuardSelfProtect.LEVEL_STANDARD,
    )

    /**
     * 自保护档位：[GuardSelfProtect.LEVEL_STANDARD] / [GuardSelfProtect.LEVEL_MAXIMUM]。
     * 极限档叠加周期自愈 / 闹钟兜底 / 多广播 / 跨进程守卫（见 [GuardSelfProtect]）。
     * 非法值一律收敛为标准档（fail-safe，绝不静默升档）。
     */
    var selfProtectLevel: String
        get() = _selfProtectLevel
        set(value) {
            _selfProtectLevel = GuardSelfProtect.normalizeLevel(value)
            prefs.edit().putString(KEY_SELF_PROTECT_LEVEL, _selfProtectLevel).apply()
        }

    private var _whitelist by mutableStateOf(prefs.getStringSet(KEY_WHITELIST, emptySet()) ?: emptySet())

    /** 白名单（永不处置的包名；防误杀本人可信应用）。 */
    var whitelist: Set<String>
        get() = _whitelist
        set(value) {
            _whitelist = value
            prefs.edit().putStringSet(KEY_WHITELIST, value).apply()
        }

    fun addToWhitelist(pkg: String) {
        if (GuardCommands.isValidPackageName(pkg)) whitelist = whitelist + pkg
    }

    fun removeFromWhitelist(pkg: String) {
        whitelist = whitelist - pkg
    }

    private var _hashWhitelist by mutableStateOf(
        prefs.getStringSet(KEY_HASH_WHITELIST, emptySet()) ?: emptySet(),
    )

    /** 哈希白名单（SHA-256；深度扫描命中后用户放行的文件）。 */
    var hashWhitelist: Set<String>
        get() = _hashWhitelist
        set(value) {
            _hashWhitelist = value
            prefs.edit().putStringSet(KEY_HASH_WHITELIST, value).apply()
        }

    fun addHashToWhitelist(sha256: String) {
        if (sha256.length == 64) hashWhitelist = hashWhitelist + sha256.lowercase()
    }

    fun removeHashFromWhitelist(sha256: String) {
        hashWhitelist = hashWhitelist - sha256.lowercase()
    }

    private var _lastScanAt by mutableStateOf(prefs.getLong(KEY_LAST_SCAN, 0L))

    /** 上次巡检时间（0 = 从未）。 */
    var lastScanAt: Long
        get() = _lastScanAt
        set(value) {
            _lastScanAt = value
            prefs.edit().putLong(KEY_LAST_SCAN, value).apply()
        }

    companion object {
        const val PREFS_NAME = "abyss_guard"

        /** 触发后默认动作枚举值。 */
        const val ACTION_CONFIRM = "confirm"
        const val ACTION_STOP = "stop"
        const val ACTION_PURGE = "purge"

        const val DEFAULT_CLICKS = 5
        const val DEFAULT_WINDOW_MS = 2500

        private const val KEY_AUTO_GUARD = "auto_guard"
        private const val KEY_TRIGGER = "trigger_volume"
        private const val KEY_TRIGGER_COMBO = "trigger_combo"
        private const val KEY_CLICKS = "trigger_clicks"
        private const val KEY_WINDOW_MS = "trigger_window_ms"
        private const val KEY_OVERLAY = "overlay_enabled"
        private const val KEY_DEFAULT_ACTION = "default_action"
        private const val KEY_SELF_PROTECT = "self_protect"
        private const val KEY_SELF_PROTECT_LEVEL = "self_protect_level"
        private const val KEY_WHITELIST = "whitelist"
        private const val KEY_HASH_WHITELIST = "hash_whitelist"
        private const val KEY_LAST_SCAN = "last_scan_at"
    }
}
