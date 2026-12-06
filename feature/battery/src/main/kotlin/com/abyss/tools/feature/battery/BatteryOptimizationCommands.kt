package com.abyss.tools.feature.battery

import com.abyss.tools.core.shell.ShizukuCommands

/**
 * 省电优化指令编排（N-BAT-001 FR-005 ~ FR-008）—— 纯 JVM、零 Android 依赖。
 *
 * 三条官方通道（全部 adb shell 可用，免 Root，不触任何未公开接口）：
 *  1. **Doze 白名单**：`dumpsys deviceidle whitelist [+/-pkg]` —— 在白名单里的
 *     应用免于深度待机（Doze）的后台冻结；读出来的是「谁被豁免」，写进去的
 *     是一次显式豁免。输出有两代形态（CSV 三元组 / 「System whitelist」分组
 *     列表），解析对两者都宽容，认不出的行跳过（不猜）。
 *  2. **待机桶**：`am get-standby-bucket` / `am set-standby-bucket` ——
 *     Android 9+ 的后台调度分档（值越大限制越强，ACTIVE=10 最宽松、
 *     NEVER=50 最强）。系统会按使用习惯自行迁移，本工具只做单次显式设置，
 *     并把「原来的桶」一并交给调用方做撤销。
 *  3. **Doze 状态机**：`dumpsys deviceidle` —— 只读，用来解释「为什么现在
 *     进不了深睡」（state / enabled / 充电 / 亮屏）。
 *
 * fail-closed 纪律：包名一律经 [ShizukuCommands.requireSafeToken] 白名单
 * 校验（非法输入就地 IllegalArgumentException）；读不到 / 解析不出时返回
 * null，UI 如实报「读不到」，绝不用空表冒充「没有白名单应用」。
 */

// ── Doze 白名单 ────────────────────────────────────────────────────────────

/** 白名单分组（写死的枚举而非自由字符串：UI 与解析共用同一套语义）。 */
enum class DozeGroup(val label: String, val rank: Int) {
    /** 系统级：即使进入 idle 也豁免（最强豁免）。 */
    SYSTEM_EXCIDLE("系统·免待机", 0),
    SYSTEM("系统", 1),
    USER("用户", 2),
    TEMP("临时", 3),
    UNKNOWN("未分组", 4),
}

/** 单条白名单条目（uid = null 表示该形态没带 UID，不补零）。 */
data class DozeWhitelistEntry(
    val packageName: String,
    val uid: Int? = null,
    val group: DozeGroup = DozeGroup.UNKNOWN,
)

/** 一次白名单读取结果（entries 已按分组优先级 + 包名排序）。 */
data class DozeWhitelist(val entries: List<DozeWhitelistEntry>) {

    val userEntries: List<DozeWhitelistEntry>
        get() = entries.filter { it.group == DozeGroup.USER }

    fun contains(pkg: String): Boolean = entries.any { it.packageName == pkg }

    fun groupOf(pkg: String): DozeGroup? = entries.firstOrNull { it.packageName == pkg }?.group

    val size: Int get() = entries.size
}

/** Doze 服务当前状态（null = 该字段没在输出里出现，不猜）。 */
data class DozeState(
    val enabled: Boolean? = null,
    val state: String? = null,
    val lightState: String? = null,
    val charging: Boolean? = null,
    val screenOn: Boolean? = null,
) {
    /** 是否已进入深睡（IDLE / IDLE_MAINTENANCE 都是深度待机态）。 */
    val isDeepIdle: Boolean
        get() = state == "IDLE" || state == "IDLE_MAINTENANCE"

    /** 是否可以马上进入深睡（系统启用 + 未充电 + 熄屏）。 */
    val canEnterIdleNow: Boolean?
        get() {
            val armed = enabled ?: return null
            val chargingNow = charging ?: return null
            val screenLit = screenOn ?: return null
            return armed && !chargingNow && !screenLit
        }
}

object DeviceIdleCommands {

    fun whitelist(): String = "dumpsys deviceidle whitelist"

    fun addToWhitelist(pkg: String): String =
        "dumpsys deviceidle whitelist +" + requirePackageToken(pkg)

    fun removeFromWhitelist(pkg: String): String =
        "dumpsys deviceidle whitelist -" + requirePackageToken(pkg)

