package dev.ujhhgtg.wekit.features.items.chat

import androidx.activity.ComponentActivity
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.activity.settings.wuyu.WuyuAudioTranscoderScreen
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog

object AudioTranscoder : ClickableFeature() {
    override val technicalId = "音频转码器"
    override val nameRes = R.string.wuyu_audio_transcoder_name
    override val descriptionRes = R.string.wuyu_audio_transcoder_description
    override val categoryIds = listOf(FeatureCategoryIds.CHAT)
    override val noSwitchWidget = true

    override fun onClick(context: ComponentActivity) {
        showComposeDialog(context) {
            WuyuAudioTranscoderScreen(context, onDismiss)
        }
    }
}
