package dev.ujhhgtg.wekit.features.items.system

import android.view.Window
import android.view.WindowManager
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.core.SwitchFeature
import dev.ujhhgtg.wekit.utils.android.getTopMostActivity
import java.util.WeakHashMap

object DisableHighBrightness : SwitchFeature() {

    override val technicalId = "禁止屏幕高亮度"
    override val nameRes = R.string.feature_disable_high_brightness_name
    override val categoryIds = listOf(FeatureCategoryIds.SYSTEM_PRIVACY)
    override val descriptionRes = R.string.feature_disable_high_brightness_description
    private val requestedBrightness = WeakHashMap<Window, Float>()

    override fun onEnable() {
        Window::class.java.getDeclaredMethod("setAttributes", WindowManager.LayoutParams::class.java)
            .hookBefore {
                val window = thisObject as? Window ?: return@hookBefore
                val original = args[0] as? WindowManager.LayoutParams ?: return@hookBefore
                synchronized(requestedBrightness) { requestedBrightness[window] = original.screenBrightness }
                if (original.screenBrightness >= 0.5f) {
                    // Callers often retain LayoutParams. Do not overwrite their requested value.
                    args[0] = WindowManager.LayoutParams().apply {
                        copyFrom(original)
                        screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    }
                }
            }
        getTopMostActivity()?.window?.let { window ->
            window.attributes = WindowManager.LayoutParams().apply { copyFrom(window.attributes) }
        }
    }

    override fun onDisable() {
        val restore = synchronized(requestedBrightness) { requestedBrightness.toMap().also { requestedBrightness.clear() } }
        restore.forEach { (window, brightness) ->
            if (window.decorView.isAttachedToWindow && window.attributes.screenBrightness == WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) {
                window.attributes = WindowManager.LayoutParams().apply {
                    copyFrom(window.attributes)
                    screenBrightness = brightness
                }
            }
        }
    }
}
