package com.abyss.tools.feature.settings

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.abyss.tools.core.common.AppInfo
import com.abyss.tools.core.common.CrashGuard
import com.abyss.tools.core.common.AbyssChannels
import com.abyss.tools.core.common.AbyssEdgeTint
import com.abyss.tools.core.common.AbyssIndicatorStyle
import com.abyss.tools.core.common.LauncherIcon
import com.abyss.tools.core.common.LauncherIconGateway
import com.abyss.tools.core.common.IconDisguisePolicy
import com.abyss.tools.core.common.UiState
import com.abyss.tools.core.common.toUiState
import com.abyss.tools.core.designsystem.component.AbyssIcons
import com.abyss.tools.core.designsystem.component.ChipTone
import com.abyss.tools.core.designsystem.component.InfoRow
import com.abyss.tools.core.designsystem.component.ListRowCard
import com.abyss.tools.core.designsystem.component.LoadingState
import com.abyss.tools.core.designsystem.component.SectionHeader
import com.abyss.tools.core.designsystem.component.StatusChip
import com.abyss.tools.core.designsystem.component.entranceStagger
import com.abyss.tools.core.designsystem.glass.AbyssGlassSurface
import com.abyss.tools.core.designsystem.glass.LocalGlassIntensity
import com.abyss.tools.core.update.ChangelogManifest
import com.abyss.tools.core.update.InstallExpectation
import com.abyss.tools.core.update.UpdateCheckResult
import com.abyss.tools.core.update.UpdateManager
import com.abyss.tools.core.update.VersionManifest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.abyss.tools.core.update.PatchInfo
import com.abyss.tools.core.update.UpdateFailureClassifier
import java.io.File
import androidx.compose.ui.platform.LocalContext
import kotlin.math.roundToInt

/**
 * 设置仓储（SharedPreferences + Compose 状态直读直写）。
 * 手动 DI：app 壳构造单例注入，不引 Hilt —— 框架期保持零代码生成依赖。
 */
class SettingsRepository(context: Context) {

    private val prefs = context.getSharedPreferences("abyss_settings", Context.MODE_PRIVATE)

    private var _glassIntensity by androidx.compose.runtime.mutableFloatStateOf(
        prefs.getFloat(KEY_GLASS_INTENSITY, 1f)
    )

    /** 液态玻璃强度（0.4 弱 ~ 1.6 强）：实时驱动 blur / lens 参数。 */
    var glassIntensity: Float
        get() = _glassIntensity
        set(value) {
            _glassIntensity = value.coerceIn(0.4f, 1.6f)
            prefs.edit().putFloat(KEY_GLASS_INTENSITY, _glassIntensity).apply()
        }

    // ── FEAT-042 精调三参：色散 / 边缘光泽 / 膜浓度 ────────────────────

    private var _glassChromatic by androidx.compose.runtime.mutableStateOf(
        prefs.getBoolean(KEY_GLASS_CHROMATIC, true)
    )

    /** 折射色散总开关：与件级 AbyssGlassStyle.chromaticAberration 取与。 */
    var glassChromatic: Boolean
        get() = _glassChromatic
        set(value) {
            _glassChromatic = value
            prefs.edit().putBoolean(KEY_GLASS_CHROMATIC, value).apply()
        }

    private var _glassEdgeGlow by androidx.compose.runtime.mutableFloatStateOf(
        prefs.getFloat(KEY_GLASS_EDGE_GLOW, 1f)
    )

    /** 边缘光泽系数（0 无光泽 ~ 1 默认）：乘进 Highlight alpha。 */
    var glassEdgeGlow: Float
        get() = _glassEdgeGlow
        set(value) {
            _glassEdgeGlow = value.coerceIn(0f, 1f)
            prefs.edit().putFloat(KEY_GLASS_EDGE_GLOW, _glassEdgeGlow).apply()
        }

    private var _glassEdgeLightEnabled by mutableStateOf(
        prefs.getBoolean(KEY_GLASS_EDGE_LIGHT_ENABLED, true)
    )

    /**
     * 边缘渐变光总开关（v0.11.12）：关闭后整条边缘光链下线 —— 栏顶 1px
     * 三段式 rim、液滴 4d 流光、Highlight 描边同受一个闸门（经
     * LocalGlassEdgeGlow = 0 下发），不再出现「滑杆归零光带还亮」。
     */
    var glassEdgeLightEnabled: Boolean
        get() = _glassEdgeLightEnabled
        set(value) {
            _glassEdgeLightEnabled = value
            prefs.edit().putBoolean(KEY_GLASS_EDGE_LIGHT_ENABLED, value).apply()
        }

    private var _glassTintOpacity by androidx.compose.runtime.mutableFloatStateOf(
        prefs.getFloat(KEY_GLASS_TINT_OPACITY, 1f)
    )

    /** 玻璃膜浓度（0.1 极透 ~ 1 默认）：缩放整栏渐变 tint alpha。 */
    var glassTintOpacity: Float
        get() = _glassTintOpacity
        set(value) {
            _glassTintOpacity = value.coerceIn(0.1f, 1f)
            prefs.edit().putFloat(KEY_GLASS_TINT_OPACITY, _glassTintOpacity).apply()
        }

    // ── v0.11.22 液态玻璃精调扩展：模糊 / 折射 / 色温 / 液滴放大 ────────

    private var _glassBlurScale by androidx.compose.runtime.mutableFloatStateOf(
        prefs.getFloat(KEY_GLASS_BLUR_SCALE, 1f)
    )

    /** 模糊强度系数（0.4 弱 ~ 1.6 强）：乘进 blur 半径。 */
    var glassBlurScale: Float
        get() = _glassBlurScale
        set(value) {
            _glassBlurScale = value.coerceIn(0.4f, 1.6f)
            prefs.edit().putFloat(KEY_GLASS_BLUR_SCALE, _glassBlurScale).apply()
        }

    private var _glassLensScale by androidx.compose.runtime.mutableFloatStateOf(
        prefs.getFloat(KEY_GLASS_LENS_SCALE, 1f)
    )

    /** 折射强度系数（0.4 弱 ~ 1.6 强）：乘进 lens 高度与位移。 */
    var glassLensScale: Float
        get() = _glassLensScale
        set(value) {
            _glassLensScale = value.coerceIn(0.4f, 1.6f)
            prefs.edit().putFloat(KEY_GLASS_LENS_SCALE, _glassLensScale).apply()
        }

    private var _glassDropletMagnify by mutableStateOf(
        prefs.getBoolean(KEY_GLASS_DROPLET_MAGNIFY, true)
    )

    /** 液滴放大图标开关：关闭后液滴只保留玻璃透镜与选中色薄膜。 */
    var glassDropletMagnify: Boolean
        get() = _glassDropletMagnify
        set(value) {
            _glassDropletMagnify = value
            prefs.edit().putBoolean(KEY_GLASS_DROPLET_MAGNIFY, value).apply()
        }

    private var _glassEdgeTint by mutableStateOf(
        com.abyss.tools.core.common.AbyssEdgeTint.from(
            prefs.getString(KEY_GLASS_EDGE_TINT, null),
        )
    )

