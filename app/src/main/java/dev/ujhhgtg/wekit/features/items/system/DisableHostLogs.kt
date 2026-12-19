package dev.ujhhgtg.wekit.features.items.system

import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.dexClass
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.core.SwitchFeature
import dev.ujhhgtg.wekit.utils.TargetProcess

/** Stop the Java Xlog entry points without deleting logs or changing native appender state. */
object DisableHostLogs : SwitchFeature(), IResolveDex {
    override val technicalId = "禁止宿主Java日志"
    override val nameRes = R.string.wuyu135_disable_host_logs_name
    override val descriptionRes = R.string.wuyu135_disable_host_logs_description
    override val categoryIds = listOf(FeatureCategoryIds.SYSTEM_PRIVACY)
    override val targetProcesses = TargetProcess.entries.filterNot { it == TargetProcess.ISOLATED }.toSet()

    // Old hosts obfuscate both the facade and its per-instance wrapper. Their log
    // signatures and instance-opening call remain stable across the supported range.
    private val classLogFacade by dexClass {
        matcher { usingEqStrings("MicroMsg.SDK.Log", "] MANUFACTURER:[") }
    }
    private val classLogInstance by dexClass {
        matcher {
            methods { add {
                name = "<init>"
                invokeMethods { add {
                    name = "openLogInstance"
                    paramTypes("int", "int", "java.lang.String", "java.lang.String", "java.lang.String", "int")
                    returnType("long")
                } }
            } }
        }
    }

    override fun onEnable() {
        val classes = listOf(
            classLogFacade.clazz,
            classLogInstance.clazz,
        )
        classes.forEach { owner ->
            val writers = owner.declaredMethods.filter { method ->
                val params = method.parameterTypes
                method.returnType == Void.TYPE && params.size in 2..4 && params[0] == String::class.java &&
                    (params[1] == String::class.java || params[1] == Throwable::class.java) &&
                    (params.size == 2 || params.last() == Array<Any>::class.java)
            }
            check(writers.isNotEmpty()) { "Xlog Java writers unavailable: ${owner.name}" }
            writers.forEach { writer -> writer.hookBefore { result = null } }
        }
    }
}
