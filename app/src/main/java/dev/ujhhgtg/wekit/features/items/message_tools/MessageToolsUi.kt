package dev.ujhhgtg.wekit.features.items.message_tools

import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.api.core.models.IWeContact
import dev.ujhhgtg.wekit.ui.content.ContactsSelector
import dev.ujhhgtg.wekit.ui.content.m3.TextFieldDialogWidget
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import java.util.WeakHashMap

data class HistoryConversation(override val wxId: String, override val nickname: String,
    override val avatarUrl: String) : IWeContact { override val displayName get() = nickname }

/** Every caller owns an instance, so restoration only touches its own changes. */
class FilteredViewState {
    private data class Saved(val visibility: Int, val width: Int?, val height: Int?)
    private val saved = WeakHashMap<View, Saved>()
    fun hide(view: View) {
        if (!saved.containsKey(view)) saved[view] = Saved(view.visibility, view.layoutParams?.width, view.layoutParams?.height)
        if (view.visibility != View.GONE) view.visibility = View.GONE
        view.layoutParams?.let { params -> if (params.height != 0) { params.height = 0; view.layoutParams = params } }
    }
    fun restore(view: View) {
        val state = saved.remove(view) ?: return
        view.visibility = state.visibility
        view.layoutParams?.let { params ->
            state.width?.let { params.width = it }; state.height?.let { params.height = it }
            view.layoutParams = params
        }
    }
    fun restoreAll() { saved.keys.toList().forEach(::restore) }
}

@Composable
fun MessageToolTextSetting(title: String, value: String, hint: String = "", onChange: (String) -> Unit) {
    TextFieldDialogWidget(title = title, value = value, onValueChange = onChange, dialogTitle = title,
        confirmLabel = stringResource(R.string.dialog_confirm), dismissLabel = stringResource(R.string.dialog_cancel),
        valueHint = hint, singleLine = false)
}

fun selectToolContacts(context: ComponentActivity, title: String, selected: Set<String> = emptySet(),
    friendsOnly: Boolean = false, includeHistory: Boolean = false, onSelected: (Set<String>) -> Unit) {
    val known: List<IWeContact> = if (friendsOnly) WeDatabaseApi.getFriends()
        else WeDatabaseApi.getFriends() + WeDatabaseApi.getGroups() + WeDatabaseApi.getOfficialAccounts()
    val knownIds = known.mapTo(HashSet()) { it.wxId }
    val contacts = if (includeHistory) known + WeDatabaseApi.getLastMessageTimes().keys.filterNot { it in knownIds }.map { id ->
        HistoryConversation(id, WeDatabaseApi.getDisplayName(id).ifBlank { id }, WeDatabaseApi.getAvatarUrl(id))
    } else known
    showComposeDialog(context) {
        ContactsSelector(title, contacts, selected, onDismiss) { ids -> onSelected(ids); onDismiss() }
    }
}
