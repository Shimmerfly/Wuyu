package dev.ujhhgtg.wekit.features.items.chat

import dev.ujhhgtg.wekit.features.core.SwitchFeature

/** Keep the original technical ID and stored switch while exposing three exclusive choices. */
object RecallModeSelection {
    fun select(selected: SwitchFeature) {
        listOf(AntiMessageRecall, AntiMessageRecall2, AntiMessageRecall3).forEach {
            if (it !== selected) it.applyToggle(false)
        }
    }
}
