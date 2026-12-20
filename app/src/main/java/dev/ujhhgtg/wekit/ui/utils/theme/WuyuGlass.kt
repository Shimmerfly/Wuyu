package dev.ujhhgtg.wekit.ui.utils.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.DpOffset
import dev.ujhhgtg.wekit.ui.content.liquid.InnerShadow
import dev.ujhhgtg.wekit.ui.content.liquid.innerShadow
import dev.ujhhgtg.wekit.ui.content.liquid.vibrancy
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import dev.ujhhgtg.wekit.activity.settings.wuyu.GlassControl
import dev.ujhhgtg.wekit.activity.settings.wuyu.WuyuVisualPreferences as Visuals
import dev.ujhhgtg.wekit.ui.content.liquid.lens
import dev.ujhhgtg.wekit.ui.content.m3BackdropLayer
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.shader.isRenderEffectSupported
import kotlin.math.sin

val LocalGlassScene = compositionLocalOf { false }
val LocalWuyuGlass = staticCompositionLocalOf<Backdrop?> { null }

/** The ambient plane never records its own cards. Only scrolling invalidates its parallax. */
@Composable
fun WuyuGlassScene(modifier: Modifier = Modifier.fillMaxSize(), floating: Boolean = false, content: @Composable () -> Unit) {
    val palette = MaterialTheme.colorScheme
    val dark = palette.background.luminance() < 0.5f
    val backdrop = if (!Visuals.economy && isRenderEffectSupported()) rememberLayerBackdrop() else null
    val motion = if (Visuals.economy) 0f else Visuals[GlassControl.MOTION] / 100f
    val distance = remember { mutableFloatStateOf(0f) }
    val parallax = remember(motion) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (motion > 0f && consumed.y != 0f) distance.floatValue += consumed.y
                return Offset.Zero
            }
        }
    }
    val backdropShape = RoundedCornerShape(if (floating) 30.dp else 0.dp)
    Box(modifier.clip(backdropShape).nestedScroll(parallax)) {
        Canvas(Modifier.matchParentSize().m3BackdropLayer(backdrop)) {
            if (!floating) drawRect(Brush.verticalGradient(listOf(palette.surfaceContainerLow, palette.background)))
            else drawRect(palette.surface.copy(alpha = if (backdrop == null) 0.95f else 0.78f))
            val drift = sin(distance.floatValue / 340.dp.toPx()) * motion * size.width * 0.25f
            fun bloom(x: Float, y: Float, radius: Float, color: Color, strength: Float) {
                val center = Offset(size.width * x, size.height * y + drift * (x - 0.5f) * 2f)
                val r = size.width * radius
                drawCircle(Brush.radialGradient(listOf(color.copy(alpha = strength),
                    color.copy(alpha = 0f)), center, r), r, center)
            }
            val intensity = if (dark) 0.22f else 0.28f
            bloom(0.02f, 0.12f, 0.76f, palette.primary, intensity)
            bloom(0.96f, 0.42f, 0.60f, palette.tertiary, intensity)
            bloom(0.16f, 0.78f, 0.61f, palette.secondary, intensity * 0.8f)
            bloom(0.82f, 1.03f, 0.55f, palette.primary, intensity * 0.7f)
            // Curved boundaries give the lens something to refract even on a short page.
            // Never capture the glass panel itself in the underlying layer.
            if (backdrop != null && !floating) {
                repeat(3) { i ->
                    val w = size.width
                    val y = size.height * (0.12f + i * 0.36f) + drift * (if (i == 1) -0.52f else 0.75f)
                    val bend = w * (if (i == 1) -0.36f else 0.36f)
                    val arc = Path().apply {
                        moveTo(-0.1f * w, y + bend * 0.48f)
                        cubicTo(0.36f * w, y + bend, 0.62f * w, y - bend, 1.1f * w, y)
                    }
                    val hue = if (i == 1) palette.tertiary else palette.primary
                    drawPath(arc, Brush.horizontalGradient(listOf(Color.Transparent,
                        hue.copy(alpha = if (dark) 0.15f else 0.19f), Color.Transparent)),
                        style = Stroke(width = w * 0.16f))
                    drawPath(arc, Color.White.copy(alpha = if (dark) 0.09f else 0.42f),
                        style = Stroke(width = 1.2.dp.toPx()))
                }
            }
        }
        CompositionLocalProvider(LocalGlassScene provides true, LocalWuyuGlass provides backdrop, content = content)
    }
}

@Composable
fun Modifier.wuyuGlass(
    shape: Shape = RoundedCornerShape(Visuals[GlassControl.RADIUS].dp),
    backdrop: Backdrop? = LocalWuyuGlass.current,
    overContent: Boolean = false,
): Modifier {
    val palette = MaterialTheme.colorScheme
    val dark = palette.background.luminance() < 0.5f
    val light = Visuals[GlassControl.LIGHT] / 100f
    val radius = Visuals[GlassControl.BLUR]
    val lensSize = Visuals[GlassControl.LENS]
    val refract = !Visuals.economy && backdrop != null && isRenderEffectSupported()
    val alpha = 1f - Visuals[GlassControl.TRANSPARENCY] / 100f
    // Keep message text from showing through labels when hardware blur is unavailable.
    val opacity = when {
        overContent && (!refract || radius < 4) -> maxOf(alpha, 0.88f)
        overContent -> maxOf(alpha, if (dark) 0.54f else 0.38f)
        !refract -> maxOf(alpha, if (dark) 0.78f else 0.65f)
        else -> alpha + if (dark) 0.08f else 0f
    }
    val tint = (if (dark) palette.surface else Color.White).copy(alpha = opacity.coerceIn(0f, 1f))
    val rim = Brush.linearGradient(listOf(
        Color.White.copy(alpha = light * if (dark) 0.58f else 1f),
        palette.outlineVariant.copy(alpha = light * 0.13f),
        Color.White.copy(alpha = light * if (dark) 0.24f else 0.78f),
    ))
    val base = shadow(if (Visuals.economy) 0.dp else Visuals[GlassControl.SHADOW].dp, shape,
        clip = false, ambientColor = palette.primary.copy(alpha = 0.14f),
        spotColor = Color.Black.copy(alpha = 0.13f))
    val layer = if (!refract) base.background(tint, shape)
    else base.drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = {
            if (radius > 0) {
                vibrancy()
                blur(radius.dp.toPx(), radius.dp.toPx())
            }
            if (lensSize > 0) lens(
                refractionHeight = (lensSize + 3).dp.toPx(),
                refractionAmount = lensSize.dp.toPx() * 0.75f,
                depthEffect = true,
                chromaticAberration = light * 0.10f,
            )
        },
        onDrawSurface = {
            drawRect(tint)
            drawRect(Brush.verticalGradient(listOf(
                Color.White.copy(alpha = light * if (dark) 0.12f else 0.31f),
                Color.Transparent,
                Color.White.copy(alpha = light * 0.055f),
            )))
        },
    )
    val edge = if (refract && lensSize > 0 && light > 0f) {
        Modifier.innerShadow(shape) {
            InnerShadow(radius = 5.dp, offset = DpOffset(0.dp, 1.5.dp),
                color = Color.White.copy(alpha = light * if (dark) 0.19f else 0.48f))
        }
    } else Modifier
    return layer.then(edge).border(1.dp, rim, shape).clip(shape)
}
