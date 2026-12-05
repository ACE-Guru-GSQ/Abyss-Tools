package com.abyss.tools.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.abyss.tools.ServiceRegistry
import com.abyss.tools.core.common.AppInfo
import com.abyss.tools.core.common.Capability
import com.abyss.tools.core.common.PrivilegeSnapshot
import com.abyss.tools.core.common.ToolCatalog
import com.abyss.tools.core.designsystem.component.AbyssIcons
import com.abyss.tools.core.designsystem.component.NAV_TRANSITION_MS
import com.abyss.tools.core.designsystem.component.rememberReducedMotion
import com.abyss.tools.core.designsystem.glass.AbyssBottomBarHeight
import com.abyss.tools.core.designsystem.glass.AbyssGlassBottomBar
import com.abyss.tools.core.designsystem.glass.AbyssNavItem
import com.abyss.tools.core.designsystem.glass.LocalGlassBlurScale
import com.abyss.tools.core.designsystem.glass.LocalGlassChromatic
import com.abyss.tools.core.designsystem.glass.LocalGlassDropletMagnify
import com.abyss.tools.core.designsystem.glass.LocalGlassEdgeGlow
import com.abyss.tools.core.designsystem.glass.LocalGlassEdgeTint
import com.abyss.tools.core.designsystem.glass.LocalGlassIntensity
import com.abyss.tools.core.designsystem.glass.LocalGlassLensEnabled
import com.abyss.tools.core.designsystem.glass.LocalGlassLensScale
import com.abyss.tools.core.designsystem.glass.LocalGlassTintOpacity
import com.abyss.tools.core.designsystem.glass.abyssBackdropSource
import com.abyss.tools.core.designsystem.glass.rememberAbyssBackdrop
import com.abyss.tools.core.shell.ShizukuStatus
import com.abyss.tools.feature.appmgr.AppDetailScreen
import com.abyss.tools.feature.appmgr.AppManagerScreen
import com.abyss.tools.feature.appmgr.AbyssAppInfo
import com.abyss.tools.feature.backup.BackupScreen
import com.abyss.tools.feature.battery.BatteryDoctorScreen
import com.abyss.tools.feature.blueprint.BlueprintScreen
import com.abyss.tools.feature.blueprint.BlueprintTab
import com.abyss.tools.feature.dashboard.DashboardScreen
import com.abyss.tools.feature.dashboard.ShizukuUi
import com.abyss.tools.feature.disguise.BatterySpoofScreen
import com.abyss.tools.feature.disguise.LocationSpoofScreen
import com.abyss.tools.feature.disguise.ModelSpoofScreen
import com.abyss.tools.feature.disguise.ProviderProbeScreen
import com.abyss.tools.feature.disguise.SignalSpoofScreen
import com.abyss.tools.feature.guard.GuardScreen
import com.abyss.tools.feature.island.IslandScreen
import com.abyss.tools.feature.media.MediaLabScreen
import com.abyss.tools.feature.navhub.NavHubScreen
import com.abyss.tools.feature.navhub.ToolScreen
import com.abyss.tools.feature.netaudit.NetAuditScreen
import com.abyss.tools.feature.plugins.PluginDetailScreen
import com.abyss.tools.feature.plugins.PluginHubScreen
import com.abyss.tools.feature.privacyguard.PrivacyGuardScreen
import com.abyss.tools.feature.qrcraft.QrCraftScreen
import com.abyss.tools.feature.sandbox.SandboxScreen
import com.abyss.tools.feature.scriptlab.ScriptLabScreen
import com.abyss.tools.feature.settings.SettingsScreen
import com.abyss.tools.feature.settings.SettingsSectionScreen
import com.abyss.tools.feature.settings.SettingsSections
import com.abyss.tools.feature.shizukukit.ShizukuKitScreen
import com.abyss.tools.feature.syspower.DeviceAdminScreen
import com.abyss.tools.feature.syspower.SysControlScreen
import com.abyss.tools.feature.terminal.TerminalScreen
import com.abyss.tools.feature.wallpaper.WallpaperScreen
import com.abyss.tools.feature.widgets.WidgetStudioScreen
import com.kyant.backdrop.backdrops.LayerBackdrop

/**
 * 屏幕路由（自维护返回栈 —— 框架期不引 navigation-compose，跳转语义
 * 全部收敛在 AbyssBackStack，后续接深链 / 多任务恢复时再升级）。
 *
 * v0.6.0 起返回栈可序列化（评审 #10）：旋转 / 深浅色切换 / 进程重建后
 * 经 rememberSaveable 恢复。AppManagerDetail 只序列化包名键，恢复后由
 * AbyssRoot 经 AppInfoProvider 异步重挂（查不到则诚实留在列表页）。
 */
sealed interface Screen {
    data object Dashboard : Screen
    data object NavHub : Screen
    data object Settings : Screen
    data object PluginHub : Screen
    data class PluginDetail(val pluginId: String) : Screen

    /**
     * 工具页（FEAT-039）：[ungated] = 用户已在门禁说明页显式选择「以受限模式
     * 进入」—— 真实功能页内的守卫横幅 / 网关二次校验继续兜底。随返回栈序列化
     * （token 前缀 `tool!:`），进程重建后语义不丢。
     */
    data class Tool(val toolId: String, val ungated: Boolean = false) : Screen

