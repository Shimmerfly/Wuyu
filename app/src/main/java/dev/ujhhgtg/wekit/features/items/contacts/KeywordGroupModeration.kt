package dev.ujhhgtg.wekit.features.items.contacts

import android.content.ContentValues
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.data.KvStore
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.*
import dev.ujhhgtg.wekit.features.api.core.*
import dev.ujhhgtg.wekit.features.api.core.models.IWeContact
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.ContactsSelector
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.*
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.WeLogger
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

object KeywordGroupModeration : ClickableFeature(), IResolveDex, WeDatabaseListenerApi.IInsertListener {
    override val technicalId = "群关键词管理"
    override val nameRes = R.string.wuyu138_moderation_name
    override val descriptionRes = R.string.wuyu138_moderation_desc
    override val categoryIds = listOf(FeatureCategoryIds.CONTACTS_GROUPS)
    private var keywords by KvStore.prefOption("wuyu138_moderation_keywords", "")
    private var recall by KvStore.prefOption("wuyu138_moderation_recall", true)
    private var kick by KvStore.prefOption("wuyu138_moderation_kick", false)
    private var rate by KvStore.prefOption("wuyu138_moderation_rate", 5)
    private var scope: CoroutineScope? = null
    private var queue = Channel<Event>(32)
    private val seen = LinkedHashSet<String>()
    private val quota = ArrayDeque<Long>()
    @Volatile private var status = "尚未处理；仅群主或管理员生效，跳过群主和管理员成员"
    private data class Event(val account: String, val database: Any, val group: String, val sender: String, val id: Long, val body: String)
    private fun groups(account: String) = KvStore.getStringOrDef("wuyu138_moderation_groups.$account", "").orEmpty().lines().filter { it.endsWith("@chatroom") }.toSet()
    private val member by dexMethod {
        searchPackages("com.tencent.mm.storage")
        matcher { paramTypes("java.lang.String"); usingEqStrings("getChatroomData hashMap is null!") }
    }
    // 8.0.76 z2.G0: member record flags & 2048. Anchor the host predicate instead of guessing an int field.
    private val administrator by dexMethod { matcher {
        declaredClass = member.data.declaredClassName; paramTypes("java.lang.String"); returnType = "boolean"
        usingNumbers(2048); addInvoke { name = member.data.name; declaredClass = member.data.declaredClassName }
    } }
    private fun role(group: Any, id: String): Int {
        val owner = group.reflekt().getField("field_roomowner", true) as String
        if (owner == id) return 2
        check(member.method.invoke(group, id) != null) { "成员身份尚未同步" }
        return if (administrator.method.invoke(group, id) as Boolean) 1 else 0
    }
    override fun onEnable() {
        queue = Channel(32); synchronized(seen) { seen.clear() }; quota.clear()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { worker -> worker.launch {
            for (event in queue) try {
                delay(300)
                fun valid() = isActive && isEnabled && WeApi.selfWxId == event.account && WeDatabaseApi.db === event.database && event.group in groups(event.account)
                if (!valid() || keywords.lines().map(String::trim).none { it.isNotEmpty() && event.body.contains(it, true) }) continue
                val group = WeConversationApi.getGroup(event.group)
                if (role(group, event.account) == 0 || role(group, event.sender) != 0) { status = "身份条件不匹配，已跳过"; continue }
                val now = SystemClock.elapsedRealtime()
                while (quota.isNotEmpty() && now - quota.first() >= 60_000) quota.removeFirst()
                if (quota.size >= rate.coerceIn(1, 30)) { status = "达到每分钟处理上限，已跳过"; continue }
                quota.addLast(now)
                withContext(Dispatchers.Main) {
                    if (!valid()) return@withContext
                    val recalled = if (recall) WeMessageApi.revokeMsgByMsgSvrId(event.id) else false
                    val removed = if (kick) WeGroupApi.submitRemoval(event.group, listOf(event.sender)) else false
                    status = "关键词命中；撤回${if (!recall) "关闭" else if (recalled) "已提交" else "提交失败"}，移出${if (!kick) "关闭" else if (removed) "已提交" else "提交失败"}；提交不等于服务端成功"
                }
            } catch (cancelled: CancellationException) { throw cancelled }
              catch (error: Exception) { status = "本条停止：${error.javaClass.simpleName}"; WeLogger.e("KeywordGroupModeration", status, error) }
        } }
        WeDatabaseListenerApi.addListener(this)
    }
    override fun onDisable() { WeDatabaseListenerApi.removeListener(this); queue.close(); scope?.cancel(); scope = null; synchronized(seen) { seen.clear() } }
    override fun onInsert(table: String, values: ContentValues) {
        if (!isActive || !isEnabled || table != "message" || values.getAsInteger("type") != 1 || values.getAsInteger("isSend") != 0) return
        val account = WeApi.selfWxId; if (account.isBlank()) return
        val group = values.getAsString("talker") ?: return; if (group !in groups(account)) return
        val time = values.getAsLong("createTime") ?: return; if (System.currentTimeMillis() - time !in 0..60000) return
        val id = values.getAsLong("msgSvrId") ?: return; if (id <= 0) return
        val content = values.getAsString("content") ?: return
        val separator = content.indexOf(":\n"); if (separator !in 1..128) return
        val sender = content.substring(0, separator); if (sender == account) return
        val body = content.substring(separator + 2)
        if (keywords.lines().map(String::trim).none { it.isNotEmpty() && body.contains(it, true) }) return
        synchronized(seen) { if (!seen.add("$account|$group|$id")) return; while (seen.size > 256) seen.remove(seen.first()) }
        if (queue.trySend(Event(account, WeDatabaseApi.db, group, sender, id, body)).isFailure) status = "处理队列已满，本条跳过"
    }
    override fun onClick(context: ComponentActivity) = showComposeDialog(context) {
        val account = remember { WeApi.selfWxId }
        var contacts by remember { mutableStateOf<List<IWeContact>>(emptyList()) }
        var selected by remember { mutableStateOf(groups(account)) }
        var choose by remember { mutableStateOf(false) }
        var words by remember { mutableStateOf(keywords) }
        var doRecall by remember { mutableStateOf(recall) }
        var doKick by remember { mutableStateOf(kick) }
        var limit by remember { mutableIntStateOf(rate) }
        var result by remember { mutableStateOf(status) }
        LaunchedEffect(Unit) {
            try { contacts = withContext(Dispatchers.IO) { WeDatabaseApi.getGroups() } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { status = "群列表读取失败：${error.javaClass.simpleName}" }
            while (true) { result = status; delay(1000) }
        }
        if (choose) ContactsSelector("管理群白名单", contacts, selected, { choose = false }) {
            if (account == WeApi.selfWxId) { selected = it; KvStore.putString("wuyu138_moderation_groups.$account", it.joinToString("\n")) }
            else status = "账号已切换，请重新打开"
            choose = false
        } else AlertDialogContent(title = { Text("群关键词管理") }, text = { LazyColumn {
            item { SegmentedColumn {
                item { BaseWidget(title = "白名单群：${selected.size}", onClick = { choose = true }) }
                item { TextFieldDialogWidget(title = "关键词（每行一个）", value = words, dialogTitle = "关键词", confirmLabel = "保存", dismissLabel = "取消", singleLine = false,
                    onValueChange = { words = it.lines().map { line -> line.trim().take(64) }.filter(String::isNotBlank).distinct().take(100).joinToString("\n"); keywords = words }) }
                item { SwitchWidget(title = "请求撤回命中消息", checked = doRecall, onCheckedChange = { doRecall = it; recall = it }) }
                item { SwitchWidget(title = "移出命中消息发送人", checked = doKick, onCheckedChange = { doKick = it; kick = it }) }
                item { BaseItemContainer { IntNumberPickerWidget(title = "每分钟上限", value = limit, startInt = 1, endInt = 30, stepSize = 1, onValueChange = { limit = it; rate = it }) } }
            } }
            item { Text(result) }
        } }, dismissButton = { TextButton(onDismiss) { Text("关闭") } })
    }
}
