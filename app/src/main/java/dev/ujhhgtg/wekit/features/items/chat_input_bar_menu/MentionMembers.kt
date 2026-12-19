package dev.ujhhgtg.wekit.features.items.chat_input_bar_menu

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.wekit.features.api.ui.WeChatMessageContextMenuApi
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.ui.content.m3.BaseWidget
import dev.ujhhgtg.wekit.ui.utils.ExtensionIcon
import dev.ujhhgtg.wekit.features.items.message_tools.PendingMention
import dev.ujhhgtg.wekit.features.items.message_tools.MentionMetadata
import dev.ujhhgtg.wekit.features.items.message_tools.NativeTextTaskLayout
import dev.ujhhgtg.wekit.features.api.core.models.MessageType
import dev.ujhhgtg.wekit.features.api.core.models.ChatroomSyncStateReadResult
import dev.ujhhgtg.wekit.features.api.core.models.WeContact
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Alternate_email
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.dexMethod
import dev.ujhhgtg.wekit.dexkit.dsl.dexConstructor
import dev.ujhhgtg.wekit.dexkit.dsl.dexField
import dev.ujhhgtg.wekit.dexkit.dsl.data
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.core.WeAppMsgApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.api.core.WeMessageApi
import dev.ujhhgtg.wekit.features.api.ui.WeChatInputBarMenuApi
import dev.ujhhgtg.wekit.features.api.ui.WeCurrentConversationApi
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.i18n.LocalWeKitLocalizedContext
import dev.ujhhgtg.wekit.data.KvStore
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.ContactsSelector
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.SwitchWidget
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.android.runOnUiThread
import dev.ujhhgtg.wekit.utils.android.showToast
import dev.ujhhgtg.wekit.utils.strings.isGroupChatWxId
import dev.ujhhgtg.wekit.wuyudex.WuyuDexBridge
import dev.ujhhgtg.wekit.wuyudex.result.FieldUsingType
import java.lang.reflect.Modifier
import android.os.SystemClock
import dev.ujhhgtg.wekit.features.api.net.WePacketManager
import dev.ujhhgtg.wekit.features.api.net.listener.WePacketDispatcher
import dev.ujhhgtg.wekit.features.items.message_tools.MentionWireAudit

/** Native message submission with separately matched reminder metadata. Delivery requires host verification. */
object MentionMembers : ClickableFeature(), IResolveDex {

    override val technicalId = "@所有人"
    override val nameRes = R.string.feature_mention_members_name
    override val categoryIds = listOf(FeatureCategoryIds.CHAT)
    override val descriptionRes = R.string.feature_mention_members_description

    private var stealthMentionAll by KvStore.prefOption("mention_members_stealth_all", false)
    private val pending = PendingMention()
    private val wireAudit = MentionWireAudit()
    private val wireObserver = MentionRequestObserver(wireAudit)
    @Volatile private var lastDiagnostic = "尚未提交提醒"
    fun diagnosticSummary(): String = lastDiagnostic + "\n" +
        if (!WePacketDispatcher.isActive) "最终请求观察服务尚未就绪，接收端提醒未验证"
        else wireAudit.summary(WeApi.selfWxId, SystemClock.elapsedRealtime())

    /** Called once by the text API before constructing its native request, including ordinary texts. */
    fun recordTextApiAttempt(talker: String, text: String, recipients: List<String>) {
        if (isActive && isEnabled) wireAudit.expect(WeApi.selfWxId, talker, text, false, recipients, SystemClock.elapsedRealtime())
    }

    private fun recordDiagnostic(stage: String, count: Int, captured: Boolean?, accepted: Boolean? = null) {
        fun state(value: Boolean?) = when (value) { true -> "是"; false -> "否"; null -> "未知" }
        lastDiagnostic = "阶段=$stage；名单人数=$count；同步捕获=${state(captured)}；" +
            "微信接受=${state(accepted)}（不代表对方收到提醒）"
    }

    fun recordTextApiSubmission(count: Int, accepted: Boolean?) {
        if (count > 0) recordDiagnostic("文本API参数", count, null, accepted)
    }
    private fun autoGroupsKey(account: String) = "wuyu_hidden_all_groups.$account"
    override fun onClick(context: ComponentActivity) { showSettingsDialog(context) }

