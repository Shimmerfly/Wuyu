package dev.ujhhgtg.wekit.activity.settings.wuyu

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.ui.platform.LocalConfiguration
import dev.ujhhgtg.wekit.features.items.beautify.WeChatGlass
import dev.ujhhgtg.wekit.features.items.beautify.WeChatGlassRegion
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import dev.ujhhgtg.wekit.ui.utils.theme.drawLake
import dev.ujhhgtg.wekit.ui.utils.theme.LocalLake
import dev.ujhhgtg.wekit.ui.utils.theme.touchGlass
import android.graphics.Color as AndroidColor
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import dev.ujhhgtg.wekit.ui.content.m3.GlassScrollScaffold
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.window.Dialog
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.m3.BaseItemContainer
import dev.ujhhgtg.wekit.ui.content.m3.IntNumberPickerWidget
import dev.ujhhgtg.wekit.ui.content.m3.SettingSlider
import dev.ujhhgtg.wekit.ui.content.m3.liquidPressAmount
import dev.ujhhgtg.wekit.ui.content.m3.SegmentedColumn
import dev.ujhhgtg.wekit.ui.content.m3.SwitchWidget
import dev.ujhhgtg.wekit.ui.content.m3BackdropLayer
import dev.ujhhgtg.wekit.ui.content.rememberMaterial3BlurBackdrop
import dev.ujhhgtg.wekit.ui.utils.theme.WuyuGlassScene
import dev.ujhhgtg.wekit.ui.utils.theme.wuyuGlass
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SliderState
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.ujhhgtg.wekit.ui.utils.theme.AppColorSpec
import dev.ujhhgtg.wekit.ui.utils.theme.AppPaletteStyle
import dev.ujhhgtg.wekit.ui.utils.theme.AppThemeMode
import dev.ujhhgtg.wekit.ui.utils.theme.ThemeSettings
import top.yukonga.miuix.kmp.blur.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.shader.isRenderEffectSupported
import kotlin.math.roundToInt

