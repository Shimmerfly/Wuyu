package dev.ujhhgtg.wekit.features.items.chat

import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Download
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.api.core.WeMessageApi
import dev.ujhhgtg.wekit.features.api.core.models.MessageInfo
import dev.ujhhgtg.wekit.features.api.ui.WeChatMessageContextMenuApi
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.core.SwitchFeature
import dev.ujhhgtg.wekit.ui.utils.DownloadIcon
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.android.showToastSuspend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext
import java.io.File

object SaveStickersToLocalStorage : SwitchFeature(),
    WeChatMessageContextMenuApi.IMenuItemsProvider {

    override val technicalId = "贴纸保存到本地"
    override val nameRes = R.string.feature_save_stickers_to_local_storage_name
    override val categoryIds = listOf(FeatureCategoryIds.CHAT)
    override val descriptionRes = R.string.feature_save_stickers_to_local_storage_description

    private const val TAG = "SaveStickersToLocalStorage"
    private var saves = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onEnable() {
        saves.cancel()
        saves = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        WeChatMessageContextMenuApi.addProvider(this)
    }

    override fun onDisable() {
        WeChatMessageContextMenuApi.removeProvider(this)
        saves.cancel()
    }

    override fun getMenuItems(): List<WeChatMessageContextMenuApi.MenuItem> {
        return listOf(
            @Suppress("UNCHECKED_CAST")
            WeChatMessageContextMenuApi.MenuItem(
                777001,
                localizedChatString(R.string.chat_action_save_locally),
                DownloadIcon,
                MaterialSymbols.Outlined.Download,
                { msgInfo -> msgInfo.type?.isSticker ?: false },
                multiSelect = WeChatMessageContextMenuApi.MultiSelectSupport.Adapted(
                    isSupported = { msgs ->
                        msgs.isNotEmpty() && msgs.all { it.type?.isSticker ?: false }
                    },
                    onClick = { view, _, msgs ->
                        saves.launch {
                            showToastSuspend(view.context, view.context.localizedChatString(R.string.wuyu135_sticker_saving, msgs.size))
                            var succeeded = 0
                            msgs.forEach {
                                coroutineContext.ensureActive()
                                if (saveSticker(it) != null) succeeded++
                            }
                            showToastSuspend(
                                view.context,
                                view.context.localizedChatString(
                                    R.string.wuyu135_sticker_result,
                                    succeeded,
                                    msgs.size,
                                    msgs.size - succeeded,
                                ),
                            )
                        }
                    },
                )
            ) { view, _, msgInfo ->
                saves.launch {
                    showToastSuspend(view.context, view.context.localizedChatString(R.string.wuyu135_sticker_saving, 1))
                    val path = saveSticker(msgInfo)
                    showToastSuspend(
                        view.context,
                        path?.let { view.context.localizedChatString(R.string.chat_sticker_saved_to, it) }
                            ?: view.context.localizedChatString(R.string.chat_sticker_save_failed),
                    )
                }
            }
        )
    }

    private suspend fun saveSticker(msgInfo: MessageInfo): String? {
        val md5 = msgInfo.imagePath ?: run {
            WeLogger.e(TAG, "sticker imagePath is null")
            return null
        }
        return try {
            WeMessageApi.saveStickerByMd5(md5)?.takeIf { File(it).let { file -> file.isFile && file.length() > 0 } }
                ?: run {
                    WeLogger.e(TAG, "sticker export did not produce a complete file")
                    null
                }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            WeLogger.e(TAG, "sticker export failed", error)
            null
        }
    }
}
