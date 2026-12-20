package dev.ujhhgtg.wekit.features.items.shortcuts

import android.app.Activity
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RelativeLayout
import android.widget.TextView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import com.tencent.mm.ui.chatting.view.MMChattingListView
import dev.ujhhgtg.wekit.activity.settings.wuyu.WuyuVisualPreferences
import dev.ujhhgtg.wekit.features.api.ui.WeCurrentConversationApi
import dev.ujhhgtg.wekit.features.items.chat.FloatingChatHeader
import dev.ujhhgtg.wekit.ui.content.rememberViewBackdrop
import dev.ujhhgtg.wekit.ui.utils.LifecycleOwnerProvider
import dev.ujhhgtg.wekit.ui.utils.allViews
import dev.ujhhgtg.wekit.ui.utils.setLifecycleOwner
import dev.ujhhgtg.wekit.ui.utils.theme.InjectedUiTheme
import dev.ujhhgtg.wekit.ui.utils.theme.wuyuGlass
import dev.ujhhgtg.wekit.utils.android.showToast
import top.yukonga.miuix.kmp.shader.isRenderEffectSupported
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

/** Preserve the host's own back, mute and menu controls. The title slot alone is constrained. */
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
    val reserve = maxOf(menuEdge + touch + dp(4), children.filter {
        it !== title && it !== menu && it.isShown && it.width < slots.width / 3
    }.maxOfOrNull { it.right } ?: 0)
    val available = slots.width - 2 * reserve
    if (available < dp(60) || menu.width <= 0 || !menu.isShown) return null
    val list = layout.allViews.firstOrNull { it is MMChattingListView && it.isShown }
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
    val plate = ComposeView(activity).apply {
        setLifecycleOwner(owner)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        setContent {
            InjectedUiTheme {
                val background = if (list != null && !WuyuVisualPreferences.economy && isRenderEffectSupported())
                    rememberViewBackdrop(list, owner) else null
                Box(Modifier.fillMaxSize().padding(horizontal = if (FloatingChatHeader.isActive) 0.dp else 8.dp,
                    vertical = 2.dp).wuyuGlass(CircleShape, background, overContent = true))
            }
        }
    }
    val backgrounds = listOf(bar, toolbar, slots).associateWith { it.background }
    val originalParams = title.layoutParams as RelativeLayout.LayoutParams
    val compact = RelativeLayout.LayoutParams(originalParams).apply { width = available }
    val labels = title.allViews.filterIsInstance<TextView>().associateWith { it.ellipsize }
    val width = slots.width
    val edge = menu.left
    // Add the backdrop below the toolbar, never inside the list being sampled.
    bar.addView(plate, 0, FrameLayout.LayoutParams(-1, toolbar.height, Gravity.CENTER_VERTICAL))
    backgrounds.keys.forEach { it.background = null }
    title.layoutParams = compact
    labels.keys.forEach { it.ellipsize = TextUtils.TruncateAt.END }
    slots.addView(search, RelativeLayout.LayoutParams(touch, touch).apply {
        addRule(RelativeLayout.ALIGN_PARENT_RIGHT)
        addRule(RelativeLayout.CENTER_VERTICAL)
        rightMargin = menuEdge
    })
    return object : SearchBarBinding {
        override fun valid() = search.isAttachedToWindow && title.isAttachedToWindow && menu.isShown &&
            slots.width == width && menu.left == edge && plate.isAttachedToWindow
        override fun dispose() {
            slots.removeView(search)
            bar.removeView(plate)
            if (title.layoutParams === compact) title.layoutParams = originalParams
            labels.forEach { (label, mode) -> label.ellipsize = mode }
            backgrounds.forEach { (view, original) -> if (view.background == null) view.background = original }
        }
    }
}
