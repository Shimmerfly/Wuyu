package dev.ujhhgtg.wekit.features.items.scripting_java

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class JavaScriptFilesTest {
    @TempDir lateinit var temp: File

    @Test fun `import removes enabled flag and refuses to overwrite an installed script`() {
        val root = File(temp, "scripts").apply { mkdirs() }
        val archive = zip("sample/info.prop" to "name=sample", "sample/main.java" to "void onLoad() {}", "sample/enabled.flag" to "1")
        val result = JavaScriptFiles.import(root, archive)
        assertTrue(File(result, "disabled.flag").isFile)
        assertFalse(File(result, "enabled.flag").exists())
        assertThrows(IllegalArgumentException::class.java) { JavaScriptFiles.import(root, archive) }
        assertEquals("void onLoad() {}", File(result, "main.java").readText())
        assertEquals(listOf("sample"), root.listFiles()!!.map { it.name })
    }

    @Test fun `traversal and incomplete archives do not leave published scripts`() {
        val root = File(temp, "scripts").apply { mkdirs() }
        val malicious = zip("sample/info.prop" to "name=sample", "sample/main.java" to "x", "sample/../outside" to "bad")
        assertThrows(IllegalArgumentException::class.java) { JavaScriptFiles.import(root, malicious) }
        assertTrue(root.listFiles()!!.isEmpty())
        assertFalse(File(temp, "outside").exists())
        val missing = zip("sample/info.prop" to "name=sample", "sample/other" to "x")
        assertThrows(IllegalArgumentException::class.java) { JavaScriptFiles.import(root, missing) }
        assertTrue(root.listFiles()!!.isEmpty())
    }

    private fun zip(vararg files: Pair<String, String>): File = File(temp, "sample.zip").apply {
        ZipOutputStream(outputStream()).use { zip ->
            files.forEach { (path, value) ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(value.toByteArray())
                zip.closeEntry()
            }
        }
    }
}
