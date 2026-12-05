package com.abyss.tools.feature.shizukukit

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abyss.tools.core.designsystem.component.ChipTone
import com.abyss.tools.core.designsystem.component.LabeledStatusChip
import com.abyss.tools.core.designsystem.component.ShizukuGateNotice
import com.abyss.tools.core.designsystem.component.StatusChip
import com.abyss.tools.core.shell.ShellGateway
import com.abyss.tools.core.shell.ShellResult
import com.abyss.tools.core.shell.ShizukuStatus
import com.abyss.tools.core.shell.ShizukuVariant
import com.abyss.tools.core.shell.ShizukuVariants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 工具箱共享组件（v0.12 「控制台」重做）。
 *
 * 设计取向与「系统控制中心」区分开：那个页面是表单（滑杆 / 开关 / 分段），
 * 工具箱是**命令行仪表**——等宽数字、状态圆点、一行一结论、原始输出折叠
 * 到结果抽屉里。信息层级固定为：
 *   通道状态带 → 四分区导航 → 当前分区的输入与动作 → 结果抽屉
 * 视觉全部来自 AbyssTheme 与 ChipTone，无硬编码色值（ARC-006 FR-002）。
 */

/** 页头（返回 + 标题 + 一行能力说明）。 */
@Composable
internal fun KitHeader(onBack: () -> Unit) {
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
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Shizuku 工具箱",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "adb shell 通道 · 免 Root",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 通道状态带（v0.12「控制台」重做 + 权限中心纪律）。
 *  - 未就绪：不渲染状态带，直接复用其他 18 个功能页同一行 `ShizukuGateNotice`
 *    —— 授权动作收口到「仪表盘 · 权限中心」，页面顶部不再有整卡门禁；
 *  - 就绪：绿点 + 「通道就绪」+ 三个等宽指标（变体 / 执行次数 / 最近耗时），
 *    展开看四变体安装情况。
 * 底色中性，OK / WARN 只落在徽章上（ARC-006 FR-002）。两个回调保留在签名里，
 * 调用点零改动。
 */
@Composable
internal fun KitConsoleStrip(
    shizukuStatus: ShizukuStatus,
    execCount: Int,
    lastElapsedMs: Long,
    @Suppress("UNUSED_PARAMETER") onRequestPermission: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onOpenShizuku: () -> Unit,
) {
    val context = LocalContext.current
    val running = shizukuStatus as? ShizukuStatus.Running
    val ready = running?.authorized == true
    var expanded by rememberSaveable(shizukuStatus) { mutableStateOf(false) }
    val installedVariants = remember(shizukuStatus) { ShizukuVariants.installed(context) }

    if (!ready) {
        ShizukuGateNotice(running = running != null, authorized = false)
        return
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded },
        ) {
            StatusChip(text = "通道就绪", tone = ChipTone.OK)
            Text(
                text = "通道就绪",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${installedVariants.size}/${ShizukuVariant.entries.size} 变体 · $execCount 次 · ${lastElapsedMs}ms",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val chevron by animateFloatAsState(
                targetValue = if (expanded) 180f else 0f,
                animationSpec = tween(200),
                label = "console-chevron",
            )
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = if (expanded) "收起通道详情" else "展开通道详情",
                modifier = Modifier.rotate(chevron),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (expanded) {
            Spacer(Modifier.size(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ShizukuVariant.entries.forEach { variant ->
                    val installed = variant in installedVariants
                    LabeledStatusChip(
                        text = if (installed) "${variant.displayName} 已装" else "${variant.displayName} 未装",
                        tone = if (installed) ChipTone.OK else ChipTone.NEUTRAL,
                    )
                }
            }
            Spacer(Modifier.size(4.dp))
            Text(
                text = "appops / settings / dumpsys 均为官方通道",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 通用卡容器（面板区块骨架）。 */
@Composable
internal fun KitCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .padding(16.dp),
        content = content,
    )
}

/** 卡内区块标题。 */
@Composable
internal fun KitCardTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
    )
}

/** 输入校验 / 持久化的 WARN 提示行（null 不渲染）。 */
@Composable
internal fun KitErrorLine(message: String?) {
    if (message == null) return
    Text(
        text = message,
        style = MaterialTheme.typography.bodySmall,
        color = ChipTone.WARN.content,
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(ChipTone.WARN.container.copy(alpha = 0.45f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

/** 执行中指示行。 */
@Composable
internal fun KitBusyLine(busy: Boolean) {
    if (!busy) return
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(16.dp),
            strokeWidth = 2.dp,
        )
        Text(
            text = "执行中…",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 终端样式输出块：等宽字体 + 反色容器 + max-h 320dp 可滚动。
 * stdout 用 NEUTRAL（近黑终端色），stderr 用 ERROR。
 */
@Composable
internal fun TerminalBlock(
    text: String,
    tone: ChipTone = ChipTone.NEUTRAL,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(tone.container)
            .heightIn(max = 320.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = tone.content,
        )
    }
}

/** 复制按钮（ClipboardManager，含 1.6s「已复制」回显）。 */
@Composable
internal fun CopyOutputButton(text: String) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1600)
            copied = false
        }
    }
    OutlinedButton(
        onClick = {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("abyss-shizuku-kit", text))
            copied = true
        },
        enabled = text.isNotBlank(),
    ) {
        Text(if (copied) "已复制" else "复制输出")
    }
}