    private val quoteProvider = WeChatMessageContextMenuApi.IMenuItemsProvider {
        listOf(WeChatMessageContextMenuApi.MenuItem(
            id = 777093, text = "隐藏引用提醒", drawable = ExtensionIcon,
            imageVector = MaterialSymbols.Outlined.Alternate_email,
            isSupported = { it.isInGroupChat && it.isSend == 0 && it.sender != "system" },
            multiSelect = WeChatMessageContextMenuApi.MultiSelectSupport.Unsupported,
            onClick = { _, chatting, message ->
                val account = WeApi.selfWxId
                showComposeDialog(chatting.activity) {
                    var text by remember { mutableStateOf("") }
                    var failure by remember { mutableStateOf<String?>(null) }
                    AlertDialogContent(
                        title = { Text("隐藏引用提醒") },
                        text = { Column {
                            Text("引用这条消息并提醒发送者，正文不显示 @ 和名字。")
                            OutlinedTextField(text, onValueChange = { text = it }, label = { Text("想说的话") })
                            failure?.let { Text(it) }
                        } },
                        confirmButton = { TextButton(onClick = {
                            try {
                                check(account == WeApi.selfWxId && message.talker == WeCurrentConversationApi.value) { "当前账号或会话已变化" }
                                check(sendHidden(message.talker, text, listOf(message.sender), message.id)) { "微信未接受发送请求" }
                                onDismiss()
                            } catch (error: Exception) { failure = error.message ?: "发送失败" }
                        }) { Text("发送") } },
                        dismissButton = { TextButton(onDismiss) { Text("取消") } },
                    )
                }
            },
        ))
    }

    /** Returns host submission acceptance, never a delivery/read receipt. */
    fun sendHidden(talker: String, content: String, members: List<String>, quoteMsgId: Long = 0): Boolean {
        check(isActive && isEnabled) { "请先启用 @所有人，并完成解析" }
        check(WeMessageApi.isActive) { "消息服务尚未就绪" }
        val account = WeApi.selfWxId
        val currentMembers = currentMemberIds(talker)
        val selected = members.distinct().filter { it != account }
        require(selected.all { it in currentMembers }) { "提醒对象已不在当前群中" }
        check(account == WeApi.selfWxId) { "账号已变化，请重新发送" }
        recordDiagnostic("显式提醒API", selected.size, false)
        val submission = pending.submit(account, talker, content, selected) {
            if (quoteMsgId > 0) WeMessageApi.sendQuoteTextByMsgId(talker, quoteMsgId, content, selected)
            else WeMessageApi.sendText(talker, content, selected)
        }
        recordDiagnostic(if (quoteMsgId > 0) "引用API参数" else "文本API参数",
            selected.size, submission.attached, submission.result)
        return submission.result
    }

    fun sendHiddenAll(talker: String, content: String): Boolean = sendHidden(
        talker, content, currentMemberIds(talker).toList(),
    )

    /** Module sends select automatic recipients before creating any asynchronous native task. */
    fun automaticTextMembers(talker: String, content: String): List<String> {
        if (!isActive || !isEnabled || pending.hasSelection) return emptyList()
        return nativeSelection(talker, content)?.members.orEmpty()
    }

    /** Keep an API's explicit quote recipients ahead of the automatic group rule. */
    internal fun <T> withExplicitQuoteSelection(talker: String, content: String,
                                              members: List<String>, block: () -> T): T {
        if (members.isEmpty() || !isActive || !isEnabled) return block()
        val account = WeApi.selfWxId
        if (pending.hasSelection) {
            // sendHidden owns this still-unconsumed scope. Do not nest, replace, or reuse
            // a consumed selection belonging to another native submission.
            val selected = pending.selected(account, talker, content)
            check(selected != null && selected.members == members.distinct()) {
                "当前引用提醒与待发送名单不一致"
            }
            return block()
        }
        return pending.submit(account, talker, content, members, block = block).result
    }

    private fun currentMemberIds(talker: String): Set<String> {
        require(talker.isGroupChatWxId) { "提醒仅支持群聊" }
        return when (val state = WeDatabaseApi.getChatroomSyncState(talker)) {
            is ChatroomSyncStateReadResult.Available -> state.state.memberIds.also {
                check(it.isNotEmpty()) { "群成员名单尚未同步，请先打开群聊" }
            }
            ChatroomSyncStateReadResult.MissingRow -> error("本机尚无该群的成员名单")
            ChatroomSyncStateReadResult.Unavailable -> error("群成员名单读取失败")
        }
    }

