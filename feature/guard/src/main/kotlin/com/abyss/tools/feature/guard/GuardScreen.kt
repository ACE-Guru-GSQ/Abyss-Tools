package com.abyss.tools.feature.guard

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.abyss.tools.core.common.virus.VirusAuditLog
import com.abyss.tools.core.common.virus.Verdict
import com.abyss.tools.core.designsystem.component.ChipTone
import com.abyss.tools.core.designsystem.component.SectionHeader
import com.abyss.tools.core.designsystem.component.StatusChip
import com.abyss.tools.core.shell.ShellGateway
import com.abyss.tools.core.shell.ShizukuStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/**
 * 深渊守护主页面（病毒拦截 / 锁机自救的中枢）。
 *
 * 三段能力：
 *  1. 自动防护 —— 前台守护服务开关（开机常驻，监听快捷触发）；
 *  2. 锁屏自救 —— 五击音量键唤出全屏拦截窗（被病毒包裹、屏幕无法划动时）；
 *  3. 巡检与处置 —— 本地启发式扫描第三方应用 + 一键「强制停止 / 卸载并清理」。
 *
 * 诚实边界：本地启发式只做「高危权限组合」快筛（**默认只提示不静默卸载**），
 * 云特征引擎属引擎级插件路线（见 docs 的 ADR-001）。
 */
