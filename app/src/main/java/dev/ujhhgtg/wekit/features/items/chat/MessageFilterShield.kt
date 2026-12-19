package dev.ujhhgtg.wekit.features.items.chat

import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.data.KvStore.prefOption
import dev.ujhhgtg.wekit.features.api.core.models.MessageInfo
import dev.ujhhgtg.wekit.features.api.core.models.MessageType
import dev.ujhhgtg.wekit.features.api.ui.WeChatMessageViewApi
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.items.message_tools.FilteredViewState
import dev.ujhhgtg.wekit.features.items.message_tools.selectToolContacts
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.*
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.HookParam
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Only changes bound views. No database insertion/deletion interception. */
object MessageFilterShield : ClickableFeature(), WeChatMessageViewApi.ICreateViewListener,
    WeChatMessageViewApi.IMessageViewLifecycleListener {
    override val technicalId = "消息类型过滤"
    override val nameRes = R.string.feature_message_filter_shield_name
    override val categoryIds = listOf(FeatureCategoryIds.CHAT)
    override val descriptionRes = R.string.feature_message_filter_shield_description

    @Serializable data class Rule(val types: Set<Int> = emptySet(), val enabled: Boolean = false)
    @Serializable data class Settings(
        val privateRule: Rule = Rule(), val groupRule: Rule = Rule(), val officialRule: Rule = Rule(),
        val allowListed: Boolean = false, val conversations: Set<String> = emptySet(),
    )
    private val json = Json { ignoreUnknownKeys = true }
    private var rulesJson by prefOption("wuyu_message_filter_rules", "{}")
    private var settings = Settings()
    private val views = FilteredViewState()

    override fun onEnable() {
        settings = json.decodeFromString<Settings>(rulesJson)
        WeChatMessageViewApi.addListener(this)
        WeChatMessageViewApi.addLifecycleListener(this)
        refreshViews()
    }
    override fun onDisable() {
        WeChatMessageViewApi.removeListener(this)
        WeChatMessageViewApi.removeLifecycleListener(this)
        views.restoreAll()
    }
    private fun update(value: Settings) {
        settings = value; rulesJson = json.encodeToString(value)
        if (isActive) refreshViews()
    }
    private fun refreshViews() = WeChatMessageViewApi.findBoundViews { true }.forEach { (view, msg) -> apply(view, msg) }
    override fun onCreateView(param: HookParam, view: View) = apply(view, WeChatMessageViewApi.getMsgInfoFromParam(param))
    override fun onMessageViewRecycled(view: View, message: MessageInfo) = views.restore(view)
    private fun apply(view: View, message: MessageInfo) {
        views.restore(view)
        val r = when {
            message.isOfficialAccount -> settings.officialRule
            message.isInGroupChat -> settings.groupRule
            else -> settings.privateRule
        }
        // Whitelist exempts listed conversations. Blacklist restricts filtering to
        // listed conversations; an empty blacklist applies to all conversations.
        val eligible = if (settings.allowListed) message.talker !in settings.conversations
            else settings.conversations.isEmpty() || message.talker in settings.conversations
        if (r.enabled && eligible && message.typeCode in r.types) views.hide(view)
    }

    override fun onClick(context: ComponentActivity) {
        settings = json.decodeFromString<Settings>(rulesJson)
        showComposeDialog(context) {
            var value by remember { mutableStateOf(settings) }
            var scope by remember { mutableIntStateOf(0) }
            fun persist(next: Settings) { value = next; update(next) }
            val rule = when (scope) { 0 -> value.privateRule; 1 -> value.groupRule; else -> value.officialRule }
            fun changeRule(next: Rule) = persist(when (scope) {
                0 -> value.copy(privateRule = next); 1 -> value.copy(groupRule = next); else -> value.copy(officialRule = next)
            })
            AlertDialogContent(title = { Text(stringResource(nameRes)) }, text = {
                LazyColumn {
                    item { SegmentedColumn(title = stringResource(R.string.wmt_scope)) {
                        listOf(R.string.wmt_private, R.string.wmt_group, R.string.wmt_official).forEachIndexed { index, title -> item {
                            RadioButtonWidget(title = stringResource(title), selected = scope == index, onClick = { scope = index })
                        } }
                        item { SwitchWidget(title = stringResource(R.string.wmt_scope_enabled), checked = rule.enabled, onCheckedChange = { changeRule(rule.copy(enabled = it)) }) }
                    } }
                    item { SegmentedColumn(title = stringResource(R.string.wmt_conversation_list)) {
                        item { SwitchWidget(title = stringResource(R.string.wmt_whitelist), description = stringResource(R.string.wmt_list_hint), checked = value.allowListed, onCheckedChange = { persist(value.copy(allowListed = it)) }) }
                        item { BaseWidget(title = stringResource(R.string.wmt_select_conversations), description = value.conversations.size.toString(), onClick = {
                            selectToolContacts(context, context.localizedChatString(R.string.wmt_select_conversations), value.conversations) { persist(value.copy(conversations = it)) }
                        }) }
                    } }
                    item { SegmentedColumn(title = stringResource(R.string.wmt_message_types)) {
                        MessageType.entries.filter { it != MessageType.MOMENTS && it != MessageType.UNKNOWN }.forEach { type -> item {
                            SwitchWidget(title = stringResource(type.displayNameRes), checked = type.code in rule.types, onCheckedChange = { checked ->
                                changeRule(rule.copy(types = if (checked) rule.types + type.code else rule.types - type.code))
                            })
                        } }
                    } }
                }
            }, dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.dialog_close)) } })
        }
    }
}
