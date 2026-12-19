package dev.ujhhgtg.wekit.features.items.chat

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.data.KvStore.prefOption
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.dexConstructor
import dev.ujhhgtg.wekit.dexkit.dsl.dexMethod
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.api.core.WeMessageApi
import dev.ujhhgtg.wekit.features.api.core.WeXmlParserApi
import dev.ujhhgtg.wekit.features.api.core.models.MessageInfo
import dev.ujhhgtg.wekit.features.api.core.models.MessageType
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.SegmentedColumn
import dev.ujhhgtg.wekit.ui.content.m3.SwitchWidget
import dev.ujhhgtg.wekit.ui.content.m3.TextFieldDialogWidget
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.HookParam
import dev.ujhhgtg.wekit.utils.android.showToast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** WCX-style local notice, backed by the current host APIs and scene-scoped self-recall protection. */
object AntiMessageRecall3 : ClickableFeature(), IResolveDex, WeXmlParserApi.IAfterParseListener {
    override val technicalId = "防撤回3"
    override val nameRes = R.string.wuyu_recall3_name
    override val categoryIds = listOf(FeatureCategoryIds.CHAT)
    override val descriptionRes = R.string.wuyu_recall3_description

    private const val TYPE_KEY = "\u002esysmsg.\u0024type"
    private var outgoing by prefOption("wuyu_recall3_outgoing", false)
    private var pattern by prefOption("wuyu_recall3_pattern", "「\u0024sender」尝试撤回上一条消息（已阻止）")
    private var datePattern by prefOption("wuyu_recall3_time_format", "yyyy/MM/dd HH:mm:ss")
    private var notices by prefOption("wuyu_recall3_notices", emptySet())
    private val senderPattern = Regex("[\"「](.*?)[\"」]")
    private const val REVOKE_INVOKE_MESSAGE_XML =
        "<sysmsg type=\"invokeMessage\"><invokeMessage><text><![CDATA[%s]]></text><timestamp><![CDATA[%s]]></timestamp><link><text><![CDATA[%s]]></text></link><preContent><![CDATA[%s]]></preContent><type><![CDATA[%s]]></type><msgSource><![CDATA[%s]]></msgSource></invokeMessage></sysmsg>"
    private val selfSceneInit by dexConstructor {
        matcher {
            declaredClass { usingEqStrings(REVOKE_INVOKE_MESSAGE_XML) }
            paramCount = 3
        }
    }
    private val selfSceneEnd by dexMethod {
        matcher {
            declaredClass { usingEqStrings(REVOKE_INVOKE_MESSAGE_XML) }
            name = "onGYNetEnd"
            paramCount = 6
        }
    }

    override fun onEnable() {
        RecallModeSelection.select(this)
        AntiMessageRecall.installSelfRecallProtection(this, selfSceneInit.constructor, selfSceneEnd.method, { outgoing }) { addNotice(it, "自己") }
        WeXmlParserApi.addListener(this)
    }

    override fun onDisable() = WeXmlParserApi.removeListener(this)

    override fun onParse(param: HookParam, result: MutableMap<String, Any?>) {
        if (param.args[1] != "sysmsg" || result[TYPE_KEY] != "revokemsg") return
        val serverId = (result[".sysmsg.revokemsg.newmsgid"] as? String)?.toLongOrNull() ?: return
        val account = WeApi.selfWxId
        if (account.isBlank() || serverId <= 0) return
        val talker = result[".sysmsg.revokemsg.session"] as? String
        val clause = if (talker.isNullOrBlank()) "msgSvrId = ?" else "msgSvrId = ? AND talker = ?"
        val args: Array<Any> = if (talker.isNullOrBlank()) arrayOf(serverId.toString()) else arrayOf(serverId.toString(), talker)
        WeDatabaseApi.rawQuery(
            "SELECT type,content,talker,createTime,lvbuffer,msgId,msgSvrId,isSend FROM message WHERE $clause LIMIT 1", args
        ).use { cursor ->
            if (!cursor.moveToFirst() || account != WeApi.selfWxId) return
            val message = MessageInfo(WeMessageApi.convertMsgInfoInstanceFromCursor(cursor))
            if (message.isSelfSender && !outgoing) return
            result[TYPE_KEY] = null
            val replacement = result[".sysmsg.revokemsg.replacemsg"] as? String ?: ""
            val sender = if (message.isSelfSender) "自己" else senderPattern.find(replacement)?.groupValues?.get(1) ?: "对方"
            addNotice(message, sender)
        }
    }

    @Synchronized
    private fun addNotice(message: MessageInfo, sender: String) {
        val key = "${WeApi.selfWxId}\u001f${message.talker}\u001f${message.serverId}"
        if (key in notices) return
        val formatter = SimpleDateFormat(datePattern, Locale.getDefault())
        val content = pattern
            .replace("\u0024sender", sender)
            .replace("\u0024sendTime", formatter.format(Date(message.createTime)))
            .replace("\u0024recallTime", formatter.format(Date()))
            .replace("\u0024content", message.humanReadableRepr.take(2048))
        WeMessageApi.createSimpleMsgInfoAndInsert(MessageType.SYSTEM.code, message.talker, content, message.createTime + 1)
        notices = (notices + key).toList().takeLast(4096).toSet()
    }

    override fun onClick(context: ComponentActivity) {
        showComposeDialog(context) {
            var outgoingValue by remember { mutableStateOf(outgoing) }
            var template by remember { mutableStateOf(pattern) }
            var timeFormat by remember { mutableStateOf(datePattern) }
            AlertDialogContent(
                title = { Text(stringResource(nameRes)) },
                text = {
                    SegmentedColumn(contentPadding = PaddingValues(0.dp)) {
                        item {
                            SwitchWidget(
                                title = stringResource(R.string.chat_anti_recall_outgoing),
                                description = stringResource(R.string.wuyu_recall3_self_description),
                                checked = outgoingValue,
                                onCheckedChange = { outgoingValue = it; outgoing = it },
                                iconPlaceholder = false,
                            )
                        }
                        item {
                            TextFieldDialogWidget(
                                title = stringResource(R.string.wuyu_recall3_pattern), value = template,
                                onValueChange = { if (it.isNotBlank()) { template = it; pattern = it } },
                                filter = { it.take(512) }, singleLine = false,
                                dialogTitle = stringResource(R.string.wuyu_recall3_placeholders),
                                confirmLabel = stringResource(R.string.dialog_confirm), dismissLabel = stringResource(R.string.dialog_cancel),
                            )
                        }
                        item {
                            TextFieldDialogWidget(
                                title = stringResource(R.string.wuyu_recall3_time), value = timeFormat,
                                onValueChange = {
                                    if (it.isNotBlank() && runCatching { SimpleDateFormat(it, Locale.getDefault()) }.isSuccess) {
                                        timeFormat = it; datePattern = it
                                    } else showToast(context, context.getString(R.string.wuyu_recall3_invalid_time))
                                }, filter = { it.take(80) }, dialogTitle = stringResource(R.string.wuyu_recall3_time),
                                confirmLabel = stringResource(R.string.dialog_confirm), dismissLabel = stringResource(R.string.dialog_cancel),
                            )
                        }
                    }
                },
                dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.dialog_close)) } },
            )
        }
    }
}
