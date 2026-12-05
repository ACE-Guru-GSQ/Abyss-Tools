package com.abyss.tools.feature.disguise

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.abyss.tools.core.common.Capability
import com.abyss.tools.core.common.PrivilegeSnapshot
import com.abyss.tools.core.designsystem.component.EffectBadge
import com.abyss.tools.core.designsystem.component.EffectBadgeTone
import com.abyss.tools.core.designsystem.component.SectionHeader
import com.abyss.tools.core.shell.BatteryCommands
import com.abyss.tools.core.shell.BatterySnapshot
import com.abyss.tools.core.shell.BatteryStatus
import com.abyss.tools.core.shell.EffectState
import com.abyss.tools.core.shell.ShellGateway
import com.abyss.tools.core.shell.ShizukuStatus
import com.abyss.tools.core.shell.VerifiedShellActions
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 电量伪装 —— dumpsys battery 引擎（系统级，全 App 生效）。
 *
 * 能力说明（诚实边界）：
 *  - 生效范围 = 整个系统（任何 App 读 BatteryManager 都拿到伪装值）；
 *  - 「拔掉电源」用于压掉充电图标，否则充电动画会盖过等级显示；
 *  - 充电源控制（v0.11.0）：未拔电时可伪装点亮 AC / USB 充电源（配合
 *    「充电中」状态组成完整充电态；与拔电互斥 —— 拔电优先）；
 *  - 「持续保持」启动守护服务周期重申伪装值 —— 定制 ROM 回写真实
 *    电量时自动压回，系统显示恒为伪装值；守护读数连续偏离会如实上报；
 *  - 「恢复真实电量」= 停守护 + dumpsys battery reset，系统重新同步。
 */
