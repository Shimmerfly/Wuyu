package dev.ujhhgtg.wekit.utils.fs

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class ScriptStorageMigrationTest {
    @TempDir lateinit var temp: File

    @Test fun `migration preserves source and old enabled state without overwriting external scripts`() {
        val privateRoot = File(temp, "private")
        val external = File(temp, "external")
        val enabled = plugin(privateRoot, "scripts_java/enabled", "old enabled")
        val disabled = plugin(privateRoot, "scripts_java/disabled", "old disabled")
        File(disabled, "disabled.flag").writeText("")
        plugin(privateRoot, "scripts_java/existing", "old collision")
        val existing = plugin(external, "scripts_java/existing", "user edited")
        plugin(privateRoot, "scripts_python/dev.example", "python")

        ScriptStorageMigration.migrate(privateRoot, external)

        assertEquals("old enabled", File(enabled, "main.java").readText())
        assertTrue(File(external, "scripts_java/enabled/enabled.flag").isFile)
        assertTrue(File(external, "scripts_java/disabled/disabled.flag").isFile)
        assertFalse(File(external, "scripts_java/disabled/enabled.flag").exists())
        assertEquals("user edited", File(existing, "main.java").readText())
        assertFalse(File(existing, "enabled.flag").exists())
        assertTrue(File(privateRoot, "scripts_python/dev.example/main.java").isFile)
        assertTrue(File(external, "scripts_python/dev.example/main.java").isFile)
        assertTrue(File(external, "scripts_python/dev.example/${ScriptStorageMigration.PYTHON_STATE_VERSION}").isFile)

        File(external, "scripts_java/enabled").deleteRecursively()
        ScriptStorageMigration.migrate(privateRoot, external)
        assertFalse(File(external, "scripts_java/enabled").exists(), "deleted scripts must not resurrect on restart")
    }

    @Test fun `legacy backup enables existing scripts once and current backups retain explicit disabled discovery`() {
        val legacy = File(temp, "legacy").apply { mkdirs() }
        plugin(legacy, "old", "script")
        val disabled = plugin(legacy, "off", "script")
        File(disabled, "disabled.flag").writeText("")
        ScriptStorageMigration.upgradeRestoredJavaState(legacy)
        assertTrue(File(legacy, "old/enabled.flag").isFile)
        assertFalse(File(legacy, "off/enabled.flag").exists())
        plugin(legacy, "new", "script")
        ScriptStorageMigration.upgradeRestoredJavaState(legacy)
        assertFalse(File(legacy, "new/enabled.flag").exists())
    }

    private fun plugin(root: File, path: String, content: String): File = File(root, path).apply {
        mkdirs()
        File(this, "main.java").writeText(content)
    }
}