    /** 边缘光色温档位（冷白 / 暖金 / 极光）。 */
    var glassEdgeTint: com.abyss.tools.core.common.AbyssEdgeTint
        get() = _glassEdgeTint
        set(value) {
            _glassEdgeTint = value
            prefs.edit().putString(KEY_GLASS_EDGE_TINT, value.storageValue).apply()
        }

    /** 恢复液态玻璃全部精调项的默认值（不含指示器样式）。 */
    fun resetGlassSettings() {
        glassIntensity = 1f
        glassChromatic = true
        glassEdgeLightEnabled = true
        glassEdgeGlow = 1f
        glassTintOpacity = 1f
        glassBlurScale = 1f
        glassLensScale = 1f
        glassDropletMagnify = true
        glassEdgeTint = com.abyss.tools.core.common.AbyssEdgeTint.DEFAULT
    }

    private var _checkOnLaunch by mutableStateOf(prefs.getBoolean(KEY_CHECK_ON_LAUNCH, false))

    /** 启动时自动检查补丁更新。 */
    var checkOnLaunch: Boolean
        get() = _checkOnLaunch
        set(value) {
            _checkOnLaunch = value
            prefs.edit().putBoolean(KEY_CHECK_ON_LAUNCH, value).apply()
        }

    private var _lastCheckSummary by mutableStateOf(prefs.getString(KEY_LAST_CHECK, null) ?: "尚未检查")

    /** 上次检查结果摘要（人话）。 */
    var lastCheckSummary: String
        get() = _lastCheckSummary
        set(value) {
            _lastCheckSummary = value
            prefs.edit().putString(KEY_LAST_CHECK, value).apply()
        }

    private var _lastCheckAt by mutableStateOf(prefs.getLong(KEY_LAST_CHECK_AT, 0L))

    var lastCheckAt: Long
        get() = _lastCheckAt
        set(value) {
            _lastCheckAt = value
            prefs.edit().putLong(KEY_LAST_CHECK_AT, value).apply()
        }

    private var _onboardingCompleted by mutableStateOf(prefs.getBoolean(KEY_ONBOARDING_DONE, false))

    /** 首启新手引导（权限一站式）是否已完成 —— 未完成不进主界面。 */
    var onboardingCompleted: Boolean
        get() = _onboardingCompleted
        set(value) {
            _onboardingCompleted = value
            prefs.edit().putBoolean(KEY_ONBOARDING_DONE, value).apply()
        }

    private var _downloadMirror by mutableStateOf(
        prefs.getString(KEY_DOWNLOAD_MIRROR, com.abyss.tools.core.common.MIRROR_AUTO)
            ?: com.abyss.tools.core.common.MIRROR_AUTO,
    )

    private var _dynamicColor by mutableStateOf(prefs.getBoolean(KEY_DYNAMIC_COLOR, false))

    private var _secureScreen by mutableStateOf(prefs.getBoolean(KEY_SECURE_SCREEN, false))

    /**
     * 防截屏 FLAG_SECURE（N-PRV-001 FR-001）：作用于本 App 窗口，
     * 状态持久化；MainActivity 按此值重算窗口 flag（开关即时生效）。
     */
    var secureScreen: Boolean
        get() = _secureScreen
        set(value) {
            _secureScreen = value
            prefs.edit().putBoolean(KEY_SECURE_SCREEN, value).apply()
        }

    /**
     * 跟随壁纸动态取色（v0.8.0，Material You）：Android 12+ 生效 ——
     * 整套 M3 色板从壁纸种子色派生；老系统 / 关闭时回落深渊默认色板。
     * 学习 Google 的个性化色彩语言，装饰层 fail-open（能力缺失不闪退）。
     */
    var dynamicColor: Boolean
        get() = _dynamicColor
        set(value) {
            _dynamicColor = value
            prefs.edit().putBoolean(KEY_DYNAMIC_COLOR, value).apply()
        }

    /**
     * 下载镜像偏好（v0.7.0）：镜像 id 或 "auto"（延迟择优）。
     * 插件中心与更新通道共用；MirrorRouter 实时读取。
     */
    var downloadMirror: String
        get() = _downloadMirror
        set(value) {
            _downloadMirror = value
            prefs.edit().putString(KEY_DOWNLOAD_MIRROR, value).apply()
        }

    private var _navIndicatorStyle by mutableStateOf(
        com.abyss.tools.core.common.AbyssIndicatorStyle.from(
            prefs.getString(KEY_NAV_INDICATOR_STYLE, null),
        ),
    )

    /**
     * 底栏滑动指示器渲染档位（FEAT-033）：只存字符串 "frosted"/"clear"
     * （不存 ordinal / 类名）；读取端 fail-closed —— 任何非两值字符串
     * （含空串 / 旧版残留 / 被篡改）经 AbyssIndicatorStyle.from 回退
     * FROSTED，不抛、不写回覆盖用户原值（下次读仍回退）。
     */
    var navIndicatorStyle: com.abyss.tools.core.common.AbyssIndicatorStyle
        get() = _navIndicatorStyle
        set(value) {
            _navIndicatorStyle = value
            prefs.edit().putString(KEY_NAV_INDICATOR_STYLE, value.storageValue).apply()
        }

    private var _launcherIcon by mutableStateOf(
        com.abyss.tools.core.common.LauncherIcon.from(prefs.getString(KEY_LAUNCHER_ICON, null)),
    )

    /**
     * 桌面图标档位（FEAT-036）：只存字符串
     * "girl"/"boy"/"cyan"/"red"/"blue"；fail-closed 回退默认档。显示缓存 ——
     * 真值以 LauncherIconGateway 的组件启停态为准（apply 成功后才写回）。
     */
    var launcherIcon: com.abyss.tools.core.common.LauncherIcon
        get() = _launcherIcon
        set(value) {
            _launcherIcon = value
            prefs.edit().putString(KEY_LAUNCHER_ICON, value.storageValue).apply()
        }

    // ── N-ICON-001（v0.10.23）：场景化图标自动切换策略（medium 模式）──

    private var _iconAutoSwitchEnabled by mutableStateOf(
        prefs.getBoolean(KEY_ICON_AUTO_SWITCH_ENABLED, false),
    )

    /** 自动切换总开关（关闭时策略空转，引擎不动作）。 */
    var iconAutoSwitchEnabled: Boolean
        get() = _iconAutoSwitchEnabled
        set(value) {
            _iconAutoSwitchEnabled = value
            prefs.edit().putBoolean(KEY_ICON_AUTO_SWITCH_ENABLED, value).apply()
        }

    private var _iconAutoSwitchPackages by mutableStateOf(
        IconDisguisePolicy.parsePackages(prefs.getString(KEY_ICON_AUTO_SWITCH_PACKAGES, null)),
    )

    /** 触发包名集合（只存排序后的逗号串，解析 fail-closed）。 */
    var iconAutoSwitchPackages: Set<String>
        get() = _iconAutoSwitchPackages
        set(value) {
            _iconAutoSwitchPackages = value
            prefs.edit().putString(KEY_ICON_AUTO_SWITCH_PACKAGES, value.sorted().joinToString(",")).apply()
        }

