package dev.ujhhgtg.wekit.features.items.ai_reply

import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi

/** Recheck the bound host DB as well as login preferences immediately before submission. */
fun isReplyAccountReady(account: String): Boolean {
    if (account.isBlank() || account != WeApi.selfWxId || !WeDatabaseApi.isReady) return false
    return WeDatabaseApi.rawQuery("SELECT value FROM userinfo WHERE id=2").use { cursor ->
        cursor.moveToFirst() && cursor.getString(0) == account && WeApi.selfWxId == account
    }
}
