package com.abyss.tools.core.shell

/**
 * 系统级指令编排（纯 Kotlin，零 Android 依赖 —— 可单测）。
 *
 * 伪装四件套的每一条命令都在这里显式声明：UI 层只挑命令 + 解析输出，
 * 禁止散落字符串拼接（fail-closed：非法输入就地拒绝，不猜不补）。
 *
 * 能力边界（诚实声明，UI 同步展示）：
 *  - dumpsys battery set —— 全局真实生效（Android 官方电池测试通道）
 *  - svc / cmd connectivity —— 全局真实生效（连接性真实开关）
 *  - settings put global device_name —— 全局设置项，部分系统界面生效
 *  - appops mock_location —— 授权本 App 成为模拟位置源（Fake GPS 同款）
 */
object ShizukuCommands {

    /** sh 单引号安全转义：'…' 内的 ' 替换为 '\'' （唯一可靠的 sh 引用形态）。 */
    fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    /**
     * 免引用参数的安全边界（命令注入收敛的单一入口）：只放行
     * `[A-Za-z0-9._:-]+` —— 包名 / appop 名（`android:mock_location` 冒号
     * 前缀）/ 设置项名天然落在该集合内（冒号在 shell 参数位置是普通字符）。
     * 含空格、引号、元字符、`../` 的输入就地拒绝（fail-closed），
     * 绝不带引号硬拼。所有 `*Commands` 的裸参数一律经此门禁。
     */
    private val SAFE_TOKEN = Regex("^[A-Za-z0-9._:-]+$")

    fun requireSafeToken(value: String, what: String = "参数"): String {
        require(SAFE_TOKEN.matches(value)) {
            "非法 $what（只允许字母/数字/.、:、_、-，拒绝元字符与空格）：$value"
        }
        return value
    }
}

// ── 电量伪装（dumpsys battery：系统级，全 App 读到伪装值）─────────────────

/** BatteryManager 常量语义（dumpsys battery set status 的合法取值）。 */
enum class BatteryStatus(val code: Int, val label: String) {
    CHARGING(2, "充电中"),
    DISCHARGING(3, "放电中"),
    NOT_CHARGING(4, "未充电"),
    FULL(5, "已充满");

    companion object {
        fun fromCode(code: Int): BatteryStatus? = entries.firstOrNull { it.code == code }
    }
}

/** dumpsys battery 的关键读数快照。 */
data class BatterySnapshot(
    val level: Int?,
    val status: BatteryStatus?,
    val powered: Boolean?,
    /** AC 充电源在供（v0.11.0 新增解析；老内核无该行 → null）。 */
    val acPowered: Boolean? = null,
    /** USB 充电源在供（v0.11.0 新增解析；老内核无该行 → null）。 */
    val usbPowered: Boolean? = null,
)

object BatteryCommands {

    fun setLevel(level: Int): String =
        "dumpsys battery set level " + level.coerceIn(0, 100)

    fun setStatus(status: BatteryStatus): String =
        "dumpsys battery set status ${status.code}"

    /**
     * 伪装 AC 充电源在供（v0.11.0 充电源控制）：与 [unplug] 互斥语义 ——
     * 点亮电源配合 status=2 组成「正在充电」；拔电源则整体压掉。
     */
    fun setAc(on: Boolean): String = "dumpsys battery set ac ${if (on) 1 else 0}"

    /** 伪装 USB 充电源在供（同 [setAc] 语义）。 */
    fun setUsb(on: Boolean): String = "dumpsys battery set usb ${if (on) 1 else 0}"

    /** 强制「拔掉电源」：伪装放电态最稳的组合拳（否则充电图标压过等级显示）。 */
    fun unplug(): String = "dumpsys battery unplug"

    /** 恢复真实电池（清空全部伪装状态，系统重新同步）。 */
    fun reset(): String = "dumpsys battery reset"

    fun read(): String = "dumpsys battery"

