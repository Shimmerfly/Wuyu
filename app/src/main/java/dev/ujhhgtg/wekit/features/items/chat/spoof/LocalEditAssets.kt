package dev.ujhhgtg.wekit.features.items.chat.spoof

import dev.ujhhgtg.wekit.utils.fs.KnownPaths
import dev.ujhhgtg.wekit.utils.fs.moveReplacing
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.file.Path
import java.nio.file.Files
import java.security.MessageDigest

/** Streaming private media store; avoids allocating an entire selected video on the heap. */
object LocalEditAssets {
    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun dir(owner: String, slot: String) = KnownPaths.moduleRoot.resolve("local-message-media").resolve(hash("$owner|$slot".toByteArray())).also { Files.createDirectories(it) }
    @Synchronized fun importBinding(owner: String, slot: String, bytes: ByteArray, mimeType: String): Boolean =
        ByteArrayInputStream(bytes).use { import(owner, slot, it) }
    @Synchronized fun importBinding(owner: String, slot: String, source: Path, mimeType: String): Boolean =
        Files.newInputStream(source).use { import(owner, slot, it) }
    private fun import(owner: String, slot: String, input: InputStream): Boolean {
        val directory = dir(owner, slot); val stage = directory.resolve("import.tmp")
        val digest = MessageDigest.getInstance("SHA-256"); var size = 0L
        try {
            Files.newOutputStream(stage).use { output ->
                val bytes = ByteArray(65536)
                while (true) {
                    val count = input.read(bytes); if (count < 0) break
                    size += count; require(size <= 104_857_600) { "媒体超过 100 MiB" }
                    digest.update(bytes, 0, count); output.write(bytes, 0, count)
                }
            }
            require(size > 0) { "媒体为空" }
            val id = digest.digest().joinToString("") { "%02x".format(it) }
            stage.moveReplacing(directory.resolve("$id.media"))
            val pointer = directory.resolve("current.tmp"); Files.newOutputStream(pointer).use { it.write(id.toByteArray()) }
            pointer.moveReplacing(directory.resolve("current"))

            return true
        } finally { Files.deleteIfExists(stage) }
    }
    @Synchronized fun bindingAssetId(owner: String, slot: String): String? {
        val pointer = dir(owner, slot).resolve("current")
        if (!Files.exists(pointer)) return null
        return String(Files.readAllBytes(pointer)).also { check(it.matches(Regex("[0-9a-f]{64}"))) }
    }
    @Synchronized fun copyBinding(owner: String, slot: String, target: Path): Boolean {
        val id = bindingAssetId(owner, slot) ?: return false
        val stage = target.resolveSibling(target.fileName.toString() + ".partial")
        try { Files.copy(dir(owner, slot).resolve("$id.media"), stage, java.nio.file.StandardCopyOption.REPLACE_EXISTING); stage.moveReplacing(target); return true }
        finally { Files.deleteIfExists(stage) }
    }
    @Synchronized fun restoreBinding(owner: String, slot: String, id: String?) {
        val directory = dir(owner, slot)
        if (id == null) { Files.deleteIfExists(directory.resolve("current")); return }
        require(id.matches(Regex("[0-9a-f]{64}")) && Files.isRegularFile(directory.resolve("$id.media")))
        val stage = directory.resolve("current.tmp")
        Files.newOutputStream(stage).use { it.write(id.toByteArray()) }
        stage.moveReplacing(directory.resolve("current"))
    }
    @Synchronized fun pruneVersions(owner: String, slot: String) {
        val id = bindingAssetId(owner, slot)
        Files.newDirectoryStream(dir(owner, slot), "*.media").use { files ->
            files.forEach { if (it.fileName.toString() != "$id.media") Files.delete(it) }
        }
    }
    @Synchronized fun removeBinding(owner: String, slot: String): Boolean {
        val directory = dir(owner, slot)
        Files.newDirectoryStream(directory).use { files -> files.forEach { Files.delete(it) } }
        Files.delete(directory); return true
    }
}
