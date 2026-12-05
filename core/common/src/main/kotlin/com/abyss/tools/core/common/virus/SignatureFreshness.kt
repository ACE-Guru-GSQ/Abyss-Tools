package com.abyss.tools.core.common.virus

/**
 * 本地特征库新鲜度（N-VIR-003 FR-004）。
 *
 * 与"是否命中"正交：即使本次扫描无任何命中，特征库若已过期也必须显著提示，
 * 而不是静默继续用过期库给出 CLEAN —— 过期库的"干净"结论不可信。
 *
 *  - FRESH：距上次成功更新在 [FreshnessPolicy.maxFreshDays] 之内。
 *  - STALE：超过新鲜阈值但未达过期阈值，提示"偏旧，建议尽快更新"。
 *  - EXPIRED：超过过期阈值，显著提示"特征库已过期"，威胁识别可能失效。
 *  - UNKNOWN：从未成功更新（updatedAtMs <= 0），等同于无可用库。
 *
 * 纯 JVM：无 Android / 网络依赖，只做时间戳与阈值的整数比较。
 */
enum class SignatureFreshness {
    FRESH,
    STALE,
    EXPIRED,
    UNKNOWN,
}

/**
 * 新鲜度阈值策略（N-VIR-003 FR-004）。
 *
 * @property maxFreshDays 距更新不超过该天数视为新鲜（含边界）。
 * @property maxStaleDays 距更新不超过该天数视为偏旧；超过则过期。
 *   必须 >= [maxFreshDays]，否则阈值区间为空。
 */
data class FreshnessPolicy(
    val maxFreshDays: Int = DEFAULT_MAX_FRESH_DAYS,
    val maxStaleDays: Int = DEFAULT_MAX_STALE_DAYS,
) {
    init {
        require(maxFreshDays >= 0) { "maxFreshDays 必须非负：$maxFreshDays" }
        require(maxStaleDays >= maxFreshDays) {
            "maxStaleDays($maxStaleDays) 必须 >= maxFreshDays($maxFreshDays)"
        }
    }

    companion object {
        const val DEFAULT_MAX_FRESH_DAYS = 7
        const val DEFAULT_MAX_STALE_DAYS = 30
    }
}

/**
 * 新鲜度评估结果。
 *
 * @property freshness 新鲜度档位。
 * @property ageDays 距上次更新的整天数；UNKNOWN 时为 -1（无更新记录）。
 * @property message 人话提示，可直接用于 UI / 审计。
 */
data class FreshnessAssessment(
    val freshness: SignatureFreshness,
    val ageDays: Long,
    val message: String,
)

/**
 * 新鲜度评估器（N-VIR-003 FR-004，纯 JVM）。
 *
 * 天数按整天向下取整；时钟回拨（now < updated）按 0 天处理，绝不产出负数天数，
 * 避免 UI 出现"更新于 -3 天前"这类坏文案。
 */
object SignatureFreshnessEvaluator {
    const val MS_PER_DAY: Long = 86_400_000L

    fun evaluate(
        updatedAtMs: Long,
        nowMs: Long,
        policy: FreshnessPolicy = FreshnessPolicy(),
    ): FreshnessAssessment {
        if (updatedAtMs <= 0L) {
            return FreshnessAssessment(
                freshness = SignatureFreshness.UNKNOWN,
                ageDays = -1L,
                message = "本地特征库尚未成功更新过，请先联网更新特征库",
            )
        }
        val rawAgeMs = nowMs - updatedAtMs
        val ageDays = if (rawAgeMs <= 0L) 0L else rawAgeMs / MS_PER_DAY
        return when {
            ageDays <= policy.maxFreshDays -> FreshnessAssessment(
                freshness = SignatureFreshness.FRESH,
                ageDays = ageDays,
                message = if (ageDays == 0L) {
                    "本地特征库为最新（今日已更新）"
                } else {
                    "本地特征库较新（${ageDays} 天前更新）"
                },
            )

            ageDays <= policy.maxStaleDays -> FreshnessAssessment(
                freshness = SignatureFreshness.STALE,
                ageDays = ageDays,
                message = "本地特征库已偏旧（${ageDays} 天前更新），建议尽快联网更新",
            )

            else -> FreshnessAssessment(
                freshness = SignatureFreshness.EXPIRED,
                ageDays = ageDays,
                message = "本地特征库已过期（${ageDays} 天前更新），威胁识别可能失效，请尽快更新",
            )
        }
    }
}
