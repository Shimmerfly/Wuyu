package dev.ujhhgtg.wekit.utils.reflection

import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

/** Identity of the DEX contents and lookup order, independent of the host's marketing version. */
object DexInputFingerprint {
    private val dexEntry = Regex("classes(?:[2-9]|[1-9][0-9]+)?\\.dex")

    fun calculate(groups: List<List<String>>, policy: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        fun add(value: String) {
            val bytes = value.toByteArray(Charsets.UTF_8)
            digest.update(bytes.size.toString().toByteArray(Charsets.US_ASCII))
            digest.update(0)
            digest.update(bytes)
        }
        add(policy)
        groups.forEachIndexed { group, paths ->
            add("group:$group")
            paths.forEach { path ->
                val file = File(path)
                add(file.canonicalPath)
                add(file.length().toString())
                if (file.extension.equals("dex", true)) {
                    val contents = MessageDigest.getInstance("SHA-256")
                    file.inputStream().use { input ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            contents.update(buffer, 0, count)
                        }
                    }
                    add(contents.digest().joinToString("") { "%02x".format(it.toInt() and 255) })
                } else ZipFile(file).use { zip ->
                    val entries = zip.entries().asSequence().filter { dexEntry.matches(it.name) }
                        .sortedBy { it.name.removePrefix("classes").removeSuffix(".dex").toIntOrNull() ?: 1 }
                        .toList()
                    entries.forEach { entry ->
                        // ZIP's per-entry CRC and size describe its uncompressed DEX content.
                        require(entry.crc >= 0 && entry.size >= 0) { "Missing DEX entry identity: $path!${entry.name}" }
                        add(entry.name)
                        add(entry.size.toString())
                        add(entry.crc.toString())
                    }
                }
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}
