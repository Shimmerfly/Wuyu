package dev.ujhhgtg.wekit.features.items.moments

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tencent.mm.plugin.sns.ui.SnsUserUI
import com.tencent.mm.plugin.sns.ui.improve.ImproveSnsTimelineUI
import com.tencent.mm.view.recyclerview.WxRecyclerView
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.reflekt.utils.isSubclassOf
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.data.KvStore.prefOption
import dev.ujhhgtg.wekit.features.api.ui.WeMomentsApi
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.items.message_tools.FilteredViewState
import dev.ujhhgtg.wekit.features.items.message_tools.MessageToolTextSetting
import dev.ujhhgtg.wekit.features.items.message_tools.selectToolContacts
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.*
import dev.ujhhgtg.wekit.ui.utils.findViewWhich
import dev.ujhhgtg.wekit.ui.utils.rootView
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.WeLogger
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.WeakHashMap
import java.lang.ref.WeakReference

/** Filters only rendered items, and restores each recycled row before evaluating its new post. */
object MomentsKeywordFilter : ClickableFeature() {
    override val technicalId = "朋友圈关键词过滤"
    override val nameRes = R.string.feature_moments_keyword_filter_name
    override val categoryIds = listOf(FeatureCategoryIds.MOMENTS)
    override val descriptionRes = R.string.feature_moments_keyword_filter_description

    enum class Match { CONTAINS, EXACT, REGEX }
    @Serializable data class Group(val name: String, val keywords: List<String>, val match: Match = Match.CONTAINS, val enabled: Boolean = true)
    @Serializable data class Settings(val groups: List<Group> = emptyList(), val friends: Set<String> = emptySet())
    private var config by prefOption("wuyu_moments_keyword_rules", "{\"groups\":[],\"friends\":[]}")
    private val json = Json { ignoreUnknownKeys = true }
    private var settings = Settings()
    private var matchers: List<(String) -> Boolean> = emptyList()
    private val views = FilteredViewState()
    private val observers = WeakHashMap<ViewGroup, ViewTreeObserver.OnPreDrawListener>()
    private data class Bound(val item: Any, val content: ByteArray?, val hidden: Boolean, val revision: Int)
    private val bindings = WeakHashMap<View, Bound>()
    private var revision = 0

