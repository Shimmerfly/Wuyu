package dev.ujhhgtg.wekit.features.items.contacts

import android.content.ContentValues
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.data.KvStore
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseListenerApi
import dev.ujhhgtg.wekit.features.api.core.WeMessageApi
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

/** New system messages only. Never scans history or enables any group by default. */
object GroupWelcomeMessage : ClickableFeature(), WeDatabaseListenerApi.IInsertListener {
    override val technicalId = "入群欢迎语"
    override val nameRes = R.string.wuyu138_welcome_name
    override val descriptionRes = R.string.wuyu138_welcome_description
    override val categoryIds = listOf(FeatureCategoryIds.CONTACTS_GROUPS)
    private var template by KvStore.prefOption("wuyu138_welcome_template", "欢迎 {nickname} 加入 {group}，请先看一下群公告～")
    private var delaySeconds by KvStore.prefOption("wuyu138_welcome_delay", 3)
    private fun selected(account: String) = KvStore.getStringOrDef("wuyu138_welcome_groups.$account", "").split('\n').filter { it.endsWith("@chatroom") }.toSet()
    private data class Welcome(val account: String, val database: Any, val group: String, val names: String, val text: String, val delay: Int)
    private var scope: CoroutineScope? = null
    private var queue = Channel<Welcome>(32)
    private val handled = LinkedHashSet<String>()
    @Volatile private var result = "尚未发送"

    override fun onEnable() {
        queue = Channel(32)
        synchronized(handled) { handled.clear() }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { worker -> worker.launch {
            for (request in queue) try {
                delay(request.delay * 1000L)
                if (!isActive || !isEnabled || WeApi.selfWxId != request.account ||
                    WeDatabaseApi.db != request.database || request.group !in selected(request.account)) continue
                val name = WeDatabaseApi.getDisplayName(request.group).ifBlank { request.group }
                val text = request.text.replace("{nickname}", request.names).replace("{group}", name).take(2000)
                result = if (WeMessageApi.sendText(request.group, text)) "欢迎语已提交微信发送" else "欢迎语提交失败"
            } catch (cancelled: CancellationException) { throw cancelled }
              catch (error: Exception) { result = "发送异常：${error.javaClass.simpleName}"; WeLogger.e("GroupWelcome", result, error) }
        } }
        WeDatabaseListenerApi.addListener(this)
    }
    override fun onDisable() {
        WeDatabaseListenerApi.removeListener(this)
        queue.close(); scope?.cancel(); scope = null
        synchronized(handled) { handled.clear() }
    }
    override fun onInsert(table: String, values: ContentValues) {
        if (!isActive || !isEnabled || table != "message" || values.getAsInteger("type") != 10000) return
        val account = WeApi.selfWxId
        val group = values.getAsString("talker") ?: return
        if (account.isBlank() || group !in selected(account)) return
        val time = values.getAsLong("createTime") ?: return
        if (System.currentTimeMillis() - time !in 0..60_000L) return
        val serverId = values.getAsLong("msgSvrId") ?: return
        if (serverId <= 0) return
        val names = GroupWelcomeParser.names(values.getAsString("content")) ?: return
        val body = template.trim()
        if (body.isEmpty()) return
        val key = "$account|$group|$serverId"
        synchronized(handled) {
            if (!handled.add(key)) return
            while (handled.size > 256) handled.remove(handled.first())
        }
        if (queue.trySend(Welcome(account, WeDatabaseApi.db, group, names, body, delaySeconds.coerceIn(1, 30))).isFailure)
            result = "欢迎队列已满，本条未发送"
    }
    override fun onClick(context: ComponentActivity) = showComposeDialog(context) {
        val account = remember { WeApi.selfWxId }
        var groups by remember { mutableStateOf(selected(account)) }
        var choose by remember { mutableStateOf(false) }
        var contacts by remember { mutableStateOf<List<IWeContact>>(emptyList()) }
        var loading by remember { mutableStateOf(true) }
        var error by remember { mutableStateOf("") }
        var text by remember { mutableStateOf(template) }
        var seconds by remember { mutableIntStateOf(delaySeconds) }
        var status by remember { mutableStateOf(result) }
        LaunchedEffect(Unit) {
            try { contacts = withContext(Dispatchers.IO) { WeDatabaseApi.getGroups() } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = "群列表读取失败：${failure.javaClass.simpleName}" }
            finally { loading = false }
        }
        LaunchedEffect(Unit) { while (true) { status = result; delay(1000) } }
        if (choose) ContactsSelector("欢迎语白名单群", contacts, groups, { choose = false }) {
            if (WeApi.selfWxId == account) {
                groups = it
                KvStore.putString("wuyu138_welcome_groups.$account", it.joinToString("\n"))
            } else error = "账号已切换，请重新打开设置"
            choose = false
        } else AlertDialogContent(title = { Text("入群欢迎语") }, text = { LazyColumn {
            item { SegmentedColumn {
                item { BaseWidget(title = "白名单群：${groups.size} 个", description = if (loading) "读取中…" else error.ifBlank { "只在选中的群发送" },
                    enabled = !loading && error.isBlank() && account.isNotBlank(), onClick = { choose = true }) }
                item { TextFieldDialogWidget(title = "欢迎模板", value = text, dialogTitle = "欢迎语", confirmLabel = "保存", dismissLabel = "取消",
                    singleLine = false, onValueChange = { text = it.take(1500); template = text }) }
                item { BaseItemContainer { IntNumberPickerWidget(title = "发送延迟", value = seconds, startInt = 1, endInt = 30, stepSize = 1,
                    valueSuffix = "秒", onValueChange = { seconds = it; delaySeconds = it }) } }
            } }
            item { Text("{nickname} 为新成员昵称，{group} 为群名。仅识别新收到的中文纯文本入群系统通知；不同文案或缺少昵称时跳过，不自动发送真实 @。") }
            item { Text(status) }
        } }, dismissButton = { TextButton(onDismiss) { Text("关闭") } })
    }
}
