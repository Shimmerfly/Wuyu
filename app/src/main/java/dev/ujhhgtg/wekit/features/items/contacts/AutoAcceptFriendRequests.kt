package dev.ujhhgtg.wekit.features.items.contacts

import android.content.ContentValues
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Xml
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.data.KvStore
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.dexConstructor
import dev.ujhhgtg.wekit.features.api.core.*
import dev.ujhhgtg.wekit.features.api.core.models.MessageType
import dev.ujhhgtg.wekit.features.api.net.WeNetSceneApi
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.items.ai_reply.AiTextSetting
import dev.ujhhgtg.wekit.features.items.ai_reply.isReplyAccountReady
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.*
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.RuntimeConfig
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import dev.ujhhgtg.wekit.wuyudex.WuyuDexBridge
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.util.Collections
import java.util.WeakHashMap
import kotlin.random.Random

@Serializable
data class FriendAcceptSettings(val delaySeconds: Int = 3, val randomDelay: Boolean = false,
    val maxDelaySeconds: Int = 10, val blacklist: String = "", val welcome: Boolean = false,
    val welcomeText: String = "你好，我已通过你的好友申请。")

object AutoAcceptFriendRequests : ClickableFeature(), IResolveDex, WeDatabaseListenerApi.IInsertListener {
    override val technicalId = "自动同意好友申请"
    override val nameRes = R.string.feature_auto_accept_friend_requests_name
    override val descriptionRes = R.string.feature_auto_accept_friend_requests_description
    override val categoryIds = listOf(FeatureCategoryIds.CONTACTS_GROUPS)
    override val defaultEnabled = false
    private var document by KvStore.prefOption("wuyu_friend_accept_settings_v1", "{}")
    private val json = Json { ignoreUnknownKeys = true }
    private val status = MutableStateFlow("仅处理启用后收到的新好友申请")
    // All inspected supported structures use exactly these eight arguments and opcode 3.
    private val acceptConstructor by dexConstructor {
        matcher {
            usingEqStrings("This NetSceneVerifyUser init MUST use opcode == MM_VERIFYUSER_VERIFYOK")
            paramTypes("int", "java.lang.String", "java.lang.String", "int", "java.lang.String", "int", "java.util.List", null)
        }
    }
    override fun resolveDex(dexKit: WuyuDexBridge) = Unit
    private data class Incoming(val username: String, val encrypted: String, val ticket: String, val scene: Int,
        val createdAt: Long, val serverId: Long)
    private class Session(val account: String) {
        val enabledAt = System.currentTimeMillis()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val queue = Channel<Incoming>(32)
        val seen = LinkedHashMap<String, Long>()
        fun cancel() { queue.close(); scope.cancel() }
    }
    private data class Submission(val session: Session, val request: Incoming, val settings: FriendAcceptSettings)
    private val submissions = Collections.synchronizedMap(WeakHashMap<Any, Submission>())
    @Volatile private var session: Session? = null
    private var monitor: Job? = null
    private val accountListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "login_weixin_username" && isEnabled) reset(WeApi.selfWxId)
    }
    private fun settings(): FriendAcceptSettings = json.decodeFromString(document)
    @Synchronized private fun reset(account: String) {
        if (!isEnabled) return
        session?.cancel(); submissions.clear()
        val active = Session(account); session = active
        active.scope.launch {
            for (incoming in active.queue) {
                try { accept(active, incoming) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { if (session === active) status.value = "通过申请失败，本条不自动重试" }
            }
        }
    }
    override fun onEnable() {
        // Actual constructor checked structurally, rather than selecting guessed args by host version.
        val parameters = acceptConstructor.constructor.parameterTypes
        check(parameters.size == 8 && parameters[0] == Int::class.javaPrimitiveType &&
            parameters[1] == String::class.java && parameters[2] == String::class.java &&
            parameters[3] == Int::class.javaPrimitiveType && parameters[4] == String::class.java &&
            parameters[5] == Int::class.javaPrimitiveType && parameters[6] == List::class.java && !parameters[7].isPrimitive)
        acceptConstructor.constructor.declaringClass.reflekt().firstMethod {
            name = "onGYNetEnd"; parameterCount = 6
        }.hookAfter {
            val submission = submissions.remove(thisObject) ?: return@hookAfter
            if (session !== submission.session || WeApi.selfWxId != submission.session.account) return@hookAfter
            if (args[1] as Int != 0 || args[2] as Int != 0) { status.value = "微信返回通过失败，不自动重试"; return@hookAfter }
            status.value = "微信已确认通过申请"
            submission.session.scope.launch { welcome(submission) }
        }
        reset(WeApi.selfWxId)
        RuntimeConfig.mmPrefs.registerOnSharedPreferenceChangeListener(accountListener)
        monitor = CoroutineScope(Dispatchers.IO).launch {
            while (isActive) { delay(500); val active = session ?: break
                if (WeApi.selfWxId != active.account) reset(WeApi.selfWxId)
            }
        }
        WeDatabaseListenerApi.addListener(this)
    }
    @Synchronized override fun onDisable() {
        WeDatabaseListenerApi.removeListener(this); monitor?.cancel(); session?.cancel(); session = null
        RuntimeConfig.mmPrefs.unregisterOnSharedPreferenceChangeListener(accountListener)
        submissions.clear(); status.value = "已停用，待处理申请已取消"
    }
    override fun onInsert(table: String, values: ContentValues) {
        val isFriendTable = table == "fmessage_msginfo"
        if (!isFriendTable && table != "message") return
        val direction = values.getAsInteger("isSend") ?: return
        if (direction % 2 != 0 || values.getAsInteger("type") !=
            (if (isFriendTable) 1 else MessageType.FRIEND_VERIFY.code)) return
        val active = session ?: return
        if (active.account.isBlank() || WeApi.selfWxId != active.account) return
        val created = values.getAsLong("createTime") ?: return
        val now = System.currentTimeMillis()
        if (created < active.enabledAt || now - created > 120_000 || created - now > 30_000) return
        val content = values.getAsString(if (isFriendTable) "msgContent" else "content") ?: return
        if (content.length > 32_768) return
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(StringReader(content))
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT && event != XmlPullParser.START_TAG) event = parser.next()
        if (event != XmlPullParser.START_TAG || parser.name != "msg") return
        fun attribute(name: String) = parser.getAttributeValue(null, name).orEmpty()
        if (attribute("opcode") != "2") return
        val encrypted = attribute("encryptusername").ifBlank { values.getAsString("encryptTalker").orEmpty() }
        val ticket = attribute("ticket")
        val username = attribute("fromusername").ifBlank { attribute("username") }.ifBlank { values.getAsString("talker").orEmpty() }
        val scene = attribute("scene").toIntOrNull() ?: return
        if (encrypted.isBlank() || ticket.isBlank() || encrypted.length > 512 || ticket.length > 4096 || username.length > 512) return
        val incoming = Incoming(username, encrypted, ticket, scene, created,
            values.getAsLong(if (isFriendTable) "svrId" else "msgSvrId") ?: 0L)
        synchronized(active.seen) {
            val elapsed = SystemClock.elapsedRealtime()
            active.seen.entries.removeAll { elapsed - it.value > 180_000 }
            val key = "$encrypted:$ticket"
            if (key in active.seen || active.seen.size >= 2048) return
            active.seen[key] = elapsed
        }
        if (active.queue.trySend(incoming).isFailure) status.value = "申请队列已满，本条已跳过"
    }
    private fun excluded(incoming: Incoming, settings: FriendAcceptSettings): Boolean {
        val blacklist = settings.blacklist.lineSequence().map(String::trim).filter(String::isNotBlank).toSet()
        return incoming.username in blacklist || incoming.encrypted in blacklist
    }
    private suspend fun accept(active: Session, incoming: Incoming) {
        val configuration = settings()
        if (excluded(incoming, configuration)) return
        val seconds = if (configuration.randomDelay) Random.nextInt(configuration.delaySeconds, maxOf(configuration.delaySeconds, configuration.maxDelaySeconds) + 1)
            else configuration.delaySeconds
        delay(seconds * 1000L)
        withContext(Dispatchers.Main.immediate) {
            ensureActive()
            if (session !== active || !isEnabled || !isReplyAccountReady(active.account) || configuration != settings() ||
                excluded(incoming, settings()) || System.currentTimeMillis() - incoming.createdAt > 180_000) return@withContext
            if (WeDatabaseApi.getFriend(incoming.username) != null) { status.value = "申请人已是好友，已跳过"; return@withContext }
            if (!WeNetSceneApi.isActive) { status.value = "网络服务未就绪，已跳过申请"; return@withContext }
            synchronized(submissions) {
                if (submissions.size >= 32) { status.value = "正在等待通过结果，本条已跳过"; return@withContext }
                val scene = acceptConstructor.newInstance(3, incoming.encrypted, incoming.ticket, incoming.scene, "", 0, emptyList<String>(), null)
                submissions[scene] = Submission(active, incoming, configuration)
                try { WeNetSceneApi.sendNetScene(scene); status.value = "申请已提交，等待微信确认" }
                catch (e: Exception) { submissions.remove(scene); throw e }
            }
        }
    }
    private suspend fun welcome(submission: Submission) {
        val active = submission.session
        val configuration = submission.settings
        if (!configuration.welcome || configuration.welcomeText.isBlank()) return
        repeat(20) {
            if (session !== active || !isReplyAccountReady(active.account) || configuration != settings()) return
            val contact = WeDatabaseApi.getFriends().firstOrNull { it.wxId == submission.request.username || it.encryptedUsername == submission.request.encrypted }
            if (contact != null) {
                withContext(Dispatchers.Main.immediate) {
                    ensureActive()
                    if (session !== active || !isEnabled || !isReplyAccountReady(active.account) || configuration != settings() ||
                        excluded(submission.request, settings()) || !WeMessageApi.isActive) return@withContext
                    status.value = if (WeMessageApi.sendText(contact.wxId, configuration.welcomeText)) "好友已确认，欢迎语已交给微信发送" else "欢迎语未提交，不自动重试"
                }
                return
            }
            delay(500)
        }
        status.value = "微信已确认通过；尚未查询到好友关系，欢迎语已跳过"
    }
    override fun onClick(context: ComponentActivity) {
        showComposeDialog(context) {
            var value by remember { mutableStateOf(settings()) }
            fun persist(next: FriendAcceptSettings) { document = json.encodeToString(next); value = next; session?.let { reset(it.account) } }
            val result by status.collectAsState()
            AlertDialogContent(title = { Text(stringResource(nameRes)) }, text = {
                LazyColumn { item { SegmentedColumn(title = stringResource(R.string.wac_friend_delay)) {
                    item { BaseItemContainer { IntNumberPickerWidget(title = stringResource(R.string.wac_delay_seconds), value = value.delaySeconds,
                        startInt = 0, endInt = 120, onValueChange = { persist(value.copy(delaySeconds = it)) }) } }
                    item { SwitchWidget(title = stringResource(R.string.wac_random_delay), checked = value.randomDelay, onCheckedChange = { persist(value.copy(randomDelay = it)) }) }
                    item { BaseItemContainer { IntNumberPickerWidget(title = stringResource(R.string.wac_max_delay_seconds), value = value.maxDelaySeconds,
                        startInt = 0, endInt = 120, onValueChange = { persist(value.copy(maxDelaySeconds = it)) }) } }
                    item { AiTextSetting(stringResource(R.string.wac_blacklist), value.blacklist, limit = 16000) { persist(value.copy(blacklist = it)) } }
                } }
                    item { SegmentedColumn(title = stringResource(R.string.wac_welcome)) {
                        item { SwitchWidget(title = stringResource(R.string.wac_welcome), checked = value.welcome, onCheckedChange = { persist(value.copy(welcome = it)) }) }
                        item { AiTextSetting(stringResource(R.string.wac_welcome_text), value.welcomeText, limit = 2000) { persist(value.copy(welcomeText = it)) } }
                        item { BaseWidget(title = stringResource(R.string.wac_friend_hint)) }
                    } }
                    item { SegmentedColumn(title = stringResource(R.string.wac_status)) { item { BaseWidget(title = result) } } }
                }
            }, dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.dialog_close)) } })
        }
    }
}
