package dev.ujhhgtg.wekit.features.items.contacts

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import com.tencent.mm.ui.LauncherUI
import dev.ujhhgtg.reflekt.reflekt
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.res.stringResource
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.data.KvStore
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.api.core.WeConversationApi
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.items.message_tools.selectToolContacts
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.*
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.utils.RuntimeConfig
import dev.ujhhgtg.wekit.utils.android.showToast
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Independent account-bound display profile. No message/contact writes or server muting. */
object SecretFriends2 : ClickableFeature(), dev.ujhhgtg.wekit.features.api.core.WeDatabaseListenerApi.IInsertListener {
    override val technicalId = "密友2"
    override val nameRes = R.string.wpt_secret_name
    override val descriptionRes = R.string.wpt_secret_description
    override val categoryIds = listOf(FeatureCategoryIds.CONTACTS_GROUPS)
    private val entrySession = SecretEntrySession()
    private var entryStartedAt = 0L
    private val entryExpiry = Runnable { hideEntry() }
    val entryVisible: Boolean get() = !isEnabled || !isActive || entrySession.visible(true, currentAccount(), System.currentTimeMillis())
    fun hideEntry() {
        entrySession.close()
        handler.removeCallbacks(entryExpiry)
        dev.ujhhgtg.wekit.activity.settings.FeatureCategoryState.notifyToggleChanged()
    }
    override fun onInsert(table: String, values: android.content.ContentValues) {
        if (table != "message" || !isEnabled) return
        val current = currentAccount()
        val talker = values.getAsString("talker").orEmpty()
        val content = values.getAsString("content").orEmpty()
        val sent = values.getAsInteger("isSend") == 1
        val type = values.getAsInteger("type") ?: 0
        val time = values.getAsLong("createTime") ?: 0L
        if (!sent || type != 1 || content != "无语0417" || talker != current) return
        handler.post {
            if (current == currentAccount() && entrySession.reveal(isEnabled, current, talker, sent, type,
                    content, time, entryStartedAt, System.currentTimeMillis())) {
                handler.removeCallbacks(entryExpiry); handler.postDelayed(entryExpiry, 10 * 60_000L)
                dev.ujhhgtg.wekit.activity.settings.FeatureCategoryState.notifyToggleChanged()
                showToast("密友入口已临时显示")
            }
        }
    }
    enum class Surface(val titleRes: Int) {
        CONVERSATIONS(R.string.wpt_surface_conversations), CONTACTS(R.string.wpt_surface_contacts),
        MOMENTS(R.string.wpt_surface_moments), NOTIFICATIONS(R.string.wpt_surface_notifications)
    }
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private var boundAccount = ""
    private var diagnostic by mutableStateOf("尚未启动")
    private var receiverRegistered = false
    private var accountListenerRegistered = false
    private var chattingAccount = ""
    private var chattingTalker = ""
    private val revision = mutableIntStateOf(0)
    private val relock = Runnable { lock() }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { if (intent.action == Intent.ACTION_SCREEN_OFF) lock() }
    }
    private val accountListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "login_weixin_username") handler.post {
            hideEntry()
            if (!isActive) return@post
            clearUnlock(boundAccount); boundAccount = currentAccount(); clearUnlock(boundAccount); publishNotificationAccount(boundAccount)
            handler.removeCallbacks(relock); refresh()
        }
    }
    fun currentAccount(): String = RuntimeConfig.loggedInWxId
    private const val NOTIFICATION_ACCOUNT = "wuyu_secret2_notification_account_v1"
    private const val REVOKE_TOKEN = "wuyu_secret2_revoke_token_v1"
    @Serializable private data class NotificationAccount(val account: String, val generation: String)
    private val notificationJson = Json

    /** MAIN publishes synchronously; PUSH never opens or caches host SharedPreferences. */
    fun publishNotificationAccount(account: String) {
        revokeNotificationUnlock()
        KvStore.putString(NOTIFICATION_ACCOUNT, notificationJson.encodeToString(NotificationAccount(account, UUID.randomUUID().toString())))
    }
    /** Shared fresh-read KvStore values, not process-local preferences or cached state. */
    fun revokeNotificationUnlock() { KvStore.putString(REVOKE_TOKEN, UUID.randomUUID().toString()) }

    private fun key(account: String, field: String): String {
        val hash = MessageDigest.getInstance("SHA-256").digest(account.toByteArray()).joinToString("") { "%02x".format(it) }
        return "wuyu_secret2_${hash}_$field"
    }
    private fun key(field: String) = key(currentAccount(), field)
    var contacts: Set<String>
        get() = if (currentAccount().isBlank()) emptySet() else KvStore.getStringSetOrDef(key("contacts"), emptySet())
        set(value) { check(currentAccount().isNotBlank()); KvStore.putStringSet(key("contacts"), value); refresh() }
    fun surfaceEnabled(surface: Surface) = KvStore.getBoolOrDef(key("surface_${surface.name}"), true)
    private fun setSurface(surface: Surface, value: Boolean) { KvStore.putBool(key("surface_${surface.name}"), value); refresh() }
    private var timeoutMinutes: Int
        get() = KvStore.getIntOrDef(key("timeout"), 5).coerceIn(1, 60)
        set(value) { KvStore.putInt(key("timeout"), value.coerceIn(1, 60)); lock() }
    val hasPasscode get() = KvStore.getStringOrDef(key("digest"), "").isNotBlank()
    /** Deadline is also read in :push; screen-off and account switches revoke it. */
    fun persistedUnlocked(): Boolean = persistedUnlocked(currentAccount())
    private fun persistedUnlocked(account: String): Boolean {
        if (account.isBlank()) return false
        val token = KvStore.getStringOrDef(REVOKE_TOKEN, "")
        if (token.isBlank() || token != KvStore.getStringOrDef(key(account, "unlock_token"), "")) return false
        val until = KvStore.getLongOrDef(key(account, "unlocked_until"), 0L)
        val now = System.currentTimeMillis()
        return until > now && until - now <= 60 * 60_000L && token == KvStore.getStringOrDef(REVOKE_TOKEN, "")
    }
    val unlocked get() = isActive && boundAccount == currentAccount() && persistedUnlocked()
    fun activeContacts(surface: Surface): Set<String> =
        if (isActive && currentAccount().isNotBlank() && !unlocked && surfaceEnabled(surface)) contacts else emptySet()
    fun suppressNotification(wxId: String): Boolean {
        if (!KvStore.getBoolOrDef(technicalId, false)) return false
        val encoded = KvStore.getStringOrDef(NOTIFICATION_ACCOUNT, "")
        // No published account (including a logout) is locked, not an uninitialized-PUSH fallback.
        if (encoded.isBlank()) return true
        val snapshot = notificationJson.decodeFromString<NotificationAccount>(encoded)
        val account = snapshot.account
        if (account.isBlank()) return true
        val enabled = KvStore.getBoolOrDef(key(account, "surface_NOTIFICATIONS"), true)
        val hidden = KvStore.getStringSetOrDef(key(account, "contacts"), emptySet())
        val suppressed = enabled && !persistedUnlocked(account) && wxId in hidden
        // Account changed during predicate reads: avoid mixing one account's profile with another.
        return if (encoded != KvStore.getStringOrDef(NOTIFICATION_ACCOUNT, "")) true else suppressed
    }
    private fun clearUnlock(account: String) { if (account.isNotBlank()) KvStore.putLong(key(account, "unlocked_until"), 0L) }
    fun lock() {
        hideEntry()
        handler.removeCallbacks(relock); revokeNotificationUnlock(); clearUnlock(currentAccount())
        if (isActive && chattingAccount == currentAccount() && chattingTalker in contacts) {
            LauncherUI.getInstance()?.let { activity ->
                if (activity.currentFragmet != null) activity.reflekt().firstMethod { name = "closeChatting"; parameters(Boolean::class) }.invoke(false)
            }
        }
        if (isActive) HideContacts.closePrivateChat()
        refresh()
    }
    private fun refresh() { revision.intValue++; if (WeConversationApi.isActive) WeConversationApi.reloadConversations() }
    private fun digest(passcode: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(passcode.toCharArray(), salt, 120_000, 256)
        return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded } finally { spec.clearPassword() }
    }
    private fun decodeHex(value: String) = value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun hex(value: ByteArray) = value.joinToString("") { "%02x".format(it) }
    private fun setPasscode(value: String) {
        require(value.length in 6..128)
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        KvStore.putString(key("salt"), hex(salt)); KvStore.putString(key("digest"), hex(digest(value, salt))); lock()
    }
    private fun unlock(value: String): Boolean {
        val account = currentAccount()
        val salt = KvStore.getStringOrDef(key(account, "salt"), "")
        val expected = KvStore.getStringOrDef(key(account, "digest"), "")
        if (salt.isBlank() || expected.isBlank() || value.length !in 6..128) return false
        if (!MessageDigest.isEqual(digest(value, decodeHex(salt)), decodeHex(expected))) return false
        if (account != currentAccount()) return false
        val token = KvStore.getStringOrDef(REVOKE_TOKEN, "")
        check(token.isNotBlank()) { "隐私锁状态未初始化" }
        KvStore.putString(key(account, "unlock_token"), token)
        KvStore.putLong(key(account, "unlocked_until"), System.currentTimeMillis() + timeoutMinutes * 60_000L)
        handler.removeCallbacks(relock); handler.postDelayed(relock, timeoutMinutes * 60_000L); refresh()
        return true
    }
    override fun onEnable() {
        entryStartedAt = System.currentTimeMillis(); hideEntry()
        diagnostic = "正在检查共享隐私过滤引擎"
        if (!HideContacts.dexDelegates.all { !it.getDescriptorString().isNullOrBlank() }) {
            diagnostic = "隐藏联系人解析缓存未就绪；请完成解析后重启微信"
            error(diagnostic)
        }
        if (HideContacts.isEnabled) HideContacts.applyToggle(false)
        boundAccount = currentAccount(); clearUnlock(boundAccount); publishNotificationAccount(boundAccount)
        // Resolve our own required hook before installing external listeners or the shared engine.
        LauncherUI::class.reflekt().firstMethod { name = "startChatting"; parameters(String::class, Bundle::class, Boolean::class) }.hookAfter {
            chattingAccount = currentAccount(); chattingTalker = args[0] as String
        }
        // Current WeChat writes through WCDB compat; the shared legacy listener alone misses it.
        val compatDatabase = runCatching { Class.forName("com.tencent.wcdb.compat.SQLiteDatabase", false,
            dev.ujhhgtg.wekit.utils.reflection.ClassLoaders.HOST) }.getOrNull()
        compatDatabase?.reflekt()?.firstMethod {
            name = "insertWithOnConflict"
            parameters(String::class, String::class, android.content.ContentValues::class, Int::class)
        }?.hookAfter {
            if (args[0] != "message" || (result as Long) < 0L) return@hookAfter
            val values = args[2] as? android.content.ContentValues ?: return@hookAfter
            onInsert("message", values)
        }
        HideContacts.enable()
        if (!HideContacts.isActive) {
            HideContacts.cleanupPrivacyEngine()
            diagnostic = "隐私显示过滤初始化失败；请检查解析与功能日志"
            error(diagnostic)
        }
        try {
            HostInfo.application.registerReceiver(receiver, IntentFilter(Intent.ACTION_SCREEN_OFF)); receiverRegistered = true
            RuntimeConfig.mmPrefs.registerOnSharedPreferenceChangeListener(accountListener); accountListenerRegistered = true
        } catch (error: Exception) {
            cleanup(); throw error
        }
        dev.ujhhgtg.wekit.features.api.core.WeDatabaseListenerApi.addListener(this)
        diagnostic = "共享过滤引擎已运行；入口默认隐藏，给自己发送口令后临时显示"
        refresh()
    }
    private fun cleanup() {
        dev.ujhhgtg.wekit.features.api.core.WeDatabaseListenerApi.removeListener(this)
        hideEntry()
        handler.removeCallbacks(relock); revokeNotificationUnlock(); clearUnlock(boundAccount); boundAccount = ""; chattingAccount = ""; chattingTalker = ""
        if (receiverRegistered) { HostInfo.application.unregisterReceiver(receiver); receiverRegistered = false }
        if (accountListenerRegistered) { RuntimeConfig.mmPrefs.unregisterOnSharedPreferenceChangeListener(accountListener); accountListenerRegistered = false }
        if (!HideContacts.isEnabled) HideContacts.disable()
    }
    override fun onDisable() { cleanup(); diagnostic = "已停止"; refresh() }
    override fun onClick(context: ComponentActivity) {
        if (!entryVisible) return
        if (currentAccount().isBlank()) { showToast(context.getString(R.string.wpt_account_required)); return }
        if (hasPasscode && !persistedUnlocked()) { passcodeDialog(context, false) { settings(context) }; return }
        settings(context)
    }
    private fun passcodeDialog(context: ComponentActivity, create: Boolean, done: () -> Unit = {}) {
        val account = currentAccount()
        showComposeDialog(context) {
            var value by remember { mutableStateOf("") }; var repeated by remember { mutableStateOf("") }
            var error by remember { mutableStateOf(false) }
            AlertDialogContent(title = { Text(stringResource(if (create) R.string.wpt_set_passcode else R.string.wpt_unlock)) }, text = {
                Column {
                    OutlinedTextField(value, { value = it; error = false }, singleLine = true, visualTransformation = PasswordVisualTransformation(), label = { Text(stringResource(R.string.wpt_passcode_hint)) })
                    if (create) OutlinedTextField(repeated, { repeated = it; error = false }, singleLine = true, visualTransformation = PasswordVisualTransformation(), label = { Text(stringResource(R.string.wpt_repeat_passcode)) })
                    if (error) Text(stringResource(R.string.wpt_passcode_error))
                }
            }, confirmButton = { TextButton({
                if (account != currentAccount() || (create && ((hasPasscode && !persistedUnlocked()) || value.length !in 6..128 || value != repeated))) error = true
                else if (create) { setPasscode(value); value = ""; repeated = ""; onDismiss(); done() }
                else if (unlock(value)) { value = ""; onDismiss(); done() } else error = true
            }) { Text(stringResource(R.string.dialog_confirm)) } }, dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.dialog_cancel)) } })
        }
    }
    private fun settings(context: ComponentActivity) {
        val account = currentAccount()
        fun mayEdit() = account == currentAccount() && (!hasPasscode || persistedUnlocked())
        showComposeDialog(context) {
            DisposableEffect(dialog) { onDispose { if (isEnabled) { hideEntry(); lock() } } }
            val change = revision.intValue
            AlertDialogContent(title = { Text(stringResource(nameRes)) }, text = {
                LazyColumn {
                    item { SegmentedColumn(title = stringResource(R.string.wpt_privacy_status)) {
                        item { BaseWidget(title = stringResource(if (isActive) R.string.wpt_active else R.string.wpt_inactive), description = stringResource(R.string.wpt_secret_notice) + "\n" + diagnostic + "\n给微信自己发送 无语0417 可临时显示入口；退出后入口再次隐藏，保护继续运行。") }
                        item { BaseWidget(title = stringResource(if (unlocked) R.string.wpt_unlocked else R.string.wpt_locked), description = stringResource(R.string.wpt_relock_notice)) }
                        item { BaseWidget(title = stringResource(R.string.wpt_set_passcode), description = stringResource(if (hasPasscode) R.string.wpt_passcode_set else R.string.wpt_passcode_missing), enabled = account == currentAccount() && (!hasPasscode || persistedUnlocked()), onClick = { if (mayEdit()) passcodeDialog(context, true) }) }
                        item { BaseWidget(title = stringResource(R.string.wpt_unlock), enabled = isActive && hasPasscode && !unlocked, onClick = { if (account == currentAccount()) passcodeDialog(context, false) }) }
                        item { BaseWidget(title = stringResource(R.string.wpt_lock_now), enabled = unlocked, onClick = { if (account == currentAccount()) lock(); onDismiss() }) }
                    } }
                    item { SegmentedColumn(title = stringResource(R.string.wpt_profile)) {
                        item { BaseWidget(title = stringResource(R.string.wpt_select_contacts), description = stringResource(R.string.wpt_selected_count, contacts.size), enabled = WeDatabaseApi.isReady && mayEdit(), onClick = {
                            if (!WeDatabaseApi.isReady || !mayEdit()) return@BaseWidget
                            selectToolContacts(context, context.getString(R.string.wpt_select_contacts), contacts, includeHistory = true) { if (account == currentAccount() && (!hasPasscode || persistedUnlocked())) contacts = it }
                        }) }
                        Surface.entries.forEach { surface -> item { SwitchWidget(title = stringResource(surface.titleRes), checked = surfaceEnabled(surface), enabled = account == currentAccount() && (!hasPasscode || persistedUnlocked()), onCheckedChange = { if (mayEdit()) setSurface(surface, it) }) } }
                        item { IntNumberPickerWidget(title = stringResource(R.string.wpt_timeout), value = timeoutMinutes, startInt = 1, endInt = 60, valueSuffix = stringResource(R.string.wpt_minutes), enabled = mayEdit(), onValueChange = { if (mayEdit()) timeoutMinutes = it }) }
                    } }
                }
            }, dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.dialog_close)) } })
        }
    }
}
