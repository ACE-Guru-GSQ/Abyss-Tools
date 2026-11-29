package com.abyss.tools.feature.syspower

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.abyss.tools.core.common.Capability
import com.abyss.tools.core.common.PrivilegeSnapshot
import com.abyss.tools.core.designsystem.component.ChipTone
import com.abyss.tools.core.designsystem.component.LabeledStatusChip
import com.abyss.tools.core.designsystem.component.SectionHeader

/**
 * 设备管理器能力面板（N-DO-001，v0.10.19）—— 官方 DPM 通道的诚实面板：
 *
 *  - FR-002：激活前的影响说明（常驻卡 + 激活对话框二次说明）；
 *  - FR-003：未激活全部动作禁用 + 引导，绝不假装生效；
 *  - FR-004：与 Shizuku 能力分区 —— 本页零 Shizuku 依赖，身份卡只报
 *    DPM / Dhizuku / 档位三项快照事实（消费 ARC-011 单一快照源）；
 *  - SEC-010：风险分级 + 确认策略（MEDIUM 弹确认、毁灭性 TYPED 输入
 *    「清除」二字）；目录 / 门槛 / 人话全部来自 [DeviceAdminCatalog] 纯 JVM 层。
 */
@Composable
fun DeviceAdminScreen(
    gateway: DevicePolicyGateway,
    snapshot: PrivilegeSnapshot,
    onOpenCapability: (Capability) -> Unit,
    onBack: () -> Unit,
) {
    val sdkInt = android.os.Build.VERSION.SDK_INT

    var identity by remember { mutableStateOf(DeviceAdminIdentity.UNKNOWN) }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var feedbackError by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<DevicePolicyAction?>(null) }
    var typedInput by remember { mutableStateOf("") }
    val journal = remember { DeviceAdminJournal() }
    var journalRows by remember { mutableStateOf<List<DeviceAdminJournal.Entry>>(emptyList()) }

    fun refreshIdentity() {
        identity = gateway.identity()
    }

    LaunchedEffect(Unit) { refreshIdentity() }

    fun refreshJournal() {
        journalRows = journal.entries()
    }

    /** 执行统一尾曲：成功后刷身份（removeActiveAdmin 会改变激活态）。 */
    fun execute(action: DevicePolicyAction) {
        if (busy) return
        busy = true
        val outcome = gateway.apply(action.op)
        feedback = outcome.message
        feedbackError = !outcome.ok
        if (outcome.ok) {
            journal.record(action.title, action.op, action.undo)
        }
        refreshIdentity()
        refreshJournal()
        busy = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // 页头：返回 + 标题 + 状态徽章
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
            Text(
                text = "设备管理器",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            LabeledStatusChip(
                text = if (identity.adminActive) "已激活" else "未激活",
                tone = if (identity.adminActive) ChipTone.OK else ChipTone.NEUTRAL,
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // ── 身份卡（FR-004：与 Shizuku 分区 —— 只报 DPM 域事实）──────
            item {
                SectionHeader(title = "身份与门槛")
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                        .padding(16.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LabeledStatusChip(
                            text = "档位 ${snapshot.tier.label}",
                            tone = ChipTone.INFO,
                        )
                        LabeledStatusChip(
                            text = if (snapshot.has(Capability.DHIZUKU_ACTIVE)) "Dhizuku 已激活" else "Dhizuku 未激活",
                            tone = if (snapshot.has(Capability.DHIZUKU_ACTIVE)) ChipTone.OK else ChipTone.NEUTRAL,
                        )
                    }
                    Spacer(Modifier.size(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LabeledStatusChip(
                            text = if (identity.deviceOwner) "设备所有者" else "非设备所有者",
                            tone = if (identity.deviceOwner) ChipTone.OK else ChipTone.NEUTRAL,
                        )
                        LabeledStatusChip(
                            text = "Shizuku 无关本页",
                            tone = ChipTone.NEUTRAL,
                        )
                    }
                    Spacer(Modifier.size(6.dp))
                    Text(
                        text = "动作只走官方 DPM API，Dhizuku 判定在快照侧",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    // Dhizuku 引导（ultra 档缺口直跳）：快照缺 Dhizuku 时给一个
                    // 显式授权入口 —— 与 FEAT-038「去授权」同一落点。
                    if (!snapshot.has(Capability.DHIZUKU_ACTIVE)) {
                        Spacer(Modifier.size(8.dp))
                        TextButton(onClick = { onOpenCapability(Capability.DHIZUKU_ACTIVE) }) {
                            Text("去授权 Dhizuku（abyss-ultra 必备）")
                        }
                    }
                }
            }

            // ── 激活 / 影响说明（FR-002）────────────────────────────────
            item {
                SectionHeader(title = if (identity.adminActive) "激活管理" else "激活设备管理员")
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        .background(
                            if (identity.adminActive) {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                            } else {
                                ChipTone.WARN.container.copy(alpha = 0.3f)
                            },
                        )
                        .padding(16.dp),
                ) {
                    Text(
                        text = DeviceAdminCatalog.ACTIVATION_IMPACT,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.size(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (!identity.adminActive) {
                            Button(
                                onClick = {
                                    if (!gateway.requestActivation()) {
                                        feedback = "系统激活页不可达"
                                        feedbackError = true
                                    }
                                },
                                enabled = !busy,
                            ) { Text("去激活") }
                        } else {
                            Button(
                                onClick = {
                                    pending = DeviceAdminCatalog.describe(DevicePolicyOp.RemoveActiveAdmin)
                                },
                                enabled = !busy,
                            ) { Text("取消激活") }
                            OutlinedButton(
                                onClick = { refreshIdentity() },
                                enabled = !busy,
                            ) { Text("刷新状态") }
                        }
                    }
                }
            }

            // ── 反馈条 ──────────────────────────────────────────────────
            item {
                InlineOutcome(
                    feedback = feedback,
                    error = feedbackError,
                    onDismiss = { feedback = null },
                )
            }

            // ── 动作列表（FR-003：未激活全部禁用 + 原因）─────────────────
            item { SectionHeader(title = "设备策略动作") }
            items(DeviceAdminCatalog.actions, key = { it.op.toString() }) { action ->
                val usable = DeviceAdminCatalog.usable(action, identity, sdkInt)
                val blocked = DeviceAdminCatalog.blockedReason(action, identity, sdkInt)
                PolicyActionRow(
                    action = action,
                    usable = usable,
                    blockedReason = blocked,
                    busy = busy,
                    onExecute = {
                        if (DeviceAdminCatalog.needsDialog(action)) pending = action
                        else execute(action)
                    },
                )
            }

            // ── 时限 / 密码长度输入（LOW 风险参数动作）──────────────────
            item {
                SectionHeader(title = "参数动作")
                ParameterActionRows(
                    identity = identity,
                    busy = busy,
                    onSubmit = { op -> execute(DeviceAdminCatalog.describe(op)) },
                )
            }

            // ── 会话日志（可撤销面）──────────────────────────────────────
            if (journalRows.isNotEmpty()) {
                item { SectionHeader(title = "会话日志") }
                items(journalRows.size, key = { it }) { index ->
                    val entry = journalRows[index]
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.large)
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Text(entry.title, style = MaterialTheme.typography.bodySmall)
                        if (entry.undo != null) {
                            TextButton(onClick = {
                                journal.undoAt(index)?.let { undo ->
                                    execute(DeviceAdminCatalog.describe(undo))
                                }
                            }) { Text("撤销") }
                        }
                    }
                }
            }
        }
    }

    // ── 确认对话框（CONFIRM / TYPED 两级，SEC-010）──────────────────────
    pending?.let { action ->
        AlertDialog(
            onDismissRequest = { pending = null; typedInput = "" },
            title = { Text(action.title) },
            text = {
                Column {
                    Text(action.summary)
                    Spacer(Modifier.size(8.dp))
                    Text(
                        text = "风险：${action.risk.label}" + if (action.reversible) " · 可撤销" else " · 不可撤销",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (action.risk == PolicyRisk.DESTRUCTIVE) {
                            ChipTone.ERROR.content
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    if (action.confirm == ConfirmPolicy.TYPED) {
                        Spacer(Modifier.size(12.dp))
                        OutlinedTextField(
                            value = typedInput,
                            onValueChange = { typedInput = it },
                            singleLine = true,
                            label = { Text("输入「${DeviceAdminCatalog.TYPED_PHRASE}」确认") },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = action.confirm != ConfirmPolicy.TYPED ||
                        typedInput == DeviceAdminCatalog.TYPED_PHRASE,
                    onClick = {
                        pending = null
                        typedInput = ""
                        execute(action)
                    },
                ) { Text("执行") }
            },
            dismissButton = {
                TextButton(onClick = { pending = null; typedInput = "" }) { Text("取消") }
            },
        )
    }
}

/**
 * 设备策略会话日志（内存态，纯 Kotlin）：记录已应用动作 + 逆动作，
 * 逐行提供撤销入口（与 SysControl 的 SessionJournal 同语义，但保 op
 * 强类型本体 —— 撤销链不走字符串反查，永不误配）。
 */
class DeviceAdminJournal {

    data class Entry(val title: String, val op: DevicePolicyOp, val undo: DevicePolicyOp?)

    private val log = mutableListOf<Entry>()

    fun record(title: String, op: DevicePolicyOp, undo: DevicePolicyOp?) {
        log += Entry(title, op, undo)
    }

    /** 逐行渲染：动作 + 是否可撤销 + 撤销 op。 */
    fun entries(): List<Entry> = log.toList()

    /** 撤销指定条目并移除；不可撤销 / 未命中 → null。 */
    fun undoAt(index: Int): DevicePolicyOp? {
        if (index !in log.indices) return null
        return log.removeAt(index).undo
    }

    fun clear() = log.clear()
}

/** 单行反馈条（成功 OK 色 / 失败 WARN 色，可关）。 */
@Composable
private fun InlineOutcome(feedback: String?, error: Boolean, onDismiss: () -> Unit) {
    if (feedback == null) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(
                (if (error) ChipTone.WARN else ChipTone.OK).container.copy(alpha = 0.35f),
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = feedback,
            style = MaterialTheme.typography.bodySmall,
            color = if (error) ChipTone.WARN.content else ChipTone.OK.content,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onDismiss) { Text("知道了") }
    }
}

/** 动作行：标题 + 影响 + 风险章 + 执行（不可用时给门槛人话）。 */
@Composable
private fun PolicyActionRow(
    action: DevicePolicyAction,
    usable: Boolean,
    blockedReason: String,
    busy: Boolean,
    onExecute: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = action.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.size(8.dp))
                LabeledStatusChip(text = "风险 ${action.risk.label}", tone = riskTone(action.risk))
            }
            Text(
                text = action.summary + if (blockedReason.isNotEmpty()) "（${blockedReason}）" else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Button(onClick = onExecute, enabled = usable && !busy) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            } else {
                Text("执行")
            }
        }
    }
}