    /**
     * 解析 dumpsys battery 输出。经典形态：
     * ```
     * Current Battery Service state:
     *   AC powered: false
     *   USB powered: true
     *   status: 2
     *   level: 85
     * ```
     * 兼容老形态（powered: / 无前导空格 / \r\n）。字段缺失 → null，绝不猜。
     */
    fun parseSnapshot(dump: String): BatterySnapshot {
        var level: Int? = null
        var status: BatteryStatus? = null
        var powered: Boolean? = null
        var ac: Boolean? = null
        var usb: Boolean? = null
        dump.lineSequence().forEach { raw ->
            val line = raw.trim()
            when {
                line.startsWith("level:") ->
                    level = line.removePrefix("level:").trim().toIntOrNull()

                line.startsWith("status:") ->
                    status = BatteryStatus.fromCode(
                        line.removePrefix("status:").trim().toIntOrNull() ?: -1,
                    )

                line.startsWith("AC powered:") ->
                    ac = line.removePrefix("AC powered:").trim().toBooleanStrictOrNull()

                line.startsWith("USB powered:") ->
                    usb = line.removePrefix("USB powered:").trim().toBooleanStrictOrNull()

                line.startsWith("powered:") ->
                    powered = line.removePrefix("powered:").trim().toBooleanStrictOrNull()

                // 老版本没有统一 powered 字段：任一外部电源在供 = powered
                line.endsWith("powered: true") -> if (powered == null) powered = true
            }
        }
        // 老内核兜底：有任一电源行且未读到统一 powered 时，按电源行推 powered
        // （仅推 true：任一在供即充电；两行皆 false 不推 —— 区分「没读到」与「没在充」）
        if (powered == null && (ac == true || usb == true)) powered = true
        return BatterySnapshot(
            level = level,
            status = status,
            powered = powered,
            acPowered = ac,
            usbPowered = usb,
        )
    }

    /**
     * 伪装态标记判定（SHL-009）：`dumpsys battery set …` / `unplug` 会置
     * BatteryService 进入「(UPDATES STOPPED -- use 'reset' to restart)」，
     * 这是 AOSP 电池服务的官方伪装态横幅（AOSP BatteryService 源码口径）。
     * `reset` 后该标记消失 = 真实电池已恢复同步 —— 恢复动作的读回断言依据。
     */
    fun parseUpdatesStopped(dump: String): Boolean = dump.contains("UPDATES STOPPED")
}

// ── 信号伪装（连接性真实开关：飞行模式 / 移动数据 / Wi-Fi）────────────────

object SignalCommands {

    /** Android 11+ 官方通道：连接性服务直接切飞行模式（设置项 + 广播一步到位）。 */
    fun setAirplaneMode(enable: Boolean): String =
        "cmd connectivity airplane-mode " + if (enable) "enable" else "disable"

    /** Android 8~10 回退形态：改全局设置 + 定向广播（部分 ROM 广播受限，诚实提示）。 */
    fun setAirplaneModeLegacy(enable: Boolean): String =
        "settings put global airplane_mode_on ${if (enable) 1 else 0}" +
            " && am broadcast -a android.intent.action.AIRPLANE_MODE --ez state $enable"

    fun setMobileData(enable: Boolean): String =
        "svc data " + if (enable) "enable" else "disable"

    fun setWifi(enable: Boolean): String =
        "svc wifi " + if (enable) "enable" else "disable"

    fun readAirplaneMode(): String = "settings get global airplane_mode_on"

    fun readMobileData(): String = "settings get global mobile_data"

    fun readWifi(): String = "settings get global wifi_on"

    /** settings get 的 0/1 解析：缺省（"null"）→ null，绝不猜默认值。 */
    fun parseSettingFlag(output: String): Boolean? = when (output.trim()) {
        "1", "true" -> true
        "0", "false" -> false
        else -> null
    }
}

// ── 机型伪装（系统设备名 + 蓝牙名 + Build 档案）──────────────────────────

object DeviceIdentityCommands {

    /**
     * 系统级设备名（Settings.Global.DEVICE_NAME，API 25+）：部分系统界面
     * （快速分享 / 投放 / 关于手机等）真实读这一项。
     */
    fun setDeviceName(name: String): String =
        "settings put global device_name " + ShizukuCommands.shellQuote(name)

    fun readDeviceName(): String = "settings get global device_name"

    /** 恢复系统默认设备名（删除用户覆写项，系统回退出厂名）。 */
    fun resetDeviceName(): String = "settings delete global device_name"

    /**
     * 蓝牙显示名（Settings.Secure.BLUETOOTH_NAME）：多数 ROM 的 BT 协议栈
     * 启动时读取该项作为适配器默认名；部分 ROM 需在系统设置里同步一次。
     * 属 L3 深度伪装动作 —— 诚实边界：非全部 ROM 即刻生效。
     */
    fun setBluetoothName(name: String): String =
        "settings put secure bluetooth_name " + ShizukuCommands.shellQuote(name)

    fun readBluetoothName(): String = "settings get secure bluetooth_name"

    /** 恢复系统默认蓝牙名（删除覆写项）。 */
    fun resetBluetoothName(): String = "settings delete secure bluetooth_name"
}

// ── 定位伪装（mock_location appop 授权本 App 为模拟位置源）────────────────

object MockLocationCommands {

