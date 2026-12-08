package com.nimaa.hidara.ui.components

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Frosted glass, as in iOS: a bar or button that shows what scrolls under it,
 * blurred, brightened in colour and tinted dark, with a thin bright rim.
 *
 * The page under the glass draws itself into a [GlassBackdrop] once
 * ([glassSource]); each glass surface ([glass]) then draws that same recording
 * again, shifted to where the surface sits, through a blur. The recording is
 * drawn by reference, so as the page scrolls the glass follows on the render
 * thread without anything recomposing. A surface must never sit inside the
 * source it samples, or it would sample itself.
 *
 * Blur needs Android 12. Before that the glass is a plain, more opaque tint.
 */
@Stable
class GlassBackdrop internal constructor(internal val layer: GraphicsLayer) {
    internal var origin by mutableStateOf(Offset.Zero)
    internal var recorded by mutableStateOf(false)
}

@Composable
fun rememberGlassBackdrop(): GlassBackdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { GlassBackdrop(layer) }
}

/** The app's page area, which the tab bar and mini player sample. */
val LocalGlass = staticCompositionLocalOf<GlassBackdrop?> { null }

val GlassSupported: Boolean get() = Build.VERSION.SDK_INT >= 31 && !com.nimaa.hidara.ui.theme.Lite.on

/** Record this content for the glass above it, and draw it as usual. */
fun Modifier.glassSource(backdrop: GlassBackdrop?): Modifier =
    if (backdrop == null || !GlassSupported) this
    else this
        .onGloballyPositioned { backdrop.origin = it.positionInRoot() }
        .drawWithContent {
            backdrop.layer.record { this@drawWithContent.drawContent() }
            backdrop.recorded = true
            drawLayer(backdrop.layer)
        }

/** How a glass surface looks. */
data class GlassStyle(
    /** Laid over the blur; mostly what decides how dark the glass is. */
    val tint: Color,
    /** Used instead when there's no blur to show (before Android 12). */
    val fallback: Color,
    val blur: Dp = 24.dp,
    /** Colour boost of what shows through; iOS glass is livelier than what's under it. */
    val saturation: Float = 1.7f,
    val rim: Boolean = true,
    /**
     * How far the picture bends where the glass is thick, at its edge (a lens: what's under the
     * rim is pulled in and split a little into colours). Android 13 and later; 0 for flat glass.
     */
    val refract: Dp = 0.dp,
    /** How far in from the edge the lens reaches. */
    val lensDepth: Dp = 16.dp,
    /** Light across the top of the surface, as on a pane of glass facing a window. */
    val sheen: Float = 0.12f,
) {
    companion object {
        /** Bars and the tab pill. */
        val Bar = GlassStyle(
            tint = Color(0xFF1C1C1E).copy(alpha = 0.40f), fallback = Color(0xF21C1C1E),
            blur = 22.dp, saturation = 1.9f, refract = 11.dp, lensDepth = 18.dp, sheen = 0.14f,
        )
        /** Round buttons floating over artwork: lighter, so they read on dark covers too. */
        val Button = GlassStyle(
            tint = Color(0xFF3A3A3C).copy(alpha = 0.30f), fallback = Color(0xCC3A3A3C),
            blur = 16.dp, saturation = 1.9f, refract = 7.dp, lensDepth = 12.dp, sheen = 0.16f,
        )
        /** The top bar once a page scrolls under it. */
        val TopBar = GlassStyle(tint = Color(0xFF000000).copy(alpha = 0.50f), fallback = Color(0xF20A0A0A), blur = 30.dp, saturation = 1.8f, rim = false, sheen = 0f)
    }

    /** The same glass for the light appearance: frosted white instead of smoked. */
    fun light(): GlassStyle = copy(
        tint = Color.White.copy(alpha = (tint.alpha + 0.3f).coerceAtMost(0.82f)),
        fallback = Color(0xF2F7F7FA),
        saturation = 1.4f,
        sheen = 0f,
    )
}