/** 白名单命令行卡（Dumpsys 面板）：标题 + 命令原文 + 说明，整卡可点。 */
@Composable
internal fun KitCommandCard(
    title: String,
    subtitle: String,
    detail: String,
    enabled: Boolean,
    onClick: () -> Unit,
    tone: ChipTone = ChipTone.INFO,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LabeledStatusChip(text = "可执行", tone = tone)
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "执行",
                style = MaterialTheme.typography.labelSmall,
                color = tone.content,
            )
        }
        Spacer(Modifier.size(4.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 一次执行的完整记录（结果抽屉数据源；[toHistoryItem] 派生历史条目）。 */
internal data class ExecRecord(
    val type: CommandType,
    val label: String,
    val command: String,
    /** null = 通道层失败（Shizuku 未运行 / 未授权等），人话错误见 [error]。 */
    val exitCode: Int?,
    val stdout: String,
    val stderr: String,
    val truncated: Boolean,
    val elapsedMs: Long,
    val error: String?,
) {
    fun toHistoryItem(): CommandHistoryItem = CommandHistoryItem(
        type = type,
        command = command,
        exitCode = exitCode ?: -1,
        elapsedMs = elapsedMs,
        timestamp = System.currentTimeMillis(),
    )

    fun fullOutput(): String = buildString {
        append("$ ").append(command)
        if (stdout.isNotBlank()) {
            append("\n\n").append(stdout)
        }
        if (stderr.isNotBlank()) {
            append("\n\n[stderr]\n").append(stderr.trim())
        }
    }

    val success: Boolean get() = error == null && exitCode == 0
}

/**
 * 结果抽屉（三个面板共用）：**默认折叠**成一行结论（状态点 + 标签 + exit +
 * 耗时），点开才展开命令原文与 stdout/stderr —— 原始输出不再占据整屏。
 */
@Composable
internal fun KitResultDock(record: ExecRecord?) {
    if (record == null) return
    var expanded by remember(record) { mutableStateOf(false) }
    val tone = when {
        record.error != null -> ChipTone.WARN
        record.success -> ChipTone.OK
        else -> ChipTone.ERROR
    }
    val chevron by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(200),
        label = "dock-chevron",
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LabeledStatusChip(
                text = when {
                    record.error != null -> "通道失败"
                    record.success -> "成功"
                    else -> "exit ${record.exitCode}"
                },
                tone = tone,
            )
            Text(
                text = record.label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (record.error != null) "—" else "exit ${record.exitCode}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "${record.elapsedMs}ms",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = if (expanded) "收起输出" else "展开输出",
                modifier = Modifier.rotate(chevron),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (!expanded) {
            Text(
                text = record.command,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
            )
        } else {
            Column(modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) {
                Text(
                    text = record.command,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (record.error != null) {
                    Spacer(Modifier.size(8.dp))
                    Text(
                        text = "执行失败：${record.error}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = ChipTone.ERROR.content,
                    )
                }
                if (record.stdout.isNotBlank()) {
                    Spacer(Modifier.size(8.dp))
                    TerminalBlock(text = record.stdout)
                }
                if (record.stderr.isNotBlank()) {
                    Spacer(Modifier.size(8.dp))
                    TerminalBlock(text = record.stderr.trim(), tone = ChipTone.ERROR)
                }
                Spacer(Modifier.size(10.dp))
                CopyOutputButton(text = record.fullOutput())
            }
        }
    }
}

/**
 * 执行状态机（三个面板共用）：running → ShellResult → 结果抽屉 + 历史落盘；
 * 记 `execCount` / `lastElapsedMs` 给通道状态带显示。
 */
internal class KitRunner(
    private val gateway: ShellGateway,
    private val scope: CoroutineScope,
    private val onFinished: (ExecRecord) -> Unit,
) {
    var busy by mutableStateOf(false)
        private set

    var execCount by mutableStateOf(0)
        private set

    var lastElapsedMs by mutableStateOf(0L)
        private set

    fun execute(
        type: CommandType,
        label: String,
        command: String,
        onResult: (ShellResult) -> Unit = {},
    ) {
        if (busy) return
        busy = true
        scope.launch {
            val startedAt = System.nanoTime()
            var followUp: (() -> Unit)? = null
            gateway.exec(command)
                .onSuccess { result ->
                    val elapsedMs = (System.nanoTime() - startedAt) / NANOS_PER_MILLI
                    val window = KitCommands.windowOutput(result.stdout)
                    onFinished(
                        ExecRecord(
                            type = type,
                            label = label,
                            command = command,
                            exitCode = result.exitCode,
                            stdout = window.text,
                            stderr = result.stderr,
                            truncated = window.truncated,
                            elapsedMs = elapsedMs,
                            error = null,
                        ),
                    )
                    lastElapsedMs = elapsedMs
                    execCount += 1
                    followUp = { onResult(result) }
                }
                .onFailure { e ->
                    val elapsedMs = (System.nanoTime() - startedAt) / NANOS_PER_MILLI
                    onFinished(
                        ExecRecord(
                            type = type,
                            label = label,
                            command = command,
                            exitCode = null,
                            stdout = "",
                            stderr = "",
                            truncated = false,
                            elapsedMs = elapsedMs,
                            error = e.message ?: e.javaClass.simpleName,
                        ),
                    )
                    lastElapsedMs = elapsedMs
                    execCount += 1
                }
            busy = false
            followUp?.invoke()
        }
    }

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000L
    }
}