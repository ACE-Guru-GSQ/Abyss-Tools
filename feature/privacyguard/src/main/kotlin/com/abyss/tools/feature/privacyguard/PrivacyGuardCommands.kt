package com.abyss.tools.feature.privacyguard

import com.abyss.tools.core.common.diagnostics.DiagnosticsLog
import com.abyss.tools.feature.syspower.OpUsage
import com.abyss.tools.feature.syspower.SensitiveOpsCommands

/**
 * 隐私守卫时序监控引擎（N-PRV-001 FR-002）—— 纯 JVM、零 Android 依赖。
 *
 * 监控语义（诚实边界）：
 *  - 数据源 = `appops query-op` 记账回溯（复用 feature:syspower 的
 *    [SensitiveOpsCommands] 解析层，FR-003 不重复实现）—— 记账只在
 *    操作发生后有条目，**空结果是合法答案**（近期无使用）而非错误；
 *  - 「时序」= 前后两次采集快照的**差分**：某包在某敏感 op 上出现 /
 *    消失 / 模式变化，各生成一条事件；
 *  - 事件只落本地：内存时序（[PrivacyTimeline]，容量上限防膨胀）+
 *    DiagnosticsLog 本地滚动文件 —— **绝不上传**（FR-002 显式告知由
 *    UI 声明「仅记录本机」）。
 */

/** 一次采集的敏感 op 记账快照：op → 记账行集合。 */
data class OpsSnapshot(
    val atEpochMs: Long,
    val usagesByOp: Map<String, List<OpUsage>>,
)

/** 时序事件种类。 */
enum class OpsEventKind(val label: String) {
    /** 该 op 新出现一个记账包（使用 / 被授予）。 */
    APPEARED("新记账"),

    /** 已记账包的模式变化（如 default → allow）。 */
    MODE_CHANGED("模式变化"),

    /** 记账条目消失（系统清理或撤销授权）。 */
    GONE("条目消失"),
}

/** 单条时序事件。 */
data class OpsEvent(
    val atEpochMs: Long,
    val op: String,
    val pkg: String,
    val kind: OpsEventKind,
    val detail: String,
)

/**
 * 内存时序（容量上限，最新在前）：差分结果先进 [DiagnosticsLog]（本地
 * 滚动文件，持久层）再入内存时序（UI 展示层）—— 上传通道不存在。
 */
object PrivacyTimeline {

    /** 内存上限（防无界增长；更早事件已在 DiagnosticsLog 磁盘层）。 */
    const val MAX_EVENTS = 200

    private val events = ArrayDeque<OpsEvent>()

    /** 差分（纯函数）：前后快照对照 → 事件列表（时间戳取 current 采集时刻）。 */
    fun diff(previous: OpsSnapshot?, current: OpsSnapshot): List<OpsEvent> {
        if (previous == null) return emptyList()
        val out = mutableListOf<OpsEvent>()
        val ops = previous.usagesByOp.keys + current.usagesByOp.keys
        for (op in ops) {
            val before = previous.usagesByOp[op].orEmpty().associateBy { it.pkg }
            val after = current.usagesByOp[op].orEmpty().associateBy { it.pkg }
            val pkgs = before.keys + after.keys
            for (pkg in pkgs) {
                val b = before[pkg]
                val a = after[pkg]
                when {
                    b == null && a != null -> out += OpsEvent(
                        current.atEpochMs, op, pkg, OpsEventKind.APPEARED,
                        "新记账：模式 ${a.mode}",
                    )

                    b != null && a == null -> out += OpsEvent(
                        current.atEpochMs, op, pkg, OpsEventKind.GONE,
                        "记账消失（原模式 ${b.mode}）",
                    )

                    b != null && a != null && b.mode != a.mode -> out += OpsEvent(
                        current.atEpochMs, op, pkg, OpsEventKind.MODE_CHANGED,
                        "模式 ${b.mode} → ${a.mode}",
                    )
                }
            }
        }
        return out
    }

    /** 事件入时序：先落 DiagnosticsLog（本地滚动文件），再入内存（截断到上限）。 */
    fun record(newEvents: List<OpsEvent>) {
        newEvents.forEach { e ->
            DiagnosticsLog.info(
                DiagnosticsLog.Kind.GENERAL,
                "privacy-watch",
                "${e.op} ${e.pkg} ${e.kind.name} ${e.detail}",
            )
        }
        newEvents.forEach { e ->
            if (size() >= MAX_EVENTS) events.removeLast()
            events.addFirst(e)
        }
    }

    /** 采集一次快照需要执行的命令序列（op 顺序 = [SensitiveOpsCommands.QUERY_OPS]）。 */
    fun collectCommands(): List<String> = SensitiveOpsCommands.QUERY_OPS.map { SensitiveOpsCommands.queryOp(it) }

    fun snapshotView(): List<OpsEvent> = events.toList()

    fun size(): Int = events.size

    fun clear() = events.clear()
}
