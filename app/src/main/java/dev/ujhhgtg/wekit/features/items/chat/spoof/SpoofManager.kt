package dev.ujhhgtg.wekit.features.items.chat.spoof

import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.*
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun showSpoofManager(context: ComponentActivity) = showComposeDialog(context) {
    val account = remember { WeApi.selfWxId }
    val all by SpoofedMessageStore.all.collectAsState()
    var filter by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("长按消息 → 本机编辑，可修改文字、图片、视频或转账展示。仅影响本机显示，真实金额与消息不变。") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialogContent(title = { Text("本机消息编辑管理") }, text = { LazyColumn {
        item { Text(status) }
        item { Text(SpoofedMessageStore.loadStatus) }
        item { SegmentedColumn { item {
            TextFieldDialogWidget(title = "搜索会话 / 内容", value = filter, dialogTitle = "搜索", confirmLabel = "确定", dismissLabel = "取消", onValueChange = { filter = it })
        } } }
        items(all.filter { it.account == account && (it.talker.contains(filter, true) || it.text.orEmpty().contains(filter, true)) }, key = { "${it.talker}|${it.msgId}" }) { entry ->
            SegmentedColumn {
                item { BaseWidget(title = "${entry.kind} · ${entry.talker}", description = entry.text ?: entry.amount ?: "本机媒体替换", enabled = !busy,
                    onClick = { if (account == WeApi.selfWxId) SpoofMessageEditor.show(context, SpoofTarget.of(entry)) else status = "账号已切换，请重新打开" }) }
                item { BaseWidget(title = "恢复原显示", enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        try { withContext(Dispatchers.IO) { check(account == WeApi.selfWxId); SpoofedMessageStore.remove(entry.key) }; status = "已移除本机修改" }
                        catch (error: Exception) { status = "移除失败：${error.javaClass.simpleName}" }
                        finally { busy = false }
                    }
                }) }
            }
        }
    } }, dismissButton = { TextButton(onDismiss) { Text("关闭") } })
}
