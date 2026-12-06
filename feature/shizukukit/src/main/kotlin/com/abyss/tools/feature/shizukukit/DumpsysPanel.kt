package com.abyss.tools.feature.shizukukit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.abyss.tools.core.designsystem.component.ChipTone
import com.abyss.tools.core.designsystem.component.LabeledStatusChip

/** 诊断类别（纯展示分组，命令本身仍走 DumpsysCommands 白名单）。 */
private enum class DumpsysCategory(val label: String) {
    ALL("全部"),
    PERFORMANCE("性能"),
    SYSTEM("系统"),
    NETWORK("网络"),
    POWER("省电"),
}

private fun categoryOf(args: String): DumpsysCategory = when {
    args.startsWith("battery") || args.startsWith("deviceidle") -> DumpsysCategory.POWER
    args.startsWith("meminfo") || args.startsWith("cpuinfo") || args.startsWith("procstats") ->
        DumpsysCategory.PERFORMANCE

    args.startsWith("netstats") -> DumpsysCategory.NETWORK
    else -> DumpsysCategory.SYSTEM
}

/**
 * Dumpsys 面板（v0.12）：从「九张同款卡片」改为「搜索 + 类别过滤 + 分类标题」，
 * 每张卡显示真正会执行的命令原文（等宽），点击即执行；输出仍进结果抽屉。
 */
@Composable
internal fun DumpsysPanel(
    runner: KitRunner,
    record: ExecRecord?,
) {
    var search by remember { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf(DumpsysCategory.ALL) }

    val keyword = search.trim().lowercase()
    val filtered = DumpsysCommands.whitelist.filter { preset ->
        (category == DumpsysCategory.ALL || categoryOf(preset.args) == category) &&
            (keyword.isEmpty() ||
                preset.title.lowercase().contains(keyword) ||
                    preset.args.lowercase().contains(keyword) ||
                    preset.detail.lowercase().contains(keyword))
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                label = { Text("搜索诊断项 / 命令") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DumpsysCategory.entries.forEach { item ->
                    FilterChip(
                        selected = item == category,
                        onClick = { category = item },
                        label = { Text(item.label) },
                    )
                }
            }
        }

        item {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(
                    text = "只读诊断",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                LabeledStatusChip(text = "白名单 ${filtered.size} 项", tone = ChipTone.INFO)
            }
        }

        if (filtered.isEmpty()) {
            item {
                Text(
                    text = "没有匹配的诊断项",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            filtered.forEach { preset ->
                item(key = preset.args) {
                    Column {
                        if (category == DumpsysCategory.ALL) {
                            Text(
                                text = categoryOf(preset.args).label,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(bottom = 4.dp),
                            )
                        }
                        KitCommandCard(
                            title = preset.title,
                            subtitle = "dumpsys ${preset.args}",
                            detail = preset.detail,
                            enabled = !runner.busy,
                            tone = when (categoryOf(preset.args)) {
                                DumpsysCategory.POWER -> ChipTone.OK
                                DumpsysCategory.NETWORK -> ChipTone.INFO
                                else -> ChipTone.NEUTRAL
                            },
                            onClick = {
                                runner.execute(CommandType.DUMPSYS, preset.title, DumpsysCommands.dumpsys(preset.args))
                            },
                        )
                    }
                }
            }
        }

        item { KitResultDock(record) }

    }
}