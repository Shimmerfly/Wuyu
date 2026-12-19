package dev.ujhhgtg.wekit.features.items.moments

import android.content.ContentValues
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseListenerApi
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.net.WeProtoData
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.core.SwitchFeature
import dev.ujhhgtg.wekit.utils.WeLogger

object AntiMomentsDelete : SwitchFeature(), WeDatabaseListenerApi.IUpdateRewriter {

    override val technicalId = "朋友圈防撤回"
    override val nameRes = R.string.feature_anti_moments_delete_name
    override val categoryIds = listOf(FeatureCategoryIds.MOMENTS)
    override val descriptionRes = R.string.feature_anti_moments_delete_description

    private const val TAG = "AntiMomentsDelete"
    private const val TBL_SNS_INFO = "SnsInfo"
    const val INTERCEPT_MARKER = "[拦截删除]"

    override fun rewrite(
        table: String, values: ContentValues, whereClause: String?, whereArgs: Array<String>?,
    ): ContentValues? {
        if (table != TBL_SNS_INFO || !isActive || !isEnabled) return null
        if (whereClause?.filterNot(Char::isWhitespace)?.equals("snsId=?", ignoreCase = true) != true) return null
        val id = whereArgs?.singleOrNull()?.toLongOrNull()?.takeUnless { it == 0L } ?: return null
        if (values.getAsLong("snsId")?.let { it != id } == true || values.getAsInteger("sourceType") != 0) return null
        val type = values.getAsInteger("type") ?: return null
        if (type !in MomentsContentType.allTypeIds) return null
        val account = WeApi.selfWxId
        val author = values.getAsString("userName")
        if (account.isBlank() || author.isNullOrBlank() || author == account) return null
        // Keep only an existing local entry; never intercept broad timeline cleanup
        // or a user's own delete. The sourceType=0 write would hide this entry.

        values.remove("sourceType")
        values.getAsByteArray("content")?.let { bytes ->
            try {
                val proto = WeProtoData.fromMessageBytes(bytes)
                if (appendWatermark(proto, 5)) values.put("content", proto.toMessageBytes())
            } catch (error: Exception) {
                WeLogger.e(TAG, "could not label retained Moments entry", error)
            }
        }
        WeLogger.i(TAG, "retained local Moments entry (type=$type)")
        return values
    }

    override fun onEnable() {
        WeDatabaseListenerApi.addListener(this)
    }

    override fun onDisable() {
        WeDatabaseListenerApi.removeListener(this)
    }

    private fun appendWatermark(proto: WeProtoData, fieldNumber: Int): Boolean {
        try {
            val json = proto.toJsonObject()
            val key = fieldNumber.toString()

            if (!json.has(key)) return false

            val currentVal = json.get(key)

            if (currentVal is String) {
                if (currentVal.contains(INTERCEPT_MARKER)) {
                    return false
                }
                val newVal = "$INTERCEPT_MARKER $currentVal "
                proto.setLenUtf8(fieldNumber, 0, newVal)
                return true
            }
        } catch (e: Exception) {
            WeLogger.e(TAG, "注入标记失败", e)
        }
        return false
    }
}
