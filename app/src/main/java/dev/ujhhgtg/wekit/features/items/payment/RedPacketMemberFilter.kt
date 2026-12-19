package dev.ujhhgtg.wekit.features.items.payment

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.data.KvStore
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.ContactsSelector
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.*
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.android.showToast
import dev.ujhhgtg.wekit.utils.serialization.DefaultJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

object RedPacketMemberFilter : ClickableFeature() {
    override val technicalId = "红包成员过滤"
    override val nameRes = R.string.wuyu_red_packet_members_name
    override val categoryIds = listOf(FeatureCategoryIds.PAYMENT)
    override val descriptionRes = R.string.wuyu_red_packet_members_description

    @Serializable enum class Mode { ALL, WHITELIST, BLACKLIST }
    @Serializable data class Rule(val mode: Mode = Mode.ALL, val members: Set<String> = emptySet()) {
        fun allows(sender: String): Boolean = when (mode) {
            Mode.ALL -> true
            Mode.WHITELIST -> sender in members
            Mode.BLACKLIST -> sender.isNotBlank() && sender !in members
        }
    }
    @Serializable data class AccountRules(val sender: Rule = Rule(), val groups: Map<String, Rule> = emptyMap())
    @Serializable data class StoredRules(val version: Int = 1, val accounts: Map<String, AccountRules> = emptyMap())
    private var document by KvStore.prefOption("wuyu_red_packet_member_filters_v1", "{\"version\":1,\"accounts\":{}}")
    @Volatile private var cached = StoredRules()

    private fun load(): StoredRules {
        val text = document
        require(text.length <= 2_000_000) { "红包过滤规则过大" }
        return DefaultJson.decodeFromString<StoredRules>(text).also { data ->
            require(data.version == 1 && data.accounts.size <= 50) { "红包过滤规则版本或账号数量异常" }
            data.accounts.values.forEach { account ->
                require(account.groups.size <= 500) { "最多配置 500 个群聊" }
                (account.groups.values + account.sender).forEach { rule ->
                    require(rule.members.size <= 5000 && rule.members.all { it.isNotBlank() }) { "成员名单异常" }
                }
            }
        }
    }

    override fun onEnable() { cached = load() }

    fun allows(account: String, talker: String, sender: String): Boolean {
        if (!isEnabled) return true
        if (!isActive || account.isBlank()) return false
        val rules = cached.accounts[account] ?: return true
        return rules.sender.allows(sender) && (rules.groups[talker]?.allows(sender) ?: true)
    }

    @Synchronized private fun save(account: String, group: String?, rule: Rule) {
        check(WeApi.selfWxId == account) { "微信账号已切换，请重新打开设置" }
        val all = load()
        val previous = all.accounts[account] ?: AccountRules()
        val updated = if (group == null) previous.copy(sender = rule)
            else previous.copy(groups = if (rule.mode == Mode.ALL) previous.groups - group else previous.groups + (group to rule))
        val next = all.copy(accounts = all.accounts + (account to updated))
        val encoded = DefaultJson.encodeToString(next)
        require(encoded.length <= 2_000_000 && next.accounts.size <= 50 && updated.groups.size <= 500 && rule.members.size <= 5000) { "规则数量超出上限" }
        document = encoded
        cached = next
    }

