package dev.ujhhgtg.wekit.features.items.beautify

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.TextView
import dev.ujhhgtg.wekit.activity.settings.wuyu.GlassControl
import dev.ujhhgtg.wekit.activity.settings.wuyu.WuyuVisualPreferences as Visuals
import dev.ujhhgtg.wekit.utils.android.isDarkMode
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

/** Snapshot shared by all native surfaces. No preference reads in scrolling or drawing. */
class WeChatGlassMaterial {
    val economy = Visuals.economy
    val tint = 1f - Visuals[GlassControl.TRANSPARENCY] / 100f
    val radius = Visuals[GlassControl.RADIUS]
    val light = Visuals[GlassControl.LIGHT] / 100f
    val blur = if (economy) 0 else Visuals[GlassControl.BLUR]
    val lens = if (economy) 0 else Visuals[GlassControl.LENS]
    val shadow = if (economy) 0 else Visuals[GlassControl.SHADOW]
    val motion = if (economy) 0f else Visuals[GlassControl.MOTION] / 100f
    val speed = Visuals[GlassControl.SPEED] / 100f
    val regions = WeChatGlassRegion.entries.filterTo(mutableSetOf()) { Visuals.enabled(it) }
}

enum class GlassSurface { BACKPLATE, BAR, FIELD, ACTION, BUTTON, ICON, INCOMING, OUTGOING }

/**
 * A background only. Text, hit boxes, accessibility, icon drawables and click / touch
 * listeners belong to WeChat. Never render a view tree, video or message into a bitmap.
 */
