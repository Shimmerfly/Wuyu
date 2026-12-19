package dev.ujhhgtg.wekit.features.items.home_screen_menu

import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.api.core.WeConversationApi
import dev.ujhhgtg.wekit.features.api.ui.WeHomeScreenPopupMenuApi
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.core.SwitchFeature
import dev.ujhhgtg.wekit.ui.utils.MarkChatReadIcon
import dev.ujhhgtg.wekit.utils.HookParam
import dev.ujhhgtg.wekit.utils.android.showToast
import dev.ujhhgtg.wekit.utils.android.showToastSuspend
import dev.ujhhgtg.wekit.features.api.core.WeApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.CancellationException

object MarkAllAsRead : SwitchFeature(), WeHomeScreenPopupMenuApi.IMenuItemsProvider {
    private var tasks = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val technicalId = "清空未读"
    override val nameRes = R.string.feature_mark_all_as_read_name
    override val categoryIds = listOf(FeatureCategoryIds.HOME_SCREEN_MENU)
    override val descriptionRes = R.string.feature_mark_all_as_read_description

    override fun onEnable() {
        tasks = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        WeHomeScreenPopupMenuApi.addProvider(this)
    }

    override fun onDisable() {
        tasks.cancel()
        WeHomeScreenPopupMenuApi.removeProvider(this)
    }

    override fun getMenuItems(param: HookParam): List<WeHomeScreenPopupMenuApi.MenuItem> {
        return listOf(
            WeHomeScreenPopupMenuApi.MenuItem(
                777012, localizedHomeMenuString(R.string.home_menu_mark_all_read), MarkChatReadIcon
            ) {
                val account = WeApi.selfWxId
                tasks.launch {
                    if (!isActive || WeApi.selfWxId != account) return@launch
                    runCatching { WeConversationApi.markAllAsRead { this.isActive && this@MarkAllAsRead.isActive && isEnabled } }
                        .onSuccess { showToastSuspend("清空未读：成功 ${it.succeeded} / ${it.total}，失败 ${it.total - it.succeeded}") }
                        .onFailure { if (it is CancellationException) throw it; showToastSuspend("清空未读失败：${it.message ?: it.javaClass.simpleName}") }
                }
            }
        )
    }
}