    /** appop 名同样是安全 token（经门禁拒绝元字符注入）。 */
    private fun op(name: String): String = ShizukuCommands.requireSafeToken(name, "appop 名")

    /**
     * Android 12+ appop 名带 android: 前缀；老版本不带 —— 先发新名，
     * 失败再发 [allowLegacy]。
     */
    fun allow(pkg: String): String =
        "appops set ${ShizukuCommands.requireSafeToken(pkg, "包名")} ${op("android:mock_location")} allow"

    fun allowLegacy(pkg: String): String =
        "appops set ${ShizukuCommands.requireSafeToken(pkg, "包名")} ${op("mock_location")} allow"

    /** 撤销模拟位置资格（隐私回收：不用伪装时归还系统默认）。 */
    fun reset(pkg: String): String =
        "appops set ${ShizukuCommands.requireSafeToken(pkg, "包名")} ${op("android:mock_location")} default"

    fun query(pkg: String): String =
        "appops get ${ShizukuCommands.requireSafeToken(pkg, "包名")} ${op("android:mock_location")}"

    /**
     * appops get 输出解析：
     *  - "…mock_location: allow / Allow" → true
     *  - "…: default / deny / Reject…" → false
     *  - "No such app ops" / 空 → null（无法判定，UI 引导走授权）
     */
    fun parseAllowed(output: String): Boolean? {
        val text = output.trim()
        if (text.isEmpty() || text.contains("No such", ignoreCase = true)) return null
        return when {
            text.contains("allow", ignoreCase = true) -> true
            text.contains("default", ignoreCase = true) ||
                text.contains("deny", ignoreCase = true) ||
                text.contains("reject", ignoreCase = true) -> false

            else -> null
        }
    }
}

// ── 信号显示伪装（SYSTEM_ALERT_WINDOW appop：Shizuku 免设置页授予）────────

/**
 * 状态栏覆盖层的授权通道：`appops set … SYSTEM_ALERT_WINDOW allow` 与
 * 「设置 → 应用 → 在其他应用上层显示」等价（adb shell 官方通道），
 * 但免跳设置页 —— 授权后 [android.provider.Settings.canDrawOverlays]
 * 即刻为 true，覆盖层服务直接可用。
 */
object OverlayCommands {

    private fun op(): String = ShizukuCommands.requireSafeToken("SYSTEM_ALERT_WINDOW", "appop 名")

    fun grant(pkg: String): String =
        "appops set ${ShizukuCommands.requireSafeToken(pkg, "包名")} ${op()} allow"

    /** 归还默认（撤权：隐私回收 / 排障时用）。 */
    fun revoke(pkg: String): String =
        "appops set ${ShizukuCommands.requireSafeToken(pkg, "包名")} ${op()} default"

    fun query(pkg: String): String =
        "appops get ${ShizukuCommands.requireSafeToken(pkg, "包名")} ${op()}"

    /**
     * appops get 输出解析（与 MockLocationCommands 同形态）：
     * allow → true；default / deny / ignore → false；无法判定 → null。
     */
    fun parseGranted(output: String): Boolean? {
        val text = output.trim()
        if (text.isEmpty() || text.contains("No such", ignoreCase = true)) return null
        return when {
            text.contains("allow", ignoreCase = true) -> true
            text.contains("default", ignoreCase = true) ||
                text.contains("deny", ignoreCase = true) ||
                text.contains("ignore", ignoreCase = true) -> false

            else -> null
        }
    }
}

// ── 信号阈值覆盖（L1 高级实验：5G NR SSRSRP 门限改写，会话级，SHL-007）──────
//
// 分级定位（克隆研究 §五 + FEAT-030 诚实边界的延伸）：
//  - L0 覆盖层（既有 FEAT-030）：改「所见」，免 Hook、停止即恢复 —— 仍是默认；
//  - L1 本节：改 Telephony 门限表（system 表 KEY_5G_NR_SSRSRP_THRESHOLDS_INT_ARRAY
//    与 KEY_INFLATE_SIGNAL_STRENGTH_BOOL），状态栏图标按新阈值重算格数 ——
//    能补上 L0 的「锁屏 / 快捷面板不显示」缺口；会话级（重启失效，UI 明示）；
//  - L2 Hook SystemUI：主线不可行（protected UID），不在本仓路线内。
//
// 强制约束（全部写进校验与 UI）：
//  - 只对 Pixel / 类原生有效（OEM ROM 多不自读 AOSP key，写后回读即验）；
//  - Android 16+ 安全补丁后 com.android.phone 对 persistent=true 抛
//    SecurityException（PixelCarrierSettings PR #465 口径）→ API 36 起
//    一律不落持久位（settings 写本身即会话级）；
//  - 写后回读校验（fail-closed：回读不等于写入值 = 未生效，不猜）；
//  - com.android.phone 存活探测命令见 [SignalThresholdCommands.checkPhoneAlive]。

