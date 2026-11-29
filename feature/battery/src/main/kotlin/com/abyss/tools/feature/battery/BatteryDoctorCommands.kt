package com.abyss.tools.feature.battery

import com.abyss.tools.core.shell.ShizukuCommands

/**
 * 电池与性能指令编排与解析（N-BAT-001）—— 纯 JVM、零 Android 依赖。
 *
 * 数据口径（FR-001 诚实边界）：
 *  - 耗电估算来自 `dumpsys batterystats --charged` 的
 *    「Estimated power use (mAh)」段 —— 厂商 ROM 偏差 / 统计重启清零 /
 *    输出被 1MB 传输上限截断都会让读数不可用，**口径标注「尽力而为」**；
 *  - UID → 包名经 `pm list packages -U` 单次反查；
 *  - 内存来自 `/proc/meminfo`（世界可读的内核口径，无隐藏接口）。
 *
 * 收编纪律（FR-002）：
 *  - force-stop 前必须 pm path 判分区 —— 系统分区（/system /product /
 *    /vendor /odm）应用**拒绝收编**，杜绝静默强停系统应用；
 *  - 收编可撤销 = monkey 拉回 launcher（重启即回）。
 *
 * 内存纪律（FR-003）：只用公开 am 通道（send-trim-memory），不触任何
 * 未公开杀进程接口。
 */

/** 单条耗电估算行。 */
data class PowerRow(
    /** 应用侧 = uid 原文（u0a123 / 0 / 1000…）；系统分量 = 分量名。 */
    val owner: String,
    val mah: Double,
    /** uid 数值（应用行才有；null = 系统分量）。 */
    val uid: Int? = null,
    val detail: String = "",
)

/** 一次耗电估算读取结果（null = 段缺失 / 解析失败，fail-closed）。 */
data class PowerEstimate(
    val capacityMah: Double? = null,
    val computedDrainMah: Double? = null,
    /** Uid 行按 mah 降序。 */
    val apps: List<PowerRow> = emptyList(),
    /** 非 Uid 分量（屏幕 / 无线 / 蜂窝 / 待机…）。 */
    val system: List<PowerRow> = emptyList(),
)

/** /proc/meminfo 快照（kB 原值；null = 段缺失，不猜）。 */
data class MemInfo(
    val memTotalKb: Long,
    val memAvailableKb: Long?,
    val memFreeKb: Long?,
    val cachedKb: Long?,
    val swapTotalKb: Long?,
    val swapFreeKb: Long?,
) {
    /** 可用占比（0~100；未知分母时 null）。 */
    val availablePercent: Int?
        get() = memAvailableKb?.let { (it * 100 / memTotalKb).toInt() }
}

object BatteryStatsCommands {

    fun charged(): String = "dumpsys batterystats --charged"

    private val SECTION_HEADER = Regex("""Estimated power use""")

    /** 应用行：`Uid u0a123: 45.2 ( cpu=10.0 wake=2.0 )`（缩进不定，Uid 大小写两代）。 */
    private val APP_LINE = Regex("""^\s*Uid\s+(\S+):\s+([\d.]+)\s*(\([^)]*\))?.*$""", RegexOption.IGNORE_CASE)

    /** 系统分量行：`Wifi: 12.3 (...)` / `Screen: 100.2` / `Phone standby: 3.1`。 */
    private val SYSTEM_LINE = Regex("""^\s*([A-Z][A-Za-z ]*?):\s+([\d.]+)\s*(\([^)]*\))?.*$""")

    /** 合并形态：`Capacity: 4388, Computed drain: 506`；分离形态：单独两行。 */
    private val CAPACITY = Regex("""Capacity:\s*([\d.]+)""")
    private val COMPUTED = Regex("""Computed drain:\s*([\d.]+)""")

    /**
     * 解析「Estimated power use (mAh)」段：找不到段头 / 一行都没读到 → null
     * （不猜数字）；段内逐行宽容匹配，坏行跳过。段边界 = 首个空行或
     * 顶格行（实际 dump 中该段连续无空行）。
     */
    fun parsePowerEstimate(output: String): PowerEstimate? {
        val lines = output.lines()
        val headerIdx = lines.indexOfFirst { SECTION_HEADER.containsMatchIn(it) }
        if (headerIdx < 0) return null
        var capacity: Double? = null
        var computed: Double? = null
        val apps = mutableListOf<PowerRow>()
        val system = mutableListOf<PowerRow>()
        for (i in headerIdx + 1 until lines.size) {
            val raw = lines[i]
            if (raw.isBlank()) break
            if (!raw.startsWith(" ") && !raw.startsWith("\t")) break
            val capacityMatch = CAPACITY.find(raw)
            val computedMatch = COMPUTED.find(raw)
            if (capacityMatch != null) {
                capacity = capacityMatch.groupValues[1].toDoubleOrNull() ?: capacity
            }
            if (computedMatch != null) {
                computed = computedMatch.groupValues[1].toDoubleOrNull() ?: computed
            }
            // Capacity / Computed drain 行不再落入系统分量，避免重复计数。
            if (capacityMatch != null || computedMatch != null) continue
            val appMatch = APP_LINE.find(raw)
            if (appMatch != null) {
                val mah = appMatch.groupValues[2].toDoubleOrNull() ?: continue
                apps += PowerRow(
                    owner = appMatch.groupValues[1],
                    mah = mah,
                    uid = appMatch.groupValues[1].toUidInt(),
                    detail = appMatch.groupValues[3].removePrefix("(").removeSuffix(")").trim(),
                )
                continue
            }
            val sysMatch = SYSTEM_LINE.find(raw)
            if (sysMatch != null) {
                val mah = sysMatch.groupValues[2].toDoubleOrNull() ?: continue
                system += PowerRow(
                    owner = sysMatch.groupValues[1].trim(),
                    mah = mah,
                    detail = sysMatch.groupValues[3].removePrefix("(").removeSuffix(")").trim(),
                )
            }
        }
        if (capacity == null && apps.isEmpty() && system.isEmpty()) return null
        return PowerEstimate(
            capacityMah = capacity,
            computedDrainMah = computed,
            apps = apps.sortedByDescending { it.mah },
            system = system.sortedByDescending { it.mah },
        )
    }

