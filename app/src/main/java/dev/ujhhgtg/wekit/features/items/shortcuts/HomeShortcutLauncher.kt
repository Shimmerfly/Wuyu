package dev.ujhhgtg.wekit.features.items.shortcuts

import android.app.Activity
import android.content.Intent
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.android.showToast

object HomeShortcutLauncher {
    fun open(activity: Activity, page: String, extras: Map<String, Any>? = null) {
        if (activity.isFinishing || activity.isDestroyed) return
        try {
            val intent = Intent().setClassName(activity.packageName, page)
            val parameters=extras ?: HomeShortcutContract.pageExtras(page, if(page==HomeShortcutContract.SELF_QR) WeApi.selfWxId else "")
            parameters.forEach { (key,value) -> when(value) {
                is String -> intent.putExtra(key,value)
                is Boolean -> intent.putExtra(key,value)
                is Int -> intent.putExtra(key,value)
                else -> error("Unsupported native page parameter")
            } }
            activity.startActivity(intent)
        } catch (error: Exception) {
            WeLogger.e("HomeShortcutLauncher", "native page unavailable: $page", error)
            showToast(activity, "当前微信页面打开失败：${error.javaClass.simpleName}")
        }
    }
}
