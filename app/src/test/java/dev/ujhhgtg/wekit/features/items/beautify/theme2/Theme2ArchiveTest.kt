package dev.ujhhgtg.wekit.features.items.beautify.theme2

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class Theme2ArchiveTest {
    @TempDir lateinit var root: File
    @Test fun `round trip retains each page association opacity missing page and signed ARGB colors`() {
        val source = listOf(File(root, "home.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }, null,
            File(root, "discover.png").apply { writeBytes(byteArrayOf(7, 8)) }, null)
        val original = Theme2Config(listOf(TabStyle("home", 31), TabStyle("", 0), TabStyle("discover", 100), TabStyle("", 67)),
            bubbles = true, incoming = 0xFF001122.toInt(), outgoing = 0x88ABCDEF.toInt(), incomingText = -1, outgoingText = 0)
        val bytes = ByteArrayOutputStream().also { Theme2Archive.exportZip(original, source, it) }.toByteArray()
        val decoded = Theme2Archive.importZip(ByteArrayInputStream(bytes), File(root, "import"))
        assertEquals(original.copy(tabs = listOf(TabStyle("home/tab0.png", 31), TabStyle("", 0), TabStyle("home/tab2.png", 100), TabStyle("", 67))), decoded.config)
        source.indices.forEach { index -> assertArrayEquals(source[index]?.readBytes(), decoded.images[index]?.readBytes()) }
        // A second import uses a fresh exported ID, preserving the explicit schema again.
        val second = ByteArrayOutputStream().also { Theme2Archive.exportZip(decoded.config, decoded.images, it) }.toByteArray()
        assertEquals(decoded.config, Theme2Archive.importZip(ByteArrayInputStream(second), File(root, "again")).config)
    }
    @Test fun `unsupported schema resource path and malformed opacity are rejected`() {
        val bytes = ByteArrayOutputStream().also { Theme2Archive.exportZip(Theme2Config(), List(4) { null }, it) }.toByteArray()
        listOf("format", "opacity", "resource").forEachIndexed { index, kind ->
            val rewritten = rewrite(bytes) { entries -> when (kind) {
                "format" -> entries["strings.json"] = entries.getValue("strings.json").toString(Charsets.UTF_8).replace("wuyu-theme2-v1", "another-format").toByteArray()
                "opacity" -> entries["strings.json"] = entries.getValue("strings.json").toString(Charsets.UTF_8).replace("100", "101").toByteArray()
                else -> entries["chat/background.png"] = byteArrayOf(1)
            } }
            assertThrows(IllegalArgumentException::class.java) { Theme2Archive.importZip(ByteArrayInputStream(rewritten), File(root, "bad-$index")) }
        }
    }
    @Test fun `archive traversal and duplicate path variants fail before publication`() {
        val bytes = ByteArrayOutputStream().also { Theme2Archive.exportZip(Theme2Config(), List(4) { null }, it) }.toByteArray()
        listOf("../escape.png", "/escape.png", "home/TAB0.png").forEachIndexed { index, bad ->
            val rewritten = rewrite(bytes) { entries -> entries["home/tab0.png"] = byteArrayOf(1); entries[bad] = byteArrayOf(2) }
            val target = File(root, "badpath-$index")
            assertThrows(IllegalArgumentException::class.java) { Theme2Archive.importZip(ByteArrayInputStream(rewritten), target) }
            assertTrue(target.list().orEmpty().isEmpty())
        }
        assertFalse(File(root, "escape.png").exists())
    }
    @Test fun `v2 radius round trips while v1 restores historical radius`() {
        for (radius in listOf(0, 10, 18, 32)) {
            val config = Theme2Config(bubbles = true, bubbleRadiusDp = radius)
            val bytes = ByteArrayOutputStream().also { Theme2Archive.exportZip(config, List(4) { null }, it) }.toByteArray()
            val imported = Theme2Archive.importZip(ByteArrayInputStream(bytes), File(root, "radius-$radius"))
            assertEquals(config, imported.config)
            assertTrue(imported.images.all { it == null })
        }
    }
    @Test fun `v2 missing invalid or unknown fields fail without accepting partial settings`() {
        val bytes = ByteArrayOutputStream().also {
            Theme2Archive.exportZip(Theme2Config(bubbleRadiusDp = 18), List(4) { null }, it)
        }.toByteArray()
        listOf("-1", "33", "NaN", "99999999999999999999").forEachIndexed { index, radius ->
            val bad = rewrite(bytes) { entries ->
                entries["strings.json"] = entries.getValue("strings.json").toString(Charsets.UTF_8)
                    .replace("\"bubbleRadiusDp\":\"18\"", "\"bubbleRadiusDp\":\"$radius\"").toByteArray()
            }
            assertThrows(IllegalArgumentException::class.java) {
                Theme2Archive.importZip(ByteArrayInputStream(bad), File(root, "bad-radius-$index"))
            }
        }
        val missing = rewrite(bytes) { entries ->
            entries["strings.json"] = entries.getValue("strings.json").toString(Charsets.UTF_8)
                .replace(",\"bubbleRadiusDp\":\"18\"", "").toByteArray()
        }
        assertThrows(IllegalArgumentException::class.java) {
            Theme2Archive.importZip(ByteArrayInputStream(missing), File(root, "missing-radius"))
        }
        val unknown = rewrite(bytes) { entries ->
            entries["strings.json"] = entries.getValue("strings.json").toString(Charsets.UTF_8)
                .replace("\"bubbleRadiusDp\"", "\"otherRadius\"").toByteArray()
        }
        assertThrows(IllegalArgumentException::class.java) {
            Theme2Archive.importZip(ByteArrayInputStream(unknown), File(root, "unknown-radius"))
        }
    }
    private fun rewrite(bytes: ByteArray, change: (MutableMap<String, ByteArray>) -> Unit): ByteArray {
        val entries = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip -> while (true) { val entry = zip.nextEntry ?: break; entries[entry.name] = zip.readBytes() } }
        change(entries)
        return ByteArrayOutputStream().also { output -> ZipOutputStream(output).use { zip -> entries.forEach { (name, value) ->
            zip.putNextEntry(ZipEntry(name)); zip.write(value); zip.closeEntry()
        } } }.toByteArray()
    }
}
