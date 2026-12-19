package dev.ujhhgtg.wekit.utils.themes

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ThemeArchiveTest {
    @TempDir lateinit var directory: File

    @Test fun `root and wrapped archives retain resources and parse flat configuration`() {
        listOf("", "wrapped/").forEachIndexed { index, prefix ->
            val root = File(directory, "themes-$index")
            val theme = ThemeArchive.importZip(zip(mapOf(
                "${prefix}manifest.json" to """{"id":"test","name":"Ocean","author":"A"}""",
                "${prefix}colors.json" to """{"chat.input.text":"#123456","chat.link_text":-1}""",
                "${prefix}strings.json" to """{"greeting":"Hello"}""",
                "${prefix}chat/background.png" to "image bytes",
            )), root)
            assertEquals("test", theme.id)
            assertEquals(0xFF123456.toInt(), theme.colors["chat.input.text"])
            assertEquals(-1, theme.colors["chat.link_text"])
            assertEquals("Hello", theme.strings["greeting"])
            assertEquals("image bytes", File(root, "test/chat/background.png").readText())
            assertEquals(listOf("test"), root.list()!!.toList())
        }
    }

    @Test fun `traversal absolute and ambiguous paths leave no imported files`() {
        listOf("../escape.png", "/escape.png", "C:/escape.png", "chat\\escape.png", "chat/../escape.png").forEach { name ->
            val root = File(directory, "themes")
            assertThrows(IllegalArgumentException::class.java) {
                ThemeArchive.importZip(zip(mapOf("manifest.json" to manifest, name to "bad")), root)
            }
            assertTrue(root.list().orEmpty().isEmpty())
        }
        assertFalse(File(directory, "escape.png").exists())
    }

    @Test fun `invalid metadata and nested configuration are rejected before commit`() {
        listOf(
            mapOf("manifest.json" to "[]"),
            mapOf("manifest.json" to """{"name":"Ocean","id":"../outside"}"""),
            mapOf("manifest.json" to manifest, "colors.json" to """{"chat":{"text":"#ffffff"}}"""),
            mapOf("manifest.json" to manifest, "colors.json" to """{"text":"#GGGGGG"}"""),
            mapOf("manifest.json" to manifest, "strings.json" to """{"text":12}"""),
        ).forEach { entries ->
            val root = File(directory, "themes")
            assertThrows(IllegalArgumentException::class.java) { ThemeArchive.importZip(zip(entries), root) }
            assertTrue(root.list().orEmpty().isEmpty())
        }
    }

    @Test fun `duplicate theme never replaces existing resources`() {
        val root = File(directory, "themes")
        ThemeArchive.importZip(zip(mapOf("manifest.json" to manifest, "home/background.png" to "original")), root)
        assertThrows(Exception::class.java) {
            ThemeArchive.importZip(zip(mapOf("manifest.json" to manifest, "home/background.png" to "changed")), root)
        }
        assertEquals("original", File(root, "test/home/background.png").readText())
        assertEquals(listOf("test"), root.list()!!.toList())
    }

    @Test fun `case collisions and sibling payloads are rejected`() {
        listOf(
            mapOf("manifest.json" to manifest, "home/icon.png" to "a", "home/ICON.png" to "b"),
            mapOf("wrapped/manifest.json" to manifest, "outside.png" to "a"),
            mapOf("a/manifest.json" to manifest, "b/manifest.json" to manifest),
        ).forEach { entries ->
            val root = File(directory, "themes")
            assertThrows(IllegalArgumentException::class.java) { ThemeArchive.importZip(zip(entries), root) }
            assertTrue(root.list().orEmpty().isEmpty())
        }
    }

    @Test fun `expanded file size limit is enforced while streaming`() {
        val root = File(directory, "themes")
        assertThrows(IllegalArgumentException::class.java) {
            ThemeArchive.importZip(zip(mapOf("manifest.json" to manifest, "home/background.png" to "x".repeat(17 * 1024 * 1024))), root)
        }
        assertTrue(root.list().orEmpty().isEmpty())
    }

    @Test fun `legacy directory name remains its selected id`() {
        val theme = File(directory, "旧主题").apply { mkdirs() }
        File(theme, "manifest.json").writeText("""{"name":"Legacy"}""")
        assertEquals("旧主题", ThemeArchive.readDirectory(theme).id)
    }

    private val manifest = """{"id":"test","name":"Ocean"}"""

    private fun zip(entries: Map<String, String>): ByteArrayInputStream {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            entries.forEach { (name, value) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(value.toByteArray())
                zip.closeEntry()
            }
        }
        return ByteArrayInputStream(output.toByteArray())
    }
}
