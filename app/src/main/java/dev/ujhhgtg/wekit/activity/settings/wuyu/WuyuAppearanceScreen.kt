package dev.ujhhgtg.wekit.activity.settings.wuyu

import android.graphics.Color as AndroidColor
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.window.Dialog
import com.composables.icons.materialsymbols.MaterialSymbols
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.m3.BaseItemContainer
import dev.ujhhgtg.wekit.ui.content.m3.IntNumberPickerWidget
import dev.ujhhgtg.wekit.ui.content.m3.SegmentedColumn
import dev.ujhhgtg.wekit.ui.content.m3.SwitchWidget
import dev.ujhhgtg.wekit.ui.content.m3BackdropLayer
import dev.ujhhgtg.wekit.ui.content.rememberMaterial3BlurBackdrop
import dev.ujhhgtg.wekit.ui.utils.theme.WuyuGlassScene
import dev.ujhhgtg.wekit.ui.utils.theme.wuyuGlass
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.ujhhgtg.wekit.ui.utils.theme.AppColorSpec
import dev.ujhhgtg.wekit.ui.utils.theme.AppPaletteStyle
import dev.ujhhgtg.wekit.ui.utils.theme.AppThemeMode
import dev.ujhhgtg.wekit.ui.utils.theme.ThemeSettings

