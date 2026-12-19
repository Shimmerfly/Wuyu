package dev.ujhhgtg.wekit.features.items.scripting_python.plugin

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** Bounded extraction and validation happen before publication in the scripts directory. */
internal object PythonPluginArchive {
    fun install(
        archive: File,
        directory: File,
        maxFileBytes: Long,
        maxManifestBytes: Long,
        identify: (String) -> String,
        validate: (File) -> Unit,
        maxEntries: Int = 1024,
        maxTotalBytes: Long = 64L * 1024 * 1024,
    ): String {
        require(directory.isDirectory) { "Python scripts directory is unavailable" }
        val staging = File(directory, ".importing-${UUID.randomUUID()}")
        check(staging.mkdir()) { "Unable to create Python import staging directory" }
        var failure: Throwable? = null
        try {
            ZipFile(archive).use { zip ->
                val files = ArrayList<ZipEntry>()
                val names = HashSet<String>()
                val iterator = zip.entries()
                var count = 0
                while (iterator.hasMoreElements()) {
                    val entry = iterator.nextElement()
                    require(++count <= maxEntries) { "Python archive contains too many entries" }
                    val name = entry.name.removeSuffix("/")
                    require(name.isNotEmpty() && '\\' !in name && ':' !in name && '\u0000' !in name &&
                        name.split('/').none { it.isEmpty() || it == "." || it == ".." }) { "Invalid Python archive path" }
                    require(names.add(name)) { "Duplicate Python archive path: $name" }
                    if (!entry.isDirectory && !name.startsWith("__MACOSX/") && !name.endsWith(".DS_Store")) files += entry
                }
                val manifests = files.filter { it.name == "plugin.json" ||
                    (it.name.endsWith("/plugin.json") && '/' !in it.name.removeSuffix("/plugin.json")) }
                require(manifests.size == 1) { "Python archive must contain exactly one plugin.json" }
                val manifest = manifests.single()
                val prefix = manifest.name.removeSuffix("plugin.json")
                require(files.all { it.name.startsWith(prefix) }) { "Python archive has files outside its plugin directory" }
                val manifestBytes = ByteArrayOutputStream()
                zip.getInputStream(manifest).use { copyBounded(it, manifestBytes, maxManifestBytes) }
                val id = identify(manifestBytes.toString(Charsets.UTF_8.name()))
                require(Regex("[a-z0-9]+([._-][a-z0-9]+)*").matches(id)) { "Invalid Python plugin ID" }
                val destination = File(directory, id)
                require(!destination.exists()) { "Plugin already exists: $id" }
                val prepared = File(staging, id)
                check(prepared.mkdir())
                var total = 0L
                files.forEach { entry ->
                    val relative = entry.name.removePrefix(prefix)
                    val target = File(prepared, relative)
                    require(target.canonicalPath.startsWith(prepared.canonicalPath + File.separator)) { "Python archive entry escapes its directory" }
                    check(target.parentFile!!.isDirectory || target.parentFile!!.mkdirs())
                    val limit = minOf(if (entry === manifest) maxManifestBytes else maxFileBytes, maxTotalBytes - total)
                    require(limit >= 0 && (entry.size < 0 || entry.size <= limit)) { "Python archive exceeds size limits" }
                    val actual = zip.getInputStream(entry).use { input -> target.outputStream().use { copyBounded(input, it, limit) } }
                    require(entry.size < 0 || actual == entry.size) { "Python archive entry size mismatch" }
                    total += actual
                }
                validate(prepared)
                // Same-volume move, with no replacement and no partial-copy fallback.
                Files.move(prepared.toPath(), destination.toPath())
                return id
            }
        } catch (error: Throwable) {
            failure = error
            throw error
        } finally {
            if (!staging.deleteRecursively()) {
                val cleanup = IllegalStateException("Unable to remove Python import staging directory")
                if (failure != null) failure.addSuppressed(cleanup) else throw cleanup
            }
        }
    }

    internal fun copyBounded(input: InputStream, output: OutputStream, limit: Long): Long {
        val buffer = ByteArray(8192)
        var total = 0L
        while (true) {
            val size = input.read(buffer)
            if (size < 0) return total
            total += size
            require(total <= limit) { "Python archive stream exceeds size limit" }
            output.write(buffer, 0, size)
        }
    }
}
