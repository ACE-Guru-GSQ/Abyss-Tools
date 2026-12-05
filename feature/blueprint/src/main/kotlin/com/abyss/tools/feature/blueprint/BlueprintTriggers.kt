package com.abyss.tools.feature.blueprint

import kotlinx.serialization.Serializable

/**
 * N-BP-002 触发器总线（纯 JVM 契约与判定内核，零 Android 依赖 —— 可单测）。
 *
 * 与 [BlueprintSchedule]（定时 / 间隔）互斥：一张蓝图要么按时间执行，
 * 要么按系统事件执行（互斥闸见 [BlueprintParser.validate]）。
 *
 * 数据流：广播接收器把系统广播化为 [TriggerEvent] → [TriggerArbiter] 选出
 * 待执行的「事件蓝图」→ [TriggerMatcher] 逐条判定 → [TriggerCooldownGate] 冷却
 * 去重 → 命中即经 [BlueprintEngine] 执行。
 *
 * fail-closed 纪律（对齐仓库数据契约铁律）：非法触发器在 [BlueprintParser.validate]
 * 就地拒绝并给出带字段名的人话错误，绝不猜测补全、绝不静默放行。
 */

/** 电量阈值比较方向（决定 [BlueprintTrigger.batteryThresholdPercent] 的符号）。 */
enum class ThresholdDirection {
    /** 事件电量 ≥ 阈值才算命中（如「接通充电且电量已 ≥ 80」）。 */
    AT_LEAST,

    /** 事件电量 ≤ 阈值才算命中（如「电量 ≤ 20 触发保电蓝图」）。 */
    AT_MOST,
}

/**
 * 触发类型的事件投递方式 —— Android 8.0（API 26）隐式广播限制下的注册义务划分
 * （依据官方「隐式广播例外情况」清单）。
 *
 * 以 targetSdk ≥ 26 为目标的应用，**清单静态注册只能收到豁免广播**；其余隐式广播
 * 必须由进程存活时 `Context.registerReceiver` 动态注册才收得到（清单里声明不报错，
 * 但永不投递）。把义务写进契约，规格、接收器、单测共用同一事实源。
 */
enum class TriggerDelivery {

    /** 系统豁免广播：清单静态注册即可，应用进程未启动也能收到（开机、卸载）。 */
    MANIFEST_EXEMPT,

    /**
     * 非豁免隐式广播：清单静态注册在 targetSdk ≥ 26 恒不投递，必须进程内动态注册。
     * 代价是只在应用进程存活期间有效 —— 本版不引入常驻前台服务换取该覆盖（诚实边界）。
     */
    CONTEXT_REGISTERED,
}

/**
 * 触发器类型（序列化按枚举名，白名单之外的值在反序列化即被拒）。
 *
 * @property label UI 徽章文案
 * @property requiredPermission 静态注册所需权限（null = 免权限，manifest 声明即可 —— FR-002）
 * @property thresholdDirection 支持电量阈值的类型给出比较方向（null = 不支持该字段）
 * @property packageScoped 支持包名过滤的类型为 true（安装 / 卸载类）
 * @property delivery 事件投递方式（清单豁免 / 进程内动态注册 —— FR-006）
 */
@Serializable
enum class TriggerType(
    val label: String,
    val requiredPermission: String? = null,
    val thresholdDirection: ThresholdDirection? = null,
    val packageScoped: Boolean = false,
    val delivery: TriggerDelivery,
) {
    /** 开机完成（复用 BootReceiver，FR-005）。 */
    BOOT("开机启动", delivery = TriggerDelivery.MANIFEST_EXEMPT),

    /** 接通外部电源（包含 USB / 无线充电）—— 非豁免，须动态注册。 */
    POWER_CONNECTED(
        "接通充电",
        thresholdDirection = ThresholdDirection.AT_LEAST,
        delivery = TriggerDelivery.CONTEXT_REGISTERED,
    ),

    /** 断开外部电源 —— 非豁免，须动态注册。 */
    POWER_DISCONNECTED("断开充电", delivery = TriggerDelivery.CONTEXT_REGISTERED),

    /** 系统低电量广播（可叠加阈值收紧）—— 非豁免，须动态注册。 */
    BATTERY_LOW(
        "电量偏低",
        thresholdDirection = ThresholdDirection.AT_MOST,
        delivery = TriggerDelivery.CONTEXT_REGISTERED,
    ),

    /** 电量恢复正常广播 —— 非豁免，须动态注册。 */
    BATTERY_OKAY(
        "电量恢复",
        thresholdDirection = ThresholdDirection.AT_LEAST,
        delivery = TriggerDelivery.CONTEXT_REGISTERED,
    ),

    /** 应用安装 / 升级完成 —— 非豁免，须动态注册。 */
    PACKAGE_ADDED("应用安装", packageScoped = true, delivery = TriggerDelivery.CONTEXT_REGISTERED),

    /**
     * 应用卸载完成 —— 走系统豁免的 `ACTION_PACKAGE_FULLY_REMOVED`，可清单静态注册。
     * `ACTION_PACKAGE_REMOVED` 属非豁免广播（清单恒不投递），本版不再使用它，
     * 以免与豁免广播重复触发。
     */
    PACKAGE_REMOVED("应用卸载", packageScoped = true, delivery = TriggerDelivery.MANIFEST_EXEMPT),
}