    /** 设置分区子页（FEAT-035）：sectionId ∈ SettingsSections，未知 id fail-closed 丢弃。 */
    data class SettingsSection(val sectionId: String) : Screen

    /** 应用管理器 → 应用详情（v0.4：冻结 / 强停 / 提取等真实动作）。 */
    data class AppManagerDetail(val app: AbyssAppInfo) : Screen
}

/**
 * 屏幕的 SaveableStateProvider 键（v0.8.5 滚动位置保持）：与序列化 token
 * 同源 —— 每个屏幕实例一个稳定键，推入详情页再返回时列表滚动位置 /
 * 入场动画已播标记等 rememberSaveable 状态全部原位恢复（不再跳回顶部）。
 */
private fun Screen.stateKey(): String = when (this) {
    Screen.Dashboard -> "dashboard"
    Screen.NavHub -> "navhub"
    Screen.Settings -> "settings"
    Screen.PluginHub -> "pluginhub"
    is Screen.SettingsSection -> "settings:$sectionId"
    is Screen.PluginDetail -> "plugin:$pluginId"
    is Screen.Tool -> if (ungated) "tool!:$toolId" else "tool:$toolId"
    is Screen.AppManagerDetail -> "appmgr:${app.packageName}"
}

/**
 * 导航动作（v0.7.6）：屏幕转场动效的方向依据 —— push 新页自右滑入、
 * pop 反向滑出、tab 淡切。运行时状态，不参与序列化 —— 进程恢复后
 * 首帧按 TAB 处理（恢复现场不播放推入动画）。
 */
enum class NavAction { PUSH, POP, TAB }

/**
 * 深渊工具主壳：
 *
 *  ┌────────────────────────────┐
 *  │ 内容层（玻璃采样源）        │  ← 仪表盘 / 导航 / 设置 / 插件页 / 伪装四件套
 *  │ …内容从玻璃件下方滚过…      │
 *  ├────────────────────────────┤
 *  │ ╭─ 液态玻璃 Dark 底栏 ╮    │  ← blur + lens 真实折射背后内容
 *  │ ╰──────────────────╯      │
 *  └────────────────────────────┘
 *
 * 底栏仅在顶层 tab（stack.size == 1）显示；推入详情页后沉浸全屏。
 * 主题（AbyssTheme）在 MainActivity 层统一包裹 —— 首启新手引导与
 * 主壳共享同一套色彩体系。
 */
class AbyssBackStack internal constructor(initialStack: List<Screen>) {

    private var stack by mutableStateOf(initialStack.ifEmpty { listOf(Screen.Dashboard) })

    /** 最近一次导航动作（v0.7.6）：转场动效的方向依据，随动作即时更新。 */
    var lastAction by mutableStateOf(NavAction.TAB)
        private set

    /** 恢复出的待重挂应用详情包名（一次性；查不到则丢弃，诚实降级）。 */
    var pendingAppDetailPackage: String? = null

    /**
     * 会话内门禁已通过标记（NB-30，深挖第三轮）：工具页首次满足门槛即记录，
     * 能力中途丢失（关 Shizuku / 无障碍被系统杀）不再把已进入的功能页静默
     * 换回门禁说明页 —— 页内守卫横幅 / 网关二次校验继续兜底；用户表单态与
     * 在途任务不再被销毁。
     * 生命周期严格随导航：pop / replace 移除对应 key、selectTab 重置、
     * 进程重建即丢失（恢复后以实时快照重新裁决，不信任旧标记 —— fail-closed）。
     * 纯内存集合、不触发重组（只在导航事件 / 快照变更驱动的重组里被读）。
     */
    private val gatePassed = LinkedHashSet<String>()

    internal fun isGatePassed(key: String): Boolean = key in gatePassed

    internal fun markGatePassed(key: String) {
        gatePassed.add(key)
    }

    private fun dropGatePass(screen: Screen) {
        if (screen is Screen.Tool) gatePassed.remove(screen.stateKey())
    }

    val current: Screen get() = stack.last()
    val canPop: Boolean get() = stack.size > 1
    val showBottomBar: Boolean get() = stack.size == 1

    val tabIndex: Int
        get() = when (current) {
            Screen.Dashboard -> 0
            Screen.NavHub -> 1
            Screen.PluginHub -> 2
            Screen.Settings -> 3
            // 详情页（FEAT-034 FR-002）：底栏隐藏（showBottomBar == false），
            // 无 tab 语义 —— fail-closed 返回越界值，绝不误高亮任何一格。
            is Screen.PluginDetail, is Screen.Tool, is Screen.AppManagerDetail,
            is Screen.SettingsSection,
            -> -1
        }

    fun push(screen: Screen) {
        lastAction = NavAction.PUSH
        stack = stack + screen
    }

    fun pop() {
        if (canPop) {
            lastAction = NavAction.POP
            dropGatePass(stack.last())
            stack = stack.dropLast(1)
        }
    }

