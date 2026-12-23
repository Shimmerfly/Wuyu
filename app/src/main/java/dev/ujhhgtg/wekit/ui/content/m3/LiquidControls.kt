package dev.ujhhgtg.wekit.ui.content.m3

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.ujhhgtg.wekit.activity.settings.wuyu.GlassControl
import dev.ujhhgtg.wekit.activity.settings.wuyu.WuyuVisualPreferences
import dev.ujhhgtg.wekit.ui.content.liquid.rememberCombinedBackdrop
import dev.ujhhgtg.wekit.ui.content.m3BackdropLayer
import dev.ujhhgtg.wekit.ui.utils.theme.LocalWuyuGlass
import dev.ujhhgtg.wekit.ui.utils.theme.wuyuGlass
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop

@Composable
fun liquidPressAmount(active: Boolean): Float {
    val motion = if (WuyuVisualPreferences.economy) 0f else WuyuVisualPreferences[GlassControl.MOTION] / 100f
    val amount by animateFloatAsState(
        targetValue = if (active) motion else 0f,
        animationSpec = if (motion == 0f) snap() else spring(dampingRatio = 0.65f, stiffness = WuyuVisualPreferences.stiffness(520f)),
        label = "liquidControlPress",
    )
    return amount.coerceIn(0f, 1f)
}

/** A resting list of switches should not keep a blur layer alive for every single row. */
@Composable
fun rememberControlRail(press: Float): LayerBackdrop? =
    if (press > 0f && LocalWuyuGlass.current != null && !WuyuVisualPreferences.economy) rememberLayerBackdrop()
    else null

@Composable
fun LiquidControlThumb(rail: LayerBackdrop?, press: Float, fraction: Float, modifier: Modifier = Modifier) {
    val scene = LocalWuyuGlass.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val x = if (rtl) 1f - fraction else fraction
    val light = with(LocalDensity.current) { Offset((6 + 14 * x).dp.toPx(), 6.dp.toPx()) }
    Box(
        modifier.size(26.dp).graphicsLayer {
            scaleX = 1f + press * 0.32f
            scaleY = 1f + press * 0.10f
        }.shadow(2.dp, CircleShape, clip = false),
    ) {
        // The thumb must not be part of its own capture. The track is a separate sibling.
        if (rail != null && scene != null) {
            Box(Modifier.matchParentSize().wuyuGlass(
                shape = CircleShape, backdrop = rememberCombinedBackdrop(scene, rail),
                interaction = light, pressed = press,
            ))
        }
        Box(
            Modifier.matchParentSize().background(
                Brush.linearGradient(listOf(
                    Color.White.copy(alpha = 0.99f - press * 0.48f),
                    Color.White.copy(alpha = 0.85f - press * 0.82f),
                    Color.White.copy(alpha = 0.94f - press * 0.62f),
                )), CircleShape,
            ).border(0.8.dp, Color.White.copy(alpha = 0.90f), CircleShape)
        )
    }
}

@Composable
fun LiquidSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val pressed by interactionSource.collectIsPressedAsState()
    val commit by rememberUpdatedState(onCheckedChange)
    var drag by remember(checked, enabled, rtl) { mutableStateOf<Float?>(null) }
    val endpoint = if (checked) 1f else 0f
    val motion = !WuyuVisualPreferences.economy && WuyuVisualPreferences[GlassControl.MOTION] > 0
    val animated by animateFloatAsState(
        targetValue = drag ?: endpoint,
        animationSpec = if (motion && drag == null) spring(dampingRatio = 0.68f, stiffness = WuyuVisualPreferences.stiffness(510f)) else snap(),
        label = "liquidTogglePosition",
    )
    val position = drag ?: animated
    val press = liquidPressAmount(pressed || drag != null || kotlin.math.abs(position - endpoint) > 0.01f)
    val rail = rememberControlRail(press)
    val colors = MaterialTheme.colorScheme
    val track = lerp(colors.onSurface.copy(alpha = 0.23f), colors.primary, position.coerceIn(0f, 1f))
    Box(
        modifier.size(width = 56.dp, height = 48.dp).alpha(if (enabled) 1f else 0.48f)
            .toggleable(
                value = checked, interactionSource = interactionSource, indication = null,
                enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange,
            )
            .pointerInput(enabled, checked, rtl) {
                if (!enabled) return@pointerInput
                val travel = 24.dp.toPx() * (if (rtl) -1f else 1f)
                detectHorizontalDragGestures(
                    onDragStart = { drag = endpoint },
                    onDragCancel = { drag = null },
                    onDragEnd = {
                        val next = (drag ?: endpoint) >= 0.5f
                        drag = null
                        if (next != checked) commit(next)
                    },
                ) { _, dx ->
                    drag = ((drag ?: endpoint) + dx / travel).coerceIn(0f, 1f)
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier.size(56.dp, 32.dp).m3BackdropLayer(rail)
                .background(track, CircleShape)
                .border(0.7.dp, colors.onSurface.copy(alpha = 0.13f), CircleShape)
        )
        LiquidControlThumb(rail, press, position, Modifier.offset(x = (3f + 24f * position).dp))
    }
}
