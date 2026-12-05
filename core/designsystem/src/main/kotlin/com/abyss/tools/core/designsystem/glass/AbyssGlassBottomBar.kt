package com.abyss.tools.core.designsystem.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.abyss.tools.core.common.AbyssEdgeTint
import com.abyss.tools.core.common.AbyssIndicatorStyle
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 主界面底部导航 —— 悬浮椭圆胶囊玻璃栏 + 会滑动的液滴小椭圆选中指示器。
 *
 * v0.9.6：移除 BarTint/BarStyle/DropletStyle 文件级硬编码常量，改为
 * 在 Composable 体内从 [LocalAbyssGlassPalette] 读取当前明暗档色板 ——
 * 修 v0.9.5 白天模式硬编码近黑 0xD90A0E13 的 Bug。整栏 blur 从 26dp 收敛
 * 到 14dp，浅色模式白膜已足够塑形，过度模糊会让底色透不出来发灰。
 */
data class AbyssNavItem(
    val icon: ImageVector,
    val label: String,
    val badge: String? = null,
)

/** 玻璃底栏基准高度。 */
val AbyssBottomBarHeight = 76.dp

private val BarBodyHeight = 72.dp
private val DropletHeight = 56.dp
private val BarHorizontalPadding = 12.dp
private val SlotSpacing = 4.dp

@Composable
private fun rememberBarStyle(): AbyssGlassStyle {
    // 整栏玻璃：blur 14dp（v0.9.6 从26dp收敛，浅色白膜不需要重模糊）
    return AbyssGlassStyle(
        blurRadius = 14.dp,
        lensHeight = 2.5.dp,
        lensAmount = 12.dp,
        chromaticAberration = true,
        // solidTint = null → 走 palette 默认 135° 对角渐变
    )
}

@Composable
private fun rememberDropletStyle(indicatorStyle: AbyssIndicatorStyle): AbyssGlassStyle {
    val palette = LocalAbyssGlassPalette.current
    // FEAT-033：dropletStyle 的 remember(key) 只换参数对象 —— 指示器档位
    // 严禁进 rememberAbyssLiquidMotion 的 key（重建 motion 会清空拖动状态、
    // 弹簧从头起跳，见 AbyssLiquidMotion 已登记教训）。
    return remember(indicatorStyle, palette) {
        when (indicatorStyle) {
            // FROSTED 档（FR-008）：参数逐字冻结 = v0.9.10 现状，零回归
            AbyssIndicatorStyle.FROSTED -> AbyssGlassStyle(
                blurRadius = 4.dp,
                blurEnabled = true,
                lensHeight = 1.5.dp,
                lensAmount = 7.dp,
                chromaticAberration = false,
                solidTint = palette.dropletTint,
                edgeAlpha = 1f,
            )
            // CLEAR 档（§4.2）：blurEnabled = false 跳过 vibrancy + blur（零
            // 模糊，背景 100% 清晰透出）；lens 只走边缘带（2.0/10dp）+ 色散；
            // 液滴膜 tint 用 clearDropletTint 极薄白/黑纱（≤0.08 alpha）
            AbyssIndicatorStyle.CLEAR -> AbyssGlassStyle(
                blurRadius = 0.dp,
                blurEnabled = false,
                lensHeight = 2.0.dp,
                lensAmount = 10.dp,
                chromaticAberration = true,
                solidTint = palette.clearDropletTint,
                edgeAlpha = 1f,
            )
        }
    }
}

