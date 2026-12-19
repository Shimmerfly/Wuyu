package dev.ujhhgtg.wekit.features.items.beautify.theme2

import dev.ujhhgtg.wekit.utils.themes.ThemeArchive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@Serializable data class TabStyle(val asset: String = "", val opacity: Int = 100)
@Serializable data class Theme2Config(val tabs: List<TabStyle> = List(4) { TabStyle() },
    val bubbles: Boolean = false, val incoming: Int = 0xFFFFFFFF.toInt(), val outgoing: Int = 0xFF95EC69.toInt(),
    val incomingText: Int = 0xFF000000.toInt(), val outgoingText: Int = 0xFF000000.toInt(),
    val bubbleRadiusDp: Int = 10)

data class ImportedTheme2(val config: Theme2Config, val images: List<File?>)

/** Theme2's bounded, explicit archive schema. File/JSON handling is independent of Android. */
object Theme2Archive {
    fun exportZip(config: Theme2Config, images: List<File?>, output: OutputStream) {
        require(config.tabs.size == 4 && images.size == 4)
        require(config.bubbleRadiusDp in 0..32)
        require(config.tabs.all { it.opacity in 0..100 })
        require(config.tabs.indices.all { config.tabs[it].asset.isBlank() == (images[it] == null) })
        ZipOutputStream(output.buffered()).use { zip ->
            fun text(name: String, text: String) { zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry() }
            text("manifest.json", buildJsonObject { put("id", "theme2-${UUID.randomUUID()}"); put("name", "无语主题2"); put("version", "1") }.toString())
            text("strings.json", buildJsonObject {
                put("format", if (config.bubbleRadiusDp == 10) "wuyu-theme2-v1" else "wuyu-theme2-v2")
                put("bubbles", config.bubbles.toString())
                if (config.bubbleRadiusDp != 10) put("bubbleRadiusDp", config.bubbleRadiusDp.toString())
                config.tabs.forEachIndexed { index, tab -> put("opacity.$index", tab.opacity.toString()) }
            }.toString())
            text("colors.json", buildJsonObject { put("incoming", config.incoming); put("outgoing", config.outgoing); put("incomingText", config.incomingText); put("outgoingText", config.outgoingText) }.toString())
            images.forEachIndexed { index, file -> if (file != null) {
                require(file.isFile && file.length() in 1..16L * 1024 * 1024)
                zip.putNextEntry(ZipEntry("home/tab$index.png")); file.inputStream().use { it.copyTo(zip) }; zip.closeEntry()
            } }
        }
    }
    /** Caller owns the staging root and removes it after publishing private assets. */
    fun importZip(input: InputStream, staging: File): ImportedTheme2 {
        val theme = ThemeArchive.importZip(input, staging)
        val format = theme.strings["format"]
        require(format in setOf("wuyu-theme2-v1", "wuyu-theme2-v2")) { "请选择主题2导出的 ZIP" }
        val keys = setOf("format", "bubbles", "opacity.0", "opacity.1", "opacity.2", "opacity.3") +
            if (format == "wuyu-theme2-v2") setOf("bubbleRadiusDp") else emptySet()
        require(theme.strings.keys == keys) { "主题2配置键无效" }
        val radius = if (format == "wuyu-theme2-v2") theme.strings.getValue("bubbleRadiusDp").toIntOrNull() else 10
        require(radius != null && radius in 0..32) { "气泡圆角必须在0到32dp之间" }
        require(theme.colors.keys == setOf("incoming", "outgoing", "incomingText", "outgoingText")) { "主题2颜色键无效" }
        val directory = File(staging, theme.id)
        val allowed = setOf("manifest.json", "strings.json", "colors.json") + (0..3).map { "home/tab$it.png" }
        require(directory.walkTopDown().filter { it.isFile }.all { it.relativeTo(directory).invariantSeparatorsPath in allowed }) { "主题2资源路径无效" }
        val images = (0..3).map { ThemeArchive.resourceFile(directory, "home/tab$it.png") }
        val tabs = (0..3).map { index ->
            val opacity = theme.strings["opacity.$index"]?.toIntOrNull() ?: error("缺少透明度")
            require(opacity in 0..100) { "透明度必须在 0 到 100" }
            TabStyle(if (images[index] == null) "" else "home/tab$index.png", opacity)
        }
        return ImportedTheme2(Theme2Config(tabs, theme.strings["bubbles"]?.toBooleanStrictOrNull() ?: error("气泡设置无效"),
            theme.colors.getValue("incoming"), theme.colors.getValue("outgoing"), theme.colors.getValue("incomingText"), theme.colors.getValue("outgoingText"), radius), images)
    }
}
