package dev.ujhhgtg.wekit.features.items.moments

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.activity.settings.wuyu.WuyuDescription
import dev.ujhhgtg.wekit.activity.settings.wuyu.WuyuRow
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.data
import dev.ujhhgtg.wekit.dexkit.dsl.dexClass
import dev.ujhhgtg.wekit.dexkit.dsl.dexConstructor
import dev.ujhhgtg.wekit.dexkit.dsl.dexMethod
import dev.ujhhgtg.wekit.features.api.net.WeNetSceneApi
import dev.ujhhgtg.wekit.features.api.ui.WeMomentsApi
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.RuntimeConfig
import dev.ujhhgtg.wekit.utils.hookAfterDirectly
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext

/** Uses the host's own op=1 scene and counts only successful onGYNetEnd responses as deleted. */
object BatchDeleteMoments : ClickableFeature(), IResolveDex {
    override val technicalId = "批量删除朋友圈"
    override val nameRes = R.string.wuyu135_moments_delete_name
    override val descriptionRes = R.string.wuyu135_moments_delete_description
    override val categoryIds = listOf(FeatureCategoryIds.MOMENTS)
    override val noSwitchWidget = true
    override val alwaysEnabled = true
    private val operationRunning = AtomicBoolean(false)

    private val classObjectOp by dexClass {
        matcher { usingEqStrings("MicroMsg.NetSceneSnsObjectOp", "/cgi-bin/micromsg-bin/mmsnsobjectop") }
    }
    private val ctorDelete by dexConstructor {
        matcher { declaredClass(classObjectOp.data.name); paramTypes("long", "int") }
    }
    private val methodReceipt by dexMethod {
        matcher {
            declaredClass(classObjectOp.data.name)
            name = "onGYNetEnd"
            paramTypes("int", "int", "int", "java.lang.String", null, "[B")
            returnType("void")
        }
    }

    private data class Entry(val id: Long, val time: Long, val text: String)

