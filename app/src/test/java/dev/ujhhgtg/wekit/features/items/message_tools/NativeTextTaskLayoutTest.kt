package dev.ujhhgtg.wekit.features.items.message_tools

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class NativeTextTaskLayoutTest {
    // Actual native capture signatures: old and new task implementations differ after the map.
    private val captures = listOf("component", "boolean", "java.lang.String", "contact",
        "java.lang.String", "boolean", "java.lang.String", "java.lang.String", "java.lang.String",
        "int", "java.util.Map", "java.lang.String", "callback", "android.content.Context")

    @Test fun discoversCapturePositionsWithoutDependingOnUnrelatedTaskFields() {
        val old = NativeTextTaskLayout.fromTypes(captures)
        val newer = NativeTextTaskLayout.fromTypes(captures.toMutableList().apply { add(12, "java.lang.String") })
        assertEquals(NativeTextTaskLayout(7, 8, 9, 10), old)
        assertEquals(NativeTextTaskLayout(7, 8, 9, 10, 12), newer)
        assertEquals(old, NativeTextTaskLayout.fromTypes(captures.toMutableList().apply { removeAt(11) }))
        assertEquals(NativeTextTaskLayout(8, 9, 10, 11), NativeTextTaskLayout.fromTypes(listOf("boolean") + captures))
    }

    @Test fun rejectsAmbiguousOrChangedNativeCaptures() {
        for (changed in listOf(captures + "java.util.Map", captures + "int",
            captures.toMutableList().apply { this[8] = "java.lang.Object" },
            captures.toMutableList().apply { this[9] = "long" },
            captures.toMutableList().apply { addAll(12, listOf("java.lang.String", "java.lang.String")) })) {
            assertThrows(RuntimeException::class.java) { NativeTextTaskLayout.fromTypes(changed) }
        }
    }
}
