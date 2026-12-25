package dev.ujhhgtg.wekit.ui.utils.theme

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import dev.ujhhgtg.wekit.R
import kotlin.math.roundToInt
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import top.yukonga.miuix.kmp.blur.isRuntimeShaderSupported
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
import dev.ujhhgtg.wekit.activity.settings.wuyu.WuyuGlassMaterial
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

// One decoded, density-independent image per scene. The preview reuses it; it never
// takes a screenshot of the host, and no view is drawn into a software canvas.
val LocalLake = staticCompositionLocalOf<ImageBitmap?> { null }

fun DrawScope.drawLake(bitmap: ImageBitmap, drift: Float = 0f, focus: Float = 0.23f) {
    val pad = 20.dp.toPx()
    val scale = maxOf(size.width / bitmap.width, (size.height + 2 * pad) / bitmap.height)
    val width = (bitmap.width * scale).roundToInt()
    val height = (bitmap.height * scale).roundToInt()
    val left = (size.width - width) * 0.5f
    val top = -pad - (height - size.height - 2 * pad) * focus + drift.coerceIn(-pad, pad)
    drawImage(bitmap, dstOffset = IntOffset(left.roundToInt(), top.roundToInt()), dstSize = IntSize(width, height))
}

/** The ambient plane never records its own cards. Only scrolling invalidates its parallax. */
@Composable
fun WuyuGlassScene(modifier: Modifier = Modifier.fillMaxSize(), floating: Boolean = false, content: @Composable () -> Unit) {
    val palette = MaterialTheme.colorScheme
    val dark = palette.background.luminance() < 0.5f
    val backdrop = if (!Visuals.economy && LocalView.current.isHardwareAccelerated && isRenderEffectSupported()) rememberLayerBackdrop() else null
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
    val lake = if (Visuals.lake && !floating) {
        ImageBitmap.imageResource(if (dark) R.drawable.wuyu_lake_night else R.drawable.wuyu_lake_day)
    } else null
    val backdropShape = RoundedCornerShape(if (floating) 30.dp else 0.dp)
    Box(modifier.clip(backdropShape).nestedScroll(parallax)) {
        Canvas(Modifier.matchParentSize().m3BackdropLayer(backdrop)) {
            if (lake != null) {
                drawLake(lake, sin(distance.floatValue / 300.dp.toPx()) * 20.dp.toPx() * motion)
                // A little lift in the tree line keeps dark foreground text legible in daylight.
                if (!dark) drawRect(Brush.verticalGradient(listOf(
                    Color.Transparent, Color.White.copy(alpha = 0.05f), Color.White.copy(alpha = 0.27f)
                )))
                return@Canvas
            }
            if (!floating) drawRect(Brush.verticalGradient(listOf(palette.surfaceContainerLow, palette.background)))
            else drawRect(palette.surface.copy(alpha = if (backdrop == null) 0.96f else 0.62f))
            val drift = sin(distance.floatValue / 340.dp.toPx()) * motion * size.width * 0.25f
            fun bloom(x: Float, y: Float, radius: Float, color: Color, strength: Float) {
                val center = Offset(size.width * x, size.height * y + drift * (x - 0.5f) * 2f)
                val r = size.width * radius
                drawCircle(Brush.radialGradient(listOf(color.copy(alpha = strength),
                    color.copy(alpha = 0f)), center, r), r, center)
            }
            // A cool and warm ribbon share one continuous plane, not a separate
            // gradient on each row. Fine ridges remain visible outside the glass.
            val intensity = if (dark) 0.38f else 0.41f
            bloom(0.06f, 0.17f, 0.88f, palette.primary, intensity)
            bloom(0.96f, 0.55f, 0.74f, palette.tertiary, intensity)
            bloom(0.18f, 0.94f, 0.71f, palette.secondary, intensity * 0.82f)
            if (backdrop != null) {
                val w = size.width
                val h = size.height
                repeat(if (floating) 1 else 2) { i ->
                    val y = h * (if (floating) 0.48f else 0.23f + 0.54f * i) + drift * (if (i == 0) 1f else -0.7f)
                    val ink = if (i == 0) palette.primary else palette.tertiary
                    val turn = if (i == 0) 1f else -1f
                    val band = Brush.horizontalGradient(listOf(
                        ink.copy(alpha = 0.22f), palette.tertiary.copy(alpha = 0.07f), ink.copy(alpha = 0.32f)
                    ))
                    repeat(5) { line ->
                        val baseline = y + (line - 2) * 9.dp.toPx()
                        val path = Path().apply {
                            moveTo(-0.12f * w, baseline + w * turn * 0.21f)
                            cubicTo(w * 0.36f, baseline - w * turn * 0.55f,
                                w * 0.54f, baseline + w * turn * 0.61f, w * 1.12f, baseline - w * turn * 0.26f)
                        }
                        if (line == 2) drawPath(path, band, style = Stroke(width = w * 0.19f))
                        drawPath(path, Color.White.copy(alpha = if (dark) 0.13f else 0.50f),
                            style = Stroke(width = if (line == 2) 2.dp.toPx() else 0.85.dp.toPx()))
                    }
                }
            }
        }
        CompositionLocalProvider(LocalGlassScene provides true, LocalLake provides lake, LocalWuyuGlass provides backdrop, content = content)
    }
}