    override fun onClick(context: ComponentActivity) {
        val account = WeApi.selfWxId
        if (account.isBlank()) { showToast("请先登录微信"); return }
        showComposeDialog(context) {
            var revision by remember { mutableIntStateOf(0) }
            var error by remember { mutableStateOf("") }
            var loading by remember { mutableStateOf(false) }
            val scope = rememberCoroutineScope()
            val rules = remember(revision) {
                runCatching { load().accounts[account] ?: AccountRules() }.getOrElse {
                    error = it.message.orEmpty(); AccountRules()
                }
            }
            AlertDialogContent(title = { Text("红包成员过滤") }, text = {
                LazyColumn(Modifier.heightIn(max = 520.dp)) {
                    item { Text("与自动抢红包中的开关、关键词和时段条件同时生效。白名单为空时不领取；黑名单为空时不限制。每个微信账号分别保存。") }
                    if (error.isNotBlank()) item { Text(error) }
                    item { BaseWidget(title = "全部红包发送人", description = "${label(rules.sender.mode)} · ${rules.sender.members.size} 人", onClick = {
                        showRuleEditor(context, account, null, rules.sender) { revision++ }
                    }) }
                    rules.groups.forEach { (group, rule) -> item(key = group) {
                        BaseWidget(title = group, description = "${label(rule.mode)} · ${rule.members.size} 人", onClick = {
                            showRuleEditor(context, account, group, rule) { revision++ }
                        })
                    } }
                    item { BaseWidget(title = "添加群聊成员规则", enabled = !loading, onClick = {
                        loading = true
                        scope.launch {
                            try {
                                val groups = withContext(Dispatchers.IO) { WeDatabaseApi.getGroups() }
                                showComposeDialog(context) {
                                    ContactsSelector("选择一个群聊", groups, emptySet(), onDismiss) { ids ->
                                        if (ids.size == 1) {
                                            val group = ids.single()
                                            onDismiss(); showRuleEditor(context, account, group, rules.groups[group] ?: Rule()) { revision++ }
                                        } else showToast("请选择一个群聊")
                                    }
                                }
                            } catch (failure: Exception) { error = failure.message.orEmpty() }
                            finally { loading = false }
                        }
                    }) }
                }
            }, dismissButton = { TextButton(onDismiss) { Text("关闭") } })
        }
    }

    private fun showRuleEditor(context: ComponentActivity, account: String, group: String?, original: Rule, changed: () -> Unit) {
        showComposeDialog(context) {
            var mode by remember { mutableStateOf(original.mode) }
            var selected by remember { mutableStateOf(original.members) }
            var error by remember { mutableStateOf("") }
            var loading by remember { mutableStateOf(false) }
            val scope = rememberCoroutineScope()
            AlertDialogContent(title = { Text(if (group == null) "红包发送人" else "群聊红包成员") }, text = {
                LazyColumn(Modifier.heightIn(max = 450.dp)) {
                    item { DropDownMenuWidget(title = "名单模式", description = null, value = mode, options = Mode.entries.map { DropdownOption(it, label(it)) }, onValueChange = { mode = it }) }
                    item { BaseWidget(title = "选择成员", description = "已选择 ${selected.size} 人", enabled = !loading, onClick = {
                        loading = true
                        scope.launch {
                            try {
                                val contacts = withContext(Dispatchers.IO) { if (group == null) WeDatabaseApi.getFriends() else WeDatabaseApi.getGroupMembers(group) }
                                showComposeDialog(context) {
                                    ContactsSelector("选择红包发送人", contacts, selected, onDismiss) { selected = it; onDismiss() }
                                }
                            } catch (failure: Exception) { error = failure.message.orEmpty() }
                            finally { loading = false }
                        }
                    }) }
                    item { TextFieldDialogWidget(title = "编辑成员微信 ID", value = selected.joinToString("\n"), singleLine = false,
                        onValueChange = { selected = it.lines().map(String::trim).filter(String::isNotEmpty).toSet() },
                        dialogTitle = "每行一个微信 ID", confirmLabel = "确定", dismissLabel = "取消") }
                    item { Text("白名单只领取选中成员的红包；黑名单跳过选中成员。选择“不限制”可移除此群的规则。") }
                    if (error.isNotBlank()) item { Text(error) }
                }
            }, confirmButton = { TextButton({
                runCatching { save(account, group, Rule(mode, selected)); changed(); onDismiss() }
                    .onFailure { error = it.message.orEmpty() }
            }) { Text("保存") } }, dismissButton = { TextButton(onDismiss) { Text("取消") } })
        }
    }

    private fun label(mode: Mode): String = when (mode) { Mode.ALL -> "不限制"; Mode.WHITELIST -> "白名单"; Mode.BLACKLIST -> "黑名单" }
}
