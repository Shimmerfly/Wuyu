package dev.ujhhgtg.wekit.features.items.system

/**
 * Curated entries from HdShare/WABTest test.json at 5796d95. The host masks below
 * are based on our exact 3220/3240 APK checks, not on the public version label alone.
 */
internal object NativeExperimentPresets {
    data class Entry(
        val key: String,
        val title: String,
        val group: String,
        val only3240: Boolean = false,
        val choices: Map<String, String> = mapOf("1" to "开启", "0" to "关闭"),
    ) {
        fun supports(code: Long): Boolean = code == 3240L || (code == 3220L && !only3240)
    }

    val entries = listOf(
        Entry("clicfg_android_sns_native_comment_dictation", "朋友圈评论语音输入", "朋友圈"),
        Entry("clicfg_android_moments_long_press_text_post", "个人页长按发表发文字", "朋友圈"),
        Entry("clicfg_android_sns_user_page_search_entrance", "朋友圈个人页搜索入口", "朋友圈"),
        Entry("clicfg_sns_use_expandable_video_seek_bar", "朋友圈视频扩展进度条", "朋友圈"),
        Entry("clicfg_moments_like_icon_new_style_enabled_2026", "朋友圈点赞新版图标", "朋友圈", true),
        Entry("clicfg_chatfooter_paste_bubble", "聊天输入框粘贴浮窗", "聊天与会话",
            choices = mapOf("1" to "复制后展示", "2" to "长按语音后展示", "0" to "关闭")),
        Entry("clicfg_android_select_contact_search_chat_history", "选人时按聊天记录搜索", "聊天与会话"),
        Entry("clicfg_conv_unread_mode_android", "会话列表未读模式", "聊天与会话"),
        Entry("clicfg_enable_chat_records_tts_entrance", "聊天记录朗读", "聊天与会话",
            choices = mapOf("1" to "从当前听", "2" to "连续朗读", "0" to "关闭")),
        Entry("clicfg_forward_record_three_layer", "合并转发三层嵌套", "聊天与会话", true),
        Entry("clicfg_chatroom_join_info", "群资料显示进群方式和时间", "群与联系人"),
        Entry("clicfg_chatroom_info_search", "群资料页搜索成员", "群与联系人"),
        Entry("clicfg_android_remark_name_voice_input", "备注名语音输入", "群与联系人"),
        Entry("clicfg_android_contacts_search_entrance", "通讯录搜索入口", "群与联系人"),
        Entry("clicfg_android_contacts_filter_search", "通讯录搜索支持筛选", "群与联系人"),
        Entry("clicfg_fav_chat_multi_select_enable", "聊天页收藏多选", "收藏、图片与扫一扫", true),
        Entry("clicfg_fav_new_multselect", "收藏页新版多选", "收藏、图片与扫一扫", true),
        Entry("clicfg_fav_hide_txt_edit_android_enable", "收藏文本详情隐藏编辑内容", "收藏、图片与扫一扫", true),
        Entry("clicfg_image_edit_add_to_emoticon_android", "图片编辑后添加到表情", "收藏、图片与扫一扫", true),
        Entry("clicfg_scan_album_picker_android", "扫一扫选图先预览确认", "收藏、图片与扫一扫", true),
    )

    private val byKey = entries.associateBy(Entry::key)

    fun overrideFor(code: Long, key: String, value: String?): String? =
        byKey[key]?.takeIf { it.supports(code) }?.choices?.let { options -> value?.takeIf(options::containsKey) }
}
