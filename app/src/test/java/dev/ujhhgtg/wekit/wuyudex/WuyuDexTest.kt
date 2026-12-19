package dev.ujhhgtg.wekit.wuyudex

import dev.ujhhgtg.wekit.wuyudex.query.enums.MatchType
import dev.ujhhgtg.wekit.wuyudex.query.enums.OpCodeMatchType
import dev.ujhhgtg.wekit.wuyudex.query.matchers.MethodMatcher
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.File
import java.security.MessageDigest
import java.util.zip.Adler32
import java.util.zip.ZipFile

class WuyuDexTest {
    @Test fun mappedAndInMemoryReadersResolveIdenticalMetadata() {
        val bytes = ZipFile(fixture()).use { z -> z.getInputStream(z.getEntry("classes.dex")).use { it.readBytes() } }
        WuyuDexBridge.create(arrayOf(bytes)).use { memory ->
            WuyuDexBridge.create(fixture().path).use { mapped ->
                val a = memory.findClass {}.flatMap { it.methods }.associate { it.descriptor to it.code }
                val b = mapped.findClass {}.flatMap { it.methods }.associate { it.descriptor to it.code }
                assertEquals(a, b)
                val reader = mapped.getClassData("fixture.ParserFixture")!!.reader!!
                // Force eviction and random re-reads of the lazily decoded string table.
                val expected = reader.strings.toList()
                assertEquals(expected.reversed(), reader.strings.indices.reversed().map { reader.strings[it] })
            }
        }
    }

    private fun fixture(name: String = "fixture.zip") = File(requireNotNull(javaClass.getResource("/wuyudex/$name")).toURI())
    private fun <T> query(block: (WuyuDexBridge) -> T): T = WuyuDexBridge.create(fixture().path).use(block)

    @Test fun readsModifiedUtfAndIgnoresUnreferencedStrings() = query { dex ->
        assertEquals("get", dex.findMethod { matcher { usingEqStrings("anchor\u0000🚀") } }.single().name)
        assertTrue(dex.findMethod { matcher { usingEqStrings("not-an-instruction-reference") } }.isEmpty())
        assertEquals(1, dex.getDexNum())
    }
    @Test fun separatesFieldReadsWritesAndCallers() = query { dex ->
        val first = dex.getFieldData("Lfixture/ParserFixture;->first:Ljava/lang/String;")!!
        assertEquals(listOf("read"), first.readers.map { it.name })
        assertTrue(first.writers.isEmpty())
        val second = dex.getFieldData("Lfixture/ParserFixture;->second:Ljava/lang/String;")!!
        assertEquals(listOf("write"), second.writers.map { it.name })
        assertTrue(second.readers.isEmpty())
        val write = dex.getMethodData("Lfixture/ParserFixture;->write(Ljava/lang/String;)V")!!
        assertEquals(listOf("call"), write.callers.map { it.name })
        assertTrue(dex.getMethodData("Lfixture/ParserFixture;->call()Ljava/lang/String;")!!.invokes.any { it.name == "read" })
    }
    @Test fun enforcesDistinctCollectionWitnesses() = query { dex ->
        assertEquals(1, dex.findClass { matcher { fields { add { type = "java.lang.String" }; add { type = "java.lang.String" } } } }.size)
        assertTrue(dex.findClass { matcher { fields { repeat(4) { add { type = "java.lang.String" } } } } }.isEmpty())
        assertTrue(dex.findClass { matcher { fields { count(1); add { type = "java.lang.String" }; matchType = MatchType.Equals } } }.isEmpty())
    }
    @Test fun numbersAndPayloadBoundaries() = query { dex ->
        assertEquals("write", dex.findMethod { matcher { usingNumbers(-7) } }.single().name)
        assertEquals("fraction", dex.findMethod { matcher { usingNumbers(0.5f) } }.single().name)
        for (name in listOf("payload", "sparse", "packed")) {
            val method = dex.getClassData("fixture.ParserFixture")!!.methods.single { it.name == name }
            assertTrue(method.code.opcodes.isNotEmpty())
            assertTrue(method.usingStrings.isEmpty())
        }
    }
    @Test fun signatureAndDisjunctionDoNotLoosenCommonConstraints() = query { dex ->
        val result = dex.findMethod { matcher {
            declaredClass = "fixture.ParserFixture"
            returnType = "java.lang.String"
            anyOf(MethodMatcher().name("read"), MethodMatcher().name("write"))
        } }
        assertEquals(listOf("read"), result.map { it.name })
        assertTrue(dex.findMethod { matcher { name = "write"; paramTypes("int") } }.isEmpty())
        assertEquals(1, dex.findMethod { matcher { name = "write"; paramTypes(null as Any?) } }.size)
    }
    @Test fun readsGenericAnnotationAndStructuralInheritance() = query { dex ->
        val cls = dex.getClassData("fixture.ParserFixture")!!
        assertEquals("java.lang.Object", cls.superClass!!.name)
        assertEquals(listOf("java.util.function.Supplier"), cls.interfaces.map { it.name })
        val sig = cls.annotations.single { it.type == "Ldalvik/annotation/Signature;" }.elements["value"] as List<*>
        assertTrue(sig.joinToString("").contains("Ljava/util/function/Supplier<Ljava/lang/String;>;"))
        assertEquals(listOf(cls), dex.findClass { matcher { addAnnotation {
            type("dalvik.annotation.Signature")
            addElement { name = "value"; arrayValue { add { stringValue(sig.first() as String) } } }
        } } })
    }