    private val ctorNativeTextTask by dexConstructor()
    private val methodNativeTextExecute by dexMethod()
    private val fieldNativeTextContent by dexField()
    private val fieldNativeTextTalker by dexField()
    private val fieldNativeTextType by dexField()
    private val fieldNativeTextFlags by dexField()
    private val fieldNativeTextArguments by dexField()
    private val fieldNativeTextSource by dexField()

    override fun resolveDex(dexKit: WuyuDexBridge) {
        // The input callback schedules this Runnable. Attach its captured flags/map here,
        // before the callback returns and before any PPC, legacy or SendTextTask branch runs.
        val prepare = dexKit.findMethod {
            matcher {
                usingEqStrings("MicroMsg.ChattingUI.SendTextComponent", "doSendMessage null")
                returnType("boolean")
            }
        }.single()
        check(prepare.paramTypeNames == listOf("java.lang.String", "int") ||
            prepare.paramTypeNames == listOf("java.lang.String", "int", "java.lang.String") ||
            prepare.paramTypeNames == listOf("java.lang.String", "int", "java.lang.String", "java.util.HashMap")) {
            "Unexpected native text preparation signature"
        }
        val taskRun = dexKit.findMethod {
            matcher {
                usingEqStrings("MicroMsg.ChattingUI.SendTextComponent", "doSendMessage begin send txt msg")
                name = "run"; paramCount(0); returnType("void")
            }
        }.single()
        check(taskRun.declaredClass.interfaces.any { it.name == "java.lang.Runnable" })
        val taskConstructor = prepare.invokes.distinctBy { it.descriptor }.single {
            it.isConstructor && it.declaredClassName == taskRun.declaredClassName
        }
        NativeTextTaskLayout.fromTypes(taskConstructor.paramTypeNames)
        ctorNativeTextTask.setDescriptor(taskConstructor.className, taskConstructor.methodSign)
        // SendMsgCgiFactory captures these values synchronously, before launching its PPC.
        // Both this pipeline and NetSceneSendMsg exist on every supported local host.
        val entries = dexKit.findMethod {
            matcher {
                usingEqStrings("MicroMsg.SendMsgCgiFactory")
                usingStrings("executeByPPC() called with: content size = ")
                paramCount(1)
                returnType("void")
            }
        }
        val entry = entries.single()
        check(!Modifier.isStatic(entry.modifiers)) { "Unexpected static native text entry" }
        methodNativeTextExecute.setDescriptor(entry)
        val owner = entry.declaredClassName
        // The verified log reads content.length first, then checks the destination. Preserve
        // bytecode read order and insist on exactly these two String fields on the params class.
        val strings = entry.usingFields.filter { it.usingType == FieldUsingType.Read }
            .map { it.field }.filter { it.className == owner && it.typeName == "java.lang.String" }
            .distinctBy { it.descriptor }
        check(strings.size == 2) { "Unexpected native text entry fields" }
        fieldNativeTextContent.setDescriptor(strings[0])
        fieldNativeTextTalker.setDescriptor(strings[1])
        val fill = dexKit.findMethod {
            matcher {
                usingEqStrings("MicroMsg.SendMsgPPC.SendMsgFillCommonPPC", "PPCKey_Params",
                    "[mergeMsgSource] rawSource:%s args is null:%s flag:%s")
                paramTypes(null, null, "kotlin.coroutines.Continuation")
                returnType("java.lang.Object")
            }
        }.single()
        val reads = fill.usingFields.filter { it.usingType == FieldUsingType.Read }
            .map { it.field }.filter { it.className == owner }.distinctBy { it.descriptor }
        check(strings.all { field -> reads.any { it.descriptor == field.descriptor } }) {
            "Text entry and preparation do not share params"
        }
        val integers = reads.filter { it.typeName == "int" }
        check(integers.size == 2) { "Unexpected native text type/flag fields" }
        // FillCommon writes message type before it reads the source merge flags.
        fieldNativeTextType.setDescriptor(integers[0])
        fieldNativeTextFlags.setDescriptor(integers[1])
        fieldNativeTextArguments.setDescriptor(reads.single { it.typeName == "java.lang.Object" })
        val sourceStrings = reads.filter { it.typeName == "java.lang.String" && it !in strings }
        when (WeMessageApi.ctorNetSceneSendMsg.data.paramCount) {
            5 -> {
                check(sourceStrings.size == 1) { "Unexpected legacy PPC source fields" }
                // Its sole String is weappsourceUsername, not an outgoing source override.
                fieldNativeTextSource.setPlaceholderDescriptor(expectedFailure = true,
                    reason = "five-argument text sender has no explicit PPC msgSource field")
            }
            6 -> {
                check(sourceStrings.size == 2) { "Unexpected native text source fields" }
                // Explicit msgSource is read before the optional weappsourceUsername.
                fieldNativeTextSource.setDescriptor(sourceStrings[0])
            }
            else -> error("Unexpected native text sender signature")
        }
    }

