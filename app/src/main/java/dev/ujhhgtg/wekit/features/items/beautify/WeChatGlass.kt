package dev.ujhhgtg.wekit.features.items.beautify

import android.app.Activity
import android.app.Application
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.reflekt.utils.toClassOrNull
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.api.core.models.MessageInfo
import dev.ujhhgtg.wekit.features.api.core.models.MessageType
import dev.ujhhgtg.wekit.features.api.ui.WeChatMessageViewApi
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.core.SwitchFeature
import dev.ujhhgtg.wekit.ui.utils.allViews
import dev.ujhhgtg.wekit.utils.HookParam
import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.android.getTopMostActivity
import java.lang.ref.WeakReference
import java.util.WeakHashMap

enum class WeChatGlassRegion(val title: String, val description: String) {
    INPUT("聊天输入栏", "底栏、文本框和更多面板"),
    BUTTONS("微信按钮", "发送、语音、表情、加号及常用操作按钮"),
    BUBBLES("消息气泡", "区分收发方向；已设专属气泡时优先保留原样"),
    NAVIGATION("主页与导航", "微信底部标签栏和标题栏"),
    SEARCH("搜索框", "微信搜索、会话搜索"),
    MOMENTS("朋友圈", "评论输入栏及操作按钮"),
    FINDER("视频号", "评论输入栏及操作按钮"),
}

/** Observe WeChat components, not framework-wide draw/touch/inflate. Only the main thread
 * owns the weak collections below; the message API owns row binding and recycling. */
