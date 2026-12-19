package dev.ujhhgtg.wekit.activity.settings.wuyu

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.ujhhgtg.wekit.BuildConfig
import dev.ujhhgtg.wekit.activity.TransparentActivity
import dev.ujhhgtg.wekit.features.api.core.WeMessageApi
import dev.ujhhgtg.wekit.features.core.FeaturesProvider
import dev.ujhhgtg.wekit.features.core.ProcessFeatureSync
import dev.ujhhgtg.wekit.features.core.SwitchFeature
import dev.ujhhgtg.wekit.features.items.contacts.hidecontacts.hiddenContactsDiagnostics
import dev.ujhhgtg.wekit.features.items.miniapps.RemoveVideoAds
import dev.ujhhgtg.wekit.features.items.voip.CallFloatingWindow
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.BaseWidget
import dev.ujhhgtg.wekit.ui.content.m3.SegmentedColumn
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.utils.TargetProcesses
import dev.ujhhgtg.wekit.utils.android.showToast
import dev.ujhhgtg.wekit.utils.crash.RuntimeDiagnostics
import dev.ujhhgtg.wekit.wuyudex.WuyuDexBridge
import dev.ujhhgtg.wekit.utils.reflection.HostPatchExport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Local status snapshot: no account identifiers, message contents or network submission. */
private fun diagnosticRows(): List<Pair<String, String>> = buildList {
    add("遥遥领先 ${BuildConfig.VERSION_NAME}" to if (HostInfo.isHost)
        "微信 ${HostInfo.versionName}；进程 ${TargetProcesses.currentType}" else
        "请从微信内的模块设置打开，以查看真实加载状态")
    add("Wuyu自研解析" to WuyuDexBridge.ENGINE_VERSION)
    add("${BuildConfig.VERSION_NAME} 发布状态" to WuyuReleaseStatus.SUMMARY)
    addAll(WuyuReleaseStatus.remaining)
    if (!HostInfo.isHost) return@buildList
    add("运行资源" to RuntimeDiagnostics.resourceSummary())
    add("上次进程退出" to dev.ujhhgtg.wekit.utils.crash.ProcessExitDiagnostics.summary)
    add("进程时间线（最近 64 条）" to dev.ujhhgtg.wekit.utils.crash.ProcessTimeline.summary)
    add("输入推测已读" to dev.ujhhgtg.wekit.features.items.chat.PeerTypingStatus.diagnosticSummary())
    add("文件提交" to WeMessageApi.lastFileSubmission)
    add("外发视频" to dev.ujhhgtg.wekit.features.items.voip.VirtualVoipVideo.outgoingStatus)
    add("本机号码登录" to dev.ujhhgtg.wekit.features.items.system.NativePhoneLogin.lastAction)
    add("通话小窗" to CallFloatingWindow.lastAction)
    add("进程配置同步" to "已应用 ${ProcessFeatureSync.receivedUpdates} 次外部变化；最近异常：${ProcessFeatureSync.lastFailure ?: "无"}")
    add("小程序视频广告" to "${RemoveVideoAds.scriptStatus}；脚本状态仅代表当前进程")
    add("卡顿采样" to "${if (RuntimeDiagnostics.sampling) "开启" else "关闭"}；前台响应超过 1.5 秒时采样，最近 8 条写入本机，重启后保留；最近异常：${RuntimeDiagnostics.lastFailure ?: "无"}")
    addAll(hiddenContactsDiagnostics())
    FeaturesProvider.ALL_FEATURES.forEach { feature ->
        if (feature.technicalId == "密友2" && !dev.ujhhgtg.wekit.features.items.contacts.SecretFriends2.entryVisible) return@forEach
        val missing = feature.dexDelegates.filter { it.getDescriptorString().isNullOrBlank() }.map { it.key }
        val optional = feature.dexDelegates.count { !it.getDescriptorString().isNullOrBlank() && it.isPlaceholder }
        val desired = (feature as? SwitchFeature)?.isEnabled ?: true
        add(feature.technicalId to buildString {
            append(when {
                TargetProcesses.currentType !in feature.targetProcesses -> "在其他进程运行"
                feature.isActive -> "运行中"
                desired -> "已开启但未运行"
                else -> "已关闭"
            })
            if (missing.isNotEmpty()) append("；待解析：${missing.joinToString()}")
            if (optional > 0) append("；版本可选结构缺失 $optional 项")
            feature.lastActivationFailure?.let { error ->
                append("\n启用异常：").append(error.javaClass.name)
                error.stackTrace.take(6).forEach { append("\n").append(it.className).append('.').append(it.methodName).append(':').append(it.lineNumber) }
            }
        })
    }
    RuntimeDiagnostics.snapshot().forEachIndexed { index, record -> add("卡顿样本 ${index + 1}" to record) }
}

