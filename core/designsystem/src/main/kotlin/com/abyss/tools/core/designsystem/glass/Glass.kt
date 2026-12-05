package com.abyss.tools.core.designsystem.glass

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.BackdropEffectScope
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.emptyBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle
import com.kyant.backdrop.shadow.InnerShadow
import com.abyss.tools.core.common.AbyssEdgeTint

/**
 * ═══════════════════════════════════════════════════════════════════
 *  液态玻璃系统（Kyant0/AndroidLiquidGlass vendored 底座）
 * ═══════════════════════════════════════════════════════════════════
 *
 * 业务 UI 禁止直接散落玻璃 API —— 一律经由本包。底层库替换时只改
 * glass 包，业务组件零感知（对齐 Android-Guru-Agent 的 GlassSurface 纪律）。
 *
 * 真实能力分层（诚实声明，禁止冒充）：
 *  - Backdrop 档（backdrop != null 且 API 31+）：真实采样源内容 →
 *    GPU RenderEffect blur →（API 33+）AGSL lens 折射/色散 → 霜面
 *    135°对角渐变 tint（浅色白膜/深色黑膜）→ 三段式边缘 rim →
 *    InnerShadow 厚度定界 + 冷灰外投影。
 *  - M3 卡面档（无源 或 API < 31）：标准 Material 3 卡面
 *    （surfaceContainerHigh 色阶 + 形状阶梯 + 标准阴影），零 GPU 管线。
 *
 * 明暗双档（v0.9.6）：色板由 Theme 注入 [LocalAbyssGlassPalette]，不再
 * 文件级常量硬编码深色值，修 v0.9.5 白天模式底部导航栏近黑 Bug。
 *
 * 采样收敛（v0.8.0）：真实液态玻璃当前仅底栏一处（闸门在 AbyssRoot），
 * 页内玻璃件一律 M3 卡面档。
 *
 * 自嵌套防线（v0.7.2）：vendored 库内建 isRecordingSelf 重入守卫。
 * 成环断路器（v0.7.4）：GlassRecordingGuard 判环拒绝跨源循环。
 * 嵌套深度预算（v0.7.4）：超 MAX_GLASS_NESTING_DEPTH 内层自动降级。
 */

/** 玻璃强度（0.4f 弱 ~ 1.6f 强）：设置页滑杆实时驱动 blur/lens 参数。 */
val LocalGlassIntensity = compositionLocalOf { 1f }

/**
 * 折射色散总开关（FEAT-042 精调面板）：false = 关闭 lens 的彩虹边缘
 * （lens 本体与模糊不受影响）。与逐件 [AbyssGlassStyle.chromaticAberration]
 * 取与（AND）—— 件级关闭 + 全局关闭任一命中即无色散。
 */
val LocalGlassChromatic = compositionLocalOf { true }

/**
 * 边缘光泽系数（0f 无光泽 ~ 1f 默认，FEAT-042 精调面板）：乘进
 * [AbyssGlassStyle.edgeAlpha] —— 0 时玻璃件只剩采样与膜色，适合
 * 低光环境或 OLED 纯黑背景上压发光。
 */
val LocalGlassEdgeGlow = compositionLocalOf { 1f }

/**
 * 玻璃膜浓度（0.1f 极透 ~ 1f 默认，FEAT-042 精调面板）：缩放整栏
 * 135° 对角渐变 tint（白膜/黑膜）的 alpha —— 影响玻璃底色存在感，
 * 不影响模糊/折射/描边。液滴等 solidTint 件不受此系数影响。
 */
val LocalGlassTintOpacity = compositionLocalOf { 1f }

/**
 * 模糊强度系数（v0.11.22 液态玻璃精调）：乘进 [AbyssGlassStyle.blurRadius]，
 * 0.4 = 极简磨砂，1.6 = 浓雾面。与 [LocalGlassIntensity] 相乘后统一夹取。
 */
val LocalGlassBlurScale = compositionLocalOf { 1f }

/**
 * 折射强度系数（v0.11.22 液态玻璃精调）：乘进 lens 的 refractionHeight /
 * refractionAmount，0.4 = 轻微折射，1.6 = 强透镜。只影响边缘带折射，不影响模糊。
 */
val LocalGlassLensScale = compositionLocalOf { 1f }

/**
 * 液滴放大图标开关（v0.11.22）：false 时液滴内不再绘制 1.18× 的放大图标，
 * 只保留玻璃透镜与选中色薄膜（更接近纯 iOS 液滴的观感）。
 */
val LocalGlassDropletMagnify = compositionLocalOf { true }

/** 边缘光色温档位（v0.11.22）：冷白 / 暖金 / 极光。 */
val LocalGlassEdgeTint = compositionLocalOf { AbyssEdgeTint.COLD }

/**
 * 玻璃嵌套深度（v0.7.4）：玻璃件组合树内的层级，根为 0。
 * 供 [AbyssGlassSurface] 计算深度预算 —— 超深内层自动 Frosted。
 */
val LocalGlassNestingDepth = compositionLocalOf { 0 }

