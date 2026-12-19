package dev.ujhhgtg.wekit.features.items.auto_reply

import android.content.ContentValues
import android.os.SystemClock
import androidx.activity.ComponentActivity
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.items.chat_input_bar_menu.MentionMembers
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseListenerApi
import dev.ujhhgtg.wekit.features.api.core.WeMessageApi
import dev.ujhhgtg.wekit.features.api.core.models.MessageInfo
import dev.ujhhgtg.wekit.features.api.core.models.MessageType
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.utils.WeLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AutoReplyRuntimeState(
    val running: Boolean = false,
    val submitted: Int = 0,
    val lastResult: String = "尚未处理消息",
)

object AutoReply : ClickableFeature(), WeDatabaseListenerApi.IInsertListener {
    override val technicalId = "自动回复"
    override val nameRes = R.string.wuyu_auto_reply_name
    override val descriptionRes = R.string.wuyu_auto_reply_description
    override val categoryIds = listOf(FeatureCategoryIds.CHAT)
    override val defaultEnabled = false
    private const val TAG = "AutoReply"

    private val mutableRules = MutableStateFlow<List<AutoReplyRule>>(emptyList())
    val rules = mutableRules.asStateFlow()
    private val mutableRuntime = MutableStateFlow(AutoReplyRuntimeState())
    val runtime = mutableRuntime.asStateFlow()

    private data class PendingMessage(val values: ContentValues, val account: String)

    private class Session {
        val engine = AutoReplyEngine(System.currentTimeMillis())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val messages = Channel<PendingMessage>(128)
    }

    @Volatile private var session: Session? = null

    fun reloadRules() {
        try {
            mutableRules.value = AutoReplyRuleStore.load()
        } catch (error: Exception) {
            mutableRules.value = emptyList()
            throw error
        }
    }

    fun saveRules(rules: List<AutoReplyRule>) {
        val snapshot = rules.map { it.copy(conversations = it.conversations.toSet(), allowedSenders = it.allowedSenders.toSet(), additionalKeywords = it.additionalKeywords.toList()) }
        AutoReplyRuleStore.save(snapshot)
        mutableRules.value = snapshot
        if (isEnabled && !isActive) enable()
    }

    override fun onEnable() {
        try {
            reloadRules()
        } catch (error: Exception) {
            mutableRuntime.value = AutoReplyRuntimeState(lastResult = "规则读取失败：${error.message}")
            throw error
        }
        val active = Session()
        session = active
        mutableRuntime.value = AutoReplyRuntimeState(running = true, lastResult = "等待符合规则的新消息")
        active.scope.launch {
            for (values in active.messages) {
                try {
                    process(active, values)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    WeLogger.e(TAG, "failed to process an incoming message", error)
                    if (session === active) mutableRuntime.update {
                        it.copy(lastResult = "处理失败：${error.message.orEmpty()}")
                    }
                }
            }
        }
        WeDatabaseListenerApi.addListener(this)
    }

    override fun onDisable() {
        WeDatabaseListenerApi.removeListener(this)
        val active = session
        session = null
        active?.messages?.close()
        active?.scope?.cancel()
        mutableRuntime.update { it.copy(running = false, lastResult = "已停用，待处理消息已取消") }
    }

    override fun onInsert(table: String, values: ContentValues) {
        val active = session ?: return
        @Suppress("DEPRECATION")
        if (table != "message" || values.getAsInteger("type") != MessageType.TEXT.code ||
            values.getAsInteger("isSend") != 0
        ) return
        val account = WeApi.selfWxId
        if (account.isBlank()) return
        if (active.messages.trySend(PendingMessage(ContentValues(values), account)).isFailure && session === active) {
            mutableRuntime.update { it.copy(lastResult = "消息队列已满，本条消息已跳过") }
        }
    }

    private suspend fun process(active: Session, incoming: PendingMessage) {
        if (session !== active) return
        if (!WeMessageApi.isActive) {
            mutableRuntime.update { it.copy(lastResult = "消息服务尚未就绪，请完成 Dex 更新并重启微信") }
            return
        }
        val info = MessageInfo.fromContentValues(incoming.values)
        val self = WeApi.selfWxId
        if (self.isBlank() || self != incoming.account || info.isSelfSender || info.talker == self || info.sender == self ||
            info.isOfficialAccount || info.talker.isBlank()
        ) return
        // The existing friend query excludes verified/system/official accounts and strangers.
        // Group messages use MessageInfo's sender-prefix removal and reply to the group itself.
        if (!info.isInGroupChat && WeDatabaseApi.getFriend(info.talker) == null) return
        val rulesSnapshot = mutableRules.value
        val decision = active.engine.select(
            AutoReplyMessage(
                conversationId = info.talker,
                serverId = info.serverId,
                createdAtMillis = info.createTime,
                text = info.actualContent,
                isGroup = info.isInGroupChat,
                senderId = info.sender,
            ),
            rulesSnapshot,
            System.currentTimeMillis(),
            SystemClock.elapsedRealtime(),
        ) ?: return
        withContext(Dispatchers.Main.immediate) {
            ensureActive()
            if (session !== active || mutableRules.value != rulesSnapshot || WeApi.selfWxId != incoming.account) return@withContext
            val submitted = if (decision.mentionAll) MentionMembers.sendHiddenAll(decision.conversationId, decision.text)
                else WeMessageApi.sendText(decision.conversationId, decision.text)
            mutableRuntime.update {
                it.copy(
                    submitted = it.submitted + if (submitted) 1 else 0,
                    lastResult = if (submitted) "回复已交给微信发送" else "微信未接受回复，已记录且不自动重试",
                )
            }
            WeLogger.i(TAG, "reply submission rule=${decision.ruleId}, accepted=$submitted")
        }
    }

    override fun onClick(context: ComponentActivity) = showAutoReplySettings(context)

    /** A pure query at the existing native send entry: never generates another message. */
    fun mentionsOutgoing(talker: String, text: String): Boolean = isActive && isEnabled &&
        mutableRules.value.any { it.matchesOutgoing(talker, text) }
}
