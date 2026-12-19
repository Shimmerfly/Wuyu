package dev.ujhhgtg.wekit.features.items.home_screen_menu

import android.app.Activity
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.activity.TransparentActivity
import dev.ujhhgtg.wekit.data.KvStore.prefOption
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.core.WeConversationApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.api.ui.WeHomeScreenPopupMenuApi
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.items.message_tools.HistoryConversation
import dev.ujhhgtg.wekit.features.items.message_tools.MessageToolTextSetting
import dev.ujhhgtg.wekit.features.items.message_tools.ScheduledSlots
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.ContactsSelector
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.*
import dev.ujhhgtg.wekit.ui.utils.VisibilityOffIcon
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.HookParam
import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.utils.RuntimeConfig
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.android.showToast
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.*
import java.time.format.DateTimeFormatter

/** Native 不显示该聊天, never the permanent delete-conversation API. */
object QuickHideConversations : ClickableFeature(), WeHomeScreenPopupMenuApi.IMenuItemsProvider {
    override val technicalId = "一键隐藏对话"
    override val nameRes = R.string.wpt_quick_hide_name
    override val descriptionRes = R.string.wpt_quick_hide_description
    override val categoryIds = listOf(FeatureCategoryIds.HOME_SCREEN_MENU)
    @Serializable data class Schedule(val account: String, val targets: Set<String>, val dueAt: Long,
        val daily: Boolean, val time: String, val zone: String, val enabled: Boolean = true,
        val claimed: String = "", val status: String = "待执行", val createdAt: Long = 0L)
    private var schedulesJson by prefOption("wuyu_quick_hide_schedules", "[]")
    private var selectionsJson by prefOption("wuyu_quick_hide_selections", "{}")
    private val json = Json { ignoreUnknownKeys = true }
    private var schedules by mutableStateOf<List<Schedule>>(emptyList())
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private var account = ""
    private var armedAt = 0L
    private var running by mutableStateOf(false)
    private var resultText by mutableStateOf("")
    private val accountListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "login_weixin_username") handler.post { reconcile() }
    }
    private fun load() { schedules = json.decodeFromString(schedulesJson) }
    private fun save(value: List<Schedule>) { schedulesJson = json.encodeToString(value); schedules = value }
    private fun selected(user: String): Set<String> = json.decodeFromString<Map<String, Set<String>>>(selectionsJson)[user].orEmpty()
    private fun setSelected(user: String, ids: Set<String>) {
        val all = json.decodeFromString<Map<String, Set<String>>>(selectionsJson).toMutableMap()
        all[user] = ids; selectionsJson = json.encodeToString(all)
    }
    private fun readyAccount(): String {
        if (!WeDatabaseApi.isReady || !WeConversationApi.isActive) return ""
        val user = WeApi.selfWxId
        if (user.isBlank() || user != RuntimeConfig.loggedInWxId) return ""
        return WeDatabaseApi.rawQuery("SELECT value FROM userinfo WHERE id=2").use {
            if (it.moveToFirst() && it.getString(0) == user) user else ""
        }
    }
    private val tick = object : Runnable {
        override fun run() {
            if (!isActive) return
            reconcile()
            if (!running) return
            val now = System.currentTimeMillis()
            val due = mutableListOf<Schedule>()
            val next = schedules.map { task ->
                if (!task.enabled || task.account != account) task else {
                    val slot = if (task.daily) ScheduledSlots.today(now, LocalTime.parse(task.time), ZoneId.of(task.zone)) else ScheduledSlots.once(task.dueAt)
                    when (ScheduledSlots.decide(slot, now, maxOf(armedAt, task.createdAt), task.claimed)) {
                        ScheduledSlots.Decision.DUE -> task.copy(claimed = slot.key, enabled = task.daily, status = "已领取时段").also { due += it }
                        ScheduledSlots.Decision.MISSED -> task.copy(claimed = slot.key, enabled = task.daily, status = "已错过，不补执行")
                        else -> task
                    }
                }
            }
            if (next != schedules) save(next) // Persist claims before touching host storage.
            due.forEach { task ->
                if (isActive && readyAccount() == task.account) {
                    val result = hide(task.targets)
                    save(schedules.map { if (it.account == task.account && it.claimed == task.claimed) it.copy(status = result) else it })
                }
            }
            handler.removeCallbacks(this); handler.postDelayed(this, 5_000)
        }
    }
    private fun reconcile() {
        if (!isActive) return
        val ready = runCatching { readyAccount() }.getOrElse { WeLogger.e("QuickHideConversations", "account readiness failed", it); "" }
        if (account == ready && running == ready.isNotBlank()) return
        handler.removeCallbacks(tick)
        if (account.isNotBlank() && account != ready) save(schedules.map { if (it.account == account && it.enabled) it.copy(enabled = false, status = "账号切换，已取消") else it })
        account = ready; running = ready.isNotBlank(); armedAt = System.currentTimeMillis()
        if (running) handler.post(tick)
    }
    override fun onEnable() {
        load()
        // Required hook installation precedes external registrations; BaseFeature owns these handles.
        WeDatabaseApi.methodGetStorage.hookAfter { handler.post { reconcile() } }
        Activity::class.java.reflekt().firstMethod { name = "onResume"; parameters() }.hookAfter { reconcile() }
        reconcile()
        RuntimeConfig.mmPrefs.registerOnSharedPreferenceChangeListener(accountListener)
        WeHomeScreenPopupMenuApi.addProvider(this)
    }
    override fun onDisable() {
        handler.removeCallbacks(tick); running = false; account = ""
        RuntimeConfig.mmPrefs.unregisterOnSharedPreferenceChangeListener(accountListener)
        WeHomeScreenPopupMenuApi.removeProvider(this)
        save(schedules.map { if (it.enabled) it.copy(enabled = false, status = "功能关闭，已取消") else it })
    }
    override fun getMenuItems(param: HookParam) = listOf(WeHomeScreenPopupMenuApi.MenuItem(
        777024, HostInfo.application.getString(nameRes), VisibilityOffIcon
    ) { TransparentActivity.launch(HostInfo.application) { showSettings(this) { finish() } } })
    override fun onClick(context: ComponentActivity) = showSettings(context)
    fun showSettings(context: ComponentActivity, onClosed: () -> Unit = {}) {
        load()
        showComposeDialog(context) {
            DisposableEffect(dialog) { dialog.setOnDismissListener { onClosed() }; onDispose {} }
            var selected by remember { mutableStateOf(selected(RuntimeConfig.loggedInWxId)) }
            val user = remember { RuntimeConfig.loggedInWxId }
            AlertDialogContent(title = { Text(stringResource(nameRes)) }, text = {
                LazyColumn {
                    item { SegmentedColumn(title = stringResource(R.string.wpt_quick_actions)) {
                        item { BaseWidget(title = stringResource(if (running) R.string.wpt_active else R.string.wpt_inactive), description = stringResource(R.string.wpt_hide_notice)) }
                        item { BaseWidget(title = stringResource(R.string.wpt_select_conversations), description = stringResource(R.string.wpt_selected_count, selected.size), enabled = WeDatabaseApi.isReady && user.isNotBlank() && user == RuntimeConfig.loggedInWxId, onClick = {
                            val current = WeDatabaseApi.rawQuery("SELECT username FROM rconversation ORDER BY conversationTime DESC").use { cursor ->
                                buildList { while (cursor.moveToNext()) {
                                    val id = cursor.getString(0)
                                    add(HistoryConversation(id, WeDatabaseApi.getDisplayName(id).ifBlank { id }, WeDatabaseApi.getAvatarUrl(id)))
                                } }
                            }
                            showComposeDialog(context) { ContactsSelector(context.getString(R.string.wpt_select_conversations), current, selected, onDismiss) { ids ->
                                if (isActive && user == RuntimeConfig.loggedInWxId) { selected = ids; setSelected(user, ids) }; onDismiss()
                            } }
                        }) }
                        item { BaseWidget(title = stringResource(R.string.wpt_hide_now), enabled = isActive && selected.isNotEmpty() && user == RuntimeConfig.loggedInWxId, onClick = { confirm(context, user, selected) }) }
                        item { BaseWidget(title = stringResource(R.string.wpt_schedule), enabled = isActive && selected.isNotEmpty() && user == RuntimeConfig.loggedInWxId, onClick = { editSchedule(context, user, selected) }) }
                        if (resultText.isNotBlank()) item { BaseWidget(title = resultText) }
                    } }
                    schedules.filter { it.account == user }.forEach { task -> item { SegmentedColumn(title = stringResource(R.string.wpt_schedule)) {
                        item { BaseWidget(title = if (task.daily) task.time else Instant.ofEpochMilli(task.dueAt).atZone(ZoneId.of(task.zone)).toString(), description = "${task.zone} · ${task.targets.size} · ${task.status}") }
                        item { BaseWidget(title = stringResource(R.string.wpt_cancel_schedule), enabled = task.enabled, onClick = { if (user == RuntimeConfig.loggedInWxId) save(schedules.map { if (it.account == user) it.copy(enabled = false, status = "用户取消") else it }) }) }
                    } } }
                }
            }, dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.dialog_close)) } })
        }
    }
    private fun confirm(context: ComponentActivity, user: String, ids: Set<String>) {
        showComposeDialog(context) { AlertDialogContent(title = { Text(stringResource(R.string.wpt_hide_confirm)) }, text = { Text(stringResource(R.string.wpt_hide_confirm_message, ids.size)) },
            confirmButton = { TextButton({
                if (isActive && readyAccount() == user) showToast(hide(ids)) else showToast(context.getString(R.string.wpt_account_required))
                onDismiss()
            }) { Text(stringResource(R.string.dialog_confirm)) } }, dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.dialog_cancel)) } }) }
    }
    private fun hide(ids: Set<String>): String {
        check(Looper.myLooper() == Looper.getMainLooper())
        val succeeded = ids.count { WeConversationApi.hideConversation(it) }
        resultText = "已隐藏 $succeeded / ${ids.size} 个对话；消息记录保留"
        return resultText
    }
    private fun editSchedule(context: ComponentActivity, user: String, targets: Set<String>) {
        showComposeDialog(context) {
            val future = remember { LocalDateTime.now().plusMinutes(5) }
            var daily by remember { mutableStateOf(false) }
            var date by remember { mutableStateOf(future.toLocalDate().toString()) }
            var time by remember { mutableStateOf(future.toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm"))) }
            var error by remember { mutableStateOf("") }
            AlertDialogContent(title = { Text(stringResource(R.string.wpt_schedule_confirm)) }, text = {
                LazyColumn { item { SegmentedColumn {
                    item { BaseWidget(title = stringResource(R.string.wpt_hide_confirm_message, targets.size), description = stringResource(R.string.wpt_schedule_notice)) }
                    item { SwitchWidget(title = stringResource(R.string.wpt_daily), checked = daily, onCheckedChange = { daily = it }) }
                    if (!daily) item { MessageToolTextSetting(stringResource(R.string.wpt_date), date, "yyyy-MM-dd") { date = it } }
                    item { MessageToolTextSetting(stringResource(R.string.wpt_time), time, "HH:mm") { time = it } }
                    item { BaseWidget(title = stringResource(R.string.wpt_timezone), description = ZoneId.systemDefault().id) }
                    if (error.isNotBlank()) item { BaseWidget(title = error, isError = true) }
                } } }
            }, confirmButton = { TextButton({
                error = runCatching {
                    check(isActive && readyAccount() == user) { context.getString(R.string.wpt_account_required) }
                    require(Regex("\\d{2}:\\d{2}").matches(time)) { "HH:mm" }
                    val local = LocalTime.parse(time); val zone = ZoneId.systemDefault()
                    val due = LocalDate.parse(date).atTime(local).atZone(zone).toInstant().toEpochMilli()
                    require(daily || due > System.currentTimeMillis()) { context.getString(R.string.wpt_future_time) }
                    // This final confirmation creates a new plan; slots earlier than creation never run.
                    save(schedules.filterNot { it.account == user } + Schedule(user, targets, due, daily, local.toString(), zone.id, createdAt = System.currentTimeMillis()))
                    onDismiss()
                }.exceptionOrNull()?.message.orEmpty()
            }) { Text(stringResource(R.string.dialog_confirm)) } }, dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.dialog_cancel)) } })
        }
    }
}