    private suspend fun scan(owner: String): List<Entry> = withContext(Dispatchers.IO) {
        val result = mutableListOf<Entry>()
        WeMomentsApi.rawQuerySnsInfo(
            "SELECT snsId, createTime FROM SnsInfo WHERE userName = ? AND snsId != 0 ORDER BY createTime DESC",
            arrayOf(owner),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                coroutineContext.ensureActive()
                val id = cursor.getLong(0)
                val info = WeMomentsApi.getSnsInfoBySnsId(id) ?: continue
                if (WeMomentsApi.getOwnerWxId(info) != owner) continue
                val content = WeMomentsApi.getMomentContent(info)
                result += Entry(id, cursor.getLong(1), content?.contentText?.take(100)?.ifBlank { null }
                    ?: content?.cardTitle?.take(100)?.ifBlank { null } ?: "图片、视频或其他朋友圈")
            }
        }
        result.distinctBy { it.id }
    }

    private suspend fun delete(entry: Entry, owner: String, account: java.nio.file.Path): String {
        check(RuntimeConfig.userDataDir == account && RuntimeConfig.loggedInWxId == owner) { "账号已切换，操作停止" }
        val info = withContext(Dispatchers.IO) { WeMomentsApi.getSnsInfoBySnsId(entry.id) }
            ?: return "条目已不存在"
        check(WeMomentsApi.getOwnerWxId(info) == owner) { "条目不属于当前账号，操作停止" }
        val scene = ctorDelete.newInstance(entry.id, 1)
        val receipt = CompletableDeferred<Pair<Int, Int>>()
        val handle = methodReceipt.method.hookAfterDirectly {
            if (thisObject === scene) receipt.complete((args[1] as Int) to (args[2] as Int))
        }
        return try {
            check(RuntimeConfig.userDataDir == account && RuntimeConfig.loggedInWxId == owner) { "账号已切换，操作停止" }
            if (!WeNetSceneApi.sendNetSceneAccepted(scene)) "提交失败"
            else {
                val response = withTimeoutOrNull(30_000) { receipt.await() }
                when {
                    response == null -> "回执超时，结果未知，请重新扫描核对"
                    response.first == 0 && response.second == 0 -> "删除成功"
                    else -> "删除失败（${response.first}/${response.second}）"
                }
            }
        } finally { handle.unhook() }
    }

    override fun onClick(context: ComponentActivity) {
        showComposeDialog(context) {
            val scope = rememberCoroutineScope()
            var entries by remember { mutableStateOf(emptyList<Entry>()) }
            var selected by remember { mutableStateOf(emptySet<Long>()) }
            var results by remember { mutableStateOf(emptyMap<Long, String>()) }
            var scannedOwner by remember { mutableStateOf("") }
            var scannedAccount by remember { mutableStateOf<java.nio.file.Path?>(null) }
            var busy by remember { mutableStateOf(false) }
            var deleting by remember { mutableStateOf(false) }
            var stop by remember { mutableStateOf(false) }
            var confirm by remember { mutableStateOf(false) }
            var status by remember { mutableStateOf("只扫描本机已缓存的本人朋友圈；未加载的历史内容不会列出。") }
            val date = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }

            AlertDialog(onDismissRequest = { if (!busy) onDismiss() }, title = { Text("批量删除朋友圈") }, text = {
                Column {
                    WuyuDescription("执行状态", status)
                    WuyuRow("扫描本人朋友圈", enabled = !busy, onClick = {
                        scope.launch {
                            busy = true
                            try {
                                val owner = RuntimeConfig.loggedInWxId
                                check(owner.isNotBlank()) { "尚未登录微信" }
                                val account = RuntimeConfig.userDataDir
                                val found = scan(owner)
                                check(account == RuntimeConfig.userDataDir && owner == RuntimeConfig.loggedInWxId) { "扫描中账号发生变化" }
                                entries = found; selected = emptySet(); results = emptyMap()
                                scannedOwner = owner; scannedAccount = account
                                status = "找到 ${found.size} 条本机缓存记录，请选择需要删除的条目。"
                            } catch (error: Exception) {
                                if (error is CancellationException) throw error
                                status = "扫描失败：${error.message}"
                            } finally { busy = false }
                        }
                    })
                    if (entries.isNotEmpty()) WuyuRow("${if (selected.size == entries.size) "取消全选" else "全选"} · 已选 ${selected.size}",
                        enabled = !busy, onClick = { selected = if (selected.size == entries.size) emptySet() else entries.map { it.id }.toSet() })
                    LazyColumn(Modifier.heightIn(max = 350.dp)) {
                        items(entries, key = { it.id }) { entry ->
                            WuyuRow(date.format(Date(entry.time * 1000)), entry.text + (results[entry.id]?.let { "\n$it" } ?: ""),
                                enabled = !busy, onClick = { selected = if (entry.id in selected) selected - entry.id else selected + entry.id },
                                trailing = { Checkbox(entry.id in selected, enabled = !busy, onCheckedChange = { checked ->
                                    selected = if (checked) selected + entry.id else selected - entry.id
                                }) })
                        }
                    }
                }
            }, confirmButton = {
                if (deleting) TextButton(onClick = { stop = true }) { Text("停止后续删除") }
                else TextButton(enabled = !busy && selected.isNotEmpty(), onClick = { confirm = true }) { Text("删除所选 ${selected.size} 条") }
            }, dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("关闭") } })

            if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("确认永久删除") },
                text = { Text("将永久删除所选 ${selected.size} 条本人朋友圈，无法撤销。每条间隔 1 秒；可以停止尚未发出的请求。") },
                confirmButton = { TextButton(onClick = {
                    confirm = false
                    val account = scannedAccount ?: return@TextButton
                    if (!operationRunning.compareAndSet(false, true)) { status = "另一项删除操作尚未结束"; return@TextButton }
                    val pending = entries.filter { it.id in selected }
                    busy = true; deleting = true; stop = false
                    scope.launch {
                        var completed = 0
                        var succeeded = 0
                        try {
                            for (entry in pending) {
                                if (stop) break
                                coroutineContext.ensureActive()
                                status = "正在处理 ${completed + 1}/${pending.size}；已确认删除 $succeeded 条"
                                val result = delete(entry, scannedOwner, account)
                                results = results + (entry.id to result)
                                completed++
                                if (result == "删除成功") { succeeded++; selected = selected - entry.id }
                                if (result.startsWith("回执超时")) { stop = true; break }
                                if (completed < pending.size && !stop) delay(1_000)
                            }
                            status = "${if (stop) "已停止" else "已完成"}：处理 $completed/${pending.size} 条，确认删除 $succeeded 条；其余结果见条目。"
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                            status = "已停止：${error.message}；确认删除 $succeeded 条。"
                        } finally { busy = false; deleting = false; operationRunning.set(false) }
                    }
                }) { Text("永久删除") } }, dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } })
        }
    }
}
