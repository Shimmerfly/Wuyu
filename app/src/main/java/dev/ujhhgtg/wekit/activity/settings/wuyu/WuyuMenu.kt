package dev.ujhhgtg.wekit.activity.settings.wuyu

data class WuyuCategory(
    val id: String,
    val title: String,
    val original: Boolean,
)

data class WuyuPackEntry(
    val id: String,
    val title: String,
    val description: String,
)

object WuyuMenu {
    val categories = listOf(
        WuyuCategory("forward", "转发", true),
        WuyuCategory("contacts", "通讯录", true),
        WuyuCategory("moments", "朋友圈", true),
        WuyuCategory("redpackets", "红包", true),
        WuyuCategory("groups", "群聊管理", true),
        WuyuCategory("chat", "聊天", true),
        WuyuCategory("autoreply", "自动回复与 AI", true),
        WuyuCategory("automation", "定时与自动化", false),
        WuyuCategory("privacy", "隐私", false),
        WuyuCategory("blocked", "屏蔽消息", true),
        WuyuCategory("unrecall", "防撤回", true),
        WuyuCategory("themes", "主题与外观", false),
        WuyuCategory("stickers", "表情与贴纸", false),
        WuyuCategory("notifications", "自定义通知", true),
        WuyuCategory("tts", "文本转换语音", true),
        WuyuCategory("transcode", "转码器", true),
        WuyuCategory("other", "其他设置", true),
        WuyuCategory("experimental", "试验", true),
        WuyuCategory("custom", "定制", true),
        WuyuCategory("voip", "语音与视频", false),
        WuyuCategory("payment", "支付与转账", false),
        WuyuCategory("official", "公众号", false),
        WuyuCategory("miniapps", "小程序", false),
        WuyuCategory("channels", "视频号", false),
        WuyuCategory("profile", "个人资料", false),
        WuyuCategory("scripting", "脚本与扩展", false),
        WuyuCategory("entertainment", "娱乐", false),
        WuyuCategory("batch", "批量操作", false),
        WuyuCategory("homemenu", "首页菜单", false),
    )

    val packs = listOf(
        WuyuPackEntry("script-deps", "Java 脚本依赖", "供 Java 脚本引擎使用的 fastjson2 与 okhttp DEX"),
        WuyuPackEntry("python-runtime", "Python 运行时", "Python 插件使用的 CPython 与 Chaquopy 运行时"),
        WuyuPackEntry("archlinux-arm64", "Arch Linux ARM64", "用于本地智能代理环境的根文件系统和 PRoot 启动器"),
    )
}
