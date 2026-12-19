package dev.ujhhgtg.wekit.features.items.system

import dev.ujhhgtg.wekit.wuyudex.WuyuDexBridge
import dev.ujhhgtg.wekit.wuyudex.result.MethodData

internal object NativeExperimentReads {
    fun normal(dex: WuyuDexBridge): MethodData = dex.findMethod {
        matcher {
            returnType = "java.lang.String"
            paramTypes("java.lang.String", "java.lang.String", "boolean")
            usingEqStrings("V2GetExpt result[%s] exptId[%d] key[%s] defStr[%s] cost[%d]")
        }
    }.single()

    fun multi(dex: WuyuDexBridge): MethodData = dex.findMethod {
        matcher {
            returnType = "java.lang.String"
            paramTypes("java.lang.String", "java.lang.String", "boolean", "boolean")
            usingEqStrings("V2GetMulitExpt result[%s] key[%s] def[%s] cost[%d] hadReport[%b %b] exptId[%d]")
        }
    }.single()
}
