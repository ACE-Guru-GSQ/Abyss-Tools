package com.abyss.tools.feature.battery

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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

/** 已装应用条目（选择器数据；本模块不依赖工具箱模块，故自带一份）。 */
internal data class InstalledApp(
    val label: String,
    val packageName: String,
)

/**
 * 省电优化面板（N-BAT-001 FR-005 ~ FR-007）：把「谁被豁免了待机、后台被
 * 分到哪一档、接下来该动谁」三件事放在同一屏，读完就能动手。
 *
 * 视觉纪律：沿用深渊卡面家族（surfaceVariant 低透明度 + 大圆角），但省电
 * 语义用「绿=不受限 / 青=轻度 / 橙=强限制」的状态圆点表达，不引入新色值。
 */
@Composable
internal fun BatteryOptimizePanel(
    whitelist: DozeWhitelist?,
    whitelistError: String?,
    dozeState: DozeState?,
    tips: List<OptimizationTip>,
    busy: Boolean,
    apps: List<InstalledApp>?,
    bucketPkg: String,
    onBucketPkgChange: (String) -> Unit,
    bucket: StandbyBucket?,
    bucketKnown: Boolean,
    onReload: () -> Unit,
    onAddWhitelist: (String) -> Unit,
    onRemoveWhitelist: (String) -> Unit,
    onQueryBucket: (String) -> Unit,
    onSetBucket: (String, StandbyBucket) -> Unit,
) {
    var pickerTarget by remember { mutableStateOf<PickerTarget?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            DozeStatusCard(
                dozeState = dozeState,
                whitelist = whitelist,
                busy = busy,
                onReload = onReload,
            )
        }

        item {
            WhitelistCard(
                whitelist = whitelist,
                error = whitelistError,
                busy = busy,
                onAdd = { pickerTarget = PickerTarget.WHITELIST },
                onRemove = onRemoveWhitelist,
            )
        }

        item {
            StandbyBucketCard(
                pkg = bucketPkg,
                onPkgChange = onBucketPkgChange,
                bucket = bucket,
                known = bucketKnown,
                busy = busy,
                onPick = { pickerTarget = PickerTarget.BUCKET },
                onQuery = onQueryBucket,
                onSet = onSetBucket,
            )
        }

        item {
            OptimizationTipsCard(
                tips = tips,
                onUsePackage = { pkg ->
                    onBucketPkgChange(pkg)
                    onQueryBucket(pkg)
                },
            )
        }
    }

    val target = pickerTarget
    if (target != null) {
        AppPickerSheet(
            title = when (target) {
                PickerTarget.WHITELIST -> "加入免待机白名单"
                PickerTarget.BUCKET -> "选择应用看待机桶"
            },
            entries = apps.orEmpty(),
            onSelect = { pkg ->
                pickerTarget = null
                when (target) {
                    PickerTarget.WHITELIST -> onAddWhitelist(pkg)
                    PickerTarget.BUCKET -> {
                        onBucketPkgChange(pkg)
                        onQueryBucket(pkg)
                    }
                }
            },
            onDismiss = { pickerTarget = null },
        )
    }
}

private enum class PickerTarget { WHITELIST, BUCKET }

