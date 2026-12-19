package dev.ujhhgtg.wekit.dexkit.resolution

import dev.ujhhgtg.reflekt.utils.ReflectionClassLoader
import dev.ujhhgtg.wekit.dexkit.DexMethodDescriptor
import dev.ujhhgtg.wekit.dexkit.dsl.DexConstructorDelegate
import dev.ujhhgtg.wekit.dexkit.dsl.DexFieldDelegate
import dev.ujhhgtg.wekit.dexkit.dsl.DexMethodDelegate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class DexMemberKindTest {
    class Adapter(val names: Array<String>, val mode: Int) {
        fun value(): Int = mode
    }

    @Test fun matchedConstructorCanBeMaterializedAndInvoked() {
        val previous = ReflectionClassLoader.value
        try {
            ReflectionClassLoader.value = javaClass.classLoader
            val expected = Adapter::class.java.getDeclaredConstructor(Array<String>::class.java, Int::class.javaPrimitiveType)
            val delegate = DexConstructorDelegate("adapter")
            delegate.setDescriptor(Adapter::class.java.name, DexMethodDescriptor.getConstructorTypeSig(expected))
            val actual = delegate.newInstance(arrayOf("test"), 7) as Adapter
            assertEquals(7, actual.mode)
            assertEquals("test", actual.names.single())
        } finally {
            ReflectionClassLoader.value = previous
        }
    }

    @Test fun methodConstructorMismatchFailsDuringResolutionAndCacheLoad() {
        val owner = DexMethodDescriptor.getTypeSig(Adapter::class.java)
        val constructor = "$owner-><init>([Ljava/lang/String;I)V"
        assertThrows(IllegalArgumentException::class.java) {
            DexMethodDelegate("adapter").setDescriptor(DexMethodDescriptor(constructor))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DexMethodDelegate("adapter").loadDescriptor(constructor)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DexConstructorDelegate("value").loadDescriptor("$owner->value()I")
        }
    }

    @Test fun staleFieldTypeIsNotAcceptedMerelyBecauseTheNameExists() {
        val previous = ReflectionClassLoader.value
        try {
            ReflectionClassLoader.value = javaClass.classLoader
            val owner = DexMethodDescriptor.getTypeSig(Adapter::class.java)
            val correct = DexFieldDelegate("names")
            correct.loadDescriptor("$owner->names:[Ljava/lang/String;")
            assertEquals(Array<String>::class.java, correct.field.type)
            val stale = DexFieldDelegate("names")
            stale.loadDescriptor("$owner->names:Ljava/lang/String;")
            assertThrows(NoSuchFieldException::class.java) { stale.field }
        } finally {
            ReflectionClassLoader.value = previous
        }
    }
}
