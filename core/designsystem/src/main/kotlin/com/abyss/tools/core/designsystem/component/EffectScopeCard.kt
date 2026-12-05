package com.abyss.tools.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * 生效范围声明卡（SHL-009，方案 A.2 EffectScope 的 UI 呈现）—— 把
 * 「改了什么 / 谁看得见 / 什么时候会失效 / 是否需要守护」从代码注释搬到
 * 用户可见的状态行。方案原话：「一个能力如果在本机永远只到『导出』，
 * 就不该用『已开启』的语气呈现」。
 *
 * 纯展示组件：参数为纯字符串（designsystem 不依赖 core:shell，分层纪律），
 * 由功能层从 EffectScope 映射填充。
 */
@Composable
fun EffectScopeCard(
    target: String,
    visibleTo: String,
    invalidatedBy: String,
    needsGuard: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "生效范围",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (needsGuard) {
                LabeledStatusChip(text = "需守护防回写", tone = ChipTone.WARN)
            }
        }
        Spacer(Modifier.size(8.dp))
        InfoRow(label = "改了什么", value = target)
        InfoRow(label = "谁看得见", value = visibleTo)
        InfoRow(label = "何时失效", value = invalidatedBy)
    }
}
