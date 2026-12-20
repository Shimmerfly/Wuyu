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
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import dev.ujhhgtg.wekit.activity.settings.wuyu.WuyuVisualPreferences
import dev.ujhhgtg.wekit.ui.content.m3BackdropLayer
import dev.ujhhgtg.wekit.ui.content.rememberMaterial3BlurBackdrop
import dev.ujhhgtg.wekit.ui.content.liquid.lens
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop

val LocalWuyuGlass = staticCompositionLocalOf<LayerBackdrop?> { null }

/** One shared background capture, never a screenshot of the foreground text or of itself. */
@Composable
fun WuyuGlassScene(modifier: Modifier = Modifier.fillMaxSize(), content: @Composable () -> Unit) {
    val palette = MaterialTheme.colorScheme
    val dark = palette.background.luminance() < 0.5f
    val backdrop = rememberMaterial3BlurBackdrop()
    Box(modifier.background(palette.background)) {
        Canvas(Modifier.matchParentSize().m3BackdropLayer(backdrop)) {
            drawRect(Brush.verticalGradient(listOf(palette.surfaceContainerLow, palette.background)))
            fun glow(center: Offset, radius: Float, color: Color) {
                drawCircle(Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), center, radius), radius, center)
            }
            val alpha = if (dark) 0.24f else 0.32f
            glow(Offset(size.width * 0.08f, size.height * 0.2f), size.width * 0.85f, palette.primary.copy(alpha = alpha))
            glow(Offset(size.width * 0.95f, size.height * 0.6f), size.width * 0.9f, palette.tertiary.copy(alpha = alpha))
            glow(Offset(size.width * 0.25f, size.height), size.width * 0.7f, palette.secondary.copy(alpha = alpha))
        }
        CompositionLocalProvider(LocalWuyuGlass provides backdrop, content = content)
    }
}

@Composable
fun Modifier.wuyuGlass(shape: Shape = RoundedCornerShape(24.dp)): Modifier {
    val backdrop = LocalWuyuGlass.current
    val palette = MaterialTheme.colorScheme
    val dark = palette.background.luminance() < 0.5f
    val material = WuyuVisualPreferences.glassMaterial
    val tint = palette.surface.copy(alpha = material.tintAlpha + if (dark) 0.04f else -0.04f)
    val edge = Brush.linearGradient(listOf(
        Color.White.copy(alpha = if (dark) 0.32f else 0.9f),
        palette.outlineVariant.copy(alpha = 0.12f),
        Color.White.copy(alpha = if (dark) 0.1f else 0.58f),
    ))
    val base = shadow(5.dp, shape, ambientColor = palette.primary.copy(alpha = 0.12f))
    val glass = if (backdrop == null) base.background(tint, shape)
    else base.drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = {
            blur(material.blurRadius.dp.toPx(), material.blurRadius.dp.toPx())
            lens(
                refractionHeight = material.refraction.dp.toPx(),
                refractionAmount = material.refraction.dp.toPx() * 0.75f,
            )
        },
        onDrawSurface = {
            drawRect(tint)
            drawRect(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (dark) 0.13f else 0.38f),
                        Color.Transparent,
                    ),
                    endY = size.height * 0.72f,
                ),
            )
        },
    )
    return glass.border(1.dp, edge, shape).clip(shape)
}