private fun riskTone(risk: PolicyRisk): ChipTone = when (risk) {
    PolicyRisk.LOW -> ChipTone.OK
    PolicyRisk.MEDIUM -> ChipTone.INFO
    PolicyRisk.HIGH, PolicyRisk.DESTRUCTIVE -> ChipTone.ERROR
}

/** 时限 / 密码长度两个参数动作（输入 → 执行）。 */
@Composable
private fun ParameterActionRows(
    identity: DeviceAdminIdentity,
    busy: Boolean,
    onSubmit: (DevicePolicyOp) -> Unit,
) {
    var lockSeconds by remember { mutableStateOf("") }
    var pwLength by remember { mutableStateOf("") }
    val usable = identity.adminActive

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = lockSeconds,
                onValueChange = { lockSeconds = it.filter(Char::isDigit).take(6) },
                label = { Text("最长锁屏时限（秒，0 清除）") },
                singleLine = true,
                modifier = Modifier.weight(1f),
                enabled = usable && !busy,
            )
            Button(
                enabled = usable && !busy && lockSeconds.toIntOrNull()?.let { it in 0..999_999 } == true,
                onClick = { onSubmit(DevicePolicyOp.SetMaximumTimeToLock(lockSeconds.toInt())) },
            ) { Text("应用") }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = pwLength,
                onValueChange = { pwLength = it.filter(Char::isDigit).take(2) },
                label = { Text("密码最短长度（0..16，下次设密生效）") },
                singleLine = true,
                modifier = Modifier.weight(1f),
                enabled = usable && !busy,
            )
            Button(
                enabled = usable && !busy && pwLength.toIntOrNull()?.let { it in 0..16 } == true,
                onClick = { onSubmit(DevicePolicyOp.SetPasswordMinimumLength(pwLength.toInt())) },
            ) { Text("应用") }
        }
        if (!usable) {
            Text(
                text = "设备管理员未激活，参数动作同样不可用",
                style = MaterialTheme.typography.labelSmall,
                color = ChipTone.WARN.content,
            )
        }
    }
}
