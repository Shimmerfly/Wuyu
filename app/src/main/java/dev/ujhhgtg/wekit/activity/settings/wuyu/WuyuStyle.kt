package dev.ujhhgtg.wekit.activity.settings.wuyu

import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.geometry.Offset
import dev.ujhhgtg.wekit.ui.utils.theme.LocalLake
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import dev.ujhhgtg.wekit.ui.content.m3.LiquidSwitch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.shape.RoundedCornerShape
import dev.ujhhgtg.wekit.ui.utils.theme.wuyuGlass
import dev.ujhhgtg.wekit.ui.utils.theme.touchGlass
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Arrow_back
import com.composables.icons.materialsymbols.outlined.Chevron_right

data class WuyuColors(
    val background: Color,
    val surface: Color,
    val toolbar: Color,
    val text: Color,
    val secondary: Color,
    val accent: Color,
    val line: Color,
    val error: Color,
)

@Composable
fun wuyuColors(): WuyuColors = with(MaterialTheme.colorScheme) {
    WuyuColors(
        background = background,
        surface = surface,
        toolbar = surfaceContainer,
        text = onSurface,
        secondary = onSurfaceVariant,
        accent = primary,
        line = outlineVariant,
        error = error,
    )
}

@Composable
fun WuyuPage(
    title: String,
    onBack: () -> Unit,
    toolbarActions: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    dev.ujhhgtg.wekit.ui.content.m3.GlassSettingsScaffold(title, onBack, toolbarActions, content)
}

@Composable
fun WuyuSectionHeader(title: String, detail: String? = null) {
    val colors = wuyuColors()
    val scenic = LocalLake.current != null
    val style = MaterialTheme.typography.titleMedium.copy(
        shadow = if (scenic) Shadow(Color(0xe5002236), Offset(0f, 1f), 7f) else null
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 22.dp, end = 22.dp, top = 16.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, modifier = Modifier.weight(1f), style = style, color = if (scenic) Color.White else colors.accent, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        if (detail != null) Text(detail, style = style, color = if (scenic) Color.White else colors.secondary, fontSize = 12.sp)
    }
}

@Composable
fun WuyuRow(
    title: String,
    description: String? = null,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    trailing: @Composable () -> Unit = {
        val colors = wuyuColors()
        Icon(MaterialSymbols.Outlined.Chevron_right, contentDescription = null, tint = colors.secondary)
    },
) {
    val colors = wuyuColors()
    val compact = WuyuVisualPreferences.compact
    val grouped = WuyuVisualPreferences.cardStyle == WuyuCardStyle.GROUPED
    val shape = RoundedCornerShape(if (grouped) 17.dp else WuyuVisualPreferences[GlassControl.RADIUS].dp)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val motion = if (WuyuVisualPreferences.economy) 0f else WuyuVisualPreferences[GlassControl.MOTION] / 100f
    val scale by animateFloatAsState(
        if (pressed) 1f - 0.035f * motion else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = WuyuVisualPreferences.stiffness(480f)), label = "glassPress",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = if (compact) 2.dp else 4.dp)
            .graphicsLayer { scaleX = scale; scaleY = 1f - (1f - scale) * 0.65f }
            .then(if (grouped) Modifier.clip(shape).background(colors.surface.copy(alpha = 0.9f))
                .border(0.5.dp, colors.line.copy(alpha = 0.45f), shape) else Modifier.touchGlass(shape))
            .clickable(interactionSource = interaction, indication = null,
                enabled = enabled && onClick != null) { onClick?.invoke() }
            .heightIn(min = if (compact) 52.dp else 62.dp)
            .padding(start = 18.dp, end = 18.dp, top = if (compact) 8.dp else 12.dp, bottom = if (compact) 8.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = if (enabled) colors.text else colors.secondary, fontSize = 16.sp, fontWeight = FontWeight.Medium,
                lineHeight = 22.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!description.isNullOrBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    description,
                    color = colors.secondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    maxLines = if (compact) 1 else 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        trailing()
    }
}

@Composable
fun GlassSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, enabled: Boolean = true) {
    LiquidSwitch(checked, onCheckedChange, enabled)
}

@Composable
fun WuyuDescription(title: String, description: String) {
    val colors = wuyuColors()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .wuyuGlass()
            .padding(horizontal = 20.dp, vertical = 18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Box(Modifier.width(4.dp).height(17.dp).background(colors.accent, RoundedCornerShape(2.dp)))
            Text(title, color = colors.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
        if (description.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(description, color = colors.secondary, fontSize = 14.sp, lineHeight = 21.sp)
        }
    }
}
