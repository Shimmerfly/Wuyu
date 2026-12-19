package dev.ujhhgtg.wekit.utils.themes

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipInputStream

data class ThemePackage(
    val id: String,
    val name: String,
    val author: String,
    val version: String,
    val description: String,
    val colors: Map<String, Int>,
    val strings: Map<String, String>,
)

/** Pure file/JSON handling shared by the importer, preview and process-start theme loader. */
object ThemeArchive {
    private const val MAX_ENTRIES = 2048
    private const val MAX_FILE_BYTES = 16L * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 96L * 1024 * 1024
    private const val MAX_JSON_BYTES = 256L * 1024
    private val imageRoots = setOf("home", "chat", "plus", "settings", "splash")

    /** Staging stays on the destination filesystem; failed imports never publish a partial theme. */
    @Synchronized
    fun importZip(input: InputStream, themesRoot: File): ThemePackage {
        require(themesRoot.isDirectory || themesRoot.mkdirs()) { "主题目录创建失败" }
        val staging = File(themesRoot, ".import-${UUID.randomUUID()}")
        check(staging.mkdir()) { "主题暂存目录创建失败" }
        try {
            val names = HashSet<String>()
            var total = 0L
            var count = 0
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    require(++count <= MAX_ENTRIES) { "主题 ZIP 文件数超过 $MAX_ENTRIES" }
                    val name = entry.name.removeSuffix("/")
                    requireSafePath(name)
                    require(names.add(name.lowercase(Locale.ROOT))) { "主题 ZIP 路径重复：$name" }
                    val output = File(staging, name)
                    require(output.canonicalFile.toPath().startsWith(staging.canonicalFile.toPath())) { "主题路径越界" }
                    if (entry.isDirectory) {
                        require(output.isDirectory || output.mkdirs()) { "主题目录冲突：$name" }
                    } else {
                        require(output.parentFile.isDirectory || output.parentFile.mkdirs()) { "主题目录冲突：$name" }
                        var size = 0L
                        output.outputStream().use { target ->
                            val buffer = ByteArray(8192)
                            while (true) {
                                val read = zip.read(buffer)
                                if (read < 0) break
                                size += read
                                total += read
                                require(size <= MAX_FILE_BYTES && total <= MAX_TOTAL_BYTES) { "主题解压大小超过限制（单文件 16 MiB，总计 96 MiB）" }
                                target.write(buffer, 0, read)
                            }
                        }
                    }
                    zip.closeEntry()
                }
            }
            val children = staging.listFiles().orEmpty()
            val source = if (File(staging, "manifest.json").isFile) staging else {
                require(children.size == 1 && children[0].isDirectory && File(children[0], "manifest.json").isFile) {
                    "ZIP 根目录或唯一一级文件夹中必须包含 manifest.json"
                }
                children[0]
            }
            source.walkTopDown().filter { it.isFile }.forEach { file ->
                val name = file.relativeTo(source).invariantSeparatorsPath
                require(name in setOf("manifest.json", "colors.json", "strings.json") ||
                    (name.substringBefore('/') in imageRoots && name.endsWith(".png"))) {
                    "不支持的主题资源：$name；图片请使用固定目录下的 PNG 文件"
                }
            }
            val manifest = readObject(File(source, "manifest.json"))
            val id = stringField(manifest, "id")
                ?: if (source != staging) source.name else "theme-${UUID.randomUUID()}"
            requireThemeId(id)
            val theme = readDirectory(source, id)
            val destination = File(themesRoot, id)
            require(!destination.exists()) { "主题 ID 已存在：$id；请修改 manifest.json 中的 id 后导入" }
            // No REPLACE_EXISTING: even a concurrent import must not overwrite another theme.
            Files.move(source.toPath(), destination.toPath())
            return theme
        } finally {
            if (staging.exists()) staging.deleteRecursively()
        }
    }

    fun readDirectory(directory: File, id: String = directory.name): ThemePackage {
        requireThemeId(id)
        val manifest = readObject(File(directory, "manifest.json"))
        stringField(manifest, "id")?.let(::requireThemeId)
        val colorsFile = File(directory, "colors.json")
        val colors = if (!colorsFile.exists()) emptyMap() else readObject(colorsFile).mapValues { (key, value) ->
            require(key.isNotBlank() && key.length <= 160) { "无效的主题颜色键" }
            require(value is JsonPrimitive) { "colors.json 必须是扁平颜色映射：$key" }
            val parsed = if (value.isString) {
                val hex = value.content.removePrefix("#")
                require(hex.length == 6 || hex.length == 8) { "颜色必须为 RGB/ARGB 十六进制：$key" }
                hex.toLongOrNull(16)?.let { if (hex.length == 6) it or 0xFF000000L else it }
            } else value.longOrNull
            require(parsed != null && parsed in Int.MIN_VALUE.toLong()..0xFFFFFFFFL) { "无效的主题颜色：$key" }
            parsed.toInt()
        }
        val stringsFile = File(directory, "strings.json")
        val strings = if (!stringsFile.exists()) emptyMap() else readObject(stringsFile).mapValues { (key, value) ->
            require(key.isNotBlank() && key.length <= 160 && value is JsonPrimitive && value.isString) {
                "strings.json 必须是扁平字符串映射：$key"
            }
            require(value.content.length <= 4096) { "主题字符串过长：$key" }
            value.content
        }
        return ThemePackage(
            id = id,
            name = stringField(manifest, "name")?.takeIf { it.isNotBlank() } ?: id,
            author = stringField(manifest, "author") ?: "未知作者",
            version = stringField(manifest, "version") ?: "1.0",
            description = stringField(manifest, "description") ?: "",
            colors = colors,
            strings = strings,
        )
    }

    fun requireThemeId(id: String) {
        require(id.length in 1..100 && id != "0" && !id.startsWith('.') &&
            id.none { it == '/' || it == '\\' || it == ':' || it.isISOControl() } &&
            id.trim() == id && !id.endsWith('.')) { "无效的主题 ID：$id" }
    }

    fun resourceFile(directory: File, relativePath: String): File? {
        requireSafePath(relativePath)
        val candidate = File(directory, relativePath)
        require(candidate.canonicalFile.toPath().startsWith(directory.canonicalFile.toPath())) { "主题资源路径越界" }
        return candidate.takeIf { it.isFile }
    }

    private fun requireSafePath(name: String) {
        require(name.isNotBlank() && name.length <= 240 && !name.startsWith('/') &&
            name.none { it == '\\' || it == ':' || it.isISOControl() } &&
            name.split('/').all { it.isNotBlank() && it != "." && it != ".." && it == it.trim() && !it.endsWith('.') }) {
            "无效的主题 ZIP 路径：$name"
        }
    }

    private fun readObject(file: File): JsonObject {
        require(file.isFile && file.length() <= MAX_JSON_BYTES) { "主题 JSON 缺失或超过 256 KiB：${file.name}" }
        return Json.parseToJsonElement(file.readText()) as? JsonObject
            ?: throw IllegalArgumentException("${file.name} 必须为 JSON 对象")
    }

    private fun stringField(json: JsonObject, name: String): String? {
        val value = json[name] ?: return null
        require(value is JsonPrimitive && value.isString && value.content.length <= 4096) { "manifest.json 字段必须是字符串：$name" }
        return value.content
    }
}
