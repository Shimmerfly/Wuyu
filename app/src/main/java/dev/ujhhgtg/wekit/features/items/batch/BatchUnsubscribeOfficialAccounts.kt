package dev.ujhhgtg.wekit.features.items.batch

import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.*
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.*
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.wuyudex.WuyuDexBridge
import kotlinx.coroutines.*

/** Calls the native network operation. Deleting local contacts is never an unsubscribe. */
object BatchUnsubscribeOfficialAccounts : ClickableFeature(), IResolveDex {
    override val technicalId = "批量取关公众号"
    override val nameRes = R.string.wuyu138_unsubscribe_name
    override val descriptionRes = R.string.wuyu138_unsubscribe_desc
    override val categoryIds = listOf(FeatureCategoryIds.BATCH)
    override val noSwitchWidget = true
    private val plugin by dexClass()
    private val constructor by dexConstructor()
    private val activity by dexField()
    private val unsubscribe by dexMethod()
    override fun resolveDex(dexKit: WuyuDexBridge) {
        val classes = dexKit.findClass { matcher { usingEqStrings("MicroMsg.FlutterBizConversationPlugin", "batch unsubscribe finished, reload now") } }
        if (classes.isEmpty()) {
            val reason = "此宿主未包含 Flutter 公众号批量取关入口"
            plugin.setPlaceholderDescriptor(true, reason); constructor.setPlaceholderDescriptor(true, reason)
            activity.setPlaceholderDescriptor(true, reason); unsubscribe.setPlaceholderDescriptor(true, reason)
            return
        }
        val hostName = classes.single().name
        plugin.setDescriptor(hostName)
        constructor.loadDescriptor(dexKit.findMethod { matcher { declaredClass = hostName; name = "<init>"; paramTypes("int") } }.single().descriptor)
        activity.setDescriptor(dexKit.findField { matcher { declaredClass = hostName; type = "android.app.Activity" } }.single())
        unsubscribe.setDescriptor(dexKit.findMethod { matcher { declaredClass = hostName; name = "unSubscribeAllContacts"; paramTypes("java.util.List"); returnType = "void" } }.single())
    }
    private data class Account(val id: String, val title: String)
    private fun load(): List<Account> = buildList {
        WeDatabaseApi.rawQuery("SELECT r.username,r.conRemark,r.nickname FROM rcontact r LEFT JOIN rconversation c ON c.username=r.username " +
            "WHERE r.username GLOB 'gh_*' AND (r.type & 1) != 0 ORDER BY c.conversationTime DESC,r.nickname").use { cursor ->
            while (cursor.moveToNext()) add(Account(cursor.getString(0), cursor.getString(1).orEmpty().ifBlank { cursor.getString(2).orEmpty().ifBlank { cursor.getString(0) } }))
        }
    }
    override fun onClick(context: ComponentActivity) = showComposeDialog(context) {
        val account = remember { WeApi.selfWxId }
        val db = remember { WeDatabaseApi.db }
        val scope = rememberCoroutineScope()
        var accounts by remember { mutableStateOf(emptyList<Account>()) }
        var selected by remember { mutableStateOf(emptySet<String>()) }
        var query by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var confirm by remember { mutableStateOf(false) }
        var stop by remember { mutableStateOf(false) }
        var status by remember { mutableStateOf(if (plugin.isPlaceholder) "当前微信没有原生批量取关入口" else "选中公众号后提交微信原生取关，每批最多 20 个。") }
        fun checkAccount() { check(account.isNotBlank() && account == WeApi.selfWxId && db === WeDatabaseApi.db) { "账号已切换，请重新打开" } }
        val filtered = accounts.filter { it.title.contains(query, true) || it.id.contains(query, true) }
        AlertDialogContent(title = { Text("批量取关公众号") }, text = { LazyColumn {
            item { SegmentedColumn {
                item { BaseWidget(title = "读取关注列表", enabled = !busy && !plugin.isPlaceholder, onClick = { scope.launch {
                    busy = true; confirm = false
                    try { checkAccount(); val loaded = withContext(Dispatchers.IO) { load() }; checkAccount(); accounts = loaded; selected = emptySet(); status = "共 ${loaded.size} 个已关注公众号" }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) { status = "读取失败：${error.javaClass.simpleName}" }
                    finally { busy = false }
                } }) }
                item { TextFieldDialogWidget(title = "搜索", value = query, dialogTitle = "搜索公众号", confirmLabel = "确定", dismissLabel = "取消", onValueChange = { query = it; confirm = false }) }
                item { BaseWidget(title = "全选搜索结果 ${filtered.size}", enabled = !busy, onClick = { selected = filtered.map { it.id }.toSet(); confirm = false }) }
            } }
            item { Text(status) }
            items(filtered, key = { it.id }) { entry -> SegmentedColumn { item {
                BaseWidget(title = "${if (entry.id in selected) "✓ " else ""}${entry.title}", description = entry.id, enabled = !busy, onClick = {
                    selected = if (entry.id in selected) selected - entry.id else selected + entry.id; confirm = false
                })
            } } }
            item { SegmentedColumn { item { BaseWidget(title = if (confirm) "确认取关 ${selected.size} 个公众号" else "取关所选 ${selected.size} 个", enabled = !busy && selected.isNotEmpty() && !plugin.isPlaceholder, onClick = {
                if (!confirm) confirm = true else {
                    val targets = selected.toList(); busy = true; stop = false; confirm = false
                    scope.launch {
                        var confirmed = 0
                        try {
                            for (batch in targets.chunked(20)) {
                                ensureActive(); if (stop) break; checkAccount()
                                val instance = constructor.newInstance(0)
                                activity.field.set(instance, context)
                                unsubscribe.method.invoke(instance, ArrayList(batch))
                                status = "请求已提交，等待本机关注状态同步…"
                                var remaining = batch.toSet()
                                for (attempt in 0 until 15) {
                                    delay(1000); checkAccount()
                                    val followed = withContext(Dispatchers.IO) { load().map { it.id }.toSet() }; checkAccount()
                                    remaining = batch.filter { it in followed }.toSet()
                                    if (remaining.isEmpty() || stop) break
                                }
                                confirmed += batch.size - remaining.size
                                selected = selected - (batch.toSet() - remaining)
                                status = "本机已同步取关 $confirmed/${targets.size}；${remaining.size} 个仍关注或等待同步"
                                if (remaining.isNotEmpty()) break // Do not stack requests after an unknown result.
                            }
                            status += if (stop) "；已停止后续批次" else "；请重新读取核对"
                        } catch (cancelled: CancellationException) { throw cancelled }
                          catch (error: Exception) { status = "操作停止：${error.javaClass.simpleName}；已同步 $confirmed 个，重新读取核对" }
                        finally { busy = false }
                    }
                }
            }) } } }
            if (busy) item { TextButton({ stop = true }) { Text("停止后续批次") } }
        } }, dismissButton = { TextButton(onDismiss) { Text(if (busy) "关闭并停止后续批次" else "关闭") } })
    }
}