    private fun showSettingsDialog(context: Context) {
        showComposeDialog(context) {
            var stealthState by remember { mutableStateOf(stealthMentionAll) }
            val diagnostic by produceState(diagnosticSummary()) {
                while (true) { value = diagnosticSummary(); kotlinx.coroutines.delay(1_000) }
            }
            AlertDialogContent(
                title = { Text(stringResource(R.string.mention_members_settings_title)) },
                text = {
                    Column {
                    SwitchWidget(
                        title = stringResource(R.string.mention_members_stealth_label),
                        description = stringResource(R.string.mention_members_stealth_description),
                        checked = stealthState,
                        onCheckedChange = {
                            stealthState = it
                            stealthMentionAll = it
                        },
                    )
                    BaseWidget(title = "每条消息提醒全体", description = "选择生效群；只发送正文，并为文本或引用消息附加提醒名单",
                        onClick = { showAutomaticGroups(context) })
                    Text("隐藏引用提醒：长按群内对方的消息，选择同名菜单。关键词提醒在自动回复规则中配置。")
                    Text(diagnostic)
                    }
                },
                dismissButton = {
                    TextButton(onDismiss) { Text(stringResource(R.string.dialog_close)) }
                }
            )
        }
    }

    private fun showAutomaticGroups(context: Context) {
        val account = WeApi.selfWxId
        showComposeDialog(context) {
            val groups by produceState<Result<List<dev.ujhhgtg.wekit.features.api.core.models.WeGroup>>?>(null) {
                value = withContext(Dispatchers.IO) { runCatching { WeDatabaseApi.getGroups() } }
            }
            when {
                groups == null -> Text("正在读取群聊…")
                groups!!.isFailure -> Text("读取群聊失败：${groups!!.exceptionOrNull()?.message}")
                else -> ContactsSelector(
                    title = "每条消息提醒全体 · 生效群",
                    contacts = groups!!.getOrThrow(),
                    initialSelectedWxIds = KvStore.getStringSetOrDef(autoGroupsKey(account), emptySet()),
                    onDismiss = onDismiss,
                    onConfirm = { selected ->
                        if (account == WeApi.selfWxId) {
                            KvStore.putStringSet(autoGroupsKey(account), selected)
                            onDismiss()
                        } else showToast(context, "账号已切换，请重新选择")
                    },
                )
            }
        }
    }