@Composable
fun WuyuAppearanceScreen(onBack: () -> Unit) {
    var showSeedPicker by remember { mutableStateOf(false) }
    val pinPreview = LocalConfiguration.current.screenHeightDp >= 540
    GlassScrollScaffold(title = "外观与配色", onBack = onBack) { insets, list, _ ->
        LazyColumn(list, contentPadding = insets) {
            glassStudio(pinPreview)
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
                        trailing = { Box(Modifier.size(28.dp).background(Color(ThemeSettings.seedColor), RoundedCornerShape(50))) })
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
                Box(Modifier.fillMaxWidth().height(48.dp).background(Color(picked), RoundedCornerShape(14.dp)))
                Text("#%06X".format(picked and 0xFFFFFF), Modifier.padding(vertical = 8.dp))
                Text("色相 ${hue.toInt()}°")
                SeedSlider("色相", hue, 360f) { hue = it }
                Text("饱和度 ${(saturation * 100).toInt()}%")
                SeedSlider("饱和度", saturation) { saturation = it }
                Text("亮度 ${(brightness * 100).toInt()}%")
                SeedSlider("亮度", brightness) { brightness = it }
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
private fun SeedSlider(label: String, value: Float, maximum: Float = 1f, onChange: (Float) -> Unit) {
    val state = remember(maximum) { SliderState(value = value, trackRange = 0f..maximum) }
    state.value = value
    SettingSlider(state, onChange, Modifier.fillMaxWidth().semantics { contentDescription = label })
}

fun LazyListScope.glassStudio(pinPreview: Boolean) {
    if (pinPreview) stickyHeader(key = "materialPreview") { GlassPreview() }
    else item(key = "materialPreview") { GlassPreview() }
    item(key = "materialPresets") {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                .touchGlass(RoundedCornerShape(26.dp)).selectableGroup().padding(5.dp),
        ) {
            val colors = MaterialTheme.colorScheme
            WuyuGlassMaterial.entries.forEach { preset ->
                val selected = WuyuVisualPreferences.glassMaterial == preset
                Text(
                    preset.title,
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(22.dp))
                        .background(if (selected) colors.primary else Color.Transparent)
                        .selectable(selected, role = Role.RadioButton) { WuyuVisualPreferences.updateGlassMaterial(preset) }
                        .padding(vertical = 12.dp),
                    color = if (selected) colors.onPrimary else colors.onSurface,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
    item(key = "hostGlass") {
        val activity = LocalActivity.current as? ComponentActivity
        val enabled = wuyuChecked(WeChatGlass)
        SegmentedColumn(title = "微信界面") {
            item {
                SwitchWidget(
                    title = "微信全局液态玻璃",
                    description = if (enabled) "返回微信生效；与上方预览共用材质，可分区关闭"
                        else "关闭时只调整模块外观，不改变微信",
                    enabled = activity != null,
                    checked = enabled,
                    onCheckedChange = { value -> activity?.let { wuyuToggle(WeChatGlass, value, it) } },
                )
            }
            if (enabled) WeChatGlassRegion.entries.forEach { region ->
                item(key = region.name) {
                    SwitchWidget(
                        title = region.title,
                        description = region.description,
                        checked = WuyuVisualPreferences.enabled(region),
                        onCheckedChange = { WuyuVisualPreferences.updateRegion(region, it) },
                    )
                }
            }
        }
    }
    // Limit sampled panel height on high-density and large-font displays.
    GlassControl.entries.chunked(4).forEachIndexed { index, controls ->
        item(key = "materialSliders:" + controls.first().name) {
            val canBlur = LocalView.current.isHardwareAccelerated && isRenderEffectSupported() && !WuyuVisualPreferences.economy
            SegmentedColumn(title = if (index == 0) "材质微调" else "轮廓与动效") {
                controls.forEach { control ->
                    item(key = control.name) {
                        BaseItemContainer {
                            IntNumberPickerWidget(
                                title = control.title,
                                enabled = when (control) {
                                    GlassControl.LENS -> canBlur && isRuntimeShaderSupported()
                                    GlassControl.BLUR -> canBlur
                                    GlassControl.MOTION, GlassControl.SHADOW -> !WuyuVisualPreferences.economy
                                    GlassControl.SPEED -> !WuyuVisualPreferences.economy && WuyuVisualPreferences[GlassControl.MOTION] > 0
                                    else -> true
                                },
                                value = WuyuVisualPreferences[control],
                                startInt = control.min, endInt = control.max, valueSuffix = control.unit,
                            ) { WuyuVisualPreferences.adjust(control, it) }
                        }
                    }
                }
            }
        }
    }
    item(key = "materialOptions") {
        SegmentedColumn {
            item {
                SwitchWidget(title = "山湖背景", description = "按日夜模式切换，关闭后使用主题柔光",
                    checked = WuyuVisualPreferences.lake, onCheckedChange = WuyuVisualPreferences::updateLake)
            }
            item {
                SwitchWidget(title = "低性能模式", description = "关闭实时采样、折射与滚动视差",
                    checked = WuyuVisualPreferences.economy, onCheckedChange = WuyuVisualPreferences::updateEconomy)
            }
        }
    }
}

@Composable
fun GlassPreview() {
    val lake = LocalLake.current
    val accelerated = LocalView.current.isHardwareAccelerated
    val backdrop = rememberMaterial3BlurBackdrop(accelerated && !WuyuVisualPreferences.economy)
    val blur = backdrop != null && WuyuVisualPreferences[GlassControl.BLUR] > 0
    val lens = backdrop != null && isRuntimeShaderSupported() && WuyuVisualPreferences[GlassControl.LENS] > 0
    val material = when {
        blur && lens -> "磨砂 · 边缘折射"
        blur -> "磨砂 · 无折射"
        lens -> "通透 · 边缘折射"
        else -> "轻量半透明"
    }
    val colors = MaterialTheme.colorScheme
    var panel by remember { mutableStateOf(IntSize.Zero) }
    var position by remember { mutableFloatStateOf(0.5f) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    val source = remember { MutableInteractionSource() }
    val dragging by source.collectIsDraggedAsState()
    val press = liquidPressAmount(dragging)
    val travel = panel.width * 0.34f
    val drag = rememberDraggableState { distance ->
        position = (position + distance / travel.coerceAtLeast(1f)).coerceIn(0f, 1f)
        finger += Offset(distance, 0f)
    }
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
            .heightIn(min = 142.dp).clip(RoundedCornerShape(28.dp))
            .onSizeChanged { panel = it }
            .draggable(drag, Orientation.Horizontal, interactionSource = source, onDragStarted = { finger = it })
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(position, 0f..1f)
                setProgress { fraction ->
                    position = fraction.coerceIn(0f, 1f)
                    true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // A fixed, continuous pattern lets users compare an edge with the uncovered original.
        Canvas(Modifier.matchParentSize().m3BackdropLayer(backdrop)) {
            if (lake != null) {
                drawLake(lake, focus = 0.30f)
                return@Canvas
            }
            val w = size.width
            val h = size.height
            drawRect(Brush.linearGradient(listOf(colors.surfaceContainer, colors.tertiaryContainer)))
            drawCircle(colors.primary.copy(alpha = 0.68f), h * 0.67f, Offset(w * 0.15f, h * 0.89f))
            drawCircle(colors.tertiary.copy(alpha = 0.60f), h * 0.62f, Offset(w * 0.90f, h * 0.08f))
            repeat(5) { index ->
                val shift = (index - 2) * 7.dp.toPx()
                val wave = Path().apply {
                    moveTo(-w * 0.1f, 0.76f * h + shift)
                    cubicTo(w * 0.24f, -h * 0.63f + shift, w * 0.77f, h * 1.65f + shift, w * 1.1f, h * 0.21f + shift)
                }
                drawPath(wave, colors.surface.copy(alpha = if (index == 2) 0.94f else 0.60f),
                    style = Stroke(width = (if (index == 2) 3.dp else 1.dp).toPx()))
            }
        }
        val offset = (position - 0.5f) * travel
        var pane by remember { mutableStateOf(IntSize.Zero) }
        val localFinger = if (press > 0f) {
            finger - Offset((panel.width - pane.width) / 2f + offset, (panel.height - pane.height) / 2f)
        } else Offset.Unspecified
        Column(
            Modifier.fillMaxWidth(0.62f).padding(vertical = 22.dp)
                .absoluteOffset { IntOffset(offset.roundToInt(), 0) }
                .graphicsLayer {
                    scaleX = 1f + press * 0.04f
                    scaleY = 1f - press * 0.04f
                }
                .onSizeChanged { pane = it }
                .wuyuGlass(backdrop = backdrop, interaction = localFinger, pressed = press)
                .padding(horizontal = 12.dp, vertical = 21.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(material, textAlign = TextAlign.Center, color = colors.onSurface,
                style = MaterialTheme.typography.titleMedium)
            Text("左右拖动对比背景", textAlign = TextAlign.Center, color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall)
        }
    }
}
