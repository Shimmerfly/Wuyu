package dev.ujhhgtg.wekit.features.items.beautify

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.core.SwitchFeature
import dev.ujhhgtg.wekit.utils.android.isDarkMode

object BeautifyViewPressEffect : SwitchFeature() {

    override val technicalId = "美化组件按下效果"
    override val nameRes = R.string.feature_beautify_view_press_effect_name
    override val categoryIds = listOf(FeatureCategoryIds.BEAUTIFY)
    override val descriptionRes = R.string.feature_beautify_view_press_effect_description

    override fun onEnable() {
        View::class.reflekt()
            .firstMethod {
                name = "setBackgroundDrawable"
                parameters(Drawable::class)
            }
            .hookBefore {
                val view = thisObject as View
                val original = args[0] as Drawable?
                if (view.isClickable && original !is RippleDrawable) args[0] = ripple(view, original)
            }

        // XML and recycled rows often receive their background before becoming clickable.
        View::class.reflekt().firstMethod {
            name = "setClickable"
            parameters(Boolean::class.javaPrimitiveType!!)
        }.hookAfter {
            if (args[0] as Boolean) installRipple(thisObject as View)
        }
        View::class.reflekt().firstMethod { name = "onAttachedToWindow" }.hookAfter {
            installRipple(thisObject as View)
        }
    }

    private fun installRipple(view: View) {
        if (!view.isClickable || view.background is RippleDrawable) return
        view.background = ripple(view, view.background)
    }

    private fun ripple(view: View, original: Drawable?): RippleDrawable {
        val color = if (view.context.isDarkMode) 0x33FFFFFF else 0x1F000000
        val mask = original?.constantState?.newDrawable(view.resources)?.mutate()
            ?: ColorDrawable(Color.WHITE)
        return RippleDrawable(ColorStateList.valueOf(color), original, mask)
    }
}
