package dev.ujhhgtg.wekit.features.items.chat

import android.annotation.SuppressLint
import android.content.ContentValues
import android.text.TextUtils
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import dev.ujhhgtg.wekit.data.KvStore.prefOption
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.items.message_tools.*
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.SegmentedColumn
import dev.ujhhgtg.wekit.ui.content.m3.SwitchWidget
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.HookCallback
import dev.ujhhgtg.wekit.utils.HookParam
import dev.ujhhgtg.wekit.utils.hookDirectly
import dev.ujhhgtg.reflekt.utils.toClass
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import android.view.View
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.reflekt.utils.Modifiers
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.dexMethod
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseListenerApi
import dev.ujhhgtg.wekit.features.api.core.WeMessageApi
import dev.ujhhgtg.wekit.features.api.core.models.MessageType
import dev.ujhhgtg.wekit.features.api.net.models.protobuf.ChatRoomDataProto
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.core.SwitchFeature
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.reflection.BString
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.protobuf.ProtoBuf

object MonitorGroupMemberOperations : ClickableFeature(), IResolveDex {

    override val technicalId = "群成员行为监控"
    override val nameRes = R.string.feature_monitor_group_member_operations_name
    override val categoryIds = listOf(FeatureCategoryIds.CONTACTS_GROUPS)
    override val descriptionRes = R.string.feature_monitor_group_member_operations_description

    private var joins by prefOption("group_monitor_joins", true)
    private var leaves by prefOption("group_monitor_leaves", true)
    private var renames by prefOption("group_monitor_renames", true)
    private var contactRenames by prefOption("group_monitor_contact_renames", false)
    private data class Snapshot(val account: String, val group: String, val state: GroupMemberSnapshot?)
    private data class ContactSnapshot(val account: String, val contact: String, val nickname: String)
    private data class Notices(val generation: Long, val account: String, val group: String, val changes: List<GroupMemberChange>, val contactRename: Boolean = false)
    @Volatile private var generation = 0L
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var queue = Channel<Notices>(128)
    private val latest = LinkedHashMap<String, Pair<String, GroupMemberSnapshot>>()
    private val latestContacts = LinkedHashMap<Pair<String, String>, String>()

    override fun onEnable() {
        val activeGeneration = ++generation
        scope.cancel()
        queue.close()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        queue = Channel(128)
        val activeQueue = queue
        scope.launch {
            for (notice in activeQueue) {
                if (WeApi.selfWxId != notice.account) continue
                try { emit(notice) }
                catch (error: CancellationException) { throw error }
                catch (error: Exception) { WeLogger.e(TAG, "group notice failed", error) }
            }
        }
        listOf("com.tencent.wcdb.compat.SQLiteDatabase", "com.tencent.wcdb.database.SQLiteDatabase").forEach { className ->
            val method = className.toClass().reflekt().firstMethod {
                name = "updateWithOnConflict"
                parameters(String::class, ContentValues::class, String::class, Array<String>::class, Int::class)
            }
            registerUnhook(method.hookDirectly(object : HookCallback() {
                override fun beforeHookedMethod(param: HookParam) {
                    if (!isEnabled || param.args[0] !in setOf("chatroom", "rcontact")) return
                    val values = param.args[1] as ContentValues
                    val clause = param.args[2] as String?
                    @Suppress("UNCHECKED_CAST") val args = param.args[3] as Array<String>?
                    if (param.args[0] == "rcontact") {
                        if (!contactRenames || !values.containsKey("nickname")) return
                        val contact = values.getAsString("username") ?: if (clause?.replace(" ", "") == "username=?") args?.singleOrNull() else null
                        val account = WeApi.selfWxId
                        if (contact == null || account.isBlank() || contact == account || WeDatabaseApi.getFriend(contact) == null) return
                        val name = readContactNickname(contact) ?: return
                        param.extra = ContactSnapshot(account, contact, name)
                        return
                    }
                    val group = values.getAsString("chatroomname") ?: if (clause?.replace(" ", "") == "chatroomname=?") args?.singleOrNull() else null
                    if (group == null || !group.endsWith("@chatroom")) return
                    val account = WeApi.selfWxId
                    if (account.isBlank()) return
                    param.extra = Snapshot(account, group, readState(group))
                }
                override fun afterHookedMethod(param: HookParam) {
                    val contact = param.extra as? ContactSnapshot
                    if (contact != null) {
                        if (param.throwable != null || (param.result as Int) <= 0 || !isEnabled || !contactRenames || WeApi.selfWxId != contact.account) return
                        val after = readContactNickname(contact.contact) ?: return
                        val duplicate = synchronized(latestContacts) {
                            val previous = latestContacts.put(contact.account to contact.contact, after)
                            if (latestContacts.size > 512) latestContacts.remove(latestContacts.keys.first())
                            previous == after
                        }
                        if (after != contact.nickname && !duplicate && activeQueue.trySend(Notices(activeGeneration, contact.account, contact.contact,
                            listOf(GroupMemberChange(contact.contact, GroupMemberChange.Kind.RENAMED, contact.nickname, after)), true)).isFailure)
                            WeLogger.w(TAG, "contact notice queue full; notification skipped")
                        return
                    }
                    val snapshot = param.extra as? Snapshot ?: return
                    if (param.throwable != null || (param.result as Int) <= 0 || !isEnabled || WeApi.selfWxId != snapshot.account) return
                    val after = readState(snapshot.group) ?: return
                    val changes = groupMemberChanges(snapshot.state, after)
                    val duplicate = synchronized(latest) {
                        val key = snapshot.account to after
                        if (latest[snapshot.group] == key) true else {
                            latest[snapshot.group] = key
                            if (latest.size > 256) latest.remove(latest.keys.first())
                            false
                        }
                    }
                    if (changes.isNotEmpty() && !duplicate && activeQueue.trySend(Notices(activeGeneration, snapshot.account, snapshot.group, changes)).isFailure)
                        WeLogger.w(TAG, "group notice queue full; notification skipped")
                }
            }))
        }

        methodHandleSpanClick.hookBefore {
            val url = args[1]!!.reflekt().firstField {
                type = BString
                modifiers(Modifiers.FINAL)
            }.get()!! as String
            if (!url.startsWith("weixin://weixinhongbao/wekit/chatroom_userinfo/")) return@hookBefore

            val wxId = android.net.Uri.decode(url.substringAfterLast('/'))
            val context = (args[0] as View).context

            WeApi.openContact(context, wxId, WeApi.OpenContactDestination.HOMEPAGE)
        }
    }

