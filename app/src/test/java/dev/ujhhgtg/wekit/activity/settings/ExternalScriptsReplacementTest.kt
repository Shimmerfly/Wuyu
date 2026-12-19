package dev.ujhhgtg.wekit.activity.settings

import dev.ujhhgtg.wekit.utils.fs.ScriptStorageMigration
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class ExternalScriptsReplacementTest {
    @TempDir lateinit var temp: File

    @Test fun `external replacement rolls back both language trees when internal restore fails`() {
        val external = File(temp, "external")
        val staging = File(temp, "private-staging")
        write(external, "scripts_java/old/main.java", "old java")
        write(external, "scripts_python/old/main.py", "old python")
        write(staging, "scripts_java/new/main.java", "new java")
        write(staging, "scripts_python/new/main.py", "new python")
        val transaction = ExternalScriptsReplacement(external, staging)
        transaction.apply()
        assertTrue(File(external, "scripts_java/new/main.java").isFile)
        assertFalse(File(external, "scripts_java/old").exists())
        assertTrue(File(staging, "scripts_java/new/main.java").isFile)
        transaction.rollback()
        assertEquals("old java", File(external, "scripts_java/old/main.java").readText())
        assertEquals("old python", File(external, "scripts_python/old/main.py").readText())
        assertFalse(File(external, "scripts_java/new").exists())
        assertEquals(setOf("scripts_java", "scripts_python"), external.listFiles()!!.map { it.name }.toSet())
    }

    @Test fun `successful empty restore does not resurrect retained migration source`() {
        val external = File(temp, "external").apply { mkdirs() }
        val staging = File(temp, "staging").apply { mkdirs() }
        val legacy = File(temp, "legacy")
        write(legacy, "scripts_java/old/main.java", "old")
        val transaction = ExternalScriptsReplacement(external, staging)
        transaction.apply()
        transaction.finish()
        ScriptStorageMigration.migrate(legacy, external)
        assertFalse(File(external, "scripts_java/old").exists())
        assertTrue(File(legacy, "scripts_java/old/main.java").isFile)
    }

    private fun write(root: File, path: String, content: String) {
        File(root, path).apply { parentFile!!.mkdirs(); writeText(content) }
    }
}
