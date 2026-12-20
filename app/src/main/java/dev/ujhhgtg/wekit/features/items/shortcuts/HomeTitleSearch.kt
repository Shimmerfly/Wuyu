package dev.ujhhgtg.wekit.features.items.shortcuts

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import com.tencent.mm.pluginsdk.ui.chat.ChatFooter
import com.tencent.mm.ui.LauncherUI
import com.tencent.mm.ui.chatting.ChattingUI
import com.tencent.mm.ui.mogic.WxViewPager
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.api.ui.WeConversationListViewApi
import dev.ujhhgtg.wekit.features.api.ui.WeCurrentConversationApi
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.core.SwitchFeature
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.utils.allViews
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.android.getTopMostActivity

object HomeTitleSearch : ClickableFeature() {
    override val technicalId = "主页搜索框"
    override val nameRes = R.string.wuyu142_search_name
    override val descriptionRes = R.string.wuyu142_search_description
    override val categoryIds = listOf(FeatureCategoryIds.BEAUTIFY)
    override fun onEnable() = SearchBars.refresh()
    override fun onDisable() = SearchBars.refresh()
    override fun onClick(context: ComponentActivity) = showComposeDialog(context) {
        AlertDialogContent(
            title = { Text("主页搜索框") },
            text = { Text("在微信会话首页显示个人头像和独立的全局搜索栏。右上角保留微信原生加号菜单。") },
            dismissButton = { TextButton(onDismiss) { Text("关闭") } },
        )
    }
}

object ChatHistorySearch : SwitchFeature() {
    override val technicalId = "对话搜索聊天记录"
    override val nameRes = R.string.wuyu151_chat_search_name
    override val descriptionRes = R.string.wuyu151_chat_search_desc
    override val categoryIds = listOf(FeatureCategoryIds.CHAT)
    override fun onEnable() = SearchBars.refresh()
    override fun onDisable() = SearchBars.refresh()
}

interface SearchBarBinding {
    fun valid(): Boolean
    fun dispose()
}

private object SearchBars : Application.ActivityLifecycleCallbacks {
    private val main = Handler(Looper.getMainLooper())
    private val pages = mutableMapOf<Activity, Page>()
    private var registered = false

    fun refresh() {
        main.post {
            val enabled = HomeTitleSearch.isActive || ChatHistorySearch.isActive
            if (enabled != registered) {
                if (enabled) HostInfo.application.registerActivityLifecycleCallbacks(this)
                else HostInfo.application.unregisterActivityLifecycleCallbacks(this)
                registered = enabled
            }
            pages.values.forEach { it.close() }
            pages.clear()
            if (enabled) getTopMostActivity()?.let(::onActivityResumed)
        }
    }

    override fun onActivityResumed(activity: Activity) {
        if (activity is LauncherUI || activity is ChattingUI) pages.getOrPut(activity) { Page(activity) }
    }
    override fun onActivityStopped(activity: Activity) { pages.remove(activity)?.close() }
    override fun onActivityDestroyed(activity: Activity) = onActivityStopped(activity)
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit

    // LauncherUI swaps fragments without an Activity transition. Compare identities on pre-draw;
    // never mutate the hierarchy there, or walk the message list for each animation frame.
    private class Page(val activity: Activity) : ViewTreeObserver.OnPreDrawListener, Runnable {
        val root = activity.window.decorView as ViewGroup
        var binding: SearchBarBinding? = null
        var anchor: View? = null
        var pager: WxViewPager? = null
        var cachedFooter: ChatFooter? = null
        var nextLookup = 0L
        var pending = false
        var retryAfter = 0L
        var closed = false

        init { root.viewTreeObserver.addOnPreDrawListener(this) }

        private fun source(): View? {
            if (activity is LauncherUI && activity.currentFragmet == null) {
                if (!HomeTitleSearch.isActive) return null
                val list = WeConversationListViewApi.currentContainer() ?: return null
                if (!list.isShown || list.rootView !== root) return null
                if (pager?.isAttachedToWindow != true && list !== anchor) {
                    pager = generateSequence(list.parent) { it.parent }.filterIsInstance<WxViewPager>().firstOrNull()
                }
                if ((pager?.currentItem ?: 0) != 0) return null
                return list
            }
            if (!ChatHistorySearch.isActive) return null
            fun ChatFooter.matches() = isAttachedToWindow && rootView === root &&
                WeCurrentConversationApi.boundUser(this) != null
            WeCurrentConversationApi.chatFooter?.takeIf { it.matches() }?.let { return it }
            cachedFooter?.takeIf { it.matches() }?.let { return it }
            // Returning from a separate ChattingUI can restore a previously bound footer.
            val now = android.os.SystemClock.uptimeMillis()
            if (now < nextLookup) return null
            nextLookup = now + 500
            cachedFooter = root.allViews.filterIsInstance<ChatFooter>().firstOrNull { it.matches() }
            return cachedFooter
        }

        override fun onPreDraw(): Boolean {
            if (closed || pending || activity.isFinishing || activity.isDestroyed) return true
            val view = source()
            if (anchor === view && (view == null || binding?.valid() == true)) return true
            if (view !== anchor || android.os.SystemClock.uptimeMillis() >= retryAfter) {
                pending = root.post(this)
            }
            return true
        }

        override fun run() {
            pending = false
            if (closed || activity.isDestroyed || activity.isFinishing) return
            binding?.dispose()
            binding = null
            anchor = source()
            val view = anchor ?: return
            retryAfter = android.os.SystemClock.uptimeMillis() + 350L
            try {
                binding = if (activity is LauncherUI && activity.currentFragmet == null) {
                    bindHomeSearch(activity, root, view)
                } else {
                    bindChatSearch(activity, root, view as ChatFooter)
                }
            } catch (error: Exception) {
                retryAfter = android.os.SystemClock.uptimeMillis() + 5000L
                WeLogger.e("SearchBars", "Cannot attach the current search bar", error)
            }
        }

        fun close() {
            closed = true
            root.removeCallbacks(this)
            if (root.viewTreeObserver.isAlive) root.viewTreeObserver.removeOnPreDrawListener(this)
            binding?.dispose()
        }
    }
}
