package com.abyss.tools.core.designsystem.component

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * 生效态徽章（SHL-009，方案 A.2/A.3）—— 「读回断言通过」之外的任何状态
 * 都不得用绿色「已生效」呈现。四态：
 *  - [EffectBadgeTone.APPLIED]       读回断言通过（唯一绿色态）
 *  - [EffectBadgeTone.REVERTED]      系统未接受，已自动回滚
 *  - [EffectBadgeTone.BLOCKED]       下发层失败（Shizuku 未就绪 / 被拒）
 *  - [EffectBadgeTone.PROFILE_ONLY]  仅产出档案，无消费方（非成功非失败）
 *
 * 纯展示组件（非交互）：状态语义来自 core:shell 的 EffectState，由功能层
 * 映射为本枚举 —— designsystem 不依赖 core:shell（分层纪律），签名只收
 * 纯字符串，任何模块可直接复用。
 */
enum class EffectBadgeTone(val label: String) {
    APPLIED("读回一致"),
    REVERTED("已回滚"),
    BLOCKED("被拦截"),
    PROFILE_ONLY("仅档案"),
}

/** 四态 → 语气色：APPLIED 绿 / REVERTED 橙 / BLOCKED 红 / PROFILE_ONLY 灰。 */
private fun EffectBadgeTone.chipTone(): ChipTone = when (this) {
    EffectBadgeTone.APPLIED -> ChipTone.OK
    EffectBadgeTone.REVERTED -> ChipTone.WARN
    EffectBadgeTone.BLOCKED -> ChipTone.ERROR
    EffectBadgeTone.PROFILE_ONLY -> ChipTone.NEUTRAL
}

/**
 * 生效态徽章：状态词 + 诚实标注一行（如「读回一致 · 全局真实生效 · 怕 ROM
 * 回写」）。[verifiedAtText] 传入时附读回时刻（「读回一致 · 16:20:05」）。
 */
@Composable
fun EffectBadge(
    tone: EffectBadgeTone,
    honestLabel: String,
    modifier: Modifier = Modifier,
    verifiedAtText: String? = null,
) {
    val stateText = if (verifiedAtText != null) "${tone.label} · $verifiedAtText" else tone.label
    Surface(
        color = tone.chipTone().container.copy(alpha = 0.55f),
        contentColor = tone.chipTone().content,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier
            .semantics(mergeDescendants = true) { contentDescription = "$stateText，$honestLabel" },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stateText,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.size(6.dp))
            Text(
                text = honestLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
