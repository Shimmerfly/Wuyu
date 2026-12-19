package dev.ujhhgtg.wekit.features.items.chat

import android.view.View
import android.view.ViewGroup
import android.app.Activity
import android.os.SystemClock
import android.widget.Button
import android.widget.TextView
import androidx.core.view.isVisible
import java.lang.ref.WeakReference
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.data
import dev.ujhhgtg.wekit.dexkit.dsl.dexClass
import dev.ujhhgtg.wekit.dexkit.dsl.dexMethod
import dev.ujhhgtg.wekit.dexkit.dsl.dexField
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.core.SwitchFeature
import java.util.WeakHashMap
import dev.ujhhgtg.wekit.wuyudex.WuyuDexBridge

object AutoViewOriginalMedia : SwitchFeature(), IResolveDex {
    private val lastSearch = WeakHashMap<Any, Long>()
    private data class ImageScan(val page: Int, val remaining: Int)
    private val imageScans = WeakHashMap<Activity, ImageScan>()
    private val completedPage = WeakHashMap<Activity, Int>()

    override val technicalId = "自动查看原图"
    override val nameRes = R.string.feature_auto_view_original_media_name
    override val categoryIds = listOf(FeatureCategoryIds.CHAT)
    override val descriptionRes = R.string.feature_auto_view_original_media_description

    private const val MEDIA_DOWNLOAD_TEXT_CLASS =
        "com.tencent.mm.plugin.media.view.download.MediaDownloadText"

    private val methodSetImageHdImgBtnVisibility by dexMethod()
    private val fieldHdImageAction by dexField()
    private val methodCheckNeedShowOriginVideoBtn by dexMethod()
    private val classMediaGalleryVideoBottomBarLayer by dexClass()
    private val methodUpdateMediaGalleryVideoOriginButton by dexMethod()
    private val classMediaGalleryChatLiveBottomBarLayer by dexClass()
    private val methodBindMediaGalleryChatLiveBottomBar by dexMethod()

    private val lastLivePhotoBindings = WeakHashMap<Any, Any>()

    private val originalImageLabels = listOf("查看原图", "查看原圖", "Full Image", "View Full Image")
    private val originalVideoLabels = listOf("查看原视频", "查看原影片", "Original quality", "View Full Video")

    override fun resolveDex(dexKit: WuyuDexBridge) {
        val results = dexKit.findMethod {
            matcher {
                declaredClass = "com.tencent.mm.ui.chatting.gallery.ImageGalleryUI"
                usingEqStrings("setHdImageActionDownloadable")
            }
        }.ifEmpty {
            dexKit.findMethod {
                matcher {
                    declaredClass = "com.tencent.mm.ui.chatting.gallery.ImageGalleryUI"
                    usingEqStrings("setImageHdImgBtnVisibility")
                }
            }
        }
        val imageAction = results.single()
        methodSetImageHdImgBtnVisibility.setDescriptor(imageAction)
        val buttons = imageAction.usingFields.map { it.field }.distinctBy { it.descriptor }
            .filter { it.declaredClassName == imageAction.declaredClassName && it.typeName == "android.widget.Button" }
        when (buttons.size) {
            0 -> fieldHdImageAction.setPlaceholderDescriptor(
                expectedFailure = true, reason = "legacy gallery has no directly referenced HD Button",
            )
            1 -> fieldHdImageAction.setDescriptor(buttons.single())
            else -> error("ambiguous original-image actions: ${buttons.map { it.descriptor }}")
        }

        methodCheckNeedShowOriginVideoBtn.find(dexKit) {
            matcher {
                declaredClass = "com.tencent.mm.ui.chatting.gallery.ImageGalleryUI"
                usingEqStrings("checkNeedShowOriginVideoBtn")
            }
        }

        classMediaGalleryVideoBottomBarLayer.find(dexKit) {
            matcher {
                usingEqStrings("MediaGallery.VideoBottomBarLayer")
            }
        }

        val chatLiveBottomBarLayers = dexKit.findClass {
            matcher {
                methods {
                    add {
                        name = "<init>"
                        paramCount = 1
                        usingEqStrings("MediaGallery.ChatLiveBottomBarLayer")
                    }
                }
            }
        }

        when (chatLiveBottomBarLayers.size) {
            0 -> {
                classMediaGalleryChatLiveBottomBarLayer.setPlaceholderDescriptor(
                    expectedFailure = true,
                    reason = "chat live-photo bottom bar is absent; using common media controls",
                )
                methodUpdateMediaGalleryVideoOriginButton.setPlaceholderDescriptor(
                    expectedFailure = true,
                    reason = "layered original-video controls are absent",
                )
                methodBindMediaGalleryChatLiveBottomBar.setPlaceholderDescriptor(
                    expectedFailure = true,
                    reason = "chat live-photo bottom bar is absent",
                )
                return
            }

            1 -> classMediaGalleryChatLiveBottomBarLayer.setDescriptor(
                chatLiveBottomBarLayers.single()
            )

            else -> error(
                "multiple MediaGallery.ChatLiveBottomBarLayer classes found: " +
                    chatLiveBottomBarLayers.joinToString { it.name }
            )
        }

        methodBindMediaGalleryChatLiveBottomBar.find(dexKit) {
            matcher {
                declaredClass(classMediaGalleryChatLiveBottomBarLayer.data.name)
                paramCount = 1
                returnType = "void"
                usingEqStrings("bindContext", "msgInfo")
            }
        }

        val updateVideoOriginButtonMethods = dexKit.findMethod {
            matcher {
                declaredClass(classMediaGalleryVideoBottomBarLayer.data.name)
                paramTypes("java.lang.String", "boolean")
                returnType = "void"
                usingEqStrings("getString(...)")
            }
        }

        when (updateVideoOriginButtonMethods.size) {
            0 -> methodUpdateMediaGalleryVideoOriginButton.setPlaceholderDescriptor(
                expectedFailure = true,
                reason = "layered original-video controls are absent",
            )

            1 -> methodUpdateMediaGalleryVideoOriginButton.setDescriptor(
                updateVideoOriginButtonMethods.single()
            )

            else -> error(
                "multiple layered original-video update methods found: " +
                    updateVideoOriginButtonMethods.joinToString { it.descriptor }
            )
        }
    }

