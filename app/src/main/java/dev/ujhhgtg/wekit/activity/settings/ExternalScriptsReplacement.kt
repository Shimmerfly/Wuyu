package dev.ujhhgtg.wekit.activity.settings

import dev.ujhhgtg.wekit.utils.fs.ScriptStorageMigration
import java.io.File
import java.util.UUID

/** Prepares on the external volume, so publication/rollback use same-volume renames. */
class ExternalScriptsReplacement(private val externalRoot: File, private val stagingRoot: File) {
    private val recovery = File(externalRoot, ".restore-${UUID.randomUUID()}")
    private val installed = mutableListOf<String>()
    private val saved = mutableListOf<String>()

    fun apply() {
        check(recovery.mkdirs()) { "脚本备份恢复暂存目录创建失败" }
        try {
            ScriptStorageMigration.directories.forEach { name ->
                val staged = File(stagingRoot, name)
                val prepared = File(recovery, "new/$name")
                check(prepared.parentFile!!.isDirectory || prepared.parentFile!!.mkdirs())
                if (staged.exists()) ScriptStorageMigration.copyTree(staged, prepared)
                else check(prepared.mkdir())
                if (name == "scripts_java") ScriptStorageMigration.upgradeRestoredJavaState(prepared)
                if (name == "scripts_python") prepared.listFiles().orEmpty()
                    .filter { it.isDirectory && !it.name.startsWith('.') }
                    .forEach { File(it, ScriptStorageMigration.PYTHON_STATE_VERSION).writeText("restored\n") }
                File(prepared, ScriptStorageMigration.COMPLETE).writeText("1\n")
            }
            ScriptStorageMigration.directories.forEach { name ->
                val live = File(externalRoot, name)
                val old = File(recovery, "old/$name")
                if (live.exists()) {
                    check(old.parentFile!!.isDirectory || old.parentFile!!.mkdirs())
                    check(live.renameTo(old)) { "保存原脚本目录失败：$name" }
                    saved += name
                }
                check(File(recovery, "new/$name").renameTo(live)) { "恢复脚本目录失败：$name" }
                installed += name
            }
        } catch (error: Throwable) {
            try { rollback() } catch (rollbackError: Throwable) { error.addSuppressed(rollbackError) }
            throw error
        }
    }

    fun rollback() {
        val errors = mutableListOf<Throwable>()
        installed.asReversed().forEach { name ->
            runCatching { check(File(externalRoot, name).deleteRecursively()) }.exceptionOrNull()?.let(errors::add)
        }
        saved.asReversed().forEach { name ->
            runCatching {
                check(File(recovery, "old/$name").renameTo(File(externalRoot, name))) { "回退脚本目录失败：$name" }
            }.exceptionOrNull()?.let(errors::add)
        }
        if (errors.isNotEmpty()) {
            throw IllegalStateException("脚本原文件保留在：$recovery", errors.first()).apply { errors.drop(1).forEach(::addSuppressed) }
        }
        installed.clear()
        saved.clear()
        recovery.deleteRecursively()
    }

    fun finish() { recovery.deleteRecursively() }
}
