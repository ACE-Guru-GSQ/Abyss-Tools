package com.abyss.tools.feature.battery

import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abyss.tools.core.common.Capability
import com.abyss.tools.core.common.PrivilegeSnapshot
import com.abyss.tools.core.designsystem.component.CapabilityGuardCard
import com.abyss.tools.core.designsystem.component.ChipTone
import com.abyss.tools.core.designsystem.component.LabeledStatusChip
import com.abyss.tools.core.designsystem.component.SectionHeader
import com.abyss.tools.core.designsystem.component.StatusChip
import com.abyss.tools.core.shell.ShellGateway
import com.abyss.tools.core.shell.ShizukuStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 三个分区：先看结论（总览）→ 动省电开关（优化）→ 处置单一应用（收编）。 */
private enum class BatteryTab(val label: String) {
    OVERVIEW("总览"),
    OPTIMIZE("省电优化"),
    RESTRAIN("后台收编"),
}

/** 待执行的高危动作（二次确认后才落命令）。 */
private data class PendingAction(
    val title: String,
    val detail: String,
    val command: String,
    val undoCommand: String? = null,
    val undoLabel: String? = null,
)

/**
 * 电池与性能（N-BAT-001，v0.12 重构）。
 *
 * 与旧版的差异：
 *  - 单列长滚动改为**三分区**（总览 / 省电优化 / 后台收编），结论与开关分离；
 *  - 耗电排行从纯文字改为**比例条**，一眼看出谁在吃电；
 *  - 新增**省电优化**：Doze 白名单读改（`dumpsys deviceidle whitelist`）、
 *    应用待机桶读改（`am get/set-standby-bucket`）、由排行推导的建议；
 *  - 所有写操作先弹确认，成功后给**可撤销**的逆命令（撤销即回原状）。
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

    var tab by rememberSaveable { mutableStateOf(BatteryTab.OVERVIEW) }
    var busy by remember { mutableStateOf(false) }

    // ── 本地电池（零授权）────────────────────────────────────────────
    val batteryIntent = remember {
        runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
    }
    val level = remember {
        batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    }
    val charging = remember {
        when (batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
            BatteryManager.BATTERY_STATUS_CHARGING,
            BatteryManager.BATTERY_STATUS_FULL,
            -> true

            else -> false
        }
    }

    // ── 远端读数（Shizuku）──────────────────────────────────────────
    var estimate by remember { mutableStateOf<PowerEstimate?>(null) }
    var uidIndex by remember { mutableStateOf<Map<Int, List<String>>>(emptyMap()) }
    var memInfo by remember { mutableStateOf<MemInfo?>(null) }
    var whitelist by remember { mutableStateOf<DozeWhitelist?>(null) }
    var whitelistError by remember { mutableStateOf<String?>(null) }
    var dozeState by remember { mutableStateOf<DozeState?>(null) }

    // ── 待机桶查询态 ────────────────────────────────────────────────
    var bucketPkg by remember { mutableStateOf("") }
    var bucket by remember { mutableStateOf<StandbyBucket?>(null) }
    var bucketKnown by remember { mutableStateOf(false) }

    // ── 应用清单（选择器）──────────────────────────────────────────
    var apps by remember { mutableStateOf<List<InstalledApp>?>(null) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            apps = runCatching { loadInstalledApps(context.packageManager) }
                .getOrDefault(emptyList())
        }
    }

    // ── 动作账本 / 反馈 ─────────────────────────────────────────────
    var restrained by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pending by remember { mutableStateOf<PendingAction?>(null) }
    var undo by remember { mutableStateOf<Pair<String, String>?>(null) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var feedbackError by remember { mutableStateOf(false) }
    var feedbackDetail by remember { mutableStateOf<String?>(null) }

    suspend fun readWhitelistAndState() {
        gateway.exec(DeviceIdleCommands.whitelist())
            .onSuccess { result ->
                if (result.isSuccess) {
                    val parsed = DeviceIdleCommands.parseWhitelist(result.stdout)
                    whitelist = parsed
                    whitelistError = if (parsed == null) "白名单输出无法解析" else null
                } else {
                    whitelistError = "白名单读取被拒绝"
                }
            }
            .onFailure { e -> whitelistError = e.message ?: e.javaClass.simpleName }
        gateway.exec(DeviceIdleCommands.state())
            .onSuccess { result ->
                if (result.isSuccess) dozeState = DeviceIdleCommands.parseState(result.stdout)
            }
    }

    /** 一次读齐：耗电排行 + UID 反查 + 内存 + 白名单 + Doze 状态。 */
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
                feedbackError = estimate == null
                feedback = if (estimate == null) "未读到估算段（可能被截断）" else "已读取耗电排行"
                feedbackDetail = null
            }
            readWhitelistAndState()
            busy = false
        }
    }

    /** 写命令统一入口：确认后执行；成功则登记可撤销的逆命令。 */
    fun execute(action: PendingAction) {
        pending = null
        if (busy) return
        busy = true
        scope.launch {
            gateway.exec(action.command)
                .onSuccess { result ->
                    feedbackError = !result.isSuccess
                    feedback = if (result.isSuccess) "${action.title}：完成" else "${action.title}：被拒绝"
                    feedbackDetail = if (result.isSuccess) {
                        null
                    } else {
                        result.stderr.ifBlank { result.stdout }.trim().ifBlank { null }
                    }
                    undo = if (result.isSuccess) {
                        action.undoCommand?.let { (action.undoLabel ?: "撤销") to it }
                    } else {
                        undo
                    }
                    if (result.isSuccess) {
                        val stopped = action.command.removePrefix("am force-stop ").takeIf {
                            action.command.startsWith("am force-stop ")
                        }
                        val restarted = action.command.removePrefix("monkey -p ").takeIf {
                            action.command.startsWith("monkey -p ")
                        }
                        stopped?.let { restrained += it.trim() }
                        restarted?.let { restrained -= it.substringBefore(" ").trim() }
                    }
                }
                .onFailure { e ->
                    feedbackError = true
                    feedback = "${action.title}：失败"
                    feedbackDetail = e.message ?: e.javaClass.simpleName
                }
            // 任何写操作后回读系统真实状态（不信任本地乐观值）
            readWhitelistAndState()
            busy = false
        }
    }

    fun queryBucket(pkg: String) {
        if (pkg.isBlank() || busy) return
        busy = true
        scope.launch {
            gateway.exec(StandbyBucketCommands.get(pkg))
                .onSuccess { result ->
                    bucket = if (result.isSuccess) StandbyBucketCommands.parse(result.stdout) else null
                    bucketKnown = true
                    feedbackError = result.isSuccess && bucket == null
                    feedback = when {
                        !result.isSuccess -> "待机桶读取被拒绝"
                        bucket == null -> "读到未知档位（不猜）"
                        else -> "待机桶：${bucket?.label}"
                    }
                    feedbackDetail = null
                }
                .onFailure { e ->
                    feedbackError = true
                    feedback = "待机桶读取失败（Shizuku 未就绪）"
                    feedbackDetail = e.message
                }
            busy = false
        }
    }

    fun askSetBucket(pkg: String, target: StandbyBucket) {
        val previous = bucket
        pending = PendingAction(
            title = "待机桶改为${target.label}",
            detail = "${target.detail}。系统会按使用习惯自行迁移，改档只影响当前调度。", // keep-text: 高危确认：待机桶改写后果说明（用户知情同意）
            command = StandbyBucketCommands.set(pkg, target),
            undoCommand = previous?.let { StandbyBucketCommands.set(pkg, it) },
            undoLabel = previous?.let { "恢复${it.label}" },
        )
    }

    fun askAddWhitelist(pkg: String) {
        pending = PendingAction(
            title = "加入免待机白名单",
            detail = "$pkg 将免于深度待机，后台更活跃也更耗电；只在推送刚需时加入。", // keep-text: 高危确认：白名单豁免的耗电后果
            command = DeviceIdleCommands.addToWhitelist(pkg),
            undoCommand = DeviceIdleCommands.removeFromWhitelist(pkg),
            undoLabel = "移出白名单",
        )
    }

    fun removeWhitelist(pkg: String) {
        execute(
            PendingAction(
                title = "移出白名单",
                detail = "",
                command = DeviceIdleCommands.removeFromWhitelist(pkg),
                undoCommand = DeviceIdleCommands.addToWhitelist(pkg),
                undoLabel = "重新加入",
            ),
        )
    }

    /** 收编前置：pm path 判分区 → 系统应用拒绝。 */
    fun tryRestrain(pkg: String) {
        if (busy) return
        busy = true
        scope.launch {
            gateway.exec(BatteryDoctorCommands.pmPath(pkg))
                .onSuccess { r ->
                    when {
                        !r.isSuccess -> {
                            feedbackError = true
                            feedback = "分区探测被拒绝（不执行收编）"
                            feedbackDetail = r.stderr.ifBlank { r.stdout }.trim().ifBlank { null }
                        }

                        BatteryDoctorCommands.isSystemApp(r.stdout) -> {
                            feedbackError = false
                            feedback = "系统分区应用，拒绝收编"
                            feedbackDetail = null
                        }

                        else -> pending = PendingAction(
                            title = "收编 $pkg",
                            detail = "强停该应用，可撤销拉回",
                            command = BatteryDoctorCommands.forceStop(pkg),
                            undoCommand = BatteryDoctorCommands.restartApp(pkg),
                            undoLabel = "拉回应用",
                        )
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

    fun trimMemory(pkg: String) {
        execute(PendingAction("请求收缩内存", "$pkg 由系统自行调度", BatteryDoctorCommands.trimMemory(pkg)))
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
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "电池与性能",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "实时读数 · 免待机白名单 · 待机桶",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            LabeledStatusChip(text = "主壳内置", tone = ChipTone.OK)
        }

        BatteryTabStrip(selected = tab, onSelect = { tab = it })

        Box(modifier = Modifier.weight(1f)) {
            when (tab) {
                BatteryTab.OVERVIEW -> OverviewTab(
                    level = level,
                    charging = charging,
                    estimate = estimate,
                    uidIndex = uidIndex,
                    memInfo = memInfo,
                    dozeState = dozeState,
                    whitelist = whitelist,
                    busy = busy,
                    authorized = authorized,
                    shizukuStatus = shizukuStatus,
                    privilegeSnapshot = privilegeSnapshot,
                    onOpenCapability = onOpenCapability,
                    onRequestShizukuPermission = onRequestShizukuPermission,
                    onOpenShizuku = onOpenShizuku,
                    onLoad = ::loadAll,
                    onRestrain = ::tryRestrain,
                )

                BatteryTab.OPTIMIZE -> BatteryOptimizePanel(
                    whitelist = whitelist,
                    whitelistError = whitelistError,
                    dozeState = dozeState,
                    tips = estimate?.let { BatteryOptimizer.tips(it, whitelist, uidIndex) }.orEmpty(),
                    busy = busy,
                    apps = apps,
                    bucketPkg = bucketPkg,
                    onBucketPkgChange = { bucketPkg = it },
                    bucket = bucket,
                    bucketKnown = bucketKnown,
                    onReload = ::loadAll,
                    onAddWhitelist = ::askAddWhitelist,
                    onRemoveWhitelist = ::removeWhitelist,
                    onQueryBucket = ::queryBucket,
                    onSetBucket = ::askSetBucket,
                )

                BatteryTab.RESTRAIN -> RestrainTab(
                    estimate = estimate,
                    uidIndex = uidIndex,
                    memInfo = memInfo,
                    restrained = restrained,
                    busy = busy,
                    onRestrain = ::tryRestrain,
                    onUndoRestrain = { pkg ->
                        execute(
                            PendingAction(
                                "撤销收编",
                                "",
                                BatteryDoctorCommands.restartApp(pkg),
                            ),
                        )
                    },
                    onTrimMemory = ::trimMemory,
                )
            }
        }

        // 反馈 + 撤销条（固定在页脚：任何分区都能看到上一步结果）
        Column(modifier = Modifier.padding(horizontal = 20.dp)) {
            FeedbackBar(message = feedback, isError = feedbackError, detail = feedbackDetail)
            undo?.let { (label, command) ->
                UndoBar(label = label, enabled = !busy) {
                    execute(PendingAction("撤销", "", command))
                }
            }
            Spacer(Modifier.size(8.dp))
        }
    }

    pending?.let { action ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(text = action.title, fontWeight = FontWeight.SemiBold) },
            text = { Text(action.detail.ifBlank { action.command }) },
            confirmButton = {
                TextButton(onClick = { execute(action) }) {
                    Text(text = "确认执行", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pending = null }) { Text("取消") }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BatteryTabStrip(selected: BatteryTab, onSelect: (BatteryTab) -> Unit) {
    SingleChoiceSegmentedButtonRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp),
    ) {
        BatteryTab.entries.forEachIndexed { index, item ->
            SegmentedButton(
                selected = item == selected,
                onClick = { onSelect(item) },
                shape = SegmentedButtonDefaults.itemShape(index, BatteryTab.entries.size),
            ) {
                Text(item.label)
            }
        }
    }
}

/** 总览：电量结算卡 + 耗电比例条 + 内存占用。 */
@Composable
private fun OverviewTab(
    level: Int,
    charging: Boolean,
    estimate: PowerEstimate?,
    uidIndex: Map<Int, List<String>>,
    memInfo: MemInfo?,
    dozeState: DozeState?,
    whitelist: DozeWhitelist?,
    busy: Boolean,
    authorized: Boolean,
    shizukuStatus: ShizukuStatus,
    privilegeSnapshot: PrivilegeSnapshot?,
    onOpenCapability: (Capability) -> Unit,
    onRequestShizukuPermission: () -> Unit,
    onOpenShizuku: () -> Unit,
    onLoad: () -> Unit,
    onRestrain: (String) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            BatteryHeroCard(
                level = level,
                charging = charging,
                capacityMah = estimate?.capacityMah,
                drainMah = estimate?.computedDrainMah,
                dozeState = dozeState,
                whitelistSize = whitelist?.size,
            )
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onLoad, enabled = !busy) {
                    if (busy) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.size(8.dp))
                    }
                    Text(if (estimate == null) "读取耗电排行" else "重新读取")
                }
                if (!authorized) {
                    OutlinedButton(onClick = onOpenShizuku) { Text("打开 Shizuku") }
                }
            }
        }

        if (privilegeSnapshot != null && !privilegeSnapshot.has(Capability.SHIZUKU_SHELL)) {
            item {
                CapabilityGuardCard(
                    required = setOf(Capability.SHIZUKU_SHELL),
                    snapshot = privilegeSnapshot,
                    onOpenCapability = onOpenCapability,
                )
            }
        } else if (!authorized) {
            item {
                ShizukuGateHint(
                    running = shizukuStatus is ShizukuStatus.Running,
                    onRequestShizukuPermission = onRequestShizukuPermission,
                    onOpenShizuku = onOpenShizuku,
                )
            }
        }

        val apps = estimate?.apps.orEmpty()
        val maxMah = apps.maxOfOrNull { it.mah } ?: 0.0
        if (apps.isNotEmpty()) {
            item {
                SectionHeader(title = "耗电排行")
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                        .padding(16.dp),
                ) {
                    apps.take(8).forEach { row ->
                        val pkgs = row.uid?.let { uidIndex[it] }.orEmpty()
                        val label = pkgs.firstOrNull() ?: row.owner
                        PowerBarRow(label = label, mah = row.mah, maxMah = maxMah)
                    }
                }
            }
            if (estimate?.system?.isNotEmpty() == true) {
                item {
                    SectionHeader(title = "系统分量")
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.large)
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                            .padding(16.dp),
                    ) {
                        val sysMax = estimate?.system?.maxOfOrNull { it.mah } ?: 0.0
                        estimate?.system?.take(4)?.forEach { row ->
                            PowerBarRow(
                                label = row.owner,
                                mah = row.mah,
                                maxMah = sysMax,
                                tone = ChipTone.WARN,
                            )
                        }
                    }
                }
            }
            item {
                SectionHeader(title = "耗电最高的应用")
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    apps.take(5).forEach { row ->
                        val pkgs = row.uid?.let { uidIndex[it] }.orEmpty()
                        if (pkgs.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(MaterialTheme.shapes.large)
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = pkgs.first(),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = { onRestrain(pkgs.first()) }, enabled = !busy) {
                                    Text("收编")
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            SectionHeader(title = "内存")
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.large)
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                    .padding(16.dp),
            ) {
                memInfo?.let { info ->
                    Text(
                        text = "总计 ${info.memTotalKb / 1024} MB · 可用 ${(info.memAvailableKb ?: 0) / 1024} MB",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.size(8.dp))
                    val percent = (info.availablePercent ?: 0).coerceIn(0, 100)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(percent / 100f)
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                    }
                    Spacer(Modifier.size(6.dp))
                    Text(
                        text = "可用占比 $percent%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } ?: Text(
                    text = "尚未读取内存",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 电量结算卡：大号电量 + 充放电 + 估算容量，右侧 Doze 状态圆点。 */
@Composable
private fun BatteryHeroCard(
    level: Int,
    charging: Boolean,
    capacityMah: Double?,
    drainMah: Double?,
    dozeState: DozeState?,
    whitelistSize: Int?,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = if (level in 0..100) "$level%" else "—",
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.weight(1f),
            )
            StatusChip(
                text = if (charging) "充电中" else "放电中",
                tone = if (charging) ChipTone.OK else ChipTone.NEUTRAL,
            )
        }
        Spacer(Modifier.size(4.dp))
        Text(
            text = "本地读数（无需授权）",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.size(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            MiniStat(label = "容量", value = capacityMah?.let { "${it.toInt()} mAh" } ?: "—")
            MiniStat(label = "估算耗电", value = drainMah?.let { "${it.toInt()} mAh" } ?: "—")
            MiniStat(label = "免待机", value = whitelistSize?.let { "$it 项" } ?: "—")
        }
        Spacer(Modifier.size(8.dp))
        Text(
            text = when {
                dozeState == null -> "Doze 状态未读取"
                dozeState.isDeepIdle -> "当前已进入深度待机"
                dozeState.canEnterIdleNow == true -> "可进入深睡，后台将被约束"
                else -> "充电或亮屏中，暂不深睡"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MiniStat(label: String, value: String) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
        )
    }
}

/** 比例条：长度 = mah / 最大值，最小 2% 保证小项可见。 */
@Composable
private fun PowerBarRow(
    label: String,
    mah: Double,
    maxMah: Double,
    tone: ChipTone = ChipTone.INFO,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${mah.toInt()} mAh",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.size(4.dp))
        val fraction = if (maxMah > 0) (mah / maxMah).toFloat() else 0f
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction.coerceIn(0.02f, 1f))
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(tone.content),
            )
        }
    }
}