    /**
     * uid 文本 → 数值（与 `pm list -U` 输出同源的真实编号，否则反查永远落空）：
     * u0a123 → 10123（appId = 10000 + N；App 层 10000–19999）；
     * u10a123 → 110123（userId × 100000 + appId）；纯数字原样；其余（android）null。
     */
    private fun String.toUidInt(): Int? {
        val uXa = Regex("""^u(\d+)a(\d+)$""").find(this) ?: return toIntOrNull()
        val userId = uXa.groupValues[1].toIntOrNull() ?: return null
        val appId = uXa.groupValues[2].toIntOrNull() ?: return null
        return userId * 100_000 + 10_000 + appId
    }
}

/** UID → 包名反查（`pm list packages -U` 单次全量，比逐包 pm path 便宜）。 */
object PackageUidIndex {

    fun listPackagesWithUid(): String = "pm list packages -U"

    /** 行形态宽容（历代 pm 输出差异）：`package:com.foo uid:10123` / `com.foo 10123`。 */
    private val LINE = Regex("""(?:package:)?([a-zA-Z0-9._]+)\s*(?:uid:)?\s*([0-9]+)""")

    fun parse(output: String): Map<Int, List<String>> {
        val map = mutableMapOf<Int, MutableList<String>>()
        output.lineSequence().forEach { raw ->
            val m = LINE.find(raw.trim()) ?: return@forEach
            val uid = m.groupValues[2].toIntOrNull() ?: return@forEach
            map.getOrPut(uid) { mutableListOf() }.add(m.groupValues[1])
        }
        return map
    }
}

/** 收编与内存动作（FR-002 / FR-003）。 */
object BatteryDoctorCommands {

    fun forceStop(pkg: String): String =
        "am force-stop " + ShizukuCommands.requireSafeToken(pkg, "包名")

    /** 撤销收编：monkey 拉起 launcher（公开通道，一次事件）。 */
    fun restartApp(pkg: String): String =
        "monkey -p " + ShizukuCommands.requireSafeToken(pkg, "包名") +
            " -c android.intent.category.LAUNCHER 1"

    /** 分区探测：force-stop 前必查 —— 系统分区应用拒绝收编（FR-002）。 */
    fun pmPath(pkg: String): String =
        "pm path " + ShizukuCommands.requireSafeToken(pkg, "包名")

    /** pm path 输出含系统分区路径 → 系统应用。空 / 不可解析输出按不可收编处理。 */
    fun isSystemApp(pmPathOutput: String): Boolean {
        val paths = pmPathOutput.lines()
            .map { it.substringAfter("package:", "").trim() }
            .filter { it.isNotEmpty() }
        if (paths.isEmpty()) return true
        val systemPrefixes = listOf("/system/", "/product/", "/vendor/", "/odm/", "/apex/")
        return paths.any { p -> systemPrefixes.any { p.startsWith(it) } }
    }

    fun meminfo(): String = "cat /proc/meminfo"

    /** /proc/meminfo 首段：`MemTotal:  8058644 kB`（值列后带单位）。 */
    fun parseMeminfo(output: String): MemInfo? {
        val map = mutableMapOf<String, Long>()
        output.lineSequence().take(40).forEach { raw ->
            val parts = raw.split(":", limit = 2)
            if (parts.size != 2) return@forEach
            val key = parts[0].trim()
            val value = parts[1].trim().split(Regex("\\s+")).firstOrNull()?.toLongOrNull()
            if (value != null) map[key] = value
        }
        val total = map["MemTotal"] ?: return null
        return MemInfo(
            memTotalKb = total,
            memAvailableKb = map["MemAvailable"],
            memFreeKb = map["MemFree"],
            cachedKb = map["Cached"],
            swapTotalKb = map["SwapTotal"],
            swapFreeKb = map["SwapFree"],
        )
    }

    /** 公开 am 通道请求目标收缩内存（FR-003：不触未公开杀进程接口）。 */
    fun trimMemory(pkg: String): String =
        "am send-trim-memory " + ShizukuCommands.requireSafeToken(pkg, "包名") + " all"
}
