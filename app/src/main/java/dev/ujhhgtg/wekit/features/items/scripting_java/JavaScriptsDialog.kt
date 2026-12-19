package dev.ujhhgtg.wekit.features.items.scripting_java

import androidx.activity.ComponentActivity
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.SwitchWidget
import dev.ujhhgtg.wekit.ui.content.m3.lazySegmentedItems
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.android.ScriptDirectoryActions
import dev.ujhhgtg.wekit.utils.fs.KnownPaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.io.path.name

fun showJavaScriptsDialog(activity: ComponentActivity) {
    showComposeDialog(activity) {
        CompositionLocalProvider(LocalActivityResultRegistryOwner provides activity) {
        val entries by JavaScriptingHook.entries.collectAsState()
        val scope = rememberCoroutineScope()
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        var creating by remember { mutableStateOf(false) }
        var newId by remember { mutableStateOf("") }
        val path = KnownPaths.scriptRoot.resolve("scripts_java").toFile()
        fun runAction(action: () -> Unit) {
            busy = true
            error = null
            scope.launch {
                val result = withContext(Dispatchers.IO) { runCatching(action) }
                error = result.exceptionOrNull()?.message
                busy = false
            }
        }
        val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) runAction {
                val archive = File(activity.cacheDir, "java-script-${System.nanoTime()}.zip")
                try {
                    val archiveName = activity.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    } ?: archive.name
                    activity.contentResolver.openInputStream(uri)!!.use { input ->
                        archive.outputStream().use { input.copyTo(it) }
                    }
                    JavaScriptFiles.import(JavaScriptingHook.scriptsDirectory.toFile(), archive, archiveName)
                    JavaScriptingHook.refresh()
                } finally { archive.delete() }
            }
        }
        LaunchedEffect(Unit) { runAction { JavaScriptingHook.refresh() } }
        AlertDialogContent(
            title = { Text("Java 脚本") },
            text = {
                Column {
                    Text(path.absolutePath)
                    Text(if (JavaScriptingHook.isActive) "启用的脚本随微信启动；修改文件后点击重载。" else "引擎尚未启用。先开启引擎，再启用脚本。")
                    Row {
                        TextButton(onClick = { ScriptDirectoryActions.copy(activity, path) }) { Text("复制路径") }
                        TextButton(onClick = { ScriptDirectoryActions.open(activity, path) }) { Text("打开目录") }
                    }
                    Row {
                        TextButton(enabled = !busy, onClick = { creating = true }) { Text("新建") }
                        TextButton(enabled = !busy, onClick = { importer.launch(arrayOf("application/zip", "application/octet-stream")) }) { Text("导入 ZIP") }
                        TextButton(enabled = !busy, onClick = { runAction { JavaScriptingHook.refresh() } }) { Text("刷新") }
                    }
                    if (busy) Text("正在处理…")
                    error?.let { Text(it) }
                    if (entries.isEmpty()) Text("暂无脚本，新建或导入后默认停用。")
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                        lazySegmentedItems(entries, key = { it.dir.name }) { entry ->
                            Column {
                                SwitchWidget(
                                    title = entry.info.name,
                                    description = buildString {
                                        append(entry.dir.name)
                                        append(if (entry.loaded) " · 已加载" else if (entry.enabled) " · 已启用，未加载" else " · 已停用")
                                        entry.info.version?.let { append(" · $it") }
                                        entry.error?.let { append("\n$it") }
                                    },
                                    checked = entry.enabled,
                                    enabled = !busy && (entry.valid || entry.enabled),
                                    isError = entry.error != null,
                                    onCheckedChange = { enabled -> runAction { JavaScriptingHook.setScriptEnabled(entry.dir, enabled) } },
                                )
                                TextButton(enabled = !busy && entry.enabled && JavaScriptingHook.isActive,
                                    onClick = { runAction { JavaScriptingHook.reload(entry.dir.name) } }) { Text("重载此脚本") }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
            dismissButton = { TextButton(enabled = !busy && JavaScriptingHook.isActive,
                onClick = { runAction { JavaScriptingHook.reloadAll() } }) { Text("全部重载") } },
        )
        if (creating) AlertDialog(
            onDismissRequest = { creating = false },
            title = { Text("新建 Java 脚本") },
            text = { OutlinedTextField(value = newId, onValueChange = { newId = it }, label = { Text("目录名称，如 my_script") }, singleLine = true) },
            confirmButton = { TextButton(onClick = {
                creating = false
                runAction {
                    JavaScriptFiles.create(JavaScriptingHook.scriptsDirectory.toFile(), newId.trim())
                    JavaScriptingHook.refresh()
                }
            }) { Text("创建") } },
            dismissButton = { TextButton(onClick = { creating = false }) { Text("取消") } },
        )
        }
    }
}
