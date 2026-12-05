package com.abyss.tools.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * 通用组件库：章节头 / 状态圆点 / 三态占位（Loading/Error/Empty）/
 * 信息行。全部从 AbyssTheme 派生颜色，业务页不手写色彩。
 *
 * UI-001（功能文案精简）：章节头副标题、行卡摘要、状态徽章文字
 * 全部退位 —— 功能卡 = 图标 + 单行标题 + 状态圆点；被删文字语义
 * 经 contentDescription 保留给无障碍朗读。
 */

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
    }
}

/** 语气化状态色：PLUGIN(青) / READY(蓝) / NEUTRAL(灰) / ERROR(红) / MAX(橙) / ULTRA(紫)。 */
enum class ChipTone(val container: Color, val content: Color) {
    INFO(Color(0xFF0F454F), Color(0xFFB4EBF7)),
    OK(Color(0xFF0E425F), Color(0xFFCBE5FF)),
    NEUTRAL(Color(0xFF1A222D), Color(0xFFB3C0CF)),
    WARN(Color(0xFF4A2B00), Color(0xFFFFDDB0)),
    ERROR(Color(0xFF93000A), Color(0xFFFFDAD6)),
    /** ARC-011 五档徽章：abyss-max（橙）。 */
    MAX(Color(0xFF5A3A00), Color(0xFFFFCF8A)),
    /** ARC-011 五档徽章：abyss-ultra（紫）。 */
    ULTRA(Color(0xFF3B1E5C), Color(0xFFD9B8FF)),
}

/**
 * 状态圆点（UI-001）：不再渲染徽章文字，仅画 8dp 圆点 —— [text] 保留
 * 在签名里作为无障碍 contentDescription（TalkBack 仍可朗读状态语义），
 * 全部既有调用点零改动编译。
 */
@Composable
fun StatusChip(text: String, tone: ChipTone = ChipTone.NEUTRAL, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .semantics { contentDescription = text }
            .size(8.dp)
            .clip(CircleShape)
            .background(tone.content),
    )
}

@Composable
fun LoadingState(message: String = "加载中…", modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(32.dp))
        Spacer(Modifier.size(12.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun ErrorState(
    message: String,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "⚠",
            style = MaterialTheme.typography.headlineMedium,
        )
        Spacer(Modifier.size(8.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (onRetry != null) {
            Spacer(Modifier.size(12.dp))
            Button(onClick = onRetry) { Text("重试") }
        }
    }
}

@Composable
fun EmptyState(title: String, message: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text = title, style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.size(4.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 键值信息行（插件详情 / 设置页通用）。 */
@Composable
fun InfoRow(label: String, value: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.34f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
    }
}

/** 图标 + 单行标题 + 徽章 的行卡（导航页工具行 / 插件行通用骨架）。 */
@Composable
fun ListRowCard(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    badge: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    // 按压反馈（v0.7.6）：interactionSource 自持并同步喂给 clickable +
    // pressScale —— 按下整卡「按进液体」缩放，spring 回弹。
    // UI-001：summary 摘要行删除；可点击卡片挂 contentDescription = title，
    // 摘要语义由 badge 内 StatusChip 圆点的 contentDescription 承接。
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .pressScale(interaction)
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .then(
                if (onClick != null) {
                    Modifier
                        .semantics { contentDescription = title }
                        .clickable(
                            interactionSource = interaction,
                            indication = null, // 涟漪让位给果冻缩放（与底栏同款纪律）
                            onClick = onClick,
                        )
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = MaterialTheme.shapes.medium,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier
                    .padding(8.dp)
                    .size(22.dp),
            )
        }
        Spacer(Modifier.size(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f),
        )
        badge?.invoke()
    }
}