@Composable
fun GuardScreen(
    gateway: ShellGateway,
    shizukuStatus: ShizukuStatus,
    settings: GuardSettings,
    onRequestShizukuPermission: () -> Unit,
    onOpenShizuku: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var scanBusy by remember { mutableStateOf(false) }
    var findings by remember { mutableStateOf<List<GuardRisk.Assessment>>(emptyList()) }
    var scannedCount by remember { mutableStateOf(0) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var feedbackError by remember { mutableStateOf(false) }
    var feedbackDetail by remember { mutableStateOf<String?>(null) }

    // ── v0.11.22 深度查杀：APK 哈希 + 签名 + 权限启发式 ──────────────
    var deepBusy by remember { mutableStateOf(false) }
    var deepProgress by remember { mutableStateOf(0f) }
    var deepScanned by remember { mutableIntStateOf(0) }
    var deepTotal by remember { mutableIntStateOf(0) }
    var deepFindings by remember { mutableStateOf<List<GuardDeepFinding>>(emptyList()) }
    var deepFeedback by remember { mutableStateOf<String?>(null) }
    var deepFeedbackError by remember { mutableStateOf(false) }

    val overlayGranted = remember { Settings.canDrawOverlays(context) }

    fun runScan() {
        scope.launch {
            scanBusy = true
            feedback = null
            feedbackDetail = null
            val result = gateway.exec(GuardCommands.listThirdParty())
            result.fold(
                onSuccess = { shell ->
                    if (!shell.isSuccess) {
                        feedback = "巡检失败：系统返回非零退出码"
                        feedbackError = true
                        feedbackDetail = (shell.stderr.ifBlank { shell.stdout }).trim().take(240).ifBlank { null }
                    } else {
                        val pkgs = GuardCommands.parsePackageList(shell.stdout)
                        val list = withContext(Dispatchers.Default) {
                            pkgs.map { assessInstalled(context, it) }
                                .filter { it.level != GuardRisk.Level.SAFE }
                                .sortedByDescending { it.score }
                        }
                        findings = list
                        scannedCount = pkgs.size
                        settings.lastScanAt = System.currentTimeMillis()
                        feedback = "巡检完成：扫描 ${pkgs.size} 个第三方应用，命中 ${list.size} 项风险信号"
                        feedbackError = false
                    }
                },
                onFailure = {
                    feedback = "巡检失败：" + it.guardHumanMessage()
                    feedbackError = true
                },
            )
            scanBusy = false
        }
    }

    fun runDeepScan() {
        if (deepBusy) return
        deepBusy = true
        deepFindings = emptyList()
        deepFeedback = null
        deepScanned = 0
        deepTotal = 0
        scope.launch {
            gateway.exec(GuardCommands.listThirdParty()).fold(
                onSuccess = { shell ->
                    if (!shell.isSuccess) {
                        deepFeedback = "深度扫描失败：系统返回非零退出码"
                        deepFeedbackError = true
                    } else {
                        val pkgs = GuardCommands.parsePackageList(shell.stdout).sorted()
                        deepTotal = pkgs.size
                        VirusAuditLog.attachLogDir(File(context.filesDir, "guard"))
                        val list = withContext(Dispatchers.IO) {
                            GuardScanEngine.scan(context, pkgs, settings.hashWhitelist) { scanned, total ->
                                deepScanned = scanned
                                deepProgress = if (total > 0) scanned.toFloat() / total else 0f
                            }
                        }
                        deepFindings = list
                        list.filter {
                            it.verdict.verdict == Verdict.MALICIOUS ||
                                it.verdict.verdict == Verdict.SUSPICIOUS
                        }.forEach { hit ->
                            VirusAuditLog.record(
                                action = VirusAuditLog.Action.SCAN_HIT,
                                verdict = hit.verdict.verdict,
                                packageName = hit.packageName,
                                sha256 = hit.sha256,
                                operator = VirusAuditLog.Operator.PIPELINE,
                                result = "深度扫描命中",
                                reasons = hit.verdict.reasons.map { it.message },
                            )
                        }
                        settings.lastScanAt = System.currentTimeMillis()
                        deepFeedback = "深度扫描完成：${list.size} 项风险信号"
                        deepFeedbackError = false
                    }
                },
                onFailure = {
                    deepFeedback = "深度扫描失败：" + it.guardHumanMessage()
                    deepFeedbackError = true
                },
            )
            deepBusy = false
        }
    }

    fun forceStop(pkg: String) = scope.launch {
        gateway.exec(GuardCommands.forceStop(pkg)).fold(
            onSuccess = { shell ->
                feedback = if (shell.isSuccess) "已强制停止：$pkg" else "强制停止未成功：$pkg"
                feedbackError = !shell.isSuccess
                feedbackDetail = (shell.stderr.ifBlank { shell.stdout }).trim().take(240).ifBlank { null }
            },
            onFailure = { feedback = "强制停止失败：" + it.guardHumanMessage(); feedbackError = true },
        )
    }

    fun purge(pkg: String) = scope.launch {
        gateway.exec(GuardCommands.purgeSequence(pkg)).fold(
            onSuccess = { shell ->
                feedback = if (shell.isSuccess) "已处置（停止 + 停用 + 卸载 + 清数据）：$pkg" else "处置未完全成功：$pkg"
                feedbackError = !shell.isSuccess
                feedbackDetail = (shell.stderr.ifBlank { shell.stdout }).trim().take(240).ifBlank { null }
            },
            onFailure = { feedback = "处置失败：" + it.guardHumanMessage(); feedbackError = true },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 96.dp),
    ) {
        item { GuardHeader(title = "深渊护盾 · 深渊守护", onBack = onBack) }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GuardShizukuBanner(shizukuStatus, onRequestShizukuPermission, onOpenShizuku)
                if (!overlayGranted) {
                    GuardInfoCard(
                        title = "悬浮窗权限未授予",
                        body = "拦截窗口需要「显示在其他应用上层」权限，请先在系统设置里开启",
                        tone = ChipTone.WARN,
                    ) {
                        OutlinedButton(onClick = {
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
                            }
                        }) { Text("去开启悬浮窗") }
                    }
                }
            }
        }

        item {
            SectionHeader(
                title = "自动防护",
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                GuardSwitchRow(
                    title = "自动检查与拦截",
                    subtitle = if (settings.autoGuard) "守护服务运行中" else "关闭中 —— 不后台常驻",
                    checked = settings.autoGuard,
                    onCheckedChange = { on ->
                        settings.autoGuard = on
                        if (on) {
                            startGuardService(context)
                            GuardSentinel.arm(context)
                        } else {
                            GuardSentinel.disarm(context)
                            context.stopService(Intent(context, GuardSentinelService::class.java))
                            stopGuardService(context)
                        }
                    },
                )
            }
        }

        item {
            SectionHeader(
                title = "锁屏自救 · 快捷触发",
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                GuardSwitchRow(
                    title = "五击音量键",
                    subtitle = "快速连按音量上/下键 ${settings.triggerClicks} 下，触发拦截窗口",
                    checked = settings.triggerEnabled,
                    onCheckedChange = { settings.triggerEnabled = it },
                )
                Spacer(Modifier.size(4.dp))
                Text(
                    text = "连击次数：${settings.triggerClicks} 下",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Slider(
                    value = settings.triggerClicks.toFloat(),
                    onValueChange = { settings.triggerClicks = it.roundToInt() },
                    valueRange = 2f..10f,
                    steps = 7,
                )
                Text(
                    text = "识别时间窗：${settings.triggerWindowMs} 毫秒",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Slider(
                    value = settings.triggerWindowMs.toFloat(),
                    onValueChange = { settings.triggerWindowMs = it.roundToInt() },
                    valueRange = 1000f..6000f,
                    steps = 4,
                )
                Spacer(Modifier.size(8.dp))
                GuardInfoCard(
                    title = "长按「音量 + 电源」组合键",
                    body = "电源键组合键由系统优先处理，暂未开放，当前以五击音量键为可靠通道",
                    tone = ChipTone.NEUTRAL,
                )
            }
        }

        item {
            SectionHeader(
                title = "拦截窗口与处置",
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                GuardSwitchRow(
                    title = "展示拦截窗口",
                    subtitle = "触发后弹出应急面板，不静默处置",
                    checked = settings.overlayEnabled,
                    onCheckedChange = { settings.overlayEnabled = it },
                )
                Spacer(Modifier.size(8.dp))
                Text(
                    text = "触发后默认动作",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.size(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GuardSelectableChip(
                        text = "弹窗确认",
                        selected = settings.defaultAction == GuardSettings.ACTION_CONFIRM,
                        onClick = { settings.defaultAction = GuardSettings.ACTION_CONFIRM },
                    )
                    GuardSelectableChip(
                        text = "立即强停",
                        selected = settings.defaultAction == GuardSettings.ACTION_STOP,
                        onClick = { settings.defaultAction = GuardSettings.ACTION_STOP },
                    )
                    GuardSelectableChip(
                        text = "立即卸载清理",
                        selected = settings.defaultAction == GuardSettings.ACTION_PURGE,
                        onClick = { settings.defaultAction = GuardSettings.ACTION_PURGE },
                    )
                }
                Spacer(Modifier.size(8.dp))
                GuardSwitchRow(
                    title = "自保护",
                    subtitle = "被强杀后自动回拉前台守护（让病毒杀不掉护盾）",
                    checked = settings.selfProtect,
                    onCheckedChange = { on ->
                        settings.selfProtect = on
                        if (on) {
                            GuardSentinel.arm(context)
                            GuardSentinel.revive(context)
                        } else {
                            GuardSentinel.disarm(context)
                            context.stopService(Intent(context, GuardSentinelService::class.java))
                        }
                    },
                )
                Spacer(Modifier.size(4.dp))
                Text(
                    text = "自保护档位",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.size(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GuardSelectableChip(
                        text = "标准",
                        selected = settings.selfProtectLevel == GuardSelfProtect.LEVEL_STANDARD,
                        onClick = {
                            settings.selfProtectLevel = GuardSelfProtect.LEVEL_STANDARD
                            GuardSentinel.arm(context)
                            context.stopService(Intent(context, GuardSentinelService::class.java))
                        },
                    )
                    GuardSelectableChip(
                        text = "极限",
                        selected = settings.selfProtectLevel == GuardSelfProtect.LEVEL_MAXIMUM,
                        onClick = {
                            settings.selfProtectLevel = GuardSelfProtect.LEVEL_MAXIMUM
                            GuardSentinel.arm(context)
                            GuardSentinel.revive(context)
                        },
                    )
                }
                Spacer(Modifier.size(6.dp))
                GuardInfoCard(
                    title = "极限档叠加的保活手段",
                    body = "周期自愈 + 闹钟兜底 + 多广播自愈 + 跨进程守卫",
                    tone = ChipTone.INFO,
                )
                GuardInfoCard(
                    title = "自保护边界",
                    body = "系统级强制停止后 Android 禁止自启，免 Root 无法突破",
                    tone = ChipTone.WARN,
                )
            }
        }

        item {
            SectionHeader(
                title = "巡检与一键处置",
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { runScan() }, enabled = !scanBusy) {
                        if (scanBusy) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.size(8.dp))
                            Text("巡检中…")
                        } else {
                            Text("开始巡检")
                        }
                    }
                    Spacer(Modifier.size(12.dp))
                    Text(
                        text = if (scannedCount > 0) "已扫 $scannedCount 个应用" else "尚未巡检",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // ── v0.11.22 深度查杀：哈希 + 签名 + 权限启发式 ──────────────
        item {
            SectionHeader(
                title = "深度查杀",
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                GuardInfoCard(
                    title = "扫描范围",
                    body = "逐个读取第三方 APK 的 SHA-256 与签名证书，再跑本地判定管线",
                    tone = ChipTone.INFO,
                )
                Spacer(Modifier.size(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { runDeepScan() }, enabled = !deepBusy) {
                        if (deepBusy) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.size(8.dp))
                            Text("扫描中…")
                        } else {
                            Text("开始深度扫描")
                        }
                    }
                    Spacer(Modifier.size(12.dp))
                    Text(
                        text = if (deepTotal > 0) "已扫 $deepScanned / $deepTotal" else "尚未扫描",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (deepBusy) {
                    Spacer(Modifier.size(8.dp))
                    LinearProgressIndicator(
                        progress = { deepProgress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        if (deepFindings.isNotEmpty()) {
            items(deepFindings, key = { "deep-${it.packageName}" }) { finding ->
                DeepFindingCard(
                    finding = finding,
                    onForceStop = { forceStop(finding.packageName) },
                    onPurge = { purge(finding.packageName) },
                    onToggleHashWhitelist = {
                        if (finding.sha256 in settings.hashWhitelist) {
                            settings.removeHashFromWhitelist(finding.sha256)
                        } else {
                            settings.addHashToWhitelist(finding.sha256)
                            deepFindings = deepFindings.filterNot { it.sha256 == finding.sha256 }
                        }
                    },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }

        item { GuardExecFeedback(deepFeedback, deepFeedbackError) }

        if (findings.isNotEmpty()) {
            items(findings, key = { it.packageName }) { finding ->
                val whitelisted = finding.packageName in settings.whitelist
                FindingCard(
                    finding = finding,
                    whitelisted = whitelisted,
                    onForceStop = { forceStop(finding.packageName) },
                    onPurge = { purge(finding.packageName) },
                    onToggleWhitelist = {
                        if (whitelisted) {
                            settings.removeFromWhitelist(finding.packageName)
                        } else {
                            settings.addToWhitelist(finding.packageName)
                        }
                    },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }

        item {
            GuardExecFeedback(feedback, feedbackError, feedbackDetail)
        }
    }
}

@Composable
private fun FindingCard(
    finding: GuardRisk.Assessment,
    whitelisted: Boolean,
    onForceStop: () -> Unit,
    onPurge: () -> Unit,
    onToggleWhitelist: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = finding.packageName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = finding.signals.joinToString(" · ") { it.label },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.size(8.dp))
            StatusChip(text = GuardRisk.levelLabel(finding.level), tone = toneOf(finding.level))
        }
        Spacer(Modifier.size(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onForceStop) { Text("强制停止") }
            Button(onClick = onPurge) { Text("卸载并清理") }
            OutlinedButton(onClick = onToggleWhitelist) {
                Text(if (whitelisted) "移出白名单" else "加入白名单")
            }
        }
    }
}

private fun toneOf(level: GuardRisk.Level): ChipTone = when (level) {
    GuardRisk.Level.HIGH -> ChipTone.ERROR
    GuardRisk.Level.MEDIUM -> ChipTone.WARN
    GuardRisk.Level.LOW -> ChipTone.INFO
    GuardRisk.Level.SAFE -> ChipTone.OK
}

/** 深度扫描结果卡：判定结论 + 理由链 + 哈希 / 签名摘要 + 处置动作。 */
@Composable
private fun DeepFindingCard(
    finding: GuardDeepFinding,
    onForceStop: () -> Unit,
    onPurge: () -> Unit,
    onToggleHashWhitelist: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = finding.packageName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "SHA-256 ${finding.sha256.take(12)}… · ${formatBytes(finding.apkSizeBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.size(8.dp))
            StatusChip(text = verdictLabel(finding.verdict.verdict), tone = verdictTone(finding.verdict.verdict))
        }
        Spacer(Modifier.size(6.dp))
        Text(
            text = finding.risk.signals.joinToString(" · ") { it.label }.ifBlank { "权限画像未见明显异常" },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        finding.verdict.reasons.take(3).forEach { reason ->
            Text(
                text = "· ${reason.message}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.size(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onForceStop) { Text("强制停止") }
            Button(onClick = onPurge) { Text("卸载并清理") }
            OutlinedButton(onClick = onToggleHashWhitelist) { Text("加入哈希白名单") }
        }
    }
}

private fun verdictLabel(verdict: Verdict): String = when (verdict) {
    Verdict.CLEAN -> "安全"
    Verdict.UNKNOWN -> "未知"
    Verdict.SUSPICIOUS -> "可疑"
    Verdict.MALICIOUS -> "恶意"
}

private fun verdictTone(verdict: Verdict): ChipTone = when (verdict) {
    Verdict.CLEAN -> ChipTone.OK
    Verdict.UNKNOWN -> ChipTone.NEUTRAL
    Verdict.SUSPICIOUS -> ChipTone.WARN
    Verdict.MALICIOUS -> ChipTone.ERROR
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> "${bytes / (1024L * 1024L)} MB"
    bytes >= 1024L -> "${bytes / 1024L} KB"
    else -> "$bytes B"
}

/** Shizuku 通道抛出异常时的人话摘要（fold 的 onFailure 分支消费）。 */
private fun Throwable.guardHumanMessage(): String =
    message?.takeIf { it.isNotBlank() } ?: this::class.simpleName ?: "未知错误"

/** 读取已装应用声明的权限全集 → 纯函数打分（读失败退化为 SAFE，绝不误报）。 */
private fun assessInstalled(context: Context, pkg: String): GuardRisk.Assessment = runCatching {
    val info = context.packageManager.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
    val perms = info.requestedPermissions?.toSet() ?: emptySet()
    GuardRisk.assess(packageName = pkg, requestedPermissions = perms)
}.getOrElse {
    GuardRisk.Assessment(pkg, 0, GuardRisk.Level.SAFE, emptyList())
}

/** 启动前台守护服务（自动防护开关打开时）。 */
private fun startGuardService(context: Context) {
    runCatching {
        context.startForegroundService(Intent(context, GuardTriggerService::class.java))
    }
}

/** 停止前台守护服务（自动防护开关关闭时）。 */
private fun stopGuardService(context: Context) {
    runCatching {
        context.stopService(Intent(context, GuardTriggerService::class.java))
    }
}
