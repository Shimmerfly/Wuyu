package dev.ujhhgtg.wekit.utils.themes

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.util.UUID

/** Original palettes and generated artwork. Install on the I/O dispatcher, never while drawing. */
object BundledThemes {
    data class Palette(val id: String, val name: String, val accent: Int, val dark: Boolean = false)
    val palettes = listOf(
        Palette("ios_light", "iOS · 净白", 0xff007aff.toInt()),
        Palette("ios_dark", "iOS · 深空", 0xff0a84ff.toInt(), true),
        Palette("jade", "玉石绿", 0xff15845e.toInt()),
        Palette("glacier", "冰川蓝", 0xff397ca8.toInt()),
        Palette("rose", "玫瑰粉雾", 0xffb86b91.toInt()),
        Palette("lavender", "薰衣草", 0xff8562b4.toInt()),
        Palette("apricot", "杏子奶油", 0xffaf6133.toInt()),
        Palette("sea", "海盐青", 0xff297e89.toInt()),
        Palette("forest", "夜色森林", 0xff65c99a.toInt(), true),
        Palette("nebula", "星云紫", 0xffbc9cf1.toInt(), true),
        Palette("amber", "琥珀夜光", 0xffe0b769.toInt(), true),
        Palette("slate", "石墨灰", 0xff9fb2c7.toInt(), true),
        Palette("cherry", "樱花白", 0xffaf5474.toInt()),
        Palette("olive", "橄榄米白", 0xff697c3b.toInt()),
        Palette("ruby", "红宝石", 0xffad3f58.toInt()),
        Palette("ocean", "深海蓝", 0xff75b9ea.toInt(), true),
    )

    @Synchronized
    fun installMissing(): Int {
        var installed = 0
        palettes.forEach { palette ->
            val ios = palette.id.startsWith("ios_")
            // A new resource version never overwrites an imported or edited v1 directory.
            val revision = if (ios) 2 else 1
            val id = "wuyu-builtin-${palette.id}-v$revision"
            val destination = ThemeRepository.directory(id)
            if (destination.exists()) return@forEach
            val staging = File(ThemeRepository.root, ".builtin-${UUID.randomUUID()}")
            check(staging.mkdir()) { "内置主题暂存目录创建失败" }
            try {
                val surface = if (palette.dark) 0xff1c1c1e.toInt() else 0xfff2f2f7.toInt()
                val card = if (palette.dark) 0xff2c2c2e.toInt() else Color.WHITE
                val text = if (palette.dark) 0xfff2f2f7.toInt() else 0xff1c1c1e.toInt()
                val secondary = if (palette.dark) 0xffb0b0b8.toInt() else 0xff63636b.toInt()
                File(staging, "manifest.json").writeText(JSONObject().put("id", id)
                    .put("name", palette.name).put("author", "Wuyu").put("version", "$revision.0")
                    .put("description", "Wuyu 原创配色与渐层背景；${if (palette.dark) "深色" else "浅色"}固定主题。首页、聊天、菜单与设置资源共用同一配色。" +
                        if (ios) "包含蓝色发送气泡、灰色接收气泡与随文字尺寸绘制的圆角。" else "")
                    .toString(2))
                val colors = JSONObject()
                listOf("home.actionbar.title_text", "settings.actionbar.title_text", "chat.actionbar.title_text",
                    "home.conversation_item.primary_text", "home.item.primary_text", "chat.input.text",
                    "chat.input.bottom_text", "chat.plus_panel.icon_text", "chat.long_press_menu.item_text")
                    .forEach { colors.put(it, text.toLong() and 0xffffffffL) }
                listOf("home.conversation_item.secondary_text", "home.item.secondary_text", "home.tabs.unselected_text",
                    "chat.input.hint_text", "chat.nickname_text", "chat.tips_text")
                    .forEach { colors.put(it, secondary.toLong() and 0xffffffffL) }
                listOf("home.tabs.selected_text", "chat.link_text", "settings.switch_thumb")
                    .forEach { colors.put(it, palette.accent.toLong() and 0xffffffffL) }
                if (ios) {
                    colors.put("wuyu.bubble.incoming", (if (palette.dark) 0xff3a3a3c else 0xffe5e5ea))
                    colors.put("wuyu.bubble.outgoing", palette.accent.toLong() and 0xffffffffL)
                    listOf("chat.text_bubble.left_text", "chat.file_bubble.left_text").forEach { colors.put(it, text.toLong() and 0xffffffffL) }
                    listOf("chat.text_bubble.right_text", "chat.file_bubble.right_text").forEach { colors.put(it, 0xffffffffL) }
                    File(staging, "strings.json").writeText(JSONObject().put("wuyu.bubble.shape", "rounded")
                        .put("wuyu.bubble.radius_dp", "18").toString(2))
                }
                File(staging, "colors.json").writeText(colors.toString(2))
                listOf("home/background.png", "home/conversation_background.png", "home/tab_contact_background.png",
                    "home/tab_discovery_background.png", "home/tab_me_background.png", "chat/background.png",
                    "settings/background.png").forEach { writeBackground(staging, it, surface, palette.accent, true) }
                listOf("home/actionbar/background.png", "home/bottom_tab_background.png", "chat/actionbar/background.png",
                    "chat/bottom_background.png", "settings/actionbar/background.png", "chat/plus_panel_background.png",
                    "home/plus_menu_background.png", "chat/long_press_menu_background.png")
                    .forEach { writeBackground(staging, it, card, palette.accent, false) }
                ThemeArchive.readDirectory(staging, id)
                Files.move(staging.toPath(), destination.toPath())
                installed++
            } finally {
                if (staging.exists()) staging.deleteRecursively()
            }
        }
        return installed
    }

    private fun writeBackground(root: File, path: String, base: Int, accent: Int, gradient: Boolean) {
        val file = File(root, path)
        check(file.parentFile!!.isDirectory || file.parentFile!!.mkdirs())
        val bitmap = Bitmap.createBitmap(96, 192, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(base)
            if (gradient) {
                val paint = Paint().apply {
                    shader = LinearGradient(0f, 0f, 96f, 192f,
                        intArrayOf((accent and 0xffffff) or 0x14000000, Color.TRANSPARENT,
                            (accent and 0xffffff) or 0x08000000), null, Shader.TileMode.CLAMP)
                }
                canvas.drawRect(0f, 0f, 96f, 192f, paint)
            }
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }
}