/** 深度待机状态卡：启用与否 / 当前态 / 现在能不能进深睡。 */
@Composable
private fun DozeStatusCard(
    dozeState: DozeState?,
    whitelist: DozeWhitelist?,
    busy: Boolean,
    onReload: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "深度待机",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onReload, enabled = !busy) { Text("刷新") }
        }
        Spacer(Modifier.size(4.dp))
        if (dozeState == null) {
            Text(
                text = "未读到 Doze 状态（需 Shizuku）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LabeledStatusChip(
                    text = if (dozeState.enabled == true) "Doze 已启用" else "Doze 未启用",
                    tone = if (dozeState.enabled == true) ChipTone.OK else ChipTone.WARN,
                )
                Text(
                    text = dozeState.state ?: "状态未知",
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                )
                if (dozeState.isDeepIdle) {
                    LabeledStatusChip(text = "已深睡", tone = ChipTone.OK)
                }
            }
            Spacer(Modifier.size(6.dp))
            Text(
                text = when (dozeState.canEnterIdleNow) {
                    true -> "熄屏未充电，可进入深睡"
                    false -> "充电或亮屏中，暂不深睡"
                    null -> "缺少字段，无法判定"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val count = whitelist?.size
        if (count != null) {
            Spacer(Modifier.size(6.dp))
            Text(
                text = "白名单 $count 项 · 用户 ${whitelist.userEntries.size} 项",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 免待机白名单卡：分组徽章 + 每条可移除（系统组只读）。 */
@Composable
private fun WhitelistCard(
    whitelist: DozeWhitelist?,
    error: String?,
    busy: Boolean,
    onAdd: () -> Unit,
    onRemove: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "免待机白名单",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            AssistChip(onClick = onAdd, label = { Text("加入应用") })
        }
        Spacer(Modifier.size(6.dp))
        when {
            error != null -> Text(
                text = error,
                style = MaterialTheme.typography.bodySmall,
                color = ChipTone.WARN.content,
            )

            whitelist == null -> Text(
                text = "尚未读取（点「刷新」或顶部读取）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            whitelist.entries.isEmpty() -> Text(
                text = "白名单为空：所有应用都会受深度待机约束",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            else -> whitelist.entries.take(WHITELIST_PREVIEW).forEach { entry ->
                WhitelistRow(entry = entry, busy = busy, onRemove = onRemove)
            }
        }
        if (whitelist != null && whitelist.entries.size > WHITELIST_PREVIEW) {
            Text(
                text = "另有 ${whitelist.entries.size - WHITELIST_PREVIEW} 项（系统组居多）",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private const val WHITELIST_PREVIEW = 8

@Composable
private fun WhitelistRow(
    entry: DozeWhitelistEntry,
    busy: Boolean,
    onRemove: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LabeledStatusChip(
            text = entry.group.label,
            tone = when (entry.group) {
                DozeGroup.USER -> ChipTone.INFO
                DozeGroup.TEMP -> ChipTone.WARN
                else -> ChipTone.NEUTRAL
            },
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.packageName,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = entry.uid?.let { "uid $it" } ?: entry.group.label,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (entry.group == DozeGroup.USER) {
            TextButton(onClick = { onRemove(entry.packageName) }, enabled = !busy) {
                Text("移出")
            }
        }
    }
}

/** 待机桶卡：读当前档位 + 六档显式设置（系统会自行迁移，故标注口径）。 */
@Composable
private fun StandbyBucketCard(
    pkg: String,
    onPkgChange: (String) -> Unit,
    bucket: StandbyBucket?,
    known: Boolean,
    busy: Boolean,
    onPick: () -> Unit,
    onQuery: (String) -> Unit,
    onSet: (String, StandbyBucket) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .padding(16.dp),
    ) {
        Text(
            text = "应用待机桶",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.size(6.dp))
        OutlinedTextField(
            value = pkg,
            onValueChange = onPkgChange,
            label = { Text("包名") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.size(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onPick, enabled = !busy) { Text("选择应用") }
            TextButton(onClick = { onQuery(pkg) }, enabled = !busy && pkg.isNotBlank()) {
                Text("读当前档")
            }
        }
        Spacer(Modifier.size(4.dp))
        Text(
            text = when {
                !known -> "未读取：先点「读当前档」"
                bucket == null -> "读到未知档位（不猜）"
                else -> "当前：${bucket.label}（${bucket.value}）"
            },
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.size(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StandbyBucket.entries.take(3).forEach { option ->
                FilterChip(
                    selected = bucket == option,
                    onClick = { onSet(pkg, option) },
                    enabled = !busy && pkg.isNotBlank(),
                    label = { Text(option.label) },
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StandbyBucket.entries.drop(3).forEach { option ->
                FilterChip(
                    selected = bucket == option,
                    onClick = { onSet(pkg, option) },
                    enabled = !busy && pkg.isNotBlank(),
                    label = { Text(option.label) },
                )
            }
        }
        Spacer(Modifier.size(4.dp))
        Text(
            text = "系统会按使用习惯自行迁移档位",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 建议卡：解释性文本，点条目把包名带进待机桶查询（不自动改任何东西）。 */
@Composable
private fun OptimizationTipsCard(
    tips: List<OptimizationTip>,
    onUsePackage: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .padding(16.dp),
    ) {
        Text(
            text = "优化建议",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.size(6.dp))
        tips.forEach { tip ->
            val target = tip.packageName
            val clickable = target != null
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .then(
                        if (target != null) {
                            Modifier.clickable { onUsePackage(target) }
                        } else {
                            Modifier
                        },
                    )
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LabeledStatusChip(
                    text = tip.title,
                    tone = if (clickable) ChipTone.INFO else ChipTone.NEUTRAL,
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = tip.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = tip.detail,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** 应用选择 BottomSheet（搜索 + 单选；与工具箱同款骨架，模块内自持）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppPickerSheet(
    title: String,
    entries: List<InstalledApp>,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var search by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(horizontal = 20.dp)) {
            Text(
                text = title,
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
            val filtered = if (keyword.isEmpty()) {
                entries
            } else {
                entries.filter {
                    it.label.lowercase().contains(keyword) ||
                        it.packageName.lowercase().contains(keyword)
                }
            }
            if (filtered.isEmpty()) {
                Text(
                    text = "无匹配应用",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 24.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 420.dp),
                    contentPadding = PaddingValues(bottom = 32.dp),
                ) {
                    items(filtered, key = { it.packageName }) { entry ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.medium)
                                .clickable { onSelect(entry.packageName) }
                                .padding(horizontal = 4.dp, vertical = 10.dp),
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

/** 圆形小徽章占位（保持与卡面同一形状语言；仅用于列表左侧）。 */
@Composable
private fun DotBadge(tone: ChipTone) {
    Spacer(
        modifier = Modifier
            .size(8.dp)
            .clip(CircleShape)
            .background(tone.content),
    )
}