/** 玻璃最大嵌套深度（第 0 层 = 顶层玻璃件，可再嵌 2 层）。 */
const val MAX_GLASS_NESTING_DEPTH = 2

/**
 * lens（AGSL RuntimeShader 折射/色散）是否可用：由调用方注入；
 * 单项能力降级使用 runCatching 守卫，v0.9.6 移除跨会话断路器后
 * 默认 true，失败即跳过该项效果不影响进程存活。
 */
val LocalGlassLensEnabled = compositionLocalOf { true }

@Composable
fun rememberAbyssBackdrop(): LayerBackdrop = rememberLayerBackdrop()

fun Modifier.abyssBackdropSource(backdrop: LayerBackdrop): Modifier =
    layerBackdrop(backdrop)

/**
 * 玻璃样式参数集（真实采样档的单一调节面 —— 模糊 / 折射 / 受光）。
 * v0.9.6：移除硬编码 `tint`/`edgeColor`/`innerShadowColor`/`elevation`
 * 默认值，改为从 [AbyssGlassPalette] 读；留 blur/lens 等强度参数。
 */
data class AbyssGlassStyle(
    val blurRadius: Dp = 14.dp,
    /**
     * 模糊开关（FEAT-033）：false = Clear 档 —— effects 链整段跳过
     * vibrancy() + blur()（0 半径仍可能产生一次 GPU pass，故用布尔契约
     * 而非 blurRadius = 0 「隐式关模糊」），背景像素不被模糊、不被饱和度
     * 增强；lens / highlight / innerShadow / shadow 不受影响。
     */
    val blurEnabled: Boolean = true,
    val lensHeight: Dp = 2.dp,
    val lensAmount: Dp = 10.dp,
    val chromaticAberration: Boolean = true,
    val edgeAlpha: Float = 0.9f,
    /** 覆写 tint（null 则用 palette 默认渐变；液滴等小胶囊传单色） */
    val solidTint: Color? = null,
)

/**
 * 统一玻璃容器。用法：
 * ```
 * val backdrop = rememberAbyssBackdrop()
 * Box(Modifier.fillMaxSize()) {
 *     Content(Modifier.abyssBackdropSource(backdrop))
 *     AbyssGlassSurface(backdrop, Modifier.align(Alignment.BottomCenter)) { ... }
 * }
 * ```
 */
