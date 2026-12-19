package dev.ujhhgtg.wekit.features.items.chat

import android.app.Activity
import android.content.Context
import android.content.DialogInterface
import android.view.View
import androidx.compose.material3.Text
import androidx.compose.ui.res.stringResource
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.reflekt.utils.Modifiers
import dev.ujhhgtg.reflekt.utils.toClass
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.api.core.WeMessageApi
import dev.ujhhgtg.wekit.features.api.net.models.protobuf.FavInfoProto
import dev.ujhhgtg.wekit.features.api.ui.WeCurrentConversationApi
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.core.SwitchFeature
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.Button
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.RuntimeConfig
import dev.ujhhgtg.wekit.utils.android.copyToClipboard
import dev.ujhhgtg.wekit.utils.android.showToast
import dev.ujhhgtg.wekit.utils.android.showToastSuspend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import dev.ujhhgtg.wekit.utils.reflection.BString
import dev.ujhhgtg.wekit.utils.reflection.bool
import dev.ujhhgtg.wekit.utils.reflection.void
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import kotlin.io.path.absolutePathString
import kotlin.io.path.div

object ForwardFavoriteVoices : SwitchFeature() {

    override val technicalId = "转发收藏语音"
    override val nameRes = R.string.feature_forward_favorite_voices_name
    override val categoryIds = listOf(FeatureCategoryIds.CHAT)
    override val descriptionRes = R.string.feature_forward_favorite_voices_description
    private var sends = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onDisable() { sends.cancel() }

    private data class FavoriteVoice(
        val filePath: String,
        val durationMs: Int
    )

    @OptIn(ExperimentalSerializationApi::class)
    override fun onEnable() {
        sends.cancel()
        sends = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        "com.tencent.mm.plugin.fav.ui.FavSelectUI".toClass().reflekt().firstMethod { name = "onItemClick" }.hookBefore {
            val view = args[1] as View

            val tag = view.tag

            val a = tag.reflekt().firstField { name = "a"; superclass() }.get()!!

            val voice = getFavoriteVoice(a) ?: return@hookBefore

            val ctx = thisObject as Activity

            showComposeDialog(ctx) {
                AlertDialogContent(
                    title = { Text(stringResource(R.string.feature_forward_favorite_voices_name)) },
                    text = {
                        Text(
                            stringResource(R.string.chat_forward_favorite_voice_confirm, voice.filePath)
                        )
                    },
                    dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.dialog_cancel)) } },
                    confirmButton = {
                        TextButton({
                            copyToClipboard(ctx, voice.filePath)
                            showToast(ctx, ctx.localizedChatString(R.string.chat_path_copied))
                        }) { Text(stringResource(R.string.chat_copy_path)) }
                        Button({
                            onDismiss()
                            submitVoices(ctx, listOf(voice), listOf(WeCurrentConversationApi.value), null) {
                                if (!ctx.isFinishing) ctx.finish()
                            }
                        }) { Text(stringResource(R.string.dialog_confirm)) }
                    })
            }

            result = null
        }

        val favIndexClass = "com.tencent.mm.plugin.fav.ui.FavoriteIndexUI".toClass()
        favIndexClass.reflekt().apply {
            firstMethod {
                modifiers(Modifiers.STATIC)
                returnType = bool
                parameters { args ->
                    args.size in 4..5 &&
                            args[0] == List::class.java &&
                            args[1] == Context::class.java &&
                            args[2] == DialogInterface.OnClickListener::class.java &&
                            args.drop(3).all { it == bool }
                }
            }.hookBefore {
                val context = args[1] as Context
                if (!favIndexClass.isInstance(context)) return@hookBefore

                val selected = args[0] as List<*>
                if (selected.isNotEmpty() && selected.all { it != null && getFavoriteVoice(it) != null }) {
                    result = true
                }
            }

            firstMethod {
                parameters(List::class.java, BString, BString, bool)
                returnType = void
            }.hookBefore {
                val selected = args[0] as List<*>
                if (selected.isEmpty()) return@hookBefore
                val voices = selected.map { favorite -> favorite?.let(::getFavoriteVoice) }
                if (voices.any { it == null }) return@hookBefore
                val recipients = (args[2] as String)
                    .split(',')
                    .map(String::trim)
                    .filter(String::isNotEmpty)
                    .distinct()
                if (recipients.isEmpty()) return@hookBefore

                // WeChat filters type 3 into an empty send list and shows "所选内容不可转发".
                result = null
                val customText = args[1] as? String
                val context = thisObject as Context
                submitVoices(context, voices.filterNotNull(), recipients, customText)
            }
        }
    }

    private fun submitVoices(context: Context, voices: List<FavoriteVoice>, recipients: List<String>, text: String?, onSuccess: () -> Unit = {}) {
        if (voices.any { !File(it.filePath).let { file -> file.isFile && file.length() > 0 } }) {
            showToast(context, context.localizedChatString(R.string.wuyu135_favorite_missing))
            return
        }
        val accountDirectory = RuntimeConfig.userDataDir
        sends.launch {
            val total = voices.size * recipients.size
            var accepted = 0
            var textFailures = 0
            showToastSuspend(context, context.localizedChatString(R.string.wuyu135_favorite_sending, total))
            for (recipient in recipients) {
                for (voice in voices) {
                    if (RuntimeConfig.userDataDir != accountDirectory) {
                        showToastSuspend(context, "账号已切换，停止转发")
                        return@launch
                    }
                    if (WeMessageApi.sendVoice(recipient, voice.filePath, voice.durationMs)) accepted++
                    delay(350)
                }
                if (!text.isNullOrBlank() && !WeMessageApi.sendText(recipient, text)) textFailures++
            }
            showToastSuspend(context, context.localizedChatString(R.string.wuyu135_favorite_result, accepted, total, total - accepted) +
                if (textFailures > 0) "；附言提交失败 $textFailures 次" else "")
            if (accepted == total && textFailures == 0) withContext(Dispatchers.Main) { onSuccess() }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun getFavoriteVoice(favorite: Any): FavoriteVoice? {
        val type = favorite.reflekt()
            .firstField { name = "field_type"; superclass() }
            .get() as Int
        if (type != 3) return null

        val favProto = favorite.reflekt()
            .firstField { name = "field_favProto"; superclass() }
            .get()!!
        val bytes = favProto.reflekt()
            .firstMethod { name = "getData"; superclass() }
            .invoke() as ByteArray
        val voiceInfo = ProtoBuf.decodeFromByteArray<FavInfoProto>(bytes).voiceInfo
        val cacheName = voiceInfo.fileCacheName
        val bucketId = cacheName.hashCode() and 0xFF
        val cacheDir = RuntimeConfig.userDataDir / "favorite" / bucketId.toString()

        return FavoriteVoice(
            filePath = (cacheDir / "$cacheName.${voiceInfo.fileCacheType}").absolutePathString(),
            durationMs = voiceInfo.duration
        )
    }
}
