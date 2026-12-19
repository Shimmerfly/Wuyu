package dev.ujhhgtg.wekit.features.items.contacts

import android.app.Activity
import android.content.ContentValues
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.data.KvStore
import dev.ujhhgtg.wekit.features.api.core.*
import dev.ujhhgtg.wekit.features.api.core.models.ChatroomSyncStateReadResult
import dev.ujhhgtg.wekit.features.api.core.models.MessageInfo
import dev.ujhhgtg.wekit.features.api.core.models.MessageType
import dev.ujhhgtg.wekit.features.api.ui.WeContactPrefsScreenApi
import dev.ujhhgtg.wekit.features.api.ui.WeConversationContextMenuApi
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.ContactsSelector
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.SwitchWidget
import dev.ujhhgtg.wekit.ui.utils.ExtensionIcon
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.android.currentWxId
import dev.ujhhgtg.wekit.utils.android.showToast
import dev.ujhhgtg.wekit.utils.android.showToastSuspend
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.json.JSONArray
import org.json.JSONObject

object GroupInviteAutomation : ClickableFeature(), WeDatabaseListenerApi.IInsertListener,
    WeConversationContextMenuApi.IMenuItemsProvider, WeContactPrefsScreenApi.IContactInfoProvider {
    override val technicalId = "关键词与批量拉群"
    override val nameRes = R.string.wuyu135_group_invite_name
    override val descriptionRes = R.string.wuyu135_group_invite_description
    override val categoryIds = listOf(FeatureCategoryIds.CONTACTS_GROUPS)
    private data class Settings(val keywords: List<String>, val groups: Set<String>, val exact: Boolean, val invite: Boolean)
    private data class Request(val account: String, val database: Any, val groups: Set<String>, val members: Set<String>, val invite: Boolean,
                               val policy: Settings? = null, val createdAt: Long = android.os.SystemClock.elapsedRealtime())
    private var tasks = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var queue = Channel<Request>(32)
    private val seen = LinkedHashMap<String, Long>()
    @Volatile private var lastResult = "尚未执行"
    fun diagnosticSummary(): String = lastResult
    private fun settings(account: String): Settings {
        try {
        val json = JSONObject(KvStore.getStringOrDef("wuyu135_group_invite.$account", "{}"))
        fun strings(key: String, limit: Int) = json.optJSONArray(key)?.let { a ->
            require(a.length() <= limit) { "配置超出限制" }
            (0 until a.length()).map(a::getString)
        }.orEmpty()
        val keywords = strings("keywords", 20)
        val groups = strings("groups", 50).toSet()
        require(keywords.all { it.isNotBlank() && it.length <= 256 } && groups.all { it.endsWith("@chatroom") })
        return Settings(keywords, groups, json.optBoolean("exact", true), json.optBoolean("invite", true))
        } catch (error: Exception) {
            lastResult = "拉群配置无效，请重新保存；自动任务未启动"
            return Settings(emptyList(), emptySet(), true, true)
        }
    }
    override fun onEnable() {
        tasks = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        queue = Channel(32)
        synchronized(seen) { seen.clear() }
        tasks.launch { for (request in queue) {
            try { execute(request) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { lastResult = "执行失败：${error.javaClass.simpleName}"; WeLogger.e("GroupInviteAutomation", "group task failed", error) }
        } }
        WeDatabaseListenerApi.addListener(this)
        WeConversationContextMenuApi.addProvider(this)
        WeContactPrefsScreenApi.addProvider(this)
    }
    override fun onDisable() {
        WeDatabaseListenerApi.removeListener(this)
        WeConversationContextMenuApi.removeProvider(this)
        WeContactPrefsScreenApi.removeProvider(this)
        queue.close(); tasks.cancel()
        lastResult = "已停止，尚未提交的任务已取消"
    }
    override fun onInsert(table: String, values: ContentValues) {
        if (!isActive || !isEnabled || table != "message" || values.getAsInteger("type") != MessageType.TEXT.code) return
        val account = WeApi.selfWxId
        if (account.isBlank() || !WeDatabaseApi.isReady) return
        val message = MessageInfo.fromContentValues(values)
        if (message.isSelfSender || message.isInGroupChat || message.isOfficialAccount || message.serverId == 0L) return
        val now = System.currentTimeMillis()
        if (now - message.createTime !in 0..120_000L) return
        val config = settings(account)
        if (config.groups.isEmpty() || config.keywords.none { if (config.exact) it == message.actualContent else message.actualContent.contains(it) }) return
        val key = "$account:${message.talker}:${message.serverId}"
        synchronized(seen) {
            seen.entries.removeAll { now - it.value > 600_000L }
            if (key in seen || seen.size >= 4096) return
            seen[key] = now
        }
        if (queue.trySend(Request(account, WeDatabaseApi.db, config.groups, setOf(message.talker), config.invite, config)).isFailure)
            lastResult = "任务队列已满，本条已跳过"
    }
    private suspend fun execute(request: Request) {
        check(request.groups.size in 1..50 && request.members.size in 1..100)
        fun current() = isActive && isEnabled && WeApi.selfWxId == request.account && WeDatabaseApi.db === request.database &&
            android.os.SystemClock.elapsedRealtime() - request.createdAt < 300_000L &&
            (request.policy == null || settings(request.account) == request.policy)
        check(current()) { "账号或功能状态已变化" }
        val friends = request.members.filter { WeDatabaseApi.getFriend(it) != null }.toSet()
        require(friends.size == request.members.size) { "名单包含非好友，未提交" }
        var submitted = 0; var already = 0; var failed = 0
        for (group in request.groups) {
            currentCoroutineContext().ensureActive()
            check(current()) { "账号或功能状态已变化" }
            val state = WeDatabaseApi.getChatroomSyncState(group)
            if (state !is ChatroomSyncStateReadResult.Available || request.account !in state.state.memberIds) { failed++; continue }
            val missing = friends.filter { it !in state.state.memberIds }
            if (missing.isEmpty()) { already++; continue }
            check(current()) { "账号或设置已变化" }
            if (WeGroupApi.submitMembers(group, missing, request.invite)) submitted++ else failed++
            lastResult = "已提交 $submitted 个群；原已在群 $already；失败 $failed。邀请或入群结果以微信为准"
            delay(1_000)
        }
        if (!current()) return
        lastResult = "已提交 $submitted 个群；原已在群 $already；失败 $failed。提交不等于对方已经入群"
        showToastSuspend(lastResult)
    }
    private fun chooseMembers(activity: Activity, member: String) {
        val account = WeApi.selfWxId
        if (account.isBlank() || !WeDatabaseApi.isReady || !isActive || !isEnabled) {
            showToast(activity, "请登录并开启批量拉群后再操作")
            return
        }
        val database = WeDatabaseApi.db
        tasks.launch {
            try {
                val friends = WeDatabaseApi.getFriends().filter { it.wxId != account }
                val available = friends.mapTo(HashSet()) { it.wxId }
                withContext(Dispatchers.Main.immediate) {
                    if (!isActive || activity.isFinishing || activity.isDestroyed ||
                        WeApi.selfWxId != account || WeDatabaseApi.db !== database) return@withContext
                    showComposeDialog(activity) {
                        ContactsSelector("选择需要邀请的好友（最多100位）", friends,
                            setOf(member).intersect(available), onDismiss) { ids ->
                            if (ids.size !in 1..100 || !available.containsAll(ids)) {
                                showToast(activity, "请选择1到100位好友")
                                return@ContactsSelector
                            }
                            if (!isActive || !isEnabled || WeApi.selfWxId != account || WeDatabaseApi.db !== database) {
                                showToast(activity, "账号或功能状态已变化")
                                return@ContactsSelector
                            }
                            onDismiss()
                            chooseGroups(activity, ids.toSet(), account, database)
                        }
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { showToastSuspend("读取好友失败：${error.javaClass.simpleName}") }
        }
    }
    private fun chooseGroups(activity: Activity, members: Set<String>, account: String, database: Any) {
        tasks.launch {
            try {
            val groups = WeDatabaseApi.getGroups()
            withContext(Dispatchers.Main.immediate) {
                if (!isActive || activity.isFinishing || activity.isDestroyed || WeApi.selfWxId != account || WeDatabaseApi.db !== database) return@withContext
                showComposeDialog(activity) { ContactsSelector("邀请${members.size}位好友：选择目标群（最多50个）", groups, emptySet(), onDismiss) { ids ->
                    if (ids.size !in 1..50) { showToast(activity, "请选择1到50个群"); return@ContactsSelector }
                    if (!isActive || !isEnabled || account != WeApi.selfWxId || WeDatabaseApi.db !== database) { showToast(activity, "账号或功能状态已变化"); return@ContactsSelector }
                    if (queue.trySend(Request(account, database, ids.toSet(), members, true)).isFailure) showToast(activity, "任务队列已满")
                    else showToast(activity, "${members.size}位好友、${ids.size}个群已加入队列")
                    onDismiss()
                } }
            }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { showToastSuspend("读取群聊失败：${error.javaClass.simpleName}") }
        }
    }
    override fun getMenuItems() = listOf(WeConversationContextMenuApi.MenuItem(777135, "批量邀请入群", ExtensionIcon,
        shouldShow = { c, _ -> !c.talker.contains('@') && c.talker != WeApi.selfWxId }, onClick = { chooseMembers(it.activity, it.talker) }))
    override fun getContactInfoItem(activity: Activity): List<WeContactPrefsScreenApi.PreferenceItem> {
        val id = activity.currentWxId ?: return emptyList()
        if (id.contains('@') || id == WeApi.selfWxId) return emptyList()
        return listOf(WeContactPrefsScreenApi.PreferenceItem("批量邀请入群", onClick = { chooseMembers(it, id) }))
    }
    override fun onClick(context: ComponentActivity) {
        val account = WeApi.selfWxId
        require(account.isNotBlank()) { "请登录微信后设置" }
        val existing = settings(account)
        showComposeDialog(context) {
            var text by remember { mutableStateOf(existing.keywords.joinToString("\n")) }
            var exact by remember { mutableStateOf(existing.exact) }
            var invite by remember { mutableStateOf(existing.invite) }
            var groups by remember { mutableStateOf(existing.groups) }
            var error by remember { mutableStateOf<String?>(null) }
            AlertDialogContent(title = { Text("关键词与批量拉群") }, text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("收到好友私聊关键词时，将该好友加入所选群；不处理历史消息。长按好友会话可多选好友，再选择多个目标群。")
                OutlinedTextField(text, { text = it }, label = { Text("关键词，每行一个；留空仅手动") }, maxLines = 5)
                SwitchWidget(title = "完整匹配", checked = exact, onCheckedChange = { exact = it })
                SwitchWidget(title = "使用邀请方式", description = "关闭后尝试直接添加；微信群权限与邀请确认仍有效", checked = invite, onCheckedChange = { invite = it })
                TextButton(onClick = { context.lifecycleScope.launch {
                    try {
                    val contacts = withContext(Dispatchers.IO) { WeDatabaseApi.getGroups() }
                    if (account != WeApi.selfWxId) return@launch
                    withContext(Dispatchers.Main.immediate) { showComposeDialog(context) {
                        ContactsSelector("关键词目标群", contacts, groups, onDismiss) { selected -> groups = selected; onDismiss() }
                    } }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (failure: Exception) { error = "读取群聊失败：${failure.javaClass.simpleName}" }
                } }) { Text("选择关键词目标群（${groups.size}）") }
                Text(lastResult); error?.let { Text(it) }
            } }, confirmButton = { TextButton(onClick = {
                runCatching {
                    check(account == WeApi.selfWxId) { "账号已变化" }
                    val keywords = text.lines().map(String::trim).filter(String::isNotEmpty).distinct()
                    require(keywords.size <= 20 && keywords.all { it.length <= 256 }) { "最多20个关键词，每个最多256字" }
                    require(groups.size <= 50 && groups.all { it.endsWith("@chatroom") } && (keywords.isEmpty() || groups.isNotEmpty())) { "请限定1到50个普通群" }
                    KvStore.putString("wuyu135_group_invite.$account", JSONObject().put("keywords", JSONArray(keywords))
                        .put("groups", JSONArray(groups.toList())).put("exact", exact).put("invite", invite).toString())
                }.onSuccess { onDismiss() }.onFailure { error = it.message }
            }) { Text("保存") } }, dismissButton = { TextButton(onDismiss) { Text("关闭") } })
        }
    }
}