    /** 栈顶替换（FEAT-039：门禁说明页 → 「以受限模式进入」真实页，不叠加一层）。 */
    fun replace(screen: Screen) {
        lastAction = NavAction.PUSH
        if (stack.isNotEmpty()) dropGatePass(stack.last())
        stack = if (stack.isNotEmpty()) stack.dropLast(1) + screen else listOf(screen)
    }

    fun selectTab(index: Int) {
        // FEAT-034 FR-003：显式覆盖 0/1/2/3；非法索引 fail-closed 直接 return
        // —— 不改栈、不切页、不抛（替代旧 else -> Settings 的猜测行为）。
        val target = when (index) {
            0 -> Screen.Dashboard
            1 -> Screen.NavHub
            2 -> Screen.PluginHub
            3 -> Screen.Settings
            else -> return
        }
        lastAction = NavAction.TAB
        gatePassed.clear()
        stack = listOf(target)
    }

    /** 序列化（rememberSaveable 消费；AppManagerDetail 只存包名键）。 */
    fun serialize(): List<String> = stack.map { screen ->
        when (screen) {
            Screen.Dashboard -> TOKEN_DASHBOARD
            Screen.NavHub -> TOKEN_NAVHUB
            Screen.Settings -> TOKEN_SETTINGS
            Screen.PluginHub -> TOKEN_PLUGINHUB
            is Screen.SettingsSection -> "$PREFIX_SETTINGS${screen.sectionId}"
            is Screen.PluginDetail -> "$PREFIX_PLUGIN${screen.pluginId}"
            is Screen.Tool -> if (screen.ungated) "$PREFIX_TOOL_UNGATED${screen.toolId}" else "$PREFIX_TOOL${screen.toolId}"
            is Screen.AppManagerDetail -> "$PREFIX_APPMGR${screen.app.packageName}"
        }
    }

    companion object {
        private const val TOKEN_DASHBOARD = "dashboard"
        private const val TOKEN_NAVHUB = "navhub"
        private const val TOKEN_SETTINGS = "settings"
        private const val TOKEN_PLUGINHUB = "pluginhub"
        private const val PREFIX_SETTINGS = "settings:"
        private const val PREFIX_PLUGIN = "plugin:"
        private const val PREFIX_TOOL = "tool:"
        private const val PREFIX_TOOL_UNGATED = "tool!:"
        private const val PREFIX_APPMGR = "appmgr:"

        /** 恢复（fail-closed：未知 token 丢弃，不猜；空栈回 Dashboard）。 */
        fun restore(tokens: List<String>): AbyssBackStack {
            val screens = mutableListOf<Screen>()
            var pending: String? = null
            for (token in tokens) {
                when {
                    token == TOKEN_DASHBOARD -> screens += Screen.Dashboard
                    token == TOKEN_NAVHUB -> screens += Screen.NavHub
                    token == TOKEN_SETTINGS -> screens += Screen.Settings
                    token == TOKEN_PLUGINHUB -> screens += Screen.PluginHub
                    // FEAT-035：设置分区子页 —— 未知 sectionId 整 token 丢弃（fail-closed）
                    token.startsWith(PREFIX_SETTINGS) -> {
                        val id = token.removePrefix(PREFIX_SETTINGS)
                        if (SettingsSections.byId(id) != null) screens += Screen.SettingsSection(id)
                    }
                    token.startsWith(PREFIX_PLUGIN) -> {
                        val id = token.removePrefix(PREFIX_PLUGIN)
                        if (id.isNotBlank()) screens += Screen.PluginDetail(id)
                    }
                    // FEAT-039：受限模式进入的标记位随 token 恢复（先于普通前缀匹配）
                    token.startsWith(PREFIX_TOOL_UNGATED) -> {
                        val id = token.removePrefix(PREFIX_TOOL_UNGATED)
                        if (id.isNotBlank()) screens += Screen.Tool(id, ungated = true)
                    }
                    token.startsWith(PREFIX_TOOL) -> {
                        val id = token.removePrefix(PREFIX_TOOL)
                        if (id.isNotBlank()) screens += Screen.Tool(id)
                    }
                    token.startsWith(PREFIX_APPMGR) -> {
                        val pkg = token.removePrefix(PREFIX_APPMGR)
                        if (pkg.isNotBlank()) pending = pkg
                    }
                    // 未知 token：丢弃（fail-closed）
                }
            }
            if (screens.isEmpty()) screens += Screen.Dashboard
            return AbyssBackStack(screens).apply { pendingAppDetailPackage = pending }
        }
    }
}

// FEAT-034：底栏 3 tab → 4 tab，「插件」为独立入口（index 2，直达顶层
// 插件中心）；等宽槽位与液滴步长由 AbyssGlassBottomBar 按 items.size 参数化。
private val bottomItems = listOf(
    AbyssNavItem(AbyssIcons.icon("dashboard"), "仪表盘"),
    AbyssNavItem(AbyssIcons.icon("explore"), "功能"),
    AbyssNavItem(AbyssIcons.icon("extension"), "插件"),
    AbyssNavItem(AbyssIcons.icon("settings"), "设置"),
)

