package com.abyss.tools.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.abyss.tools.core.common.Capability
import com.abyss.tools.core.common.PrivilegeSnapshot
import com.abyss.tools.core.common.PrivilegeTier
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 权限中心卡片族（v0.11.12 仪表盘权限中心改造 · 新增件）。
 *
 * 改造动机（用户反馈）：授权入口散落在 18 个功能页的置顶「棕色引导卡」，
 * 进页面先被警告色拦一道 —— 权限是**装备**，不是**报错**。本文件提供：
 *
 *  1. [PrivilegeHeroCard] —— 仪表盘首屏档位可见（拆掉「不再提示」抽屉）；
 *  2. [PermissionCenterCard] —— 五类系统授权集中一处，逐条人话说明 + 刷新；
 *  3. [ShizukuGateNotice] —— 功能页/门禁页的**一行中性提示**，替掉棕色大卡。
 *
 * 配色纪律（与 `深渊工具_仪表盘权限中心改造方案.md` §5.1 一致）：档位用暖色，
 * 权限用品牌主色 —— 棕色 WARN 容器只保留「操作失败 / 高危确认」，不再承担
 * 「你还没装权限」这种**正常路径**。
 *
 * 文字色沿用项目既有「玻璃卡上不看 colorScheme.onSurface」惯例（见
 * `PrivilegeChip.kt` / `DashboardScreen.kt`）：玻璃面板上是 Fluent 深/浅底色，
 * 用 [privilegeCardTextColors] 取项目调色板的 primary / secondary，不跟
 * MaterialTheme 的 onSurface 走 —— 否则深色主题白字压玻璃发灰。
 */

/**
 * 卡片文字两档色：主档（标题 / 状态）与次档（说明 / 数值标签）。
 *
 * `isSystemInDarkTheme()` 是**系统**主题而不是 App 内主题 —— 后者在
 * `AbyssTheme` 里对玻璃面板单独调过底色；两处沿用同一判据，避免「App 浅色
 * + 系统深色」时字色跳变（与既有卡片的既有做法保持同源）。
 */
data class PrivilegeCardTextColors(
    val primary: Color,
    val secondary: Color,
)

@Composable
fun privilegeCardTextColors(): PrivilegeCardTextColors = if (isSystemInDarkTheme()) {
    PrivilegeCardTextColors(primary = Color(0xFFF2F3F5), secondary = Color(0xFFB1B8C4))
} else {
    PrivilegeCardTextColors(primary = Color(0xFF1B1D22), secondary = Color(0xFF4E5663))
}

/**
 * 卡片内的状态徽记：8dp 圆点 + 文字。
 *
 * 为什么不用 [LabeledStatusChip]：它的文字色取自 `ChipTone.content` —— 那是给
 * **深色容器**配的浅色值（OK = #CBE5FF）。本卡在浅色主题下是 #E4EBF2 浅底，
 * 浅字压浅底不可读。这里圆点保留语义色，文字一律走 [PrivilegeCardTextColors]：
 * 深色主题用 tone.content 亮圆点，浅色主题用 tone.container 深圆点。
 */
@Composable
private fun PrivilegeStateBadge(
    text: String,
    tone: ChipTone,
    colors: PrivilegeCardTextColors,
    modifier: Modifier = Modifier,
) {
    val dotColor = if (isSystemInDarkTheme()) tone.content else tone.container
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Spacer(Modifier.size(6.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = colors.primary,
        )
    }
}

/**
 * 权限中心 · 总览头卡。
 *
 * 档位徽章 + 三参数（能力项 / 距下一档 / 探测时间）。点卡面看档位说明 ——
 * 原 `PrivilegeStatusArea` 的「第一行档位」职责整体搬到这里，仪表盘首屏
 * 不再需要展开才看见档位。
 */