    private fun update(value: Settings) {
        val compiled = value.groups.filter { it.enabled }.flatMap { group -> group.keywords.filter { it.isNotEmpty() }.map { word ->
            when (group.match) {
                Match.CONTAINS -> { text: String -> text.contains(word, ignoreCase = true) }
                Match.EXACT -> { text: String -> text.equals(word, ignoreCase = true) }
                Match.REGEX -> Regex(word, RegexOption.IGNORE_CASE).let { regex -> { text: String -> regex.containsMatchIn(text) } }
            }
        } }
        settings = value; matchers = compiled; revision++; config = json.encodeToString(value)
    }
    override fun onEnable() {
        update(json.decodeFromString<Settings>(config))
        listOf(ImproveSnsTimelineUI::class.java, SnsUserUI::class.java).forEach { clazz ->
            clazz.reflekt().firstMethod { name = "onCreate"; parameters(Bundle::class) }.hookAfter { attach(thisObject as Activity) }
            clazz.reflekt().firstMethod { name = "onResume"; parameters() }.hookAfter { attach(thisObject as Activity) }
        }
    }
    override fun onDisable() {
        observers.forEach { (list, listener) -> if (list.viewTreeObserver.isAlive) list.viewTreeObserver.removeOnPreDrawListener(listener) }
        observers.clear(); bindings.clear(); views.restoreAll()
    }
    private fun attach(activity: Activity) {
        val root = activity.rootView
        intArrayOf(0, 200, 800, 2000).forEach { delay -> root.postDelayed({
            if (!isActive) return@postDelayed
            val list = root.findViewWhich { it is WxRecyclerView } as ViewGroup? ?: return@postDelayed
            if (observers.containsKey(list)) return@postDelayed
            // Pre-draw observes rebinds even when the list does not move. The host owns
            // RecyclerView classes; avoid linking our APK to its AndroidX runtime.
            val weakList = WeakReference(list)
            val observer = ViewTreeObserver.OnPreDrawListener {
                val currentList = weakList.get()
                if (isActive && currentList != null) for (i in 0 until currentList.childCount) runCatching { filter(currentList.getChildAt(i)) }
                    .onFailure { WeLogger.e("MomentsKeywordFilter", "failed to filter bound post", it) }
                true
            }
            observers[list] = observer; list.viewTreeObserver.addOnPreDrawListener(observer)
        }, delay.toLong()) }
    }
    private fun filter(view: View) {
        val snsInfo = locate(view)
        if (snsInfo == null) { views.restore(view); bindings.remove(view); return }
        val old = bindings[view]
        val content = WeMomentsApi.getContent(snsInfo)
        if (old?.item === snsInfo && old.content === content && old.revision == revision) {
            if (old.hidden) views.hide(view) else views.restore(view)
            return
        }
        views.restore(view)
        val owner = WeMomentsApi.getOwnerWxId(snsInfo)
        val text = WeMomentsApi.getContentText(snsInfo).orEmpty()
        val hidden = owner !in settings.friends && matchers.any { it(text) }
        bindings[view] = Bound(snsInfo, content, hidden, revision)
        if (hidden) views.hide(view)
    }
    private fun locate(receiver: View): Any? {
        val snsClass = WeMomentsApi.classImproveSnsInfo.clazz
        val listItem = receiver.reflekt().firstMethodOrNull { name = "getImproveListItem"; parameters(); superclass() }?.invoke()
        if (listItem != null) {
            listItem.reflekt().firstMethodOrNull { parameters(); superclass(); returnType { it isSubclassOf snsClass } }?.invoke()?.let { return it }
        }
        val interaction = receiver.findViewWhich { WeMomentsApi.classImproveInteractionLayout.clazz.isInstance(it) } ?: return null
        return WeMomentsApi.fieldInteractionSnsInfo.field.get(interaction)
    }
    override fun onClick(context: ComponentActivity) {
        update(json.decodeFromString<Settings>(config))
        showComposeDialog(context) {
            var value by remember { mutableStateOf(settings) }
            fun persist(next: Settings) { update(next); value = next }
            AlertDialogContent(title = { Text(stringResource(nameRes)) }, text = {
                LazyColumn {
                    item { SegmentedColumn(title = stringResource(R.string.wmt_rules)) {
                        item { BaseWidget(title = stringResource(R.string.wmt_add_group), onClick = { editGroup(context, null) { persist(value.copy(groups = value.groups + it)) } }) }
                        value.groups.forEachIndexed { index, group -> item {
                            SwitchWidget(title = group.name, description = "${group.match.name} · ${group.keywords.size}", checked = group.enabled,
                                onCheckedChange = { enabled -> persist(value.copy(groups = value.groups.toMutableList().also { it[index] = group.copy(enabled = enabled) })) },
                                onClick = { editGroup(context, group, onDeleted = { persist(value.copy(groups = value.groups.filterIndexed { groupIndex, _ -> groupIndex != index })) }) { replacement -> persist(value.copy(groups = value.groups.toMutableList().also { it[index] = replacement })) } })
                        } }
                    } }
                    item { SegmentedColumn(title = stringResource(R.string.wmt_whitelist)) {
                        item { BaseWidget(title = stringResource(R.string.wmt_friend_whitelist), description = value.friends.size.toString(), onClick = {
                            selectToolContacts(context, context.localizedMomentsString(R.string.wmt_friend_whitelist), value.friends, true) { persist(value.copy(friends = it)) }
                        }) }
                    } }
                }
            }, dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.dialog_close)) } })
        }
    }
    private fun editGroup(context: ComponentActivity, group: Group?, onDeleted: (() -> Unit)? = null, onSaved: (Group) -> Unit) {
        showComposeDialog(context) {
            var name by remember { mutableStateOf(group?.name.orEmpty()) }
            var words by remember { mutableStateOf(group?.keywords?.joinToString("\n").orEmpty()) }
            var match by remember { mutableStateOf(group?.match ?: Match.CONTAINS) }
            var error by remember { mutableStateOf("") }
            AlertDialogContent(title = { Text(stringResource(R.string.wmt_keyword_group)) }, text = {
                LazyColumn { item { SegmentedColumn {
                    item { MessageToolTextSetting(stringResource(R.string.wmt_name), name, onChange = { name = it }) }
                    item { MessageToolTextSetting(stringResource(R.string.wmt_keywords), words, stringResource(R.string.wmt_keywords_hint)) { words = it } }
                    Match.entries.forEach { mode -> item { RadioButtonWidget(title = stringResource(when(mode) { Match.CONTAINS -> R.string.wmt_contains; Match.EXACT -> R.string.wmt_exact; Match.REGEX -> R.string.wmt_regex }), selected = match == mode, onClick = { match = mode }) } }
                    if (error.isNotEmpty()) item { Text(error) }
                } } }
            }, confirmButton = { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (onDeleted != null) TextButton({
                    showComposeDialog(context) {
                        val closeConfirmation = onDismiss
                        AlertDialogContent(title = { Text(stringResource(R.string.wmt_delete_group)) }, text = { Text(name) },
                            confirmButton = { TextButton({ onDeleted(); closeConfirmation() }) { Text(stringResource(R.string.dialog_confirm)) } },
                            dismissButton = { TextButton(closeConfirmation) { Text(stringResource(R.string.dialog_cancel)) } })
                    }
                    onDismiss()
                }, modifier = Modifier.weight(1f), colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = androidx.compose.material3.MaterialTheme.colorScheme.error)) { Text(stringResource(R.string.wmt_delete_group)) }
                TextButton({
                val keywords = words.lines().map(String::trim).filter(String::isNotEmpty).distinct()
                error = runCatching {
                    require(name.isNotBlank() && keywords.isNotEmpty()) { context.localizedMomentsString(R.string.wmt_required) }
                    if (match == Match.REGEX) keywords.forEach { Regex(it, RegexOption.IGNORE_CASE) }
                    onSaved(Group(name.trim(), keywords, match, group?.enabled ?: true)); onDismiss()
                }.exceptionOrNull()?.message.orEmpty()
            }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.dialog_confirm)) }
            } }, dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.dialog_cancel)) } })
        }
    }
}
