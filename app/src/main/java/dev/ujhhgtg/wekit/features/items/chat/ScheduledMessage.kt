package dev.ujhhgtg.wekit.features.items.chat

import android.app.Activity
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.activity.TransparentActivity
import dev.ujhhgtg.wekit.data.KvStore.prefOption
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.api.core.WeMessageApi
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.items.message_tools.MessageToolTextSetting
import dev.ujhhgtg.wekit.features.items.message_tools.ScheduledSlots
import dev.ujhhgtg.wekit.features.items.message_tools.ScheduledCalendar
import dev.ujhhgtg.wekit.features.items.message_tools.ScheduledHistoryClear
import dev.ujhhgtg.wekit.features.items.message_tools.selectToolContacts
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.*
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.AudioUtils
import dev.ujhhgtg.wekit.utils.MediaFileTypeDetector
import dev.ujhhgtg.wekit.utils.RuntimeConfig
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.android.showToast
import dev.ujhhgtg.wekit.utils.fs.KnownPaths
import dev.ujhhgtg.wekit.utils.fs.asPath
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.io.path.*

/** Account-bound, persisted claims are written before host send APIs are called. */
object ScheduledMessage : ClickableFeature() {
    override val technicalId = "定时消息"
    override val nameRes = R.string.feature_scheduled_message_name
    override val categoryIds = listOf(FeatureCategoryIds.CHAT, FeatureCategoryIds.BATCH)
    override val descriptionRes = R.string.feature_scheduled_message_description

