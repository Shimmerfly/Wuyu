package dev.ujhhgtg.wekit.features.items.chat

import android.content.Intent
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.dexMethod
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.core.SwitchFeature
import dev.ujhhgtg.wekit.features.items.system.NativeExperimentReads
import dev.ujhhgtg.wekit.wuyudex.WuyuDexBridge

object ForceLegacyMediaPicker : SwitchFeature(), IResolveDex {
    override val technicalId = "强制使用旧版微信选图"
    override val nameRes = R.string.wuyu145_legacy_picker_name
    override val descriptionRes = R.string.wuyu145_legacy_picker_desc
    override val categoryIds = listOf(FeatureCategoryIds.CHAT, FeatureCategoryIds.MOMENTS)

    private val momentsNewAlbum by dexMethod()
    private val normalRead by dexMethod()
    private val multiRead by dexMethod()
    private val legacyRedirect by dexMethod()

    override fun resolveDex(dexKit: WuyuDexBridge) {
        momentsNewAlbum.setDescriptor(dexKit.findMethod {
            matcher {
                returnType = "boolean"
                paramCount = 0
                usingEqStrings("enableNewAlbumAll", "enableNewAlbumAll:")
            }
        }.single())
        normalRead.setDescriptor(NativeExperimentReads.normal(dexKit))
        multiRead.setDescriptor(NativeExperimentReads.multi(dexKit))
        val gallery = checkNotNull(dexKit.getClassData("com.tencent.mm.plugin.gallery.ui.GalleryEntryUI"))
        legacyRedirect.setDescriptor(gallery.methods.single {
            it.name == "startActivityForResult" && it.paramTypeNames == listOf("android.content.Intent", "int")
        })
    }

    override fun onEnable() {
        // Use the caller's existing native legacy branch, preserving its requestCode and returned extras.
        momentsNewAlbum.hookBefore { result = false }
        listOf(normalRead, multiRead).forEach { read ->
            read.hookBefore {
                if (args[0] == "clicfg_local_media_picker_chatting_opt") result = "0"
            }
        }
        legacyRedirect.hookBefore {
            val intent = args[0] as? Intent ?: return@hookBefore
            if (args[1] != 0) return@hookBefore
            val source = intent.getIntExtra("query_source_type", -1)
            // SnsUIAction.selectPhoto sends source 4 plus KSnsFrom for publishing;
            // source 4 alone is also used by album picks from a comment.
            val isPublishingPick = source == 4 && intent.hasExtra("KSnsFrom")
            if (!isPublishingPick && source != 3 && source != 12) return@hookBefore
            val destination = intent.component ?: return@hookBefore
            if (destination.className == "com.tencent.mm.plugin.gallery.ui.MediaTabAlbumUI") {
                intent.setClassName(destination.packageName, "com.tencent.mm.plugin.gallery.ui.AlbumPreviewUI")
                intent.removeExtra("is_multi_tab_with_record")
            }
        }
    }
}
