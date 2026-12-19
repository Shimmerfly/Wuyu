package dev.ujhhgtg.wekit.features.items.system

import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.dexMethod
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.core.SwitchFeature

/** Text Status viewing reports only; unrelated to chat read state or tracking pixels. */
object DisableStatusReadReport : SwitchFeature(), IResolveDex {
    override val technicalId = "禁止状态已读上报"
    override val nameRes = R.string.wuyu135_status_read_report_name
    override val descriptionRes = R.string.wuyu135_status_read_report_description
    override val categoryIds = listOf(FeatureCategoryIds.SYSTEM_PRIVACY)

    private val methodReportStatusRead by dexMethod(allowFailure = true) {
        matcher {
            paramTypes("java.lang.String", "java.lang.String")
            returnType("void")
            usingEqStrings("MicroMsg.TextStatus.StatusInfoAffStorage", "reportStatusReadToBackend: disabled by expt, ")
        }
    }

    override fun onEnable() {
        check(!methodReportStatusRead.isPlaceholder) { "This host has no supported Text Status read-report entry" }
        // Stop before the host's deduplication set and async callback are created.
        methodReportStatusRead.hookBefore { result = null }
    }
}