@Composable
fun Modifier.wuyuGlass(
    shape: Shape = RoundedCornerShape(Visuals[GlassControl.RADIUS].dp),
    backdrop: Backdrop? = LocalWuyuGlass.current,
    overContent: Boolean = false,
    interaction: Offset = Offset.Unspecified,
    pressed: Float = 0f,
    ink: Boolean = false,
): Modifier {
    val palette = MaterialTheme.colorScheme
    val dark = palette.background.luminance() < 0.5f
    val liquid = Visuals.glassMaterial == WuyuGlassMaterial.LIQUID && !Visuals.economy
    val light = Visuals[GlassControl.LIGHT] / 100f
    val radius = Visuals[GlassControl.BLUR]
    val lensSize = Visuals[GlassControl.LENS]
    val fx = !Visuals.economy && backdrop != null && LocalView.current.isHardwareAccelerated && isRenderEffectSupported()
    val refract = fx && lensSize > 0 && isRuntimeShaderSupported()
    val pressure = pressed.coerceIn(0f, 1f)
    val alpha = 1f - Visuals[GlassControl.TRANSPARENCY] / 100f
    // Give scrolling text extra separation only when the sampling plane cannot
    // obscure it. A scenic background is not another list of text.
    val scenic = LocalLake.current != null
    val opacity = when {
        ink -> (0.17f + alpha * 0.59f).coerceAtMost(0.75f)
        overContent && (!fx || radius < 4) -> maxOf(alpha, 0.82f)
        !fx -> maxOf(alpha, if (dark) 0.68f else 0.60f)
        overContent -> 0.32f + alpha * 0.58f
        scenic -> (if (dark) 0.24f else 0.22f) + alpha * 0.79f
        else -> alpha + if (dark) 0.06f else 0f
    }
    val tint = when {
        ink -> Color(0xff003449)
        scenic && dark -> Color(0xff071f37)
        scenic -> Color(0xfff3ffff)
        dark -> palette.surface
        else -> Color.White
    }.copy(alpha = opacity.coerceIn(0f, 1f))
    // Two opposing highlights travel with the pointer. Disabled motion keeps a static rim.
    val pivot = if (interaction.isSpecified) interaction else Offset.Zero
    val shift = (pivot.x / 1200f).coerceIn(-0.14f, 0.14f) * pressure
    val rim = Brush.linearGradient(
        0f to Color.White.copy(alpha = light * if (dark) 0.66f else 1f),
        (0.29f + shift) to palette.outlineVariant.copy(alpha = light * 0.10f),
        (0.47f + shift) to Color.White.copy(alpha = light * if (liquid) 0.62f else 0.34f),
        0.76f to palette.primary.copy(alpha = light * 0.15f),
        1f to Color.White.copy(alpha = light * if (dark) 0.34f else 0.86f),
    )
    val base = shadow(if (Visuals.economy) 0.dp else Visuals[GlassControl.SHADOW].dp, shape,
        clip = false, ambientColor = palette.primary.copy(alpha = 0.14f),
        spotColor = Color.Black.copy(alpha = 0.13f))
    // Both passes sample the same earlier layer. Never blur the labels, or feed
    // the blurred centre back into the lens (which erases the refracted contour).
    val frosted = if (!fx) base else base.drawBackdrop(
        backdrop = backdrop, shape = { shape },
        effects = {
            if (radius > 0) {
                vibrancy()
                blur(radius.dp.toPx(), radius.dp.toPx())
            }
        },
    )
    val layer = if (!refract) frosted else frosted.drawBackdrop(
        backdrop = backdrop, shape = { shape },
        effects = {
            lens(
                refractionHeight = ((lensSize + 3).dp.toPx() * (1f + 0.18f * pressure))
                    .coerceAtMost(size.minDimension * 0.44f),
                refractionAmount = (lensSize.dp.toPx() * (0.92f + 0.38f * pressure))
                    .coerceAtMost(size.minDimension * 0.32f),
                depthEffect = true, chromaticAberration = light * (if (liquid) 0.116f else 0.075f), rimOnly = true,
            )
        },
    )
    val edge = if (refract && lensSize > 0 && light > 0f) {
        Modifier.innerShadow(shape) {
            InnerShadow(radius = 5.dp, offset = DpOffset(0.dp, 1.5.dp),
                color = Color.White.copy(alpha = light * if (dark) 0.19f else 0.48f))
        }
    } else Modifier
    return layer.clip(shape).drawWithCache {
        val sheen = Brush.verticalGradient(listOf(
            Color.White.copy(alpha = light * if (dark || ink) 0.08f else 0.15f),
            Color.Transparent, Color.White.copy(alpha = light * 0.05f),
        ))
        val glint = if (pressure > 0f && light > 0f && !Visuals.economy) Brush.radialGradient(
            listOf(Color.White.copy(alpha = light * 0.39f * pressure), Color.Transparent),
            center = if (interaction.isSpecified) interaction else Offset(size.width / 2, size.height / 2),
            radius = size.minDimension.coerceIn(42.dp.toPx(), 124.dp.toPx()),
        ) else null
        val caustic = if (liquid && light > 0f && size.minDimension > 0f) {
            val extent = minOf(size.height * 0.22f, 32.dp.toPx())
            Brush.verticalGradient(
                colors = listOf(Color.Transparent, palette.primary.copy(alpha = light * 0.045f),
                    Color.White.copy(alpha = light * if (dark || ink) 0.11f else 0.28f)),
                startY = size.height - extent, endY = size.height,
            )
        } else null
        onDrawBehind {
            drawRect(tint)
            if (caustic != null) drawRect(caustic)
            drawRect(sheen)
            if (glint != null) drawRect(glint)
        }
    }.then(edge).border(if (liquid) 1.35.dp else 0.9.dp, rim, shape)
}

