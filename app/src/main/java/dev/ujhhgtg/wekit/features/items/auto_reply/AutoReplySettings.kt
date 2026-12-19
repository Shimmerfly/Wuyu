package dev.ujhhgtg.wekit.features.items.auto_reply

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseListenerApi
import dev.ujhhgtg.wekit.features.api.core.WeMessageApi
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.Button
import dev.ujhhgtg.wekit.ui.content.ContactsSelector
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.BaseItemContainer
import dev.ujhhgtg.wekit.ui.content.m3.BaseSupportingWidget
import dev.ujhhgtg.wekit.ui.content.m3.BaseWidget
import dev.ujhhgtg.wekit.ui.content.m3.DropDownMenuWidget
import dev.ujhhgtg.wekit.ui.content.m3.DropdownOption
import dev.ujhhgtg.wekit.ui.content.m3.IntNumberPickerWidget
import dev.ujhhgtg.wekit.ui.content.m3.SegmentedColumn
import dev.ujhhgtg.wekit.ui.content.m3.SwitchWidget
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun showAutoReplySettings(activity: ComponentActivity) {
    val loadError = runCatching { AutoReply.reloadRules() }.exceptionOrNull()?.message
    showComposeDialog(activity) {
        val rules by AutoReply.rules.collectAsState()
        val runtime by AutoReply.runtime.collectAsState()
        var enabled by remember { mutableStateOf(AutoReply.isEnabled) }
        var error by remember { mutableStateOf(loadError) }
        AlertDialogContent(
            title = { Text(stringResource(R.string.wuyu_auto_reply_name)) },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 520.dp)) {
                    item {
                        SegmentedColumn(contentPadding = PaddingValues(0.dp)) {
                            item {
                                SwitchWidget(
                                    title = "启用自动回复",
                                    description = "默认关闭；仅处理启用后收到、消息时间距今不超过两分钟的新文本，跳过自身、系统和公众号。",
                                    checked = enabled,
                                    onCheckedChange = {
                                        AutoReply.applyToggle(it)
                                        enabled = AutoReply.isEnabled
                                    },
                                )
                            }
                            item {
                                BaseWidget(
                                    title = if (runtime.running) "本次已提交 ${runtime.submitted} 条回复" else "当前未运行",
                                    description = runtime.lastResult,
                                )
                            }
                        }
                    }
                    if (!WeDatabaseListenerApi.isActive || !WeMessageApi.isActive) item {
                        Text(
                            "消息服务尚未就绪，请完成 Dex 更新并重启微信。",
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                    error?.let { message -> item {
                        Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 8.dp))
                    } }
                    item {
                        Text(
                            "按列表顺序仅使用第一条命中规则；冷却期间跳过消息。提交成功表示微信已入队，实际发送结果以聊天记录为准。",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    }
                    item {
                        SegmentedColumn(title = "回复规则", contentPadding = PaddingValues(0.dp)) {
                            if (rules.isEmpty()) item {
                                BaseWidget(title = "尚无规则", description = "添加并保存规则后，启用功能才会自动回复。")
                            }
                            rules.forEachIndexed { index, rule -> item(key = rule.id) {
                                SwitchWidget(
                                    title = "${index + 1}. ${rule.keyword}",
                                    description = if (rule.trigger == ReplyTrigger.OUTGOING_MENTION)
                                        "自己发送 · ${rule.keywords.size} 个关键词 · ${modeLabel(rule.mode)} · ${rule.conversations.size} 个群\n原消息附加全体提醒，不额外发回复"
                                    else "${rule.keywords.size} 个关键词 · ${modeLabel(rule.mode)} · ${scopeLabel(rule.scope)} · ${rule.cooldownSeconds} 秒冷却\n${rule.reply}",
                                    checked = rule.enabled,
                                    trailingDivider = true,
                                    onClick = { showRuleEditor(activity, rule) },
                                    onCheckedChange = { checked ->
                                        runCatching {
                                            AutoReply.saveRules(rules.map { if (it.id == rule.id) it.copy(enabled = checked) else it })
                                        }.onFailure { error = it.message }
                                    },
                                )
                            } }
                        }
                    }
                }
            },
            dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.dialog_close)) } },
            confirmButton = { Button(onClick = { showRuleEditor(activity, null) }, enabled = rules.size < 100) { Text("添加规则") } },
        )
    }
}

private fun showRuleEditor(activity: ComponentActivity, original: AutoReplyRule?) {
    showComposeDialog(activity, directlyDismissable = false) {
        RuleEditor(activity, original, dismiss = onDismiss)
    }
}

