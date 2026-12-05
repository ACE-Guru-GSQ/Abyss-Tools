package com.abyss.tools.feature.appmgr

import android.content.Context
import android.graphics.drawable.Drawable
import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.abyss.tools.core.designsystem.component.ChipTone
import com.abyss.tools.core.designsystem.component.ShizukuGateNotice
import com.abyss.tools.core.shell.ShizukuStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 应用管理器共享组件：页头 / Shizuku 门禁提示 / 通用卡容器 / 自绘 chip /
 * 应用图标渲染 / 体积与时间格式化。
 *
 * （navhub 的 ToolScreen 页头是 internal，跨模块不可复用 —— 按 DetailBar
 * 模式自写，视觉与 disguise 的 SpoofHeader 完全同构。）
 */

/** 页头（返回键 + 标题 + 可选尾随徽章）。 */
@Composable
internal fun AppManagerHeader(
    title: String,
    onBack: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "返回",
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
    }
}

/**
 * Shizuku 门禁提示（v0.11.12）：未运行 / 未授权时在页面顶部显示**一行**中性
 * 提示，已授权不渲染。修复动作统一由「仪表盘 · 权限中心」承担 —— 本卡不再
 * 放按钮，避免 18 处「去授权 / 启动 Shizuku」各说一套。
 */
@Composable
internal fun ShizukuGateCard(
    shizukuStatus: ShizukuStatus,
    @Suppress("UNUSED_PARAMETER") onRequestPermission: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onOpenShizuku: () -> Unit,
) {
    val running = shizukuStatus as? ShizukuStatus.Running
    // v0.11.12 权限中心改造：授权动作统一收口到「仪表盘 · 权限中心」，
    // 功能页不再置顶棕色引导卡（用户反馈挡眼）—— 只留一行中性提示。
    // 签名保持不变 → 全部调用点零改动编译；两个回调由权限中心接管。
    ShizukuGateNotice(
        running = running != null,
        authorized = running?.authorized == true,
    )
}

/**
 * 通用卡容器（视觉同 disguise 的卡片家族：默认 surfaceVariant 半透明，
 * 传 [tone] 时用徽章色系做引导横幅）。
 */
@Composable
internal fun AppCard(
    modifier: Modifier = Modifier,
    tone: ChipTone? = null,
    content: @Composable () -> Unit,
) {
    val containerColor = if (tone != null) {
        tone.container.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(containerColor)
            .padding(16.dp),
    ) {
        content()
    }
}

/** 可选中筛选 chip（自绘：零实验性 API 依赖，disguise 同款纪律）。 */
@Composable
internal fun AppFilterChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
        },
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}

/**
 * 应用图标渲染：loadIcon 的 Drawable → 位图（自适应图标安全缩放）。
 * 转换失败 / 无图标 → 占位方块（primaryContainer + Info），
 * 绝不因图标问题丢行。
 */
@Composable
internal fun AppIcon(icon: Drawable?, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val bitmap = remember(icon, density) {
        if (icon == null) {
            null
        } else {
            runCatching {
                val px = with(density) { 48.dp.toPx() }.toInt().coerceAtLeast(1)
                icon.toBitmap(px, px).asImageBitmap()
            }.getOrNull()
        }
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            modifier = modifier,
        )
    } else {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.primaryContainer),
        ) {
            Icon(
                imageVector = Icons.Rounded.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** 体积人话格式化（系统本地化，如 "35.4 MB"）。 */
internal fun formatBytes(context: Context, bytes: Long): String =
    Formatter.formatFileSize(context, bytes)

/** 时间戳人话格式化（列表 / 详情共用；未知值 ≤0 → "未知"）。 */
internal fun formatTimestamp(millis: Long): String =
    if (millis <= 0) {
        "未知"
    } else {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
    }
