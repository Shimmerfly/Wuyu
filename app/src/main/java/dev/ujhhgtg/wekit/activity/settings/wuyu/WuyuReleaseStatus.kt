package dev.ujhhgtg.wekit.activity.settings.wuyu

/** Release disclosure only; never changes feature switches or runtime state. */
object WuyuReleaseStatus {
    const val SUMMARY = "1.4.5 code25：新增 20 项微信原生实验预设，恢复旧版微信选图，修正朋友圈时间线对已完整缓存折叠组的逐条显示。微信热更新后请重新检查并重启进程。保留原有设置。"
    const val STALLS = "【第13项未完成】已修部分阻塞、线程和缓存问题；莫名卡死的现场根因尚未确认，未完成复现验收。"
    const val IDENTIFICATION = "【第20项未完成】已调整标识和日志输出；实际防特征效果尚未验证，不代表防封号保证。"
    const val TABLET = "【第26项未完成】基础包已做解析检查；微信8.0.78 #8316实际热补丁兼容尚未验证，平板登录效果待实测。"
    const val FLOATING = "【第47项未完成】已修部分布局、类型转换和监听问题；1.3.7移除悬浮标题栏取色时对宿主视图的软件画布绘制，避免硬件位图异常。直播浮窗现场崩溃尚未复现并确认修复。"

    val remaining = listOf(
        "13. 卡死诊断修复" to STALLS,
        "20. 特征点优化" to IDENTIFICATION,
        "26. 平板热补丁兼容" to TABLET,
        "47. 直播浮窗崩溃" to FLOATING,
    )

    fun featureNote(technicalId: String): String? = when (technicalId) {
        "强制平板模式" -> TABLET
        "悬浮标题栏", "悬浮输入框" -> FLOATING
        "崩溃拦截", "崩溃拦截 (Native)" -> STALLS
        "禁止宿主Java日志" -> IDENTIFICATION
        else -> null
    }
}
