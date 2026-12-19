package dev.ujhhgtg.wekit.features.items.system

import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.dexMethod
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.core.SwitchFeature
import dev.ujhhgtg.wekit.wuyudex.WuyuDexBridge

object DisableShareScreenshotToast : SwitchFeature(), IResolveDex {

    override val technicalId = "禁用「转发截图」提示"
    override val nameRes = R.string.feature_disable_share_screenshot_toast_name
    override val categoryIds = listOf(FeatureCategoryIds.SYSTEM_PRIVACY)
    override val descriptionRes = R.string.feature_disable_share_screenshot_toast_description

    private val methodDisplayToast by dexMethod()

    override fun resolveDex(dexKit: WuyuDexBridge) {
        val legacy = dexKit.findMethod {
            searchPackages("com.tencent.mm.ui.feature.api.screenshot")
            matcher {
                usingEqStrings("MicroMsg.ScreenShotShareService", "showShareTongue, shareTongue already showing, reset onClick & countDown")
            }
        }
        if (legacy.isNotEmpty()) {
            check(legacy.size == 1) { "Ambiguous screenshot share prompt: $legacy" }
            methodDisplayToast.setDescriptor(legacy.single())
        } else {
            methodDisplayToast.find(dexKit) {
                searchPackages("com.tencent.mm.ui.feature.api.screenshot")
                matcher {
                    usingEqStrings("MicroMsg.ScreenShotShareService", "initImageBottomSheet, getTopActivity failed", "initImageBottomSheet, getOriImgPath not exists")
                    paramCount(2)
                    returnType("boolean")
                }
            }
        }
    }

    override fun onEnable() {
        val imageSheet = methodDisplayToast.method.returnType == Boolean::class.javaPrimitiveType
        methodDisplayToast.hookBefore {
            // A non-null config is a user-invoked image action. Suppress only automatic screenshots.
            if (!imageSheet) result = null else if (args[1] == null) result = false
        }
    }
}