@Composable
fun WuyuAppearanceScreen(onBack: () -> Unit) {
    var showSeedPicker by remember { mutableStateOf(false) }
    WuyuPage(title = "外观与配色", onBack = onBack) {
        LazyColumn {
            item { GlassPreview() }
            item {
                WuyuAppearanceChoice("玻璃预设", WuyuVisualPreferences.glassMaterial,
                    WuyuGlassMaterial.entries, { it.title }, WuyuVisualPreferences::updateGlassMaterial,
                    description = WuyuVisualPreferences.glassMaterial.title + " · 重新选择可恢复预设参数")
            }
            item {
                SegmentedColumn(title = "材质微调") {
                    item {
                        SwitchWidget(title = "低性能模式", description = "关闭实时采样、折射与滚动视差",
                            checked = WuyuVisualPreferences.economy,
                            onCheckedChange = WuyuVisualPreferences::updateEconomy)
                    }
                    GlassControl.entries.forEach { control ->
                        item(key = control.name) {
                            BaseItemContainer {
                                IntNumberPickerWidget(
                                    title = control.title,
                                    enabled = !WuyuVisualPreferences.economy || control == GlassControl.TRANSPARENCY ||
                                        control == GlassControl.LIGHT || control == GlassControl.RADIUS,
                                    value = WuyuVisualPreferences[control],
                                    startInt = control.min, endInt = control.max,
                                    valueSuffix = control.unit,
                                ) { WuyuVisualPreferences.adjust(control, it) }
                            }
                        }
                    }
                }
            }
            item { WuyuSectionHeader("界面") }
            item {
                WuyuAppearanceChoice("首页布局", WuyuVisualPreferences.homeLayout, WuyuHomeLayout.entries,
                    { it.title }, WuyuVisualPreferences::updateHomeLayout,
                    description = "${WuyuVisualPreferences.homeLayout.title}；控制台可展开分类直接开关功能")
            }
            item {
                WuyuAppearanceChoice("卡片样式", WuyuVisualPreferences.cardStyle, WuyuCardStyle.entries,
                    { it.title }, WuyuVisualPreferences::updateCardStyle)
            }
            item {
                WuyuRow("紧凑排版", "减少行间留白；大字体仍可正常换行", onClick = {
                    WuyuVisualPreferences.updateCompact(!WuyuVisualPreferences.compact)
                }, trailing = {
                    GlassSwitch(checked = WuyuVisualPreferences.compact, onCheckedChange = WuyuVisualPreferences::updateCompact)
                })
            }
            item {
                WuyuAppearanceChoice("深浅色模式", ThemeSettings.themeMode, AppThemeMode.entries,
                    { it.displayName }, ThemeSettings::updateThemeMode)
            }
            item { WuyuSectionHeader("主题颜色") }
            item {
                val preset = when {
                    ThemeSettings.dynamicWallpaper || ThemeSettings.effectiveColorSpec != AppColorSpec.SPEC_2021 -> "自定义"
                    ThemeSettings.paletteStyle == AppPaletteStyle.MONOCHROME && ThemeSettings.seedColor == 0xff777777.toInt() -> "黑白灰"
                    ThemeSettings.paletteStyle != AppPaletteStyle.TONAL_SPOT -> "自定义"
                    ThemeSettings.seedColor == 0xff397ca8.toInt() -> "冰川蓝"
                    ThemeSettings.seedColor == 0xffb86b91.toInt() -> "粉雾"
                    ThemeSettings.seedColor == ThemeSettings.DEFAULT_SEED_COLOR -> "清透微信绿"
                    else -> "自定义"
                }
                WuyuAppearanceChoice("美化预设", preset, listOf("清透微信绿", "冰川蓝", "粉雾", "黑白灰"),
                    { it }, { name ->
                        ThemeSettings.updateDynamicWallpaper(false)
                        ThemeSettings.updateSeedColor(when (name) {
                            "冰川蓝" -> 0xff397ca8.toInt()
                            "粉雾" -> 0xffb86b91.toInt()
                            "黑白灰" -> 0xff777777.toInt()
                            else -> ThemeSettings.DEFAULT_SEED_COLOR
                        })
                        ThemeSettings.updatePaletteStyle(if (name == "黑白灰") AppPaletteStyle.MONOCHROME else AppPaletteStyle.TONAL_SPOT)
                        ThemeSettings.updateColorSpec(AppColorSpec.SPEC_2021)
                    }, description = "$preset；点选后即时应用，深浅模式继续跟随你的设置")
            }
            item {
                val supported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                WuyuRow(
                    "动态壁纸取色",
                    if (supported) "从系统壁纸提取主色" else "Android 12 以下使用自选主色",
                    onClick = { ThemeSettings.updateDynamicWallpaper(!ThemeSettings.dynamicWallpaper) },
                    enabled = supported,
                    trailing = {
                        GlassSwitch(checked = ThemeSettings.dynamicWallpaper,
                            onCheckedChange = ThemeSettings::updateDynamicWallpaper, enabled = supported)
                    },
                )
            }
            if (!ThemeSettings.dynamicWallpaper || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                item {
                    WuyuRow("自选主色", "#%06X".format(ThemeSettings.seedColor and 0xFFFFFF),
                        onClick = { showSeedPicker = true },
                        trailing = { Box(Modifier.size(28.dp).background(Color(ThemeSettings.seedColor))) })
                }
            }
            item {
                WuyuAppearanceChoice("调色板风格", ThemeSettings.paletteStyle, AppPaletteStyle.entries,
                    { paletteName(it) }, { style ->
                        ThemeSettings.updatePaletteStyle(style)
                        if (!style.supportsSpec2025) ThemeSettings.updateColorSpec(AppColorSpec.SPEC_2021)
                    })
            }
            item {
                val supported = ThemeSettings.paletteStyle.supportsSpec2025
                WuyuAppearanceChoice("配色规范", ThemeSettings.effectiveColorSpec,
                    if (supported) AppColorSpec.entries else listOf(AppColorSpec.SPEC_2021),
                    { it.displayName }, ThemeSettings::updateColorSpec,
                    description = if (supported) null else "当前风格使用 Material 3 (2021)")
            }
            item {
                WuyuRow("应用配色到微信", "修改主色、调色板或此开关后，重启微信生效",
                    onClick = { ThemeSettings.updateApplyToWechat(!ThemeSettings.applyToWechat) },
                    trailing = {
                        GlassSwitch(checked = ThemeSettings.applyToWechat,
                            onCheckedChange = ThemeSettings::updateApplyToWechat)
                    })
            }
            item { WuyuSectionHeader("当前配色预览") }
            item {
                WuyuDescription("遥遥领先界面", "玻璃底色、柔光背景、文字与控件随配色即时更新，支持深色模式。")
            }
            item { Spacer(Modifier.height(18.dp)) }
        }
    }
    if (showSeedPicker) WuyuSeedPicker { showSeedPicker = false }
}

@Composable
private fun <T> WuyuAppearanceChoice(
    title: String,
    selected: T,
    options: List<T>,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    description: String? = null,
) {
    var open by remember { mutableStateOf(false) }
    WuyuRow(title, description ?: label(selected), onClick = { open = true })
    if (open) Dialog(onDismissRequest = { open = false }) {
        WuyuGlassScene(Modifier.fillMaxWidth(), floating = true) {
        AlertDialogContent(
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                options.forEach { option ->
                    WuyuRow(label(option), onClick = { onSelect(option); open = false },
                        trailing = {
                            RadioButton(selected = option == selected,
                                onClick = { onSelect(option); open = false })
                        })
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("关闭") } },
        )
        }
    }
}

