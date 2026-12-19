package dev.ujhhgtg.wekit.utils.reflection

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

/** Optional real-ELF acceptance corpus; the manifest is supplied by the desktop runner. */
class ElfJniLookupCorpusTest {
    @Test fun recoversMicrophoneToggleInProvidedHostLibraries() {
        val manifest = System.getenv("WEKIT_NATIVE_ELF_CORPUS")
        assumeTrue(manifest != null, "No native ELF corpus supplied")
        val paths = File(manifest!!).readLines().filter { it.isNotBlank() }
        require(paths.isNotEmpty())
        for (path in paths) {
            val bytes = ZipFile(path).use { archive ->
                val entry = checkNotNull(archive.getEntry("lib/arm64-v8a/libaff_biz.so"))
                require(entry.size in 64..64L * 1024 * 1024)
                archive.getInputStream(entry).use { input -> input.readBytes() }.also {
                    require(it.size.toLong() == entry.size)
                }
            }
            val found = ElfJniLookup(bytes).find("JniToggleMuteMicroPhoneAsync")
            assertEquals("(JLjava/lang/Object;)V", found.signature)
            val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            println("NATIVE_JNI_RESULT\t${File(path).name}\t$sha\t${found.name}\t${found.signature}")
        }
    }
}