    fun state(): String = "dumpsys deviceidle"

    // 形态一（主流，appium-adb 同款）：`system,com.android.shell,2000`
    private val CSV_LINE = Regex(
        """^(system-excidle|system|user|temp)\s*,\s*([A-Za-z0-9._]+)\s*(?:,\s*(\d+))?\s*$""",
    )

    // 形态二（分组列表）：「System whitelist (size=1)」/「User whitelist」/「Whitelist」
    private val GROUP_HEADER = Regex("""(?i)^(system-excidle|system|user|temp)\s+whitelist\b.*$""")
    private val BARE_HEADER = Regex("""(?i)^whitelist\b.*$""")

    // 分组形态里的条目行：`com.foo.bar (10143)`（UID 可选）
    private val ENTRY_LINE = Regex("""^([A-Za-z0-9._]+)(?:\s*\(\s*(\d+)\s*\))?$""")

    /**
     * 解析白名单输出。两种形态同时支持：
     *
     * ```
     * system-excidle,com.android.shell,2000
     * system,com.google.android.gms,1000
     * user,io.appium.settings,10157
     * ```
     * ```
     * System whitelist (size=1)
     *   com.android.phone (10143)
     * User whitelist (size=1)
     *     com.android.cts.verifier (10134)
     * ```
     *
     * 一行都没认出来（含空输出 / 命令被拒绝）→ null：调用方必须显示
     * 「读不到」，而不是把 0 条渲染成「白名单为空」。
     */
    fun parseWhitelist(output: String): DozeWhitelist? {
        val entries = LinkedHashMap<String, DozeWhitelistEntry>()
        var currentGroup: DozeGroup? = null
        var recognized = false

        output.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty()) return@forEach

            CSV_LINE.find(line)?.let { match ->
                recognized = true
                putEntry(
                    entries,
                    packageName = match.groupValues[2],
                    uid = match.groupValues[3].toIntOrNull(),
                    group = groupFromToken(match.groupValues[1]),
                )
                return@forEach
            }

            GROUP_HEADER.find(line)?.let { match ->
                currentGroup = groupFromToken(match.groupValues[1])
                recognized = true
                return@forEach
            }

            if (BARE_HEADER.find(line) != null) {
                // 无分组前缀的「Whitelist:」按用户组处理（用户写入的条目都在这里）
                currentGroup = DozeGroup.USER
                recognized = true
                return@forEach
            }

            // 分组列表里的裸 `user` 行（部分 ROM 用它再嵌一层）
            if (line.equals("user", ignoreCase = true)) {
                currentGroup = DozeGroup.USER
                return@forEach
            }

