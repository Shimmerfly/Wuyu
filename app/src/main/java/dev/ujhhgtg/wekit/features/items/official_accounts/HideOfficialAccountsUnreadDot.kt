package dev.ujhhgtg.wekit.features.items.official_accounts

import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.dexMethod
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.core.SwitchFeature
import dev.ujhhgtg.wekit.wuyudex.WuyuDexBridge
import java.lang.reflect.Modifier

/** Adapted from Ujhhgtg/WeKit dev; never clears message read state. */
object HideOfficialAccountsUnreadDot : SwitchFeature(), IResolveDex {
    override val technicalId = "隐藏公众号未读红点"
    override val nameRes = R.string.wuyu138_official_dot_name
    override val descriptionRes = R.string.wuyu138_official_dot_description
    override val categoryIds = listOf(FeatureCategoryIds.OFFICIAL_ACCOUNTS)
    private val unreadType by dexMethod()
    override fun resolveDex(dexKit: WuyuDexBridge) {
        val helper = dexKit.findClass { matcher {
            usingEqStrings("MicroMsg.ConversationUnreadHelper", "getTotalUnread totalUnread:%s cost:%s")
        } }.single()
        unreadType.setDescriptor(dexKit.findMethod { matcher {
            declaredClass = helper.name
            returnType = "int"
            paramCount = 1
        } }.filter { Modifier.isStatic(it.modifiers) }.single())
    }
    override fun onEnable() {
        unreadType.hookBefore {
            val conversation = args[0] ?: return@hookBefore
            if (conversation.reflekt().getField("field_username", true) == "officialaccounts") result = 0
        }
    }
}
