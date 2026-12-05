package com.abyss.tools.feature.disguise

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.abyss.tools.core.shell.ProviderCapability
import com.abyss.tools.core.shell.ProviderId
import com.abyss.tools.core.shell.ProviderRegistry
import com.abyss.tools.core.shell.ShizukuVariant
import com.abyss.tools.core.shell.SignalThresholdCommands
import com.abyss.tools.core.shell.SignalThresholdPolicy
import com.abyss.tools.core.shell.ShellGateway
import com.abyss.tools.core.shell.ShizukuStatus
import kotlinx.coroutines.launch

/**
 * L1 阈值覆盖卡（SHL-007，v0.11.14）—— 信号伪装页「高级实验」分段。
 *
 * 与 L0 覆盖层正交的「门限改写」路径：写 system 表
 * KEY_5G_NR_SSRSRP_THRESHOLDS_INT_ARRAY + KEY_INFLATE_SIGNAL_STRENGTH_BOOL，
 * 状态栏（含锁屏 / 快捷面板）按新门限重算格数 —— 补上 L0 的缺口。
 *
 * 护栏（研究报告 §五 L1 强制约束，全部落地）：
 *  - 写后回读校验（fail-closed）：回读 ≠ 写入值 = 未生效，绝不猜「已生效」；
 *  - com.android.phone 存活监测（写入后高危即告警并提示恢复）；
 *  - 一键恢复默认（settings delete 用户覆写项）；
 *  - 会话级明示（重启失效）+ ROM 兼容明示（仅 Pixel / 类原生）。
 */