@Composable
fun PrivilegeHeroCard(
    snapshot: PrivilegeSnapshot,
    onExplain: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tier = snapshot.tier
    // 用卡片专属色系：玻璃卡上不跟 colorScheme.onSurface（深色下会灰）
    val colors = privilegeCardTextColors()
    Surface(
        onClick = onExplain,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = colors.primary,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val (tierText, tierTone) = when (tier) {
                    PrivilegeTier.BASIC -> "待授权" to ChipTone.NEUTRAL
                    PrivilegeTier.ADVANCED -> "基础就绪" to ChipTone.OK
                    PrivilegeTier.SENIOR -> "Shizuku 就绪" to ChipTone.OK
                    PrivilegeTier.ABYSS_MAX -> "高权限" to ChipTone.INFO
                    PrivilegeTier.ABYSS_ULTRA -> "满配" to ChipTone.INFO
                }
                PrivilegeStateBadge(text = tierText, tone = tierTone, colors = colors)
                Spacer(Modifier.size(10.dp))
                Text(
                    text = "当前可用：${tier.label}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.primary,
                )
            }
            Text(
                text = tier.condition,
                style = MaterialTheme.typography.bodySmall,
                color = colors.secondary,
            )
            HorizontalDivider(color = colors.secondary.copy(alpha = 0.18f))
            Row(modifier = Modifier.fillMaxWidth()) {
                HeroParamRow(
                    "能力项",
                    "${snapshot.capabilities.size} / ${Capability.entries.size}",
                    colors,
                    Modifier.weight(1f),
                )
                HeroParamRow("距下一档", nextTierSummary(snapshot, colors), colors, Modifier.weight(1f))
                HeroParamRow("探测时间", formatProbeTime(snapshot.probedAtEpochMs), colors, Modifier.weight(1f))
            }
        }
    }
}

/** 「还差什么 / 已到顶」的一句话结论 —— 空态必须是明确结论，不是「—」。 */
private fun nextTierSummary(snapshot: PrivilegeSnapshot, colors: PrivilegeCardTextColors): String {
    val next = snapshot.toNextTier
    return if (next == null) "已是最高档"
    else "「${next.first.label}」还差 ${capabilityLabels(next.second)}"
}

/**
 * 权限中心 · 五类系统授权卡片。
 *
 * 与改造前的差别：五个私有的「说明文案 + 跳转按钮」逐页重复 → 一张折叠卡，
 * 每行「能力 / 系统里叫什么 / 状态 / 一句人话」，点行直达系统授权页。
 * 不做刷新按钮：快照由外壳在回到前台时重探，卡面只如实呈现当前快照。
 */
@Composable
fun PermissionCenterCard(
    snapshot: PrivilegeSnapshot,
    onOpenCapability: (Capability) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = privilegeCardTextColors()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.extraLarge)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f))
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "权限中心",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.primary,
            )
            Spacer(Modifier.size(8.dp))
            Text(
                text = "所有授权集中在这里 · 功能页不再弹引导卡",
                style = MaterialTheme.typography.labelSmall,
                color = colors.secondary,
                modifier = Modifier.weight(1f),
            )
            // 不放「刷新」按钮：状态由快照驱动，回到前台时外壳重新探测；
            // 放一个默认空回调的按钮就是「点了没反应」的假动作（R1 的反面）。
        }
        HorizontalDivider(color = colors.secondary.copy(alpha = 0.18f))

        CENTER_CAPABILITIES.forEach { cap ->
            // Dhizuku 设备所有者与设备管理员在档位模型里同属「设备管理」组（ARC-011）：
            // 只列 DEVICE_ADMIN_ACTIVE 时，Dhizuku 用户不该被显示成「未开启」。
            val viaDhizuku = cap == Capability.DEVICE_ADMIN_ACTIVE &&
                !snapshot.has(cap) && snapshot.has(Capability.DHIZUKU_ACTIVE)
            val granted = snapshot.has(cap) || viaDhizuku
            val reason = snapshot.reasons[cap]
            val detail = reason ?: when {
                viaDhizuku -> "Dhizuku 设备所有者已就绪"
                granted -> "已就绪"
                else -> "未开启"
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PrivilegeStateBadge(
                            text = if (granted) "已就绪" else "未开启",
                            tone = if (granted) ChipTone.OK else ChipTone.NEUTRAL,
                            colors = colors,
                        )
                        Text(
                            text = cap.label,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.primary,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    }
                    Text(
                        text = systemSettingsName(cap) + " · " + detail,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.secondary,
                    )
                    (snapshot.shizuku.takeIf { cap == Capability.SHIZUKU_SHELL })?.let { facet ->
                        val installState = if (facet.installedVariants.isEmpty()) {
                            "未装变体"
                        } else {
                            facet.installedVariants.joinToString("/")
                        }
                        Text(
                            text = "Shizuku 版本 " + (facet.version?.let { "v$it" } ?: "—") +
                                " · 服务端 " + (facet.serverIdentity ?: "—") +
                                " · " + installState,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.secondary,
                        )
                        facet.serverUid?.let { uid ->
                            Text(
                                text = "服务端 UID $uid" + (if (facet.suiAvailable) " · SUI 可用" else ""),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.secondary,
                            )
                        }
                    }
                }
                Spacer(Modifier.size(8.dp))
                if (granted) {
                    OutlinedButton(
                        onClick = { onOpenCapability(cap) },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.secondary),
                    ) { Text("系统设置") }
                } else {
                    Button(onClick = { onOpenCapability(cap) }) { Text("去开启") }
                }
            }
        }
    }
}