@Composable
fun AbyssRoot(
    shizukuStatus: ShizukuStatus,
    onRequestShizukuPermission: () -> Unit,
    onOpenShizuku: () -> Unit,
    onReopenOnboarding: () -> Unit,
    glassEnabled: Boolean = true,
    lensEnabled: Boolean = true,
    /** ARC-011 / FEAT-038/039：权限能力快照（仪表盘 / 功能页 / 门禁裁决共用）。 */
    privilegeSnapshot: PrivilegeSnapshot = PrivilegeSnapshot(),
    /** 「去授权」统一落点（能力 → 系统页 / 请求）。 */
    onOpenCapability: (Capability) -> Unit = {},
) {
    val registry = ServiceRegistry
    // v0.9.6：glassEnabled 保留参数位用于 API 能力降级；单次会话内 runCatching
    // 单项降级（blur/lens/renderEffect 各自守卫），不再由跨会话断路器控制。
    val backdrop: LayerBackdrop? = if (glassEnabled) rememberAbyssBackdrop() else null
    // 返回栈持久化（评审 #10）：旋转 / 进程重建后原位恢复；应用详情经
    // Provider 异步重挂（包名查不到则诚实留在列表页，绝不展示猜测数据）。
    val backStack = rememberSaveable(
        saver = listSaver<AbyssBackStack, String>(
            save = { it.serialize() },
            restore = { tokens -> AbyssBackStack.restore(tokens) },
        ),
    ) { AbyssBackStack(listOf(Screen.Dashboard)) }
    val settings = registry.settings

    // 恢复出的待重挂应用详情（一次性消费）
    // NB-15：key 不能挂 pendingAppDetailPackage —— effect 开头就把它置
    // null，期间任意一次重组（如 ShizukuMonitor 立即回调把状态从
    // NotRunning 翻成 Running —— 本应用核心场景必现）会让 key 变 null
    // → 正在挂起的 effect 被取消 → 进程死亡恢复的应用详情页静默丢失。
    // LaunchedEffect(Unit) 只跑一次，不受该 var 重组波动影响。
    LaunchedEffect(Unit) {
        val pkg = backStack.pendingAppDetailPackage ?: return@LaunchedEffect
        backStack.pendingAppDetailPackage = null
        val onAppManager = (backStack.current as? Screen.Tool)?.toolId == ToolCatalog.ID_APP_MANAGER
        if (!onAppManager) return@LaunchedEffect
        val app = registry.appInfoProvider.installedApps()
            .firstOrNull { it.packageName == pkg }
        if (app != null) backStack.push(Screen.AppManagerDetail(app))
    }

    // 插件本机状态版本号：安装 / 卸载 / 补丁应用后自增 —— 驱动插件中心
    // 「我的插件」分区、安装徽章与仪表盘统计重读磁盘。
    var pluginStateVersion by remember { mutableStateOf(0) }
    val bumpPluginState = { pluginStateVersion += 1 }
    val installedPluginIds = remember(pluginStateVersion) {
        registry.pluginInstaller.installed().map { it.id }.toSet()
    }
    val installedPluginCount = installedPluginIds.size

    BackHandler(enabled = backStack.canPop) { backStack.pop() }

    // 屏幕级状态保持（v0.8.5）：每个屏幕在 SaveableStateHolder 下组合 ——
    // push 详情页时旧屏的 rememberSaveable（列表滚动位置 / 入场已播标记）
    // 自动存入 holder；pop 回来时原位恢复。此前 AnimatedContent 直接换
    // 内容会销毁旧屏，返回后列表一律跳回顶部（用户明确反馈的痛点）。
    val stateHolder = rememberSaveableStateHolder()

    val bottomClearance = AbyssBottomBarHeight + 24.dp

    // 系统移除动画（无障碍）→ 屏幕转场直切；卡片入场 / 按压反馈由
    // Motion.kt 同款开关各自把关。
    val reducedMotion = rememberReducedMotion()

    CompositionLocalProvider(
        LocalGlassIntensity provides settings.glassIntensity,
        // 分级降级（v0.7.8）：NO_LENS 档全玻璃件跳过 AGSL lens，其余效果保留
        LocalGlassLensEnabled provides lensEnabled,
        // FEAT-042 精调三参：色散 / 边缘光泽 / 膜浓度（设置页实时可调，重启保持）
        LocalGlassChromatic provides settings.glassChromatic,
        // v0.11.17：边缘渐变光总开关 = 0 才是真的关 —— 整栏 top rim、液滴
        // 4d 流光与 Highlight 共用这一个系数（此前滑杆 0 仍见光带）。
        LocalGlassEdgeGlow provides if (settings.glassEdgeLightEnabled) {
            settings.glassEdgeGlow
        } else {
            0f
        },
        LocalGlassTintOpacity provides settings.glassTintOpacity,
        // v0.11.22：液态玻璃精调扩展（模糊 / 折射 / 液滴放大 / 色温）
        LocalGlassBlurScale provides settings.glassBlurScale,
        LocalGlassLensScale provides settings.glassLensScale,
        LocalGlassDropletMagnify provides settings.glassDropletMagnify,
        LocalGlassEdgeTint provides settings.glassEdgeTint,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            // 内容层 = 玻璃采样源：内容滚过底栏下方时被真实采样（采样源
            // 本体保留 —— 底栏折射需要它；页内玻璃卡不接 backdrop）。
            // （安全模式下无采样源 —— 修饰符链保持空操作，玻璃件全 Frosted）
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (backdrop != null) Modifier.abyssBackdropSource(backdrop) else Modifier),
            ) {
                // 屏幕转场（v0.7.6）：方向随返回栈语义 —— push 新页自右
                // 滑入（旧页视差左移让位），pop 反向，tab 平级淡切；
                // 系统移除动画时直切（无障碍，见 rememberReducedMotion）。
                AnimatedContent(
                    targetState = backStack.current,
                    transitionSpec = {
                        if (reducedMotion) {
                            EnterTransition.None togetherWith ExitTransition.None
                        } else {
                            when (backStack.lastAction) {
                                NavAction.PUSH ->
                                    (slideInHorizontally(tween(NAV_TRANSITION_MS)) { it / 4 } + fadeIn(tween(NAV_TRANSITION_MS))) togetherWith
                                        (slideOutHorizontally(tween(NAV_TRANSITION_MS)) { -it / 6 } + fadeOut(tween(NAV_TRANSITION_MS)))
                                NavAction.POP ->
                                    (slideInHorizontally(tween(NAV_TRANSITION_MS)) { -it / 6 } + fadeIn(tween(NAV_TRANSITION_MS))) togetherWith
                                        (slideOutHorizontally(tween(NAV_TRANSITION_MS)) { it / 4 } + fadeOut(tween(NAV_TRANSITION_MS)))
                                NavAction.TAB ->
                                    fadeIn(tween(NAV_TRANSITION_MS)) togetherWith fadeOut(tween(NAV_TRANSITION_MS / 2))
                            }
                        }
                    },
                    label = "abyss-screen",
                ) { screen ->
                    stateHolder.SaveableStateProvider(key = screen.stateKey()) {
                        when (screen) {
                            Screen.Dashboard -> DashboardScreen(
                                // 玻璃采样收敛（v0.8.0）：真实液态玻璃仅底栏一处 ——
                                // 页内玻璃卡全 Frosted（GPU 驱动崩溃排查中，页内玻璃
                                // 后续再设计；恢复 = 本参数传回 backdrop 即可）
                                backdrop = null,
                                pluginRepository = registry.pluginRepository,
                                updateManager = registry.updateManager,
                                onOpenTool = { backStack.push(Screen.Tool(it)) },
                                // FEAT-034 FR-010：仪表盘插件入口统一切到「插件」
                                // 顶层 tab（stack.size == 1），不再产生二级同名页。
                                onOpenPlugins = { backStack.selectTab(2) },
                                bottomClearance = bottomClearance,
                                installedPluginCount = installedPluginCount,
                                autoCheckUpdates = settings.checkOnLaunch,
                                shizukuUi = shizukuStatus.toShizukuUi(),
                                installPermGranted = registry.installPermGranted(),
                                snapshot = privilegeSnapshot,
                                onOpenCapability = onOpenCapability,
                            )

                            Screen.NavHub -> NavHubScreen(
                                bottomClearance = bottomClearance,
                                // FEAT-039 FR-006：路由裁决 —— 解锁直接进真实页；
                                // 锁定进 ToolScreen 门禁说明页（ungated=false）
                                onOpenTool = { backStack.push(Screen.Tool(it)) },
                                snapshot = privilegeSnapshot,
                            )

                            Screen.Settings -> SettingsScreen(
                                settings = registry.settings,
                                // FEAT-035：分区入口 → push 子页（栈深 2、底栏隐藏）
                                onOpenSection = { backStack.push(Screen.SettingsSection(it)) },
                                launcherIcons = registry.launcherIconGateway,
                                bottomClearance = bottomClearance,
                            )

                            is Screen.SettingsSection -> SettingsSectionScreen(
                                sectionId = screen.sectionId,
                                settings = registry.settings,
                                updateManager = registry.updateManager,
                                versionName = AppInfo.VERSION_NAME,
                                launcherIcons = registry.launcherIconGateway,
                                onClearPluginCache = { registry.pluginInstaller.clearCache() },
                                onRestartOnboarding = onReopenOnboarding,
                                onBack = { backStack.pop() },
                            )

                            // FEAT-034 FR-004：插件中心升为顶层 tab —— onBack = null
                            //（无返回箭头），标题与 tab 文案一致；详情页语义零变化。
                            Screen.PluginHub -> PluginHubScreen(
                                repository = registry.pluginRepository,
                                channelClient = registry.channelClient,
                                installer = registry.pluginInstaller,
                                onBack = null,
                                onOpenPlugin = { backStack.push(Screen.PluginDetail(it)) },
                                stateVersion = pluginStateVersion,
                                onPluginsChanged = bumpPluginState,
                                mirrorRouter = registry.mirrorRouter,
                                mirrorPreference = settings.downloadMirror,
                                onMirrorPreference = { settings.downloadMirror = it },
                                title = "插件",
                                // FEAT-037：深渊agent 置顶直达
                                agentRelease = registry.agentRelease,
                            )

                            is Screen.PluginDetail -> PluginDetailScreen(
                                pluginId = screen.pluginId,
                                repository = registry.pluginRepository,
                                channelClient = registry.channelClient,
                                installer = registry.pluginInstaller,
                                // 玻璃采样收敛（v0.8.0）：同 Dashboard —— 页内玻璃全 Frosted
                                backdrop = null,
                                onBack = { backStack.pop() },
                                onPluginsChanged = bumpPluginState,
                                // v0.11.22：安装后可直达内置守护页（深渊守护插件）
                                onEnterPlugin = if (screen.pluginId == "abyss-plugin-virus-guard") {
                                    { backStack.push(Screen.Tool(ToolCatalog.ID_ABYSS_GUARD)) }
                                } else {
                                    null
                                },
                            )

                            is Screen.AppManagerDetail -> AppDetailScreen(
                                app = screen.app,
                                provider = registry.appInfoProvider,
                                gateway = registry.shellGateway,
                                shizukuStatus = shizukuStatus,
                                onRequestShizukuPermission = onRequestShizukuPermission,
                                onOpenShizuku = onOpenShizuku,
                                onBack = { backStack.pop() },
                            )

                            is Screen.Tool -> {
                                // FEAT-039 FR-006 路由裁决 + NB-30 会话内粘性：
                                // 首次满足门槛即记账（markGatePassed），此后能力中途
                                // 丢失不把已进入的功能页换回门禁页（页内守卫横幅 /
                                // 网关二次校验兜底）；进程重建后标记丢失，以实时
                                // 快照重新裁决 —— 与旧「每次重组重判」的差别只在
                                // 会话内降级不丢页，未解锁用户仍一律进门禁页。
                                val gateTool = ToolCatalog.byId(screen.toolId)
                                val allowedNow = privilegeSnapshot.allows(gateTool?.access?.required ?: emptySet())
                                val gateKey = screen.stateKey()
                                if (!screen.ungated && gateTool != null && allowedNow) {
                                    backStack.markGatePassed(gateKey)
                                }
                                val gateOpen = screen.ungated || gateTool == null || allowedNow ||
                                    backStack.isGatePassed(gateKey)
                                if (gateTool != null && !gateOpen) {
                                    // v0.11.17：受限模式不能当「绕过 Shizuku 授权」的后门 ——
                                    // 只要求 SHIZUKU_SHELL 的模式一律不计入，否则「任一模式
                                    // 可用」会让整页可进，而页内每个动作仍被 Shizuku 拦住。
                                    val anyModeUsable = gateTool.access.modes
                                        .filterNot { Capability.SHIZUKU_SHELL in it.required }
                                        .any { privilegeSnapshot.allows(it.required) }
                                    ToolScreen(
                                        toolId = screen.toolId,
                                        onOpenPlugin = { pluginId ->
                                            if (pluginId.isBlank()) backStack.selectTab(2)
                                            else backStack.push(Screen.PluginDetail(pluginId))
                                        },
                                        onBack = { backStack.pop() },
                                        snapshot = privilegeSnapshot,
                                        onOpenCapability = onOpenCapability,
                                        installedPluginIds = installedPluginIds,
                                        onEnterUngated = if (anyModeUsable) {
                                            { backStack.replace(Screen.Tool(screen.toolId, ungated = true)) }
                                        } else {
                                            null
                                        },
                                    )
                                } else when (screen.toolId) {
                                // ── 伪装四件套（v0.3 内置化：真实功能页）──────────
                                ToolCatalog.ID_BATTERY_DISGUISE -> BatterySpoofScreen(
                                    shizukuStatus = shizukuStatus,
                                    gateway = registry.shellGateway,
                                    settings = registry.disguiseSettings,
                                    onRequestShizukuPermission = onRequestShizukuPermission,
                                    onOpenShizuku = onOpenShizuku,
                                    onBack = { backStack.pop() },
                                    privilegeSnapshot = privilegeSnapshot,
                                    onOpenCapability = onOpenCapability,
                                )

                                ToolCatalog.ID_MODEL_DISGUISE -> ModelSpoofScreen(
                                    shizukuStatus = shizukuStatus,
                                    gateway = registry.shellGateway,
                                    settings = registry.disguiseSettings,
                                    onRequestShizukuPermission = onRequestShizukuPermission,
                                    onOpenShizuku = onOpenShizuku,
                                    onBack = { backStack.pop() },
                                    privilegeSnapshot = privilegeSnapshot,
                                    onOpenCapability = onOpenCapability,
                                )

                                ToolCatalog.ID_SIGNAL_DISGUISE -> SignalSpoofScreen(
                                    shizukuStatus = shizukuStatus,
                                    gateway = registry.shellGateway,
                                    settings = registry.disguiseSettings,
                                    onRequestShizukuPermission = onRequestShizukuPermission,
                                    onOpenShizuku = onOpenShizuku,
                                    onBack = { backStack.pop() },
                                    privilegeSnapshot = privilegeSnapshot,
                                    onOpenCapability = onOpenCapability,
                                )

                                ToolCatalog.ID_LOCATION_DISGUISE -> LocationSpoofScreen(
                                    shizukuStatus = shizukuStatus,
                                    gateway = registry.shellGateway,
                                    settings = registry.disguiseSettings,
                                    onRequestShizukuPermission = onRequestShizukuPermission,
                                    onOpenShizuku = onOpenShizuku,
                                    onBack = { backStack.pop() },
                                    privilegeSnapshot = privilegeSnapshot,
                                    onOpenCapability = onOpenCapability,
                                )

                                // ── v0.4：七个内置工具落地真实功能页 ──────────────────
                                ToolCatalog.ID_APP_MANAGER -> AppManagerScreen(
                                    provider = registry.appInfoProvider,
                                    gateway = registry.shellGateway,
                                    shizukuStatus = shizukuStatus,
                                    onRequestShizukuPermission = onRequestShizukuPermission,
                                    onOpenShizuku = onOpenShizuku,
                                    onBack = { backStack.pop() },
                                    onOpenApp = { backStack.push(Screen.AppManagerDetail(it)) },
                                )

                                ToolCatalog.ID_SHIZUKU_KIT -> ShizukuKitScreen(
                                    gateway = registry.shellGateway,
                                    shizukuStatus = shizukuStatus,
                                    onRequestShizukuPermission = onRequestShizukuPermission,
                                    onOpenShizuku = onOpenShizuku,
                                    onBack = { backStack.pop() },
                                )

                                ToolCatalog.ID_QR_CRAFT -> QrCraftScreen(
                                    onBack = { backStack.pop() },
                                )

                                ToolCatalog.ID_TASK_BLUEPRINT -> BlueprintScreen(
                                    gateway = registry.shellGateway,
                                    shizukuStatus = shizukuStatus,
                                    onRequestShizukuPermission = onRequestShizukuPermission,
                                    onOpenShizuku = onOpenShizuku,
                                    onBack = { backStack.pop() },
                                )

                                ToolCatalog.ID_AUTOMATION -> BlueprintScreen(
                                    gateway = registry.shellGateway,
                                    shizukuStatus = shizukuStatus,
                                    onRequestShizukuPermission = onRequestShizukuPermission,
                                    onOpenShizuku = onOpenShizuku,
                                    onBack = { backStack.pop() },
                                    initialTab = BlueprintTab.AUTOMATION,
                                )

                                ToolCatalog.ID_DYNAMIC_ISLAND -> IslandScreen(
                                    onBack = { backStack.pop() },
                                )

                                ToolCatalog.ID_LIVE_WALLPAPER -> WallpaperScreen(
                                    onBack = { backStack.pop() },
                                )

                                // ── v0.8.0：六插件内置化 + 新能力落地真实功能页 ──────
                                ToolCatalog.ID_TERMINAL -> TerminalScreen(
                                    shizukuStatus = shizukuStatus,
                                    gateway = registry.shellGateway,
                                    onRequestShizukuPermission = onRequestShizukuPermission,
                                    onOpenShizuku = onOpenShizuku,
                                    onBack = { backStack.pop() },
                                )

                                ToolCatalog.ID_SCRIPT_LAB -> ScriptLabScreen(
                                    shizukuStatus = shizukuStatus,
                                    gateway = registry.shellGateway,
                                    onRequestShizukuPermission = onRequestShizukuPermission,
                                    onOpenShizuku = onOpenShizuku,
                                    onBack = { backStack.pop() },
                                )

                                ToolCatalog.ID_SANDBOX_SPACE, ToolCatalog.ID_DUAL_OPEN -> SandboxScreen(
                                    shizukuStatus = shizukuStatus,
                                    gateway = registry.shellGateway,
                                    onRequestShizukuPermission = onRequestShizukuPermission,
                                    onOpenShizuku = onOpenShizuku,
                                    onBack = { backStack.pop() },
                                )

                                ToolCatalog.ID_MEDIA_LAB -> MediaLabScreen(
                                    onBack = { backStack.pop() },
                                )

                                ToolCatalog.ID_NET_AUDIT -> NetAuditScreen(
                                    shizukuStatus = shizukuStatus,
                                    gateway = registry.shellGateway,
                                    onBack = { backStack.pop() },
                                )

                                ToolCatalog.ID_BACKUP -> BackupScreen(
                                    onBack = { backStack.pop() },
                                )

                                ToolCatalog.ID_SYS_CONTROL -> SysControlScreen(
                                    shizukuStatus = shizukuStatus,
                                    gateway = registry.shellGateway,
                                    onRequestShizukuPermission = onRequestShizukuPermission,
                                    onOpenShizuku = onOpenShizuku,
                                    onBack = { backStack.pop() },
                                )

                                ToolCatalog.ID_WIDGET_STUDIO -> WidgetStudioScreen(
                                    onOpenTool = { backStack.push(Screen.Tool(it)) },
                                    onBack = { backStack.pop() },
                                )

                                // ── N-PRV-001（v0.10.10）：隐私守卫占位转正 ──
                                ToolCatalog.ID_PRIVACY_GUARD -> PrivacyGuardScreen(
                                    gateway = registry.shellGateway,
                                    shizukuStatus = shizukuStatus,
                                    onRequestShizukuPermission = onRequestShizukuPermission,
                                    onOpenShizuku = onOpenShizuku,
                                    onBack = { backStack.pop() },
                                    secureScreen = settings.secureScreen,
                                    onSecureScreenChange = { settings.secureScreen = it },
                                    privilegeSnapshot = privilegeSnapshot,
                                    onOpenCapability = onOpenCapability,
                                )

                                // ── N-BAT-001（v0.10.11）：电池与性能占位转正 ──
                                ToolCatalog.ID_BATTERY_DOCTOR -> BatteryDoctorScreen(
                                    gateway = registry.shellGateway,
                                    shizukuStatus = shizukuStatus,
                                    onRequestShizukuPermission = onRequestShizukuPermission,
                                    onOpenShizuku = onOpenShizuku,
                                    onBack = { backStack.pop() },
                                    privilegeSnapshot = privilegeSnapshot,
                                    onOpenCapability = onOpenCapability,
                                )

                                // ── N-DO-001（v0.10.19）：设备管理器能力面板 ──
                                ToolCatalog.ID_DEVICE_ADMIN -> DeviceAdminScreen(
                                    gateway = registry.devicePolicyGateway,
                                    snapshot = privilegeSnapshot,
                                    onOpenCapability = onOpenCapability,
                                    onBack = { backStack.pop() },
                                )

                                // ── 深渊护盾（病毒拦截 / 锁机自救：音量键触发 + 应急处置）──
                                ToolCatalog.ID_ABYSS_GUARD -> GuardScreen(
                                    gateway = registry.shellGateway,
                                    shizukuStatus = shizukuStatus,
                                    settings = registry.guardSettings,
                                    onRequestShizukuPermission = onRequestShizukuPermission,
                                    onOpenShizuku = onOpenShizuku,
                                    onBack = { backStack.pop() },
                                )

                                // v0.11.22：病毒拦截插件（已更名「深渊守护」）安装后
                                // 直接进入内置守护页；未安装则保留插件承载说明页。
                                ToolCatalog.ID_VIRUS_GUARD -> {
                                    if ("abyss-plugin-virus-guard" in installedPluginIds) {
                                        GuardScreen(
                                            gateway = registry.shellGateway,
                                            shizukuStatus = shizukuStatus,
                                            settings = registry.guardSettings,
                                            onRequestShizukuPermission = onRequestShizukuPermission,
                                            onOpenShizuku = onOpenShizuku,
                                            onBack = { backStack.pop() },
                                        )
                                    } else {
                                        ToolScreen(
                                            toolId = screen.toolId,
                                            onOpenPlugin = { pluginId ->
                                                backStack.push(Screen.PluginDetail(pluginId))
                                            },
                                            onBack = { backStack.pop() },
                                            installedPluginIds = installedPluginIds,
                                        )
                                    }
                                }

                                // ── SHL-008（v0.11.14）：Provider 能力探测（只读诊断）──
                                ToolCatalog.ID_PROVIDER_PROBE -> ProviderProbeScreen(
                                    shizukuStatus = shizukuStatus,
                                    onBack = { backStack.pop() },
                                )

                                // ── 其余工具：通用占位页（内置卡 / 插件卡 / 路线图卡）──
                                    else -> ToolScreen(
                                        toolId = screen.toolId,
                                        onOpenPlugin = { pluginId ->
                                            if (pluginId.isBlank()) {
                                                // FEAT-034 AC-007：全 app 只有一个插件中心
                                                // 深度 —— 统一落顶层「插件」tab，不再 push
                                                // 二级插件中心页。
                                                backStack.selectTab(2)
                                            } else {
                                                backStack.push(Screen.PluginDetail(pluginId))
                                            }
                                        },
                                        onBack = { backStack.pop() },
                                        installedPluginIds = installedPluginIds,
                                        onEnterPlugin = if (screen.toolId == ToolCatalog.ID_VIRUS_GUARD) {
                                            { backStack.push(Screen.Tool(ToolCatalog.ID_ABYSS_GUARD)) }
                                        } else {
                                            null
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 液态玻璃底栏（悬浮于内容之上，真实折射背后内容）
            if (backStack.showBottomBar) {
                AbyssGlassBottomBar(
                    backdrop = backdrop,
                    items = bottomItems,
                    selectedIndex = backStack.tabIndex,
                    onSelect = { backStack.selectTab(it) },
                    // FEAT-033：滑动指示器双样式（FROSTED 默认 / CLEAR 清透玻璃）；
                    // 档位只换 droplet 绘制参数，不进 motion 的 remember key。
                    indicatorStyle = settings.navIndicatorStyle,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }
    }
}

/** core:shell 状态 → 仪表盘徽章语义。 */
private fun ShizukuStatus.toShizukuUi(): ShizukuUi = when (val s = this) {
    ShizukuStatus.NotRunning -> ShizukuUi.NotRunning
    is ShizukuStatus.Running ->
        if (s.authorized) ShizukuUi.Authorized else ShizukuUi.RunningUnauthorized
}