    private val provider = WeChatInputBarMenuApi.IActionItemsProvider {
        listOf(
            WeChatInputBarMenuApi.ActionItem(
                id = "mention_members",
                icon = MaterialSymbols.Outlined.Alternate_email,
                label = localizedChatInputString(R.string.mention_members_action_label),
                isSupported = { _, _ ->
                    WeCurrentConversationApi.value.isGroupChatWxId
                },
                onClick = { context, chatFooter ->
                    val currentConv = WeCurrentConversationApi.value
                    if (!currentConv.isGroupChatWxId) {
                        showToast(
                            context,
                            context.localizedChatInputString(R.string.mention_members_group_only),
                        )
                        return@ActionItem
                    }

                    if (chatFooter.lastText.isBlank()) {
                        showToast(
                            context,
                            context.localizedChatInputString(R.string.mention_members_input_empty),
                        )
                        return@ActionItem
                    }

                    val selectionAccount = WeApi.selfWxId
                    val allMembers = try {
                        val ids = currentMemberIds(currentConv)
                        val cached = WeDatabaseApi.getGroupMembers(currentConv).associateBy { it.wxId }
                        ids.filter { it != selectionAccount }.map { id ->
                            cached[id] ?: WeContact(wxId = id, nickname = id, customWxId = "",
                                remarkName = "", initialNickname = "", nicknamePinyin = "",
                                avatarUrl = "", encryptedUsername = "", type = 0)
                        }
                    } catch (error: Exception) {
                        showToast(context, error.message ?: "群成员名单读取失败")
                        return@ActionItem
                    }

                    if (allMembers.isEmpty()) {
                        showToast(
                            context,
                            context.localizedChatInputString(R.string.mention_members_empty_group),
                        )
                        return@ActionItem
                    }

                    showComposeDialog(context) {
                        val dialogContext = LocalContext.current
                        val localizedContext = LocalWeKitLocalizedContext.current
                        ContactsSelector(
                            title = stringResource(R.string.feature_mention_members_name),
                            contacts = allMembers,
                            initialSelectedWxIds = allMembers.map { it.wxId }.toSet(),
                            onDismiss = onDismiss,
                            onConfirm = { selectedWxIds ->
                                if (selectedWxIds.isEmpty()) {
                                    showToast(
                                        dialogContext,
                                        localizedContext.localizedChatInputString(
                                            R.string.mention_members_select_one,
                                        ),
                                    )
                                    return@ContactsSelector
                                }

                                onDismiss()

                                val selectedContacts = allMembers.filter { it.wxId in selectedWxIds }

                                val originalText = chatFooter.lastText
                                val content = if (stealthMentionAll) originalText else
                                    selectedContacts.joinToString("") { "@${it.nickname} " } + originalText
                                try {
                                    check(selectionAccount == WeApi.selfWxId && currentConv == WeCurrentConversationApi.value) {
                                        "当前账号或会话已变化，请重新选择"
                                    }
                                    val quoteGetter = if (stealthMentionAll) chatFooter.reflekt().firstMethodOrNull {
                                        name = "getQuoteMsgInfo"
                                        parameters()
                                    } else null
                                    if (stealthMentionAll && quoteGetter != null && quoteGetter.invoke() == null) {
                                        // Preserve a native quote/partial quote when one is already in the composer.
                                        // The plain-text input-button path can enter an asynchronous SendTextTask.
                                        // Submit this explicit plain-text action with its recipients
                                        // already attached; do not retry an ordinary send.
                                        val accepted = sendHidden(currentConv, originalText,
                                            selectedContacts.map { it.wxId })
                                        check(accepted) { "微信未接受隐藏提醒；草稿已保留" }
                                        if (chatFooter.lastText == originalText) chatFooter.lastText = ""
                                        return@ContactsSelector
                                    }
                                    try {
                                        chatFooter.lastText = content
                                        recordDiagnostic("输入菜单", selectedContacts.size, false)
                                        val submission = pending.submit(selectionAccount, currentConv, content,
                                            selectedContacts.map { it.wxId }, nativeInput = true) {
                                            WeChatInputBarMenuApi.performSend(chatFooter)
                                        }
                                        if (!submission.attached) showToast(dialogContext,
                                            "未在本次原生发送中附加提醒，请检查发送结果；不会自动重复发送")
                                    } catch (error: Throwable) {
                                        chatFooter.lastText = originalText
                                        throw error
                                    }
                                } catch (error: Exception) {
                                    showToast(dialogContext, error.message ?: "提醒未提交")
                                }
                            }
                        )
                    }
                },
                onLongClick = { context, _ ->
                    runOnUiThread {
                        showSettingsDialog(context)
                    }
                }
            )
        )
    }

    private data class NativeSelection(val members: List<String>, val request: PendingMention.Request?)

    private fun nativeSelection(talker: String, content: String, allowAutomatic: Boolean = true): NativeSelection? {
        if (!isEnabled || !talker.isGroupChatWxId || content.isBlank()) return null
        val account = WeApi.selfWxId
        val selected = pending.selected(account, talker, content)
        if (selected == null && (pending.hasSelection || !allowAutomatic)) return null
        if (selected == null && talker !in KvStore.getStringSetOrDef(autoGroupsKey(account), emptySet()) &&
            !dev.ujhhgtg.wekit.features.items.auto_reply.AutoReply.mentionsOutgoing(talker, content)) return null
        val currentMembers = currentMemberIds(talker)
        val members = selected?.members ?: currentMembers.filter { it != account }
        check(account == WeApi.selfWxId) { "账号已变化，未附加提醒" }
        require(members.all { it in currentMembers && it != account }) { "提醒对象已不在当前群中" }
        PendingMention.validateMembers(members)
        return NativeSelection(members, selected)
    }

    private fun markAttached(selection: NativeSelection) {
        selection.request?.let(pending::attached)
    }

