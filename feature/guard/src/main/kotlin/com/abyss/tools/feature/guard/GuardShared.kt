package com.abyss.tools.feature.guard

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.abyss.tools.core.designsystem.component.ChipTone
import com.abyss.tools.core.designsystem.component.InfoRow
import com.abyss.tools.core.designsystem.component.StatusChip
import com.abyss.tools.core.designsystem.component.pressScale
import com.abyss.tools.core.shell.ShizukuStatus

/**
 * 深渊护盾共享组件：页头 / Shizuku 引导横幅 / 信息卡 / 命令反馈条 /
 * 可选中 chip / 键值卡 / 开关行。视觉纪律与伪装四件套、ToolScreen 的
 * 卡片家族完全同构（同 shapes.large 圆角 / 同色调）。
 */

/** 页头（返回 + 标题 + 承载徽章）。 */
@Composable
internal fun GuardHeader(
    title: String,
    badge: String = "主壳内置 · 锁机自救",
    onBack: () -> Unit,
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
            modifier = Modifier.weight(1f),
        )
        StatusChip(text = badge, tone = ChipTone.OK)
    }
}

/**
 * Shizuku 引导横幅：未运行 / 未授权时置顶展示，直达两个修复动作。
 * 已授权则什么都不显示（不打扰）。
 */
@Composable
internal fun GuardShizukuBanner(
    shizukuStatus: ShizukuStatus,
    onRequestPermission: () -> Unit,
    onOpenShizuku: () -> Unit,
) {
    val running = shizukuStatus as? ShizukuStatus.Running
    if (running?.authorized == true) return
    GuardInfoCard(
        title = if (running == null) "Shizuku 未运行" else "Shizuku 未授权",
        body = if (running == null) {
            "处置动作经 Shizuku 的 adb shell 上下文执行（免 Root），请先启动 Shizuku"
        } else {
            "Shizuku 已在运行，但深渊工具还没获得授权"
        },
        tone = ChipTone.WARN,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (running == null) {
                OutlinedButton(onClick = onOpenShizuku) { Text("打开 Shizuku") }
            } else {
                Button(onClick = onRequestPermission) { Text("立即授权") }
            }
        }
    }
}

/** 信息卡（说明 / 能力边界 / 引导）。 */
@Composable
internal fun GuardInfoCard(
    title: String,
    body: String,
    tone: ChipTone = ChipTone.NEUTRAL,
    actions: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(tone.container.copy(alpha = 0.45f))
            .padding(16.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = tone.content,
        )
        Spacer(Modifier.size(4.dp))
        Text(
            text = body,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (actions != null) {
            Spacer(Modifier.size(10.dp))
            actions()
        }
    }
}

/** 命令执行反馈条（成功绿 / 失败红，带系统原始输出摘要）。 */
@Composable
internal fun GuardExecFeedback(
    message: String?,
    isError: Boolean,
    detail: String? = null,
) {
    if (message == null) return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(
                if (isError) {
                    ChipTone.ERROR.container.copy(alpha = 0.45f)
                } else {
                    ChipTone.OK.container.copy(alpha = 0.45f)
                },
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = if (isError) ChipTone.ERROR.content else ChipTone.OK.content,
        )
        if (!detail.isNullOrBlank()) {
            Spacer(Modifier.size(2.dp))
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 可选中 chip（自绘：零实验性 API 依赖；处置策略 / 触发方式选项复用）。 */
@Composable
internal fun GuardSelectableChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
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
        modifier = modifier
            .pressScale(interaction)
            .clip(MaterialTheme.shapes.medium)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}

/** 键值卡（状态读数通用容器）。 */
@Composable
internal fun GuardKeyValueCard(title: String, rows: List<Pair<String, String>>) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .padding(16.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.size(6.dp))
        rows.forEach { (k, v) -> InfoRow(label = k, value = v) }
    }
}

/** 开关行（标题 + 说明 + Switch 右侧）。 */
@Composable
internal fun GuardSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.size(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