fun Modifier.glass(backdrop: GlassBackdrop?, shape: Shape, style: GlassStyle = GlassStyle.Bar, alpha: () -> Float = { 1f }): Modifier = composed {
    @Suppress("NAME_SHADOWING")
    val style = if (com.nimaa.hidara.ui.theme.LocalHidaraColors.current.isLight) remember(style) { style.light() } else style
    val blurLayer = rememberGraphicsLayer()
    var at by remember { mutableStateOf(Offset.Zero) }
    val blurs = backdrop != null && GlassSupported
    val lens = remember { Lens() }
    this
        .onGloballyPositioned { at = it.positionInRoot() }
        .drawBehind {
            val a = alpha().coerceIn(0f, 1f)
            if (a <= 0f) return@drawBehind
            val outline = shape.createOutline(size, layoutDirection, this)
            val path = Path().apply { addOutline(outline) }
            clipPath(path) {
                if (blurs && backdrop!!.recorded) {
                    val radius = style.blur.toPx()
                    if (Build.VERSION.SDK_INT >= 33 && style.refract.value > 0f) {
                        val corner = (shape as? androidx.compose.foundation.shape.CornerBasedShape)?.topStart?.toPx(size, this) ?: (minOf(size.width, size.height) / 2f)
                        blurLayer.renderEffect = lens.effect(size.width, size.height, corner, style.lensDepth.toPx(), style.refract.toPx(), radius, style.saturation)
                    } else if (Build.VERSION.SDK_INT >= 31) {
                        blurLayer.renderEffect = frost(radius, style.saturation)
                    }
                    blurLayer.alpha = a
                    blurLayer.record {
                        translate(backdrop.origin.x - at.x, backdrop.origin.y - at.y) { drawLayer(backdrop.layer) }
                    }
                    drawLayer(blurLayer)
                    drawRect(style.tint, alpha = a)
                    if (style.sheen > 0f) {
                        // Light from above: brightest at the top edge, gone by the middle
                        drawRect(
                            Brush.verticalGradient(0f to Color.White.copy(alpha = style.sheen * a), 0.55f to Color.Transparent),
                        )
                    }
                } else {
                    drawRect(style.fallback, alpha = a)
                }
            }
            if (style.rim) {
                // Light catching the top-left edge and, more faintly, the bottom-right
                drawPath(
                    path,
                    Brush.linearGradient(
                        0f to Color.White.copy(alpha = 0.42f * a),
                        0.4f to Color.White.copy(alpha = 0.06f * a),
                        0.7f to Color.White.copy(alpha = 0.04f * a),
                        1f to Color.White.copy(alpha = 0.24f * a),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height),
                    ),
                    style = Stroke(width = 1.2.dp.toPx()),
                )
                // And a soft second line just inside it, where the glass's thickness would show
                clipPath(path) {
                    drawPath(
                        path,
                        Brush.verticalGradient(0f to Color.White.copy(alpha = 0.10f * a), 0.5f to Color.Transparent, 1f to Color.White.copy(alpha = 0.05f * a)),
                        style = Stroke(width = 4.dp.toPx()),
                    )
                }
            }
        }
}

private val frosts = HashMap<Pair<Int, Int>, androidx.compose.ui.graphics.RenderEffect>()

/** Blur plus a saturation boost, cached per size. */
@androidx.annotation.RequiresApi(31)
private fun frost(radius: Float, saturation: Float): androidx.compose.ui.graphics.RenderEffect {
    val key = radius.toInt() to (saturation * 100).toInt()
    return frosts.getOrPut(key) {
        val blur = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
        val matrix = ColorMatrix().apply { setSaturation(saturation) }
        RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(matrix), blur).asComposeRenderEffect()
    }
}

/**
 * The glass lens: near the edge of a surface the picture under it is pulled inward and its
 * colours parted a touch, as through the thick rim of a pane of glass; in the middle it lies
 * flat. A small shader run over the blurred recording (Android 13+), made once per surface
 * and size.
 */
private class Lens {
    private var key = ""
    private var cached: androidx.compose.ui.graphics.RenderEffect? = null
    private var shader: android.graphics.RuntimeShader? = null

    @androidx.annotation.RequiresApi(33)
    fun effect(width: Float, height: Float, corner: Float, depth: Float, strength: Float, blur: Float, saturation: Float): androidx.compose.ui.graphics.RenderEffect {
        val next = "$width|$height|$corner|$depth|$strength|$blur|$saturation"
        cached?.let { if (key == next) return it }
        val shader = shader ?: android.graphics.RuntimeShader(LENS_AGSL).also { shader = it }
        shader.setFloatUniform("size", width, height)
        shader.setFloatUniform("radius", corner)
        shader.setFloatUniform("depth", depth)
        shader.setFloatUniform("strength", strength)
        val soften = RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP)
        val matrix = ColorMatrix().apply { setSaturation(saturation) }
        val coloured = RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(matrix), soften)
        val bent = RenderEffect.createChainEffect(RenderEffect.createRuntimeShaderEffect(shader, "content"), coloured)
        return bent.asComposeRenderEffect().also { cached = it; key = next }
    }
}

private const val LENS_AGSL = """
uniform shader content;
uniform float2 size;
uniform float radius;
uniform float depth;
uniform float strength;

float inside(float2 p) {
    float2 halfSize = size * 0.5;
    float2 q = abs(p - halfSize) - halfSize + radius;
    return -(min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - radius);
}

half4 main(float2 coord) {
    float d = inside(coord);
    float t = clamp(1.0 - d / depth, 0.0, 1.0);
    float2 toCentre = size * 0.5 - coord;
    float2 dir = toCentre / max(length(toCentre), 1.0);
    // Strongest right at the edge, easing to nothing at the depth
    float bend = t * t * strength;
    float2 shift = dir * bend;
    half r = content.eval(coord + shift * 0.9).r;
    half g = content.eval(coord + shift).g;
    half b = content.eval(coord + shift * 1.15).b;
    half a = content.eval(coord + shift).a;
    return half4(r, g, b, a);
}
"""