/**
 * 单条触发器声明（落盘形态：嵌入 [BlueprintManifest.triggers]）。
 *
 * @property batteryThresholdPercent 电量阈值 1..100（仅充电 / 电量类可用；null = 不设阈值）
 * @property packageFilter 包名过滤（仅安装 / 卸载类可用；null / 空 = 任意包）
 */
@Serializable
data class BlueprintTrigger(
    val type: TriggerType,
    val batteryThresholdPercent: Int? = null,
    val packageFilter: String? = null,
)

/** 运行期事件（不落盘）：由广播接收器化为本形态后交给判定内核。 */
data class TriggerEvent(
    val type: TriggerType,
    /** 事件发生时的电量（0..100）；取不到为 null（有阈值的触发器将因缺值而不命中）。 */
    val batteryPercent: Int? = null,
    /** 事件相关的包名（仅安装 / 卸载类才有）。 */
    val packageName: String? = null,
)

/**
 * 系统广播 action ↔ 触发类型的唯一映射（纯 JVM，零 Android 依赖 —— 可单测）。
 *
 * 有意使用字面量而非 `Intent.ACTION_*`：本文件是零 Android 依赖的判定内核，单测
 * 可不依赖 android.jar 直接校验映射。字面量取值与对应 `Intent.ACTION_*` 常量逐一
 * 相同（模块清单同名注释并列，便于人工对账）。
 */
object TriggerActions {

    const val BOOT_COMPLETED = "android.intent.action.BOOT_COMPLETED"
    const val POWER_CONNECTED = "android.intent.action.ACTION_POWER_CONNECTED"
    const val POWER_DISCONNECTED = "android.intent.action.ACTION_POWER_DISCONNECTED"
    const val BATTERY_LOW = "android.intent.action.BATTERY_LOW"
    const val BATTERY_OKAY = "android.intent.action.BATTERY_OKAY"
    const val PACKAGE_ADDED = "android.intent.action.PACKAGE_ADDED"

    /** 卸载：清单静态注册用（系统豁免广播 `Intent.ACTION_PACKAGE_FULLY_REMOVED`）。 */
    const val PACKAGE_FULLY_REMOVED = "android.intent.action.PACKAGE_FULLY_REMOVED"

    /** 触发类型 → 承载它的系统广播 action。 */
    fun actionFor(type: TriggerType): String = when (type) {
        TriggerType.BOOT -> BOOT_COMPLETED
        TriggerType.POWER_CONNECTED -> POWER_CONNECTED
        TriggerType.POWER_DISCONNECTED -> POWER_DISCONNECTED
        TriggerType.BATTERY_LOW -> BATTERY_LOW
        TriggerType.BATTERY_OKAY -> BATTERY_OKAY
        TriggerType.PACKAGE_ADDED -> PACKAGE_ADDED
        TriggerType.PACKAGE_REMOVED -> PACKAGE_FULLY_REMOVED
    }

    /**
     * 必须由进程动态注册的动作集 —— 由各类型的 [TriggerDelivery.CONTEXT_REGISTERED]
     * 义务派生，杜绝「契约说动态注册、接收器却漏列」的两处失同步。
     */
    val dynamicActions: List<String> =
        TriggerType.entries
            .filter { it.delivery == TriggerDelivery.CONTEXT_REGISTERED }
            .map { actionFor(it) }

    /**
     * 广播 → [TriggerEvent]（未知 / 空 action → null，绝不臆造事件）。
     *
     * 字段按类型适用范围裁剪：只有支持阈值的类型带电量、只有包名作用域的类型带
     * 包名，避免把不相干字段塞进事件混淆判定。
     */
    fun toEvent(action: String?, dataPackage: String?, batteryPercent: Int?): TriggerEvent? {
        val type = when (action) {
            BOOT_COMPLETED -> TriggerType.BOOT
            POWER_CONNECTED -> TriggerType.POWER_CONNECTED
            POWER_DISCONNECTED -> TriggerType.POWER_DISCONNECTED
            BATTERY_LOW -> TriggerType.BATTERY_LOW
            BATTERY_OKAY -> TriggerType.BATTERY_OKAY
            PACKAGE_ADDED -> TriggerType.PACKAGE_ADDED
            PACKAGE_FULLY_REMOVED -> TriggerType.PACKAGE_REMOVED
            else -> return null
        }
        return TriggerEvent(
            type = type,
            batteryPercent = if (type.thresholdDirection != null) batteryPercent else null,
            packageName = if (type.packageScoped) dataPackage?.takeIf { it.isNotBlank() } else null,
        )
    }
}

