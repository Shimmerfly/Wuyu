package dev.ujhhgtg.wekit.activity.settings.wuyu

import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Cloud_download
import com.composables.icons.materialsymbols.outlined.Delete
import dev.ujhhgtg.wekit.extensions.ExtensionPackState
import dev.ujhhgtg.wekit.extensions.ExtensionPacks
import dev.ujhhgtg.wekit.extensions.PythonRuntimePack
import java.util.Locale

@Composable
fun WuyuPackScreen(
    entry: WuyuPackEntry,
    activity: ComponentActivity,
    autoDownload: Boolean,
    onBack: () -> Unit,
) {
    val pack = remember(entry.id) { ExtensionPacks.byId(entry.id) }
    if (pack == null) {
        WuyuPage(title = entry.title, onBack = onBack) {
            WuyuDescription(entry.title, "扩展包未加载")
        }
        return
    }

    LaunchedEffect(pack.id) {
        ExtensionPacks.refresh(pack)
        ExtensionPacks.checkUpdates()
    }
    LaunchedEffect(pack.id, autoDownload) {
        if (autoDownload) {
            ExtensionPacks.refresh(pack)
            val state = ExtensionPacks.stateFlow(pack).value
            if (state is ExtensionPackState.NotInstalled || state is ExtensionPackState.Failed) {
                ExtensionPacks.download(pack)
            }
        }
    }

    val state by ExtensionPacks.stateFlow(pack).collectAsState()
    val colors = wuyuColors()
    var confirmDelete by remember { mutableStateOf(false) }
    val supported = pack.isSupported()
    val installed = state is ExtensionPackState.Installed || state is ExtensionPackState.UpdateAvailable
    val mountedVersion = if (pack === PythonRuntimePack) PythonRuntimePack.mounted()?.manifest?.version else null
    val restartRequired = mountedVersion != null && mountedVersion != pack.installedManifest()?.version

    WuyuPage(title = entry.title, onBack = onBack) {
        LazyColumn {
            item { WuyuDescription(entry.title, entry.description) }
            item { WuyuSectionHeader("安装状态") }
            item {
                WuyuRow(
                    title = if (supported) packStateTitle(state) else "当前设备不支持",
                    description = when (state) {
                        is ExtensionPackState.Failed -> (state as ExtensionPackState.Failed).reason
                        else -> if (restartRequired) "需要重启微信以启用新版本" else null
                    },
                    trailing = {},
                )
            }
            if (state is ExtensionPackState.Downloading) {
                val download = state as ExtensionPackState.Downloading
                item {
                    LinearProgressIndicator(
                        progress = { download.progress },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
                    )
                }
                item {
                    WuyuRow(
                        title = "取消下载",
                        description = "${formatPackBytes(download.bytesDownloaded)} / ${formatPackBytes(download.bytesTotal)}",
                        onClick = { ExtensionPacks.cancelDownload(pack) },
                    )
                }
            } else if (state !is ExtensionPackState.Verifying && supported) {
                item { WuyuSectionHeader("管理") }
                item {
                    WuyuRow(
                        title = when (state) {
                            is ExtensionPackState.UpdateAvailable -> "更新扩展包"
                            is ExtensionPackState.Failed -> "重试下载"
                            is ExtensionPackState.Installed -> "重新下载"
                            else -> "下载扩展包"
                        },
                        onClick = { ExtensionPacks.download(pack) },
                        trailing = {
                            Icon(MaterialSymbols.Outlined.Cloud_download, contentDescription = null, tint = colors.accent)
                        },
                    )
                }
                if (installed) {
                    item {
                        WuyuRow(
                            title = "删除本地扩展包",
                            description = if (pack.isInUse()) "正在使用，暂不可删除" else null,
                            onClick = { confirmDelete = true },
                            enabled = !pack.isInUse(),
                            trailing = {
                                Icon(MaterialSymbols.Outlined.Delete, contentDescription = null, tint = colors.error)
                            },
                        )
                    }
                }
            }
            item { Spacer(Modifier.height(18.dp)) }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除扩展包") },
            text = { Text("确认删除 ${entry.title} 的本地文件？") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    if (!ExtensionPacks.delete(pack)) {
                        Toast.makeText(activity, "扩展包正在使用", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("取消") }
            },
        )
    }
}

private fun packStateTitle(state: ExtensionPackState): String = when (state) {
    is ExtensionPackState.NotInstalled -> "未安装"
    is ExtensionPackState.Downloading -> "正在下载"
    is ExtensionPackState.Verifying -> "正在校验"
    is ExtensionPackState.Installed -> "已安装 ${state.version}"
    is ExtensionPackState.UpdateAvailable -> "可更新 ${state.installedVersion} → ${state.latestVersion}"
    is ExtensionPackState.Failed -> "下载失败"
}

private fun formatPackBytes(bytes: Long): String {
    if (bytes < 1024) return "${bytes}B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.1fKB", kb)
    return String.format(Locale.US, "%.1fMB", kb / 1024.0)
}