    override fun onEnable() {
        methodSetImageHdImgBtnVisibility.hookAfter {
            scheduleOriginalImage(thisObject as Activity)
        }

        methodCheckNeedShowOriginVideoBtn.hookAfter {
            clickVisibleOriginalMediaButtons(thisObject!!)
        }

        if (!methodUpdateMediaGalleryVideoOriginButton.isPlaceholder) {
            methodUpdateMediaGalleryVideoOriginButton.hookAfter {
                if (args[1] as Boolean) return@hookAfter

                val binding = thisObject!!.reflekt().firstField {
                    type { !it.isPrimitive }
                }.get()!!
                clickVisibleOriginalMediaButtons(binding)
            }
            methodBindMediaGalleryChatLiveBottomBar.hookAfter {
                val layer = thisObject!!
                val bindContext = args[0]!!
                if (lastLivePhotoBindings[layer] === bindContext) return@hookAfter
                lastLivePhotoBindings[layer] = bindContext

                val binding = layer.reflekt().firstField {
                    type { candidate ->
                        candidate.reflekt().fields {
                            type = MEDIA_DOWNLOAD_TEXT_CLASS
                        }.isNotEmpty()
                    }
                }.get()!!
                val originalImageControl = binding.reflekt().firstField {
                    type = MEDIA_DOWNLOAD_TEXT_CLASS
                }.get() as View

                originalImageControl.post {
                    if (lastLivePhotoBindings[layer] === bindContext &&
                        originalImageControl.isShown &&
                        originalImageControl.isEnabled &&
                        originalImageControl.hasVisibleOriginalMediaLabel()
                    ) {
                        originalImageControl.performClick()
                    }
                }
            }
        }
    }

    private fun scheduleOriginalImage(activity: Activity) {
        val page = galleryPage(activity)
        if (page == null) {
            locateVisibleOriginalMediaButton(activity, imageOnly = true)?.performClick()
            return
        }
        if (imageScans[activity]?.page == page) return
        if (completedPage[activity] == page) return
        completedPage.remove(activity)
        postImageScan(activity, ImageScan(page, remaining = 4))
    }