/** L1 阈值覆盖的裁决与回退策略（纯函数，可单测）。 */
object SignalThresholdPolicy {

    /** Android 16（API 36）起 persistent=true 会打崩 com.android.phone。 */
    const val FORCE_PERSISTENT_FALSE_API = 36

    /** 5G NR SSRSRP 默认门限（AOSP SignalThresholdInfo 常量口径）。 */
    val DEFAULT_SSRSRP_THRESHOLDS: List<Int> = listOf(-110, -90, -80, -65)

    /** 覆盖档：更低的门限 → 同样信号强度下显示更高格数。 */
    val BOOSTED_SSRSRP_THRESHOLDS: List<Int> = listOf(-115, -105, -95, -85)

    /** 阈值合法性：四元、严格升序、区间 [-140, -44]（3GPP RSRP 合法域）。 */
    fun validateThresholds(values: List<Int>): Boolean =
        values.size == 4 && values.zipWithNext().all { (a, b) -> a < b } &&
            values.all { it in -140..-44 }

    /**
     * 是否允许 persistent=true 形态（Android 16 前唯一合法形态；
     * 36+ 一律 false —— 安全补丁后 phone 进程异步崩，无从恢复）。
     */
    fun allowPersistentTrue(sdkInt: Int): Boolean = sdkInt < FORCE_PERSISTENT_FALSE_API
}

/** L1 阈值覆盖的指令编排（纯 Kotlin，零 Android 依赖 —— 可单测）。 */
object SignalThresholdCommands {

    private const val KEY_SSRSRP = "5g_nr_ssrsrp_thresholds_int_array"
    private const val KEY_INFLATE = "inflate_signal_strength"

    /** 门限 int array 的 settings 序列化形态：`[a,b,c,d]`（逗号分隔）。 */
    fun formatThresholds(values: List<Int>): String =
        values.joinToString(",", prefix = "[", postfix = "]")

    /** 解析 settings 回读值：`[a, b, c, d]` / `[a,b,c,d]` → List；坏值 null（不猜）。 */
    fun parseThresholds(output: String): List<Int>? {
        val text = output.trim()
        if (!text.startsWith("[") || !text.endsWith("]")) return null
        return runCatching {
            text.removePrefix("[").removeSuffix("]").split(",").map { it.trim().toInt() }
        }.getOrNull()?.takeIf { it.size == 4 }
    }

    /** 写 5G NR SSRSRP 门限（system 表；settings 写入本身即会话级，不落持久位）。 */
    fun setSsrsrpThresholds(values: List<Int>): String {
        require(SignalThresholdPolicy.validateThresholds(values)) { "非法门限序列：$values" }
        return "settings put system $KEY_SSRSRP ${formatThresholds(values)}"
    }

    /** 读当前 5G NR SSRSRP 门限（回读校验用）。 */
    fun readSsrsrpThresholds(): String = "settings get system $KEY_SSRSRP"

    /** 恢复默认门限（删除用户覆写项，回退出厂值 —— 与 device_name 恢复同语义）。 */
    fun resetSsrsrpThresholds(): String = "settings delete system $KEY_SSRSRP"

    /** KEY_INFLATE_SIGNAL_STRENGTH_BOOL 的显式开 / 关。 */
    fun setInflateSignalStrength(enable: Boolean): String =
        "settings put system $KEY_INFLATE ${if (enable) 1 else 0}"

    fun readInflateSignalStrength(): String = "settings get system $KEY_INFLATE"

    fun resetInflateSignalStrength(): String = "settings delete system $KEY_INFLATE"

    /** settings get 的 0/1 解析（与 SignalCommands.parseSettingFlag 同纪律）。 */
    fun parseFlag(output: String): Boolean? = when (output.trim()) {
        "1", "true" -> true
        "0", "false" -> false
        else -> null
    }

    /**
     * 写后回读裁决：写入值与回读值逐项相等才判生效（fail-closed；
     * OEM ROM 不读 AOSP key 时回读 null / 旧值 → 未生效，不猜）。
     */
    fun verifyApplied(written: List<Int>, readBack: List<Int>?): Boolean =
        readBack == written

    /** com.android.phone 存活探测（写后安全监测）。 */
    fun checkPhoneAlive(): String = "pidof com.android.phone"

    /** pidof 输出 → 是否存活（空输出 = 进程不在 = 高危，UI 立即告警）。 */
    fun parseProcessAlive(output: String): Boolean = output.trim().isNotEmpty()
}
