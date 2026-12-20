package dev.ujhhgtg.wekit.features.items.moments

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import dev.ujhhgtg.reflekt.utils.toClassOrNull
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.api.ui.WeStartActivityApi
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.core.SwitchFeature
import dev.ujhhgtg.wekit.features.items.system.NativeExperimentSettings
import dev.ujhhgtg.wekit.utils.HookParam
import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.utils.android.showToast

object DisableMomentsFolding : SwitchFeature(), WeStartActivityApi.IStartActivityListener {
    override val technicalId = "禁用朋友圈折叠"
    override val nameRes = R.string.wuyu138_moments_unfold_name
    override val descriptionRes = R.string.wuyu138_moments_unfold_description
    override val categoryIds = listOf(FeatureCategoryIds.MOMENTS)

    private const val NEW_TIMELINE = "com.tencent.mm.plugin.sns.ui.improve.ImproveSnsTimelineUI"
    private const val LEGACY_TIMELINE = "com.tencent.mm.plugin.sns.ui.SnsTimeLineUI"
    private var notified = false

    // Some builds keep a deprecated empty Activity class after removing its manifest entry.
    // Resolve the explicit component as the host itself, without MATCH_DISABLED_COMPONENTS.
    private fun legacyTarget(): ComponentName? {
        val target = ComponentName(HostInfo.packageName, LEGACY_TIMELINE)
        val info = HostInfo.application.packageManager.resolveActivity(Intent().setComponent(target), 0)
            ?.activityInfo ?: return null
        if (!info.enabled || !info.applicationInfo.enabled || info.name != target.className ||
            info.packageName != target.packageName) return null
        val type = LEGACY_TIMELINE.toClassOrNull() ?: return null
        if (!Activity::class.java.isAssignableFrom(type) || type.declaredMethods.isEmpty()) return null
        return target
    }

    @Volatile
    var requestUnfoldedFeed = false
        private set

    override fun onEnable() {
        requestUnfoldedFeed = legacyTarget() == null
        notified = false
        WeStartActivityApi.addListener(this)
    }

    override fun onDisable() {
        WeStartActivityApi.removeListener(this)
        requestUnfoldedFeed = false
    }

    override fun onStartActivity(param: HookParam, intent: Intent) {
        val component = intent.component ?: return
        if (component.packageName != HostInfo.packageName || component.className != NEW_TIMELINE) return
        val target = legacyTarget()
        requestUnfoldedFeed = target == null
        if (target != null) {
            intent.component = target
        } else if (!notified) {
            notified = true
            val message = if (NativeExperimentSettings.isActive) R.string.wuyu138_moments_compat
                else R.string.wuyu138_legacy_timeline_missing
            val app = HostInfo.application
            showToast(app, app.getString(message))
        }
    }
}
