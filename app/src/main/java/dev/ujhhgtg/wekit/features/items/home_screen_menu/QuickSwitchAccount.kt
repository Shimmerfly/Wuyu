package dev.ujhhgtg.wekit.features.items.home_screen_menu

import android.app.Activity
import android.content.Intent
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.api.ui.WeHomeScreenPopupMenuApi
import dev.ujhhgtg.wekit.features.core.SwitchFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.ui.utils.ExtensionIcon
import dev.ujhhgtg.wekit.utils.HookParam
import dev.ujhhgtg.wekit.utils.android.getTopMostActivity
import dev.ujhhgtg.wekit.utils.android.showToast
import dev.ujhhgtg.wekit.utils.reflection.ClassLoaders

object QuickSwitchAccount : SwitchFeature(), WeHomeScreenPopupMenuApi.IMenuItemsProvider {
    override val technicalId = "快速切换账号"
    override val nameRes = R.string.wuyu135_switch_account_name
    override val descriptionRes = R.string.wuyu135_switch_account_description
    override val categoryIds = listOf(FeatureCategoryIds.HOME_SCREEN_MENU)
    private const val TARGET = "com.tencent.mm.plugin.setting.ui.setting.SettingsSwitchAccountUI"
    override fun onEnable() {
        // 8.0.65/80 native initView reads key_scene=0 for an already logged-in account.
        require(Activity::class.java.isAssignableFrom(ClassLoaders.HOST.loadClass(TARGET)))
        WeHomeScreenPopupMenuApi.addProvider(this)
    }
    override fun onDisable() = WeHomeScreenPopupMenuApi.removeProvider(this)
    override fun getMenuItems(param: HookParam) = listOf(
        WeHomeScreenPopupMenuApi.MenuItem(777136, "切换微信账号", ExtensionIcon) {
            val activity = getTopMostActivity() ?: return@MenuItem
            runCatching { activity.startActivity(Intent().setClassName(activity.packageName, TARGET).putExtra("key_scene", 0)) }
                .onFailure { showToast(activity, "打开原生账号切换页失败：${it.javaClass.simpleName}") }
        }
    )
}
