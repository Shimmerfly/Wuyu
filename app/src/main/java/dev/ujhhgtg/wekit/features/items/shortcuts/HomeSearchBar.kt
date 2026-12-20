package dev.ujhhgtg.wekit.features.items.shortcuts

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Add_circle
import com.composables.icons.materialsymbols.outlined.Search
import com.tencent.mm.ui.LauncherUI
import dev.ujhhgtg.wekit.activity.settings.wuyu.WuyuVisualPreferences
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.api.core.models.SelfProfileField
import dev.ujhhgtg.wekit.ui.content.GlobalImageLoader
import dev.ujhhgtg.wekit.ui.content.rememberViewBackdrop
import dev.ujhhgtg.wekit.ui.utils.LifecycleOwnerProvider
import dev.ujhhgtg.wekit.ui.utils.allViews
import dev.ujhhgtg.wekit.ui.utils.setLifecycleOwner
import dev.ujhhgtg.wekit.ui.utils.theme.InjectedUiTheme
import dev.ujhhgtg.wekit.ui.utils.theme.wuyuGlass
import dev.ujhhgtg.wekit.utils.WeLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.shader.isRenderEffectSupported
import kotlin.math.roundToInt

private data class Profile(val name: String, val photo: String, val signedIn: Boolean)

@Composable
private fun ProfilePill(backdrop: Backdrop?, modifier: Modifier) {
    val profile by produceState<Profile?>(null) {
        value = withContext(Dispatchers.IO) {
            try {
                val id = WeApi.selfWxId
                Profile(
                    WeDatabaseApi.getSelfProfileField(SelfProfileField.NAME, "")?.toString().orEmpty(),
                    if (id.isBlank()) "" else WeDatabaseApi.getAvatarUrl(id),
                    id.isNotBlank(),
                )
            } catch (error: Exception) {
                WeLogger.w("HomeSearch", "Profile unavailable", error)
                null
            }
        }
    }
    val colors = MaterialTheme.colorScheme
    val label = profile?.name?.takeIf(String::isNotBlank) ?: "微信"
    Row(
        modifier.wuyuGlass(CircleShape, backdrop, overContent = true).padding(start = 5.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(34.dp).clip(CircleShape).background(colors.secondaryContainer), Alignment.Center) {
            Text(label.take(1), color = colors.onSecondaryContainer)
            if (!profile?.photo.isNullOrBlank()) AsyncImage(
                model = profile?.photo, contentDescription = null,
                imageLoader = GlobalImageLoader, modifier = Modifier.fillMaxSize(),
            )
        }
        Column(verticalArrangement = Arrangement.Center) {
            Text(label, color = colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, lineHeight = 17.sp)
            if (profile?.signedIn == true) Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).background(androidx.compose.ui.graphics.Color(0xff24b57b), CircleShape))
                Text("已登录", Modifier.padding(start = 4.dp), color = colors.onSurfaceVariant,
                    fontSize = 11.sp, lineHeight = 13.sp, maxLines = 1)
            }
        }
    }
}

private fun nativeAction(toolbar: View, labels: Set<String>): View? {
    val icon = toolbar.allViews.firstOrNull {
        it.isShown && it.contentDescription?.toString()?.trim() in labels
    } ?: return null
    return generateSequence(icon) { it.parent as? View }.takeWhile { it !== toolbar }
        .firstOrNull { it.hasOnClickListeners() && it.width <= toolbar.width / 3 }
}

