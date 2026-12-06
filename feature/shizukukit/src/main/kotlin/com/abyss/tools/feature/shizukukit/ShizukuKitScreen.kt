package com.abyss.tools.feature.shizukukit

import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.List
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.abyss.tools.core.shell.ShellGateway
import com.abyss.tools.core.shell.ShizukuStatus
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 四个分区，导航用图标 + 短标签（比 TabRow 的四字纯文本更好扫读）。 */
internal enum class KitTab(val title: String, val icon: ImageVector) {
    APPOPS("授权", Icons.Rounded.Lock),
    SETTINGS("设置", Icons.Rounded.Settings),
    DUMPSYS("诊断", Icons.Rounded.List),
    HISTORY("历史", Icons.Rounded.DateRange),
}

/**
 * Shizuku 工具箱 —— 免 Root 提权指令面板。
 *
 * v0.12 页面重做（用户反馈「页面做的太差，像是系统控制中心的翻版」）：
 *  - **视觉身份**：从「表单页」改为「控制台」——状态带（通道 / 变体 / 执行
 *    次数 / 最近耗时）+ 图标导航 + 结果抽屉；等宽数字与状态圆点构成仪表感，
 *    不再与 SysPower 的分段按钮表单同脸；
 *  - **信息层级**：门禁卡 → 一行状态带（就绪时可收起全部细节），原始输出
 *    默认折叠成一行，需要时才展开；
 *  - **交互**：AppOps 应用/操作项改为选择器 + 大号状态卡；设置项给出
 *    「当前值 → 新值」对照；诊断按类别分组并可搜索；历史点条即回填。
 *
 * 三个功能面板仍是官方通道的可视化（fail-closed：非法输入就地拒绝、
 * dumpsys 白名单放行、settings 写入二次确认），语义不变，只换皮与骨架。
 */
@Composable
fun ShizukuKitScreen(
    gateway: ShellGateway,
    shizukuStatus: ShizukuStatus,
    onRequestShizukuPermission: () -> Unit,
    onOpenShizuku: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // ── 执行状态机 + 历史持久化（filesDir/shizuku-kit/history.json）──────
    val historyFile = remember {
        CommandHistoryFile(File(File(context.filesDir, "shizuku-kit"), "history.json"))
    }
    var historyItems by remember { mutableStateOf<List<CommandHistoryItem>>(emptyList()) }
    var historyError by remember { mutableStateOf<String?>(null) }
    var lastRecord by remember { mutableStateOf<ExecRecord?>(null) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { historyFile.load() }
            .onSuccess { historyItems = it }
            .onFailure { historyError = "历史加载失败：${it.message}" }
    }

    fun persistHistory(record: ExecRecord) {
        // 落盘失败不打断工具主流程：人话提示 + 会话内仍可用
        scope.launch {
            withContext(Dispatchers.IO) { historyFile.push(record.toHistoryItem()) }
                .onSuccess {
                    historyItems = it
                    historyError = null
                }
                .onFailure {
                    historyError = "历史写入失败：${it.message}（本次会话内历史仍可用）"
                    historyItems = HistoryStore.push(historyItems, record.toHistoryItem())
                }
        }
    }

    val runner = remember {
        KitRunner(gateway = gateway, scope = scope) { record ->
            lastRecord = record
            persistHistory(record)
        }
    }

    // ── 面板输入态（提升到页面层：历史回填跨 Tab 存活）────────────────────
    var tab by rememberSaveable { mutableStateOf(KitTab.APPOPS) }
    var appOpsPkg by remember { mutableStateOf("") }
    var appOpsOp by remember { mutableStateOf("") }
    var settingsNamespace by remember { mutableStateOf(SettingsCommands.Namespace.GLOBAL) }
    var settingsKey by remember { mutableStateOf("") }
    var settingsValue by remember { mutableStateOf("") }

    var appEntries by remember { mutableStateOf<List<AppEntry>?>(null) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            appEntries = runCatching { loadInstalledApps(context.packageManager) }
                .getOrDefault(emptyList())
        }
    }

    fun clearHistory() {
        scope.launch {
            withContext(Dispatchers.IO) { historyFile.clear() }
                .onSuccess {
                    historyItems = emptyList()
                    historyError = null
                }
                .onFailure { historyError = "历史清空失败：${it.message}" }
        }
    }

    /** 历史回放：反解命令并预填对应面板（不自动执行 —— 用户确认后再点）。 */
    fun replay(item: CommandHistoryItem) {
        when (item.type) {
            CommandType.APPOPS -> {
                val target = AppOpsCommands.parseTarget(item.command) ?: return
                appOpsPkg = target.pkg
                appOpsOp = target.op
                tab = KitTab.APPOPS
            }

            CommandType.SETTINGS -> {
                val target = SettingsCommands.parseTarget(item.command) ?: return
                settingsNamespace = target.namespace
                settingsKey = target.key
                target.value?.let { settingsValue = it }
                tab = KitTab.SETTINGS
            }

            CommandType.DUMPSYS -> tab = KitTab.DUMPSYS
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        KitHeader(onBack = onBack)

        KitConsoleStrip(
            shizukuStatus = shizukuStatus,
            execCount = runner.execCount,
            lastElapsedMs = runner.lastElapsedMs,
            onRequestPermission = onRequestShizukuPermission,
            onOpenShizuku = onOpenShizuku,
        )

        KitTabBar(selected = tab, onSelect = { tab = it })

        Box(modifier = Modifier.weight(1f)) {
            when (tab) {
                KitTab.APPOPS -> AppOpsPanel(
                    runner = runner,
                    record = lastRecord?.takeIf { it.type == CommandType.APPOPS },
                    pkg = appOpsPkg,
                    onPkgChange = { appOpsPkg = it },
                    op = appOpsOp,
                    onOpChange = { appOpsOp = it },
                    appEntries = appEntries,
                )

                KitTab.SETTINGS -> SettingsPanel(
                    runner = runner,
                    record = lastRecord?.takeIf { it.type == CommandType.SETTINGS },
                    namespace = settingsNamespace,
                    onNamespaceChange = { settingsNamespace = it },
                    key = settingsKey,
                    onKeyChange = { settingsKey = it },
                    value = settingsValue,
                    onValueChange = { settingsValue = it },
                )

                KitTab.DUMPSYS -> DumpsysPanel(
                    runner = runner,
                    record = lastRecord?.takeIf { it.type == CommandType.DUMPSYS },
                )

                KitTab.HISTORY -> HistoryPanel(
                    records = historyItems,
                    error = historyError,
                    onItemTap = ::replay,
                    onClear = ::clearHistory,
                )
            }
        }
    }
}

/** 图标导航条：选中项填充 primaryContainer，未选中透明（非 M3 TabRow）。 */
@Composable
private fun KitTabBar(selected: KitTab, onSelect: (KitTab) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        KitTab.entries.forEach { item ->
            val active = item == selected
            val background = if (active) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
            }
            val foreground = if (active) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(background)
                    .clickable { onSelect(item) }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    imageVector = item.icon,
                    contentDescription = null,
                    tint = foreground,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.size(4.dp))
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = foreground,
                )
            }
        }
    }
}

/** 已装应用清单（BottomSheet 选择器数据，Dispatchers.IO 一次性加载）。 */
@Suppress("DEPRECATION") // getInstalledApplications(Int) 全版本可用；Flags 形态 API 33+ 才存在
private fun loadInstalledApps(pm: PackageManager): List<AppEntry> =
    pm.getInstalledApplications(0)
        .map { AppEntry(label = it.loadLabel(pm).toString(), packageName = it.packageName) }
        .sortedBy { it.label.lowercase() }