fun showWuyuDiagnostics(activity: ComponentActivity) {
    showComposeDialog(activity) {
        var revision by remember { mutableIntStateOf(0) }
        val scope = rememberCoroutineScope()
        var exporting by remember { mutableStateOf(false) }
        var exportStatus by remember { mutableStateOf("") }
        val rows = remember(revision) { diagnosticRows() }
        AlertDialogContent(title = { Text("运行诊断") }, text = {
            LazyColumn {
                item { Text("解析状态只说明目标是否找到，不代表功能已在手机验收。报告只在本机生成。") }
                if (HostInfo.isHost) item {
                    SegmentedColumn {
                        item { BaseWidget(title = if (RuntimeDiagnostics.sampling) "停止卡顿采样" else "开始卡顿采样",
                            description = "开启后返回微信复现卡顿，再回此页刷新查看采样。\n${WuyuReleaseStatus.STALLS}",
                            onClick = { RuntimeDiagnostics.setSampling(!RuntimeDiagnostics.sampling); revision++ }) }
                        item { BaseWidget(title = "刷新运行状态", onClick = { revision++ }) }
                        item { BaseWidget(title = "清空进程时间线", onClick = { dev.ujhhgtg.wekit.utils.crash.ProcessTimeline.clear(); revision++ }) }
                        item { BaseWidget(title = "清空卡顿样本", onClick = { RuntimeDiagnostics.clear(); revision++ }) }
                        item { BaseWidget(title = "导出当前热补丁", enabled = !exporting,
                            description = exportStatus.ifEmpty { "保存本进程实际加载的 Tinker 代码与顺序清单，不包含聊天数据。无需 ADB Root。" },
                            onClick = {
                                TransparentActivity.launch(activity) {
                                    val picker = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
                                        finish()
                                        if (uri == null) return@registerForActivityResult
                                        exporting = true
                                        exportStatus = "正在导出…"
                                        scope.launch {
                                            try {
                                                val count = withContext(Dispatchers.IO) {
                                                    activity.contentResolver.openOutputStream(uri, "wt")?.use { HostPatchExport.write(it) }
                                                        ?: error("导出文件无法打开")
                                                }
                                                exportStatus = if (count == 0) "当前进程未加载 Tinker 补丁，已保存输入清单" else "已导出 $count 个已加载补丁"
                                            } catch (error: Exception) {
                                                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                                                    runCatching { android.provider.DocumentsContract.deleteDocument(activity.contentResolver, uri) }
                                                }
                                                if (error is CancellationException) throw error
                                                exportStatus = "导出失败：${error.message.orEmpty()}"
                                            } finally { exporting = false }
                                        }
                                    }
                                    picker.launch("Wuyu-host-patches.zip")
                                }
                            }) }
                    }
                }
                rows.forEach { (title, state) -> item { SegmentedColumn { item { BaseWidget(title = title, description = state) } } } }
            }
        }, confirmButton = { TextButton(onClick = {
            val report = rows.joinToString("\n\n") { (title, state) -> "$title\n$state" }
            (activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText("Wuyu 运行诊断", report))
            showToast(activity, "诊断已复制")
        }) { Text("复制报告") } }, dismissButton = { TextButton(onDismiss) { Text("关闭") } })
    }
}
