package dev.ujhhgtg.wekit.features.items.shortcuts

/** Stable host pages; no payment/network action is performed by a shortcut. */
object HomeShortcutContract {
    const val RECEIVE = "com.tencent.mm.plugin.collect.ui.CollectMainUI"
    const val PAY = "com.tencent.mm.plugin.offline.ui.WalletOfflineCoinPurseUI"
    const val SELF_QR = "com.tencent.mm.plugin.setting.ui.setting.SelfQRCodeUI"
    const val SEARCH = "com.tencent.mm.plugin.fts.ui.FTSMainUI"
    const val REMARK = "com.tencent.mm.ui.contact.ModRemarkNameUI"
    fun isPerson(talker: String, self: String): Boolean = talker.isNotBlank() && talker != self &&
        !talker.contains('@') && !talker.startsWith("gh_") && talker !in setOf("filehelper", "weixin", "medianote", "floatbottle", "fmessage", "newsapp", "notification_messages")
    fun remarkExtras(talker: String, nickname: String, remark: String): Map<String, Any> {
        require(talker.isNotBlank() && !talker.endsWith("@chatroom"))
        return mapOf("Contact_User" to talker, "Contact_Nick" to nickname,
            "Contact_RemarkName" to remark, "Contact_Scene" to 9,
            "Contact_ModStrangerRemark" to false)
    }
    fun pageExtras(page: String, self: String): Map<String, Any> = when(page) {
        SELF_QR -> { require(self.isNotBlank()) { "请先登录微信" }; mapOf("from_userName" to self) }
        RECEIVE -> mapOf("key_from_scene" to 1)
        else -> emptyMap()
    }
}