/** 权限中心列的是「用户要去系统里点的」五项，顺序 = 授权频率从高到低。 */
private val CENTER_CAPABILITIES = listOf(
    Capability.SHIZUKU_SHELL,
    Capability.ACCESSIBILITY,
    Capability.DEVICE_ADMIN_ACTIVE,
    Capability.INSTALL_UNKNOWN,
    Capability.OVERLAY,
)

/** 系统设置里那一项叫什么 —— 文案对齐 Android 原文，避免「找不到在哪」。 */
private fun systemSettingsName(cap: Capability): String = when (cap) {
    Capability.SHIZUKU_SHELL -> "Shizuku"
    Capability.ACCESSIBILITY -> "无障碍服务"
    Capability.DEVICE_ADMIN_ACTIVE -> "设备管理应用"
    Capability.DHIZUKU_ACTIVE -> "Dhizuku 设备所有者"
    Capability.INSTALL_UNKNOWN -> "安装未知应用"
    Capability.OVERLAY -> "显示在其他应用上层"
    else -> cap.label
}

/**
 * 功能页 / 门禁页的**一行中性提示**（替代各页私有棕色大卡）。
 *
 * 位置纪律：置于页面内容顶部、`SectionHeader` 之前，未授权才渲染；已授权
 * **什么都不渲染**（不打扰）。不做跳转按钮 —— 修复动作统一由「权限中心」
 * 承担，功能页只负责说明「这个页面的哪些动作被停用了」。
 */
@Composable
fun ShizukuGateNotice(
    running: Boolean,
    authorized: Boolean,
    modifier: Modifier = Modifier,
) {
    if (authorized) return
    val colors = privilegeCardTextColors()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.6f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PrivilegeStateBadge(
            text = if (running) "未授权" else "未运行",
            tone = ChipTone.NEUTRAL,
            colors = colors,
        )
        Spacer(Modifier.size(6.dp))
        Text(
            text = if (running) {
                "需要 Shizuku 的操作已停用 · 到「仪表盘 · 权限中心」授权即可恢复"
            } else {
                "需要 Shizuku 的操作已停用 · 先启动 Shizuku，再到「仪表盘 · 权限中心」授权"
            },
            style = MaterialTheme.typography.labelSmall,
            color = colors.secondary,
        )
    }
}

/** 三参数等分行的一格：小标签 + 值（值可为短句，行内折行）。 */
@Composable
private fun HeroParamRow(
    label: String,
    value: String,
    colors: PrivilegeCardTextColors,
    modifier: Modifier = Modifier,
) {
    // 权重由调用方（Row 作用域）传入 —— 本函数体内没有 RowScope，
    // 在这里直接写 Modifier.weight 会在编译期无法解析（CI 首轮实测）。
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.secondary,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = colors.primary,
        )
    }
}

/**
 * 探测时间格式化。`probedAtEpochMs == 0`（还没探测 / 老快照）显示「—」，
 * 不编造当前时间 —— 空态与「刚探测过」必须可区分。
 */
private fun formatProbeTime(epochMs: Long): String {
    if (epochMs <= 0L) return "—"
    val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
    return fmt.format(Date(epochMs))
}