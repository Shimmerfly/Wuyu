package dev.ujhhgtg.wekit.features.items.contacts

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.ContactsSelector
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.android.showToast
import kotlinx.coroutines.*

abstract class ContactDisplayFeature : ClickableFeature() {
    override val categoryIds = listOf(FeatureCategoryIds.CONTACTS_GROUPS, FeatureCategoryIds.CONTACT_DETAILS)
    override fun onBeforeToggle(newState: Boolean, context: Context): Boolean {
        if (newState && !ContactDisplayHooks.ensureReady()) {
            showToast(context, context.localizedContactsString(R.string.contact_display_dex_pending))
            return false
        }
        return true
    }
    override fun onEnable() {
        check(ContactDisplayHooks.ensureReady()) { "联系人显示解析尚未就绪，请完成 Dex 更新并重启微信" }
        ContactDisplayHooks.refresh()
    }
    override fun onDisable() = ContactDisplayHooks.refresh()
}

object HideContactSignature : ContactDisplayFeature() {
    override val technicalId = "隐藏对方签名"
    override val nameRes = R.string.contact_display_signature_name
    override val descriptionRes = R.string.contact_display_signature_description
    override fun onClick(context: ComponentActivity) = ContactDisplaySettings.select(context, signature = true)
}

object HideContactRegion : ContactDisplayFeature() {
    override val technicalId = "隐藏地区"
    override val nameRes = R.string.contact_display_region_name
    override val descriptionRes = R.string.contact_display_region_description
    override fun onClick(context: ComponentActivity) = ContactDisplaySettings.select(context, signature = false)
}

object ModifyContactLocalName : ContactDisplayFeature() {
    override val technicalId = "修改对方名字"
    override val nameRes = R.string.contact_display_name_name
    override val descriptionRes = R.string.contact_display_name_description
    override fun onClick(context: ComponentActivity) {
        showComposeDialog(context) {
            AlertDialogContent(title = { Text(stringResource(nameRes)) },
                text = { Text(stringResource(R.string.contact_display_name_help)) },
                confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_confirm)) } })
        }
    }
}

object ContactDisplaySettings {
    fun select(context: ComponentActivity, signature: Boolean) {
        val account = WeApi.selfWxId
        CoroutineScope(Dispatchers.Main).launch {
            try {
                val people = withContext(Dispatchers.IO) { ContactDisplayStore.selectablePeople(account) }
                if (context.isFinishing || context.isDestroyed) return@launch
                check(account == WeApi.selfWxId) { context.localizedContactsString(R.string.contact_display_account_changed) }
                val profile = ContactDisplayStore.profile()
                showComposeDialog(context) {
                    ContactsSelector(stringResource(if (signature) R.string.contact_display_signature_select else R.string.contact_display_region_select),
                        people, if (signature) profile.signatures else profile.regions, onDismiss) { ids ->
                        save(context, account) { current ->
                            val normalized = ids.map(current::canonical).toSet()
                            if (signature) current.copy(signatures = normalized) else current.copy(regions = normalized)
                        }
                        onDismiss()
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                showToast(context, e.message ?: context.localizedContactsString(R.string.contact_display_load_failed))
            }
        }
    }

    private fun save(context: Context, account: String, change: (ContactDisplayProfile) -> ContactDisplayProfile): Boolean =
        try {
            ContactDisplayStore.update(account, change)
            ContactDisplayHooks.refresh()
            true
        } catch (e: IllegalStateException) {
            showToast(context, e.message ?: context.localizedContactsString(R.string.contact_display_account_changed))
            false
        }

    fun editName(context: Context, id: String, original: String) {
        val account = WeApi.selfWxId
        if (account.isBlank() || id.isBlank() || id == account) return
        val profile = ContactDisplayStore.profile()
        showComposeDialog(context) {
            var value by remember { mutableStateOf(profile.names[profile.canonical(id)] ?: original) }
            AlertDialogContent(title = { Text(stringResource(R.string.contact_display_name_name)) },
                text = {
                    Column {
                        Text(stringResource(R.string.contact_display_local_only))
                        OutlinedTextField(value = value, onValueChange = { value = it.take(128) }, singleLine = true,
                            label = { Text(stringResource(R.string.contact_display_name_name)) })
                    }
                },
                confirmButton = {
                    TextButton(enabled = value.isNotBlank(), onClick = {
                        if (save(context, account) { it.copy(names = it.names + (it.canonical(id) to value.trim())) }) onDismiss()
                    }) { Text(stringResource(R.string.dialog_confirm)) }
                },
                dismissButton = {
                    TextButton(onClick = {
                        if (save(context, account) { it.copy(names = it.names - it.canonical(id)) }) onDismiss()
                    }) { Text(stringResource(R.string.contact_display_restore_name)) }
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) }
                })
        }
    }

}
