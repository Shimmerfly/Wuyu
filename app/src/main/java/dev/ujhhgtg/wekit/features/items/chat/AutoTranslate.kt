package dev.ujhhgtg.wekit.features.items.chat

import android.view.View
import android.os.SystemClock
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Extension
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.data.KvStore
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.api.core.models.MessageType
import dev.ujhhgtg.wekit.features.api.ui.WeChatInputBarMenuApi
import dev.ujhhgtg.wekit.features.api.ui.WeChatMessageViewApi
import dev.ujhhgtg.wekit.features.api.ui.WeCurrentConversationApi
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.items.ai_reply.AiReplySettings
import dev.ujhhgtg.wekit.features.items.ai_reply.AiConfiguration
import dev.ujhhgtg.wekit.features.items.ai_reply.showAiSettings
import dev.ujhhgtg.wekit.features.items.message_tools.VoiceTransformAttempts
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.ContactsSelector
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.utils.findViewsWhich
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.HookParam
import dev.ujhhgtg.wekit.utils.android.showToastSuspend
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.lang.ref.WeakReference

object AutoTranslate : ClickableFeature(), WeChatMessageViewApi.ICreateViewListener {
    override val technicalId = "自动翻译"
    override val nameRes = R.string.wuyu135_translate_name
    override val descriptionRes = R.string.wuyu135_translate_description
    override val categoryIds = listOf(FeatureCategoryIds.CHAT)
    private var targetLanguage by KvStore.prefOption("wuyu135_translation_language", "简体中文")
    private var tasks = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var queue = Channel<Request>(32)
    private data class Key(val account: String, val conversation: String, val message: Long, val text: String, val language: String, val configuration: AiConfiguration)
    private data class Request(val key: Key, val target: WeakReference<TextView>)
    private val completed = object : LinkedHashMap<Key, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, String>?): Boolean = size > 256
    }
    private val pending = mutableSetOf<Key>()
    private val attempts = VoiceTransformAttempts(256)
    private var attemptPolicy: Triple<String, String, AiConfiguration>? = null
    private val bindings = java.util.WeakHashMap<TextView, Key>()
    private var lastResult by mutableStateOf("尚未翻译")
    fun diagnosticSummary(): String = lastResult
    private fun selected(account: String) = KvStore.getStringSetOrDef("wuyu135_translation_chats.$account", emptySet())
    override fun onEnable() {
        require(AiReplySettings.load().ready) { "请先点击自动翻译，配置翻译接口" }
        tasks = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        queue = Channel(32)
        attempts.clear()
        tasks.launch { for (request in queue) {
            try {
                val key = request.key
                if (!current(key)) continue
                val translated = TranslationClient.translate(key.configuration, key.text, key.language)
                if (!current(key)) continue
                completed[key] = translated
                attempts.complete(key.account, key.message, SystemClock.elapsedRealtime())
                val view = request.target.get()
                if (view != null && bindings[view] == key && view.text.toString() == key.text) {
                    view.text = "${key.text}\n\n译文：$translated"
                }
                lastResult = "译文已生成，仅在本地显示"
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { lastResult = "翻译失败，30秒后重新显示可重试，10分钟内最多3次：${error.message ?: error.javaClass.simpleName}" }
            finally { pending.remove(request.key) }
        } }
        WeChatMessageViewApi.addListener(this)
        WeChatInputBarMenuApi.addProvider(draftProvider)
    }
    override fun onDisable() {
        WeChatMessageViewApi.removeListener(this)
        WeChatInputBarMenuApi.removeProvider(draftProvider)
        tasks.cancel(); queue.close(); pending.clear(); attempts.clear(); attemptPolicy = null
        bindings.forEach { (view, key) ->
            val translated = completed[key]
            if (translated != null && view.text.toString() == "${key.text}\n\n译文：$translated") view.text = key.text
        }
        bindings.clear(); completed.clear()
        lastResult = "已停止，译文显示已清理"
    }
    private fun current(key: Key) = isActive && isEnabled && key.account == WeApi.selfWxId &&
        key.conversation in selected(key.account) && key.language == targetLanguage && key.configuration == AiReplySettings.load()
    override fun onCreateView(param: HookParam, view: View) {
        if (!isActive || !isEnabled) return
        val info = WeChatMessageViewApi.getMsgInfoFromParam(param)
        if (info.typeCode != MessageType.TEXT.code || info.isSelfSender || info.actualContent.isBlank() || info.actualContent.length > 4000) return
        val account = WeApi.selfWxId
        if (account.isBlank() || info.talker !in selected(account)) return
        val key = Key(account, info.talker, info.id, info.actualContent, targetLanguage, AiReplySettings.load())
        val policy = Triple(account, key.language, key.configuration)
        if (attemptPolicy != policy) { attempts.clear(); attemptPolicy = policy }
        val text = view.findViewsWhich { it is TextView && it.text.toString() == info.actualContent }.singleOrNull() as? TextView ?: return
        bindings[text] = key
        completed[key]?.let { text.text = "${key.text}\n\n译文：$it"; return }
        if (key in pending) return
        if (!attempts.acquire(account, info.id, SystemClock.elapsedRealtime())) return
        if (queue.trySend(Request(key, WeakReference(text))).isSuccess) pending += key
        else lastResult = "翻译队列已满，重新显示消息时可再试"
    }
    private val draftProvider = WeChatInputBarMenuApi.IActionItemsProvider {
        listOf(WeChatInputBarMenuApi.ActionItem("wuyu135_translate_draft", MaterialSymbols.Outlined.Extension,
            "翻译输入内容", onClick = { _, footer ->
                val account = WeApi.selfWxId; val talker = WeCurrentConversationApi.value
                val original = footer.lastText; val language = targetLanguage; val config = AiReplySettings.load()
                tasks.launch {
                    try {
                        val translated = TranslationClient.translate(config, original, language)
                        check(isActive && isEnabled && account == WeApi.selfWxId && talker == WeCurrentConversationApi.value &&
                            footer === WeCurrentConversationApi.chatFooter && footer.isAttachedToWindow && footer.lastText == original &&
                            config == AiReplySettings.load() && language == targetLanguage) { "输入、会话或配置已变化，未替换内容" }
                        footer.lastText = translated
                        showToastSuspend("译文已填入输入框，确认后发送")
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) { showToastSuspend(error.message ?: "翻译失败") }
                }
            }))
    }
    override fun onClick(context: ComponentActivity) {
        showAiSettings(context, nameRes, { lastResult }) {
            val dialogScope = rememberCoroutineScope()
            Column {
                Text("翻译使用上方接口；只自动翻译所选会话中显示的收到文本，译文不发给对方。输入栏长按菜单可翻译草稿。")
                var language by remember { mutableStateOf(targetLanguage) }
                OutlinedTextField(language, { value ->
                    language = value.take(64)
                    if (language.isNotBlank()) targetLanguage = language.trim()
                }, label = { Text("目标语言") }, singleLine = true)
                TextButton(onClick = {
                    val account = WeApi.selfWxId
                    dialogScope.launch {
                        try {
                        val contacts = withContext(Dispatchers.IO) { WeDatabaseApi.getFriends() + WeDatabaseApi.getGroups() }
                        if (account != WeApi.selfWxId) return@launch
                        showComposeDialog(context) { ContactsSelector("自动翻译的会话", contacts, selected(account), onDismiss) { ids ->
                            if (account == WeApi.selfWxId) {
                                KvStore.putStringSet("wuyu135_translation_chats.$account", ids)
                                bindings.entries.filter { it.value.conversation !in ids }.forEach { (view, key) ->
                                    completed[key]?.let { translated -> if (view.text.toString() == "${key.text}\n\n译文：$translated") view.text = key.text }
                                }
                            }
                            onDismiss()
                        } }
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (error: Exception) { showToastSuspend("读取会话失败：${error.javaClass.simpleName}") }
                    }
                }) { Text("选择自动翻译会话") }
            }
        }
    }
}
