package dev.ujhhgtg.wekit.utils.reflection

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class DexInputFingerprintTest {
    @TempDir lateinit var directory: File

    private fun archive(file: File, bytes: ByteArray) {
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("classes.dex").apply { time = 0 })
            zip.write(bytes)
            zip.closeEntry()
        }
    }

    @Test fun sameVersionAndPathWithChangedPatchCannotReuseCache() {
        val file = File(directory, "tinker_classN.apk")
        archive(file, ByteArray(256) { 1 })
        val groups = listOf(listOf(file.path))
        val before = DexInputFingerprint.calculate(groups, "tinker")
        val oldTime = file.lastModified()
        archive(file, ByteArray(256) { 2 })
        file.setLastModified(oldTime)
        assertNotEquals(before, DexInputFingerprint.calculate(groups, "tinker"))
    }

    @Test fun sourceOrderAndGroupingArePartOfCacheIdentity() {
        val base = File(directory, "base.apk")
        val patch = File(directory, "patch.apk")
        archive(base, byteArrayOf(1, 2, 3))
        archive(patch, byteArrayOf(4, 5, 6))
        val before = DexInputFingerprint.calculate(listOf(listOf(patch.path), listOf(base.path)), "tinker")
        assertEquals(before, DexInputFingerprint.calculate(listOf(listOf(patch.path), listOf(base.path)), "tinker"))
        assertNotEquals(before, DexInputFingerprint.calculate(listOf(listOf(base.path), listOf(patch.path)), "tinker"))
        assertNotEquals(before, DexInputFingerprint.calculate(listOf(listOf(patch.path, base.path)), "tinker"))
        assertNotEquals(before, DexInputFingerprint.calculate(listOf(listOf(patch.path), listOf(base.path)), "ordinary"))
    }
}
