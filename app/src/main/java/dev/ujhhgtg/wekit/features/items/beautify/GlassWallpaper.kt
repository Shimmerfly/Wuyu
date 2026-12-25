package dev.ujhhgtg.wekit.features.items.beautify

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.view.View
import android.widget.ImageView
import androidx.annotation.RequiresApi
import dev.ujhhgtg.wekit.ui.content.liquid.ROUNDED_RECT_REFRACTION_SHADER
import dev.ujhhgtg.wekit.utils.WeLogger
import java.lang.ref.WeakReference

/** One reusable hardware plane per stationary surface. The sole input is the wallpaper's
 * bitmap, never a screenshot, another control, or a canvas recording of the host view. */
@RequiresApi(31)
class GlassWallpaper {
    private val layer = RenderNode("Wuyu wallpaper")
    private val imagePoint = IntArray(2)
    private val point = IntArray(2)
    private var bitmap = WeakReference<Bitmap>(null)
    private var generation = 0
    private var dx = 0
    private var dy = 0
    private val matrix = Matrix()
    private val imageBounds = Rect()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var failed = false

    fun draw(canvas: Canvas, image: ImageView, view: View, bounds: Rect, clip: Path,
             radius: Float, dp: Float, material: WeChatGlassMaterial) {
        if (failed || bounds.width().toLong() * bounds.height() > 1_100_000L) return
        val drawable = image.drawable as? BitmapDrawable ?: return
        val next = drawable.bitmap ?: return
        if (next.isRecycled || drawable.bounds.isEmpty || image.width == 0 || image.height == 0) return
        image.getLocationInWindow(imagePoint)
        view.getLocationInWindow(point)
        val x = imagePoint[0] + image.paddingLeft - point[0] - bounds.left
        val y = imagePoint[1] + image.paddingTop - point[1] - bounds.top
        val save = canvas.save()
        try {
            if (!layer.hasDisplayList()) {
                val w = bounds.width()
                val h = bounds.height()
                layer.setPosition(0, 0, w, h)
                val blurPx = (material.blur * dp).coerceAtMost(64f)
                var effect = if (blurPx > 0f)
                    RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP) else null
                if (Build.VERSION.SDK_INT >= 33 && material.lens > 0) {
                    val lens = refraction(w, h, radius, material.lens * dp)
                    effect = if (effect == null) lens else RenderEffect.createChainEffect(lens, effect)
                }
                layer.setRenderEffect(effect)
            }
            if (!layer.hasDisplayList() || next !== bitmap.get() || next.generationId != generation ||
                dx != x || dy != y || image.imageMatrix != matrix || drawable.bounds != imageBounds) {
                bitmap = WeakReference(next)
                generation = next.generationId
                dx = x
                dy = y
                matrix.set(image.imageMatrix)
                imageBounds.set(drawable.bounds)
                val recording = layer.beginRecording()
                try {
                    recording.translate(x.toFloat(), y.toFloat())
                    recording.concat(matrix)
                    recording.drawBitmap(next, null, imageBounds, paint)
                } finally { layer.endRecording() }
            }
            layer.alpha = image.alpha * drawable.alpha / 255f
            canvas.clipPath(clip)
            canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
            canvas.drawRenderNode(layer)
        } catch (error: RuntimeException) {
            failed = true
            layer.discardDisplayList()
            WeLogger.w("WeChatGlass", "Wallpaper effect unavailable; using translucent material", error)
        } finally { canvas.restoreToCount(save) }
    }

    @RequiresApi(33)
    private fun refraction(width: Int, height: Int, radius: Float, amount: Float): RenderEffect {
        val small = minOf(width, height).toFloat()
        val shader = RuntimeShader(ROUNDED_RECT_REFRACTION_SHADER).apply {
            setFloatUniform("size", width.toFloat(), height.toFloat())
            setFloatUniform("offset", 0f, 0f)
            setFloatUniform("cornerRadii", radius, radius, radius, radius)
            setFloatUniform("refractionHeight", minOf(small * 0.44f, amount * 1.35f))
            setFloatUniform("refractionAmount", -minOf(small * 0.28f, amount))
            setFloatUniform("rimOnly", 0f)
            setFloatUniform("depthEffect", 1f)
        }
        return RenderEffect.createRuntimeShaderEffect(shader, "content")
    }
}