fun bindHomeSearch(activity: LauncherUI, root: ViewGroup, list: View): SearchBarBinding? {
    if (root !is FrameLayout || list !is ViewGroup || list.height == 0) return null
    val toolbar = root.allViews.firstOrNull {
        it.isShown && it.javaClass.name == "androidx.appcompat.widget.Toolbar" && it.height > 0
    } ?: root.findViewById<View>(android.R.id.title)?.parent as? ViewGroup ?: return null
    val title = (toolbar.findViewById<View>(android.R.id.title) as? TextView)
        ?: toolbar.allViews.filterIsInstance<TextView>().firstOrNull {
            it.isShown && it.text.isNotBlank() && it.width > 0
        } ?: return null
    val plus = nativeAction(toolbar, setOf("更多功能", "添加", "加号", "更多", "More", "Add", "更多功能按钮", "More options", "更多選項"))
    val search = nativeAction(toolbar, setOf("搜索", "搜尋", "Search"))
    val density = activity.resources.displayMetrics.density
    fun dp(n: Int) = (density * n).roundToInt()
    val point = IntArray(2)
    fun top(view: View): Int { view.getLocationInWindow(point); return point[1] }
    val y = top(toolbar) - top(root)
    if (y < 0 || y > root.height / 3 || toolbar.height < dp(36)) return null
    val barHeight = toolbar.height
    val height = barHeight + dp(58)
    val oldPadding = list.paddingTop
    val oldClip = list.clipToPadding
    val inset = (y + height - (top(list) - top(root))).coerceIn(0, height)
    val owner = LifecycleOwnerProvider.getOrCreate(activity)
    val glass = ComposeView(activity).apply {
        setLifecycleOwner(owner)
        setContent {
            InjectedUiTheme {
                val backdrop = if (isRenderEffectSupported() && !WuyuVisualPreferences.economy)
                    rememberViewBackdrop(list, owner) else null
                val ink = MaterialTheme.colorScheme.onSurface
                Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
                    Row(
                        Modifier.fillMaxWidth().height((barHeight / density).dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Box(Modifier.weight(1f).padding(end = 8.dp)) {
                            ProfilePill(backdrop, Modifier.heightIn(max = 46.dp).fillMaxHeight().widthIn(max = 208.dp))
                        }
                        if (plus != null) {
                            Box(
                                Modifier.size(44.dp).wuyuGlass(CircleShape, backdrop, true)
                                    .clickable { plus.performClick() }, Alignment.Center,
                            ) {
                                Icon(MaterialSymbols.Outlined.Add_circle, "更多功能", Modifier.size(25.dp), tint = ink)
                            }
                        } else Spacer(Modifier.width(124.dp))
                    }
                    Spacer(Modifier.height(5.dp))
                    Row(
                        Modifier.fillMaxWidth().height(46.dp)
                            .wuyuGlass(RoundedCornerShape(18.dp), backdrop, true)
                            .clickable { HomeShortcutLauncher.open(activity, HomeShortcutContract.SEARCH) },
                        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(MaterialSymbols.Outlined.Search, null, Modifier.size(20.dp), tint = ink)
                        Text("搜索", color = ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
    val hidden = listOfNotNull(title, search, plus).distinct().associateWith {
        it.alpha to it.importantForAccessibility
    }
    root.addView(glass, FrameLayout.LayoutParams(-1, height, Gravity.TOP).apply { topMargin = y })
    hidden.keys.forEach {
        it.alpha = 0f
        it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }
    if (inset > 0) {
        list.clipToPadding = false
        list.setPadding(list.paddingLeft, oldPadding + inset, list.paddingRight, list.paddingBottom)
    }
    val originalWidth = root.width
    return object : SearchBarBinding {
        override fun valid() = glass.isAttachedToWindow && title.isShown && toolbar.height == barHeight &&
            root.width == originalWidth && (plus == null || plus.isAttachedToWindow)
        override fun dispose() {
            root.removeView(glass)
            hidden.forEach { (view, state) ->
                view.alpha = state.first
                view.importantForAccessibility = state.second
            }
            if (inset > 0) {
                if (list.paddingTop == oldPadding + inset)
                    list.setPadding(list.paddingLeft, oldPadding, list.paddingRight, list.paddingBottom)
                list.clipToPadding = oldClip
            }
        }
    }
}
