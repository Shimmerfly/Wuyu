package dev.ujhhgtg.wekit.utils

import bsh.Interpreter
import bsh.snapshot.BshSnapshotHelper
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.ObjectOutputStream
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class BshSnapshotDecompilerTest {
    private val source = "int count = 2; String greeting = \"hello\"; if (count > 0) { count += 3; }"
    private fun encrypted(): ByteArray = ByteArrayOutputStream().also {
        BshSnapshotHelper.writeEncrypted(Interpreter().compileSnapshot(source), it, BshSnapshotDecompiler.SECRET_KEY)
    }.toByteArray()

    @Test fun encryptedAndPlainAstHaveTheSameOutputWithShortReads() {
        val snapshot = Interpreter().compileSnapshot(source)
        val plain = ByteArrayOutputStream().also { buffer -> ObjectOutputStream(buffer).use { it.writeObject(snapshot) } }.toByteArray()
        val shortReads = object : ByteArrayInputStream(encrypted()) {
            override fun read(buffer: ByteArray, offset: Int, length: Int) = super.read(buffer, offset, minOf(length, 1))
        }
        val result = BshSnapshotDecompiler.decompileStream(shortReads)
        assertEquals(BshSnapshotDecompiler.decompileStream(plain.inputStream()), result)
        assertTrue(result.contains("hello"))
        assertTrue(result.contains("count"))
    }

    @Test fun rejectsTamperingAndUnknownFormats() {
        val damaged = encrypted().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        for (bytes in listOf(damaged, byteArrayOf(1, 2, 3), "not a snapshot".toByteArray(), encrypted().copyOf(12))) {
            assertThrows(IOException::class.java) { BshSnapshotDecompiler.decompileStream(bytes.inputStream()) }
        }
    }

    @Test fun rejectsSerializedObjectsOutsideAstTypes() {
        val bytes = ByteArrayOutputStream().also { b -> ObjectOutputStream(b).use { it.writeObject(java.io.File("unused")) } }.toByteArray()
        assertThrows(IOException::class.java) { BshSnapshotDecompiler.decompileStream(bytes.inputStream()) }
    }

    @Test fun preservesMethodsLoopsImportsAndModifiersInEncryptedAst() {
        val snapshot = Interpreter().compileSnapshot("""
            import java.util.ArrayList;
            final int limit = 3;
            int sum(int n) { int result = 0; for (int i = 0; i < n; i++) { result += i; } return result; }
            String[] labels = new String[] { "first", "second" };
        """.trimIndent())
        val bytes = ByteArrayOutputStream().also {
            BshSnapshotHelper.writeEncrypted(snapshot, it, BshSnapshotDecompiler.SECRET_KEY)
        }.toByteArray()
        val restored = BshSnapshotDecompiler.decompileStream(bytes.inputStream())
        assertEquals(BshSnapshotDecompiler.decompile(snapshot), restored)
        assertTrue(restored.contains("ArrayList"))
        assertTrue(restored.contains("sum("))
        assertTrue(restored.contains("return"))
    }
}
