package dev.ujhhgtg.wekit.features.items.chat

import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.api.core.WeXmlParserApi
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.core.SwitchFeature
import dev.ujhhgtg.wekit.utils.HookParam

object AntiMessageRecall2 : SwitchFeature(), WeXmlParserApi.IAfterParseListener {
    override val technicalId = "防撤回2"
    override val nameRes = R.string.wuyu_recall2_name
    override val categoryIds = listOf(FeatureCategoryIds.CHAT)
    override val descriptionRes = R.string.wuyu_recall2_description

    override fun onEnable() {
        RecallModeSelection.select(this)
        WeXmlParserApi.addListener(this)
    }

    override fun onDisable() = WeXmlParserApi.removeListener(this)

    override fun onParse(param: HookParam, result: MutableMap<String, Any?>) {
        if (param.args[1] == "sysmsg" && result[TYPE_KEY] == "revokemsg") result[TYPE_KEY] = null
    }

    private const val TYPE_KEY = "\u002esysmsg.\u0024type"
}