    override fun onDisable() {
        generation++
        scope.cancel()
        queue.close()
        synchronized(latest) { latest.clear() }
        synchronized(latestContacts) { latestContacts.clear() }
    }

    override fun onClick(context: ComponentActivity) {
        showComposeDialog(context) {
            var showJoins by remember { mutableStateOf(joins) }
            var showLeaves by remember { mutableStateOf(leaves) }
            var showRenames by remember { mutableStateOf(renames) }
            var showContactRenames by remember { mutableStateOf(contactRenames) }
            AlertDialogContent(title = { Text("群成员提醒") }, text = {
                SegmentedColumn {
                    item { SwitchWidget(title = "进群提醒", checked = showJoins, onCheckedChange = { showJoins = it; joins = it }) }
                    item { SwitchWidget(title = "退群提醒", checked = showLeaves, onCheckedChange = { showLeaves = it; leaves = it }) }
                    item { SwitchWidget(title = "群昵称变更提醒", checked = showRenames, onCheckedChange = { showRenames = it; renames = it }) }
                    item { SwitchWidget(title = "好友昵称变更提醒", checked = showContactRenames, onCheckedChange = { showContactRenames = it; contactRenames = it }) }
                    item { Text("仅在本机记录已观察到的完整成员变更；首次同步和不完整列表不产生进退群提醒。") }
                }
            }, dismissButton = { TextButton(onDismiss) { Text("关闭") } })
        }
    }

    private val methodHandleSpanClick by dexMethod {
        matcher {
            declaredClass = $$"com.tencent.mm.app.plugin.URISpanHandlerSet$LuckyMoneyUriSpanHandler"
            usingEqStrings("MicroMsg.URISpanHandlerSet", "LuckyMoneyUriSpanHandler handleSpanClick() clickCallback == null")
        }
    }

    private fun readState(group: String): GroupMemberSnapshot? = try {
        WeDatabaseApi.rawQuery("SELECT memberlist,memberCount,roomdata FROM chatroom WHERE chatroomname = ?", arrayOf(group)).use { cursor ->
            if (!cursor.moveToFirst() || cursor.isNull(0) || cursor.isNull(1)) null else
                GroupMemberSnapshot(cursor.getString(0).split(';').map(String::trim).filter(String::isNotEmpty).toSet(),
                    cursor.getInt(1), parseRoomData(if (cursor.isNull(2)) null else cursor.getBlob(2)))
        }
    } catch (error: Exception) { WeLogger.e(TAG, "group snapshot unavailable", error); null }

    private fun readContactNickname(contact: String): String? =
        WeDatabaseApi.rawQuery("SELECT nickname FROM rcontact WHERE username = ?", arrayOf(contact)).use {
            if (it.moveToFirst() && !it.isNull(0)) it.getString(0) else null
        }

    private fun emit(notice: Notices) {
        notice.changes.forEach { change ->
            if (!isEnabled || generation != notice.generation || WeApi.selfWxId != notice.account) return
            val description = when (change.kind) {
                GroupMemberChange.Kind.JOINED -> if (joins) "加入了群聊" else return@forEach
                GroupMemberChange.Kind.LEFT -> if (leaves) localizedChatString(R.string.chat_group_member_left) else return@forEach
                GroupMemberChange.Kind.RENAMED -> if (notice.contactRename) {
                    if (!contactRenames) return@forEach
                    "昵称由「${change.before}」改为「${change.after}」"
                } else if (renames) localizedChatString(R.string.chat_group_member_nickname_changed,
                    change.before.ifEmpty { localizedChatString(R.string.chat_group_member_no_nickname) },
                    change.after.ifEmpty { localizedChatString(R.string.chat_group_member_no_nickname) }) else return@forEach
            }
            val display = TextUtils.htmlEncode(WeDatabaseApi.getDisplayName(change.member))
            val href = "weixin://weixinhongbao/wekit/chatroom_userinfo/${android.net.Uri.encode(change.member)}"
            val content = """<_wc_custom_link_ color="#28C445" href="$href">$display</_wc_custom_link_> ${TextUtils.htmlEncode(description)}"""
            WeMessageApi.createSimpleMsgInfoAndInsert(MessageType.SYSTEM.code, notice.group, content, System.currentTimeMillis())
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun parseRoomData(blob: ByteArray?): Map<String, String> {
        if (blob == null || blob.isEmpty()) return emptyMap()
        return runCatching {
            ProtoBuf.decodeFromByteArray<ChatRoomDataProto>(blob)
                .members.associate { it.wxId to it.displayName }
        }.getOrElse { emptyMap() }
    }

    private const val TAG = "MonitorGroupMemberOperations"
}