/** 后台收编：可收编列表 + 撤销 + 内存请求。 */
private data class RestrainRow(
    val pkg: String,
    val mah: Double,
    val detail: String,
)

@Composable
private fun RestrainTab(
    estimate: PowerEstimate?,
    uidIndex: Map<Int, List<String>>,
    memInfo: MemInfo?,
    restrained: Set<String>,
    busy: Boolean,
    onRestrain: (String) -> Unit,
    onUndoRestrain: (String) -> Unit,
    onTrimMemory: (String) -> Unit,
) {
    val apps = estimate?.apps.orEmpty()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text(
                text = "按耗电排行列出可反查的应用",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val rows = apps
            .mapNotNull { row ->
                val name = row.uid?.let { uid -> uidIndex[uid]?.firstOrNull() }
                if (name == null) null else RestrainRow(name, row.mah, row.detail)
            }
            .distinctBy { it.pkg }
            .take(15)
        items(items = rows, key = { it.pkg }) { row ->
            val pkg = row.pkg
            val mah = row.mah
            val detail = row.detail
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.large)
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = pkg,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${mah.toInt()} mAh" + if (detail.isBlank()) "" else " · $detail",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (pkg in restrained) {
                    TextButton(onClick = { onUndoRestrain(pkg) }, enabled = !busy) {
                        Text("撤销")
                    }
                } else {
                    OutlinedButton(onClick = { onRestrain(pkg) }, enabled = !busy) {
                        Text("收编")
                    }
                }
            }
        }

        item {
            SectionHeader(title = "内存")
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.large)
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                    .padding(16.dp),
            ) {
                Text(
                    text = memInfo?.let {
                        "可用 ${(it.memAvailableKb ?: 0) / 1024} MB / 总计 ${it.memTotalKb / 1024} MB"
                    } ?: "内存未读取",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.size(6.dp))
                val headPkg = apps.firstOrNull { row ->
                    row.uid?.let { uidIndex[it] }.orEmpty().isNotEmpty()
                }?.let { row -> row.uid?.let { uidIndex[it] }?.firstOrNull() }
                if (headPkg != null) {
                    OutlinedButton(onClick = { onTrimMemory(headPkg) }, enabled = !busy) {
                        Text("请求头部应用收缩内存")
                    }
                }
            }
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

@Composable
private fun UndoBar(label: String, enabled: Boolean, onUndo: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "可撤销：$label",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onUndo, enabled = enabled) { Text("撤销") }
    }
}

/** 已装应用清单（BottomSheet 选择器数据，Dispatchers.IO 一次性加载）。 */
@Suppress("DEPRECATION") // getInstalledApplications(Int) 全版本可用；Flags 形态 API 33+ 才存在
private fun loadInstalledApps(pm: PackageManager): List<InstalledApp> =
    pm.getInstalledApplications(0)
        .map { InstalledApp(label = it.loadLabel(pm).toString(), packageName = it.packageName) }
        .sortedBy { it.label.lowercase() }