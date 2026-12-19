package dev.ujhhgtg.wekit.features.items.shortcuts

import android.app.Activity
import android.app.Application
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import com.tencent.mm.ui.LauncherUI
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.android.getTopMostActivity
import dev.ujhhgtg.wekit.utils.android.isDarkMode
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/** The host owns searching; this button replaces only the home title's visual/hit area. */
object HomeTitleSearch : ClickableFeature() {
    override val technicalId = "主页搜索框"
    override val nameRes = R.string.wuyu142_search_name
    override val descriptionRes = R.string.wuyu142_search_description
    override val categoryIds = listOf(FeatureCategoryIds.BEAUTIFY)
    private val main = Handler(Looper.getMainLooper())
    private val bindings = WeakHashMap<Activity, Binding>()
    private var installed = false
    private class Binding(val root: WeakReference<FrameLayout>, val pill: WeakReference<TextView>,
                          val listener: ViewTreeObserver.OnPreDrawListener) {
        var title = WeakReference<TextView>(null)
        var titleAlpha = 1f
        var titleAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        var palette: Boolean? = null
        var lastBounds: List<Int> = emptyList()
        var visible = false
        var failed = false
    }
    private val lifecycle = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(activity: Activity) { if(activity is LauncherUI) attach(activity) }
        override fun onActivityStopped(activity: Activity) { detach(activity) }
        override fun onActivityDestroyed(activity: Activity) { detach(activity) }
        override fun onActivityCreated(activity: Activity,savedInstanceState: Bundle?) = Unit
        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity,outState: Bundle) = Unit
    }
    override fun onEnable() {
        HostInfo.application.registerActivityLifecycleCallbacks(lifecycle); installed=true
        main.post { if(isActive) (getTopMostActivity() as? LauncherUI)?.let(::attach) }
    }
    override fun onDisable() {
        if(installed) HostInfo.application.unregisterActivityLifecycleCallbacks(lifecycle)
        installed=false
        main.post { bindings.keys.toList().forEach(::detach) }
    }
    private fun attach(activity: LauncherUI) {
        if(!isActive || activity.isDestroyed || activity.isFinishing) return
        val root=activity.window.decorView as? FrameLayout ?: return
        if(bindings[activity]?.root?.get() === root) return
        detach(activity)
        val weakActivity=WeakReference(activity)
        val pill=TextView(activity).apply {
            text="搜索"; contentDescription="微信搜索"; textSize=16f; gravity=Gravity.CENTER
            isClickable=true; isFocusable=true; visibility=View.GONE
            setOnClickListener { weakActivity.get()?.let { HomeShortcutLauncher.open(it,HomeShortcutContract.SEARCH) } }
        }
        root.addView(pill,FrameLayout.LayoutParams(1,1,Gravity.TOP or Gravity.LEFT))
        val listener=ViewTreeObserver.OnPreDrawListener {
            weakActivity.get()?.let { page -> bindings[page]?.let { binding ->
                if(!binding.failed) try { reconcile(page,binding) } catch(error:Exception) {
                    binding.failed=true; hide(binding)
                    WeLogger.e("HomeTitleSearch","home search attachment failed",error)
                }
            } }
            true
        }
        bindings[activity]=Binding(WeakReference(root),WeakReference(pill),listener)
        root.viewTreeObserver.addOnPreDrawListener(listener)
    }
    private fun hide(binding: Binding) {
        binding.pill.get()?.visibility=View.GONE
        if(binding.visible) binding.title.get()?.let {
            it.alpha=binding.titleAlpha; it.importantForAccessibility=binding.titleAccessibility
        }
        binding.visible=false
    }
    private fun detach(activity: Activity) {
        val binding=bindings.remove(activity) ?: return
        hide(binding)
        binding.root.get()?.viewTreeObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(binding.listener)
        binding.pill.get()?.let { (it.parent as? ViewGroup)?.removeView(it) }
    }
    private fun reconcile(activity: LauncherUI,binding: Binding) {
        val root=binding.root.get() ?: return
        val pill=binding.pill.get() ?: return
        if(!isActive || activity.isDestroyed || activity.isFinishing || activity.currentFragmet!=null) { hide(binding); return }
        val title=binding.title.get()?.takeIf { it.isAttachedToWindow } ?: root.findViewById<TextView>(android.R.id.title)
        if(title==null || !title.isShown || title.width<=0 || title.height<=0) { hide(binding); return }
        if(binding.title.get() !== title) {
            hide(binding); binding.title=WeakReference(title); binding.titleAlpha=title.alpha
            binding.titleAccessibility=title.importantForAccessibility
        }
        var parent=title.parent as? ViewGroup ?: return
        var titleBranch: View=title
        val density=activity.resources.displayMetrics.density
        fun dp(n:Int)=(n*density).toInt()
        // Some host themes wrap the title in a narrow container inside the real toolbar.
        repeat(3) {
            val outer=parent.parent as? ViewGroup
            if(parent.width<dp(160) && outer!=null && outer!==root && outer.height in dp(28)..dp(100)) {
                titleBranch=parent; parent=outer
            }
        }
        val rootAt=IntArray(2);val parentAt=IntArray(2);val titleAt=IntArray(2)
        root.getLocationInWindow(rootAt);parent.getLocationInWindow(parentAt);title.getLocationInWindow(titleAt)
        val top=parentAt[1]-rootAt[1];val height=minOf(dp(40),parent.height-dp(4))
        if(height<dp(28) || top<0 || top>root.height/3) { hide(binding); return }
        val rowTop=titleAt[1];val rowBottom=rowTop+title.height
        val obstacles=mutableListOf<TitleSearchBounds.Span>()
        for(i in 0 until parent.childCount) {
            val view=parent.getChildAt(i)
            if(view===titleBranch || !view.isShown || view.alpha==0f || view.width==0) continue
            val at=IntArray(2);view.getLocationInWindow(at)
            // Sibling toolbar controls (avatar, search and plus) always keep their hit area.
            if(at[1]<rowBottom && at[1]+view.height>rowTop)
                obstacles += TitleSearchBounds.Span(at[0]-rootAt[0],at[0]-rootAt[0]+view.width)
        }
        val span=TitleSearchBounds.fit(parentAt[0]-rootAt[0]+parent.paddingLeft+dp(6),
            parentAt[0]-rootAt[0]+parent.width-parent.paddingRight-dp(6),
            titleAt[0]-rootAt[0]+title.width/2,obstacles,dp(6),dp(88))
        if(span==null) { hide(binding); return }
        val width=minOf(span.right-span.left,dp(420))
        val left=span.left+(span.right-span.left-width)/2
        val y=top+(parent.height-height)/2
        val bounds=listOf(left,y,width,height)
        if(binding.lastBounds!=bounds) {
            pill.layoutParams=FrameLayout.LayoutParams(width,height,Gravity.TOP or Gravity.LEFT).apply { leftMargin=left;topMargin=y }
            binding.lastBounds=bounds
        }
        val dark=activity.isDarkMode
        if(binding.palette!=dark) {
            val tint=if(dark) Color.rgb(215,220,225) else Color.rgb(102,110,120)
            val background=GradientDrawable().apply { cornerRadius=dp(18).toFloat();setColor(if(dark) 0xee303338.toInt() else 0xeef1f3f5.toInt());setStroke(dp(1).coerceAtLeast(1),if(dark) 0x335e6770 else 0x22727c87) }
            pill.background=RippleDrawable(ColorStateList.valueOf(0x22428866),background,null)
            pill.setTextColor(tint)
            activity.getDrawable(android.R.drawable.ic_menu_search)?.mutate()?.let { icon ->
                icon.setTint(tint);icon.setBounds(0,0,dp(20),dp(20));pill.setCompoundDrawables(icon,null,null,null)
            }
            pill.compoundDrawablePadding=dp(6);pill.setPadding(dp(14),0,dp(14),0)
            binding.palette=dark
        }
        title.alpha=0f;title.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        pill.visibility=View.VISIBLE;binding.visible=true
    }
    override fun onClick(context: ComponentActivity) = showComposeDialog(context) {
        AlertDialogContent(title={Text("主页搜索框")},text={Text("开启后将首页顶栏标题替换为圆角大搜索框，点击打开微信原生搜索。保留头像、右侧搜索及＋按钮；进入聊天页自动收起，关闭功能恢复标题。")},dismissButton={TextButton(onDismiss){Text("关闭")}})
    }
}