            val group = currentGroup ?: return@forEach
            ENTRY_LINE.find(line)?.let { match ->
                recognized = true
                putEntry(
                    entries,
                    packageName = match.groupValues[1],
                    uid = match.groupValues[2].toIntOrNull(),
                    group = group,
                )
            }
        }

        if (!recognized) return null
        return DozeWhitelist(entries.values.sortedWith(compareBy({ it.group.rank }, { it.packageName })))
    }

    /** 同一包出现在多组时保留更强豁免（system-excidle > system > user > temp）。 */
    private fun putEntry(
        entries: MutableMap<String, DozeWhitelistEntry>,
        packageName: String,
        uid: Int?,
        group: DozeGroup,
    ) {
        val existing = entries[packageName]
        if (existing == null || group.rank < existing.group.rank) {
            entries[packageName] = DozeWhitelistEntry(
                packageName = packageName,
                uid = uid ?: existing?.uid,
                group = group,
            )
        } else if (existing.uid == null && uid != null) {
            entries[packageName] = existing.copy(uid = uid)
        }
    }

    private fun groupFromToken(token: String): DozeGroup = when (token.trim().lowercase()) {
        "system-excidle" -> DozeGroup.SYSTEM_EXCIDLE
        "system" -> DozeGroup.SYSTEM
        "user" -> DozeGroup.USER
        "temp" -> DozeGroup.TEMP
        else -> DozeGroup.UNKNOWN
    }

    private val ENABLED_LINE = Regex("""(?i)^\s*(?:mEnabled|enabled)\s*[=:]\s*(true|false|1|0)\s*$""")
    private val STATE_LINE = Regex("""(?i)^\s*(?:mState|state)\s*[=:]\s*([A-Z_]+)\s*$""")
    private val LIGHT_LINE = Regex("""(?i)^\s*(?:mLightState|light[_-]?state)\s*[=:]\s*([A-Z_]+)\s*$""")
    private val CHARGING_LINE = Regex("""(?i)^\s*(?:mCharging|charging)\s*[=:]\s*(true|false)\s*$""")
    private val SCREEN_LINE = Regex("""(?i)^\s*(?:mScreenOn|screen[_-]?on|mScreenOn)\s*[=:]\s*(true|false)\s*$""")

    /**
     * 解析 `dumpsys deviceidle` 的关键字段。一个字段都没读到 → null
     * （命令被拒绝 / 厂商裁剪了输出时，UI 显示「读不到」而不是编造 ACTIVE）。
     */
    fun parseState(output: String): DozeState? {
        var enabled: Boolean? = null
        var state: String? = null
        var light: String? = null
        var charging: Boolean? = null
        var screenOn: Boolean? = null
        var recognized = false

        output.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty()) return@forEach
            ENABLED_LINE.find(line)?.let {
                enabled = parseBool(it.groupValues[1])
                recognized = true
                return@forEach
            }
            STATE_LINE.find(line)?.let {
                state = it.groupValues[1].uppercase()
                recognized = true
                return@forEach
            }
            LIGHT_LINE.find(line)?.let {
                light = it.groupValues[1].uppercase()
                recognized = true
                return@forEach
            }
            CHARGING_LINE.find(line)?.let {
                charging = it.groupValues[1].equals("true", ignoreCase = true)
                recognized = true
                return@forEach
            }
            SCREEN_LINE.find(line)?.let {
                screenOn = it.groupValues[1].equals("true", ignoreCase = true)
                recognized = true
            }
        }

        if (!recognized) return null
        return DozeState(
            enabled = enabled,
            state = state,
            lightState = light,
            charging = charging,
            screenOn = screenOn,
        )
    }

    private fun parseBool(raw: String): Boolean = when (raw.lowercase()) {
        "1", "true" -> true
        else -> false
    }
}

// ── 应用待机桶（App Standby Buckets）──────────────────────────────────────

/**
 * 待机桶档位。数值来自 AOSP `UsageStatsManager` 常量（10/20/30/40/45/50）；
 * 系统只会「按使用习惯」自行迁移，这里的显式设置是排障 / 特殊场景用的，
 * 不构成长期保活承诺（Android 官方明确不鼓励强行钉桶）。
 */
enum class StandbyBucket(val cli: String, val value: Int, val label: String, val detail: String) {
    ACTIVE("active", 10, "活跃", "最宽松：后台任务 / 推送基本不受限"),
    WORKING_SET("working_set", 20, "工作集", "常用应用：轻度节流"),
    FREQUENT("frequent", 30, "常用", "定期使用：后台任务延后"),
    RARE("rare", 40, "极少", "偶尔使用：网络与任务显著延后"),
    RESTRICTED("restricted", 45, "受限", "系统强限制：基本只允许前台"),
    NEVER("never", 50, "从不", "从未使用：最强限制"),
    ;

    companion object {
        fun fromValue(value: Int): StandbyBucket? = entries.firstOrNull { it.value == value }

        fun fromCli(raw: String): StandbyBucket? =
            entries.firstOrNull { it.cli.equals(raw.trim().lowercase()) }
    }
}

object StandbyBucketCommands {

    fun get(pkg: String): String =
        "am get-standby-bucket " + requirePackageToken(pkg)

    fun set(pkg: String, bucket: StandbyBucket): String =
        "am set-standby-bucket " + requirePackageToken(pkg) + " " + bucket.cli

