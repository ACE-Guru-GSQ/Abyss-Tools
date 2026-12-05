package com.abyss.tools.feature.blueprint

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 任务蓝图的纯 JVM 数据契约（kotlinx.serialization，零 Android 依赖 —— 可单测）。
 *
 * 一张蓝图 = 元信息 + 步骤链 + 可选定时调度：
 *  - [BlueprintStep.type] 为 [StepType.SHELL] 时 content 是经 Shizuku（adb shell
 *    上下文）执行的命令原文；
 *  - [StepType.TOAST] 时 content 是提示文案（引擎恒成功，UI 层展示为系统 Toast）；
 *  - [StepType.DELAY] 时 content 是毫秒数（1..600000，反序列化后校验）。
 *
 * fail-closed 纪律（对齐仓库数据契约铁律）：非法蓝图在 [BlueprintParser.parse]
 * 就地拒绝并给出带字段名的人话错误，绝不猜测补全、绝不静默放行。
 */

/** 步骤类型（序列化按枚举名，白名单之外的值在反序列化即被拒）。 */
enum class StepType {
    SHELL,
    TOAST,
    DELAY,

    /** N-BP-001（v0.10.22）：设置命名变量（value 可嵌 {var} 引用）。 */
    SET,

    /** N-BP-001：条件跳转（真 → 跳 label；假 → 顺序执行下一条）。 */
    IF,

    /** N-BP-001：无条件跳转到 label。 */
    GOTO,

    /** N-BP-001：把 label 指定的步骤块重复执行 n 次（有界步数预算）。 */
    REPEAT,

    /** N-BP-001：子蓝图调用（content = 目标蓝图 id）。 */
    CALL,
}

/**
 * IF 的条件（纯数据比较，不执行任意代码）：
 * 运行时先对 left/right 做 {var} 替换再比较。
 */
@Serializable
data class BpCondition(
    /** 左操作数（可含 {var} 引用）。 */
    val left: String,
    /** 比较算子（见 [BpConditionOp]，枚举名序列化，白名单即拒非法值）。 */
    val op: BpConditionOp,
    /** 右操作数（可含 {var} 引用；empty/exists 类算子忽略）。 */
    val right: String = "",
)

/** 纯数据比较算子（不执行任意代码）。 */
@Serializable
enum class BpConditionOp {
    EQ,
    NE,
    CONTAINS,
    STARTS_WITH,
    ENDS_WITH,
    EMPTY,
    NOT_EMPTY,
    /** left 为数字且 ≤ right（非数字判 false，不抛）。 */
    NUM_LE,
    /** left 为数字且 ≥ right。 */
    NUM_GE,
}

/** 单个步骤。 */
@Serializable
data class BlueprintStep(
    val type: StepType,
    val content: String,
    /** SHELL 专属：成功探测子串（exit 0 之外还需 stdout 包含它才算成功）。 */
    val successProbe: String? = null,
    /** 本步失败后是否继续执行后续步骤（默认中断整链）。 */
    val continueOnFailure: Boolean = false,
    /** SHELL 专属：单步超时秒数（默认 30；引擎按不小于 1 秒执行）。 */
    val timeoutSeconds: Int = 30,

    // ── N-BP-001（v0.10.22）：调用链与变量（全部带默认值 → 旧 JSON 零改动）──

    /** 步骤标签（GOTO / IF / REPEAT 的跳转目标；步内可空）。 */
    val label: String? = null,

    /** SET：变量名；SHELL：可选的 stdout 捕获变量名。 */
    val variable: String? = null,

    /** SET：字面值（可嵌 {var} / {prev_output} 引用）。 */
    val value: String? = null,

    /** IF：条件（必填）；跳转目标统一走 content（目标步骤的 label 名）。 */
    val condition: BpCondition? = null,

    /** REPEAT：重复次数（0..1000）；CALL：深度上限内递归仍由全局步数预算兜底。 */
    val repeatCount: Int? = null,
)

/**
 * 定时调度（AlarmManager 精确闹钟）。v0.9.0 起双模式：
 *  - 间隔模式：[intervalMinutes] 每 N 分钟一轮（省电纪律 ≥ 15）；
 *  - 每日模式：[dailyAtMinute] 每天固定时刻（日内分钟 0..1439，如 8:05 = 485）。
 *
 * 两字段互斥（恰好一个非 null）—— 序列化双双带默认值，旧版蓝图的
 * `{"intervalMinutes": 30}` 形态反序列化后就是纯间隔模式，向前兼容。
 */