@Composable
fun AbyssGlassBottomBar(
    backdrop: Backdrop?,
    items: List<AbyssNavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    indicatorStyle: AbyssIndicatorStyle = AbyssIndicatorStyle.FROSTED,
    modifier: Modifier = Modifier,
) {
    val motion = rememberAbyssLiquidMotion(selectedIndex, items.size)
    val iconsBackdrop = rememberLayerBackdrop()
    val lensBackdrop: Backdrop? = if (backdrop != null) iconsBackdrop else null
    val currentOnSelect by rememberUpdatedState(onSelect)
    val density = LocalDensity.current
    val palette = LocalAbyssGlassPalette.current
    // v0.11.12：边缘光总闸（0 = 设置页「边缘渐变光」已关）—— 液滴 4d 与
    // 整栏 top rim（Glass.kt surfaceBlock）共用同一系数，开关才名副其实。
    val edgeGlow = LocalGlassEdgeGlow.current
    val magnify = LocalGlassDropletMagnify.current
    val edgeTint = LocalGlassEdgeTint.current
    val edgeColor = resolveEdgeColor(palette, edgeTint)
    val barStyle = rememberBarStyle()
    val dropletStyle = rememberDropletStyle(indicatorStyle)

    // FEAT-033：4b 薄膜 alpha 与 4d 边缘光模式按档位分支；FROSTED 档数值
    // 与 v0.9.10 逐字一致（dropletIndicatorAlpha / press*0.08 / FLOW）。
    val indicatorAlpha = when (indicatorStyle) {
        AbyssIndicatorStyle.FROSTED -> palette.dropletIndicatorAlpha
        AbyssIndicatorStyle.CLEAR -> palette.clearIndicatorAlpha
    }
    val indicatorPressGain = if (indicatorStyle == AbyssIndicatorStyle.FROSTED) 0.08f else 0.04f
    val rimMode = if (indicatorStyle == AbyssIndicatorStyle.CLEAR) AbyssRimMode.CLEAR else AbyssRimMode.FLOW
    // v0.11.22：色温档位对流光生效；FROSTED + 冷白保持原 Color.White 观感零回归。
    val rimColor = if (indicatorStyle == AbyssIndicatorStyle.FROSTED && edgeTint == AbyssEdgeTint.COLD) {
        Color.White
    } else {
        edgeColor
    }

    var barWidthPx by remember { mutableIntStateOf(0) }
    val count = items.size.coerceAtLeast(1)
    val padPx = with(density) { BarHorizontalPadding.toPx() }
    val spacingPx = with(density) { SlotSpacing.toPx() }
    val slotWidthPx = if (barWidthPx > 0) {
        ((barWidthPx - 2f * padPx - spacingPx * (count - 1)) / count).coerceAtLeast(1f)
    } else {
        0f
    }
    val stridePx = slotWidthPx + spacingPx
    val slotWidthDp = with(density) { slotWidthPx.toDp() }
    val dropletX: () -> Float = { padPx + motion.visualIndex.value * stridePx }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(BarBodyHeight)
            .onGloballyPositioned { barWidthPx = it.size.width }
            .pointerInput(items.size, motion, stridePx) {
                var lastUptime = 0L
                detectHorizontalDragGestures(
                    onDragStart = { lastUptime = 0L; motion.beginDrag() },
                    onDragEnd = { motion.endDrag { currentOnSelect(it) } },
                    onDragCancel = { motion.cancelDrag() },
                ) { change, dragAmount ->
                    change.consume()
                    val now = change.uptimeMillis
                    val dtMs = if (lastUptime == 0L) 16L else (now - lastUptime).coerceAtLeast(1L)
                    lastUptime = now
                    val velocityPxPerSec = dragAmount / (dtMs / 1000f)
                    if (stridePx > 0f) {
                        motion.onDrag(dragAmount / stridePx, velocityPxPerSec, stridePx)
                    }
                }
            },
    ) {
        // ① 整栏玻璃
        AbyssGlassSurface(
            backdrop = backdrop,
            shape = CircleShape,
            style = barStyle,
            modifier = Modifier.matchParentSize(),
        ) {}

        // ② 图标副本源（供液滴透镜采样）
        // v0.11.12：与 ③ 同构 —— 标签保留占位但 alpha=0。此前隐藏标签让
        // 副本列高比可见层矮 18dp，透镜采到的图标比真身高 9dp，边缘折射
        // 因此"咬"不到真实字形。
        Row(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer { alpha = 0f }
                .then(if (backdrop != null) Modifier.layerBackdrop(iconsBackdrop) else Modifier)
                .padding(horizontal = BarHorizontalPadding, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(SlotSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { index, item ->
                NavGlyph(
                    item = item,
                    tint = if (index == selectedIndex) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.weight(1f),
                    showLabel = true,
                    labelAlpha = 0f,
                )
            }
        }

        // ③ 可见 Base 层
        Row(
            modifier = Modifier
                .matchParentSize()
                .padding(horizontal = BarHorizontalPadding, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(SlotSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { index, item ->
                val interaction = remember { MutableInteractionSource() }
                val tint = if (index == selectedIndex) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
                NavGlyph(
                    item = item,
                    tint = tint,
                    showLabel = true,
                    modifier = Modifier
                        .weight(1f)
                        .graphicsLayer {
                            val d = abs(motion.visualIndex.value - index)
                            alpha = ((d - 0.5f) / 0.25f).coerceIn(0f, 1f)
                        }
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                        ) { currentOnSelect(index) },
                )
            }
        }

        // ④ 液滴小椭圆
        if (barWidthPx > 0) {
            Box(Modifier.matchParentSize()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .offset { IntOffset(dropletX().roundToInt(), 0) }
                        .width(slotWidthDp)
                        .height(DropletHeight)
                        .graphicsLayer {
                            val stretch = motion.stretch.value
                            val bulb = 1f + motion.press.value * 0.06f
                            scaleX = (1f + stretch * 0.34f) * bulb
                            scaleY = (1f - stretch * 0.10f) * bulb
                        }
                        .clip(CircleShape),
                ) {
                    // 4a 玻璃透镜
                    AbyssGlassSurface(
                        backdrop = lensBackdrop,
                        shape = CircleShape,
                        style = dropletStyle,
                        m3Container = MaterialTheme.colorScheme.surfaceContainerHighest,
                        modifier = Modifier.matchParentSize(),
                    ) {}

                    // 4b 选中色薄膜（FEAT-033：FROSTED palette.dropletIndicatorAlpha
                    // + press*0.08；CLEAR clearIndicatorAlpha + press*0.04，压低
                    // 保证背景文字/图标清晰可读）
                    Box(
                        Modifier
                            .matchParentSize()
                            .graphicsLayer {
                                alpha = indicatorAlpha + motion.press.value * indicatorPressGain
                            }
                            .background(MaterialTheme.colorScheme.primary, CircleShape),
                    )

                    // 4c 放大的图标副本（v0.11.22 重写：逐项绝对定位）
                    // 旧实现用「整栏 Row + translationX = -dropletX」做位移，液滴
                    // 的 x 与图标槽位各自推导，任何一边的 padding / requiredWidth
                    // 口径不一致都会让液滴里显示相邻 tab 的图标（实测滑到仪表盘
                    // 出现插件图标、滑到插件出现设置图标）。现在每个图标直接按
                    // 「自身槽位 - 液滴位置」绝对定位，映射关系只剩一条公式。
                    if (magnify) {
                        Box(Modifier.matchParentSize()) {
                            items.forEachIndexed { index, item ->
                                Box(
                                    modifier = Modifier
                                        .offset {
                                            IntOffset(
                                                (padPx + index * stridePx - dropletX()).roundToInt(),
                                                0,
                                            )
                                        }
                                        .offset(y = (DropletHeight - BarBodyHeight) * 0.5f)
                                        .requiredWidth(slotWidthDp)
                                        .requiredHeight(BarBodyHeight)
                                        .graphicsLayer {
                                            val distance = abs(motion.visualIndex.value - index)
                                            alpha = ((0.62f - distance) / 0.34f).coerceIn(0f, 1f)
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    NavGlyph(
                                        item = item,
                                        tint = MaterialTheme.colorScheme.primary,
                                        // 标签占位、alpha=0：列高与 ③ 一致，图标 y 逐像素对齐
                                        showLabel = true,
                                        labelAlpha = 0f,
                                        iconScale = 1.18f,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }

                    // 4d 边缘渐变光（FEAT-033：FROSTED = FLOW 速度甩光带（现状）；
                    // CLEAR = 静态玻璃高光，光带冻结中心、rim 增益、四角点光）
                    Box(
                        Modifier
                            .matchParentSize()
                            .abyssLiquidRim(
                                motion,
                                mode = rimMode,
                                rimColor = rimColor,
                                glow = edgeGlow,
                            ),
                    )

                    // 4e 液滴轮廓渐变描边（v0.11.22）：与整栏 ① 的边缘渐变高光
                    // 同一色温、同一总闸；关闭时整条不绘制。
                    if (edgeGlow > 0f) {
                        val dropletBorder = remember(edgeColor) {
                            Brush.sweepGradient(
                                0f to edgeColor.copy(alpha = 0f),
                                0.08f to edgeColor.copy(alpha = edgeColor.alpha * 0.9f),
                                0.22f to edgeColor.copy(alpha = 0f),
                                0.5f to edgeColor.copy(alpha = edgeColor.alpha * 0.5f),
                                0.78f to edgeColor.copy(alpha = 0f),
                                0.92f to edgeColor.copy(alpha = edgeColor.alpha * 0.9f),
                                1f to edgeColor.copy(alpha = 0f),
                            )
                        }
                        Box(
                            Modifier
                                .matchParentSize()
                                .clip(CircleShape)
                                .border(1.dp, dropletBorder, CircleShape)
                                .graphicsLayer { alpha = edgeGlow },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NavGlyph(
    item: AbyssNavItem,
    tint: Color,
    modifier: Modifier = Modifier,
    showLabel: Boolean = true,
    iconScale: Float = 1f,
    /**
     * 标签透明度。0 = 保留排版占位但不可见 —— 4c / ② 需要与 ③ 完全同构的
     * 列高才能让图标落在同一 y（隐藏标签会少掉 label 行高，图标整体偏下）。
     */
    labelAlpha: Float = 1f,
) {
    Column(
        modifier = modifier.padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (item.badge != null) {
            BadgedBox(
                badge = {
                    Text(
                        text = item.badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onError,
                        modifier = Modifier
                            .clip(MaterialTheme.shapes.small)
                            .background(MaterialTheme.colorScheme.error)
                            .padding(horizontal = 4.dp),
                    )
                },
            ) {
                GlyphIcon(item, tint, iconScale)
            }
        } else {
            GlyphIcon(item, tint, iconScale)
        }
        if (showLabel) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = item.label,
                style = MaterialTheme.typography.labelMedium,
                color = tint.copy(alpha = tint.alpha * labelAlpha),
            )
        }
    }
}

@Composable
private fun GlyphIcon(item: AbyssNavItem, tint: Color, scale: Float) {
    Icon(
        imageVector = item.icon,
        contentDescription = item.label,
        tint = tint,
        modifier = Modifier
            .size(24.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
    )
}