/**
 * 触发器登记表：集中声明各类型的权限与降级行为（FR-001 / FR-002）。
 *
 * 免权限类型（开机 / 充电 / 电量 / 安装卸载）恒可注册；需权限类型在被拒时
 * 不注册并由 [degradation] 给出人话提示。本版全部类型均免权限，该字段为
 * 后续「网络变化 / Shizuku 可用」等动态触发器预留。
 */
object TriggerRegistry {

    /** 免权限或所需权限已授予 → 可注册。 */
    fun available(type: TriggerType, isGranted: (String) -> Boolean): Boolean =
        type.requiredPermission?.let { isGranted(it) } ?: true

    /** 不可注册时的人话降级说明（可注册 → null）。 */
    fun degradation(type: TriggerType): String? =
        type.requiredPermission?.let { "缺少权限「$it」，该触发器未注册" }

    /** 类型人话标签（UI 徽章共用）。 */
    fun label(type: TriggerType): String = type.label
}

/** 触发器判定内核（纯函数）：判断一条事件是否命中某条触发器声明。 */
object TriggerMatcher {

    /**
     * 事件 → 触发器声明是否命中：
     *  1. 类型必须相等；
     *  2. 有包名过滤时事件包名必须相等；
     *  3. 有电量阈值时事件电量必须存在且按方向比较（取不到电量 → 不命中，绝不猜测）。
     */
    fun matches(trigger: BlueprintTrigger, event: TriggerEvent): Boolean {
        if (trigger.type != event.type) return false
        trigger.packageFilter?.let { if (it != event.packageName) return false }
        val threshold = trigger.batteryThresholdPercent ?: return true
        val level = event.batteryPercent ?: return false
        return when (trigger.type.thresholdDirection) {
            ThresholdDirection.AT_LEAST -> level >= threshold
            ThresholdDirection.AT_MOST -> level <= threshold
            null -> false
        }
    }

    /** 任一触发器命中即为命中。 */
    fun matchesAny(triggers: List<BlueprintTrigger>, event: TriggerEvent): Boolean =
        triggers.any { matches(it, event) }
}

/**
 * 冷却 / 去重闸（FR-003）：同一「蓝图 id + 事件类型」在窗口内至多触发一次，
 * 防系统广播风暴（如充电反复插拔、安装批量回调）重复执行同一蓝图。
 *
 * 时间由调用方显式传入（纯 JVM，单测用固定时刻即可锁定语义）。
 */
class TriggerCooldownGate(private val cooldownMillis: Long) {

    private val lastFired = HashMap<String, Long>()

    init {
        require(cooldownMillis >= 0) { "cooldownMillis 不能为负：$cooldownMillis" }
    }

    /** 是否放行（并记录本次触发时刻）。窗口内重复事件 → false。 */
    fun shouldFire(blueprintId: String, eventType: TriggerType, atMillis: Long): Boolean {
        val key = windowKey(blueprintId, eventType)
        val last = lastFired[key]
        if (last != null && atMillis - last < cooldownMillis) return false
        lastFired[key] = atMillis
        return true
    }

    /** 遗忘某蓝图某类型的窗口（蓝图被删除 / 停用后调用）。 */
    fun forget(blueprintId: String, eventType: TriggerType) {
        lastFired.remove(windowKey(blueprintId, eventType))
    }

    /** 清理已过期条目，返回清理条数（长时间运行不含糊膨胀）。 */
    fun prune(atMillis: Long): Int {
        val before = lastFired.size
        val iterator = lastFired.entries.iterator()
        while (iterator.hasNext()) {
            if (atMillis - iterator.next().value >= cooldownMillis) iterator.remove()
        }
        return before - lastFired.size
    }

    /** 当前登记的窗口数（诊断 / 单测）。 */
    fun size(): Int = lastFired.size

    companion object {
        /** 窗口键（单射：蓝图 id + 事件类型名）。 */
        fun windowKey(blueprintId: String, eventType: TriggerType): String =
            "$blueprintId|${eventType.name}"
    }
}

/**
 * 事件触发选择器（纯函数）：
 *  - [armed] 选出「事件蓝图」（无 schedule 且声明了触发器）—— 与定时蓝图天然
 *    互斥（FR-004：定时蓝图绝不因系统事件而执行）；
 *  - [triggered] 从一批蓝图里选出被本次事件命中的。
 */
object TriggerArbiter {

    fun armed(blueprints: List<BlueprintManifest>): List<BlueprintManifest> =
        blueprints.filter { it.schedule == null && it.triggers.isNotEmpty() }

    fun triggered(blueprints: List<BlueprintManifest>, event: TriggerEvent): List<BlueprintManifest> =
        blueprints.filter { TriggerMatcher.matchesAny(it.triggers, event) }
}
