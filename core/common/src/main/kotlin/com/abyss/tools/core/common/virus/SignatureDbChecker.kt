package com.abyss.tools.core.common.virus

/**
 * 本地特征库检查器（N-VIR-003，接入 N-VIR-002 判定管线）。
 *
 * priority=15：排在哈希黑名单（10）之后、本地启发式规则（20）之前 ——
 * 黑名单为最高优先直查，本地特征库次之，启发式规则兜底。
 *
 * 行为：
 *  - 命中特征 → 返回一条 severity=[Verdict.MALICIOUS] 理由，命中即触发管线短路；
 *  - 库过期 / 从未更新 → 额外返回一条 severity=[Verdict.UNKNOWN] 理由，
 *    提示"特征库已过期"，避免用过期库给出可信的 CLEAN（FR-004）；
 *  - 未命中且库新鲜 → 返回空，交后续 checker 判定。
 *
 * 纯 JVM：时间源与策略可注入，便于单测；不做任何 IO。
 */
class SignatureDbChecker(
    private val database: SignatureDatabase,
    private val nowMsProvider: () -> Long = { System.currentTimeMillis() },
    private val policy: FreshnessPolicy = FreshnessPolicy(),
) : VerdictChecker {
    override val priority: Int = PRIORITY
    override val name: String = "signature-db"

    override fun check(subject: ScanSubject): List<VerdictReason> {
        val reasons = mutableListOf<VerdictReason>()

        val entry = database.lookup(subject.sha256)
        if (entry != null) {
            reasons += VerdictReason(
                source = "signature-db:${entry.name}",
                severity = entry.severity,
                message = "命中本地特征库：${entry.name}",
                detail = "sha256=${subject.sha256}; db=${database.dbVersion}",
            )
        }

        val freshness = database.freshness(nowMsProvider(), policy)
        if (freshness.freshness == SignatureFreshness.EXPIRED ||
            freshness.freshness == SignatureFreshness.UNKNOWN
        ) {
            reasons += VerdictReason(
                source = "signature-db:stale",
                severity = Verdict.UNKNOWN,
                message = freshness.message,
                detail = "freshness=${freshness.freshness}; ageDays=${freshness.ageDays}",
            )
        }

        return reasons
    }

    companion object {
        const val PRIORITY = 15
    }
}