    enum class Kind(val titleRes: Int) { TEXT(R.string.wmt_text), IMAGE(R.string.wmt_image), VOICE(R.string.wmt_voice), VIDEO(R.string.wmt_video), FILE(R.string.wmt_file), CLEAR_HISTORY(R.string.wuyu141_clear_history), HIDE_CONVERSATION(R.string.wuyu141_hide_conversation) }
    enum class Result(val titleRes: Int) { DONE(R.string.wuyu141_task_done), PENDING(R.string.wmt_pending), CLAIMED(R.string.wmt_claimed), SUBMITTING(R.string.wuyu135_scheduled_submitting), SUBMITTED(R.string.wmt_submitted), FAILED(R.string.wmt_failed), MISSED(R.string.wmt_missed), CANCELLED(R.string.wmt_cancelled) }
    @Serializable data class Task(
        val id: String = UUID.randomUUID().toString(), val account: String, val talker: String,
        val kind: Kind = Kind.TEXT, val payload: String = "", val mediaPath: String = "",
        val dueAt: Long, val daily: Boolean = false, val dailyTime: String = "09:00", val zone: String = ZoneId.systemDefault().id,
        val enabled: Boolean = true, val claimedSlot: String = "", val lastResult: Result = Result.PENDING,
        val lastResultAt: Long = 0, val lastError: String = "", val effectiveAt: Long = 0,
        val repeat: String = "", val executionTimes: List<String> = emptyList(),
        val weekdays: Set<Int> = setOf(1,2,3,4,5,6,7), val monthDays: Set<Int> = setOf(1),
        val talkers: Set<String> = emptySet(), val claimedDueAt: Long = 0,

    )
    private var tasksJson by prefOption("wuyu_scheduled_message_tasks", "[]")
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private val tasksState = MutableStateFlow<List<Task>>(emptyList())
    private val timerState = MutableStateFlow(false)
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private var account = ""
    private var armedAt = 0L
    @Volatile private var generation = 0L
    private var worker: CoroutineScope? = null
    private val accountListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "login_weixin_username") handler.post { reconcileReadiness() }
    }
    private val tick = object : Runnable {
        override fun run() {
            if (!isActive) return
            val previousGeneration = generation
            reconcileReadiness()
            if (previousGeneration != generation) return
            if (!timerState.value) return
            claimDue(System.currentTimeMillis()).forEach { task ->
                val run = generation
                worker!!.launch { submit(task, run) }
            }
            handler.postDelayed(this, 5_000)
        }
    }
    private fun load() = synchronized(lock) { tasksState.value = json.decodeFromString<List<Task>>(tasksJson) }
    private fun save(value: List<Task>) { tasksJson = json.encodeToString(value); tasksState.value = value }

    override fun onEnable() {
        load()
        synchronized(lock) {
            val recovered = tasksState.value.map { task ->
                if (task.lastResult in setOf(Result.CLAIMED, Result.SUBMITTING)) task.copy(lastResult = Result.FAILED,
                    lastError = "上次提交被中断，结果未知；此时间段不会自动重发") else task
            }
            if (recovered != tasksState.value) save(recovered)
        }
        worker = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        RuntimeConfig.mmPrefs.registerOnSharedPreferenceChangeListener(accountListener)
        // Reuse the strict core-storage target. Post after the database API's hook initializes its DB.
        WeDatabaseApi.methodGetStorage.hookAfter { handler.post { reconcileReadiness() } }
        Activity::class.java.reflekt().firstMethod { name = "onResume"; parameters() }.hookAfter { reconcileReadiness() }
        reconcileReadiness()
    }
    override fun onDisable() {
        RuntimeConfig.mmPrefs.unregisterOnSharedPreferenceChangeListener(accountListener)
        handler.removeCallbacks(tick); timerState.value = false; account = ""; generation++
        worker?.cancel(); worker = null
    }
    private fun readyAccount(): String {
        if (!WeDatabaseApi.isReady || !WeMessageApi.isActive) return ""
        val user = WeApi.selfWxId
        if (user.isBlank()) return ""
        // The DB API retains a connection; verify its account rather than sending from stale state.
        return WeDatabaseApi.rawQuery("SELECT value FROM userinfo WHERE id=2").use { cursor ->
            if (cursor.moveToFirst() && cursor.getString(0) == user) user else ""
        }
    }
    private fun reconcileReadiness() {
        if (!isActive) return
        val ready = runCatching { readyAccount() }.getOrElse { WeLogger.e("ScheduledMessage", "account readiness failed", it); "" }
        if (ready == account && timerState.value == ready.isNotEmpty()) return
        handler.removeCallbacks(tick); generation++; account = ready; timerState.value = ready.isNotEmpty()
        if (ready.isNotEmpty()) { armedAt = System.currentTimeMillis(); handler.post(tick) }
    }
    private fun claimDue(now: Long): List<Task> = synchronized(lock) {
        val claimed = mutableListOf<Task>()
        val next = tasksState.value.map { task ->
            if (!task.enabled || task.account != account || task.lastResult in setOf(Result.CLAIMED, Result.SUBMITTING)) return@map task
            val zone = ZoneId.of(task.zone)
            val legacy = task.executionTimes.isEmpty()
            val repeat = if (task.repeat.isBlank()) {
                if (task.daily) ScheduledCalendar.Repeat.DAILY else ScheduledCalendar.Repeat.ONCE
            } else ScheduledCalendar.Repeat.valueOf(task.repeat)
            val slot = if (legacy) {
                if (task.daily) ScheduledSlots.today(now, LocalTime.parse(task.dailyTime), zone) else ScheduledSlots.once(task.dueAt)
            } else ScheduledCalendar.current(now, repeat, task.executionTimes, zone,
                Instant.ofEpochMilli(task.dueAt).atZone(zone).toLocalDate(), task.weekdays, task.monthDays) ?: return@map task
            // A high-water mark prevents replay after clock changes and switching multi-time slots.
            if (task.claimedDueAt > 0 && slot.dueAt <= task.claimedDueAt) return@map task
            val keepEnabled = repeat != ScheduledCalendar.Repeat.ONCE || (!legacy && slot.dueAt <
                ScheduledCalendar.slots(Instant.ofEpochMilli(task.dueAt).atZone(zone).toLocalDate(), task.executionTimes, zone).maxOf { it.dueAt })
            when (ScheduledSlots.decide(slot, now, armedAt, task.claimedSlot, effectiveAt = task.effectiveAt)) {
                ScheduledSlots.Decision.DUE -> task.copy(claimedSlot = slot.key, claimedDueAt = slot.dueAt,
                    lastResult = Result.CLAIMED, lastResultAt = now, lastError = "", enabled = keepEnabled).also { claimed += it }
                ScheduledSlots.Decision.MISSED -> task.copy(claimedSlot = slot.key, claimedDueAt = slot.dueAt,
                    lastResult = Result.MISSED, lastResultAt = now, enabled = keepEnabled)
                else -> task
            }
        }
        // Persist before dispatch: after a crash a claimed slot is never sent twice.
        if (next != tasksState.value) save(next)
        claimed
    }
    private suspend fun submit(task: Task, run: Long) {
        try {
            currentCoroutineContext().ensureActive()
            // Media conversion stays off the UI/state lock; cancellation is checked again
            // immediately before submission so an edited/deleted task cannot send this result.
            val voice = if (task.kind == Kind.VOICE) prepareVoice(task) else null
            currentCoroutineContext().ensureActive()
            val ready = readyAccount()
            synchronized(lock) {
                check(isActive && run == generation && ready == task.account) { localizedChatString(R.string.wmt_account_not_ready) }
                check(tasksState.value.any { it.id == task.id && it.claimedSlot == task.claimedSlot && it.lastResult == Result.CLAIMED }) { localizedChatString(R.string.wmt_cancelled) }
                // This is the commit point for this occurrence. Do not hold the UI/state lock
                // while the host copies media or writes its database. Once submitted to the host,
                // cancellation cannot honestly promise to retract the message.
                record(task, Result.SUBMITTING, "")
            }
            currentCoroutineContext().ensureActive()
            check(isActive && run == generation && WeApi.selfWxId == task.account) { localizedChatString(R.string.wmt_account_not_ready) }
            val database = WeDatabaseApi.db
            val targets = task.talkers.ifEmpty { setOf(task.talker) }
            var completed = 0
            for (target in targets) {
                currentCoroutineContext().ensureActive()
                check(isActive && run == generation && readyAccount() == task.account && WeDatabaseApi.db === database) { "账号或数据库已切换，停止执行" }
                val accepted = when (task.kind) {
                    Kind.TEXT -> WeMessageApi.sendText(target, task.payload)
                    Kind.IMAGE -> { requireMedia(task); WeMessageApi.sendImage(target, task.mediaPath) }
                    Kind.VIDEO -> { requireMedia(task); WeMessageApi.sendVideo(target, task.mediaPath) }
                    Kind.FILE -> { requireMedia(task); WeMessageApi.sendFile(target, task.mediaPath, task.mediaPath.asPath.name) }
                    Kind.VOICE -> WeMessageApi.sendVoice(target, voice!!.first, voice.second)
                    Kind.CLEAR_HISTORY -> {
                        // Captured connection and a scheduled-time cutoff avoid deleting later arrivals.
                        database.delete("message", ScheduledHistoryClear.WHERE, ScheduledHistoryClear.arguments(target, task.claimedDueAt.takeIf { it > 0 } ?: task.dueAt))
                        withContext(Dispatchers.Main) {
                            if (isActive && run == generation && readyAccount() == task.account && WeDatabaseApi.db === database)
                                dev.ujhhgtg.wekit.features.api.core.WeConversationApi.reloadConversations()
                        }
                        true
                    }
                    Kind.HIDE_CONVERSATION -> withContext(Dispatchers.Main) {
                        check(isActive && run == generation && readyAccount() == task.account && WeDatabaseApi.db === database) { "账号已切换" }
                        dev.ujhhgtg.wekit.features.api.core.WeConversationApi.hideConversation(target)
                    }
                }
                check(accepted) { "已处理$completed/${targets.size}；当前会话拒绝执行" }
                completed++
            }
            record(task, if (task.kind in setOf(Kind.CLEAR_HISTORY, Kind.HIDE_CONVERSATION)) Result.DONE else Result.SUBMITTED, "")
        } catch (cancelled: CancellationException) { record(task, Result.CANCELLED, ""); throw cancelled }
        catch (error: Exception) { record(task, Result.FAILED, error.message.orEmpty()); WeLogger.e("ScheduledMessage", "task ${task.id} failed", error) }
    }
    private fun requireMedia(task: Task) { require(task.mediaPath.asPath.isRegularFile()) { localizedChatString(R.string.wmt_media_missing) } }
    private fun prepareVoice(task: Task): Pair<String, Int> {
        requireMedia(task)
        val duration = AudioUtils.getDurationMs(task.mediaPath)
        require(duration in 1..60_000) { localizedChatString(R.string.wmt_voice_duration) }
        val format = MediaFileTypeDetector.detectAudio(task.mediaPath.asPath)
        if (format == MediaFileTypeDetector.AudioFormat.SILK || format == MediaFileTypeDetector.AudioFormat.AMR)
            return task.mediaPath to duration.toInt()
        val target = KnownPaths.moduleRoot.resolve("scheduled-media").createDirectories().resolve("${task.id}.silk")
        require(AudioUtils.anyToSilk(task.mediaPath, target.absolutePathString())) { localizedChatString(R.string.wmt_voice_convert_failed) }
        return target.absolutePathString() to duration.toInt()
    }
    private fun record(task: Task, result: Result, error: String) = synchronized(lock) {
        save(tasksState.value.map { if (it.id == task.id && it.claimedSlot == task.claimedSlot && it.lastResult in setOf(Result.CLAIMED, Result.SUBMITTING))
            it.copy(lastResult = result, lastResultAt = System.currentTimeMillis(), lastError = error) else it })
    }
    private fun upsert(task: Task, original: Task?, ensureEditorCurrent: () -> Unit) = synchronized(lock) {
        ensureEditorCurrent()
        // A claim/cancel/delete or another editor must not be overwritten by this stale draft.
        check(tasksState.value.firstOrNull { it.id == task.id } == original) { localizedChatString(R.string.wmt_cancelled) }
        check(original?.lastResult != Result.SUBMITTING) { "消息正在提交，请等待当前提交完成" }
        save(tasksState.value.filterNot { it.id == task.id } + task)
    }
    private fun cancel(id: String) = synchronized(lock) {
        if (tasksState.value.any { it.id == id && it.lastResult == Result.SUBMITTING }) {
            showToast("消息正在提交，请等待当前提交完成")
            return@synchronized
        }
        save(tasksState.value.map { if (it.id == id) it.copy(enabled = false, lastResult = Result.CANCELLED) else it })
    }
    private fun delete(id: String) = synchronized(lock) {
        if (tasksState.value.any { it.id == id && it.lastResult == Result.SUBMITTING }) {
            showToast("消息正在提交，请等待当前提交完成")
            return@synchronized
        }
        save(tasksState.value.filterNot { it.id == id })
    }

    override fun onClick(context: ComponentActivity) = showSettings(context)

    fun showSettings(context: ComponentActivity, onClosed: () -> Unit = {}) {
        load()
        showComposeDialog(context) {
            DisposableEffect(dialog) {
                dialog.setOnDismissListener { onClosed() }
                onDispose { }
            }
            val tasks by tasksState.collectAsState()
            val running by timerState.collectAsState()
            AlertDialogContent(title = { Text(stringResource(nameRes)) }, text = {
                LazyColumn {
                    item { SegmentedColumn {
                        item { BaseWidget(title = stringResource(if (running) R.string.wmt_scheduler_running else R.string.wmt_scheduler_stopped), description = stringResource(R.string.wmt_scheduler_hint)) }
                        item { BaseWidget(title = stringResource(R.string.wmt_add_task), enabled = WeApi.selfWxId.isNotBlank(), onClick = { edit(context, null) }) }
                    } }
                    tasks.filter { it.account == WeApi.selfWxId }.forEach { task -> item(key = task.id) { SegmentedColumn(title = (task.talkers.ifEmpty { setOf(task.talker) }).joinToString()) {
                        item { BaseWidget(title = stringResource(task.kind.titleRes), description = "${task.account} · ${scheduleDescription(task)} · ${task.zone}", onClick = { edit(context, task) }) }
                        item { BaseWidget(title = stringResource(task.lastResult.titleRes), description = task.lastError.ifEmpty { task.lastResultAt.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toString() } }, isError = task.lastResult == Result.FAILED) }
                        item { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            TextButton({ cancel(task.id) }, enabled = task.lastResult != Result.SUBMITTING, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.wmt_cancel_task)) }
                            TextButton({ confirmDelete(context, task) }, enabled = task.lastResult != Result.SUBMITTING, modifier = Modifier.weight(1f), colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = androidx.compose.material3.MaterialTheme.colorScheme.error)) { Text(stringResource(R.string.wmt_delete_task)) }
                        } }
                    } } }
                }
            }, dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.dialog_close)) } })
        }
    }
    private fun confirmDelete(context: ComponentActivity, task: Task) {
        showComposeDialog(context) { AlertDialogContent(title = { Text(stringResource(R.string.wmt_delete_task)) }, text = { Text(task.talker) },
            confirmButton = { TextButton({ delete(task.id); onDismiss() }) { Text(stringResource(R.string.dialog_confirm)) } },
            dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.dialog_cancel)) } }) }
    }
    private fun scheduleDescription(task: Task): String {
        if (task.executionTimes.isEmpty()) return if (task.daily) "每天 ${task.dailyTime}" else Instant.ofEpochMilli(task.dueAt).atZone(ZoneId.of(task.zone)).toLocalDateTime().toString()
        val repeat = when (task.repeat) {
            "DAILY" -> "每天"
            "WEEKLY" -> "每周 ${task.weekdays.sorted().joinToString { if (it == 7) "周日" else "周$it" }}"
            "MONTHLY" -> "每月 ${task.monthDays.sorted().joinToString()} 日"
            else -> Instant.ofEpochMilli(task.dueAt).atZone(ZoneId.of(task.zone)).toLocalDate().toString()
        }
        return "$repeat · ${task.executionTimes.joinToString()}"
    }
    private fun edit(context: ComponentActivity, original: Task?) {
        val editorAccount = runCatching { readyAccount() }.getOrDefault("")
        if (editorAccount.isBlank() || (original != null && original.account != editorAccount)) {
            showToast(context.localizedChatString(R.string.wmt_account_not_ready)); return
        }
        val database = WeDatabaseApi.db
        val invalidated = AtomicBoolean(false)
        val editorAccountListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "login_weixin_username") invalidated.set(true)
        }
        fun ensureEditorCurrent() {
            val valid = runCatching { !invalidated.get() && WeApi.selfWxId == editorAccount &&
                WeDatabaseApi.db === database && database.rawQuery("SELECT value FROM userinfo WHERE id=2", null).use {
                    it.moveToFirst() && it.getString(0) == editorAccount
                }
            }.getOrDefault(false)
            if (!valid) invalidated.set(true)
            check(valid) { context.localizedChatString(R.string.wmt_account_not_ready) }
        }
        // Register before showing the draft, including switches away and back during a selector/SAF.
        RuntimeConfig.mmPrefs.registerOnSharedPreferenceChangeListener(editorAccountListener)
        if (runCatching { ensureEditorCurrent() }.isFailure) {
            RuntimeConfig.mmPrefs.unregisterOnSharedPreferenceChangeListener(editorAccountListener)
            showToast(context.localizedChatString(R.string.wmt_account_not_ready)); return
        }
        showComposeDialog(context) {
            DisposableEffect(dialog) {
                onDispose {
                    invalidated.set(true)
                    RuntimeConfig.mmPrefs.unregisterOnSharedPreferenceChangeListener(editorAccountListener)
                }
            }
            val now = LocalDateTime.now().plusMinutes(5)
            var targets by remember { mutableStateOf(original?.talkers?.ifEmpty { setOf(original.talker) } ?: emptySet<String>()) }
            var kind by remember { mutableStateOf(original?.kind ?: Kind.TEXT) }
            var payload by remember { mutableStateOf(original?.payload.orEmpty()) }
            var path by remember { mutableStateOf(original?.mediaPath.orEmpty()) }
            var date by remember { mutableStateOf(original?.let { Instant.ofEpochMilli(it.dueAt).atZone(ZoneId.of(it.zone)).toLocalDate().toString() } ?: now.toLocalDate().toString()) }
            var time by remember { mutableStateOf(original?.dailyTime ?: now.toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm"))) }
            var repeat by remember { mutableStateOf(original?.repeat?.takeIf { it.isNotBlank() }?.let { ScheduledCalendar.Repeat.valueOf(it) }
                ?: if (original?.daily == true) ScheduledCalendar.Repeat.DAILY else ScheduledCalendar.Repeat.ONCE) }
            var timesText by remember { mutableStateOf(original?.executionTimes?.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: time) }
            var weekDays by remember { mutableStateOf(original?.weekdays ?: setOf(1,2,3,4,5,6,7)) }
            var monthDays by remember { mutableStateOf(original?.monthDays?.sorted()?.joinToString(",") ?: "1") }
            var error by remember { mutableStateOf("") }
            var importing by remember { mutableStateOf(false) }
            val zone = original?.zone ?: ZoneId.systemDefault().id
            AlertDialogContent(title = { Text(stringResource(R.string.wmt_edit_task)) }, text = {
                LazyColumn { item { SegmentedColumn {
                    item { BaseWidget(title = stringResource(R.string.wmt_select_conversation), description = targets.joinToString().ifEmpty { stringResource(R.string.wmt_not_selected) }, enabled = !importing, onClick = {
                        error = runCatching {
                            ensureEditorCurrent()
                            selectToolContacts(context, context.localizedChatString(R.string.wmt_select_conversation), targets) { ids ->
                                error = runCatching {
                                    ensureEditorCurrent()
                                    targets = ids
                                }.exceptionOrNull()?.message.orEmpty()
                            }
                            ensureEditorCurrent()
                        }.exceptionOrNull()?.message.orEmpty()
                    }) }
                    Kind.entries.forEach { option -> item { RadioButtonWidget(title = stringResource(option.titleRes), selected = kind == option, enabled = !importing, onClick = { kind = option }) } }
                    if (kind == Kind.TEXT) item { MessageToolTextSetting(stringResource(R.string.wmt_content), payload) { payload = it } }
                    else if (kind !in setOf(Kind.CLEAR_HISTORY, Kind.HIDE_CONVERSATION)) {
                        item { MessageToolTextSetting(stringResource(R.string.wmt_media_path), path, stringResource(R.string.wmt_media_path_hint)) { path = it } }
                        item { BaseWidget(title = stringResource(R.string.wmt_pick_media), description = if (importing) stringResource(R.string.wmt_importing) else null, enabled = !importing, onClick = {
                            error = runCatching {
                                ensureEditorCurrent()
                                importing = true
                                pickMedia(context, kind, ::ensureEditorCurrent, { path = it; importing = false }, { error = it; importing = false })
                            }.exceptionOrNull()?.message.orEmpty()
                        }) }
                    }
                    ScheduledCalendar.Repeat.entries.forEach { option -> item { RadioButtonWidget(
                        title = when(option) { ScheduledCalendar.Repeat.ONCE -> "单次日期"; ScheduledCalendar.Repeat.DAILY -> "每天"; ScheduledCalendar.Repeat.WEEKLY -> "每周"; ScheduledCalendar.Repeat.MONTHLY -> "每月" },
                        selected = repeat == option, onClick = { repeat = option }) } }
                    if (repeat == ScheduledCalendar.Repeat.ONCE) item { MessageToolTextSetting(stringResource(R.string.wmt_date), date, "yyyy-MM-dd") { date = it } }
                    if (repeat == ScheduledCalendar.Repeat.WEEKLY) (1..7).forEach { day -> item { SwitchWidget(title = if(day == 7) "星期日（7）" else "星期$day", checked = day in weekDays,
                        onCheckedChange = { weekDays = if(it) weekDays + day else weekDays - day }) } }
                    if (repeat == ScheduledCalendar.Repeat.MONTHLY) item { MessageToolTextSetting("每月日期", monthDays, "1–31，逗号分隔；不存在的日期跳过") { monthDays = it } }
                    item { MessageToolTextSetting("执行时间", timesText, "可填多个，例如09:00,12:30,21:00") { timesText = it } }
                    if (kind == Kind.CLEAR_HISTORY) item { BaseWidget(title = "清空指定会话记录", description = "仅清空所选好友或群聊在该执行时间之前的本机记录；保留会话入口，时间之后的新消息保留。保存即确认按计划执行。") }
                    if (kind == Kind.HIDE_CONVERSATION) item { BaseWidget(title = "隐藏会话并保留记录", description = "从会话列表移除所选会话，不清空聊天记录。") }
                    item { BaseWidget(title = stringResource(R.string.wmt_timezone), description = zone) }
                    if (error.isNotEmpty()) item { BaseWidget(title = error, isError = true) }
                } } }
            }, confirmButton = { TextButton({
                error = runCatching {
                    ensureEditorCurrent()
                    check(!importing) { context.localizedChatString(R.string.wmt_importing) }
                    require(targets.isNotEmpty() && targets.all { it.isNotBlank() } && (kind != Kind.TEXT || payload.isNotBlank())) { context.localizedChatString(R.string.wmt_required) }
                    if (kind in setOf(Kind.IMAGE, Kind.VIDEO, Kind.FILE, Kind.VOICE)) require(path.asPath.isRegularFile()) { context.localizedChatString(R.string.wmt_media_missing) }
                    val times = ScheduledCalendar.times(timesText)
                    require(repeat != ScheduledCalendar.Repeat.WEEKLY || weekDays.isNotEmpty()) { "至少选择一个星期" }
                    val monthly = if (repeat == ScheduledCalendar.Repeat.MONTHLY) ScheduledCalendar.days(monthDays,31) else setOf(1)
                    val chosenDate = if (repeat == ScheduledCalendar.Repeat.ONCE) LocalDate.parse(date) else LocalDate.now(ZoneId.of(zone))
                    val due = chosenDate.atTime(LocalTime.parse(times.first())).atZone(ZoneId.of(zone)).toInstant().toEpochMilli()
                    require(repeat != ScheduledCalendar.Repeat.ONCE || ScheduledCalendar.slots(chosenDate,times,ZoneId.of(zone)).all { it.dueAt > System.currentTimeMillis() }) { context.localizedChatString(R.string.wmt_future_time) }
                    val task = Task(id = original?.id ?: UUID.randomUUID().toString(), account = editorAccount, talker = targets.first(), talkers = targets, kind = kind, payload = payload, mediaPath = path,
                        dueAt = due, daily = repeat == ScheduledCalendar.Repeat.DAILY, dailyTime = times.first(), zone = zone,
                        repeat = repeat.name, executionTimes = times, weekdays = weekDays, monthDays = monthly,
                        claimedSlot = original?.claimedSlot.orEmpty(), claimedDueAt = original?.claimedDueAt ?: 0L, effectiveAt = System.currentTimeMillis())
                    upsert(task, original, ::ensureEditorCurrent); onDismiss()
                }.exceptionOrNull()?.message.orEmpty()
            }, enabled = !importing) { Text(stringResource(R.string.dialog_confirm)) } }, dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.dialog_cancel)) } })
        }
    }
    private fun pickMedia(context: ComponentActivity, kind: Kind, ensureEditorCurrent: () -> Unit,
        onPicked: (String) -> Unit, onError: (String) -> Unit) {
        TransparentActivity.launch(context) {
            val launcher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri == null) { onError(""); finish(); return@registerForActivityResult }
                lifecycleScope.launch {
                    var imported: java.nio.file.Path? = null
                    try {
                        ensureEditorCurrent()
                        val file = withContext(Dispatchers.IO) {
                            ensureEditorCurrent()
                            val displayName = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                                if (cursor.moveToFirst()) cursor.getString(0) else null
                            }.orEmpty().substringAfterLast('/').substringAfterLast('\\')
                                .replace(Regex("[^A-Za-z0-9._\\u4e00-\\u9fff-]"), "_").take(120).ifBlank { "media.bin" }
                            val target = KnownPaths.moduleRoot.resolve("scheduled-media").resolve(UUID.randomUUID().toString()).createDirectories().resolve(displayName)
                            try {
                                contentResolver.openInputStream(uri)!!.use { input -> target.outputStream().use { input.copyTo(it) } }
                                ensureEditorCurrent()
                                target
                            }
                            catch (failure: Throwable) { target.deleteIfExists(); throw failure }
                        }
                        imported = file
                        ensureEditorCurrent()
                        onPicked(file.absolutePathString())
                    } catch (failure: Exception) { imported?.deleteIfExists(); onError(failure.message.orEmpty()) }
                    finally { finish() }
                }
            }
            try {
                ensureEditorCurrent()
                launcher.launch(arrayOf(when (kind) { Kind.IMAGE -> "image/*"; Kind.VOICE -> "audio/*"; Kind.VIDEO -> "video/*"; else -> "*/*" }))
            } catch (failure: Exception) { onError(failure.message.orEmpty()); finish() }
        }
    }
}
