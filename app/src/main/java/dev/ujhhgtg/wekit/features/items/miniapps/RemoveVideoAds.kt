package dev.ujhhgtg.wekit.features.items.miniapps

import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.dexMethod
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.core.SwitchFeature
import dev.ujhhgtg.wekit.utils.TargetProcess
import dev.ujhhgtg.wekit.utils.WeLogger

object RemoveVideoAds : SwitchFeature(), IResolveDex {
    override val technicalId = "移除视频广告"
    override val nameRes = R.string.feature_remove_video_ads_name
    override val categoryIds = listOf(FeatureCategoryIds.MINIAPPS)
    override val descriptionRes = R.string.wuyu135_remove_video_ads_description
    override val targetProcesses = setOf(TargetProcess.MAIN, TargetProcess.APPBRAND)

    @Volatile var scriptStatus = "尚未载入小程序视频脚本"
        private set
    private val candidates = setOf("WAServiceMainContext.js", "WAService.js", "WAAppAd.js", "WAGameAd.js")
    private fun isCandidate(path: String) = path.substringAfterLast('/') in candidates

    private val methodInjectLibScript by dexMethod {
        matcher {
            // Host utility and runtime packages may both be minified.
            usingEqStrings("MicroMsg.JsValidationInjector", "hy: injecting file %s")
            paramTypes(null, null, "java.lang.String", "java.lang.String", "java.lang.String",
                "int", "java.lang.String", null, null)
            returnType = "void"
        }
    }
    private val methodPkgReaderFile by dexMethod(allowFailure = true) {
        searchPackages("com.tencent.mm.plugin.appbrand.appcache")
        matcher {
            paramTypes("java.lang.String")
            returnType("android.content.res.AssetFileDescriptor")
            declaredClass { usingEqStrings("PkgReader[%d] [%s]") }
        }
    }
    private val methodAssetReaderFile by dexMethod(allowFailure = true) {
        searchPackages("com.tencent.mm.plugin.appbrand.appcache")
        matcher {
            paramTypes("java.lang.String")
            returnType("android.content.res.AssetFileDescriptor")
            declaredClass { usingEqStrings("AssetReader[%d][%s]") }
        }
    }

    override fun onEnable() {
        val params = methodInjectLibScript.method.parameterTypes
        check(params.size > 6 && params[2] == String::class.java && params[6] == String::class.java) {
            "Miniapp script injection signature changed"
        }
        listOf(methodPkgReaderFile, methodAssetReaderFile).filterNot { it.isPlaceholder }.forEach { reader ->
            reader.hookBefore {
                val path = args.getOrNull(0) as? String ?: return@hookBefore
                if (isCandidate(path)) result = null // Host falls back from FD loading to its text reader.
            }
        }
        methodInjectLibScript.hookBefore {
            val path = args.getOrNull(2) as? String ?: return@hookBefore
            if (!isCandidate(path)) return@hookBefore
            val script = args.getOrNull(6) as? String ?: return@hookBefore
            val patched = AdVideoScriptPatch.patch(script)
            if (patched == null) {
                scriptStatus = "当前脚本缺少已核实的广告播放器结构；已保留原文"
                WeLogger.w("RemoveVideoAds", scriptStatus)
            } else {
                args[6] = patched
                scriptStatus = "已限定到 scene=ad 的视频播放器"
            }
        }
    }

    override fun onDisable() {
        scriptStatus = "已停止注入；已打开的小程序需关闭后重开"
    }
}
