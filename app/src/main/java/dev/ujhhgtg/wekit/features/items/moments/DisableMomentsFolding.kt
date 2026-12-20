package dev.ujhhgtg.wekit.features.items.moments

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import dev.ujhhgtg.reflekt.utils.toClassOrNull
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.api.ui.WeStartActivityApi
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.core.SwitchFeature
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

    private fun hasLegacyTimeline(): Boolean = LEGACY_TIMELINE.toClassOrNull() != null

    override fun onBeforeToggle(newState: Boolean, context: Context): Boolean {
        if (newState && !hasLegacyTimeline()) {
            showToast(context, context.getString(R.string.wuyu138_legacy_timeline_missing))
            return false
        }
        return true
    }

    override fun onEnable() {
        if (!hasLegacyTimeline()) {
            applyToggle(false)
            return
        }
        WeStartActivityApi.addListener(this)
    }

    override fun onDisable() {
        WeStartActivityApi.removeListener(this)
    }

    override fun onStartActivity(param: HookParam, intent: Intent) {
        val component = intent.component ?: return
        if (component.packageName == HostInfo.packageName && component.className == NEW_TIMELINE) {
            intent.component = ComponentName(HostInfo.packageName, LEGACY_TIMELINE)
        }
    }
}
