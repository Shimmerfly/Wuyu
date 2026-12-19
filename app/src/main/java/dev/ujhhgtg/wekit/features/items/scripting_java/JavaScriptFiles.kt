package dev.ujhhgtg.wekit.features.items.scripting_java

import dev.ujhhgtg.wekit.utils.fs.ScriptStorageMigration
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile

/** Script-package operations shared by the UI; no interpreter is started by importing. */
object JavaScriptFiles {
    private val idPattern = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,99}")
    private const val MAX_FILE_BYTES = 16L * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 64L * 1024 * 1024

    fun create(directory: File, id: String): File {
        require(idPattern.matches(id)) { "名称仅支持字母、数字、点、横线和下划线" }
        val destination = File(directory, id)
        require(!destination.exists()) { "脚本已存在：$id" }
        check(destination.mkdir()) { "脚本目录创建失败" }
        try {
            File(destination, "info.prop").writeText("name=$id\nversion=1.0\nauthor=\n")
            File(destination, "main.java").writeText("void onLoad() {\n    log(\"script loaded\");\n}\n\nvoid onUnload() {\n    log(\"script unloaded\");\n}\n")
            File(destination, ScriptStorageMigration.DISABLED).writeText("1\n")
            return destination
        } catch (error: Throwable) {
            destination.deleteRecursively()
            throw error
        }
    }

    fun import(directory: File, archive: File, archiveName: String = archive.nameWithoutExtension): File {
        val staging = File(directory, ".import-${UUID.randomUUID()}")
        check(staging.mkdir()) { "导入目录创建失败" }
        try {
            ZipFile(archive).use { zip ->
                val entries = zip.entries().asSequence().filterNot { it.isDirectory }.toList()
                require(entries.size in 2..1024) { "ZIP 文件数量不正确" }
                val manifests = entries.filter { it.name == "info.prop" || it.name.endsWith("/info.prop") }
                require(manifests.size == 1) { "ZIP 需包含一个 info.prop 和 main.java" }
                val prefix = manifests.single().name.removeSuffix("info.prop")
                require(prefix.isEmpty() || prefix.dropLast(1).none { it == '/' || it == '\\' }) { "脚本目录层级不正确" }
                val id = if (prefix.isEmpty()) archiveName.removeSuffix(".zip") else prefix.dropLast(1)
                require(idPattern.matches(id)) { "脚本目录名称不正确" }
                val destination = File(directory, id)
                require(!destination.exists()) { "脚本已存在：$id" }
                var total = 0L
                val names = mutableSetOf<String>()
                entries.forEach { entry ->
                    require(entry.name.startsWith(prefix)) { "ZIP 包含脚本目录外的文件" }
                    val relative = entry.name.removePrefix(prefix)
                    require(relative.isNotBlank() && '\\' !in relative && ':' !in relative &&
                        relative.split('/').none { it.isEmpty() || it == "." || it == ".." }) { "ZIP 路径不正确" }
                    require(names.add(relative)) { "ZIP 含重复文件：$relative" }
                    val target = File(staging, relative)
                    check(target.parentFile!!.isDirectory || target.parentFile!!.mkdirs())
                    zip.getInputStream(entry).use { input ->
                        target.outputStream().use { output ->
                            val buffer = ByteArray(8192)
                            var size = 0L
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                size += count
                                total += count
                                require(size <= MAX_FILE_BYTES && total <= MAX_TOTAL_BYTES) { "ZIP 脚本超过大小限制" }
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                }
                require(File(staging, "main.java").isFile) { "缺少 main.java" }
                File(staging, ScriptStorageMigration.ENABLED).delete()
                File(staging, ScriptStorageMigration.DISABLED).writeText("1\n")
                check(staging.renameTo(destination)) { "脚本导入提交失败" }
                return destination
            }
        } finally {
            staging.deleteRecursively()
        }
    }
}
