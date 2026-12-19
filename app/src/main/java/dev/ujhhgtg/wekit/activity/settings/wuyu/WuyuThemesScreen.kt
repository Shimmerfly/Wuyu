package dev.ujhhgtg.wekit.activity.settings.wuyu

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import dev.ujhhgtg.wekit.features.items.beautify.Themes
import dev.ujhhgtg.wekit.utils.themes.ThemeArchive
import dev.ujhhgtg.wekit.utils.themes.ThemePackage
import dev.ujhhgtg.wekit.utils.themes.ThemeRepository
import dev.ujhhgtg.wekit.utils.themes.ThemeScan
import dev.ujhhgtg.wekit.utils.themes.BundledThemes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun WuyuThemesScreen(activity: ComponentActivity, onBack: () -> Unit) {
    // Also supplies the registry when this page is opened from a feature's Compose dialog.
    CompositionLocalProvider(LocalActivityResultRegistryOwner provides activity) {
        WuyuThemesContent(activity, onBack)
    }
}

@Composable
private fun WuyuThemesContent(activity: ComponentActivity, onBack: () -> Unit) {
    val colors = wuyuColors()
    val scope = rememberCoroutineScope()
    var scan by remember { mutableStateOf(ThemeScan(emptyList(), emptyList())) }
    var selectedId by remember { mutableStateOf(ThemeRepository.selectedId) }
    var previewId by remember { mutableStateOf(selectedId) }
    var busy by remember { mutableStateOf(true) }
    var feedback by remember { mutableStateOf("") }

    suspend fun refresh() {
        scan = withContext(Dispatchers.IO) { ThemeRepository.scan() }
        if (previewId != ThemeRepository.NONE && scan.themes.none { it.id == previewId }) previewId = ThemeRepository.NONE
    }

    LaunchedEffect(Unit) {
        try { refresh() } catch (error: Exception) {
            if (error is CancellationException) throw error
            feedback = "读取主题失败：${error.message}"
        } finally { busy = false }
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            feedback = "正在导入主题…"
            try {
                val imported = withContext(Dispatchers.IO) {
                    val input = activity.contentResolver.openInputStream(uri) ?: error("主题文件打开失败")
                    ThemeRepository.importZip(input)
                }
                refresh()
                previewId = imported.id
                feedback = "已导入 ${imported.name}，可在下方预览并应用。"
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                feedback = "导入失败：${error.message}"
            } finally { busy = false }
        }
    }
    val preview = scan.themes.firstOrNull { it.id == previewId }

    WuyuPage(title = "主题资源", onBack = onBack) {
        LazyColumn {
            item {
                WuyuDescription("导入与切换", "选择主题先预览，点击应用后加载新资源并启用主题。新打开的页面使用新主题；已绘制的页面需要重新进入，首页完整刷新可重启微信。主题与主题2互斥。")
            }
            item {
                WuyuRow("添加 16 套 Wuyu 内置主题", "包含 iOS 净白/深空、玉石、冰川、粉雾等；离线生成，不覆盖现有主题", enabled = !busy,
                    onClick = {
                        scope.launch {
                            busy = true
                            try {
                                val count = withContext(Dispatchers.IO) { BundledThemes.installMissing() }
                                refresh()
                                feedback = "新增 $count 套内置主题；选择后可预览并应用。"
                            } catch (error: Exception) {
                                if (error is CancellationException) throw error
                                feedback = "添加内置主题失败：${error.message}"
                            } finally { busy = false }
                        }
                    })
            }
            item {
                Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { importer.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                        enabled = !busy, modifier = Modifier.weight(1f)) { Text("导入 ZIP") }
                    OutlinedButton(onClick = {
                        scope.launch {
                            busy = true
                            try { refresh(); feedback = "主题列表已刷新" } catch (error: Exception) {
                                if (error is CancellationException) throw error
                                feedback = "刷新失败：${error.message}"
                            } finally { busy = false }
                        }
                    }, enabled = !busy, modifier = Modifier.weight(1f)) { Text("刷新") }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (feedback.isNotBlank()) Text(feedback, Modifier.padding(horizontal = 18.dp, vertical = 8.dp), color = colors.text)
            }
            item {
                val selectedName = scan.themes.firstOrNull { it.id == selectedId }?.name
                    ?: if (selectedId == ThemeRepository.NONE) "无" else "主题缺失或无效（$selectedId）"
                WuyuSectionHeader("已保存：$selectedName")
                WuyuRow("无", "恢复微信默认资源", enabled = !busy,
                    onClick = { previewId = ThemeRepository.NONE }, trailing = {
                        RadioButton(selected = previewId == ThemeRepository.NONE, enabled = !busy,
                            onClick = { previewId = ThemeRepository.NONE })
                    })
            }
            items(scan.themes, key = { it.id }) { theme ->
                WuyuRow(theme.name, "${theme.author} · ${theme.version}", enabled = !busy,
                    onClick = { previewId = theme.id }, trailing = {
                        RadioButton(selected = previewId == theme.id, enabled = !busy,
                            onClick = { previewId = theme.id })
                    })
            }
            if (scan.failures.isNotEmpty()) item {
                WuyuSectionHeader("无效主题")
                Text(scan.failures.joinToString("\n"), Modifier.padding(horizontal = 18.dp), color = colors.error)
            }
            item {
                Button(onClick = {
                    scope.launch {
                        busy = true
                        try {
                            Themes.applySelection(previewId)
                            selectedId = previewId
                            feedback = if (previewId == ThemeRepository.NONE) "主题已关闭。重新进入页面恢复默认资源，首页完整恢复可重启微信。"
                                else "主题已应用。重新进入页面查看新资源，首页完整刷新可重启微信。"
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                            feedback = "应用失败：${error.message}"
                        } finally { busy = false }
                    }
                }, enabled = !busy, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    Text(if (previewId == ThemeRepository.NONE) "应用：无主题" else "应用此主题")
                }
            }
            if (preview != null) {
                item { WuyuSectionHeader("资源预览 · ${preview.name}") }
                if (preview.description.isNotBlank()) item {
                    Text(preview.description, Modifier.padding(horizontal = 18.dp), color = colors.secondary)
                }
                item { ThemeImagePreview(preview, "home/background.png", "首页背景") }
                item { ThemeImagePreview(preview, "chat/background.png", "聊天背景") }
                if (preview.strings["wuyu.bubble.shape"] == "rounded" &&
                    preview.colors.containsKey("wuyu.bubble.incoming") && preview.colors.containsKey("wuyu.bubble.outgoing")) {
                    item {
                        val radius = (preview.strings["wuyu.bubble.radius_dp"]?.toIntOrNull()?.coerceIn(0, 32) ?: 18).dp
                        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("收到的消息气泡", color = Color(preview.colors["chat.text_bubble.left_text"] ?: 0xff1c1c1e.toInt()),
                                modifier = Modifier.background(Color(preview.colors.getValue("wuyu.bubble.incoming")), RoundedCornerShape(radius)).padding(14.dp))
                            Text("发送的消息气泡", color = Color(preview.colors["chat.text_bubble.right_text"] ?: -1),
                                modifier = Modifier.align(Alignment.End).background(Color(preview.colors.getValue("wuyu.bubble.outgoing")), RoundedCornerShape(radius)).padding(14.dp))
                        }
                    }
                } else {
                    item { ThemeImagePreview(preview, "chat/bubbles/text_left.png", "收到的消息气泡") }
                    item { ThemeImagePreview(preview, "chat/bubbles/text_right.png", "发送的消息气泡") }
                }
                item { WuyuSectionHeader("主题颜色", "${preview.colors.size} 项") }
                items(preview.colors.toList(), key = { "color:${it.first}" }) { (name, value) ->
                    WuyuRow(name, "#%08X".format(value), trailing = {
                        Box(Modifier.size(28.dp).background(Color(value)))
                    })
                }
                if (preview.colors.isEmpty()) item {
                    Text("未提供 colors.json，使用主题功能原有默认颜色。", Modifier.padding(18.dp), color = colors.secondary)
                }
                if (preview.strings.isNotEmpty()) {
                    item { WuyuSectionHeader("主题文字", "${preview.strings.size} 项") }
                    items(preview.strings.toList(), key = { "text:${it.first}" }) { (key, value) ->
                        WuyuRow(key, value, trailing = {})
                    }
                }
            }
            item {
                WuyuSectionHeader("ZIP 格式")
                Text("根目录或唯一一级文件夹包含 manifest.json（name、author、version、description，可选 id）；colors.json 与 strings.json 为扁平映射。PNG 资源沿用 home/、chat/、plus/、settings/、splash/ 固定路径。同 ID 导入不会覆盖已有主题。",
                    Modifier.padding(horizontal = 18.dp), color = colors.secondary)
                Spacer(Modifier.height(18.dp))
            }
        }
    }
}

