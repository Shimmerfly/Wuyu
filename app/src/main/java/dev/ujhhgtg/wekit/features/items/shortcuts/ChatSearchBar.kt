package dev.ujhhgtg.wekit.features.items.shortcuts

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RelativeLayout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Search
import com.tencent.mm.pluginsdk.ui.chat.ChatFooter
import com.tencent.mm.pluginsdk.ui.chat.ChattingUILayout
import com.tencent.mm.ui.LauncherUI
import dev.ujhhgtg.wekit.features.api.ui.WeCurrentConversationApi
import dev.ujhhgtg.wekit.ui.utils.LifecycleOwnerProvider
import dev.ujhhgtg.wekit.ui.utils.allViews
import dev.ujhhgtg.wekit.ui.utils.setLifecycleOwner
import dev.ujhhgtg.wekit.ui.utils.theme.InjectedUiTheme
import dev.ujhhgtg.wekit.utils.android.showToast
import kotlin.math.roundToInt

private const val HISTORY_PAGE = "com.tencent.mm.ui.chatting.search.multi.FTSChattingConvMultiTabUI"

private fun openHistory(activity: Activity, footer: ChatFooter) {
    // Read on tap: LauncherUI can reuse the same fragment for a different conversation.
    val talker = WeCurrentConversationApi.boundUser(footer)
    if (!footer.isAttachedToWindow ||
        footer.rootView !== activity.window.decorView || talker.isNullOrBlank() ||
        (activity is LauncherUI && activity.currentFragmet == null)) {
        showToast(activity, "会话已切换，请重新打开搜索")
        return
    }
    HomeShortcutLauncher.open(activity, HISTORY_PAGE, mapOf("detail_username" to talker))
}

private fun View.rule(rule: Int) =
    ((layoutParams as? RelativeLayout.LayoutParams)?.getRule(rule) ?: 0) != 0

/** Add only a search action. The native or user-selected floating header owns all surfaces. */
fun bindChatSearch(activity: Activity, root: ViewGroup, footer: ChatFooter): SearchBarBinding? {
    val layout = generateSequence(footer.parent) { it.parent }
        .filterIsInstance<ChattingUILayout>().firstOrNull() ?: return null
    val scope = if (activity is LauncherUI) layout.parent as? ViewGroup ?: layout else root
    val bar = scope.allViews.firstOrNull {
        it.javaClass.name == "androidx.appcompat.widget.ActionBarContainer" && it.isShown && it.width > 0
    } as? FrameLayout ?: return null
    val toolbar = bar.allViews.firstOrNull {
        it.javaClass.name == "androidx.appcompat.widget.Toolbar" && it.isShown
    } as? ViewGroup ?: return null
    val slots = (0 until toolbar.childCount).map(toolbar::getChildAt)
        .filterIsInstance<RelativeLayout>().firstOrNull { row ->
            row.isShown && (0 until row.childCount).any { row.getChildAt(it).rule(RelativeLayout.CENTER_IN_PARENT) }
        } ?: return null
    val children = (0 until slots.childCount).map(slots::getChildAt)
    val title = children.first { it.rule(RelativeLayout.CENTER_IN_PARENT) }
    val menu = children.firstOrNull {
        it.rule(RelativeLayout.ALIGN_PARENT_END) || it.rule(RelativeLayout.ALIGN_PARENT_RIGHT)
    } ?: return null
    val density = activity.resources.displayMetrics.density
    fun dp(n: Int) = (density * n).roundToInt()
    val touch = dp(44)
    val menuEdge = slots.width - menu.left
    if (menu.width <= 0 || !menu.isShown || menuEdge <= 0) return null
    val start = children.filter { it !== title && it !== menu && it.isShown && it.right <= slots.width / 2 }
        .maxOfOrNull { it.right } ?: 0
    val end = menu.left - touch - dp(4)
    if (end - start < dp(48)) return null
    val owner = LifecycleOwnerProvider.getOrCreate(activity)
    val search = ComposeView(activity).apply {
        setLifecycleOwner(owner)
        setContent {
            InjectedUiTheme {
                IconButton(onClick = { openHistory(activity, footer) }, modifier = Modifier.fillMaxSize()) {
                    Icon(MaterialSymbols.Outlined.Search, "查找聊天记录", Modifier.size(21.dp),
                        tint = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
    val width = slots.width
    val edge = menu.left
    val original = title.layoutParams as RelativeLayout.LayoutParams
    val originalX = title.translationX
    val available = end - start
    // Never narrow both sides to mirror the menu. Short names keep their native
    // position; long titles can use the whole space between back and search.
    val limited = RelativeLayout.LayoutParams(original).apply {
        this.width = available
        leftMargin = 0
        rightMargin = 0
        marginStart = 0
        marginEnd = 0
    }
    fun fitTitle() {
        val left = title.left
        val right = title.right
        val dx = if (right > end) end - right else if (left < start) start - left else 0
        title.translationX = if (dx == 0) originalX else dx.toFloat()
    }
    val reposition = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        if (title.width > available && title.layoutParams === original) title.layoutParams = limited
        fitTitle()
    }
    title.addOnLayoutChangeListener(reposition)
    if (title.width > available) title.layoutParams = limited
    fitTitle()
    slots.addView(search, RelativeLayout.LayoutParams(touch, touch).apply {
        addRule(RelativeLayout.ALIGN_PARENT_RIGHT)
        addRule(RelativeLayout.CENTER_VERTICAL)
        rightMargin = menuEdge
    })
    return object : SearchBarBinding {
        override fun valid() = search.parent === slots && search.isAttachedToWindow &&
            title.isAttachedToWindow && menu.isShown && slots.width == width && menu.left == edge &&
            (title.layoutParams === original || title.layoutParams === limited)

        override fun dispose() {
            title.removeOnLayoutChangeListener(reposition)
            slots.removeView(search)
            title.translationX = originalX
            if (title.layoutParams === limited) title.layoutParams = original
        }
    }
}