@Composable
fun BatterySpoofScreen(
    shizukuStatus: ShizukuStatus,
    gateway: ShellGateway,
    settings: DisguiseSettings,
    onRequestShizukuPermission: () -> Unit,
    onOpenShizuku: () -> Unit,
    onBack: () -> Unit,
    /** 审查修正 0.7：四件套统一接线 —— 快照驱动泛化守卫横幅 + 五级模式卡。 */
    privilegeSnapshot: PrivilegeSnapshot? = null,
    onOpenCapability: (Capability) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // SHL-009：生效态断言执行器（诊断自动落诊断中心）
    val runner = rememberVerifiedRunner()

    var snapshot by remember { mutableStateOf<BatterySnapshot?>(null) }
    var systemShowsSpoofed by remember { mutableStateOf<Boolean?>(null) }
    var guardRunning by remember { mutableStateOf(false) }
    var level by remember { mutableStateOf(settings.batteryLevel.toFloat()) }
    var status by remember { mutableStateOf(settings.batteryStatus) }
    var unplug by remember { mutableStateOf(settings.batteryUnplug) }
    var ac by remember { mutableStateOf(settings.batteryAc) }
    var usb by remember { mutableStateOf(settings.batteryUsb) }
    var guard by remember { mutableStateOf(settings.batteryGuard) }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var feedbackError by remember { mutableStateOf(false) }
    var feedbackDetail by remember { mutableStateOf<String?>(null) }
    /** 最近一次动作的生效态（徽章渲染；null = 尚未执行过）。 */
    var effectTone by remember { mutableStateOf<EffectBadgeTone?>(null) }
    var effectVerifiedAt by remember { mutableStateOf<Long?>(null) }

    /** 读系统当前电池态（进页面 / 应用后验证共用）。 */
    suspend fun readSystem(verifyAgainst: Int? = null) {
        gateway.exec(BatteryCommands.read()).onSuccess { result ->
            if (result.isSuccess) {
                snapshot = BatteryCommands.parseSnapshot(result.stdout)
                verifyAgainst?.let { expected ->
                    systemShowsSpoofed = snapshot?.level == expected
                }
            }
        }
    }

    /** 进入页面即读取真实电池态（Shizuku 可用时）。 */
    LaunchedEffect(Unit) {
        readSystem()
    }

    /** 守护服务运行态轮询（volatile 快照 → Compose 状态）。 */
    LaunchedEffect(Unit) {
        while (isActive) {
            guardRunning = BatteryGuardService.isGuarding
            BatteryGuardService.lastError?.let { err ->
                feedbackError = true
                feedback = err
                feedbackDetail = null
            }
            delay(1200)
        }
    }

    /** 非成功态的统一反馈（SHL-009：Reverted / Blocked 都不是成功，绝不显示「已生效」）。 */
    fun showFailure(state: EffectState<*>) {
        feedbackError = true
        feedback = state.failureHeadline() ?: "未知失败"
        feedbackDetail = state.failureDetail()
        effectTone = state.badgeTone()
        effectVerifiedAt = null
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        SpoofHeader(title = "电量伪装", onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                // 审查修正 0.7：四件套统一接快照 —— 泛化守卫（本页仅需 Shizuku，
                // 缺失时的横幅行为与旧 ShizukuGuardBanner 一致）。
                CapabilityGuardBanner(
                    required = setOf(Capability.SHIZUKU_SHELL),
                    snapshot = privilegeSnapshot,
                    shizukuStatus = shizukuStatus,
                    onRequestPermission = onRequestShizukuPermission,
                    onOpenShizuku = onOpenShizuku,
                    onOpenCapability = onOpenCapability,
                )
            }

            // ── 伪装模式（审查修正 0.7：四件套统一接五级模式卡）──────
            item {
                SectionHeader(title = "伪装模式")
                DisguiseModeCard(
                    snapshot = privilegeSnapshot ?: PrivilegeSnapshot(),
                    preferred = settings.disguiseMode,
                    onPrefer = { settings.disguiseMode = it },
                    onOpenCapability = onOpenCapability,
                )
            }

            // ── 系统当前显示（显示即伪装验证）─────────────────────────
            item {
                val rows = buildList {
                    snapshot?.let { s ->
                        add("系统当前显示" to "${s.level ?: "?"}% · ${s.status?.label ?: "未知"}")
                        add("外部供电" to when (s.powered) {
                            true -> "是（充电中）"
                            false -> "否"
                            null -> "未知"
                        })
                    }
                    add(
                        if (systemShowsSpoofed == true) "验证结果" to "✅ 系统读数 = 伪装值（显示即伪装）"
                        else if (systemShowsSpoofed == false) "验证结果" to "⚠ 系统读数 ≠ 伪装值（ROM 回写，建议开启持续保持）"
                        else "守护状态" to if (guardRunning) "运行中 · 每 20s 重申伪装值" else "未运行"
                    )
                }
                KeyValueCard(title = "电量伪装状态", rows = rows)
            }

            // ── 生效范围声明 + 生效态徽章（SHL-009：诚实边界上屏）──────
            item {
                effectTone?.let { tone ->
                    EffectBadge(
                        tone = tone,
                        honestLabel = VerifiedShellActions.BATTERY_SCOPE.honestLabel,
                        verifiedAtText = effectVerifiedAt?.let(::formatVerifiedAt),
                    )
                }
            }
            item { VerifiedScopeCard(VerifiedShellActions.BATTERY_SCOPE) }

            // ── 等级滑杆 ───────────────────────────────────────────────
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                        .padding(16.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "伪装等级",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${level.toInt()}%",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Slider(
                        value = level,
                        onValueChange = { level = it },
                        valueRange = 0f..100f,
                        steps = 99,
                    )
                    // UI-001：等级说明段删除 —— 数值即语义
                }
            }

            // ── 状态选择 ───────────────────────────────────────────────
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                        .padding(16.dp),
                ) {
                    Text(
                        text = "伪装状态",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.size(10.dp))
                    BatteryStatus.entries.chunked(2).forEach { rowItems ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(vertical = 3.dp),
                        ) {
                            rowItems.forEach { s ->
                                SelectableChip(
                                    text = s.label,
                                    selected = status == s,
                                    onClick = { status = s },
                                )
                            }
                        }
                    }
                    Spacer(Modifier.size(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "同时强制拔掉电源",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = "压掉充电图标 / 动画，等级显示才干净",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = unplug, onCheckedChange = { unplug = it })
                    }
                    if (!unplug) {
                        // 充电源控制（拔电时隐藏：两者互斥，拔电优先）
                        Spacer(Modifier.size(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "伪装 AC 充电源",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            Switch(checked = ac, onCheckedChange = { ac = it })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "伪装 USB 充电源",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            Switch(checked = usb, onCheckedChange = { usb = it })
                        }
                    }
                    Spacer(Modifier.size(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "持续保持（防 ROM 回写）",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            // UI-001：守护服务说明段删除 —— 标题即语义
                        }
                        Switch(checked = guard, onCheckedChange = { guard = it })
                    }
                    Spacer(Modifier.size(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "重启后自动恢复",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = "开机后等 Shizuku 就绪再重申伪装值（最多重试 3 次）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = settings.batteryRestoreOnBoot,
                            onCheckedChange = { settings.batteryRestoreOnBoot = it },
                        )
                    }
                }
            }

            // ── 动作 ───────────────────────────────────────────────────
            item { ExecFeedback(feedback, feedbackError, feedbackDetail) }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            val targetLevel = level.toInt()
                            if (busy) return@Button
                            busy = true
                            scope.launch {
                                // SHL-009：下发 → 读回断言 → 失败自动回滚，
                                // 只有读回四项全等才允许说「已生效」。
                                val state = VerifiedShellActions.batterySpoof(
                                    runner, gateway,
                                    level = targetLevel, status = status,
                                    unplug = unplug, acPower = ac, usbPower = usb,
                                )
                                busy = false
                                when (state) {
                                    is EffectState.Applied -> {
                                        feedbackError = false
                                        feedback = "电量伪装已生效（读回一致）：${state.value.snapshot.level}%" +
                                            (if (guardRunning) "（已更新）" else "")
                                        feedbackDetail = null
                                        effectTone = EffectBadgeTone.APPLIED
                                        effectVerifiedAt = state.verifiedAtMs
                                        settings.batteryLevel = targetLevel
                                        settings.batteryStatus = status
                                        settings.batteryUnplug = unplug
                                        settings.batteryAc = ac
                                        settings.batteryUsb = usb
                                        settings.batteryGuard = guard
                                        settings.batterySpoofActive = true
                                        if (guard) {
                                            BatteryGuardService.start(context, targetLevel, status, unplug, ac, usb)
                                            guardRunning = true
                                        } else {
                                            BatteryGuardService.stop(context)
                                            guardRunning = false
                                        }
                                        readSystem(verifyAgainst = targetLevel)
                                    }

                                    is EffectState.Reverted -> {
                                        // 系统没收下：停守护，绝不让守护去硬压系统拒绝的值
                                        BatteryGuardService.stop(context)
                                        guardRunning = false
                                        showFailure(state)
                                    }

                                    is EffectState.Blocked -> showFailure(state)
                                    is EffectState.ProfileOnly -> {
                                        // 电量伪装无档案路径，理论不可达；防御性处理
                                        showFailure(state)
                                    }
                                }
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    ) {
                        if (busy) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.size(8.dp))
                        }
                        Text(if (guardRunning) "更新伪装值" else "应用伪装")
                    }
                    OutlinedButton(
                        onClick = {
                            if (busy) return@OutlinedButton
                            busy = true
                            scope.launch {
                                val state = VerifiedShellActions.batteryReset(runner, gateway)
                                busy = false
                                when (state) {
                                    is EffectState.Applied -> {
                                        BatteryGuardService.stop(context)
                                        guardRunning = false
                                        feedbackError = false
                                        feedback = "已恢复真实电量（读回确认：更新流已重启）"
                                        feedbackDetail = null
                                        effectTone = EffectBadgeTone.APPLIED
                                        effectVerifiedAt = state.verifiedAtMs
                                        settings.batterySpoofActive = false
                                        systemShowsSpoofed = null
                                        readSystem()
                                    }

                                    is EffectState.Reverted -> showFailure(state)
                                    is EffectState.Blocked -> showFailure(state)
                                    is EffectState.ProfileOnly -> showFailure(state)
                                }
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    ) { Text("恢复真实电量") }
                }
            }

            // UI-001：原理与边界说明卡删除（FEAT-028 规格承载边界语义）
        }
    }
}
