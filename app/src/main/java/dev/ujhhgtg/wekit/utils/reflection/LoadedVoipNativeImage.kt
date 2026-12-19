package dev.ujhhgtg.wekit.utils.reflection

import android.os.Looper
import android.system.Os
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** Reads the library actually mapped by this process, including uncompressed APK mappings. */
object LoadedVoipNativeImage {
    private const val LIBRARY = "libaff_biz.so"
    private const val ENTRY = "lib/arm64-v8a/$LIBRARY"
    private const val MAX_BYTES = 64 * 1024 * 1024
    private data class Mapping(val path: String, val offset: Long, val inode: Long)

    fun read(): ByteArray {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Native image analysis must run off the UI thread" }
        val mappings = File("/proc/self/maps").useLines { lines ->
            lines.mapNotNull { line ->
                val parts = line.trim().split(Regex("\\s+"), limit = 6)
                if (parts.size != 6 || !parts[1].startsWith("r") ||
                    !(parts[5].endsWith("/$LIBRARY") || parts[5].endsWith(".apk"))) null
                else Mapping(parts[5], parts[2].toLong(16), parts[4].toLong())
            }.distinct().toList()
        }
        var result: ByteArray? = null
        for ((path, regions) in mappings.groupBy { it.path }) {
            if (path.endsWith("/$LIBRARY")) {
                RandomAccessFile(path, "r").use { file ->
                    val inode = Os.fstat(file.fd).st_ino
                    check(regions.any { it.inode == inode && it.offset == 0L }) { "Mapped native file changed" }
                    val size = file.length()
                    require(size in 64..MAX_BYTES.toLong())
                    val bytes = ByteArray(size.toInt())
                    file.readFully(bytes)
                    check(result == null) { "Multiple VoIP native libraries are mapped" }
                    result = bytes
                }
            } else {
                // ZipFile handles central-directory/signing-block layouts. An APK entry alone
                // is not proof it is loaded: require an actual mapping at its ELF header and
                // byte-for-byte equality with the mapped file's uncompressed entry bytes.
                ZipFile(path).use { archive ->
                    val entry = archive.getEntry(ENTRY) ?: return@use
                    if (entry.method != ZipEntry.STORED) return@use
                    require(entry.size in 64..MAX_BYTES.toLong())
                    val bytes = ByteArray(entry.size.toInt())
                    archive.getInputStream(entry).use { input ->
                        var read = 0
                        while (read < bytes.size) {
                            val count = input.read(bytes, read, bytes.size - read)
                            check(count > 0) { "Truncated native APK entry" }
                            read += count
                        }
                        check(input.read() == -1) { "Native APK entry size changed" }
                    }
                    RandomAccessFile(path, "r").use { file ->
                        val inode = Os.fstat(file.fd).st_ino
                        val scratch = ByteArray(8192)
                        val matches = regions.filter { region ->
                            if (region.inode != inode || region.offset > file.length() - bytes.size) false
                            else {
                                file.seek(region.offset)
                                file.readFully(scratch, 0, 64)
                                if ((0 until 64).any { scratch[it] != bytes[it] }) false
                                else {
                                    var matched = 64
                                    while (matched < bytes.size) {
                                        val count = minOf(scratch.size, bytes.size - matched)
                                        file.readFully(scratch, 0, count)
                                        if ((0 until count).any { scratch[it] != bytes[matched + it] }) break
                                        matched += count
                                    }
                                    matched == bytes.size
                                }
                            }
                        }
                        if (matches.isNotEmpty()) {
                            check(matches.size == 1 && result == null) { "Multiple VoIP native images are mapped" }
                            result = bytes
                        }
                    }
                }
            }
        }
        return checkNotNull(result) { "Cannot identify the loaded ARM64 VoIP native library" }
    }
}