@Composable
internal fun ThresholdBoostCard(
    gateway: ShellGateway,
    shizukuStatus: ShizukuStatus,
    settings: DisguiseSettings,
) {
    val authorized = (shizukuStatus as? ShizukuStatus.Running)?.authorized == true
    val scope = rememberCoroutineScope()

    var boostEnabled by remember { mutableStateOf(settings.thresholdBoostEnabled) }
    var applied by remember { mutableStateOf(settings.thresholdApplied) }
    var replayOnBoot by remember { mutableStateOf(settings.thresholdReplayOnBoot) }
    var currentThresholds by remember { mutableStateOf<List<Int>?>(null) }
    var inflateOn by remember { mutableStateOf<Boolean?>(null) }
    var phoneAlive by remember { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var feedbackError by remember { mutableStateOf(false) }

    // SHL-008：Stellar follow-startup 挂点提示（本地已装且形态支持 → 文案带引导；
    // 否则说明走 BOOT_COMPLETED 开机链 —— 两条腿同一决策内核，诚实标注）。
    val followStartupGuide = if (
        (shizukuStatus as? ShizukuStatus.Running)?.installedVariants
            ?.any { it.providerId == ProviderId.STELLAR } == true &&
        ProviderRegistry.supports(
            ProviderId.STELLAR,
            ProviderCapability.FOLLOW_STARTUP,
        )
    ) {
        "Stellar 已装：服务伴随启动（follow_stellar_startup）后由本页挂起重放"
    } else {
        "开机后等 Shizuku 就绪再重放（最多重试 3 次，与覆盖层恢复同链）"
    }

    suspend fun readAll() {
        val thresholds = gateway.exec(SignalThresholdCommands.readSsrsrpThresholds()).getOrNull()
            ?.takeIf { it.isSuccess }?.stdout?.let { SignalThresholdCommands.parseThresholds(it) }
        currentThresholds = thresholds
        inflateOn = gateway.exec(SignalThresholdCommands.readInflateSignalStrength()).getOrNull()
            ?.takeIf { it.isSuccess }?.stdout?.let { SignalThresholdCommands.parseFlag(it) }
        phoneAlive = gateway.exec(SignalThresholdCommands.checkPhoneAlive()).getOrNull()
            ?.takeIf { it.isSuccess }?.stdout?.let { SignalThresholdCommands.parseProcessAlive(it) }
    }

    // 进入页面读一次当前值（授权可用时；读失败留 null，绝不显示猜测值）。
    LaunchedEffect(authorized) {
        if (authorized) runCatching { readAll() }
    }

    suspend fun applyBoost() {
        val boost = SignalThresholdPolicy.BOOSTED_SSRSRP_THRESHOLDS
        val write = gateway.exec(SignalThresholdCommands.setSsrsrpThresholds(boost))
        val written = write.getOrNull()
        if (written == null || !written.isSuccess) {
            feedbackError = true
            feedback = "门限写入被系统拒绝"
            return
        }
        // 写后回读校验（fail-closed）：不等于写入值 = 未生效（OEM ROM 不读该 key）。
        val readBack = gateway.exec(SignalThresholdCommands.readSsrsrpThresholds()).getOrNull()
            ?.takeIf { it.isSuccess }?.stdout?.let { SignalThresholdCommands.parseThresholds(it) }
        if (!SignalThresholdCommands.verifyApplied(boost, readBack)) {
            applied = false
            settings.thresholdApplied = false
            feedbackError = true
            feedback = "写后回读不一致 —— 该 ROM 不读此门限（未生效，已如实判定）" // keep-text: 结果反馈（fail-closed 生效判定）
            return
        }
        applied = true
        settings.thresholdApplied = true
        currentThresholds = readBack
        // 存活监测：phone 进程不在 = 高危（安全补丁 / ROM 异常），立即提示恢复。
        val alive = gateway.exec(SignalThresholdCommands.checkPhoneAlive()).getOrNull()
            ?.takeIf { it.isSuccess }?.stdout?.let { SignalThresholdCommands.parseProcessAlive(it) }
        phoneAlive = alive
        feedbackError = alive == false
        feedback = when (alive) {
            false -> "门限已生效，但 com.android.phone 不在运行 —— 立即点「恢复默认」" // keep-text: 高危告警（phone 存活监测）
            else -> "门限已生效（会话级，重启失效）"
        }
    }

    suspend fun resetDefault() {
        val reset = gateway.exec(SignalThresholdCommands.resetSsrsrpThresholds())
        val result = reset.getOrNull()
        if (result == null || !result.isSuccess) {
            feedbackError = true
            feedback = "恢复默认被系统拒绝"
            return
        }
        applied = false
        settings.thresholdApplied = false
        feedbackError = false
        feedback = "已恢复默认门限（settings delete 用户覆写项）"
        runCatching { readAll() }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "阈值覆盖（改门限表）",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "5G NR SSRSRP 门限 [-110,-90,-80,-65] → [-115,-105,-95,-85]，状态栏按新门限重算格数（锁屏与快捷面板同样生效）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = boostEnabled,
                onCheckedChange = {
                    boostEnabled = it
                    settings.thresholdBoostEnabled = it
                },
            )
        }
        Spacer(Modifier.size(8.dp))
        Text(
            text = "诚实边界：会话级（重启失效）；仅 Pixel / 类原生读该门限（写后回读即验）；国产 ROM 多不自读，写了也判未生效", // keep-text: 免责声明（SHL-007 FR-005 边界明示）
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.size(10.dp))
        // SHL-008：重启后重放 opt-in（Stellar follow-startup 挂点优先，无则走开机链）。
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "重启后自动重放",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = followStartupGuide,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = replayOnBoot,
                onCheckedChange = {
                    replayOnBoot = it
                    settings.thresholdReplayOnBoot = it
                },
            )
        }
        Spacer(Modifier.size(10.dp))
        ExecFeedback(feedback, feedbackError)
        Spacer(Modifier.size(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = {
                    if (busy) return@Button
                    busy = true
                    scope.launch {
                        runCatching { applyBoost() }
                        busy = false
                    }
                },
                enabled = boostEnabled && authorized && !busy,
                modifier = Modifier.weight(1f),
            ) { Text(if (applied) "重申覆盖" else "应用覆盖") }
            OutlinedButton(
                onClick = {
                    if (busy) return@OutlinedButton
                    busy = true
                    scope.launch {
                        runCatching { resetDefault() }
                        busy = false
                    }
                },
                enabled = applied && !busy,
                modifier = Modifier.weight(1f),
            ) { Text("恢复默认") }
        }
        // 门限读数（进入页面 + 每次动作后刷新；null = 未读到，如实展示）。
        Spacer(Modifier.size(8.dp))
        val rows = buildList {
            add(
                "当前门限" to when (val v = currentThresholds) {
                    null -> "未读到（ROM 不支持或未生效）"
                    else -> SignalThresholdCommands.formatThresholds(v)
                },
            )
            add(
                "增强开关" to when (val v = inflateOn) {
                    null -> "未读到"
                    true -> "已开"
                    false -> "未开"
                },
            )
            add(
                "com.android.phone" to when (val v = phoneAlive) {
                    null -> "未读到"
                    true -> "存活"
                    false -> "不在运行（高危，立即恢复默认）"
                },
            )
        }
        KeyValueCard(title = "门限读数", rows = rows)
    }
}