private data class ThemeImageState(val bitmap: Bitmap?, val message: String)

@Composable
private fun ThemeImagePreview(theme: ThemePackage, path: String, title: String) {
    val colors = wuyuColors()
    val state by produceState<ThemeImageState?>(null, theme.id, path) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val file = ThemeArchive.resourceFile(ThemeRepository.directory(theme.id), path)
                if (file == null) ThemeImageState(null, "未提供此资源") else {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file.absolutePath, bounds)
                    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "图片解码失败" }
                    val options = BitmapFactory.Options().apply { inSampleSize = 1 }
                    while (bounds.outWidth / options.inSampleSize > 1024 || bounds.outHeight / options.inSampleSize > 1024) {
                        options.inSampleSize *= 2
                    }
                    val bitmap = BitmapFactory.decodeFile(file.absolutePath, options)
                        ?: error("图片解码失败")
                    ThemeImageState(bitmap, "${bounds.outWidth} × ${bounds.outHeight}")
                }
            }.getOrElse { ThemeImageState(null, it.message ?: "资源读取失败") }
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp)) {
        Text(title, color = colors.text)
        Text("$path · ${state?.message ?: "正在载入…"}", color = colors.secondary)
        state?.bitmap?.let { bitmap ->
            Box(Modifier.fillMaxWidth().height(if (path.contains("bubbles")) 100.dp else 220.dp)
                .background(colors.toolbar), contentAlignment = Alignment.Center) {
                Image(bitmap.asImageBitmap(), contentDescription = title, modifier = Modifier.fillMaxWidth(),
                    contentScale = ContentScale.Fit)
            }
        }
    }
}
