package dev.ujhhgtg.wekit.features.items.batch

import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.core.WeConversationApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.ui.content.ContactsSelector
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.android.showToast
import dev.ujhhgtg.wekit.utils.android.showToastSuspend
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object BatchMarkAsRead : ClickableFeature() {

    override val technicalId = "批量标为已读"
    override val nameRes = R.string.feature_batch_mark_as_read_name
    override val categoryIds = listOf(FeatureCategoryIds.BATCH)
    override val descriptionRes = R.string.feature_batch_mark_as_read_description

    private const val TAG = "BatchMarkAsRead"

    override val noSwitchWidget = true

    override fun onClick(context: ComponentActivity) {
        val account = WeApi.selfWxId
        val database = WeDatabaseApi.db
        context.lifecycleScope.launch {
        try {
        val contacts = withContext(Dispatchers.IO) { WeDatabaseApi.getFriends() + WeDatabaseApi.getGroups() }
        if (account != WeApi.selfWxId || WeDatabaseApi.db !== database) return@launch
        showComposeDialog(context) {
            ContactsSelector(
                title = context.localizedBatchString(R.string.batch_mark_read_select),
                contacts = contacts,
                initialSelectedWxIds = emptySet(),
                onDismiss = onDismiss,
                onConfirm = { selectedWxIds ->
                    if (selectedWxIds.isEmpty()) {
                        showToast(context.localizedBatchString(R.string.batch_select_at_least_one_conversation))
                        return@ContactsSelector
                    }

                    onDismiss()
                    if (account != WeApi.selfWxId || WeDatabaseApi.db !== database) {
                        showToast("账号已变化，请重新选择")
                        return@ContactsSelector
                    }
                    context.lifecycleScope.launch { markAsRead(selectedWxIds, account, database) }
                }
            )
        }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { showToastSuspend("读取会话失败：${error.javaClass.simpleName}") }
        }
    }

    private suspend fun markAsRead(wxIds: Set<String>, account: String, database: Any) {
        // These are local DB writes (no server CGI), so no rate-limit pacing is needed.
        try { withContext(Dispatchers.IO) {
            var succeeded = 0
            wxIds.forEach { wxId ->
                currentCoroutineContext().ensureActive()
                check(account == WeApi.selfWxId && WeDatabaseApi.db === database) { "账号已变化，已停止" }
                runCatching { if (WeConversationApi.markAsRead(wxId)) succeeded++ }
                    .onFailure { WeLogger.e(TAG, "failed to mark $wxId as read", it) }
            }
            if (account == WeApi.selfWxId && WeDatabaseApi.db === database) WeConversationApi.reloadConversations()
            showToastSuspend(
                "标为已读：成功 $succeeded / ${wxIds.size}，失败 ${wxIds.size - succeeded}",
            )
        } } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { showToastSuspend("标为已读未完成：${error.message ?: error.javaClass.simpleName}") }
    }
}
