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
import dev.ujhhgtg.wekit.ui.content.rememberMaterial3BlurBackdrop
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.shader.isRenderEffectSupported
import kotlin.math.sin

val LocalWuyuGlass = staticCompositionLocalOf<Backdrop?> { null }

/** The ambient plane never records its own cards. Only scrolling invalidates its parallax. */
@Composable
fun WuyuGlassScene(modifier: Modifier = Modifier.fillMaxSize(), content: @Composable () -> Unit) {
    val palette = MaterialTheme.colorScheme
    val dark = palette.background.luminance() < 0.5f
    val backdrop = rememberMaterial3BlurBackdrop(!Visuals.economy)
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
    Box(modifier.background(palette.background).nestedScroll(parallax)) {
        Canvas(Modifier.matchParentSize().m3BackdropLayer(backdrop)) {
            drawRect(Brush.verticalGradient(listOf(palette.surfaceContainerLow, palette.background)))
            val drift = sin(distance.floatValue / 340.dp.toPx()) * motion * size.width * 0.25f
            fun bloom(x: Float, y: Float, radius: Float, color: Color, strength: Float) {
                val center = Offset(size.width * x, size.height * y + drift * (x - 0.5f) * 2f)
                val r = size.width * radius
                drawCircle(Brush.radialGradient(listOf(color.copy(alpha = strength),
                    color.copy(alpha = 0f)), center, r), r, center)
            }
            val intensity = if (dark) 0.29f else 0.36f
            bloom(0.02f, 0.12f, 0.76f, palette.primary, intensity)
            bloom(0.96f, 0.42f, 0.60f, palette.tertiary, intensity)
            bloom(0.16f, 0.78f, 0.61f, palette.secondary, intensity * 0.8f)
            bloom(0.82f, 1.03f, 0.55f, palette.primary, intensity * 0.7f)
        }
        CompositionLocalProvider(LocalWuyuGlass provides backdrop, content = content)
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
        else -> alpha + if (dark) 0.06f else 0f
    }
    val tint = (if (dark) palette.surface else Color.White).copy(alpha = opacity)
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
            if (radius > 0) blur(radius.dp.toPx(), radius.dp.toPx())
            if (lensSize > 0) lens(
                refractionHeight = (lensSize + 3).dp.toPx(),
                refractionAmount = lensSize.dp.toPx() * 0.75f,
                depthEffect = true,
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
    return layer.border(0.85.dp, rim, shape).clip(shape)
}