@Composable
fun AbyssGlassSurface(
    modifier: Modifier = Modifier,
    backdrop: Backdrop? = null,
    shape: Shape = MaterialTheme.shapes.extraLarge,
    style: AbyssGlassStyle = AbyssGlassStyle(),
    /** M3 卡面档容器色覆写（缺省 surfaceContainerHigh） */
    m3Container: Color? = null,
    content: @Composable () -> Unit,
) {
    val intensity = LocalGlassIntensity.current
    val blurScale = LocalGlassBlurScale.current
    val lensScale = LocalGlassLensScale.current
    val nestingDepth = LocalGlassNestingDepth.current
    val lensEnabled = LocalGlassLensEnabled.current
    val chromatic = LocalGlassChromatic.current
    val edgeGlow = LocalGlassEdgeGlow.current
    val tintOpacity = LocalGlassTintOpacity.current
    val edgeTint = LocalGlassEdgeTint.current
    val palette = LocalAbyssGlassPalette.current
    val edgeColor = resolveEdgeColor(palette, edgeTint)
    val canRender = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val canSampleLive = canRender && nestingDepth < MAX_GLASS_NESTING_DEPTH
    val hasLiveSource = backdrop != null && canSampleLive

    // ── M3 卡面档
    if (!hasLiveSource) {
        Surface(
            modifier = modifier,
            shape = shape,
            color = m3Container ?: MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 1.dp,
        ) {
            CompositionLocalProvider(LocalGlassNestingDepth provides nestingDepth + 1) {
                content()
            }
        }
        return
    }

    val effectiveBackdrop: Backdrop = backdrop ?: emptyBackdrop()

    val shapeBlock = remember(shape) { { shape } }

    val effectsBlock: BackdropEffectScope.() -> Unit = remember(
        style, intensity, blurScale, lensScale, lensEnabled, chromatic,
    ) {
        {
            // OEM RenderEffect/AGSL 差异防御：单项失败降级为无该效果，
            // 组合树与进程存活优先（runCatching 单项守卫）。
            // FEAT-033（Clear 档）：blurEnabled = false 时整段跳过 vibrancy
            // + blur —— 背景像素不被模糊、不被饱和度增强；lens 保留供边缘
            // 带折射（仅边缘带，中心区域清晰）。
            // FEAT-042：色散与件级开关取与（件级 CLEAR/FROSTED 自定义优先保留）。
            if (style.blurEnabled) {
                runCatching { vibrancy() }
                runCatching { blur((style.blurRadius * intensity * blurScale).toPx()) }
            }
            if (style.lensHeight > 0.dp && lensEnabled) {
                runCatching {
                    lens(
                        refractionHeight = (style.lensHeight * intensity * lensScale).toPx(),
                        refractionAmount = (style.lensAmount * intensity * lensScale).toPx(),
                        chromaticAberration = style.chromaticAberration && chromatic,
                    )
                }
            }
        }
    }

    val highlightBlock = remember(style, palette, edgeGlow, edgeColor) {
        {
            Highlight(
                width = 0.8.dp,
                blurRadius = 1.2.dp,
                alpha = (style.edgeAlpha * edgeGlow).coerceIn(0f, 1f),
                style = HighlightStyle.Plain(
                    color = edgeColor,
                    blendMode = palette.highlightBlendMode,
                ),
            )
        }
    }

    val innerShadowBlock = remember(palette) {
        {
            InnerShadow(
                radius = 6.dp,
                offset = DpOffset(0.dp, 3.dp),
                color = palette.innerShadowColor,
                alpha = 1f,
            )
        }
    }

    val surfaceBlock: DrawScope.() -> Unit = remember(
        style, palette, tintOpacity, edgeGlow, edgeColor,
    ) {
        {
            val tint = style.solidTint
            if (tint != null) {
                // 液滴等小胶囊：单色填充（FEAT-042 膜浓度只管整栏渐变，
                // 液滴膜白纱/黑纱已是极低 alpha，再缩就没了）
                drawRect(tint)
            } else {
                // 整栏：135°对角渐变填充（iOS 26 液态玻璃白膜/黑膜）；
                // FEAT-042：膜浓度系数缩放渐变两端 alpha（0.1 = 极透玻璃）
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            palette.barTintStart.copy(alpha = palette.barTintStart.alpha * tintOpacity),
                            palette.barTintEnd.copy(alpha = palette.barTintEnd.alpha * tintOpacity),
                        ),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height),
                    ),
                )
                // 顶部 1px 三段式 rim：左暗-中亮-右暗（模拟顶部受光）。
                // v0.11.12：这条光带此前不受任何开关约束（Slider 归零只压
                // Highlight）—— 现在与 Highlight / 液滴边缘流光同受
                // LocalGlassEdgeGlow 总闸控制，0 时整条不绘制。
                val rimHeightPx = 1.dp.toPx()
                val rimWidth = size.width
                if (rimWidth > 0f && edgeGlow > 0f) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                edgeColor.copy(alpha = 0f),
                                edgeColor.copy(alpha = edgeColor.alpha * edgeGlow),
                                edgeColor.copy(alpha = 0f),
                            ),
                            startX = rimWidth * 0.1f,
                            endX = rimWidth * 0.9f,
                        ),
                        size = Size(rimWidth, rimHeightPx),
                    )
                    // v0.11.22：真正的「边缘渐变高光」—— 沿胶囊轮廓扫一圈
                    // 渐变描边（左上与右下各一段受光，中间渐隐），让开关
                    // 关闭时整条渐变边光与 1px 顶 rim 一起消失。
                    val outline = shape.createOutline(size, layoutDirection, this)
                    val borderBrush = Brush.sweepGradient(
                        0f to edgeColor.copy(alpha = 0f),
                        0.06f to edgeColor.copy(alpha = edgeColor.alpha * 0.85f),
                        0.16f to edgeColor.copy(alpha = 0f),
                        0.42f to edgeColor.copy(alpha = 0f),
                        0.50f to edgeColor.copy(alpha = edgeColor.alpha * 0.55f),
                        0.58f to edgeColor.copy(alpha = 0f),
                        0.84f to edgeColor.copy(alpha = 0f),
                        0.94f to edgeColor.copy(alpha = edgeColor.alpha * 0.85f),
                        1f to edgeColor.copy(alpha = 0f),
                        center = Offset(size.width * 0.5f, size.height * 0.5f),
                    )
                    drawOutline(
                        outline = outline,
                        brush = borderBrush,
                        style = Stroke(width = 1.4.dp.toPx()),
                        alpha = edgeGlow,
                    )
                }
            }
        }
    }

    Box(
        modifier = modifier
            .shadow(
                elevation = 12.dp,
                shape = shape,
                clip = false,
                ambientColor = palette.ambientShadowColor,
                spotColor = palette.spotShadowColor,
            )
            .graphicsLayer {
                this.shape = shape
                this.clip = true
            }
            .drawBackdrop(
                backdrop = effectiveBackdrop,
                shape = shapeBlock,
                effects = effectsBlock,
                highlight = highlightBlock,
                shadow = { null },
                innerShadow = innerShadowBlock,
                onDrawSurface = surfaceBlock,
            ),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalGlassNestingDepth provides nestingDepth + 1) {
            content()
        }
    }
}

/**
 * 边缘光颜色解析（v0.11.22）：按色温档位覆写 palette 的 rim 色，alpha 沿用
 * palette（明暗双档的受光强度不变，只换色相）。
 */
internal fun resolveEdgeColor(palette: AbyssGlassPalette, tint: AbyssEdgeTint): Color = when (tint) {
    AbyssEdgeTint.COLD -> palette.rimColor
    AbyssEdgeTint.WARM -> Color(0xFFFFC98A).copy(alpha = palette.rimColor.alpha)
    AbyssEdgeTint.AURORA -> Color(0xFF7DD8FF).copy(alpha = palette.rimColor.alpha)
}