    private var _iconAutoSwitchTarget by mutableStateOf(
        com.abyss.tools.core.common.LauncherIcon.from(prefs.getString(KEY_ICON_AUTO_SWITCH_TARGET, null)),
    )

    /** 触发时切换到的目标图标档。 */
    var iconAutoSwitchTarget: com.abyss.tools.core.common.LauncherIcon
        get() = _iconAutoSwitchTarget
        set(value) {
            _iconAutoSwitchTarget = value
            prefs.edit().putString(KEY_ICON_AUTO_SWITCH_TARGET, value.storageValue).apply()
        }

    /** 快照装配（IconAutoSwitch 消费；解析侧一律 fail-closed）。 */
    fun iconAutoSwitchPolicy(): IconDisguisePolicy = IconDisguisePolicy(
        enabled = iconAutoSwitchEnabled,
        triggerPackages = iconAutoSwitchPackages,
        targetIcon = iconAutoSwitchTarget,
    )

    private companion object {
        const val KEY_GLASS_INTENSITY = "glass_intensity"
        const val KEY_GLASS_CHROMATIC = "glass_chromatic"
        const val KEY_GLASS_EDGE_GLOW = "glass_edge_glow"
        const val KEY_GLASS_EDGE_LIGHT_ENABLED = "glass_edge_light_enabled"
        const val KEY_GLASS_TINT_OPACITY = "glass_tint_opacity"
        const val KEY_GLASS_BLUR_SCALE = "glass_blur_scale"
        const val KEY_GLASS_LENS_SCALE = "glass_lens_scale"
        const val KEY_GLASS_DROPLET_MAGNIFY = "glass_droplet_magnify"
        const val KEY_GLASS_EDGE_TINT = "glass_edge_tint"
        const val KEY_CHECK_ON_LAUNCH = "check_updates_on_launch"
        const val KEY_LAST_CHECK = "last_check_summary"
        const val KEY_LAST_CHECK_AT = "last_check_at"
        const val KEY_ONBOARDING_DONE = "onboarding_completed"
        const val KEY_DOWNLOAD_MIRROR = "download_mirror"
        const val KEY_DYNAMIC_COLOR = "dynamic_color"
        const val KEY_SECURE_SCREEN = "secure_screen"
        const val KEY_NAV_INDICATOR_STYLE = "nav_indicator_style"
        const val KEY_LAUNCHER_ICON = "launcher_icon"
        const val KEY_ICON_AUTO_SWITCH_ENABLED = "icon_auto_switch_enabled"
        const val KEY_ICON_AUTO_SWITCH_PACKAGES = "icon_auto_switch_packages"
        const val KEY_ICON_AUTO_SWITCH_TARGET = "icon_auto_switch_target"
    }
}

private sealed interface CheckUi {
    data object Idle : CheckUi
    data object Checking : CheckUi
    data object UpToDate : CheckUi
    data class Available(
        val manifest: VersionManifest,
        val patchApplicable: Boolean,
        /** BUG-P1（补丁更新排查报告 §三）：可用补丁不再在映射时丢弃。 */
        val patch: PatchInfo? = null,
    ) : CheckUi
    data class Failed(val message: String) : CheckUi
}

/** 自更新整包下载安装阶段。 */
private enum class SelfUpdatePhase { IDLE, DOWNLOADING, INSTALLING, DONE, FAILED }

/**
 * 设置分区注册表（FEAT-035，设计语言参考 Ultra-Guru/Android-Guru-Agent
 * 设置中心 —— 用户自有项目授权借鉴；实现贴合深渊工具手动 DI 轻壳）。
 *
 * sectionId 是返回栈序列化 token 的一部分（`settings:<sectionId>`），
 * 未知 id 在 AbyssRoot restore 处 fail-closed 丢弃。
 */
object SettingsSections {
    const val PERMISSION = "permission"
    const val APPEARANCE = "appearance"
    const val UPDATE = "update"
    const val ABOUT = "about"

    data class Entry(
        val id: String,
        val iconKey: String,
        val title: String,
    )

    // UI-001：Entry.summary 装饰字段删除 —— 分区入口卡只留图标 + 标题。
    val ALL: List<Entry> = listOf(
        Entry(PERMISSION, "security", "权限"),
        Entry(APPEARANCE, "wallpaper", "界面"),
        Entry(UPDATE, "update", "更新"),
        Entry(ABOUT, "info", "关于"),
    )

    fun byId(id: String): Entry? = ALL.firstOrNull { it.id == id }
}

@Composable
fun SettingsScreen(
    settings: SettingsRepository,
    onOpenSection: (String) -> Unit,
    launcherIcons: LauncherIconGateway,
    bottomClearance: Dp,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Column(Modifier.statusBarsPadding().padding(horizontal = 20.dp)) {
                Spacer(Modifier.size(10.dp))
                Text(
                    text = "设置",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.size(10.dp))
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 20.dp,
                    end = 20.dp,
                    bottom = bottomClearance,
                ),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // 分区入口卡（FEAT-035）：错峰 Box 只包卡片（标题在页头，
                // 不与卡片同框 —— v0.9.x「文字重叠」病灶防线）。
                items(
                    count = SettingsSections.ALL.size,
                    key = { index -> "section-${SettingsSections.ALL[index].id}" },
                ) { index ->
                    val entry = SettingsSections.ALL[index]
                    Box(Modifier.fillMaxWidth().entranceStagger(index)) {
                        ListRowCard(
                            icon = AbyssIcons.icon(entry.iconKey),
                            title = entry.title,
                            onClick = { onOpenSection(entry.id) },
                        )
                    }
                }
            }
        }

        // 沉在悬浮玻璃底栏上方（bottomClearance 与列表底部预留同一基准），
        // 瞬时确认不遮挡列表关键内容。
        SnackbarHost(
            hostState = remember { SnackbarHostState() },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 16.dp, end = 16.dp, bottom = bottomClearance),
        )
    }
}

