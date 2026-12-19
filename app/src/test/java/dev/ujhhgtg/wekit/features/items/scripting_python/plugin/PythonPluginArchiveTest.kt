package dev.ujhhgtg.wekit.features.items.scripting_python.plugin

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class PythonPluginArchiveTest {
    @TempDir lateinit var root: File
    private fun archive(vararg entries: Pair<String, String>): File = File(root, "input.zip").also { file ->
        ZipOutputStream(file.outputStream()).use { zip -> entries.forEach { (name, value) ->
            zip.putNextEntry(ZipEntry(name)); zip.write(value.toByteArray()); zip.closeEntry()
        } }
    }
    private fun install(zip: File, validate: (File) -> Unit = {}, maxEntries: Int = 1024, maxTotalBytes: Long = 1024) =
        PythonPluginArchive.install(zip, File(root, "scripts").apply { mkdirs() }, 512, 32,
            identify = { "example" }, validate = validate, maxEntries = maxEntries, maxTotalBytes = maxTotalBytes)
    private fun assertNoPublication() { assertTrue(File(root, "scripts").listFiles().orEmpty().isEmpty()) }

    @Test fun validatesCompleteTreeBeforeAtomicPublication() {
        val zip = archive("sample/plugin.json" to "{}", "sample/main.py" to "print('ok')")
        var checked = false
        assertEquals("example", install(zip, validate = {
            assertEquals("example", it.name)
            assertEquals("print('ok')", File(it, "main.py").readText())
            assertFalse(File(root, "scripts/example").exists())
            checked = true
        }))
        assertTrue(checked)
        assertEquals(listOf("example"), File(root, "scripts").list()!!.toList())
    }

    @Test fun failedValidationLeavesNoPartiallyInstalledPlugin() {
        val zip = archive("plugin.json" to "{}", "main.py" to "bad")
        assertThrows(IllegalArgumentException::class.java) { install(zip, validate = { require(false) }) }
        assertNoPublication()
    }

    @Test fun rejectsManifestBeforeUnboundedDecoding() {
        val zip = archive("plugin.json" to "x".repeat(33), "main.py" to "pass")
        assertThrows(IllegalArgumentException::class.java) { install(zip) }
        assertNoPublication()
    }

    @Test fun rejectsTotalExpandedBytesAndEntryCount() {
        val zip = archive("plugin.json" to "{}", "main.py" to "a".repeat(100), "other.py" to "b".repeat(100))
        assertThrows(IllegalArgumentException::class.java) { install(zip, maxTotalBytes = 150) }
        assertNoPublication()
        assertThrows(IllegalArgumentException::class.java) { install(zip, maxEntries = 2) }
        assertNoPublication()
    }

    @Test fun rejectsTraversalAndAmbiguousManifestRoots() {
        assertThrows(IllegalArgumentException::class.java) { install(archive("plugin.json" to "{}", "../outside.py" to "x")) }
        assertFalse(File(root, "outside.py").exists())
        assertNoPublication()
        assertThrows(IllegalArgumentException::class.java) { install(archive("a/plugin.json" to "{}", "b/plugin.json" to "{}")) }
        assertNoPublication()
    }

    @Test fun actualStreamBytesHaveIndependentLimits() {
        val output = ByteArrayOutputStream()
        assertThrows(IllegalArgumentException::class.java) {
            PythonPluginArchive.copyBounded(ByteArrayInputStream(ByteArray(9000)), output, 8200)
        }
        assertTrue(output.size() <= 8200)
    }

    @Test fun duplicateZipEntriesAreRejectedBeforeTheyOverwriteEachOther() {
        val zip = archive("plugin.json" to "{}", "main0.py" to "first", "main1.py" to "second")
        // ZIP writers normally prevent duplicates. Forge the second local/central filename,
        // preserving byte lengths, to represent an imported archive produced by another tool.
        val bytes = zip.readBytes()
        val original = "main1.py".toByteArray()
        val duplicate = "main0.py".toByteArray()
        for (offset in 0..bytes.size - original.size) {
            if (original.indices.all { bytes[offset + it] == original[it] }) {
                duplicate.copyInto(bytes, offset)
            }
        }
        zip.writeBytes(bytes)
        assertThrows(IllegalArgumentException::class.java) { install(zip) }
        assertNoPublication()
    }

    @Test fun existingPluginIsNeverReplaced() {
        val live = File(root, "scripts/example").apply { mkdirs() }
        File(live, "main.py").writeText("original")
        assertThrows(IllegalArgumentException::class.java) { install(archive("plugin.json" to "{}", "main.py" to "changed")) }
        assertEquals("original", File(live, "main.py").readText())
        assertEquals(listOf("example"), File(root, "scripts").list()!!.toList())
    }
}