class WeChatGlassDrawable(
    view: View,
    val original: Drawable?,
    val surface: GlassSurface,
    val material: WeChatGlassMaterial,
    wallpaper: ImageView?,
) : Drawable() {
    private val target = WeakReference(view)
    private val source = WeakReference(wallpaper)
    private val dp = view.resources.displayMetrics.density
    private val dark = view.context.isDarkMode
    private val textIsLight = (view as? TextView)?.currentTextColor?.let { Color.luminance(it) > 0.55f }
    private val face = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val shine = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val clip = Path()
    private var radius = 0f
    private var opacity = 255
    private var active = true
    private var focused = false
    private var pressed = false
    private var pressure = 0f
    private var hotspotX = Float.NaN
    private var hotspotY = Float.NaN
    private var animation: ValueAnimator? = null
    private var plane: GlassWallpaper? = null

    fun hasSource(image: ImageView?) = source.get() === image
    override fun isStateful() = true
    override fun getMinimumWidth() = original?.minimumWidth ?: 0
    override fun getMinimumHeight() = original?.minimumHeight ?: 0
    override fun getIntrinsicWidth() = original?.intrinsicWidth ?: -1
    override fun getIntrinsicHeight() = original?.intrinsicHeight ?: -1
    override fun getPadding(out: Rect) = original?.getPadding(out) ?: super.getPadding(out)
    override fun getOutline(outline: Outline) {
        if (surface == GlassSurface.BACKPLATE) {
            outline.setEmpty()
            return
        }
        outline.setRoundRect(bounds, radius)
        outline.alpha = 0.65f * opacity / 255f
    }
    @Deprecated("Platform opacity API")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
    override fun getAlpha() = opacity
    override fun setAlpha(alpha: Int) {
        if (opacity == alpha) return
        opacity = alpha.coerceIn(0, 255)
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        face.colorFilter = colorFilter
        invalidateSelf()
    }

    private fun tone(rgb: Int, strength: Float) =
        (rgb and 0x00ffffff) or ((255 * strength.coerceIn(0f, 1f)).roundToInt() shl 24)

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        if (bounds.isEmpty || surface == GlassSurface.BACKPLATE) {
            box.setEmpty()
            plane = null
            return
        }
        val small = minOf(bounds.width(), bounds.height()).toFloat()
        val bubble = surface == GlassSurface.INCOMING || surface == GlassSurface.OUTGOING
        val button = surface == GlassSurface.ACTION || surface == GlassSurface.BUTTON
        val accent = surface == GlassSurface.ACTION || surface == GlassSurface.OUTGOING
        val shade = when {
            textIsLight != null && (button || bubble || surface == GlassSurface.FIELD) -> textIsLight
            surface == GlassSurface.OUTGOING -> false
            else -> dark
        }
        radius = minOf(small * 0.49f, material.radius * dp * when {
            surface == GlassSurface.BAR -> 0.66f
            bubble -> 0.62f
            else -> 1f
        })
        rim.strokeWidth = minOf(small * 0.08f, dp * (0.6f + material.lens * 0.045f))
        box.set(bounds)
        box.inset(rim.strokeWidth * 0.55f, rim.strokeWidth * 0.55f)
        clip.rewind()
        clip.addRoundRect(box, radius, radius, Path.Direction.CW)
        val tint = when {
            accent && shade -> 0x006446
            accent -> 0x91f5b7
            shade -> 0x142632
            else -> 0xf4fbff
        }
        val strength = when {
            button -> 0.84f
            bubble -> 0.68f
            surface == GlassSurface.ICON -> 0.18f
            surface == GlassSurface.FIELD -> 0.65f
            else -> 0.52f
        }
        val alpha = strength + (1f - strength) * material.tint
        val light = material.light * if (shade) 0.58f else 1f
        val frost = material.blur / 36f
        val depth = material.shadow / 12f
        face.shader = LinearGradient(box.left, box.top, box.left, box.bottom,
            intArrayOf(tone(if (accent) tint else if (shade) 0x374654 else 0xffffff, alpha + light * 0.11f),
                tone(tint, alpha + frost * 0.04f), tone(tint, alpha - 0.06f),
                tone(if (accent) tint else if (shade) 0x25354a else 0xcce2ee, alpha + depth * 0.12f)),
            floatArrayOf(0f, 0.28f, 0.75f, 1f), Shader.TileMode.CLAMP)
        rim.shader = LinearGradient(box.left, box.top, box.right, box.bottom,
            intArrayOf(tone(Color.WHITE, light), tone(Color.WHITE, light * 0.16f),
                tone(0x366889, depth * 0.32f), tone(Color.WHITE, light * 0.88f)),
            floatArrayOf(0f, 0.35f, 0.68f, 1f), Shader.TileMode.CLAMP)
        shine.shader = RadialGradient(0f, 0f, small.coerceIn(26 * dp, 94 * dp),
            Color.WHITE, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        plane = null
    }

    override fun setHotspot(x: Float, y: Float) {
        hotspotX = x
        hotspotY = y
        if (pressure > 0f) invalidateSelf()
    }

    override fun onStateChange(state: IntArray): Boolean {
        val down = android.R.attr.state_pressed in state
        val enabled = android.R.attr.state_enabled in state
        val focus = android.R.attr.state_focused in state || android.R.attr.state_selected in state
        if (down == pressed && focused == focus && enabled == active) return false
        active = enabled
        focused = focus
        if (pressed != down) {
            pressed = down
            animation?.cancel()
            val end = if (pressed) 1f else 0f
            if (material.motion > 0f && ValueAnimator.areAnimatorsEnabled() && isVisible && callback != null) {
                animation = ValueAnimator.ofFloat(pressure, end).apply {
                    duration = ((if (down) 90 else 275) / material.speed).toLong()
                    interpolator = if (down) DecelerateInterpolator() else OvershootInterpolator(1.5f)
                    addUpdateListener {
                        pressure = it.animatedValue as Float
                        invalidateSelf()
                    }
                    start()
                }
            } else pressure = end
        }
        invalidateSelf()
        return true
    }

    override fun jumpToCurrentState() {
        animation?.cancel()
        animation = null
        pressure = if (pressed) 1f else 0f
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        if (box.isEmpty || bounds.isEmpty || opacity == 0) return
        val save = canvas.save()
        val alpha = if (active) opacity else (opacity * 0.49f).roundToInt()
        val amount = pressure * material.motion
        if (amount != 0f) {
            val travel = (64f * dp / box.height()).coerceAtMost(1f)
            canvas.scale(1f - amount * 0.022f * travel, 1f - amount * 0.067f * travel,
                box.centerX(), box.centerY())
        }
        if (Build.VERSION.SDK_INT >= 31 && canvas.isHardwareAccelerated && !material.economy &&
            (surface == GlassSurface.BAR || surface == GlassSurface.FIELD) && opacity == 255) {
            val image = source.get()
            val view = target.get()
            if (image != null && view != null && image.isShown && image.rootView === view.rootView) {
                val layer = plane ?: GlassWallpaper().also { plane = it }
                layer.draw(canvas, image, view, bounds, clip, radius, dp, material)
            }
        }
        face.alpha = alpha
        canvas.drawRoundRect(box, radius, radius, face)
        rim.alpha = if (focused) alpha else (alpha * 0.8f).roundToInt()
        canvas.drawRoundRect(box, radius, radius, rim)
        if (pressure > 0f || focused) {
            canvas.clipPath(clip)
            val x = if (hotspotX.isFinite()) hotspotX else box.centerX()
            val y = if (hotspotY.isFinite()) hotspotY else box.centerY()
            canvas.translate(x, y)
            shine.alpha = (alpha * material.light * (0.11f + pressure * 0.27f)).roundToInt().coerceIn(0, 255)
            if (material.motion > 0f || focused) canvas.drawPaint(shine)
            else {
                // Keep a press indication even with motion/animations switched off.
                canvas.drawColor(tone(Color.BLACK, 0.09f))
            }
        }
        canvas.restoreToCount(save)
    }
}