    private fun galleryPage(activity: Activity): Int? {
        val pager = activity.reflekt().firstFieldOrNull {
            type = "com.tencent.mm.ui.base.MMViewPager"
            superclass()
        }?.get() ?: return null
        return pager.reflekt().firstMethod {
            name = "getCurrentItem"
            parameters()
            superclass()
        }.invoke() as Int
    }

    private fun postImageScan(activity: Activity, scan: ImageScan) {
        val decor = activity.window.decorView
        imageScans[activity] = scan
        val owner = WeakReference(activity)
        decor.postDelayed({
            val current = owner.get() ?: return@postDelayed
            if (imageScans[current] !== scan) return@postDelayed
            if (!isActive || !isEnabled || current.isFinishing || current.isDestroyed ||
                galleryPage(current) != scan.page) {
                imageScans.remove(current)
                return@postDelayed
            }
            val native = if (fieldHdImageAction.isPlaceholder) null
                else fieldHdImageAction.field.get(current) as Button?
            val control = native?.takeIf {
                it.isAttachedToWindow && it.isShown && it.isEnabled && it.hasOnClickListeners()
            } ?: locateVisibleOriginalMediaButton(current, imageOnly = true)
            if (control != null) {
                // Keep this scan registered until the synchronous click returns; WeChat
                // can update the same control again inside the click handler.
                try {
                    if (control.performClick()) completedPage[current] = scan.page
                } finally {
                    if (imageScans[current] === scan) imageScans.remove(current)
                }
            } else if (scan.remaining > 0) {
                postImageScan(current, scan.copy(remaining = scan.remaining - 1))
            } else {
                imageScans.remove(current)
            }
        }, 80L)
    }

    private fun clickVisibleOriginalMediaButtons(owner: Any) {
        val now = SystemClock.elapsedRealtime()
        if (now - (lastSearch[owner] ?: Long.MIN_VALUE / 2) < 1_200L) return
        val control = locateVisibleOriginalMediaButton(owner, videoOnly = true) ?: return
        if (control.performClick()) lastSearch[owner] = now
    }

    private fun locateVisibleOriginalMediaButton(owner: Any, imageOnly: Boolean = false, videoOnly: Boolean = false): View? {
        val roots = mutableListOf<View>()
        if (owner is Activity) roots += owner.window.decorView
        if (owner is View) roots += owner
        owner.reflekt().fields {
            type { View::class.java.isAssignableFrom(it) }
        }.forEach {
            (it.get() as? View)?.let(roots::add)
        }
        val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<View, Boolean>())
        val matches = linkedSetOf<View>()
        val queue = java.util.ArrayDeque<View>().apply { addAll(roots) }
        while (queue.isNotEmpty() && seen.size < 4_000) {
            val view = queue.removeFirst()
            if (!seen.add(view) || !view.isShown || !view.isEnabled) continue
            val isRelevant = view is TextView && when {
                imageOnly -> view.text.isOriginalImageLabel()
                videoOnly -> view.text.isOriginalVideoLabel()
                else -> view.text.isOriginalMediaLabel()
            }
            if (isRelevant) {
                val control = if (view.isClickable) view else (view.parent as? View)?.takeIf {
                    it.isClickable && it.isEnabled && it.isShown
                }
                if (control != null && control.isAttachedToWindow && control.hasOnClickListeners()) matches += control
            }
            if (view is ViewGroup) repeat(view.childCount) { queue.add(view.getChildAt(it)) }
        }
        // More than one matching action needs user choice; do not click an arbitrary candidate.
        return matches.singleOrNull()
    }

    override fun onDisable() {
        lastSearch.clear()
        lastLivePhotoBindings.clear()
        imageScans.clear()
        completedPage.clear()
    }

    private fun CharSequence.isOriginalImageLabel(): Boolean =
        originalImageLabels.any { trimStart().startsWith(it, ignoreCase = true) }

    private fun CharSequence.isOriginalVideoLabel(): Boolean =
        originalVideoLabels.any { trimStart().startsWith(it, ignoreCase = true) }

    private fun View.hasVisibleOriginalMediaLabel(): Boolean =
        reflekt().fields {
            type = TextView::class
        }.any {
            val textView = it.get() as TextView
            textView.isVisible && textView.text.isOriginalMediaLabel()
        }

    private fun CharSequence.isOriginalMediaLabel(): Boolean =
        isOriginalImageLabel() || isOriginalVideoLabel()
}
