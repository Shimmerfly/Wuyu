package dev.ujhhgtg.wekit.utils.fs

import java.io.File
import java.nio.file.Files
import java.util.UUID

/** Copy-only migration: old files remain available and existing external plugins win. */
object ScriptStorageMigration {
    const val ENABLED = "enabled.flag"
    const val DISABLED = "disabled.flag"
    const val JAVA_STATE_VERSION = ".wuyu-enable-state-v1"
    const val PYTHON_STATE_VERSION = ".wuyu-python-state-v1"
    const val COMPLETE = ".private-scripts-migrated-v1"
    val directories = listOf("scripts_java", "scripts_python")

    fun migrate(privateRoot: File, externalRoot: File) {
        check(externalRoot.isDirectory || externalRoot.mkdirs()) { "脚本目录创建失败：$externalRoot" }
        for (name in directories) {
            val destination = File(externalRoot, name)
            check(destination.isDirectory || destination.mkdirs()) { "脚本目录创建失败：$destination" }
            if (File(destination, COMPLETE).isFile) continue
            val source = File(privateRoot, name)
            val oldScripts = if (source.exists()) checkNotNull(source.listFiles()) { "读取旧脚本目录失败：$source" } else emptyArray()
            oldScripts.filter { it.isDirectory && !it.name.startsWith('.') }.forEach { plugin ->
                val target = File(destination, plugin.name)
                // An existing directory belongs to its current user; do not mix old source or flags.
                if (target.exists()) return@forEach
                val staging = File(destination, ".migration-${UUID.randomUUID()}")
                try {
                    copyTree(plugin, staging)
                    if (name == "scripts_java" && !File(staging, DISABLED).exists()) {
                        File(staging, ENABLED).writeText("migrated\n")
                    }
                    if (name == "scripts_python") File(staging, PYTHON_STATE_VERSION).writeText("migrated\n")
                    check(staging.renameTo(target)) { "脚本迁移提交失败：${plugin.name}" }
                } finally {
                    staging.deleteRecursively()
                }
            }
            if (name == "scripts_java") File(destination, JAVA_STATE_VERSION).writeText("1\n")
            File(destination, COMPLETE).writeText("1\n")
        }
    }

    fun copyTree(source: File, destination: File) {
        require(!Files.isSymbolicLink(source.toPath())) { "脚本目录包含符号链接：$source" }
        if (source.isDirectory) {
            check(destination.isDirectory || destination.mkdirs()) { "目录创建失败：$destination" }
            val children = checkNotNull(source.listFiles()) { "读取目录失败：$source" }
            children.forEach { copyTree(it, File(destination, it.name)) }
        } else {
            check(source.isFile) { "脚本文件不存在：$source" }
            source.copyTo(destination, overwrite = false)
        }
    }

    /** Format-1 backups made before explicit Java opt-in used absence of disabled.flag. */
    fun upgradeRestoredJavaState(root: File) {
        if (!root.isDirectory || File(root, JAVA_STATE_VERSION).exists()) return
        root.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith('.') }.forEach {
            if (!File(it, DISABLED).exists()) File(it, ENABLED).writeText("restored\n")
        }
        File(root, JAVA_STATE_VERSION).writeText("1\n")
    }
}
