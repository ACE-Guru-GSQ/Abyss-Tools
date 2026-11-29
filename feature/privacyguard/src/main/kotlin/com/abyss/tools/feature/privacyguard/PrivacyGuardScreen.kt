package com.abyss.tools.feature.privacyguard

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import com.abyss.tools.core.common.Capability
import com.abyss.tools.core.common.PrivilegeSnapshot
import com.abyss.tools.core.designsystem.component.CapabilityGuardCard
import com.abyss.tools.core.designsystem.component.ChipTone
import com.abyss.tools.core.designsystem.component.LabeledStatusChip
import com.abyss.tools.core.designsystem.component.SectionHeader
import com.abyss.tools.core.shell.ShellGateway
import com.abyss.tools.core.shell.ShizukuStatus
import com.abyss.tools.feature.syspower.OpUsage
import com.abyss.tools.feature.syspower.PermissionAuditCommands
import com.abyss.tools.feature.syspower.SensitiveOpsCommands
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * 隐私守卫（N-PRV-001，占位转正 v0.10.10）：
 *
 *  - 防截屏（FLAG_SECURE）：作用于本 App 窗口，状态持久化（设置层），
 *    开关即时生效（MainActivity 按设置重算窗口 flag）；
 *  - 敏感操作时序（appops query-op 记账差分）：FR-002 只记录本地时序，
 *    不上传 —— 本页显式声明；解析层复用 feature:syspower（FR-003）；
 *  - 敏感权限审计（dumpsys package 危险权限）：同一解析层复用。
 */