/** 设置分区子页公共页头（与 NavHub DetailHeader 同构；settings 模块独立持有）。 */
@Composable
private fun SettingsDetailHeader(title: String, onBack: () -> Unit) {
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
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

/**
 * 设置分区子页（FEAT-035 FR-003）：能力零删减重组 —— 全部既有设置项
 * 语义与行为逐字不变（FR-005 零回归底线）；未知 sectionId 诚实报错
 * （fail-closed，不猜）。
 */
@Composable
fun SettingsSectionScreen(
    sectionId: String,
    settings: SettingsRepository,
    updateManager: UpdateManager,
    versionName: String,
    launcherIcons: LauncherIconGateway,
    onClearPluginCache: () -> Unit,
    onRestartOnboarding: (() -> Unit)?,
    onBack: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        SettingsDetailHeader(
            title = SettingsSections.byId(sectionId)?.title ?: "设置",
            onBack = onBack,
        )
        when (sectionId) {
            SettingsSections.PERMISSION -> PermissionSectionPage(
                settings = settings,
                onRestartOnboarding = onRestartOnboarding,
            )
            SettingsSections.APPEARANCE -> AppearanceSectionPage(
                settings = settings,
                launcherIcons = launcherIcons,
            )
            SettingsSections.UPDATE -> UpdateSectionPage(
                settings = settings,
                updateManager = updateManager,
                versionName = versionName,
                onClearPluginCache = onClearPluginCache,
            )
            SettingsSections.ABOUT -> AboutSectionPage(
                versionName = versionName,
            )
            else -> Column(Modifier.padding(20.dp)) {
                Text(
                    text = "未知设置分区：$sectionId",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun PermissionSectionPage(
    settings: SettingsRepository,
    onRestartOnboarding: (() -> Unit)?,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionHeader(title = "权限与引导")
        // N-PRV-001：防截屏开关（零授权；隐私守卫页同款状态源）
        Box(Modifier.fillMaxWidth().entranceStagger(0)) {
            SecureScreenCard(settings)
        }
        if (onRestartOnboarding != null) {
            Box(Modifier.fillMaxWidth().entranceStagger(1)) {
                OnboardingSectionCard(onRestart = onRestartOnboarding)
            }
        }
    }
}

@Composable
private fun SecureScreenCard(settings: SettingsRepository) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "防截屏（FLAG_SECURE）",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "系统截图 / 录屏 / 最近任务缩略图无法捕获本 App 内容",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = settings.secureScreen,
                onCheckedChange = { settings.secureScreen = it },
            )
        }
    }
}

