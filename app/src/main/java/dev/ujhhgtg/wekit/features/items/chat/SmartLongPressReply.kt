package dev.ujhhgtg.wekit.features.items.chat

import android.content.Context
import android.content.SharedPreferences
import android.app.Activity
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Extension
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.core.WeMessageApi
import dev.ujhhgtg.wekit.features.api.core.models.MessageType
import dev.ujhhgtg.wekit.features.api.ui.WeChatMessageContextMenuApi
import dev.ujhhgtg.wekit.features.api.ui.WeCurrentConversationApi
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.items.ai_reply.*
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.*
import dev.ujhhgtg.wekit.ui.utils.ExtensionIcon
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.android.showToast
import dev.ujhhgtg.wekit.utils.RuntimeConfig
import kotlinx.coroutines.*

object SmartLongPressReply : ClickableFeature(), WeChatMessageContextMenuApi.IMenuItemsProvider {
    override val technicalId = "AI长按回复建议"
    override val nameRes = R.string.feature_smart_long_press_reply_name
    override val descriptionRes = R.string.feature_smart_long_press_reply_description
    override val categoryIds = listOf(FeatureCategoryIds.CHAT)
    override val defaultEnabled = false
    @Volatile private var generation = 0L
    private var dialogOpen = false
    private var request: Job? = null
    private val accountListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "login_weixin_username") { generation++; request?.cancel() }
    }
    override fun onBeforeToggle(newState: Boolean, context: Context): Boolean {
        if (newState && !AiReplySettings.load().ready) { showToast(context, "请先点击此功能完成 AI 接口配置"); return false }
        return true
    }
    override fun onEnable() {
        require(AiReplySettings.load().ready) { "请先完成 AI 接口配置" }
        RuntimeConfig.mmPrefs.registerOnSharedPreferenceChangeListener(accountListener)
        WeChatMessageContextMenuApi.addProvider(this)
    }
    override fun onDisable() {
        generation++; request?.cancel(); RuntimeConfig.mmPrefs.unregisterOnSharedPreferenceChangeListener(accountListener)
        WeChatMessageContextMenuApi.removeProvider(this)
    }
    override fun onClick(context: ComponentActivity) = showAiSettings(context, nameRes, { stringResource(R.string.wac_manual_hint) })
    override fun getMenuItems() = listOf(WeChatMessageContextMenuApi.MenuItem(
        id = 777071, text = localizedChatString(nameRes), drawable = ExtensionIcon, imageVector = MaterialSymbols.Outlined.Extension,
        isSupported = { it.type == MessageType.TEXT && it.actualContent.isNotBlank() && it.actualContent.length <= 8000 && !it.isOfficialAccount },
        multiSelect = WeChatMessageContextMenuApi.MultiSelectSupport.Unsupported,
        onClick = { _, chatting, message -> showSuggestions(chatting.activity, message.talker, message.actualContent) },
    ))

    private fun showSuggestions(activity: Activity, conversation: String, text: String) {
        if (dialogOpen || !isActive || activity.isFinishing || activity.isDestroyed) return
        val account = WeApi.selfWxId
        if (!isReplyAccountReady(account) || WeCurrentConversationApi.value != conversation) return
        val footer = WeCurrentConversationApi.chatFooter ?: return
        if (!footer.isAttachedToWindow) return
        val settings = AiReplySettings.load()
        if (!settings.ready) { showToast(activity, "请先完成 AI 接口配置"); return }
        val token = generation
        dialogOpen = true
        showComposeDialog(activity) {
            var choices by remember { mutableStateOf<List<String>>(emptyList()) }
            var status by remember { mutableStateOf("正在请求回复建议…") }
            var submitted by remember { mutableStateOf(false) }
            val scope = rememberCoroutineScope()
            DisposableEffect(Unit) { onDispose { dialogOpen = false; request?.cancel() } }
            LaunchedEffect(Unit) {
                request = scope.launch {
                    try { choices = AiReplyClient.reply(settings, text, true); status = "请选择一条回复，点击后提交发送" }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { status = e.message ?: "AI 请求失败" }
                }
            }
            LaunchedEffect(account, conversation) {
                while (true) {
                    delay(500)
                    if (!SmartLongPressReply.isActive || token != generation || WeApi.selfWxId != account ||
                        WeCurrentConversationApi.value != conversation || WeCurrentConversationApi.chatFooter !== footer ||
                        !footer.isAttachedToWindow || AiReplySettings.load() != settings) {
                        request?.cancel(); choices = emptyList(); status = "账号、会话或配置已变化，请重新获取建议"
                        break
                    }
                }
            }
            AlertDialogContent(title = { Text(stringResource(nameRes)) }, text = {
                LazyColumn { item { SegmentedColumn {
                    item { BaseWidget(title = status) }
                    choices.forEach { choice -> item { BaseWidget(title = choice, enabled = !submitted, onClick = {
                        if (submitted) return@BaseWidget
                        if (!isActive || token != generation || !isReplyAccountReady(account) ||
                            WeCurrentConversationApi.value != conversation || WeCurrentConversationApi.chatFooter !== footer ||
                            !footer.isAttachedToWindow || AiReplySettings.load() != settings ||
                            activity.isFinishing || activity.isDestroyed || !WeMessageApi.isActive) {
                            choices = emptyList(); status = "账号、会话或配置已变化，请重新获取建议"
                        } else {
                            submitted = true
                            status = try {
                                if (WeMessageApi.sendText(conversation, choice)) "回复已交给微信发送" else "微信未接受回复，不自动重试"
                            } catch (_: Exception) { "提交失败，不自动重试" }
                        }
                    }) } }
                } } }
            }, dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.dialog_close)) } })
        }
    }
}
