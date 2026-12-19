package dev.ujhhgtg.wekit.data.entity

@kotlinx.serialization.Serializable
data class SpoofedChatMessageEntity(
    val talker: String,
    val account: String,
    val msgId: Long,
    val createTime: Long,
    val kind: String,
    /** The host's own text or transfer amount, shown for reference in the management screen. */
    val original: String?,
    val text: String?,
    /** Plain decimal transfer amount with two fraction digits, e.g. `520.00`. */
    val amount: String?,
    /** Transfer id, matching the transfer detail page to its message. */
    val transferId: String?,
    /** Host video file name (the message's `imgPath`), matching player paths to the message. */
    val videoFileName: String?,
    val videoDurationSeconds: Int?,
    val updatedAt: Long,
)
