// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 InstallerX Revived contributors
package dev.ujhhgtg.wekit.ui.content.m3

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.ujhhgtg.wekit.ui.content.m3BackdropLayer
import dev.ujhhgtg.wekit.ui.utils.theme.LocalGlassScene
import kotlin.math.roundToInt

@Composable
fun IntNumberPickerWidget(
    icon: ImageVector? = null,
    iconPlaceholder: Boolean = false,
    title: String,
    description: String? = null,
    enabled: Boolean = true,
    value: Int,
    startInt: Int,
    endInt: Int,
    stepSize: Int = 0, // 0 for continuous dragging, > 0 for discrete snap steps
    showTooltip: Boolean = true, // Toggle for the floating tooltip
    valueSuffix: String = "",
    subduedValue: Boolean = false,
    onValueClick: (() -> Unit)? = null,
    onValueChange: (Int) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    var lastIntValue by remember(value) { mutableIntStateOf(value) }

    // Calculate steps. 0 means continuous dragging without snap points.
    val stepsCount = if (stepSize > 0) {
        maxOf(0, (endInt - startInt) / stepSize - 1)
    } else {
        0
    }
    val sliderState = remember(startInt, endInt, stepsCount) {
        SliderState(
            value = value.toFloat(),
            steps = stepsCount,
            trackRange = startInt.toFloat()..endInt.toFloat()
        )
    }
    sliderState.value = value.toFloat()

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Icon(
                    modifier = Modifier.size(24.dp),
                    imageVector = icon,
                    contentDescription = null,
                )
            } else if (iconPlaceholder) {
                Spacer(modifier = Modifier.size(24.dp))
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.titleMedium
                )
                if (description != null) {
                    Text(
                        text = description,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(
                start = if (icon != null || iconPlaceholder) 56.dp else 16.dp,
                end = 36.dp,
            )
        ) {
            SettingSlider(
                state = sliderState,
                onValueChange = {
                    val intValue = it.roundToInt()
                    if (intValue != lastIntValue) {
                        if (stepSize == 0) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        else haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        lastIntValue = intValue
                        onValueChange(intValue)
                    }
                },
                enabled = enabled,
                modifier = Modifier.weight(1f).semantics {
                    contentDescription = title
                    stateDescription = "$value$valueSuffix"
                },
                tooltip = if (showTooltip) lastIntValue.toString() else null,
            )
            Spacer(modifier = Modifier.width(16.dp))
            val valueModifier = Modifier
                .defaultMinSize(minWidth = 36.dp)
                .then(
                    if (onValueClick != null) Modifier.clickable(enabled = enabled, onClick = onValueClick)
                    else Modifier
                )
                .padding(horizontal = 4.dp, vertical = 8.dp)
            if (subduedValue) {
                Text(
                    text = "$value$valueSuffix",
                    modifier = valueModifier,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.End
                )
            } else {
                Text(
                    text = "$value$valueSuffix",
                    modifier = valueModifier,
                    textAlign = TextAlign.End
                )
            }
        }
        Spacer(modifier = Modifier.size(8.dp))
    }
}

@Composable
fun SettingSlider(
    state: SliderState,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tooltip: String? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isDragged by interactionSource.collectIsDraggedAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val liquid = LocalGlassScene.current
    val press = if (liquid) liquidPressAmount(isDragged || isPressed) else 0f
    val rail = rememberControlRail(press)
    val fraction = state.coercedValueAsFraction.coerceIn(0f, 1f)
    Slider(
        state = state,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        interactionSource = interactionSource,
        track = {
            if (liquid) {
                val colors = MaterialTheme.colorScheme
                Box(
                    Modifier.fillMaxWidth().height((7f + press * 2f).dp)
                        .alpha(if (enabled) 1f else 0.38f)
                        .m3BackdropLayer(rail).clip(CircleShape)
                        .background(colors.onSurface.copy(alpha = 0.15f))
                ) {
                    Box(Modifier.fillMaxWidth(fraction).height(10.dp).background(colors.primary))
                }
            } else SliderDefaults.Track(it, enabled = enabled)
        },
        thumb = {
            Box(contentAlignment = Alignment.Center) {
                if (liquid) {
                    LiquidControlThumb(rail, press, fraction, Modifier.alpha(if (enabled) 1f else 0.50f))
                } else SliderDefaults.Thumb(interactionSource = interactionSource, enabled = enabled)
                if (tooltip != null) SliderTooltip(isDragged, tooltip)
            }
        },
    )
}

@Composable
private fun SliderTooltip(isDragged: Boolean, tooltip: String) {
    Box(
        modifier = Modifier.layout { measurable, constraints ->
            val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))

            layout(width = 0, height = 0) {
                placeable.placeRelative(
                    x = -placeable.width / 2,
                    y = -placeable.height - 16.dp.roundToPx()
                )
            }
        }
    ) {
        AnimatedVisibility(
            visible = isDragged,
            enter = fadeIn(animationSpec = tween(150)),
            exit = fadeOut(animationSpec = tween(150))
        ) {
            Box(
                modifier = Modifier
                    .background(
                        color = MaterialTheme.colorScheme.inverseSurface,
                        shape = RoundedCornerShape(4.dp)
                    )
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    text = tooltip,
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    }
}