    /**
     * `am get-standby-bucket` 输出是桶数值（`10`）；少数 ROM 会带档位名或
     * 括号说明。先认数值、再认档位名，都不认 → null（不猜 10 也不猜 50）。
     */
    fun parse(output: String): StandbyBucket? {
        val text = output.trim()
        if (text.isEmpty() || text.contains("Exception", ignoreCase = true) ||
            text.contains("Error", ignoreCase = true)
        ) {
            return null
        }
        Regex("""\b(\d{1,2})\b""").find(text)?.let { match ->
            match.groupValues[1].toIntOrNull()?.let { value ->
                StandbyBucket.fromValue(value)?.let { return it }
            }
        }
        return StandbyBucket.entries.firstOrNull { bucket ->
            Regex("""(?i)\b${Regex.escape(bucket.cli)}\b""").containsMatchIn(text)
        }
    }
}

// ── 诊断建议（纯函数：把 batterystats 读数翻译成人话建议）─────────────────

/**
 * 一条省电建议。[packageName] 非空表示这条建议指向具体应用（可一键跳到
 * 白名单 / 待机桶操作），空表示整机级建议。
 */
data class OptimizationTip(
    val title: String,
    val detail: String,
    val packageName: String? = null,
)

object BatteryOptimizer {

    /** 排行取前 N 个应用参与建议推导（避免长尾噪声淹没结论）。 */
    const val TOP_N = 5

    /** 用户白名单超过该条数时提示「豁免过宽」—— 白名单越长，Doze 收益越小。 */
    const val WHITELIST_SOFT_LIMIT = 8

    /**
     * 由「估算段 + 白名单」推导建议。全部是解释性文本，不做任何自动处置
     * （N-BAT-001 FR-002：任何强停 / 改档都必须二次确认）。
     */
    fun tips(
        estimate: PowerEstimate,
        whitelist: DozeWhitelist?,
        uidIndex: Map<Int, List<String>>,
    ): List<OptimizationTip> {
        val tips = mutableListOf<OptimizationTip>()

        val appRows = estimate.apps.mapNotNull { row ->
            val pkg = row.uid?.let { uid -> uidIndex[uid]?.firstOrNull() } ?: return@mapNotNull null
            pkg to row.mah
        }.take(TOP_N)

        val exempted = appRows.filter { (pkg, _) -> whitelist?.contains(pkg) == true }
        val throttled = appRows.filter { (pkg, _) -> whitelist?.contains(pkg) == false }

        if (exempted.isNotEmpty()) {
            val top = exempted.maxBy { it.second }
            tips += OptimizationTip(
                title = "白名单耗电大户",
                detail = "${top.first} 免待机仍高耗电",
                packageName = top.first,
            )
        }
        if (throttled.isNotEmpty()) {
            val top = throttled.maxBy { it.second }
            tips += OptimizationTip(
                title = "已受限的耗电应用",
                detail = "${top.first} 后台已受限，耗电或来自前台",
                packageName = top.first,
            )
        }

        val drain = estimate.computedDrainMah
        val systemDrain = estimate.system.sumOf { it.mah }
        if (drain != null && drain > 0 && systemDrain / drain >= 0.5) {
            val biggest = estimate.system.maxByOrNull { it.mah }
            tips += OptimizationTip(
                title = "系统分量过半",
                detail = biggest?.let { "最高：${it.owner}（${(systemDrain * 100 / drain).toInt()}%）" }
                    ?: "屏幕与无线是主要来源",
            )
        }

        val userCount = whitelist?.userEntries?.size ?: 0
        if (userCount > WHITELIST_SOFT_LIMIT) {
            tips += OptimizationTip(
                title = "用户白名单过宽",
                detail = "$userCount 个应用免待机，偏多",
            )
        }

        if (tips.isEmpty()) {
            tips += OptimizationTip(
                title = "暂无异常",
                detail = "排行无命中，先看待机桶",
            )
        }
        return tips
    }
}

/**
 * 包名门禁（本文件唯一入口）：非空 + 不以 `-` 开头（选项形态）+ core:shell
 * 白名单字符集。省电通道的包名会直接落进 `dumpsys deviceidle whitelist +/-`
 * 与 `am set-standby-bucket`，`--help` 这类选项形态必须挡在构造期。
 */
private fun requirePackageToken(raw: String): String {
    val token = raw.trim()
    require(token.isNotEmpty()) { "包名不能为空" }
    require(!token.startsWith("-")) { "包名不能以 - 开头（选项形态，fail-closed）" }
    return ShizukuCommands.requireSafeToken(token, "包名")
}