@Composable
fun PrivacyGuardScreen(
    gateway: ShellGateway,
    shizukuStatus: ShizukuStatus,
    onRequestShizukuPermission: () -> Unit,
    onOpenShizuku: () -> Unit,
    onBack: () -> Unit,
    secureScreen: Boolean = false,
    onSecureScreenChange: (Boolean) -> Unit = {},
    privilegeSnapshot: PrivilegeSnapshot? = null,
    onOpenCapability: (Capability) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val authorized = shizukuStatus is ShizukuStatus.Running && shizukuStatus.authorized

    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var feedbackError by remember { mutableStateOf(false) }
    var feedbackDetail by remember { mutableStateOf<String?>(null) }

    // ── 时序监控状态 ──────────────────────────────────────────────────
    var lastSnapshot by remember { mutableStateOf<OpsSnapshot?>(null) }
    var timeline by remember { mutableStateOf(listOf<OpsEvent>()) }
    var watchedOps by remember { mutableStateOf<Map<String, List<OpUsage>>>(emptyMap()) }

    // ── 权限审计状态 ──────────────────────────────────────────────────
    var auditPkg by remember { mutableStateOf("") }
    var auditPerms by remember { mutableStateOf<List<String>?>(null) }
    var auditRuntime by remember { mutableStateOf<String?>(null) }

    /** 采集一次快照并差分（busy 单旗防并发重入）。 */
    fun collectOnce() {
        if (busy) return
        busy = true
        scope.launch {
            val at = System.currentTimeMillis()
            val collected = mutableMapOf<String, List<OpUsage>>()
            var fail: String? = null
            for (op in SensitiveOpsCommands.QUERY_OPS) {
                gateway.exec(SensitiveOpsCommands.queryOp(op))
                    .onSuccess { r ->
                        collected[op] = if (r.isSuccess) {
                            SensitiveOpsCommands.parseQueryOp(r.stdout)
                        } else {
                            emptyList()
                        }
                    }
                    .onFailure { e ->
                        if (fail == null) fail = e.message ?: e.javaClass.simpleName
                    }
            }
            if (fail != null) {
                feedbackError = true
                feedback = "采集失败（Shizuku 未就绪或系统拒绝）"
                feedbackDetail = fail
            } else {
                val current = OpsSnapshot(at, collected)
                val events = PrivacyTimeline.diff(lastSnapshot, current)
                PrivacyTimeline.record(events)
                timeline = PrivacyTimeline.snapshotView()
                lastSnapshot = current
                watchedOps = collected
                feedbackError = false
                feedback = if (lastSnapshot == null || events.isEmpty()) {
                    "已采集 ${collected.size} 项 op 记账（首次采集，差分自下次起）"
                } else {
                    "已差分：${events.size} 条变化事件（仅记录本机，不上传）"
                }
                feedbackDetail = null
            }
            busy = false
        }
    }

    LaunchedEffect(Unit) {
        timeline = PrivacyTimeline.snapshotView()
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
                text = "隐私守卫",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            LabeledStatusChip(text = "主壳内置", tone = ChipTone.OK)
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // ── 1. 防截屏（FLAG_SECURE）零授权 ─────────────────────────
            item {
                SectionHeader(title = "防截屏保护")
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
                                text = "FLAG_SECURE 窗口防护",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "系统截图 / 录屏 / 最近任务缩略图无法捕获本 App 内容",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = secureScreen, onCheckedChange = onSecureScreenChange)
                    }
                    Spacer(Modifier.size(6.dp))
                    LabeledStatusChip(
                        text = if (secureScreen) "已开启" else "未开启",
                        tone = if (secureScreen) ChipTone.OK else ChipTone.NEUTRAL,
                    )
                }
            }

            // ── 2. 本地监控声明（FR-002 显式告知）──────────────────────
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        .background(ChipTone.INFO.container.copy(alpha = 0.4f))
                        .padding(16.dp),
                ) {
                    Text(
                        text = "监控数据仅存本机",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = ChipTone.INFO.content,
                    )
                    Spacer(Modifier.size(4.dp))
                    Text(
                        text = "时序事件只写入本机内存与本地诊断日志，不上传任何数据，也不读取其它 App 内容",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // ── 3. 敏感操作时序（需 Shizuku）────────────────────────────
            item {
                SectionHeader(title = "敏感操作时序")
                if (privilegeSnapshot != null && !privilegeSnapshot.has(Capability.SHIZUKU_SHELL)) {
                    CapabilityGuardCard(
                        required = setOf(Capability.SHIZUKU_SHELL),
                        snapshot = privilegeSnapshot,
                        onOpenCapability = onOpenCapability,
                    )
                } else if (!authorized) {
                    ShizukuGateHint(
                        running = shizukuStatus is ShizukuStatus.Running,
                        onRequestShizukuPermission = onRequestShizukuPermission,
                        onOpenShizuku = onOpenShizuku,
                    )
                }
            }
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(onClick = { collectOnce() }, enabled = !busy) {
                        if (busy) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.size(8.dp))
                        }
                        Text("采集一次")
                    }
                    if (timeline.isNotEmpty()) {
                        OutlinedButton(onClick = {
                            PrivacyTimeline.clear()
                            timeline = emptyList()
                        }) { Text("清空时序") }
                    }
                }
                Spacer(Modifier.size(6.dp))
                Text(
                    text = "数据源：appops query-op 记账回溯（非实时监听，空结果 = 近期无使用）",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (timeline.isNotEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.large)
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "时序事件（${timeline.size} 条，最新在前）",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        timeline.take(50).forEach { e ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = formatTime(e.atEpochMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(0.22f),
                                )
                                Text(
                                    text = "${e.op} · ${e.pkg}",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(0.5f),
                                )
                                Text(
                                    text = "${e.kind.label} · ${e.detail}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = when (e.kind) {
                                        OpsEventKind.APPEARED -> ChipTone.WARN.content
                                        OpsEventKind.MODE_CHANGED -> ChipTone.INFO.content
                                        OpsEventKind.GONE -> ChipTone.NEUTRAL.content
                                    },
                                    modifier = Modifier.weight(0.28f),
                                )
                            }
                        }
                    }
                }
            }
            if (watchedOps.isNotEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.large)
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "最近一次采集（记账明细）",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        watchedOps.forEach { (op, usages) ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = op,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(0.34f),
                                )
                                Text(
                                    text = if (usages.isEmpty()) "（近期无使用）" else usages.joinToString("、") { "${it.pkg}(${it.mode})" },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(0.66f),
                                )
                            }
                        }
                    }
                }
            }

            // ── 4. 敏感权限审计（需 Shizuku）────────────────────────────
            item {
                SectionHeader(title = "敏感权限审计")
                if (privilegeSnapshot != null && !privilegeSnapshot.has(Capability.SHIZUKU_SHELL)) {
                    CapabilityGuardCard(
                        required = setOf(Capability.SHIZUKU_SHELL),
                        snapshot = privilegeSnapshot,
                        onOpenCapability = onOpenCapability,
                    )
                } else if (!authorized) {
                    ShizukuGateHint(
                        running = shizukuStatus is ShizukuStatus.Running,
                        onRequestShizukuPermission = onRequestShizukuPermission,
                        onOpenShizuku = onOpenShizuku,
                    )
                }
            }
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                        .padding(16.dp),
                ) {
                    OutlinedTextField(
                        value = auditPkg,
                        onValueChange = { auditPkg = it },
                        label = { Text("应用包名（如 com.android.chrome）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.size(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                if (busy) return@Button
                                busy = true
                                auditPerms = null
                                auditRuntime = null
                                scope.launch {
                                    val command = runCatching {
                                        PermissionAuditCommands.dumpPackage(auditPkg.trim())
                                    }.getOrElse { e ->
                                        feedbackError = true
                                        feedback = "包名不合法：${e.message ?: "非法字符"}"
                                        feedbackDetail = null
                                        busy = false
                                        null
                                    } ?: return@launch
                                    gateway.exec(command)
                                        .onSuccess { r ->
                                            if (r.isSuccess) {
                                                val requested = PermissionAuditCommands.parseRequestedPermissions(r.stdout)
                                                val runtime = PermissionAuditCommands.parseRuntimePermissions(r.stdout)
                                                val dangerous = PermissionAuditCommands.filterDangerous(requested)
                                                if (requested == null) {
                                                    feedbackError = true
                                                    feedback = "未读到权限段（包名不存在或输出形态变化）"
                                                    feedbackDetail = null
                                                } else {
                                                    auditPerms = dangerous
                                                    auditRuntime = runtime?.let { list ->
                                                        list.filter { it.perm in (dangerous ?: emptyList()) }
                                                            .joinToString("、") { "${it.perm}=${if (it.granted) "已授" else "未授"}" }
                                                    }
                                                    feedbackError = false
                                                    feedback = "已读取 ${requested.size} 项声明权限，其中危险权限 ${dangerous?.size ?: 0} 项"
                                                    feedbackDetail = null
                                                }
                                            } else {
                                                feedbackError = true
                                                feedback = "读取被系统拒绝"
                                                feedbackDetail = r.stderr.ifBlank { r.stdout }.trim().ifBlank { null }
                                            }
                                        }
                                        .onFailure { e ->
                                            feedbackError = true
                                            feedback = "读取失败（Shizuku 未就绪）"
                                            feedbackDetail = e.message
                                        }
                                    busy = false
                                }
                            },
                            enabled = !busy && auditPkg.isNotBlank(),
                        ) { Text("查询危险权限") }
                    }
                    auditPerms?.let { perms ->
                        Spacer(Modifier.size(8.dp))
                        Text(
                            text = if (perms.isEmpty()) "未声明已知危险权限" else perms.joinToString("、"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        auditRuntime?.let { rt ->
                            if (rt.isNotBlank()) {
                                Spacer(Modifier.size(4.dp))
                                Text(
                                    text = rt,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            // ── 反馈条 ─────────────────────────────────────────────────
            item { FeedbackBar(feedback, feedbackError, feedbackDetail) }
        }
    }
}

/** 无 Shizuku（且无快照可门禁）时的最小引导卡。 */
@Composable
private fun ShizukuGateHint(
    running: Boolean,
    onRequestShizukuPermission: () -> Unit,
    onOpenShizuku: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(ChipTone.WARN.container.copy(alpha = 0.4f))
            .padding(16.dp),
    ) {
        Text(
            text = if (running) "Shizuku 未授权" else "Shizuku 未运行",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = ChipTone.WARN.content,
        )
        Spacer(Modifier.size(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (running) {
                Button(onClick = onRequestShizukuPermission) { Text("立即授权") }
            } else {
                OutlinedButton(onClick = onOpenShizuku) { Text("打开 Shizuku") }
            }
        }
    }
}

@Composable
private fun FeedbackBar(message: String?, isError: Boolean, detail: String?) {
    if (message == null) return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(
                if (isError) ChipTone.ERROR.container.copy(alpha = 0.45f)
                else ChipTone.OK.container.copy(alpha = 0.45f),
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

private fun formatTime(epochMs: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(epochMs))