@Composable
private fun AppearanceSectionPage(
    settings: SettingsRepository,
    launcherIcons: LauncherIconGateway,
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    Box(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionHeader(title = "外观")
            Box(Modifier.fillMaxWidth().entranceStagger(0)) {
                GlassIntensityCard(settings)
            }
            // FEAT-036：应用图标三选一（碧眼/绯眼/隐眼）
            Box(Modifier.fillMaxWidth().entranceStagger(1)) {
                LauncherIconCard(
                    settings = settings,
                    launcherIcons = launcherIcons,
                    onFeedback = { message ->
                        scope.launch { snackbarHostState.showSnackbar(message) }
                    },
                )
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
private fun UpdateSectionPage(
    settings: SettingsRepository,
    updateManager: UpdateManager,
    versionName: String,
    onClearPluginCache: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var checkUi by remember { mutableStateOf<CheckUi>(CheckUi.Idle) }

    // ── 更新日志查看 ─────────────────────────────────────────────────
    var showChangelog by remember { mutableStateOf(false) }
    var changelogState by remember { mutableStateOf<UiState<ChangelogManifest>>(UiState.Loading) }
    val openChangelog: () -> Unit = {
        showChangelog = true
        scope.launch {
            changelogState = updateManager.fetchChangelog().toUiState()
        }
    }

    // ── 自更新整包流水线 ─────────────────────────────────────────────
    var selfPhase by remember { mutableStateOf(SelfUpdatePhase.IDLE) }
    var selfProgress by remember { mutableFloatStateOf(-1f) }
    var selfFailure by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current

    val downloadAndInstall: () -> Unit = {
        val state = checkUi as? CheckUi.Available
        val download = state?.manifest?.download
        val patch = state?.patch?.takeIf { it.baseSha256 != null }
        val busy = selfPhase == SelfUpdatePhase.DOWNLOADING ||
            selfPhase == SelfUpdatePhase.INSTALLING
        if (state != null && !busy && (download != null || patch != null)) {
            selfPhase = SelfUpdatePhase.DOWNLOADING
            selfFailure = null
            scope.launch {
                // v0.7.8 管线：下载（.part 断点续传 + 原子落盘）→ SHA-256
                // 内聚校验（失败即弃缓存，不留 30 MB 坏文件占坑）→ 缓存命中
                // 秒回（安装失败重试不重付流量）；期望门禁在网关侧 ——
                // APK versionCode 必须与通道清单一致 + 拒绝降级包。
                val expectation = InstallExpectation(
                    expectedVersionCode = state.manifest.versionCode.toLong(),
                )
                suspend fun installVerified(file: File) {
                    selfPhase = SelfUpdatePhase.INSTALLING
                    val result = withContext(Dispatchers.IO) {
                        updateManager.installApk(file, expectation)
                    }
                    result
                        .onSuccess { selfPhase = SelfUpdatePhase.DONE }
                        .onFailure {
                            selfPhase = SelfUpdatePhase.FAILED
                            // BUG-P0(补丁更新排查报告 §三):原始 message(含
                            // status=-2147483648 之类)直出 —— 改经分类器映射
                            // 为人话 + 可行动提示(UpdateFailureClassifier 的
                            // INSTALL_* 映射此前全仓无调用点)
                            selfFailure = UpdateFailureClassifier
                                .classify(it).formatUserMessage()
                        }
                }
                suspend fun downloadWholePackage() {
                    val dl = download ?: run {
                        // 通道只有补丁资产而无整包时的诚实兜底文案
                        selfPhase = SelfUpdatePhase.FAILED
                        selfFailure = "通道未发布整包资产，且增量合成不可用 —— 请稍后重试" // keep-text: 错误：fail-closed 兼底反馈（无整包资产时的人话提示）
                        return
                    }
                    updateManager.downloadVerifiedApk(dl) { read, total ->
                        selfProgress = if (total > 0) read.toFloat() / total else -1f
                    }.onSuccess { file -> installVerified(file) }
                        .onFailure {
                            selfPhase = SelfUpdatePhase.FAILED
                            selfFailure = UpdateFailureClassifier
                                .classify(it).formatUserMessage()
                        }
                }
                if (patch != null) {
                    // ── BUG-P1(排查报告 §五·P1-1):优先增量补丁合成 ——
                    // base/target 双重校验在 VcdiffPatchApplier 内;任何一步
                    // 失败自动回退整包下载(合成绝不产生半截可安装文件)
                    val baseApk = context.packageManager
                        .getPackageInfo(context.packageName, 0)
                        .applicationInfo?.sourceDir?.let(::File)
                    if (baseApk == null) {
                        downloadWholePackage()
                    } else {
                        updateManager.downloadAndSynthesize(
                            patch = patch,
                            // 摘要优先取补丁自带 targetSha256（与通道双重校验语义一致），
                            // 兜底 download.sha256；都缺 → 空串，Applier 拒绝合成回退整包
                            targetSha256 = patch.targetSha256 ?: download?.sha256 ?: "",
                            targetSizeBytes = download?.sizeBytes ?: 0L,
                            baseApk = baseApk,
                        ) { read, total ->
                            selfProgress = if (total > 0) read.toFloat() / total else -1f
                        }.onSuccess { synthesized ->
                            selfFailure = null
                            installVerified(synthesized)
                        }.onFailure {
                            selfPhase = SelfUpdatePhase.DOWNLOADING
                            downloadWholePackage()
                        }
                    }
                } else {
                    downloadWholePackage()
                }
            }
        }
    }

    val checkUpdate: () -> Unit = {
        if (checkUi !is CheckUi.Checking) {
            checkUi = CheckUi.Checking
            selfPhase = SelfUpdatePhase.IDLE
            selfFailure = null
            scope.launch {
                checkUi = when (val r = updateManager.checkForUpdate(AppInfo.version)) {
                    is UpdateCheckResult.UpToDate -> CheckUi.UpToDate
                    is UpdateCheckResult.Available -> CheckUi.Available(
                        manifest = r.manifest,
                        patchApplicable = r.patchApplicable,
                        patch = r.patch,
                    )

                    is UpdateCheckResult.Failed -> CheckUi.Failed(
                        r.error.message ?: r.error.javaClass.simpleName
                    )
                }
                settings.lastCheckAt = System.currentTimeMillis()
                settings.lastCheckSummary = when (val state = checkUi) {
                    CheckUi.UpToDate -> "已是最新（v${AppInfo.VERSION_NAME}）"
                    is CheckUi.Available -> "发现 v${state.manifest.versionName}"
                    is CheckUi.Failed -> "检查失败：${state.message}"
                    else -> "—"
                }
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionHeader(title = "补丁更新")
            Box(Modifier.fillMaxWidth().entranceStagger(0)) {
                UpdateSectionCard(
                    checkUi = checkUi,
                    settings = settings,
                    selfPhase = selfPhase,
                    selfProgress = selfProgress,
                    selfFailure = selfFailure,
                    onCheck = checkUpdate,
                    onDownloadAndInstall = downloadAndInstall,
                    onOpenChangelog = openChangelog,
                )
            }

            SectionHeader(title = "插件")
            Box(Modifier.fillMaxWidth().entranceStagger(1)) {
                PluginSectionCard(
                    onClearPluginCache = {
                        onClearPluginCache()
                        // 清的是磁盘目录，界面上零可见变化 —— 不补一句确认，
                        // 用户无法判断动作是否生效。
                        scope.launch { snackbarHostState.showSnackbar("插件缓存已清除") }
                    },
                )
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }

    if (showChangelog) {
        ChangelogDialog(
            state = changelogState,
            onDismiss = { showChangelog = false },
            onRetry = {
                scope.launch {
                    changelogState = UiState.Loading
                    changelogState = updateManager.fetchChangelog().toUiState()
                }
            },
        )
    }
}

@Composable
private fun AboutSectionPage(versionName: String) {
    var showLicense by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionHeader(title = "关于")
        Box(Modifier.fillMaxWidth().entranceStagger(0)) {
            AboutCard(
                versionName = versionName,
                onShowLicense = { showLicense = true },
            )
        }
        // 诊断（v0.7.0：崩溃防护网本地取证）—— 关于区副项（FEAT-035 归组）
        SectionHeader(title = "诊断")
        Box(Modifier.fillMaxWidth().entranceStagger(1)) {
            DiagnosticsCard()
        }
    }

    if (showLicense) {
        AlertDialog(
            onDismissRequest = { showLicense = false },
            title = { Text("许可与免责声明") },
            text = {
                Text(
                    // keep-text: 免责声明（UGRL 许可全文，用户主动展开阅读）
                    text = "深渊工具为受限许可（UGRL）软件：仅供个人学习与安全研究，" +
                        "在你拥有全部控制权或已获书面授权的设备上编译、运行与测试。\n\n" +
                        "禁止再分发、商业使用与未授权测试。本软件内置系统级能力（Shell 执行、" +
                        "沙箱虚拟化、设备伪装），滥用可能违反你所在司法辖区的法律 —— 由此产生" +
                        "的一切风险与合规义务由使用者独自承担。\n\n" +
                        "完整协议见仓库根目录 LICENSE。",
                    style = MaterialTheme.typography.bodySmall,
                )
            },
            confirmButton = {
                TextButton(onClick = { showLicense = false }) { Text("我已阅读") }
            },
        )
    }
}

/**
 * 应用图标三选一（FEAT-036）：三张前景预览卡，选中 = 主色描边 +
 * StatusChip 回显；切换走 LauncherIconGateway（PackageManager 别名互斥
 * 启停，阻塞调用切 IO 线程），成功才写偏好，失败人话回执不崩。
 *
 * N-ICON-001（v0.10.23）扩两区：
 *  - 场景化自动切换（medium 模式）：触发包名 + 目标档，无障碍前台感知驱动；
 *  - 隐匿模式：全部别名 DISABLED，双确认（FR-002）+ 深链恢复入口说明。
 */
@Composable
private fun LauncherIconCard(
    settings: SettingsRepository,
    launcherIcons: LauncherIconGateway,
    onFeedback: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    // 真值源：gateway 组件态（切换成功后本地刷新 —— 组件态非 Compose state，
    // 用本地快照驱动选中描边重绘）。
    var currentIcon by remember { mutableStateOf(launcherIcons.current()) }
    val busy = remember { mutableStateOf(false) }

    // N-ICON-001 状态：自动切换输入 / 目标档 / 隐匿双确认对话框
    var autoPackagesDraft by remember(settings.iconAutoSwitchPackages) {
        mutableStateOf(settings.iconAutoSwitchPackages.sorted().joinToString(", "))
    }
    var autoTarget by remember { mutableStateOf(settings.iconAutoSwitchTarget) }
    var hideConfirm by remember { mutableStateOf(false) }
    var hiddenNow by remember { mutableStateOf(launcherIcons.currentHidden()) }

    AbyssGlassSurface(
        backdrop = null,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "应用图标",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                StatusChip(
                    text = currentIcon.label,
                    tone = ChipTone.INFO,
                )
            }
            Spacer(Modifier.size(6.dp))
            Text(
                text = "五款图标随选随换（图标刷新可能延迟数秒）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.size(12.dp))
            // 五款图标按三列网格铺开（v0.11.x 扩档）：五张挤一行在窄屏会溢出。
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LauncherIcon.entries.chunked(3).forEach { rowIcons ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        rowIcons.forEach { icon ->
                            val selected = currentIcon == icon
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(MaterialTheme.shapes.medium)
                                    .clickable(enabled = !busy.value) {
                                        if (busy.value || selected) return@clickable
                                        busy.value = true
                                        scope.launch {
                                            val result = withContext(Dispatchers.IO) {
                                                launcherIcons.apply(icon)
                                            }
                                            busy.value = false
                                            result
                                                .onSuccess {
                                                    currentIcon = icon
                                                    settings.launcherIcon = icon
                                                    onFeedback("已切换为「${icon.label}」，桌面图标稍后刷新")
                                                }
                                                .onFailure {
                                                    onFeedback(it.message ?: "图标切换失败")
                                                }
                                        }
                                    }
                                    .padding(vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(64.dp)
                                        .clip(MaterialTheme.shapes.large)
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                        .then(
                                            if (selected) {
                                                Modifier.border(
                                                    width = 2.dp,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    shape = MaterialTheme.shapes.large,
                                                )
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .padding(8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Image(
                                        painter = painterResource(
                                            when (icon) {
                                                LauncherIcon.GIRL -> com.abyss.tools.core.designsystem.R.drawable.ic_launcher_foreground_girl
                                                LauncherIcon.BOY -> com.abyss.tools.core.designsystem.R.drawable.ic_launcher_foreground_boy
                                                LauncherIcon.CYAN -> com.abyss.tools.core.designsystem.R.drawable.ic_launcher_foreground
                                                LauncherIcon.RED -> com.abyss.tools.core.designsystem.R.drawable.ic_launcher_foreground_red
                                                LauncherIcon.BLUE -> com.abyss.tools.core.designsystem.R.drawable.ic_launcher_foreground_blue
                                            },
                                        ),
                                        contentDescription = icon.label,
                                        modifier = Modifier.size(48.dp),
                                    )
                                }
                                Spacer(Modifier.size(6.dp))
                                Text(
                                    text = icon.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        }
                        // 末行不足三格：补空位，避免剩余卡片被拉伸（纯占位，不可点击）
                        repeat(3 - rowIcons.size) { Spacer(Modifier.weight(1f)) }
                    }
                }

                // ── N-ICON-001（v0.10.23）：场景化自动切换（medium 模式）──
                Spacer(Modifier.size(14.dp))
                HorizontalDivider()
                Spacer(Modifier.size(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "场景化自动切换",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = settings.iconAutoSwitchEnabled,
                        onCheckedChange = { settings.iconAutoSwitchEnabled = it },
                    )
                }
                Spacer(Modifier.size(6.dp))
                Text(
                    text = "需开启本应用无障碍，前台进入触发包自动换图标，离开后恢复偏好档",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.size(10.dp))
                OutlinedTextField(
                    value = autoPackagesDraft,
                    onValueChange = { autoPackagesDraft = it },
                    label = { Text("触发包名（逗号分隔）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.size(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "触发图标",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // 五档分两行（3+2），与图标网格同构 —— 窄屏不溢出
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LauncherIcon.entries.chunked(3).forEach { rowIcons ->
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            rowIcons.forEachIndexed { indexInRow, icon ->
                                SegmentedButton(
                                    selected = autoTarget == icon,
                                    onClick = {
                                        autoTarget = icon
                                        settings.iconAutoSwitchTarget = icon
                                    },
                                    shape = SegmentedButtonDefaults.itemShape(
                                        index = indexInRow,
                                        count = rowIcons.size,
                                    ),
                                ) { Text(icon.label) }
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                    OutlinedButton(
                        enabled = settings.iconAutoSwitchEnabled,
                        onClick = {
                            val parsed = IconDisguisePolicy.parsePackages(autoPackagesDraft)
                            settings.iconAutoSwitchPackages = parsed
                            autoPackagesDraft = parsed.sorted().joinToString(", ")
                            if (parsed.isEmpty()) {
                                onFeedback("未解析到合法包名（仅字母数字点下划线，逗号分隔）")
                            } else {
                                onFeedback("已保存 ${parsed.size} 个触发包")
                            }
                        },
                    ) { Text("保存触发包") }
                }

                // ── N-ICON-001：隐匿模式（hide）+ 深链恢复入口 ──────────
                Spacer(Modifier.size(14.dp))
                HorizontalDivider()
                Spacer(Modifier.size(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "隐匿模式",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = hiddenNow,
                        enabled = !busy.value,
                        onCheckedChange = { want ->
                            if (want) hideConfirm = true
                            else scope.launch {
                                busy.value = true
                                val result = withContext(Dispatchers.IO) { launcherIcons.restore() }
                                busy.value = false
                                result.onSuccess {
                                    hiddenNow = false
                                    currentIcon = LauncherIcon.DEFAULT
                                    settings.launcherIcon = LauncherIcon.DEFAULT
                                    onFeedback("已恢复默认图标")
                                }.onFailure { onFeedback(it.message ?: "恢复失败") }
                            }
                        },
                    )
                }
                Spacer(Modifier.size(6.dp))
                Text(
                    text = "桌面图标全部隐藏，深链 abyss://restore 一键恢复（先记下该链接）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    // 隐匿双确认（FR-002：影响 + 恢复路径先行告知；不可达恢复 = 拒绝隐匿）
    if (hideConfirm) {
        AlertDialog(
            onDismissRequest = { hideConfirm = false },
            title = { Text("隐匿桌面图标？") },
            text = {
                Column {
                    Text("隐藏后桌面与本页都将成为无图标状态，只能经深链恢复：")
                    Spacer(Modifier.size(8.dp))
                    Text(
                        text = "abyss://restore",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(
                        text = "请先把该链接保存到笔记或浏览器书签（浏览器地址栏直输会被当搜索，须从可点击链接进入）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    hideConfirm = false
                    if (busy.value) return@TextButton
                    busy.value = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { launcherIcons.hide() }
                        busy.value = false
                        result.onSuccess {
                            hiddenNow = true
                            onFeedback("已隐匿，深链 abyss://restore 可恢复")
                        }.onFailure { onFeedback(it.message ?: "隐匿失败") }
                    }
                }) { Text("确认隐匿") }
            },
            dismissButton = {
                TextButton(onClick = { hideConfirm = false }) { Text("取消") }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GlassIntensityCard(settings: SettingsRepository) {
    AbyssGlassSurface(
        backdrop = null,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "玻璃强度",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                StatusChip(
                    text = String.format(Locale.ROOT, "%.1f×", LocalGlassIntensity.current),
                    tone = ChipTone.INFO,
                )
            }
            Spacer(Modifier.size(6.dp))
            Text(
                text = "实时驱动底部导航与卡片的 blur / lens 折射参数（0.4 弱 ~ 1.6 强）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.size(8.dp))
            Slider(
                value = settings.glassIntensity,
                onValueChange = { settings.glassIntensity = it },
                valueRange = 0.4f..1.6f,
            )

            // ── v0.11.22：模糊 / 折射拆开调，不再绑在同一个强度滑杆上 ──
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "模糊强度",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                StatusChip(
                    text = "${(settings.glassBlurScale * 100).roundToInt()}%",
                    tone = ChipTone.INFO,
                )
            }
            Slider(
                value = settings.glassBlurScale,
                onValueChange = { settings.glassBlurScale = it },
                valueRange = 0.4f..1.6f,
            )
            Text(
                text = "只影响磨砂半径，0.4 弱 ~ 1.6 强",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "折射强度",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                StatusChip(
                    text = "${(settings.glassLensScale * 100).roundToInt()}%",
                    tone = ChipTone.INFO,
                )
            }
            Slider(
                value = settings.glassLensScale,
                onValueChange = { settings.glassLensScale = it },
                valueRange = 0.4f..1.6f,
            )
            Text(
                text = "只影响边缘透镜折射，0.4 弱 ~ 1.6 强",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // ── FEAT-042 液态玻璃精调三参：色散 / 边缘光泽 / 膜浓度 ──
            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "折射色散",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = settings.glassChromatic,
                    onCheckedChange = { settings.glassChromatic = it },
                )
            }

            Spacer(Modifier.size(10.dp))

            // v0.11.12：边缘渐变光总开关。此前只有一个 0~100% 光泽滑杆，
            // 归零也只压 Highlight —— 栏顶 1px 光带与液滴 4d 流光仍常亮，
            // 用户无从关闭"边缘渐变光"。现在开关是总闸、滑杆只调强弱。
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "边缘渐变光",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "关闭后栏顶光带与液滴边缘流光一并隐藏",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.glassEdgeLightEnabled,
                    onCheckedChange = { settings.glassEdgeLightEnabled = it },
                )
            }

            Spacer(Modifier.size(6.dp))

            Text(
                text = "边缘光色温",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.size(6.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                AbyssEdgeTint.entries.forEachIndexed { index, tint ->
                    SegmentedButton(
                        selected = settings.glassEdgeTint == tint,
                        onClick = { settings.glassEdgeTint = tint },
                        shape = SegmentedButtonDefaults.itemShape(index, AbyssEdgeTint.entries.size),
                        label = {
                            Text(
                                when (tint) {
                                    AbyssEdgeTint.COLD -> "冷白"
                                    AbyssEdgeTint.WARM -> "暖金"
                                    AbyssEdgeTint.AURORA -> "极光"
                                },
                            )
                        },
                    )
                }
            }

            Spacer(Modifier.size(6.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "边缘光泽",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                StatusChip(
                    text = if (settings.glassEdgeLightEnabled) {
                        "${(settings.glassEdgeGlow * 100).roundToInt()}%"
                    } else {
                        "已关闭"
                    },
                    tone = if (settings.glassEdgeLightEnabled) ChipTone.INFO else ChipTone.NEUTRAL,
                )
            }
            Slider(
                value = settings.glassEdgeGlow,
                onValueChange = { settings.glassEdgeGlow = it },
                valueRange = 0f..1f,
                enabled = settings.glassEdgeLightEnabled,
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "玻璃膜浓度",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                StatusChip(
                    text = "${(settings.glassTintOpacity * 100).roundToInt()}%",
                    tone = ChipTone.INFO,
                )
            }
            Slider(
                value = settings.glassTintOpacity,
                onValueChange = { settings.glassTintOpacity = it },
                valueRange = 0.1f..1f,
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "液滴放大图标",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "关闭后液滴只保留玻璃透镜",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.glassDropletMagnify,
                    onCheckedChange = { settings.glassDropletMagnify = it },
                )
            }

            TextButton(onClick = { settings.resetGlassSettings() }) {
                Text("恢复玻璃默认值")
            }

            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            // ── 滑动指示器双样式（FEAT-033）：两档互斥、随时互切、当前帧
            //    即时生效、重启保持；切换样式不重建 AbyssLiquidMotion。──
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "滑动指示器样式",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                StatusChip(
                    text = when (settings.navIndicatorStyle) {
                        AbyssIndicatorStyle.FROSTED -> "霜面液滴"
                        AbyssIndicatorStyle.CLEAR -> "清透玻璃"
                    },
                    tone = ChipTone.INFO,
                )
            }
            Spacer(Modifier.size(8.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                AbyssIndicatorStyle.entries.forEachIndexed { index, style ->
                    SegmentedButton(
                        selected = settings.navIndicatorStyle == style,
                        onClick = { settings.navIndicatorStyle = style },
                        shape = SegmentedButtonDefaults.itemShape(index, AbyssIndicatorStyle.entries.size),
                        label = {
                            Text(
                                when (style) {
                                    AbyssIndicatorStyle.FROSTED -> "霜面液滴"
                                    AbyssIndicatorStyle.CLEAR -> "清透玻璃"
                                },
                            )
                        },
                    )
                }
            }

            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "跟随壁纸动态取色",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Switch(
                    checked = settings.dynamicColor,
                    onCheckedChange = { settings.dynamicColor = it },
                )
            }
        }
    }
}

@Composable
private fun UpdateSectionCard(
    checkUi: CheckUi,
    settings: SettingsRepository,
    selfPhase: SelfUpdatePhase,
    selfProgress: Float,
    selfFailure: String?,
    onCheck: () -> Unit,
    onDownloadAndInstall: () -> Unit,
    onOpenChangelog: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "更新渠道",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            when (checkUi) {
                CheckUi.Checking -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                CheckUi.UpToDate -> StatusChip("已是最新", ChipTone.OK)
                is CheckUi.Available -> StatusChip("有新版本", ChipTone.WARN)
                is CheckUi.Failed -> StatusChip("失败", ChipTone.ERROR)
                CheckUi.Idle -> StatusChip("待检查", ChipTone.NEUTRAL)
            }
        }
        Spacer(Modifier.size(8.dp))
        InfoRow(label = "发布仓", value = AbyssChannels.RELEASE_REPO)
        InfoRow(label = "清单", value = "version.json / patches.json / changelog.json")
        InfoRow(label = "当前版本", value = "v${AppInfo.VERSION_NAME}（${AppInfo.VERSION_CODE}）")
        val time = settings.lastCheckAt
        InfoRow(
            label = "上次检查",
            value = if (time > 0) {
                SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(time))
            } else {
                "尚未检查"
            } + " · ${settings.lastCheckSummary}",
        )

        val available = checkUi as? CheckUi.Available
        val detail = when {
            selfPhase != SelfUpdatePhase.IDLE && selfPhase != SelfUpdatePhase.FAILED -> null
            checkUi is CheckUi.Checking -> "正在读取发布仓 version.json…"
            checkUi is CheckUi.UpToDate -> "当前已是通道最新版本。"
            available != null -> buildString {
                append("发现 v")
                append(available.manifest.versionName)
                append("：")
                append(available.manifest.notes ?: "（未附说明）")
                append(" · ")
                // 诚实声明（v0.7.8）：客户端二进制合成引擎（vcdiff）尚未
                // 接入 —— 通道即便带增量补丁资产，本次仍走整包覆盖安装。
                append(
                    if (available.patchApplicable) {
                        "含增量补丁资产，将优先合成后安装"
                    } else {
                        "本次为整包更新（通道暂无增量补丁资产）"
                    }
                )
            }

            checkUi is CheckUi.Failed ->
                "检查失败：${(checkUi as CheckUi.Failed).message}"

            else -> null
        }
        if (detail != null) {
            Spacer(Modifier.size(8.dp))
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // ── 自更新整包流水线（下载 → 校验 → PackageInstaller 安装）────
        if (available != null) {
            Spacer(Modifier.size(10.dp))
            SelfUpdateUi(
                phase = selfPhase,
                progress = selfProgress,
                failure = selfFailure,
                downloadUrl = available.manifest.download?.url,
                sizeBytes = available.manifest.download?.sizeBytes ?: 0L,
                onInstall = onDownloadAndInstall,
            )
        }

        Spacer(Modifier.size(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onCheck, enabled = checkUi !is CheckUi.Checking) {
                Text("检查更新")
            }
            Spacer(Modifier.size(10.dp))
            OutlinedButton(onClick = onOpenChangelog) { Text("更新日志") }
        }
        Spacer(Modifier.size(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "启动时自动检查",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = settings.checkOnLaunch,
                onCheckedChange = { settings.checkOnLaunch = it },
            )
        }
    }
}

@Composable
private fun SelfUpdateUi(
    phase: SelfUpdatePhase,
    progress: Float,
    failure: String?,
    downloadUrl: String?,
    sizeBytes: Long,
    onInstall: () -> Unit,
) {
    Column {
        when (phase) {
            SelfUpdatePhase.IDLE -> {
                if (downloadUrl != null) {
                    Button(onClick = onInstall) {
                        Text(
                            if (sizeBytes > 0) {
                                "下载并安装整包（${humanizeBytes(sizeBytes)}）"
                            } else {
                                "下载并安装整包"
                            }
                        )
                    }
                } else {
                    Text(
                        text = "通道尚未发布 APK 资产（download 为空）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SelfUpdatePhase.DOWNLOADING -> {
                Text("下载整包…（中断自动续传）", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.size(6.dp))
                if (progress >= 0f) {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }

            SelfUpdatePhase.INSTALLING -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.size(8.dp))
                Text("校验通过 · 提交系统安装器（确认页如弹出请允许）…", style = MaterialTheme.typography.bodySmall)
            }

            SelfUpdatePhase.DONE -> Text(
                "安装完成，重启后生效",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )

            SelfUpdatePhase.FAILED -> Column {
                Text(
                    text = failure ?: "安装失败",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.size(8.dp))
                if (downloadUrl != null) {
                    Button(onClick = onInstall) { Text("重试下载并安装") }
                }
            }
        }
    }
}

/** 更新日志弹层：latest + history 全量条目（标题 / 日期 / 要点）。 */
@Composable
private fun ChangelogDialog(
    state: UiState<ChangelogManifest>,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("更新日志") },
        text = {
            when (state) {
                is UiState.Loading -> Box(Modifier.fillMaxWidth().padding(vertical = 24.dp)) {
                    LoadingState("正在读取发布仓 changelog.json…")
                }

                is UiState.Error -> Column {
                    Text(
                        text = "更新日志拉取失败：${state.message}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.size(8.dp))
                    TextButton(onClick = onRetry) { Text("重试") }
                }

                is UiState.Data -> Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (state.value.entries.isEmpty()) {
                        Text(
                            "通道暂无更新日志条目。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    state.value.entries.forEachIndexed { index, entry ->
                        if (index > 0) {
                            Spacer(Modifier.size(10.dp))
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Spacer(Modifier.size(10.dp))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "v${entry.versionName}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            entry.date?.let {
                                Text(
                                    text = it,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        entry.title?.let {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        entry.notes.forEach { note ->
                            Text(
                                text = "· $note",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}

@Composable
private fun OnboardingSectionCard(onRestart: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .padding(16.dp),
    ) {
        InfoRow(label = "Shizuku", value = "系统级功能钥匙（伪装四件套 / 提权指令）")
        InfoRow(label = "安装未知应用", value = "插件安装 / App 自更新")
        InfoRow(label = "可选权限", value = "定位基准（伪装定位）/ 通知")
        Spacer(Modifier.size(10.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.size(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "换机 / 授权失效 / 新增权限？重跑一遍新手引导即可",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = onRestart) { Text("重新运行") }
        }
    }
}

@Composable
private fun PluginSectionCard(onClearPluginCache: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .padding(16.dp),
    ) {
        InfoRow(label = "索引源", value = AbyssChannels.PLUGIN_HUB_REPO)
        InfoRow(label = "补丁引擎", value = "abyss-patch-v1 · 备份 + 回滚 + SHA-256")
        InfoRow(label = "插件目录", value = "filesDir/plugins/<id>/plugin.json")
        Spacer(Modifier.size(10.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.size(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "本地插件缓存（下载中的补丁 / 安装包）",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = onClearPluginCache) { Text("清除") }
        }
    }
}

@Composable
private fun AboutCard(versionName: String, onShowLicense: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .padding(16.dp),
    ) {
        Text(
            text = "深渊工具 Abyss Tools",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.size(8.dp))
        InfoRow(label = "版本", value = "v$versionName")
        InfoRow(label = "开发仓库", value = AbyssChannels.DEV_REPO)
        InfoRow(label = "发布仓库", value = AbyssChannels.RELEASE_REPO)
        InfoRow(label = "插件中心", value = AbyssChannels.PLUGIN_HUB_REPO)
        Spacer(Modifier.size(10.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.size(10.dp))
        TextButton(onClick = onShowLicense) { Text("许可与免责声明（UGRL）") }
    }
}


/**
 * 诊断卡片（v0.7.0）：崩溃防护网（CrashGuard）本地取证入口。
 *
 *  - 无崩溃：显示「运行稳定」状态徽章；
 *  - 有崩溃：最近一次崩溃摘要（时间 / 版本 / 异常首行）+「查看完整报告」
 *    （AlertDialog 展示全文，可长按选择复制）+「清除全部诊断记录」。
 *
 * 纯读文件（files/crash/），不触网、不申请权限 —— 侧载渠道闪退排障的
 * 唯一现场来源。
 */
@Composable
private fun DiagnosticsCard() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val crashRoot = remember { context.filesDir }
    var lastReport by remember { mutableStateOf(CrashGuard.lastReport(crashRoot)) }
    var reportCount by remember { mutableStateOf(CrashGuard.allReports(crashRoot).size) }
    var showFullReport by remember { mutableStateOf(false) }


    AbyssGlassSurface(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "崩溃报告",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (lastReport == null) {
                    StatusChip("运行稳定", ChipTone.OK)
                } else {
                    StatusChip("$reportCount 份记录", ChipTone.WARN)
                }
            }

            if (lastReport == null) {
                Text(
                    text = "自本版本安装以来未捕获到崩溃",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                // 摘要：报告头五行（时间 / 版本 / 线程 / 设备 / 分隔线前）
                val summary = lastReport!!.lines()
                    .filter { it.isNotBlank() && !it.startsWith("═") }
                    .take(4)
                    .joinToString("\n")
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { showFullReport = true }) {
                        Text("查看完整报告")
                    }
                    TextButton(
                        onClick = {
                            if (CrashGuard.clear(crashRoot)) {
                                lastReport = null
                                reportCount = 0
                            }
                        },
                    ) {
                        Text("清除记录", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }

    if (showFullReport && lastReport != null) {
        AlertDialog(
            onDismissRequest = { showFullReport = false },
            title = { Text("崩溃报告全文") },
            text = {
                Text(
                    text = lastReport!!,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .heightIn(max = 400.dp)
                        .verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(onClick = { showFullReport = false }) { Text("关闭") }
            },
        )
    }

}

/** 字节量人话化（v0.7.8）：整包体积显示在安装按钮上 —— 用户知道要下多大。 */
private fun humanizeBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> "%.2f GB".format(bytes / 1024f / 1024f / 1024f)
    bytes >= 1024L * 1024 -> "%.1f MB".format(bytes / 1024f / 1024f)
    bytes >= 1024L -> "%.0f KB".format(bytes / 1024f)
    else -> "$bytes B"
}
