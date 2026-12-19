package dev.ujhhgtg.wekit.features.items.notifications

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.data.KvStore
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.api.core.models.IWeContact
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.ContactsSelector
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.*
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.util.Calendar

/** Extends the existing notification publisher so merging and quick replies share one owner. */
object ConversationNotificationRules : ClickableFeature() {
    override val technicalId = "会话通知规则"
    override val nameRes = R.string.wuyu138_notification_rules_name
    override val descriptionRes = R.string.wuyu138_notification_rules_desc
    override val categoryIds = listOf(FeatureCategoryIds.NOTIFICATIONS)
    override val noSwitchWidget = true
    @Serializable data class Rule(val enabled: Boolean = false, val block: Boolean = false, val quiet: Boolean = false,
        val from: Int = 1320, val until: Int = 480, val mention: Int = 0, val members: Set<String> = emptySet(),
        val allowMembers: Boolean = true, val sound: String = "default", val vibration: Int = 1, val merge: Boolean = true, val quickReply: Boolean = true)
    private val json = Json { ignoreUnknownKeys = true }
    fun rule(account: String, peer: String): Rule? {
        if (account.isBlank()) return null
        val value = KvStore.getString("wuyu138_notify.$account.$peer") ?: return null
        return json.decodeFromString<Rule>(value).takeIf { it.enabled }
    }
    fun accepts(rule: Rule?, sender: String?, atMe: Boolean?, atAll: Boolean?): Boolean {
        if (rule == null) return true
        if (rule.block) return false
        if (rule.quiet) {
            val now = Calendar.getInstance(); val minute = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
            if (rule.from == rule.until || if (rule.from < rule.until) minute in rule.from until rule.until else minute >= rule.from || minute < rule.until) return false
        }
        if (rule.members.isNotEmpty() && (sender == null || ((sender in rule.members) != rule.allowMembers))) return false
        return when (rule.mention) { 1 -> atMe == true; 2 -> atMe == true || atAll == true; 3 -> atAll == false; else -> true }
    }
    fun style(context: Context, notification: Notification, account: String, peer: String, rule: Rule?): Notification {
        if (rule == null) return notification
        val signature = "${rule.sound}|${rule.vibration}"
        val hash = MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
        val id = "wuyu138_rule_$hash"
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(id) == null) {
            check(manager.notificationChannels.count { it.id.startsWith("wuyu138_rule_") } < 64) { "通知声音组合已达上限，请在系统设置清理旧通道" }
            val channel = NotificationChannel(id, "杂交微信 · 自定义消息", NotificationManager.IMPORTANCE_HIGH)
            val sound = when (rule.sound) { "silent" -> null; "default" -> RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION); else -> Uri.parse(rule.sound) }
            channel.setSound(sound, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build())
            channel.enableVibration(rule.vibration != 0)
            if (rule.vibration == 2) channel.vibrationPattern = longArrayOf(0, 500, 200, 500)
            else if (rule.vibration == 1) channel.vibrationPattern = longArrayOf(0, 150)
            manager.createNotificationChannel(channel)
        }
        return Notification.Builder.recoverBuilder(context, notification).setChannelId(id).build()
    }
    override fun onClick(context: ComponentActivity) = showComposeDialog(context) {
        val account = remember { WeApi.selfWxId }
        var contacts by remember { mutableStateOf<List<IWeContact>>(emptyList()) }
        var peer by remember { mutableStateOf("") }
        var choose by remember { mutableStateOf(false) }
        var value by remember { mutableStateOf(Rule()) }
        var status by remember { mutableStateOf("与通知进化共用发布器；规则仅处理微信原本产生的通知，保留宿主免打扰行为。") }
        fun persist(next: Rule) {
            if (peer.isBlank() || account.isBlank() || account != WeApi.selfWxId) { status = "请先选择当前账号的会话"; return }
            KvStore.putString("wuyu138_notify.$account.$peer", json.encodeToString(next)); value = next; status = "规则已保存"
        }
        val soundPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                persist(value.copy(sound = uri.toString()))
            } catch (error: Exception) { status = "铃声读取失败：${error.javaClass.simpleName}" }
        }
        LaunchedEffect(Unit) {
            try { contacts = withContext(Dispatchers.IO) { WeDatabaseApi.getFriends() + WeDatabaseApi.getGroups() } }
            catch (error: Exception) { status = "会话列表读取失败：${error.javaClass.simpleName}" }
        }
        if (choose) ContactsSelector("选择一个会话", contacts, setOf(peer).filter(String::isNotBlank).toSet(), { choose = false }) {
            if (it.size == 1 && account == WeApi.selfWxId) {
                peer = it.single(); value = KvStore.getString("wuyu138_notify.$account.$peer")?.let { data -> json.decodeFromString<Rule>(data) } ?: Rule()
            } else status = "请选择一个当前账号的会话"
            choose = false
        } else AlertDialogContent(title = { Text("会话通知规则") }, text = { LazyColumn {
            item { SegmentedColumn(title = "会话") {
                item { BaseWidget(title = if (NotificationsEvolved.isActive) "通知进化已启用" else "启用通知进化", onClick = { NotificationsEvolved.applyToggle(true); status = if (NotificationsEvolved.isActive) "通知发布器已启用" else "正在解析或启用失败，请查看诊断" }) }
                item { BaseWidget(title = contacts.find { it.wxId == peer }?.displayName ?: "选择会话", onClick = { choose = true }) }
                item { SwitchWidget(title = "启用本会话规则", checked = value.enabled, onCheckedChange = { persist(value.copy(enabled = it)) }) }
                item { SwitchWidget(title = "屏蔽本会话通知", checked = value.block, onCheckedChange = { persist(value.copy(block = it)) }) }
            } }
            item { SegmentedColumn(title = "时段与过滤") {
                item { SwitchWidget(title = "启用静默时段", checked = value.quiet, onCheckedChange = { persist(value.copy(quiet = it)) }) }
                item { TextFieldDialogWidget(title = "静默时段 HH:mm-HH:mm", value = "%02d:%02d-%02d:%02d".format(value.from / 60, value.from % 60, value.until / 60, value.until % 60),
                    dialogTitle = "静默时段（支持跨天）", confirmLabel = "保存", dismissLabel = "取消", onValueChange = { text ->
                        val match = Regex("([0-2][0-9]):([0-5][0-9])-([0-2][0-9]):([0-5][0-9])").matchEntire(text)
                        if (match == null || match.groupValues[1].toInt() > 23 || match.groupValues[3].toInt() > 23) status = "时段格式错误"
                        else persist(value.copy(from = match.groupValues[1].toInt() * 60 + match.groupValues[2].toInt(), until = match.groupValues[3].toInt() * 60 + match.groupValues[4].toInt()))
                    }) }
                listOf("全部消息", "仅 @我", "仅 @我 或 @所有人", "排除 @所有人").forEachIndexed { index, label -> item {
                    BaseWidget(title = "${if (value.mention == index) "✓ " else ""}$label", onClick = { persist(value.copy(mention = index)) })
                } }
                item { TextFieldDialogWidget(title = "群成员 wxid（每行一个）", value = value.members.joinToString("\n"), dialogTitle = "成员过滤", confirmLabel = "保存", dismissLabel = "取消", singleLine = false,
                    onValueChange = { persist(value.copy(members = it.lines().map(String::trim).filter(String::isNotBlank).take(100).toSet())) }) }
                item { SwitchWidget(title = "成员名单为白名单（关闭则黑名单）", checked = value.allowMembers, onCheckedChange = { persist(value.copy(allowMembers = it)) }) }
            } }
            item { SegmentedColumn(title = "声音与显示") {
                item { BaseWidget(title = "声音：${when(value.sound) { "default" -> "系统通知音"; "silent" -> "无声"; else -> "自定义铃声" }}", onClick = { persist(value.copy(sound = if (value.sound == "silent") "default" else "silent")) }) }
                item { BaseWidget(title = "选择自定义铃声", onClick = { soundPicker.launch(arrayOf("audio/*")) }) }
                item { BaseWidget(title = "振动：${listOf("关闭", "短振动", "长振动")[value.vibration.coerceIn(0, 2)]}", onClick = { persist(value.copy(vibration = (value.vibration + 1) % 3)) }) }
                item { SwitchWidget(title = "合并最近消息", checked = value.merge, onCheckedChange = { persist(value.copy(merge = it)) }) }
                item { SwitchWidget(title = "通知快捷回复", checked = value.quickReply, onCheckedChange = { persist(value.copy(quickReply = it)) }) }
            } }
            item { Text(status) }
        } }, dismissButton = { TextButton(onDismiss) { Text("关闭") } })
    }
}
