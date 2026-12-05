package com.abyss.tools.feature.shizukukit

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abyss.tools.core.designsystem.component.ChipTone
import com.abyss.tools.core.designsystem.component.LabeledStatusChip

/**
 * 系统设置面板（v0.12）：namespace 从下拉改成三枚常驻胶囊；键名预设做成
 * 横向胶囊带；读取结果升为「当前值」大字卡；写入前弹「旧值 → 新值」对照。
 * 语义完全不变：get 只读，put 二次确认，非法键名/值就地拒绝。
 */
@Composable
internal fun SettingsPanel(
    runner: KitRunner,
    record: ExecRecord?,
    namespace: SettingsCommands.Namespace,
    onNamespaceChange: (SettingsCommands.Namespace) -> Unit,
    key: String,
    onKeyChange: (String) -> Unit,
    value: String,
    onValueChange: (String) -> Unit,
) {
    var currentValue by remember { mutableStateOf<String?>(null) }
    var currentKnown by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmWrite by remember { mutableStateOf(false) }
    var presetOpen by remember { mutableStateOf(false) }

    fun read() {
        val command = try {
            SettingsCommands.getSetting(namespace.cli, key)
        } catch (e: IllegalArgumentException) {
            error = e.message
            return
        }
        error = null
        runner.execute(CommandType.SETTINGS, "读取 ${namespace.cli}/$key", command) { result ->
            currentKnown = true
            currentValue = if (result.isSuccess) result.stdout.trim().ifBlank { "(空)" } else null
            error = if (result.isSuccess) null else "读取被拒绝"
        }
    }

    fun write() {
        val command = try {
            SettingsCommands.putSetting(namespace.cli, key, value)
        } catch (e: IllegalArgumentException) {
            error = e.message
            return
        }
        error = null
        runner.execute(CommandType.SETTINGS, "写入 ${namespace.cli}/$key", command) { result ->
            if (!result.isSuccess) {
                error = "写入被拒绝"
                return@execute
            }
            val check = try {
                SettingsCommands.getSetting(namespace.cli, key)
            } catch (e: IllegalArgumentException) {
                error = e.message
                return@execute
            }
            runner.execute(CommandType.SETTINGS, "回读 ${namespace.cli}/$key", check) { verify ->
                currentKnown = true
                currentValue = if (verify.isSuccess) verify.stdout.trim().ifBlank { "(空)" } else null
                val readBack = currentValue
                if (verify.isSuccess && readBack != null && readBack.trim() != value.trim()) {
                    error = "回读值与写入值不一致（策略可能拦截）"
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
                KitCardTitle("命名空间")
                Spacer(Modifier.size(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsCommands.Namespace.entries.forEach { ns ->
                        FilterChip(
                            selected = ns == namespace,
                            onClick = { onNamespaceChange(ns) },
                            label = { Text(ns.cli) },
                        )
                    }
                }
                Spacer(Modifier.size(6.dp))
                Text(
                    text = "global 影响全机 / system 为系统表 / secure 只读敏感",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        item {
            KitCard {
                KitCardTitle("键名")
                Spacer(Modifier.size(8.dp))
                OutlinedTextField(
                    value = key,
                    onValueChange = onKeyChange,
                    label = { Text("如 window_animation_scale") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = { presetOpen = !presetOpen }) {
                    Text(if (presetOpen) "收起常用键" else "常用键快填")
                }
                if (presetOpen) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SettingsCommands.presets.forEach { preset ->
                            FilterChip(
                                selected = preset.key == key && preset.namespace == namespace,
                                onClick = {
                                    onNamespaceChange(preset.namespace)
                                    onKeyChange(preset.key)
                                    presetOpen = false
                                },
                                label = { Text(preset.label) },
                            )
                        }
                    }
                    Spacer(Modifier.size(6.dp))
                    Text(
                        text = SettingsCommands.presets.firstOrNull { it.key == key }
                            ?.detail ?: "点一枚胶囊自动填命名空间与键名",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item {
            CurrentValueCard(
                value = currentValue,
                known = currentKnown,
                caption = "${namespace.cli}/$key",
            )
        }

        item {
            KitCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KitCardTitle("写入值")
                    Spacer(Modifier.weight(1f))
                    LabeledStatusChip(text = "需确认", tone = ChipTone.WARN)
                }
                Spacer(Modifier.size(8.dp))
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    label = { Text("新值（空值会被拒绝）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.size(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { read() },
                        enabled = !runner.busy && key.isNotBlank(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("读取")
                    }
                    Button(
                        onClick = { confirmWrite = true },
                        enabled = !runner.busy && key.isNotBlank() && value.isNotBlank(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("写入")
                    }
                }
                KitErrorLine(error)
                KitBusyLine(runner.busy)
            }
        }

        item { KitResultDock(record) }

    }

    if (confirmWrite) {
        AlertDialog(
            onDismissRequest = { confirmWrite = false },
            title = { Text("确认写入？") },
            text = {
                Column {
                    Text(
                        text = "${namespace.cli}/$key",
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                    )
                    Spacer(Modifier.size(6.dp))
                    Text(
                        text = "旧值：${if (currentKnown) currentValue ?: "读取失败" else "未读取"}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = "新值：$value",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmWrite = false
                    write()
                }) {
                    Text("写入", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmWrite = false }) { Text("取消") }
            },
        )
    }
}

/** 当前值大字卡（等宽、可换行两行；未读取时不假装是空字符串）。 */
@Composable
private fun CurrentValueCard(value: String?, known: Boolean, caption: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "当前值",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            LabeledStatusChip(
                text = if (known) "已读取" else "未读取",
                tone = if (known) ChipTone.OK else ChipTone.NEUTRAL,
            )
        }
        Spacer(Modifier.size(4.dp))
        Text(
            text = when {
                !known -> "—"
                value == null -> "读取失败"
                else -> value
            },
            style = MaterialTheme.typography.headlineSmall,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = caption,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}