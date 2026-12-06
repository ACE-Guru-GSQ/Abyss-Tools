package com.abyss.tools.feature.shizukukit

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abyss.tools.core.designsystem.component.ChipTone
import com.abyss.tools.core.designsystem.component.EmptyState
import com.abyss.tools.core.designsystem.component.LabeledStatusChip

/** 应用选择条目。 */
internal data class AppEntry(
    val label: String,
    val packageName: String,
)

/**
 * AppOps 面板（v0.12）：应用/操作项从「两个裸输入框」改成「选择器 + 预设
 * 胶囊」，查询结果升级为**大字状态卡**，三种改写动作放在状态卡正下方 ——
 * 看完状态就能立刻切换，不需要再来回滚到输入区。
 */
@Composable
internal fun AppOpsPanel(
    runner: KitRunner,
    record: ExecRecord?,
    pkg: String,
    onPkgChange: (String) -> Unit,
    op: String,
    onOpChange: (String) -> Unit,
    appEntries: List<AppEntry>?,
) {
    var pickerOpen by remember { mutableStateOf(false) }
    var manualOpen by rememberSaveable { mutableStateOf(false) }
    var customOpOpen by rememberSaveable { mutableStateOf(false) }
    var state by remember { mutableStateOf<AppOpsState?>(null) }
    var stateError by remember { mutableStateOf<String?>(null) }
    var pendingMode by remember { mutableStateOf<String?>(null) }

    val selectedLabel = appEntries?.firstOrNull { it.packageName == pkg }?.label ?: pkg

    fun query() {
        val command = try {
            AppOpsCommands.query(pkg, op)
        } catch (e: IllegalArgumentException) {
            stateError = e.message
            return
        }
        stateError = null
        runner.execute(CommandType.APPOPS, "查询 op 状态", command) { result ->
            state = if (result.isSuccess) AppOpsCommands.parseAppOps(result.stdout) else null
            stateError = when {
                !result.isSuccess -> "查询被拒绝"
                state == null -> "无法判定（输出未识别）"
                else -> null
            }
        }
    }

    fun applyMode(mode: String, action: (String, String) -> String) {
        val command = try {
            action(pkg, op)
        } catch (e: IllegalArgumentException) {
            stateError = e.message
            return
        }
        runner.execute(CommandType.APPOPS, "改写为$mode", command) { result ->
            if (result.isSuccess) {
                // 写完立刻回读，不拿「成功」冒充「已生效」
                val check = try {
                    AppOpsCommands.query(pkg, op)
                } catch (e: IllegalArgumentException) {
                    stateError = e.message
                    return@execute
                }
                runner.execute(CommandType.APPOPS, "回读 op 状态", check) { verify ->
                    state = if (verify.isSuccess) AppOpsCommands.parseAppOps(verify.stdout) else null
                }
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            KitCard {
                KitCardTitle("目标应用")
                Spacer(Modifier.size(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .clickable { pickerOpen = true }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (pkg.isBlank()) "未选择应用" else selectedLabel,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = pkg.ifBlank { "点这里从已装应用里选" },
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    LabeledStatusChip(text = "更换", tone = ChipTone.INFO)
                }
                TextButton(onClick = { manualOpen = !manualOpen }) {
                    Text(if (manualOpen) "收起手动输入" else "手动输入包名")
                }
                if (manualOpen) {
                    OutlinedTextField(
                        value = pkg,
                        onValueChange = onPkgChange,
                        label = { Text("包名") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        item {
            KitCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KitCardTitle("操作项")
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = op.ifBlank { "未选择" },
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.size(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AppOpsCommands.presets.take(6).forEach { preset ->
                        FilterChip(
                            selected = op == preset.op,
                            onClick = { onOpChange(preset.op) },
                            label = { Text(preset.label) },
                        )
                    }
                }
                TextButton(onClick = { customOpOpen = !customOpOpen }) {
                    Text(if (customOpOpen) "收起自定义 op" else "自定义 op（Android 12+ 可加 android: 前缀）")
                }
                if (customOpOpen || op.isBlank()) {
                    OutlinedTextField(
                        value = op,
                        onValueChange = onOpChange,
                        label = { Text("op 名（如 RUN_IN_BACKGROUND）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.size(8.dp))
                Button(
                    onClick = { query() },
                    enabled = !runner.busy && pkg.isNotBlank() && op.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("查询当前状态")
                }
                KitErrorLine(stateError)
            }
        }

        item {
            AppOpsStateCard(state = state, op = op, pkg = pkg)
        }

        item {
            KitCard {
                KitCardTitle("切换为")
                Spacer(Modifier.size(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { pendingMode = "allow" },
                        enabled = !runner.busy && pkg.isNotBlank() && op.isNotBlank(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("允许")
                    }
                    OutlinedButton(
                        onClick = { pendingMode = "deny" },
                        enabled = !runner.busy && pkg.isNotBlank() && op.isNotBlank(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("拒绝")
                    }
                    OutlinedButton(
                        onClick = { pendingMode = "default" },
                        enabled = !runner.busy && pkg.isNotBlank() && op.isNotBlank(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("默认")
                    }
                }
                Spacer(Modifier.size(6.dp))
                Text(
                    text = "改写会立即影响该应用的行为，需确认后执行",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                KitBusyLine(runner.busy)
            }
        }

        item { KitResultDock(record) }

    }

    if (pickerOpen) {
        AppPickerSheet(
            entries = appEntries.orEmpty(),
            onSelect = { chosen ->
                pickerOpen = false
                onPkgChange(chosen.packageName)
                state = null
            },
            onDismiss = { pickerOpen = false },
        )
    }

    pendingMode?.let { mode ->
        val label = when (mode) {
            "allow" -> "允许"
            "deny" -> "拒绝"
            else -> "默认"
        }
        AlertDialog(
            onDismissRequest = { pendingMode = null },
            title = { Text("改写为「$label」？") },
            text = { Text("$pkg · $op") },
            confirmButton = {
                TextButton(onClick = {
                    pendingMode = null
                    when (mode) {
                        "allow" -> applyMode(label, AppOpsCommands::setAllow)
                        "deny" -> applyMode(label, AppOpsCommands::setDeny)
                        else -> applyMode(label, AppOpsCommands::setDefault)
                    }
                }) {
                    Text("确认", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { pendingMode = null }) { Text("取消") } },
        )
    }
}

/** 大字状态卡：ALLOW/DENY/DEFAULT 一眼可读；未知则不猜。 */
@Composable
private fun AppOpsStateCard(state: AppOpsState?, op: String, pkg: String) {
    val tone = when (state) {
        AppOpsState.ALLOW -> ChipTone.OK
        AppOpsState.DENY -> ChipTone.ERROR
        AppOpsState.DEFAULT -> ChipTone.NEUTRAL
        null -> ChipTone.WARN
    }
    val label = when (state) {
        AppOpsState.ALLOW -> "允许"
        AppOpsState.DENY -> "拒绝"
        AppOpsState.DEFAULT -> "默认"
        null -> "未查询"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(tone.container.copy(alpha = 0.55f))
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "当前状态",
                style = MaterialTheme.typography.labelMedium,
                color = tone.content,
                modifier = Modifier.weight(1f),
            )
            LabeledStatusChip(text = label, tone = tone)
        }
        Spacer(Modifier.size(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
            color = tone.content,
        )
        Text(
            text = when {
                pkg.isBlank() || op.isBlank() -> "选好应用与操作项后查询"
                state == null -> "$pkg · $op（尚未读取）"
                else -> "$pkg · $op"
            },
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = tone.content.copy(alpha = 0.8f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 应用选择 BottomSheet（搜索 + 单选）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppPickerSheet(
    entries: List<AppEntry>,
    onSelect: (AppEntry) -> Unit,
    onDismiss: () -> Unit,
) {
    var search by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(horizontal = 20.dp)) {
            Text(
                text = "选择应用",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.size(10.dp))
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                label = { Text("搜索应用名 / 包名") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.size(8.dp))
            val keyword = search.trim().lowercase()
            val filtered = remember(entries, keyword) {
                if (keyword.isEmpty()) {
                    entries
                } else {
                    entries.filter {
                        it.label.lowercase().contains(keyword) ||
                            it.packageName.lowercase().contains(keyword)
                    }
                }
            }
            if (filtered.isEmpty()) {
                EmptyState(title = "无匹配应用", message = "换个关键词，或用手动输入包名")
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 420.dp),
                    contentPadding = PaddingValues(bottom = 32.dp),
                ) {
                    items(filtered, key = { it.packageName }) { entry ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onSelect(entry) }
                                .padding(horizontal = 6.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = entry.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    text = entry.packageName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            LabeledStatusChip(text = "选择", tone = ChipTone.INFO)
                        }
                    }
                }
            }
            Spacer(Modifier.size(8.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        }
    }
}