private fun paletteName(style: AppPaletteStyle): String = when (style) {
    AppPaletteStyle.TONAL_SPOT -> "柔和 · Tonal Spot"
    AppPaletteStyle.NEUTRAL -> "中性 · Neutral"
    AppPaletteStyle.VIBRANT -> "鲜艳 · Vibrant"
    AppPaletteStyle.EXPRESSIVE -> "表现力 · Expressive"
    AppPaletteStyle.RAINBOW -> "彩虹 · Rainbow"
    AppPaletteStyle.FRUIT_SALAD -> "水果沙拉 · Fruit Salad"
    AppPaletteStyle.MONOCHROME -> "单色 · Monochrome"
    AppPaletteStyle.FIDELITY -> "忠实 · Fidelity"
    AppPaletteStyle.CONTENT -> "内容 · Content"
}

@Composable
private fun WuyuSeedPicker(onDismiss: () -> Unit) {
    val initial = remember { FloatArray(3).also { AndroidColor.colorToHSV(ThemeSettings.seedColor, it) } }
    var hue by remember { mutableFloatStateOf(initial[0]) }
    var saturation by remember { mutableFloatStateOf(initial[1]) }
    var brightness by remember { mutableFloatStateOf(initial[2]) }
    val picked = AndroidColor.HSVToColor(floatArrayOf(hue, saturation, brightness))
    Dialog(onDismissRequest = onDismiss) {
        WuyuGlassScene(Modifier.fillMaxWidth(), floating = true) {
        AlertDialogContent(
        title = { Text("自选主色") },
        text = {
            Column {
                Box(Modifier.fillMaxWidth().height(48.dp).background(Color(picked)))
                Text("#%06X".format(picked and 0xFFFFFF), Modifier.padding(vertical = 8.dp))
                Text("色相 ${hue.toInt()}°")
                Slider(value = hue, onValueChange = { hue = it }, valueRange = 0f..360f)
                Text("饱和度 ${(saturation * 100).toInt()}%")
                Slider(value = saturation, onValueChange = { saturation = it })
                Text("亮度 ${(brightness * 100).toInt()}%")
                Slider(value = brightness, onValueChange = { brightness = it })
                TextButton(onClick = {
                    val reset = FloatArray(3).also { AndroidColor.colorToHSV(ThemeSettings.DEFAULT_SEED_COLOR, it) }
                    hue = reset[0]; saturation = reset[1]; brightness = reset[2]
                }) { Text("恢复微信绿") }
            }
        },
        confirmButton = {
            TextButton(onClick = { ThemeSettings.updateSeedColor(picked); onDismiss() }) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        )
        }
    }
}

@Composable
fun GlassPreview() {
    val backdrop = rememberMaterial3BlurBackdrop(!WuyuVisualPreferences.economy)
    val colors = MaterialTheme.colorScheme
    var width by remember { mutableFloatStateOf(1f) }
    var sample by remember { mutableFloatStateOf(0.32f) }
    val drag = rememberDraggableState { distance ->
        sample = (sample + distance / width).coerceIn(0.06f, 0.94f)
    }
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
            .height(156.dp).clip(RoundedCornerShape(28.dp))
            .onSizeChanged { width = it.width.coerceAtLeast(1).toFloat() }
            .draggable(drag, Orientation.Horizontal),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.matchParentSize().m3BackdropLayer(backdrop)) {
            val w = size.width
            val h = size.height
            val x = sample * w
            drawRect(Brush.linearGradient(listOf(colors.surfaceContainer, colors.tertiaryContainer)))
            drawCircle(colors.primary.copy(alpha = 0.68f), h * 0.55f, Offset(x, h * 0.66f))
            drawCircle(colors.tertiary.copy(alpha = 0.56f), h * 0.45f, Offset(w - x, h * 0.18f))
            val wave = Path().apply {
                moveTo(-w * 0.1f, 0.9f * h)
                cubicTo(x, -h, w - x, h * 1.75f, w * 1.1f, 0.05f * h)
            }
            drawPath(wave, colors.surface.copy(alpha = 0.8f), style = Stroke(width = 3.dp.toPx()))
        }
        Column(
            Modifier.fillMaxWidth(0.80f).wuyuGlass(backdrop = backdrop, overContent = true)
                .padding(horizontal = 12.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(if (backdrop == null) "轻量半透明" else WuyuVisualPreferences.glassMaterial.title + " · 液态玻璃",
                color = colors.onSurface, style = MaterialTheme.typography.titleMedium)
            Text("左右滑动，查看背景变化", color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall)
        }
    }
}