@Serializable
data class BlueprintSchedule(
    val intervalMinutes: Int? = null,
    val dailyAtMinute: Int? = null,
) {
    init {
        require((intervalMinutes != null) xor (dailyAtMinute != null)) {
            "schedule 必须二选一：intervalMinutes（间隔模式）或 dailyAtMinute（每日模式）"
        }
    }

    /** 每日模式的时刻文案（HH:mm，24 小时制）。 */
    val dailyLabel: String
        get() = SchedulePlanner.formatDailyMinute(dailyAtMinute ?: 0)
}

/**
 * 调度排程纯数学（零 Android 依赖 —— 可单测）。
 *
 * 每日模式的下一次触发点：今天已过（当前时刻 ≥ 今日的 dailyAtMinute）
 * 则排明天，否则排今天 —— 经 java.util.Calendar 以本地时区折算（纯 JVM，
 * 单测可控）。间隔模式直接 now + N 分钟，无需本对象。
 */
object SchedulePlanner {

    /** 每日模式合法区间：0..1439（0:00 .. 23:59）。 */
    const val DAILY_MIN = 0
    const val DAILY_MAX = 24 * 60 - 1

    /** 日内分钟 → "HH:mm"（零填充，24 小时制）。 */
    fun formatDailyMinute(minuteOfDay: Int): String {
        require(minuteOfDay in DAILY_MIN..DAILY_MAX) { "日内分钟非法：$minuteOfDay" }
        return "%02d:%02d".format(minuteOfDay / 60, minuteOfDay % 60)
    }

    /** 日内分钟 → 下一次触发的墙钟时间戳（今天未到排今天，否则明天）。 */
    fun nextDailyAt(dailyAtMinute: Int, now: Long): Long {
        require(dailyAtMinute in DAILY_MIN..DAILY_MAX) { "日内分钟非法：$dailyAtMinute" }
        val calendar = java.util.Calendar.getInstance()
        calendar.timeInMillis = now
        calendar.set(java.util.Calendar.HOUR_OF_DAY, dailyAtMinute / 60)
        calendar.set(java.util.Calendar.MINUTE, dailyAtMinute % 60)
        calendar.set(java.util.Calendar.SECOND, 0)
        calendar.set(java.util.Calendar.MILLISECOND, 0)
        // 今天该时刻已过（含“恰好此刻” —— 排明天避免双触发）→ 加一天
        if (calendar.timeInMillis <= now) {
            calendar.add(java.util.Calendar.DAY_OF_YEAR, 1)
        }
        return calendar.timeInMillis
    }

    /** 调度的人话标签（列表徽章 / 调度清单共用）。 */
    fun scheduleLabel(schedule: BlueprintSchedule): String = when {
        schedule.intervalMinutes != null -> "每 ${schedule.intervalMinutes} 分钟"
        schedule.dailyAtMinute != null -> "每天 ${formatDailyMinute(schedule.dailyAtMinute)}"
        else -> "未调度"
    }
}

/** 蓝图清单（filesDir/blueprints/&lt;id&gt;.json 的落盘形态）。 */
@Serializable
data class BlueprintManifest(
    val id: String,
    val name: String,
    val description: String = "",
    val steps: List<BlueprintStep>,
    val schedule: BlueprintSchedule? = null,
    /** N-BP-002：事件触发器（与 [schedule] 互斥，二选一 —— 见解析器校验闸）。 */
    val triggers: List<BlueprintTrigger> = emptyList(),
)

/**
 * 蓝图解析 + 校验（纯函数）：
 *  - kotlinx JSON 反序列化（ignoreUnknownKeys，向前兼容）；
 *  - 反序列化后校验：id 非空且 ^[a-z0-9-]+$（id 同时是存储文件名）、
 *    name 非空、steps 非空、SHELL 命令非空、DELAY 毫秒 1..600000、
 *    调度双模式值域（间隔 ≥ 15 分钟 / 每日日内分钟 0..1439）；
 *  - 任何失败 → Result.failure（人话错误带字段名，绝不部分放行）。
 */
object BlueprintParser {

    /** 调度最小间隔（分钟）。 */
    const val MIN_INTERVAL_MINUTES = 15

    /** DELAY 毫秒合法区间。 */
    const val DELAY_MIN_MS = 1
    const val DELAY_MAX_MS = 600_000

    /** N-BP-001：REPEAT 次数上限（有界防失控）。 */
    const val REPEAT_MAX = 1000

    /** N-BP-002：电量阈值合法区间（百分比）。 */
    const val BATTERY_THRESHOLD_MIN = 1
    const val BATTERY_THRESHOLD_MAX = 100

    /** N-BP-001：变量名字符集（字母/下划线开头，后随字母数字下划线）。 */
    val VAR_PATTERN: Regex = Regex("^[A-Za-z_][A-Za-z0-9_]*$")

