package com.abyss.tools.feature.battery

import android.os.BatteryManager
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.abyss.tools.core.designsystem.component.CapabilityGuardCard
import com.abyss.tools.core.designsystem.component.ChipTone
import com.abyss.tools.core.designsystem.component.LabeledStatusChip
import com.abyss.tools.core.designsystem.component.SectionHeader
import com.abyss.tools.core.shell.ShellGateway
import com.abyss.tools.core.shell.ShizukuStatus
import kotlinx.coroutines.launch

/**
 * 电池与性能（N-BAT-001，占位转正 v0.10.11）：
 *
 *  - 实时电池（本地 BatteryManager，零授权）；
 *  - 耗电排行（dumpsys batterystats --charged 估算段，口径「尽力而为」）；
 *  - 后台收编（am force-stop：二次确认 + 撤销拉回 + 系统分区应用拒绝）；
 *  - 内存（/proc/meminfo + 公开 am send-trim-memory 通道）。
 */
@Composable
fun BatteryDoctorScreen(
    gateway: ShellGateway,
    shizukuStatus: ShizukuStatus,
    onRequestShizukuPermission: () -> Unit,
    onOpenShizuku: () -> Unit,
    onBack: () -> Unit,
    privilegeSnapshot: PrivilegeSnapshot? = null,
    onOpenCapability: (Capability) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val authorized = shizukuStatus is ShizukuStatus.Running && shizukuStatus.authorized

    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var feedbackError by remember { mutableStateOf(false) }
    var feedbackDetail by remember { mutableStateOf<String?>(null) }

    // ── 实时电池（零授权，本地 API）──────────────────────────────
    val batteryLevel = remember {
        runCatching {
            val bm = context.getSystemService(BatteryManager::class.java)
            bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        }.getOrNull()
    }

    // ── 耗电排行 ──────────────────────────────────────────────────
    var estimate by remember { mutableStateOf<PowerEstimate?>(null) }
    var uidIndex by remember { mutableStateOf<Map<Int, List<String>>>(emptyMap()) }
    // ── 收编会话账本（pkg → 是否已收编；撤销 = monkey 拉回）──────
    var restrained by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmTarget by remember { mutableStateOf<String?>(null) }
    var memInfo by remember { mutableStateOf<MemInfo?>(null) }

    /** 载入全部数据：batterystats + pm -U 反查 + meminfo（三读一函数）。 */
    fun loadAll() {
        if (busy) return
        busy = true
        scope.launch {
            var fail: String? = null
            var statsOut: String? = null
            gateway.exec(BatteryStatsCommands.charged())
                .onSuccess { r -> if (r.isSuccess) statsOut = r.stdout else fail = "batterystats 被拒绝" }
                .onFailure { e -> fail = e.message ?: e.javaClass.simpleName }
            var uidOut: String? = null
            if (fail == null) {
                gateway.exec(PackageUidIndex.listPackagesWithUid())
                    .onSuccess { r -> if (r.isSuccess) uidOut = r.stdout }
                    .onFailure { e -> fail = e.message ?: e.javaClass.simpleName }
            }
            gateway.exec(BatteryDoctorCommands.meminfo())
                .onSuccess { r -> if (r.isSuccess) memInfo = BatteryDoctorCommands.parseMeminfo(r.stdout) }
                .onFailure { e -> if (fail == null) fail = e.message ?: e.javaClass.simpleName }
            if (fail != null) {
                feedbackError = true
                feedback = "读取失败（Shizuku 未就绪或系统拒绝）"
                feedbackDetail = fail
            } else {
                estimate = BatteryStatsCommands.parsePowerEstimate(statsOut ?: "")
                uidIndex = uidOut?.let { PackageUidIndex.parse(it) } ?: emptyMap()
                if (estimate == null) {
                    feedbackError = true
                    feedback = "未读到耗电估算段（输出被截断或统计为空，口径尽力而为）"
                    feedbackDetail = null
                } else {
                    feedbackError = false
                    feedback = "已读取估算段：${estimate!!.apps.size} 个应用行"
                    feedbackDetail = null
                }
            }
            busy = false
        }
    }

    /** 收编前置：pm path 判分区 → 系统应用拒绝；否则弹二次确认。 */
    fun tryRestrain(pkg: String) {
        if (busy) return
        busy = true
        scope.launch {
            gateway.exec(BatteryDoctorCommands.pmPath(pkg))
                .onSuccess { r ->
                    if (!r.isSuccess) {
                        feedbackError = true
                        feedback = "分区探测被拒绝（不执行收编）"
                        feedbackDetail = r.stderr.ifBlank { r.stdout }.trim().ifBlank { null }
                    } else if (BatteryDoctorCommands.isSystemApp(r.stdout)) {
                        feedbackError = false
                        feedback = "系统分区应用，拒绝收编（FR-002 禁止强停系统应用）"
                        feedbackDetail = null
                    } else {
                        confirmTarget = pkg
                    }
                }
                .onFailure { e ->
                    feedbackError = true
                    feedback = "分区探测失败（不执行收编）"
                    feedbackDetail = e.message
                }
            busy = false
        }
    }

    /** 执行收编（已在二次确认之后）。 */
    fun doRestrain(pkg: String) {
        confirmTarget = null
        if (busy) return
        busy = true
        scope.launch {
            gateway.exec(BatteryDoctorCommands.forceStop(pkg))
                .onSuccess { r ->
                    if (r.isSuccess) {
                        restrained += pkg
                        feedbackError = false
                        feedback = "已收编 $pkg（可撤销：重启即回）"
                        feedbackDetail = null
                    } else {
                        feedbackError = true
                        feedback = "收编被系统拒绝"
                        feedbackDetail = r.stderr.ifBlank { r.stdout }.trim().ifBlank { null }
                    }
                }
                .onFailure { e ->
                    feedbackError = true
                    feedback = "收编失败（Shizuku 未就绪）"
                    feedbackDetail = e.message
                }
            busy = false
        }
    }

    /** 撤销收编：monkey 拉回 launcher。 */
    fun undoRestrain(pkg: String) {
        if (busy) return
        busy = true
        scope.launch {
            gateway.exec(BatteryDoctorCommands.restartApp(pkg))
                .onSuccess { r ->
                    if (r.isSuccess) {
                        restrained -= pkg
                        feedbackError = false
                        feedback = "已拉回 $pkg（收编已撤销）"
                        feedbackDetail = null
                    } else {
                        feedbackError = true
                        feedback = "拉回失败（可手动打开该应用）"
                        feedbackDetail = r.stderr.ifBlank { r.stdout }.trim().ifBlank { null }
                    }
                }
                .onFailure { e ->
                    feedbackError = true
                    feedback = "拉回失败（Shizuku 未就绪）"
                    feedbackDetail = e.message
                }
            busy = false
        }
    }

    /** 请求目标收缩内存（公开 am 通道）。 */
    fun trimMemory(pkg: String) {
        if (busy) return
        busy = true
        scope.launch {
            gateway.exec(BatteryDoctorCommands.trimMemory(pkg))
                .onSuccess { r ->
                    feedbackError = !r.isSuccess
                    feedback = if (r.isSuccess) {
                        "已请求 $pkg 收缩内存（系统自行调度）"
                    } else {
                        "内存请求被系统拒绝"
                    }
                    feedbackDetail = r.stderr.ifBlank { r.stdout }.trim().ifBlank { null }
                }
                .onFailure { e ->
                    feedbackError = true
                    feedback = "内存请求失败（Shizuku 未就绪）"
                    feedbackDetail = e.message
                }
            busy = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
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
                text = "电池与性能",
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
            // ── 1. 实时电池（零授权）────────────────────────────────
            item {
                SectionHeader(title = "实时电池（本地读数）")
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                        .padding(16.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (batteryLevel != null && batteryLevel in 0..100) "当前电量 $batteryLevel%" else "当前电量（本地读数不可用）",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Text(
                        text = "本地直读，深层走 Shizuku",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // ── 2. Shizuku 门禁（排行 / 收编 / 内存都需 shell）────────
            item {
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

            // ── 3. 耗电排行（尽力而为口径）────────────────────────────
            item {
                SectionHeader(title = "耗电排行（尽力而为）")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { loadAll() }, enabled = !busy) {
                        if (busy) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.size(8.dp))
                        }
                        Text("读取估算")
                    }
                }
                Spacer(Modifier.size(6.dp))
                Text(
                    text = "数据源 dumpsys batterystats 估算段：厂商偏差 / 统计清零 / 截断都可能让读数缺失",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (estimate != null) {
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
                            text = "应用维度（mAh）",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        estimate?.apps?.take(20)?.forEach { row ->
                            val pkgs = row.uid?.let { uidIndex[it] }.orEmpty()
                            val label = pkgs.joinToString("、").ifBlank { row.owner }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = "$label · ${row.mah} mAh",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    if (row.detail.isNotBlank()) {
                                        Text(
                                            text = row.detail,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                // 未解析到包名（root / shared uid 等）不提供收编。
                                if (pkgs.isNotEmpty()) {
                                    OutlinedButton(onClick = { tryRestrain(pkgs.first()) }, enabled = !busy) {
                                        Text("收编")
                                    }
                                }
                                if (pkgs.isNotEmpty() && pkgs.first() in restrained) {
                                    Spacer(Modifier.size(6.dp))
                                    TextButton(onClick = { undoRestrain(pkgs.first()) }) { Text("撤销") }
                                }
                            }
                        }
                        if (estimate?.system?.isNotEmpty() == true) {
                            Spacer(Modifier.size(4.dp))
                            Text(
                                text = "系统分量（非应用）",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            estimate?.system?.take(10)?.forEach { row ->
                                Text(
                                    text = "${row.owner} · ${row.mah} mAh",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        val cap = estimate?.capacityMah
                        if (cap != null) {
                            Text(
                                text = "电池容量 $cap mAh",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // ── 4. 内存（公开通道）────────────────────────────────────
            item {
                SectionHeader(title = "内存")
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                        .padding(16.dp),
                ) {
                    memInfo?.let { m ->
                        Text(
                            text = "总计 ${(m.memTotalKb / 1024)} MB · 可用 ${((m.memAvailableKb ?: 0) / 1024)} MB" +
                                (m.availablePercent?.let { "（$it%）" } ?: ""),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    } ?: Text(
                        text = "尚未读取（点上方「读取估算」一并读取）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.size(6.dp))
                    Text(
                        text = "内存请求走公开 am 通道（send-trim-memory），不触未公开杀进程接口",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.size(6.dp))
                    if (estimate != null) {
                        val headPkg = estimate?.apps
                            ?.firstOrNull { row -> !row.uid?.let { uidIndex[it] }.orEmpty().isEmpty() }
                            ?.let { row -> row.uid?.let { uidIndex[it] }?.firstOrNull() }
                        if (headPkg != null) {
                            OutlinedButton(
                                onClick = { trimMemory(headPkg) },
                                enabled = !busy,
                            ) { Text("请求头部应用收缩内存") }
                        }
                    }
                }
            }

            // ── 反馈条 ─────────────────────────────────────────────────
            item { FeedbackBar(feedback, feedbackError, feedbackDetail) }
        }
    }

    // ── 二次确认对话框（FR-002）─────────────────────────────────────
    confirmTarget?.let { pkg ->
        AlertDialog(
            onDismissRequest = { confirmTarget = null },
            title = { Text(text = "确认收编", fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    text = "将强停 $pkg。收编可撤销（撤销会拉回该应用），系统应用已被前置拦截。", // keep-text: 高危确认：FR-002 收编二次确认（强停不可逆风险的知情同意）
                )
            },
            confirmButton = {
                TextButton(onClick = { doRestrain(pkg) }) { Text("强停并收编") }
            },
            dismissButton = {
                TextButton(onClick = { confirmTarget = null }) { Text("取消") }
            },
        )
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
