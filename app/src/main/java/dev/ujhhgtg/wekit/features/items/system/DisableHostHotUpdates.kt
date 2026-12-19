package dev.ujhhgtg.wekit.features.items.system

import android.content.ComponentName
import android.content.pm.PackageManager
import com.tencent.tinker.loader.shareutil.ShareTinkerInternals
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.data.KvStore
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.core.SwitchFeature
import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.utils.WeLogger

object DisableHostHotUpdates : SwitchFeature() {

    override val technicalId = "禁用微信热更新"
    override val nameRes = R.string.feature_disable_host_hot_updates_name
    override val categoryIds = listOf(FeatureCategoryIds.SYSTEM_PRIVACY)
    override val descriptionRes = R.string.feature_disable_host_hot_updates_description

    private val componentNames = listOf(
        "com.tencent.tinker.lib.service.TinkerPatchForeService",
        "com.tencent.tinker.lib.service.TinkerPatchService",
        $$"com.tencent.tinker.lib.service.TinkerPatchService$InnerService",
        "com.tencent.tinker.lib.service.DefaultTinkerResultService",
    )

    override fun onEnable() {
        // The running ClassLoader can still refer to these files. Deleting tinker here used to
        // both block the UI and invalidate the resolver's inputs without unloading the patch.
        val gates = ShareTinkerInternals::class.java.declaredMethods.filter {
            it.name.startsWith("isTinkerEnabled") && it.returnType == Boolean::class.javaPrimitiveType
        }
        check(gates.isNotEmpty()) { "Tinker enable gates are unavailable" }
        gates.forEach { it.hookBefore { result = false } }
        try {
            disablePatchServices()
        } catch (error: Exception) {
            runCatching { restorePatchServices() }.onFailure { error.addSuppressed(it) }
            throw error
        }
    }

    override fun onDisable() {
        restorePatchServices()
    }

    @Suppress("DEPRECATION")
    private fun disablePatchServices() {
        val application = HostInfo.application
        val manager = application.packageManager
        var installed = 0
        componentNames.forEach { name ->
            val component = ComponentName(application, name)
            try {
                manager.getServiceInfo(component, PackageManager.MATCH_DISABLED_COMPONENTS)
            } catch (_: PackageManager.NameNotFoundException) {
                return@forEach // Not every host version declares all four services.
            }
            installed++
            val key = "$STATE_PREFIX$name"
            // Keep the original across process restarts while this option stays enabled.
            if (!KvStore.contains(key)) KvStore.putInt(key, manager.getComponentEnabledSetting(component))
            manager.setComponentEnabledSetting(component, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        }
        WeLogger.i(TAG, "blocked $installed patch services; loaded patch files retained")
    }

    private fun restorePatchServices() {
        val application = HostInfo.application
        val manager = application.packageManager
        var failure: Exception? = null
        componentNames.forEach { name ->
            val key = "$STATE_PREFIX$name"
            if (!KvStore.contains(key)) return@forEach
            try {
                val original = KvStore.getIntOrDef(key, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
                manager.setComponentEnabledSetting(ComponentName(application, name), original, PackageManager.DONT_KILL_APP)
                KvStore.remove(key)
            } catch (error: Exception) {
                WeLogger.e(TAG, "could not restore patch service $name", error)
                if (failure == null) failure = error else failure!!.addSuppressed(error)
            }
        }
        failure?.let { throw it }
    }

    private const val TAG = "DisableHostHotUpdates"
    private const val STATE_PREFIX = "wuyu_tinker_component_before_"
}
