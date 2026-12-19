package dev.ujhhgtg.wekit.utils.themes

import dev.ujhhgtg.wekit.data.KvStore.prefOption
import dev.ujhhgtg.wekit.utils.fs.KnownPaths
import java.io.File
import java.io.InputStream

data class ThemeScan(val themes: List<ThemePackage>, val failures: List<String>)

object ThemeRepository {
    const val NONE = "0"
    var selectedId by prefOption("themes_current_id", NONE)
        private set

    val root: File get() = File(KnownPaths.moduleRoot.toFile(), "themes").apply {
        check(isDirectory || mkdirs()) { "主题目录创建失败" }
    }

    fun directory(id: String): File {
        ThemeArchive.requireThemeId(id)
        return File(root, id)
    }

    fun read(id: String): ThemePackage = ThemeArchive.readDirectory(directory(id))

    fun scan(): ThemeScan {
        val failures = mutableListOf<String>()
        val themes = root.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith('.') }
            .sortedBy { it.name }.mapNotNull { directory ->
                runCatching { ThemeArchive.readDirectory(directory) }.getOrElse {
                    failures += "${directory.name}：${it.message}"
                    null
                }
            }
        return ThemeScan(themes, failures)
    }

    fun importZip(input: InputStream): ThemePackage = input.use { ThemeArchive.importZip(it, root) }

    fun select(id: String) {
        if (id != NONE) read(id)
        selectedId = id
    }
}
