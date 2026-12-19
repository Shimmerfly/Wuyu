package dev.ujhhgtg.wekit.features.items.chat

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.data.KvStore
import dev.ujhhgtg.wekit.features.api.core.*
import dev.ujhhgtg.wekit.features.api.core.models.MessageInfo
import dev.ujhhgtg.wekit.features.api.core.models.MessageType
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.items.ai_reply.*
import dev.ujhhgtg.wekit.features.items.auto_reply.*
import dev.ujhhgtg.wekit.ui.content.ContactsSelector
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.ui.content.m3.*
import dev.ujhhgtg.wekit.utils.android.showToast
import dev.ujhhgtg.wekit.utils.RuntimeConfig
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class AiAutoPolicy(val privateChats: Boolean = true, val groups: Boolean = false,
    val conversations: Set<String> = emptySet(), val keywords: String = "", val cooldownSeconds: Int = 60)

object AIAutoReply : ClickableFeature(), WeDatabaseListenerApi.IInsertListener {
    override val technicalId = "AI自动回复"
    override val nameRes = R.string.feature_ai_auto_reply_name
    override val descriptionRes = R.string.feature_ai_auto_reply_description
    override val categoryIds = listOf(FeatureCategoryIds.CHAT)
    override val defaultEnabled = false
    private var document by KvStore.prefOption("wuyu_ai_auto_reply_policy_v1", "{}")
    private val json = Json { ignoreUnknownKeys = true }
    private val status = MutableStateFlow("尚未处理消息")
    private class Session(val account: String) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val queue = Channel<ContentValues>(32)
        val engine = AutoReplyEngine(System.currentTimeMillis())
        fun cancel() { queue.close(); scope.cancel() }
    }
    @Volatile private var session: Session? = null
    private var monitor: Job? = null
    private val accountListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "login_weixin_username" && isEnabled) reset(WeApi.selfWxId)
    }
    private fun policy(): AiAutoPolicy = json.decodeFromString(document)
    private fun update(value: AiAutoPolicy) { document = json.encodeToString(value); session?.let { reset(it.account) } }
    override fun onBeforeToggle(newState: Boolean, context: Context): Boolean {
        if (newState && !AiReplySettings.load().ready) { showToast(context, "请先点击此功能完成 AI 接口配置"); return false }
        return true
    }
    @Synchronized private fun reset(account: String) {
        if (!isEnabled) return
        session?.cancel()
        val active = Session(account)
        session = active
        status.value = "等待新消息；仅处理选定会话，关键词自动回复优先"
        active.scope.launch {
            for (values in active.queue) {
                try { process(active, values) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { if (session === active) status.value = e.message ?: "AI 请求失败" }
            }
        }
    }
    override fun onEnable() {
        require(AiReplySettings.load().ready) { "请先完成 AI 接口配置" }
        reset(WeApi.selfWxId)
        RuntimeConfig.mmPrefs.registerOnSharedPreferenceChangeListener(accountListener)
        monitor = CoroutineScope(Dispatchers.IO).launch {
            while (isActive) { delay(2_000); val active = session ?: break
                if (WeApi.selfWxId != active.account) reset(WeApi.selfWxId)
            }
        }
        WeDatabaseListenerApi.addListener(this)
    }
    @Synchronized override fun onDisable() {
        WeDatabaseListenerApi.removeListener(this); monitor?.cancel()
        RuntimeConfig.mmPrefs.unregisterOnSharedPreferenceChangeListener(accountListener)
        session?.cancel(); session = null; status.value = "已停用，待处理请求已取消"
    }
    override fun onInsert(table: String, values: ContentValues) {
        if (table != "message" || values.getAsInteger("type") != MessageType.TEXT.code || values.getAsInteger("isSend") != 0) return
        val active = session ?: return
        if (active.account.isBlank() || active.account != WeApi.selfWxId) return
        if (active.queue.trySend(ContentValues(values)).isFailure) status.value = "队列已满，本条消息已跳过"
    }
    private fun keywordHasPriority(message: MessageInfo): Boolean {
        if (!AutoReply.isEnabled) return false
        return AutoReply.rules.value.any { rule ->
            rule.enabled && (rule.allowedSenders.isEmpty() || message.sender in rule.allowedSenders) && (rule.scope == ReplyScope.BOTH || rule.scope == if (message.isInGroupChat) ReplyScope.GROUP else ReplyScope.PRIVATE) &&
                (rule.conversations.isEmpty() || message.talker in rule.conversations) &&
                rule.keywords.any { keyword -> if (rule.mode == ReplyMatchMode.EXACT) message.actualContent == keyword else message.actualContent.contains(keyword) }
        }
    }
    private suspend fun process(active: Session, values: ContentValues) {
        if (session !== active || !isReplyAccountReady(active.account)) return
        val message = MessageInfo.fromContentValues(values)
        if (message.isSelfSender || message.isOfficialAccount || message.sender == active.account || message.talker == active.account ||
            message.talker.isBlank() || message.actualContent.isBlank() || message.actualContent.length > 8000 ||
            (!message.isInGroupChat && WeDatabaseApi.getFriend(message.talker) == null)) return
        val policy = policy()
        val configuration = AiReplySettings.load()
        if (!configuration.ready) { status.value = "AI 配置未完成，已跳过"; return }
        if (message.talker !in policy.conversations || (message.isInGroupChat && !policy.groups) ||
            (!message.isInGroupChat && !policy.privateChats) || keywordHasPriority(message)) return
        val keywords = policy.keywords.lineSequence().map(String::trim).filter(String::isNotBlank).toList()
        val rules = if (keywords.isEmpty()) listOf(AutoReplyRule("ai", "ai", "reserved", cooldownSeconds = policy.cooldownSeconds, scope = ReplyScope.BOTH))
            else listOf(AutoReplyRule("ai", keywords.first(), "reserved", additionalKeywords = keywords.drop(1), mode = ReplyMatchMode.CONTAINS,
                cooldownSeconds = policy.cooldownSeconds, scope = ReplyScope.BOTH))
        active.engine.select(AutoReplyMessage(message.talker, message.serverId, message.createTime, if (keywords.isEmpty()) "ai" else message.actualContent, message.isInGroupChat),
            rules, System.currentTimeMillis(), SystemClock.elapsedRealtime()) ?: return
        status.value = "正在生成回复…"
        val reply = AiReplyClient.reply(configuration, message.actualContent, false).single()
        withContext(Dispatchers.Main.immediate) {
            ensureActive()
            if (session !== active || !isEnabled || !isReplyAccountReady(active.account) || policy() != policy ||
                AiReplySettings.load() != configuration || keywordHasPriority(message)) return@withContext
            if (!WeMessageApi.isActive) { status.value = "消息服务未就绪，回复已跳过"; return@withContext }
            status.value = if (WeMessageApi.sendText(message.talker, reply)) "回复已交给微信发送" else "微信未接受回复，不自动重试"
        }
    }
    override fun onClick(context: ComponentActivity) = showAiSettings(context, nameRes,
        status = { status.collectAsState().value }, extra = {
            var value by remember { mutableStateOf(policy()) }
            fun persist(next: AiAutoPolicy) { value = next; update(next) }
            SegmentedColumn(title = stringResource(R.string.wac_auto_scope)) {
                item { SwitchWidget(title = stringResource(R.string.wac_private), checked = value.privateChats, onCheckedChange = { persist(value.copy(privateChats = it)) }) }
                item { SwitchWidget(title = stringResource(R.string.wac_groups), checked = value.groups, onCheckedChange = { persist(value.copy(groups = it)) }) }
                item { BaseWidget(title = stringResource(R.string.wac_conversations), description = value.conversations.size.toString(), onClick = {
                    val contacts = WeDatabaseApi.getFriends().filterNot { it.wxId == WeApi.selfWxId } + WeDatabaseApi.getGroups()
                    showComposeDialog(context) {
                        ContactsSelector("AI 自动回复会话", contacts, value.conversations, onDismiss) {
                            persist(value.copy(conversations = it)); onDismiss()
                        }
                    }
                }) }
                item { AiTextSetting(stringResource(R.string.wac_triggers), value.keywords) { text ->
                    persist(value.copy(keywords = text.lineSequence().map { it.trim().take(256) }.filter(String::isNotBlank).take(20).joinToString("\n")))
                } }
                item { BaseItemContainer { IntNumberPickerWidget(title = stringResource(R.string.wac_cooldown), value = value.cooldownSeconds,
                    onValueChange = { persist(value.copy(cooldownSeconds = it)) }, startInt = 1, endInt = 3600) } }
                item { Text(stringResource(R.string.wac_auto_hint)) }
            }
        })
}
