package dev.ujhhgtg.wekit.features.items.beautify.theme2

import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.items.beautify.Theme2
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.*
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import kotlinx.coroutines.*

fun showTheme2Settings(activity: ComponentActivity, onClosed: () -> Unit) {
    showComposeDialog(activity) {
        DisposableEffect(dialog) { dialog.setOnDismissListener { onClosed() }; onDispose {} }
        CompositionLocalProvider(LocalActivityResultRegistryOwner provides activity) {
            Theme2Settings(activity, onDismiss)
        }
    }
}
@Composable
private fun Theme2Settings(activity: ComponentActivity, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val lease = remember { Theme2Store.beginPreview() }
    DisposableEffect(lease) { onDispose { Theme2Store.closePreview(lease) } }
    var config by remember { mutableStateOf(Theme2Store.read()) }
    var preview by remember { mutableStateOf<Theme2Config?>(null) }
    var tab by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val tabNames = listOf(R.string.wpt_tab_home, R.string.wpt_tab_contacts, R.string.wpt_tab_discover, R.string.wpt_tab_me)
    fun replacePreview(value: Theme2Config) { Theme2Store.retainPreview(lease, value); preview = value }
    fun apply(value: Theme2Config) { Theme2.apply(value); config = value; preview = null; Theme2Store.retainPreview(lease, value) }
    fun color(input: String, update: (Int) -> Theme2Config) {
        runCatching { Color.parseColor(input) }.onSuccess { apply(update(it)); status = "" }.onFailure { status = activity.getString(R.string.wpt_color_error) }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            try {
                val file = withContext(Dispatchers.IO) { Theme2Store.copyImage(activity.contentResolver.openInputStream(uri) ?: error("图片打开失败"), lease) }
                val styles = config.tabs.toMutableList(); styles[tab] = styles[tab].copy(asset = file.name)
                replacePreview(config.copy(tabs = styles)); status = activity.getString(R.string.wpt_preview_notice)
            } catch (error: Exception) { if (error is CancellationException) throw error; status = error.message.orEmpty() } finally { busy = false }
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            try { replacePreview(withContext(Dispatchers.IO) { Theme2Store.importZip(activity.contentResolver.openInputStream(uri) ?: error("ZIP 打开失败"), lease) }); status = activity.getString(R.string.wpt_preview_notice) }
            catch (error: Exception) { if (error is CancellationException) throw error; status = error.message.orEmpty() } finally { busy = false }
        }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) scope.launch {
            busy = true
            try { withContext(Dispatchers.IO) { Theme2Store.exportZip(config, activity.contentResolver.openOutputStream(uri) ?: error("ZIP 写入失败")) }; status = activity.getString(R.string.wpt_exported) }
            catch (error: Exception) { if (error is CancellationException) throw error; status = error.message.orEmpty() } finally { busy = false }
        }
    }
    val shown = preview ?: config
    val style = shown.tabs[tab]
    val bitmap by produceState<android.graphics.Bitmap?>(null, style.asset) {
        value = null
        if (style.asset.isNotBlank()) {
            try { value = withContext(Dispatchers.IO) { Theme2Store.decode(Theme2Store.asset(style.asset), 768) } }
            catch (error: Exception) { if (error is CancellationException) throw error; status = "图片预览失败：${error.message.orEmpty()}" }
        }
    }
    AlertDialogContent(title = { Text(stringResource(R.string.wpt_theme_name)) }, text = {
        LazyColumn {
            item { SegmentedColumn(title = stringResource(R.string.wpt_theme_scope)) {
                item { BaseWidget(title = stringResource(if (Theme2.isActive) R.string.wpt_active else R.string.wpt_inactive), description = stringResource(R.string.wpt_theme_notice)) }
                item { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton({ importer.launch(arrayOf("application/zip", "application/octet-stream")) }, enabled = !busy, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.wpt_import_zip)) }
                    TextButton({ exporter.launch("Wuyu-theme2.zip") }, enabled = !busy, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.wpt_export_zip)) }
                } }
                if (status.isNotBlank()) item { BaseWidget(title = status) }
            } }
            item { SegmentedColumn(title = stringResource(R.string.wpt_tab_backgrounds)) {
                tabNames.forEachIndexed { index, title -> item { RadioButtonWidget(title = stringResource(title), selected = tab == index, enabled = !busy, onClick = { tab = index }) } }
                item { BaseWidget(title = stringResource(R.string.wpt_pick_image), enabled = !busy && preview == null, onClick = { picker.launch(arrayOf("image/*")) }) }
                bitmap?.let { image -> item { Image(image.asImageBitmap(), contentDescription = stringResource(R.string.wpt_image_preview), contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().height(160.dp)) } }
                item { IntNumberPickerWidget(title = stringResource(R.string.wpt_opacity), value = style.opacity, startInt = 0, endInt = 100, valueSuffix = "%", enabled = !busy && preview == null, onValueChange = { opacity ->
                    val styles = config.tabs.toMutableList(); styles[tab] = styles[tab].copy(opacity = opacity); apply(config.copy(tabs = styles))
                }) }
                item { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton({ preview?.let(::apply); status = activity.getString(R.string.wpt_applied) }, enabled = !busy && preview != null, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.wpt_apply_preview)) }
                    TextButton({ preview = null; Theme2Store.retainPreview(lease, config); status = "" }, enabled = !busy && preview != null, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.dialog_cancel)) }
                } }
                item { BaseWidget(title = stringResource(R.string.wpt_restore_tab), enabled = !busy && preview == null, onClick = {
                    val styles = config.tabs.toMutableList(); styles[tab] = TabStyle(); apply(config.copy(tabs = styles))
                }) }
            } }
            item { SegmentedColumn(title = stringResource(R.string.wpt_bubble_colors)) {
                item { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton({ apply(config.copy(bubbles = true, incoming = 0xffe5e5ea.toInt(), outgoing = 0xff007aff.toInt(),
                        incomingText = 0xff1c1c1e.toInt(), outgoingText = Color.WHITE, bubbleRadiusDp = 18)) },
                        enabled = !busy && preview == null, modifier = Modifier.weight(1f)) { Text("iOS 浅色气泡") }
                    TextButton({ apply(config.copy(bubbles = true, incoming = 0xff3a3a3c.toInt(), outgoing = 0xff0a84ff.toInt(),
                        incomingText = Color.WHITE, outgoingText = Color.WHITE, bubbleRadiusDp = 18)) },
                        enabled = !busy && preview == null, modifier = Modifier.weight(1f)) { Text("iOS 深色气泡") }
                } }
                item { SwitchWidget(title = stringResource(R.string.wpt_color_text_bubbles), checked = config.bubbles, enabled = !busy && preview == null, onCheckedChange = { apply(config.copy(bubbles = it)) }) }
                item { IntNumberPickerWidget(title = "气泡圆角", value = config.bubbleRadiusDp, startInt = 0, endInt = 32,
                    valueSuffix = "dp", enabled = !busy && preview == null,
                    onValueChange = { apply(config.copy(bubbleRadiusDp = it)) }) }
                listOf(R.string.wpt_incoming_background to config.incoming, R.string.wpt_outgoing_background to config.outgoing,
                    R.string.wpt_incoming_text to config.incomingText, R.string.wpt_outgoing_text to config.outgoingText).forEachIndexed { index, (title, value) -> item {
                    TextFieldDialogWidget(title = stringResource(title), value = "#%08X".format(value), enabled = !busy && preview == null,
                        dialogTitle = stringResource(title), confirmLabel = stringResource(R.string.dialog_confirm), dismissLabel = stringResource(R.string.dialog_cancel), onValueChange = { input -> color(input) { parsed -> when (index) {
                            0 -> config.copy(incoming = parsed); 1 -> config.copy(outgoing = parsed); 2 -> config.copy(incomingText = parsed); else -> config.copy(outgoingText = parsed)
                        } } })
                } }
                item { BaseWidget(title = stringResource(R.string.wpt_restore_all), enabled = !busy && preview == null, onClick = { apply(Theme2Config()) }) }
            } }
        }
    }, dismissButton = { TextButton(close, enabled = !busy) { Text(stringResource(R.string.dialog_close)) } })
}