/** Observes, but never consumes, input intended for child rows, sliders or scroll. */
@Composable
fun Modifier.touchGlass(
    shape: Shape = RoundedCornerShape(Visuals[GlassControl.RADIUS].dp),
    ink: Boolean = false,
): Modifier {
    val motion = if (Visuals.economy) 0f else Visuals[GlassControl.MOTION] / 100f
    if (motion == 0f) return wuyuGlass(shape, ink = ink)
    var down by remember { mutableStateOf(false) }
    var focus by remember { mutableStateOf(Offset.Unspecified) }
    val glow by animateFloatAsState(if (down) motion else 0f,
        spring(stiffness = Visuals.stiffness(490f), dampingRatio = 0.63f), label = "panelLight")
    return pointerInput(Unit) {
        try {
            awaitPointerEventScope {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.pressed }
                    down = change != null && change.position.x in 0f..size.width.toFloat() &&
                        change.position.y in 0f..size.height.toFloat()
                    if (down && change != null) focus = change.position
                }
            }
        } finally { down = false }
    }.graphicsLayer {
        // Never scale a tall lazy group away from its touch target.
        val amount = glow * (120.dp.toPx() / size.height.coerceAtLeast(1f)).coerceAtMost(1f)
        scaleX = 1f - amount * 0.017f
        scaleY = 1f - amount * 0.038f
    }.wuyuGlass(shape, interaction = focus, pressed = glow.coerceIn(0f, 1f), ink = ink)
}