object WeChatGlass : SwitchFeature(), Application.ActivityLifecycleCallbacks,
    WeChatMessageViewApi.ICreateViewListener, WeChatMessageViewApi.IMessageViewLifecycleListener,
    View.OnAttachStateChangeListener, View.OnLayoutChangeListener {
    override val technicalId = "微信全局液态玻璃"
    override val nameRes = R.string.wuyu22_wechat_glass
    override val descriptionRes = R.string.wuyu22_wechat_glass_description
    override val categoryIds = listOf(FeatureCategoryIds.BEAUTIFY)

    private const val CHAT = "com.tencent.mm.pluginsdk.ui.chat.ChatFooter"
    private const val PANEL = "com.tencent.mm.pluginsdk.ui.chat.ChatFooterBottom"
    private const val WALLPAPER = "com.tencent.mm.ui.chatting.ChattingImageBGView"
    private const val BUTTON = "com.tencent.mm.ui.widget.button.WeButton"
    private const val TABS = "com.tencent.mm.ui.LauncherUIBottomTabView"
    private const val FLEX = "com.tencent.mm.ui.widget.cedit.api.MMFlexEditText"
    private const val APP_PANEL = "com.tencent.mm.pluginsdk.ui.chat.AppPanel"
    private const val FIELD = "com.tencent.mm.view.MaxHeightScrollView"
    private const val ICON = "com.tencent.mm.ui.widget.imageview.WeImageButton"
    private val anchors = mapOf(
        CHAT to WeChatGlassRegion.INPUT,
        PANEL to WeChatGlassRegion.INPUT,
        BUTTON to WeChatGlassRegion.BUTTONS,
        TABS to WeChatGlassRegion.NAVIGATION,
        "com.tencent.mm.ui.search.FTSSearchView" to WeChatGlassRegion.SEARCH,
        "com.tencent.mm.ui.tools.ActionBarSearchView" to WeChatGlassRegion.SEARCH,
        "com.tencent.mm.plugin.fts.ui.widget.FTSActionBarSearchView" to WeChatGlassRegion.SEARCH,
        "com.tencent.mm.plugin.sns.ui.SnsCommentFooter" to WeChatGlassRegion.MOMENTS,
        "com.tencent.mm.plugin.finder.view.FinderCommentFooter" to WeChatGlassRegion.FINDER,
    )
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val watched = WeakHashMap<View, Boolean>()
    private val styled = WeakHashMap<View, WeChatGlassRegion>()
    private val bubbles = WeakHashMap<View, List<WeakReference<View>>>()
    private val wallpapers = WeakHashMap<View, WeakReference<ImageView>>()
    private val pending = WeakHashMap<View, Boolean>()
    private var material: WeChatGlassMaterial? = null
    private var registered = false
    private var anchorCount = 0
    private val refresh = Runnable {
        if (!isActive) return@Runnable
        material = WeChatGlassMaterial()
        styled.keys.toList().forEach(::restore)
        bubbles.clear()
        watched.keys.toList().forEach(::schedule)
        getTopMostActivity()?.let(::onActivityResumed)
        WeChatMessageViewApi.findBoundViews { true }.forEach { (view, message) ->
            if (view.isAttachedToWindow) {
                try {
                    bindRow(view, message)
                } catch (error: Exception) {
                    WeLogger.w("WeChatGlass", "Could not refresh chat bubble", error)
                }
            }
        }
    }

    fun preferencesChanged() {
        if (!isActive) return
        main.removeCallbacks(refresh)
        main.postDelayed(refresh, 130)
    }

    fun diagnostics(): String {
        if (!isActive) return if (isEnabled) "已开启，等待加载" else "已关闭"
        val areas = styled.keys.toList().filter {
            val glass = it.background as? WeChatGlassDrawable
            it.isShown && glass != null && glass.surface != GlassSurface.BACKPLATE
        }.groupingBy { styled[it]?.title }.eachCount().entries.joinToString("、") { "${it.key} ${it.value}" }
        return "识别到 $anchorCount 类控件；" + areas.ifEmpty { "当前窗口未应用，返回微信页面后查看" }
    }

    override fun onEnable() {
        anchorCount = 0
        for (anchor in anchors.keys + WALLPAPER) {
            val type = anchor.toClassOrNull() ?: continue
            if (!View::class.java.isAssignableFrom(type)) continue
            anchorCount++
            // These are host overrides only. A late wallpaper decode does not necessarily
            // cause a layout, and WeButton replaces its own background on every state change.
            if (anchor == WALLPAPER) {
                type.reflekt().firstMethodOrNull {
                    name = "setImageBitmap"
                    parameters(Bitmap::class)
                }?.hookAfter {
                    val image = thisObject as ImageView
                    if (image.isAttachedToWindow) main.post { if (isActive) schedule(image) }
                }
            }
            if (anchor == BUTTON) {
                type.reflekt().firstMethodOrNull {
                    name = "drawableStateChanged"
                    parameters()
                }?.hookAfter {
                    val button = thisObject as View
                    if (button.isAttachedToWindow && button.background !is WeChatGlassDrawable) schedule(button)
                }
            }
            type.reflekt().constructors().forEach { constructor ->
                constructor.hookAfter {
                    val view = thisObject as View
                    if (Looper.myLooper() == Looper.getMainLooper()) watch(view)
                    else main.post { if (isActive) watch(view) }
                }
            }
        }
        WeChatMessageViewApi.addListener(this)
        WeChatMessageViewApi.addLifecycleListener(this)
        main.post {
            if (!isActive) return@post
            if (!registered) HostInfo.application.registerActivityLifecycleCallbacks(this)
            registered = true
            refresh.run()
        }
    }

    override fun onDisable() {
        WeChatMessageViewApi.removeListener(this)
        WeChatMessageViewApi.removeLifecycleListener(this)
        main.removeCallbacks(refresh)
        main.post {
            if (isActive) return@post
            if (registered) HostInfo.application.unregisterActivityLifecycleCallbacks(this)
            registered = false
            watched.keys.toList().forEach {
                it.removeOnAttachStateChangeListener(this)
                it.removeOnLayoutChangeListener(this)
            }
            styled.keys.toList().forEach(::restore)
            watched.clear()
            pending.clear()
            bubbles.clear()
            wallpapers.clear()
            material = null
        }
    }

    private fun supported(activity: Activity): Boolean {
        val name = activity.javaClass.name
        if (activity.isDestroyed || activity.isFinishing) return false
        return name == "com.tencent.mm.ui.LauncherUI" || name.startsWith("com.tencent.mm.ui.chatting.") ||
            name.startsWith("com.tencent.mm.ui.contact.") || name.startsWith("com.tencent.mm.plugin.fts.") ||
            name.startsWith("com.tencent.mm.plugin.sns.") || name.startsWith("com.tencent.mm.plugin.finder.") ||
            name.startsWith("com.tencent.mm.plugin.profile.") || name.startsWith("com.tencent.mm.plugin.setting.ui.setting.") ||
            name.startsWith("com.tencent.mm.plugin.masssend.ui.") || name.startsWith("com.tencent.mm.ui.search.")
    }

    private fun activityOf(view: View): Activity? {
        var context = view.context
        repeat(12) {
            val wrapper = context as? ContextWrapper ?: return null
            if (wrapper is Activity) return wrapper
            context = wrapper.baseContext
        }
        return null
    }

    private fun watch(view: View) {
        if (watched.put(view, true) == null) {
            view.addOnAttachStateChangeListener(this)
            view.addOnLayoutChangeListener(this)
        }
        if (view.isAttachedToWindow) schedule(view)
    }

    private fun schedule(view: View) {
        if (!isActive || !view.isAttachedToWindow || pending.put(view, true) != null) return
        main.post {
            pending.remove(view)
            if (!isActive || !view.isAttachedToWindow || activityOf(view)?.let(::supported) != true) return@post
            try {
                decorate(view)
            } catch (error: RuntimeException) {
                WeLogger.w("WeChatGlass", "Could not style " + view.javaClass.name, error)
            }
        }
    }

    override fun onViewAttachedToWindow(v: View) = schedule(v)
    override fun onViewDetachedFromWindow(v: View) {
        if (v is ImageView && wallpapers[v.rootView]?.get() === v) wallpapers.remove(v.rootView)
        restore(v)
    }

    override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
        if (r - l != or - ol || b - t != ob - ot || v.javaClass.name == CHAT) schedule(v)
        else if (l != ol || t != ot) v.invalidate()
    }

    override fun onActivityResumed(activity: Activity) {
        if (!supported(activity)) return
        val root = activity.window.decorView
        root.post {
            if (!isActive || !supported(activity) || !root.isAttachedToWindow) return@post
            // Only on resume / explicit reconfiguration. Don't descend into recycled lists.
            val queue = ArrayDeque<View>()
            queue.add(root)
            var budget = 380
            while (queue.isNotEmpty() && budget-- > 0) {
                val view = queue.removeFirst()
                val name = view.javaClass.name
                if (name in anchors || name == WALLPAPER || name == "androidx.appcompat.widget.ActionBarContainer" ||
                    view is Button && view !is CompoundButton) watch(view)
                if (view !is ViewGroup || view is AbsListView || name.contains("RecyclerView") ||
                    name == CHAT || name == PANEL || name.endsWith("WebView")) continue
                for (i in 0 until minOf(view.childCount, 40)) queue.addLast(view.getChildAt(i))
            }
        }
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivityDestroyed(activity: Activity) {
        val root = activity.window.peekDecorView() ?: return
        wallpapers.remove(root)
        styled.keys.toList().filter { it.rootView === root }.forEach(::restore)
    }

    fun wallpaperChanged(image: ImageView) {
        if (!isActive || !image.isAttachedToWindow) return
        val root = image.rootView
        if (image.isShown) wallpapers[root] = WeakReference(image)
        else if (wallpapers[root]?.get() === image) wallpapers.remove(root)
        watched.keys.toList().forEach {
            // Multiple pages can keep their wallpaper attached during a transition.
            // A wallpaper must never enqueue another wallpaper back onto the main loop.
            if (it.javaClass.name != WALLPAPER && it.rootView === root) {
                it.invalidate()
                schedule(it)
            }
        }
    }

    private fun decorate(view: View) {
        val name = view.javaClass.name
        if (name == WALLPAPER && view is ImageView) {
            wallpaperChanged(view)
            return
        }
        val region = anchors[name] ?: if (view is Button) WeChatGlassRegion.BUTTONS else WeChatGlassRegion.NAVIGATION
        when (region) {
            WeChatGlassRegion.NAVIGATION -> {
                // LauncherUIBottomTabView draws a solid horizontal strip over its own background.
                val tabs = if (name == TABS && view is ViewGroup) view.getChildAt(0) as? LinearLayout else null
                val strip = tabs?.takeIf { it.orientation == LinearLayout.HORIZONTAL && it.childCount >= 2 }
                decorateStrip(view, strip ?: view, region)
            }
            WeChatGlassRegion.BUTTONS -> {
                // Buttons nested in a footer belong to the footer's own section.
                if (generateSequence(view.parent) { it.parent }.any { it.javaClass.name in anchors }) return
                if (view !is CompoundButton) apply(view, region, GlassSurface.BUTTON)
            }
            WeChatGlassRegion.SEARCH -> {
                val edit = view.allViews.take(45).firstOrNull { it is EditText }
                apply(edit ?: view, region, GlassSurface.FIELD)
            }
            else -> {
                if (name == PANEL) {
                    val panel = (view as ViewGroup).getChildAt(0)
                    decorateStrip(view, panel?.takeIf { it.javaClass.name == APP_PANEL } ?: view, region)
                    return
                }
                val actions = if (region == WeChatGlassRegion.INPUT) WeChatGlassRegion.BUTTONS else region
                val regions = material?.regions ?: return
                if (region !in regions && actions !in regions) return
                val outer = if (name == CHAT && view is ViewGroup) view.getChildAt(0) ?: view else view
                var strip = outer
                val children = ArrayDeque<View>()
                children.add(view)
                var budget = 110
                while (children.isNotEmpty() && budget-- > 0) {
                    val child = children.removeFirst()
                    if (child.javaClass.name == PANEL) {
                        watch(child)
                        continue
                    }
                    if (child is ViewGroup && child !is AbsListView && child.javaClass.name != FIELD &&
                        !child.javaClass.name.contains("RecyclerView")) {
                        for (i in 0 until minOf(32, child.childCount)) children.addLast(child.getChildAt(i))
                    }
                    if (child === outer || child === view) continue
                    when {
                        child.javaClass.name == FIELD -> {
                            // The scroll viewport itself is transparent. The visible field is an
                            // inner wrapper around MMFlexEditText. Neither resource IDs nor
                            // the number of wrappers are stable between host builds.
                            val editor = child.allViews.take(32).firstOrNull { it.javaClass.name == FLEX || it is EditText }
                            val field = editor?.let { input ->
                                generateSequence(input) { it.parent as? View }
                                    .takeWhile { it !== child }.firstOrNull { it.background != null }
                            }
                            apply(field ?: child, region, GlassSurface.FIELD)
                            if (name == CHAT) {
                                strip = generateSequence(child.parent) { it.parent }
                                    .takeWhile { it !== outer && it !== view }
                                    .filterIsInstance<LinearLayout>().firstOrNull { it.background != null } ?: outer
                            }
                            continue
                        }
                        child is EditText -> apply(child, region, GlassSurface.FIELD)
                        child is ImageButton || child.javaClass.name == ICON -> apply(child, actions, GlassSurface.ICON)
                        child is TextView && child !is CompoundButton && (child is Button ||
                            child.isClickable && child.text.length in 1..12) -> {
                            val role = when (child.text.toString().trim()) {
                                "发送", "發送", "Send" -> GlassSurface.ACTION
                                else -> GlassSurface.BUTTON
                            }
                            apply(child, actions, role)
                        }
                    }
                }
                decorateStrip(outer, strip, region)
            }
        }
    }

    private fun decorateStrip(outer: View, strip: View, region: WeChatGlassRegion) {
        apply(strip, region, GlassSurface.BAR)
        // Clear only a flat backing color, not the host artwork or the keyboard-sized panel.
        // The transparent placeholder preserves padding and restores the exact original.
        if (strip !== outer && strip.background is WeChatGlassDrawable && outer.background is ColorDrawable) {
            apply(outer, region, GlassSurface.BACKPLATE)
        }
    }

    private fun replaceBackground(view: View, next: Drawable?) {
        val relative = view.isPaddingRelative
        val start = if (relative) view.paddingStart else view.paddingLeft
        val end = if (relative) view.paddingEnd else view.paddingRight
        val top = view.paddingTop
        val bottom = view.paddingBottom
        view.background = next
        if (relative) view.setPaddingRelative(start, top, end, bottom)
        else view.setPadding(start, top, end, bottom)
    }

    private fun apply(view: View, region: WeChatGlassRegion, surface: GlassSurface) {
        val style = material ?: return
        if (region !in style.regions) return
        val old = view.background
        // Do not replace themed artwork or a button icon stored as its background.
        if (old is BitmapDrawable && (Themes.isActive || surface == GlassSurface.ICON)) return
        if (surface == GlassSurface.ICON && view is ImageView && view.drawable == null && old != null) return
        val source = if (surface == GlassSurface.BAR || surface == GlassSurface.FIELD)
            wallpapers[view.rootView]?.get() else null
        if (old is WeChatGlassDrawable && old.material === style &&
            old.surface == surface && old.hasSource(source)) {
            if (source != null) view.invalidate()
            return
        }
        val previous = if (old is WeChatGlassDrawable) old.original else old
        val glass = WeChatGlassDrawable(view, previous, surface, style, source)
        replaceBackground(view, glass)
        if (view.background !== glass) return
        styled[view] = region
    }

    private fun restore(view: View) {
        if (styled.remove(view) == null) return
        val glass = view.background as? WeChatGlassDrawable ?: return
        glass.jumpToCurrentState()
        replaceBackground(view, glass.original)
    }

    override fun onCreateView(param: HookParam, view: View) {
        WeChatMessageViewApi.getBoundMessage(view)?.let { bindRow(view, it) }
    }

    private fun restoreRow(row: View) {
        bubbles.remove(row)?.forEach { it.get()?.let(::restore) }
    }

    private fun bindRow(row: View, message: MessageInfo) {
        restoreRow(row)
        if (!isActive || material?.regions?.contains(WeChatGlassRegion.BUBBLES) != true ||
            CustomMessageBubbles.isActive || Theme2.ownsBubbles || Themes.ownsBubble(message.isSelfSender)) return
        val surface = if (message.isSelfSender) GlassSurface.OUTGOING else GlassSurface.INCOMING
        // Match only text link bubbles, not the music/product variants in isLink.
        @Suppress("DEPRECATION")
        val targets = when (message.type) {
            MessageType.TEXT, MessageType.LINK, MessageType.QUOTE, MessageType.GROUP_NOTE -> {
                val holder = row.tag
                val main = holder?.reflekt()?.firstMethodOrNull {
                    name = "getMainContainerView"; parameters(); superclass()
                }?.invoke() as? View
                listOfNotNull(main?.takeUnless { it === row } ?: row.allViews.firstOrNull { it.javaClass.name == "com.tencent.mm.ui.widget.MMNeat7extView" })
            }
            MessageType.VOICE -> row.allViews.filter {
                it.javaClass.name == "com.tencent.mm.ui.base.AnimImageView" ||
                    it.javaClass == TextView::class.java &&
                    it.tag?.javaClass?.name?.startsWith("com.tencent.mm.ui.chatting.viewitems") == true
            }.toList()
            else -> return
        }
        if (targets.isEmpty()) return
        bubbles[row] = targets.map { WeakReference(it) }
        targets.forEach { apply(it, WeChatGlassRegion.BUBBLES, surface) }
    }

    override fun onMessageViewRecycled(view: View, message: MessageInfo) = restoreRow(view)
}
