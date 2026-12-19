package dev.ujhhgtg.wekit.features.items.batch

import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.core.WeConversationApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.*
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import kotlinx.coroutines.*

object CategoryConversationCleanup : ClickableFeature() {
    override val technicalId = "分类清理会话"
    override val nameRes = R.string.wuyu138_cleanup_name
    override val descriptionRes = R.string.wuyu138_cleanup_desc
    override val categoryIds = listOf(FeatureCategoryIds.BATCH)
    override val noSwitchWidget = true
    private val excluded = setOf("officialaccounts", "notification_messages", "notifymessage", "fmessage", "medianote", "floatbottle",
        "qqmail", "tmessage", "blogapp", "weixin", "helper_entry", "brandsessionholder", "brandservicesessionholder", "filehelper",
        "mphelper", "qqsafe", "weibo", "voiceassist", "exmail_tool", "qqfriend", "newsapp")
    private data class Entry(val id: String, val name: String, val unread: Int, val category: String, val dnd: Boolean?)

    private fun scan(): List<Entry> = buildList {
        WeDatabaseApi.rawQuery("SELECT c.username, c.unReadCount, r.conRemark, r.nickname, r.type, r.lvbuff, b.type " +
            "FROM rconversation c LEFT JOIN rcontact r ON r.username=c.username LEFT JOIN bizinfo b ON b.username=c.username ORDER BY c.conversationTime DESC").use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                if (id in excluded) continue
                val group = id.endsWith("@chatroom")
                val official = id.startsWith("gh_")
                if (!group && !official && (id.contains('@') || cursor.isNull(4) || cursor.getInt(4) and 1 == 0)) continue
                val category = if (group) "群聊" else if (official) {
                    if (cursor.isNull(6)) "公众号" else if (cursor.getInt(6) == 0) "订阅号" else "公众号"
                } else "单聊"
                val dnd = if (group) WeConversationApi.parseChatRoomNotify(if (cursor.isNull(5)) null else cursor.getBlob(5))?.let { it == 0 }
                    else if (cursor.isNull(4)) null else cursor.getInt(4) and 512 != 0
                add(Entry(id, cursor.getString(2).orEmpty().ifBlank { cursor.getString(3).orEmpty().ifBlank { id } }, cursor.getInt(1), category, dnd))
            }
        }
    }

    override fun onClick(context: ComponentActivity) = showComposeDialog(context) {
        val account = remember { WeApi.selfWxId }
        val database = remember { WeDatabaseApi.db }
        val scope = rememberCoroutineScope()
        var entries by remember { mutableStateOf(emptyList<Entry>()) }
        var categories by remember { mutableStateOf(setOf("公众号", "订阅号")) }
        var onlyDnd by remember { mutableStateOf(false) }
        var noUnread by remember { mutableStateOf(true) }
        var permanent by remember { mutableStateOf(false) }
        var selected by remember { mutableStateOf(emptySet<String>()) }
        var busy by remember { mutableStateOf(false) }
        var stop by remember { mutableStateOf(false) }
        var confirming by remember { mutableStateOf(false) }
        var status by remember { mutableStateOf("先扫描再选择；免打扰状态未知的会话不会通过免打扰筛选。") }
        val filtered = entries.filter { (it.category in categories || it.category == "订阅号" && "公众号" in categories) && (!noUnread || it.unread == 0) && (!onlyDnd || it.dnd == true) }
        fun checkAccount() { check(account.isNotBlank() && WeApi.selfWxId == account && WeDatabaseApi.db === database) { "账号已切换，请重新打开" } }
        AlertDialogContent(title = { Text("分类清理会话") }, text = { LazyColumn {
            item { SegmentedColumn {
                listOf("公众号", "订阅号", "群聊", "单聊").forEach { category -> item {
                    BaseWidget(title = "${if (category in categories) "✓ " else ""}$category", enabled = !busy, onClick = {
                        categories = if (category in categories) categories - category else categories + category; selected = emptySet(); confirming = false
                    })
                } }
                item { BaseWidget(title = "仅免打扰：$onlyDnd", enabled = !busy, onClick = { onlyDnd = !onlyDnd; selected = emptySet(); confirming = false }) }
                item { BaseWidget(title = "仅无未读：$noUnread", enabled = !busy, onClick = { noUnread = !noUnread; selected = emptySet(); confirming = false }) }
                item { BaseWidget(title = if (permanent) "删除会话及聊天记录" else "仅从会话列表移除", description = if (permanent) "原生删除操作，聊天记录不会保留" else "收到新消息时会重新出现", enabled = !busy,
                    onClick = { permanent = !permanent; confirming = false }) }
                item { BaseWidget(title = "扫描会话", enabled = !busy, onClick = { scope.launch {
                    busy = true; confirming = false; selected = emptySet()
                    try { checkAccount(); val found = withContext(Dispatchers.IO) { scan() }; checkAccount(); entries = found; status = "扫描 ${entries.size} 个会话" }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) { entries = emptyList(); status = "扫描失败：${error.javaClass.simpleName}" }
                    finally { busy = false }
                } }) }
                item { BaseWidget(title = "全选筛选结果（${filtered.size}）", enabled = !busy, onClick = { selected = filtered.map { it.id }.toSet(); confirming = false }) }
            } }
            item { Text(status) }
            items(filtered, key = { it.id }) { entry -> SegmentedColumn { item {
                BaseWidget(title = "${if (entry.id in selected) "✓ " else ""}${entry.name}", description = "${entry.category} · 未读 ${entry.unread}", enabled = !busy,
                    onClick = { selected = if (entry.id in selected) selected - entry.id else selected + entry.id; confirming = false })
            } } }
            item { SegmentedColumn { item { BaseWidget(title = if (confirming) "确认${if (permanent) "彻底删除" else "移除"} ${selected.size} 个会话" else "执行所选 ${selected.size} 个",
                enabled = !busy && selected.isNotEmpty(), onClick = {
                    if (!confirming) confirming = true else {
                        val targets = filtered.filter { it.id in selected }; val erase = permanent
                        busy = true; stop = false; confirming = false
                        scope.launch {
                            var done = 0
                            try {
                                for (entry in targets) {
                                    ensureActive(); if (stop) break; checkAccount()
                                    // Recheck unread/DND/category immediately before each destructive dispatch.
                                    val current = withContext(Dispatchers.IO) { scan().find { it.id == entry.id } } ?: continue
                                    checkAccount()
                                    if ((noUnread && current.unread != 0) || (onlyDnd && current.dnd != true)) { status = "跳过状态已变化的 ${entry.name}"; continue }
                                    check(if (erase) WeConversationApi.deleteConversation(entry.id) else WeConversationApi.hideConversation(entry.id)) { "原生操作提交失败" }
                                    done++; selected = selected - entry.id; status = "已提交 $done/${targets.size}；${entry.name}"
                                    delay(250)
                                }
                                status = "${if (stop) "已停止" else "处理结束"}：提交 $done/${targets.size}；重新扫描核对结果"
                            } catch (cancelled: CancellationException) { throw cancelled }
                              catch (error: Exception) { status = "已停止：${error.message}" }
                            finally { busy = false }
                        }
                    }
                }) } } }
            if (busy) item { TextButton({ stop = true }) { Text("停止后续操作") } }
        } }, dismissButton = { TextButton(onDismiss) { Text(if (busy) "关闭并停止" else "关闭") } })
    }
}