@Composable
private fun RuleEditor(activity: ComponentActivity, original: AutoReplyRule?, dismiss: () -> Unit) {
    val id = remember { original?.id ?: UUID.randomUUID().toString() }
    var keyword by remember { mutableStateOf(original?.keyword.orEmpty()) }
    var additionalKeywordsText by remember { mutableStateOf(original?.additionalKeywords?.joinToString("\n").orEmpty()) }
    val additionalKeywords = additionalKeywordsText.lines().map(String::trim).filter(String::isNotEmpty).distinct()
    val keywordsValid = additionalKeywords.size <= 19 && additionalKeywords.all { it.length <= 256 }
    var reply by remember { mutableStateOf(original?.reply.orEmpty()) }
    var mode by remember { mutableStateOf(original?.mode ?: ReplyMatchMode.EXACT) }
    var scope by remember { mutableStateOf(original?.scope ?: ReplyScope.PRIVATE) }
    var mentionAll by remember { mutableStateOf(original?.mentionAll ?: false) }
    var trigger by remember { mutableStateOf(original?.trigger ?: ReplyTrigger.INCOMING) }
    var allowedSendersText by remember { mutableStateOf(original?.allowedSenders?.joinToString("\n").orEmpty()) }
    val allowedSenders = allowedSendersText.lines().map(String::trim).filter(String::isNotEmpty).toSet()
    var enabled by remember { mutableStateOf(original?.enabled ?: true) }
    var cooldown by remember { mutableIntStateOf(original?.cooldownSeconds ?: 60) }
    var conversations by remember { mutableStateOf(original?.conversations ?: emptySet()) }
    var loadingContacts by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    if (deleting) {
        AlertDialogContent(
            title = { Text("删除规则") },
            text = { Text("删除后将停止使用这条回复规则。") },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.dialog_cancel)) } },
            confirmButton = {
                TextButton(onClick = {
                    runCatching { AutoReply.saveRules(AutoReply.rules.value.filterNot { it.id == id }) }
                        .onSuccess { dismiss() }
                        .onFailure { error = it.message; deleting = false }
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
        )
        return
    }

    AlertDialogContent(
        title = { Text(if (original == null) "添加回复规则" else "编辑回复规则") },
        text = {
            LazyColumn(modifier = Modifier.heightIn(max = 520.dp)) {
                item {
                    SegmentedColumn(contentPadding = PaddingValues(0.dp)) {
                        item {
                            SwitchWidget(title = "启用此规则", checked = enabled, onCheckedChange = { enabled = it })
                        }
                        item {
                            BaseSupportingWidget(title = "首个关键词", description = "区分大小写；同一规则的任一关键词命中即回复一次，共用冷却时间。") {
                                OutlinedTextField(
                                    value = keyword,
                                    onValueChange = { keyword = it },
                                    singleLine = true,
                                    isError = keyword.length > 256,
                                    supportingText = { Text("${keyword.length}/256") },
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                                )
                            }
                        }
                        item {
                            BaseSupportingWidget(title = "更多关键词", description = "每行一个，最多再添加 19 个；留空可保留原单关键词规则。") {
                                OutlinedTextField(
                                    value = additionalKeywordsText,
                                    onValueChange = { additionalKeywordsText = it },
                                    minLines = 2, maxLines = 5,
                                    isError = !keywordsValid,
                                    supportingText = { Text("${additionalKeywords.size}/19，每个最多 256 字") },
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                                )
                            }
                        }
                        item {
                            DropDownMenuWidget(
                                title = "匹配模式", description = null, value = mode,
                                options = ReplyMatchMode.entries.map { DropdownOption(it, modeLabel(it)) },
                                onValueChange = { mode = it },
                            )
                        }
                        item {
                            BaseSupportingWidget(title = "回复文本") {
                                OutlinedTextField(
                                    value = reply,
                                    onValueChange = { reply = it },
                                    minLines = 2,
                                    maxLines = 5,
                                    isError = reply.length > 4000,
                                    supportingText = { Text("${reply.length}/4000") },
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                                )
                            }
                        }
                        item {
                            DropDownMenuWidget(
                                title = "回复范围", description = null, value = scope,
                                options = ReplyScope.entries.map { DropdownOption(it, scopeLabel(it)) },
                                onValueChange = { scope = it },
                            )
                        }
                        item {
                            SwitchWidget(title = "自己发送关键词时提醒全体", checked = trigger == ReplyTrigger.OUTGOING_MENTION,
                                description = "在当前这条文本或引用消息中附加提醒，不重复发消息；需选择群聊。回复文本、触发成员和回复冷却不用于此模式。",
                                onCheckedChange = {
                                    trigger = if (it) ReplyTrigger.OUTGOING_MENTION else ReplyTrigger.INCOMING
                                    if (it) { mentionAll = true; scope = ReplyScope.GROUP }
                                })
                        }
                        item {
                            SwitchWidget(title = "关键词触发隐蔽提醒全体", checked = mentionAll,
                                description = "需限定群聊并启用 @所有人；提醒是否送达取决于微信。名单超限时整条拒绝，不截断。",
                                onCheckedChange = { mentionAll = it; if (it) scope = ReplyScope.GROUP else trigger = ReplyTrigger.INCOMING })
                        }
                        item {
                            BaseSupportingWidget(title = "允许触发的成员", description = "每行一个微信原始 ID；留空允许所选会话内任意成员。") {
                                OutlinedTextField(value = allowedSendersText, onValueChange = { allowedSendersText = it },
                                    minLines = 2, maxLines = 4, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                            }
                        }
                        item {
                            BaseWidget(
                                title = "限定会话",
                                description = if (loadingContacts) "正在读取会话…" else if (conversations.isEmpty())
                                    "未限定；适用于所选回复范围内全部会话" else "已选择 ${conversations.size} 个会话；同时受回复范围限制",
                                enabled = !loadingContacts,
                                onClick = {
                                    loadingContacts = true
                                    coroutineScope.launch {
                                        try {
                                            val contacts = withContext(Dispatchers.IO) {
                                                (WeDatabaseApi.getFriends() + WeDatabaseApi.getGroups())
                                                    .filter { it.wxId != WeApi.selfWxId }
                                            }
                                            showComposeDialog(activity) {
                                                ContactsSelector(
                                                    title = "限定回复会话", contacts = contacts,
                                                    initialSelectedWxIds = conversations, onDismiss = onDismiss,
                                                ) { selected -> conversations = selected; onDismiss() }
                                            }
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (failure: Exception) {
                                            error = "读取会话失败：${failure.message.orEmpty()}"
                                        } finally {
                                            loadingContacts = false
                                        }
                                    }
                                },
                            )
                        }
                        if (conversations.isNotEmpty()) item {
                            BaseWidget(title = "清除会话限定", onClick = { conversations = emptySet() })
                        }
                        item {
                            BaseItemContainer {
                                IntNumberPickerWidget(
                                    title = "每个会话的冷却", description = "首次命中即开始计时；失败也不重复处理同一消息。",
                                    value = cooldown, startInt = 1, endInt = 3600, valueSuffix = " 秒",
                                    onValueChange = { cooldown = it },
                                )
                            }
                        }
                    }
                }
                error?.let { message -> item {
                    Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 8.dp))
                } }
                if (original != null) item {
                    val rules by AutoReply.rules.collectAsState()
                    val index = rules.indexOfFirst { it.id == id }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        TextButton(enabled = index > 0, onClick = {
                            runCatching { moveRule(id, -1) }.onFailure { error = it.message }
                        }, modifier = Modifier.weight(1f)) { Text("上移优先级") }
                        TextButton(enabled = index >= 0 && index < rules.lastIndex, onClick = {
                            runCatching { moveRule(id, 1) }.onFailure { error = it.message }
                        }, modifier = Modifier.weight(1f)) { Text("下移优先级") }
                    }
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (original != null) TextButton(onClick = { deleting = true }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = dismiss) { Text(stringResource(R.string.dialog_cancel)) }
            }
        },
        confirmButton = {
            Button(
                enabled = keyword.isNotBlank() && (reply.isNotBlank() || trigger == ReplyTrigger.OUTGOING_MENTION) && keyword.length <= 256 && keywordsValid && reply.length <= 4000 && !loadingContacts,
                onClick = {
                    runCatching {
                        val updated = AutoReplyRule(id, keyword, reply, mode, scope, conversations, cooldown, enabled, additionalKeywords, mentionAll, allowedSenders, trigger)
                        val rules = AutoReply.rules.value
                        AutoReply.saveRules(if (rules.any { it.id == id }) rules.map { if (it.id == id) updated else it } else rules + updated)
                    }.onSuccess { dismiss() }.onFailure { error = it.message }
                },
            ) { Text("保存规则") }
        },
    )
}

private fun moveRule(id: String, delta: Int) {
    val rules = AutoReply.rules.value.toMutableList()
    val index = rules.indexOfFirst { it.id == id }
    if (index < 0 || index + delta !in rules.indices) return
    rules.add(index + delta, rules.removeAt(index))
    AutoReply.saveRules(rules)
}

private fun modeLabel(mode: ReplyMatchMode) = when (mode) {
    ReplyMatchMode.EXACT -> "精确匹配"
    ReplyMatchMode.CONTAINS -> "包含关键词"
}

private fun scopeLabel(scope: ReplyScope) = when (scope) {
    ReplyScope.PRIVATE -> "好友私聊"
    ReplyScope.GROUP -> "群聊"
    ReplyScope.BOTH -> "好友私聊和群聊"
}