    override fun onEnable() {
        val taskConstructor = ctorNativeTextTask.constructor
        val taskLayout = NativeTextTaskLayout.fromTypes(taskConstructor.parameterTypes.map { it.name })
        taskConstructor.hookBefore {
            val talker = args[taskLayout.talker] as String
            val text = args[taskLayout.text] as String
            val selection = nativeSelection(talker, text)
            if (selection == null) {
                wireAudit.expect(WeApi.selfWxId, talker, text, false, emptyList(), SystemClock.elapsedRealtime())
                return@hookBefore
            }
            val source = taskLayout.source?.let { args[it] as? String }
            val prepared = MentionMetadata.arguments(source, args[taskLayout.arguments], selection.members)
            args[taskLayout.flags] = (args[taskLayout.flags] as Int) or 1
            args[taskLayout.arguments] = prepared.values
            taskLayout.source?.let { args[it] = prepared.source }
            wireAudit.expect(WeApi.selfWxId, talker, text, false, selection.members, SystemClock.elapsedRealtime())
            markAttached(selection)
            recordDiagnostic("文本任务构造", selection.members.size, true)
        }
        // Attach to the native submission arguments before it creates the outgoing message.
        WeMessageApi.ctorNetSceneSendMsg.constructor.hookBefore {
            if (args[2] != MessageType.TEXT.code) return@hookBefore
            val selection = nativeSelection(args[0] as String, args[1] as String,
                allowAutomatic = false) ?: return@hookBefore
            val source = if (args.size == 6) args[5] as? String else null
            val prepared = MentionMetadata.arguments(source, args[4], selection.members)
            args[3] = (args[3] as Int) or 1
            args[4] = prepared.values
            if (args.size == 6) args[5] = prepared.source.orEmpty()
            markAttached(selection)
            recordDiagnostic("原生文本参数", selection.members.size, true)
        }
        // Native quote sends enter this long overload before either the database or the PPC path.
        WeMessageApi.methodSendAppMsg.hookBefore {
            val app = args[0] ?: return@hookBefore
            val content = WeMessageApi.outgoingQuoteText(app) ?: return@hookBefore
            val talker = args[3] as String
            val selection = nativeSelection(talker, content)
            if (selection == null) {
                wireAudit.expect(WeApi.selfWxId, talker, content, true, emptyList(), SystemClock.elapsedRealtime())
                return@hookBefore
            }
            // Quote support should not prevent plain text reminders from starting.
            WeAppMsgApi.requireQuoteMentionReady()
            val explicitSource = if (args.size == 13) args[12] as? String else null
            val members = (selection.members + MentionMetadata.members(explicitSource)).distinct()
            val source = WeAppMsgApi.appendQuoteMentions(app, members)
            if (args.size == 13) {
                args[12] = MentionMetadata.merge(explicitSource, MentionMetadata.members(source))
            }
            wireAudit.expect(WeApi.selfWxId, talker, content, true, members, SystemClock.elapsedRealtime())
            markAttached(selection)
            recordDiagnostic("引用参数", selection.members.size, true)
        }
        methodNativeTextExecute.hookBefore {
            val params = thisObject!!
            if (fieldNativeTextType.field.getInt(params) != MessageType.TEXT.code) return@hookBefore
            val selection = nativeSelection(fieldNativeTextTalker.field.get(params) as String,
                fieldNativeTextContent.field.get(params) as String, allowAutomatic = false) ?: return@hookBefore
            val sourceField = if (fieldNativeTextSource.isPlaceholder) null else fieldNativeTextSource.field
            val prepared = MentionMetadata.arguments(sourceField?.get(params) as? String,
                fieldNativeTextArguments.field.get(params), selection.members)
            fieldNativeTextFlags.field.setInt(params, fieldNativeTextFlags.field.getInt(params) or 1)
            fieldNativeTextArguments.field.set(params, prepared.values)
            sourceField?.set(params, prepared.source)
            markAttached(selection)
            recordDiagnostic("原生PPC参数", selection.members.size, true)
        }
        WeChatInputBarMenuApi.addProvider(provider)
        WeChatMessageContextMenuApi.addProvider(quoteProvider)
        wireAudit.clear()
        WePacketManager.addInterceptor(wireObserver)
    }

    override fun onDisable() {
        WeChatInputBarMenuApi.removeProvider(provider)
        WeChatMessageContextMenuApi.removeProvider(quoteProvider)
        WePacketManager.removeInterceptor(wireObserver)
        wireAudit.clear()
    }
}