    /** N-BP-001：标签字符集（比变量宽一档：允许连字符）。 */
    val LABEL_PATTERN: Regex = Regex("^[A-Za-z_][A-Za-z0-9_-]*$")

    private val ID_PATTERN = Regex("^[a-z0-9-]+$")

    /** kotlinx「缺字段」报文的两种历史形态（1.5- 与 1.6+），统一抽取字段名。 */
    private val MISSING_FIELD = Regex("Missing field (?:for a required parameter )?'([A-Za-z0-9_]+)'")

    private val json = Json { ignoreUnknownKeys = true }
    private val prettyJson = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    /** JSON 文本 → 校验通过的蓝图；坏 JSON / 校验不过 → 人话 failure。 */
    fun parse(raw: String): Result<BlueprintManifest> = runCatching {
        val manifest = decode(raw)
        validate(manifest)
        manifest
    }

    /**
     * 校验的消息版（单测 / 诊断复用）：通过返回空串；不通过返回人话错误
     * （不抛 —— 调用方按「非空 = 有错」消费）。
     */
    fun validateCatching(manifest: BlueprintManifest): String =
        try {
            validate(manifest)
            ""
        } catch (e: IllegalArgumentException) {
            e.message ?: e.javaClass.simpleName
        }

    /** 反序列化后校验（[BlueprintStore.saveUser] 落盘前复用同一道闸）。 */
    fun validate(manifest: BlueprintManifest) {
        require(manifest.id.isNotEmpty()) { "id 不能为空" }
        require(ID_PATTERN.matches(manifest.id)) {
            "id「${manifest.id}」非法 —— 只允许小写字母、数字和连字符（-）"
        }
        require(manifest.name.isNotBlank()) { "name 不能为空" }
        require(manifest.steps.isNotEmpty()) { "steps 不能为空 —— 至少要有一个步骤" }

        manifest.steps.forEachIndexed { index, step ->
            val where = "第 ${index + 1} 步（${step.type}）"
            when (step.type) {
                StepType.SHELL -> require(step.content.isNotBlank()) {
                    "$where 的 content（SHELL 命令）不能为空"
                }

                StepType.DELAY -> {
                    val ms = step.content.trim().toIntOrNull()
                    require(ms != null) {
                        "$where 的 content 必须是整数毫秒数，当前是「${step.content}」"
                    }
                    require(ms in DELAY_MIN_MS..DELAY_MAX_MS) {
                        "$where 的毫秒数必须在 $DELAY_MIN_MS..$DELAY_MAX_MS 之间，当前是 $ms"
                    }
                }

                StepType.TOAST -> Unit // 文案无格式约束，引擎恒成功

                // ── N-BP-001（v0.10.22）：调用链与变量步骤的字段级校验 ──

                StepType.SET -> {
                    require(!step.variable.isNullOrBlank()) { "$where（SET）的 variable（变量名）不能为空" }
                    require(VAR_PATTERN.matches(step.variable!!)) {
                        "$where 的 variable「${step.variable}」非法：只允许字母/下划线开头，后随字母数字下划线"
                    }
                    require(step.value != null) { "$where（SET）的 value（字面值）必填（可为空串）" }
                }

                StepType.IF -> {
                    require(step.condition != null) { "$where（IF）的 condition 不能为空" }
                    require(step.content.isNotBlank()) {
                        "$where（IF）的 content（真分支目标 label）不能为空"
                    }
                }

                StepType.GOTO -> require(step.content.isNotBlank()) {
                    "$where（GOTO）的 content（目标 label）不能为空"
                }

                StepType.REPEAT -> {
                    val count = step.repeatCount
                    require(count != null) { "$where（REPEAT）的 repeatCount 不能为空" }
                    require(count in 0..REPEAT_MAX) {
                        "$where 的 repeatCount 必须在 0..$REPEAT_MAX 之间，当前是 $count"
                    }
                    require(step.content.isNotBlank()) {
                        "$where（REPEAT）的 content（跳回目标 label）不能为空"
                    }
                }

                StepType.CALL -> {
                    require(step.content.isNotBlank()) { "$where（CALL）的 content（目标蓝图 id）不能为空" }
                    require(ID_PATTERN.matches(step.content)) {
                        "$where 的 CALL 目标 id「${step.content}」非法：只允许小写字母、数字和连字符（-）"
                    }
                }
            }
        }

        // ── N-BP-001：标签唯一性 + 跳转引用可解析（GOTO/IF/REPEAT 静态验证）──
        val labels = manifest.steps.mapNotNull { it.label }
        require(labels.size == labels.toSet().size) {
            "label 重复定义：" + labels.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.joinToString("、")
        }
        labels.forEach { label ->
            require(LABEL_PATTERN.matches(label)) {
                "label「$label」非法：只允许字母/下划线开头，后随字母数字下划线连字符"
            }
        }
        manifest.steps.forEachIndexed { index, step ->
            val where = "第 ${index + 1} 步（${step.type}）"
            val target = when (step.type) {
                StepType.IF, StepType.GOTO, StepType.REPEAT -> step.content
                else -> return@forEachIndexed
            }
            require(labels.contains(target)) {
                "$where 的跳转目标 label「$target」不存在（可用标签：${labels.joinToString("、").ifEmpty { "无" }}）"
            }
        }
        // SHELL 的 stdout 捕获变量名同值域（可空但给了就得合法）
        manifest.steps.forEachIndexed { index, step ->
            if (step.type == StepType.SHELL && step.variable != null) {
                require(VAR_PATTERN.matches(step.variable)) {
                    "第 ${index + 1} 步（SHELL）的 variable「${step.variable}」非法：变量名只允许字母/下划线开头，后随字母数字下划线"
                }
            }
        }

        manifest.schedule?.let { schedule ->
            // 双模式校验（v0.9.0）：字段互斥在 BlueprintSchedule.init 闸住，
            // 这里补各自值域 —— 每种模式的人话错误分开给。
            schedule.intervalMinutes?.let { minutes ->
                require(minutes >= MIN_INTERVAL_MINUTES) {
                    "schedule.intervalMinutes 必须 ≥ $MIN_INTERVAL_MINUTES 分钟（省电纪律），" +
                        "当前是 $minutes"
                }
            }
            schedule.dailyAtMinute?.let { minute ->
                require(minute in SchedulePlanner.DAILY_MIN..SchedulePlanner.DAILY_MAX) {
                    "schedule.dailyAtMinute 必须在 ${SchedulePlanner.DAILY_MIN}.." +
                        "${SchedulePlanner.DAILY_MAX}（日内分钟），当前是 $minute"
                }
            }
        }

        // ── N-BP-002（v0.10.25）：触发器与定时互斥 + 触发器字段级校验 ──
        require(manifest.schedule == null || manifest.triggers.isEmpty()) {
            "schedule 与 triggers 互斥：一张蓝图要么定时调度，要么事件触发，二选一"
        }
        val triggerTypes = manifest.triggers.map { it.type }
        require(triggerTypes.size == triggerTypes.toSet().size) {
            "triggers 类型重复：" + triggerTypes.groupingBy { it }.eachCount()
                .filterValues { it > 1 }.keys.joinToString("、") { it.label }
        }
        manifest.triggers.forEachIndexed { index, trigger ->
            val where = "第 ${index + 1} 个触发器（${trigger.type.label}）"
            trigger.batteryThresholdPercent?.let { percent ->
                require(trigger.type.thresholdDirection != null) {
                    "$where 不支持电量阈值：仅充电 / 电量类触发器可用该字段"
                }
                require(percent in BATTERY_THRESHOLD_MIN..BATTERY_THRESHOLD_MAX) {
                    "$where 的 batteryThresholdPercent 必须在 $BATTERY_THRESHOLD_MIN.." +
                        "$BATTERY_THRESHOLD_MAX 之间，当前是 $percent"
                }
            }
            trigger.packageFilter?.let { filter ->
                require(trigger.type.packageScoped) {
                    "$where 不支持包名过滤：仅安装 / 卸载类触发器可用该字段"
                }
                require(filter.isNotBlank()) {
                    "$where 的 packageFilter 不能为空白（不限包名请省略该字段）"
                }
            }
        }
    }

    /**
     * 编辑器预填文本：pretty JSON，且剥离 schedule —— 调度由编辑页的开关 +
     * 间隔输入独立控制（单一事实来源，避免 JSON 与开关两处打架）。
     */
    fun toEditableJson(manifest: BlueprintManifest): String =
        prettyJson.encodeToString(BlueprintManifest.serializer(), manifest.copy(schedule = null))

    private fun decode(raw: String): BlueprintManifest = try {
        json.decodeFromString(BlueprintManifest.serializer(), raw)
    } catch (e: Exception) {
        // 坏 JSON / 缺字段 / 枚举值非法 / 类型不匹配 → 统一人话
        throw IllegalArgumentException(humanizeDecodeError(e))
    }

    private fun humanizeDecodeError(e: Exception): String {
        val raw = e.message ?: e.javaClass.simpleName
        val missingField = MISSING_FIELD.find(raw)?.groupValues?.get(1)
        return if (missingField != null) {
            "缺少必填字段「$missingField」（字段名拼写或 JSON 层级是否正确？）"
        } else {
            "JSON 解析失败：$raw"
        }
    }
}