    @Test fun flagsContainRequestedBitsUnlessExactMatchIsExplicit() = query { dex ->
        val static = java.lang.reflect.Modifier.STATIC
        assertEquals(listOf("ORPHAN"), dex.findField { matcher { modifiers = static } }.map { it.name })
        assertTrue(dex.findField { matcher {
            modifiers(dev.ujhhgtg.wekit.wuyudex.query.matchers.base.AccessFlagsMatcher(static, MatchType.Equals))
        } }.isEmpty())
    }

    @Test fun scriptBuildersUseTheSameStructuralAndLiteralRules() = query { dex ->
        val calls = dev.ujhhgtg.wekit.wuyudex.query.matchers.MethodsMatcher().add(MethodMatcher().name("read"))
        val rule = MethodMatcher().addUsingString("literal-argument").invokeMethods(calls)
        assertEquals(listOf("call"), dex.findMethod { matcher(rule) }.map { it.name })
        val exact = MethodMatcher().addUsingString(dev.ujhhgtg.wekit.wuyudex.query.matchers.TextRule(
            "literal", dev.ujhhgtg.wekit.wuyudex.query.enums.StringMatchType.Equals,
        ))
        assertTrue(dex.findMethod { matcher(exact) }.isEmpty())
    }
    @Test fun rejectsDamagedAndUnsupportedDex() {
        val data = ZipFile(fixture()).use { zip -> zip.getInputStream(zip.getEntry("classes.dex")).use { it.readBytes() } }
        val corrupt = data.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }
        assertThrows(IllegalArgumentException::class.java) { DexReader(corrupt, "corrupt") }
        val unsupported = data.copyOf().apply { this[6] = '1'.code.toByte() }
        assertThrows(IllegalArgumentException::class.java) { DexReader(unsupported, "unsupported") }
        assertThrows(IllegalArgumentException::class.java) { DexReader(data.copyOf(70), "truncated") }
    }
    @Test fun readsDex041AndSplitsMultiDexContainers() {
        val single = dex041Container(1)
        WuyuDexBridge.create(arrayOf(single)).use { dex ->
            assertEquals(1, dex.getDexNum())
            assertTrue(dex.findClass {}.isEmpty())
            assertTrue(dex.findMethod { matcher { name = "missing" } }.isEmpty())
        }
        val container = dex041Container(3)
        WuyuDexBridge.create(arrayOf(container)).use { dex ->
            assertEquals(3, dex.getDexNum())
            assertTrue(dex.findMethod { matcher { name = "missing" } }.isEmpty())
        }
        val temp = File.createTempFile("wuyu-041-", ".dex").apply {
            writeBytes(container)
            deleteOnExit()
        }
        try {
            WuyuDexBridge.create(listOf(temp.path)).use { dex ->
                assertEquals(3, dex.getDexNum())
            }
        } finally {
            temp.delete()
        }
        val badHeader = single.copyOf().also { it[0x70] = (it[0x70].toInt() - 1).toByte() }
        assertThrows(IllegalArgumentException::class.java) {
            WuyuDexBridge.create(arrayOf(badHeader)).use { }
        }
    }

    private fun dex041Container(count: Int): ByteArray {
        val size = count * 120
        val bytes = ByteArray(size)
        for (index in 0 until count) {
            val start = index * 120
            val header = ByteArray(120)
            "dex\n041\u0000".toByteArray(Charsets.US_ASCII).copyInto(header, 0)
            fun put32(offset: Int, value: Int) {
                header[offset] = value.toByte()
                header[offset + 1] = (value ushr 8).toByte()
                header[offset + 2] = (value ushr 16).toByte()
                header[offset + 3] = (value ushr 24).toByte()
            }
            put32(32, 120)
            put32(36, 120)
            put32(40, 0x12345678)
            put32(0x70, size)
            put32(0x74, start)
            val sha = MessageDigest.getInstance("SHA-1").digest(header.copyOfRange(32, 120))
            sha.copyInto(header, 12)
            val adler = Adler32().apply { update(header, 12, 120 - 12) }
            put32(8, adler.value.toInt())
            header.copyInto(bytes, start)
        }
        return bytes
    }
    @Test fun closedEngineCannotReturnStaleResults() {
        val dex = WuyuDexBridge.create(fixture().path)
        dex.close()
        assertThrows(IllegalStateException::class.java) { dex.findClass {} }
    }

    @Test fun followsCrossDexReferencesUsingDefiningDexIndices() {
        val caller = File(requireNotNull(javaClass.getResource("/wuyudex/caller.dex")).toURI())
        WuyuDexBridge.create(listOf(caller.path, fixture().path)).use { dex ->
            assertEquals(2, dex.getDexNum())
            val entry = dex.getClassData("fixture.CrossDexCaller")!!.methods.single { it.name == "invoke" }
            val call = entry.invokes.single { it.name == "call" }
            assertEquals(setOf("write", "read"), call.invokes.map { it.name }.toSet())
            assertEquals(listOf("literal-argument"), call.usingStrings)
            val read = call.invokes.single { it.name == "read" }
            assertEquals(listOf("Lfixture/ParserFixture;->first:Ljava/lang/String;"), read.usingFields.map { it.field.descriptor })
            assertEquals(listOf(entry.descriptor), call.callers.map { it.descriptor })
            val field = dex.getFieldData("Lfixture/ParserFixture;->second:Ljava/lang/String;")!!
            assertEquals(setOf("fixture.ParserFixture", "fixture.CrossDexCaller"), field.writers.map { it.declaredClassName }.toSet())
        }
    }

    @Test fun duplicateClassesUseFirstDefinitionForAllMethodAndStringQueries() {
        for ((winner, hidden) in listOf("first" to "second", "second" to "first")) {
            WuyuDexBridge.create(listOf(fixture("priority-$winner.dex").path, fixture("priority-$hidden.dex").path)).use { dex ->
                assertEquals(listOf("$winner-target"), dex.findMethod { matcher { name = "target" } }.single().usingStrings)
                assertEquals(listOf("target"), dex.findMethod { matcher { usingEqStrings("$winner-target") } }.map { it.name })
                assertTrue(dex.findMethod { matcher { usingEqStrings("$hidden-target") } }.isEmpty())
                assertTrue(dex.findMethod { matcher { name = "${hidden}OnlyMethod" } }.isEmpty())
                assertEquals(listOf("fixture.ShadowOwner"), dex.findClass {
                    matcher { usingEqStrings("$winner-target") }
                }.map { it.name })
                assertTrue(dex.findClass { matcher { usingEqStrings("$hidden-target") } }.isEmpty())
                assertNull(dex.getMethodData("Lfixture/ShadowOwner;->${hidden}OnlyMethod()Ljava/lang/String;"))
                assertNull(dex.getFieldData("Lfixture/ShadowOwner;->${hidden}Only:Ljava/lang/String;"))
                assertTrue(dex.findField { matcher { name = "${hidden}Only" } }.isEmpty())
            }
        }
    }

    @Test fun referencesInsideLaterDexUseEffectiveDefinitionsAndDoNotResurrectMissingMembers() {
        for ((winner, hidden) in listOf("first" to "second", "second" to "first")) {
            WuyuDexBridge.create(listOf(fixture("priority-$winner.dex").path, fixture("priority-$hidden.dex").path)).use { dex ->
                val caller = dex.getClassData("fixture.ShadowUseInSecond")!!
                val target = caller.methods.single { it.name == "callTarget" }.invokes.single { it.name == "target" }
                assertEquals(listOf("$winner-target"), target.usingStrings)
                assertEquals(winner == "first", java.lang.reflect.Modifier.isFinal(target.modifiers))
                val field = caller.methods.single { it.name == "read" }.usingFields.single().field
                assertEquals(winner == "second", java.lang.reflect.Modifier.isVolatile(field.modifiers))
                if (winner == "first") {
                    val missing = caller.methods.single { it.name == "callMissing" }.invokes.single { it.name == "secondOnlyMethod" }
                    assertTrue(missing.usingStrings.isEmpty())
                    assertTrue(missing.invokes.isEmpty())
                    assertEquals(0, missing.modifiers)
                    val missingField = caller.methods.single { it.name == "readMissing" }.usingFields.single().field
                    assertEquals(0, missingField.modifiers)
                }
            }
        }
    }

    @Test fun relationsIgnoreShadowedBodiesButKeepReferencesFromOtherClassesInThatDex() {
        for ((winner, hidden) in listOf("first" to "second", "second" to "first")) {
            WuyuDexBridge.create(listOf(fixture("priority-$winner.dex").path, fixture("priority-$hidden.dex").path)).use { dex ->
                val target = dex.getMethodData("Lfixture/ShadowOwner;->target()Ljava/lang/String;")!!
                assertEquals(setOf("same", "${winner}Caller", "callTarget"), target.callers.map { it.name }.toSet())
                val field = dex.getFieldData("Lfixture/ShadowOwner;->shared:Ljava/lang/String;")!!
                assertEquals(setOf("${winner}Read", "read"), field.readers.map { it.name }.toSet())
                assertEquals(setOf("same", "${winner}Write", "write"), field.writers.map { it.name }.toSet())
                assertTrue(target.callers.filter { it.name == "same" }.single().usingStrings.contains("$winner-write"))
            }
        }
    }

    private fun referencedUtilities(dex: WuyuDexBridge, consumerMethod: String) = dex.findClass {
        val consumer = dex.findMethod { matcher {
            declaredClass("fixture.ActiveConsumer")
            name = consumerMethod
            paramTypes("long")
            returnType("void")
        } }.single()
        searchInClass(consumer.invokes
            .filter { it.paramTypeNames == listOf("long") && it.returnTypeName == "java.lang.String" }
            .map { it.declaredClass }.distinct())
        matcher { usingEqStrings("utility-log", "asset-name") }
    }

    @Test fun currentConsumerReferencesSelectRenamedUtilityWithoutSuppressingBaseMatches() {
        for ((first, second, expected) in listOf(
            Triple("patch", "base", "fixture.CurrentUtil"),
            Triple("base", "patch", "fixture.OldUtil"),
        )) {
            WuyuDexBridge.create(listOf(fixture("consumer-$first.dex").path, fixture("consumer-$second.dex").path)).use { dex ->
                assertEquals(listOf(expected), referencedUtilities(dex, "setSequence").map { it.name })
                assertEquals(setOf("fixture.CurrentUtil", "fixture.CurrentTwin", "fixture.OldUtil"),
                    dex.findClass { matcher { usingEqStrings("utility-log", "asset-name") } }.map { it.name }.toSet())
                assertEquals(listOf("fixture.OldUtil"), dex.findMethod {
                    matcher { usingEqStrings("still-legitimate-base-query") }
                }.map { it.declaredClassName })
                assertEquals(listOf("fixture.OtherBaseConsumer"),
                    dex.getMethodData("Lfixture/OldUtil;->name()Ljava/lang/String;")!!.callers.map { it.declaredClassName })
            }
        }
    }

    @Test fun consumerScopePreservesTrueAmbiguityAndDoesNotFallBackWhenReferenceIsMissing() {
        WuyuDexBridge.create(listOf(fixture("consumer-patch.dex").path, fixture("consumer-base.dex").path)).use { dex ->
            assertEquals(setOf("fixture.CurrentUtil", "fixture.CurrentTwin"),
                referencedUtilities(dex, "ambiguous").map { it.name }.toSet())
            assertTrue(referencedUtilities(dex, "noUtility").isEmpty())
        }
    }
}
