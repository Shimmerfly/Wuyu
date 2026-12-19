package dev.ujhhgtg.wekit.features.api.net

import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.dexMethod
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.core.ApiFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds

object WeNetSceneApi : ApiFeature(), IResolveDex {

    override val technicalId = "NetScene 服务"
    override val nameRes = R.string.feature_we_net_scene_api_name
    override val categoryIds = listOf(FeatureCategoryIds.API)
    override val descriptionRes = R.string.feature_we_net_scene_api_description

    fun sendNetScene(netScene: Any) {
        check(sendNetSceneAccepted(netScene)) { "微信未接受网络请求" }
    }

    /** True is queue acceptance (or completion of a void submission), never server success. */
    fun sendNetSceneAccepted(netScene: Any): Boolean {
        val queue = WeDatabaseApi.classMmKernel.clazz.reflekt()
            .firstMethod {
                returnType = methodAddNetSceneToQueue.method.declaringClass
            }.invokeStatic()!!
        val method = methodAddNetSceneToQueue.method
        require(method.returnType == Boolean::class.javaPrimitiveType || method.returnType == Void.TYPE) {
            "Unsupported NetScene queue return type"
        }
        val result = method.invoke(queue, netScene, 0)
        return if (method.returnType == Void.TYPE) true else result == true
    }

    val methodAddNetSceneToQueue by dexMethod {
        matcher {
            usingEqStrings("MicroMsg.NetSceneQueue", "forbid in waiting: type=", "forbid in running: type=")
        }
    }
}
