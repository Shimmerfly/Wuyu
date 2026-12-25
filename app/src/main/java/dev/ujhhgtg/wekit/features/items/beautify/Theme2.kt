package dev.ujhhgtg.wekit.features.items.beautify

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.tencent.mm.ui.LauncherUI
import com.tencent.mm.ui.mogic.WxViewPager
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.api.core.models.MessageInfo
import dev.ujhhgtg.wekit.features.api.ui.WeChatMessageViewApi
import dev.ujhhgtg.wekit.features.api.ui.WeMainActivityBeautifyApi
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.items.beautify.theme2.*
import dev.ujhhgtg.wekit.utils.HookHandle
import dev.ujhhgtg.wekit.utils.hookAfterDirectly
import dev.ujhhgtg.wekit.utils.WeLogger
import kotlinx.coroutines.*
import java.util.WeakHashMap

/** Main-tab-only images; bubble changes are scoped to the text message bind lifecycle. */
object Theme2 : ClickableFeature(), WeChatMessageViewApi.ICreateViewListener,
    WeChatMessageViewApi.IMessageViewLifecycleListener {
    override val technicalId = "主题2"
    override val nameRes = R.string.wpt_theme_name
    override val descriptionRes = R.string.wpt_theme_description
    override val categoryIds = listOf(FeatureCategoryIds.BEAUTIFY)
    private var config = Theme2Config()
    val ownsBubbles: Boolean get() = isActive && config.bubbles
    private val sessions = WeakHashMap<Activity, Session>()
    private data class BubbleSaved(val background: Drawable?, val textColor: Int?, val left: Int, val top: Int, val right: Int, val bottom: Int)
    private val bubbles = WeakHashMap<View, BubbleSaved>()
    private val rowBubbles = WeakHashMap<View, View>()
    private val imageDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    override fun onEnable() {
        if (Themes.isEnabled) Themes.applyToggle(false)
        config = Theme2Store.read()
        WeChatGlass.preferencesChanged()
        WeMainActivityBeautifyApi.methodDoOnCreate.hookAfter {
            val owner = thisObject!!
            val activity = owner.reflekt().firstField { type = "com.tencent.mm.ui.MMFragmentActivity" }.get()!! as Activity
            if (activity !is LauncherUI) return@hookAfter
            val pager = owner.reflekt().firstField { name = "mViewPager" }.get()!! as WxViewPager
            val adapter = owner.reflekt().firstField { name = "mTabsAdapter" }.get()!!
            sessions.remove(activity)?.detach()
            sessions[activity] = Session(activity, pager, adapter).also { it.attach() }
        }
        LauncherUI::class.reflekt().firstMethod { name = "startChatting"; parameters(String::class, Bundle::class, Boolean::class) }.hookAfter {
            sessions[thisObject as Activity]?.suspendImages()
        }
        LauncherUI::class.reflekt().firstMethod { name = "closeChatting"; parameters(Boolean::class) }.hookAfter {
            sessions[thisObject as Activity]?.resumeImages()
        }
        LauncherUI::class.reflekt().firstMethod { name = "onPause"; parameters() }.hookAfter {
            sessions[thisObject as Activity]?.suspendImages()
        }
        LauncherUI::class.reflekt().firstMethod { name = "onResume"; parameters() }.hookAfter {
            val activity = thisObject as LauncherUI
            attachExisting(activity)
            sessions[activity]?.resumeImages()
        }
        LauncherUI::class.reflekt().firstMethod { name = "onDestroy"; parameters() }.hookAfter {
            sessions.remove(thisObject as Activity)?.detach()
        }
        WeChatMessageViewApi.addListener(this); WeChatMessageViewApi.addLifecycleListener(this)
        Handler(Looper.getMainLooper()).post {
            if (isActive) {
                runCatching {
                    val launcher = LauncherUI::class.reflekt().firstMethod { name = "getInstance"; parameters() }.invoke(null) as? LauncherUI
                    if (launcher != null) attachExisting(launcher)
                }.onFailure { WeLogger.w("Theme2", "Current home screen could not be attached", it) }
                WeChatMessageViewApi.findBoundViews { true }.forEach { (row, message) -> applyBubble(row, message) }
            }
        }
    }
    override fun onDisable() {
        WeChatMessageViewApi.removeListener(this); WeChatMessageViewApi.removeLifecycleListener(this)
        sessions.values.toList().forEach { it.detach() }; sessions.clear()
        rowBubbles.keys.toList().forEach(::restoreRow); bubbles.keys.toList().forEach(::restoreBubble)
        cache.evictAll()
        WeChatGlass.preferencesChanged()
    }
    fun apply(config: Theme2Config) {
        val previous = this.config
        val assetsChanged = previous.tabs.map { it.asset } != config.tabs.map { it.asset }
        Theme2Store.save(config)
        this.config = config
        if (previous.bubbles != config.bubbles) WeChatGlass.preferencesChanged()
        if (isActive) {
            if (assetsChanged) cache.evictAll()
            if (previous.tabs != config.tabs) sessions.values.toList().forEach { it.requestRefresh(reload = assetsChanged) }
            WeChatMessageViewApi.findBoundViews { true }.forEach { (row, message) -> applyBubble(row, message) }
        }
        if (assetsChanged) Theme2Store.cleanup()
    }
    override fun onBeforeToggle(newState: Boolean, context: Context): Boolean {
        if (newState && Themes.isActive) Themes.applyToggle(false)
        return true
    }
    override fun onClick(context: ComponentActivity) = showSettings(context)
    fun showSettings(context: ComponentActivity, onClosed: () -> Unit = {}) = showTheme2Settings(context, onClosed)
    private fun attachExisting(activity: LauncherUI) {
        if (sessions.containsKey(activity) || activity.isFinishing || activity.isDestroyed) return
        runCatching {
            val home = activity.reflekt().firstMethod { name = "getHomeUI"; parameters() }.invoke() ?: return
            val tabs = home.reflekt().firstMethod { name = "getMainTabUI"; parameters() }.invoke() ?: return
            val pager = tabs.reflekt().firstField { name = "mViewPager" }.get() as? WxViewPager ?: return
            if (pager.parent !is FrameLayout) return
            val adapter = tabs.reflekt().firstField { name = "mTabsAdapter" }.get() ?: return
            sessions[activity] = Session(activity, pager, adapter).also { it.attach() }
        }.onFailure { WeLogger.w("Theme2", "Home screen is not ready", it) }
    }
    private fun bitmap(asset: String): Bitmap = cache[asset] ?: Theme2Store.decode(Theme2Store.asset(asset)).also { cache.put(asset, it) }

    private class Session(val activity: LauncherUI, val pager: WxViewPager, val adapter: Any) {
        private val parent = pager.parent as FrameLayout
        private val image = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP; isClickable = false; isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        private val backgrounds = WeakHashMap<View, Drawable?>()
        private val handles = mutableListOf<HookHandle>()
        private var resumed = true
        private var lastTab = -1
        private var lastAsset = ""
        private var attached = false
        private var imageReady = false
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private var decodeJob: Job? = null
        private var generation = 0L
        private val globalLayout = ViewTreeObserver.OnGlobalLayoutListener { update() }
        fun attach() {
            attached = true
            parent.addView(image, parent.indexOfChild(pager), FrameLayout.LayoutParams(1, 1))
            pager.viewTreeObserver.addOnGlobalLayoutListener(globalLayout)
            handles += adapter.reflekt().firstMethod { name = "onPageSelected"; parameters(Int::class) }.hookAfterDirectly {
                if (thisObject === adapter) requestRefresh()
            }
            requestRefresh()
        }
        fun requestRefresh(reload: Boolean = true) {
            if (reload) { generation++; decodeJob?.cancel(); lastTab = -1 }
            pager.post { if (attached) update() }
        }
        fun resumeImages() { resumed = true; requestRefresh() }
        fun suspendImages() {
            resumed = false; generation++; decodeJob?.cancel(); lastTab = -1; imageReady = false
            image.visibility = View.GONE; restoreBackgrounds()
            WeChatGlass.wallpaperChanged(image)
        }
        private fun restoreBackgrounds() {
            backgrounds.entries.toList().forEach { (view, background) -> view.background = background }
            backgrounds.clear()
        }
        private fun clearContainers(view: View) {
            // Only main-tab containers. Text/image/button backgrounds retain their semantics.
            if (view !is ViewGroup) return
            if (view.background != null && view.background !is WeChatGlassDrawable) {
                if (!backgrounds.containsKey(view)) backgrounds[view] = view.background
                view.background = null
            }
            for (index in 0 until view.childCount) clearContainers(view.getChildAt(index))
        }
        private fun update() {
            if (!attached) return
            val tab = pager.currentItem
            val style = config.tabs.getOrNull(tab)
            if (!resumed || activity.currentFragmet != null || tab !in 0..3 || style == null || style.asset.isBlank()) {
                decodeJob?.cancel(); imageReady = false
                val wasVisible = image.visibility == View.VISIBLE
                image.visibility = View.GONE
                if (wasVisible) WeChatGlass.wallpaperChanged(image)
                restoreBackgrounds(); lastTab = -1; lastAsset = ""; return
            }
            if (lastTab != tab || lastAsset != style.asset) {
                decodeJob?.cancel(); restoreBackgrounds(); imageReady = false
                image.visibility = View.GONE; image.setImageDrawable(null)
                WeChatGlass.wallpaperChanged(image)
                lastTab = tab; lastAsset = style.asset
                val requestedGeneration = generation
                decodeJob = scope.launch {
                    try {
                        val decoded = withContext(imageDispatcher) { bitmap(style.asset) }
                        if (attached && resumed && requestedGeneration == generation && lastTab == tab && lastAsset == style.asset) {
                            image.setImageBitmap(decoded); imageReady = true; update()
                            WeChatGlass.wallpaperChanged(image)
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        WeLogger.e("Theme2", "Theme image could not be loaded", error)
                    }
                }
            }
            val old = image.layoutParams as FrameLayout.LayoutParams
            if (old.width != pager.width || old.height != pager.height || old.leftMargin != pager.left || old.topMargin != pager.top) {
                image.layoutParams = FrameLayout.LayoutParams(pager.width, pager.height).apply { leftMargin = pager.left; topMargin = pager.top }
            }
            image.alpha = style.opacity / 100f
            image.visibility = if (imageReady) View.VISIBLE else View.GONE
            // WxViewPager's onLayout positions pages horizontally inside this exact subtree.
            if (imageReady) clearContainers(pager)
        }
        fun detach() {
            attached = false; scope.cancel()
            suspendImages(); if (pager.viewTreeObserver.isAlive) pager.viewTreeObserver.removeOnGlobalLayoutListener(globalLayout)
            handles.forEach { it.unhook() }; handles.clear(); parent.removeView(image); image.setImageDrawable(null)
        }
    }
    override fun onCreateView(param: dev.ujhhgtg.wekit.utils.HookParam, view: View) {
        applyBubble(view, WeChatMessageViewApi.getMsgInfoFromParam(param))
    }
    private fun restoreBubble(view: View) {
        val saved = bubbles.remove(view) ?: return
        view.background = saved.background
        view.setPadding(saved.left, saved.top, saved.right, saved.bottom)
        saved.textColor?.let { color ->
            if (view is TextView) view.setTextColor(color)
            else view.reflekt().firstMethod { name = "setTextColor"; parameters(Int::class); superclass() }.invoke(color)
        }
    }
    private fun restoreRow(row: View) { rowBubbles.remove(row)?.let(::restoreBubble) }
    private fun applyBubble(row: View, message: MessageInfo) {
        restoreRow(row)
        if (!isActive || !config.bubbles || message.typeCode !in setOf(1, 16777265, 822083633, 805306417)) return
        val holder = row.tag ?: return
        val bubble = holder.reflekt().firstMethod { name = "getMainContainerView"; parameters(); superclass() }.invoke() as? View ?: return
        val getColor = if (bubble is TextView) bubble.currentTextColor else
            bubble.reflekt().firstMethodOrNull { name = "getCurrentTextColor"; parameters(); superclass() }?.invoke() as? Int
        val current = bubble.background
        val saved = BubbleSaved(if (current is WeChatGlassDrawable) current.original else current, getColor, bubble.paddingLeft, bubble.paddingTop, bubble.paddingRight, bubble.paddingBottom)
        bubbles[bubble] = saved; rowBubbles[row] = bubble
        val right = message.isSend == 1
        bubble.background = GradientDrawable().apply {
            setColor(if (right) config.outgoing else config.incoming)
            cornerRadius = config.bubbleRadiusDp * bubble.resources.displayMetrics.density
        }
        bubble.setPadding(saved.left, saved.top, saved.right, saved.bottom)
        val color = if (right) config.outgoingText else config.incomingText
        if (bubble is TextView) bubble.setTextColor(color)
        else if (getColor != null) bubble.reflekt().firstMethod { name = "setTextColor"; parameters(Int::class); superclass() }.invoke(color)
    }
    override fun onMessageViewRecycled(view: View, message: MessageInfo) = restoreRow(view)
    override fun onMessageViewDetached(view: View, message: MessageInfo) = restoreRow(view)
    override fun onMessageViewAttached(view: View, message: MessageInfo) = applyBubble(view, message)
}
