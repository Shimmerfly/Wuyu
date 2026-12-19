package dev.ujhhgtg.wekit.features.items.message_tools

object ScheduledHistoryClear {
    const val WHERE = "talker=? AND createTime<=?"
    fun arguments(talker: String, cutoff: Long): Array<String> {
        require(talker.isNotBlank() && cutoff > 0) { "清空任务会话或执行时间无效" }
        return arrayOf(talker, cutoff.toString())
    }
}
