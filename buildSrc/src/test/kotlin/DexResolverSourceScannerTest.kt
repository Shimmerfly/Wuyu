import kotlin.test.Test
import kotlin.test.assertEquals

class DexResolverSourceScannerTest {
    @Test
    fun qualifiesLegacyPlaceholdersOnlyFromActualResolverDeclarations() {
        val source = scanDexResolverSource("Sample.kt", """
            object Sample : IResolveDex {
                private val optional by dexMethod(allowFailure = true) { matcher { name = "m" } }
                private val probe by dexClass()
                private val alternative by dexConstructor()
                private val required by dexField()
                private val runtimeOnly by dexMethod()
                private val namedArgumentText by dexMethod(reason = "allowFailure = true") { matcher { name = "n" } }
                override fun resolveDex(dexKit: DexKitBridge) {
                    /* The physical line range must survive
                       multiline comments that disappear from
                       the scanned block text. */
                    probe.find(dexKit, allowFailure = true) { matcher { name = "P" } }
                    alternative.setPlaceholderDescriptor(expectedFailure = true, reason = "other path")
                    required.setPlaceholderDescriptor(false, "not an expected absence")
                    val fake = "required.setPlaceholderDescriptor(true)"
                    // required.find(dexKit, allowFailure = true)
                    unknown.setPlaceholderDescriptor(true)
                }
                fun onEnable() { runtimeOnly.setPlaceholderDescriptor(true) }
            }
            object Other { val unrelated by dexClass(allowFailure = true) { matcher { name = "x" } } }
        """.trimIndent())!!
        assertEquals(setOf("optional", "probe", "alternative"), source.expectedPlaceholderKeys)
    }

    @Test
    fun constructorParameterAndGenericConstraintsAreNotImplementedInterfaces() {
        listOf(
            "data class Selection(val roots: List<IResolveDex>, val count: Int) { fun hasRoots() = roots.isNotEmpty() }",
            "class Holder<T : IResolveDex> { val value = 1 }",
            "class Holder<T> where T : IResolveDex { val value = 1 }",
            "class Holder<T> : Base() where T : IResolveDex { val value = 1 }",
            "class Holder : Base<IResolveDex>() { val value = 1 }",
            "class Holder : Base(factory<IResolveDex>()) { val value = 1 }",
        ).forEach { declaration ->
            assertEquals(null, scanDexResolverSource("Holder.kt", declaration), declaration)
        }
    }

    @Test
    fun skipsSelectionAndFindsRealMultipleInheritanceResolver() {
        val source = scanDexResolverSource("Real.kt", """
            package sample
            data class Selection(val roots: List<IResolveDex>) { fun size() = roots.size }
            class Real<T : Any>(val selection: Selection, val callback: () -> Unit = {}) :
                Base<List<T>>(), Runnable, sample.api.IResolveDex where T : Comparable<T> {
                override val technicalId = "real resolver"
                private val method by dexMethod { matcher { name = "real" } }
            }
        """.trimIndent())!!
        assertEquals("sample.Real", source.qualifiedClassName)
        assertEquals("real resolver", source.technicalId)
        assertEquals(listOf(ResolveBlockKind.INLINE_METHOD), source.blocks.map { it.kind })
    }

    @Test
    fun extractsCustomAndAllInlineDelegateKinds() {
        val source = scanDexResolverSource(
            "Sample.kt",
            """
                package sample
                object Sample : IResolveDex {
                    private val field by dexField { matcher { name = "f" } }
                    private val method by dexMethod(allowFailure = true) {
                        matcher { declaredClass(classOwner.clazz) }
                    }
                    override fun resolveDex(dexKit: DexKitBridge) {
                        method.find(dexKit) { matcher { name = "m" } }
                    }
                }
            """.trimIndent(),
        )!!

        assertEquals(
            listOf(ResolveBlockKind.INLINE_FIELD, ResolveBlockKind.INLINE_METHOD, ResolveBlockKind.CUSTOM),
            source.blocks.map { it.kind },
        )
    }

    @Test
    fun flagsHostReflectionOnlyInsideResolutionBlocks() {
        val source = scanDexResolverSource("Sample.kt", sampleSource)!!

        assertEquals(
            listOf("classOwner.clazz", "HostInfo.versionCode"),
            findDesktopIncompatibleAccesses(source).map { it.expression },
        )
    }

    @Test
    fun retainsOriginalLineNumbersAfterCommentsAreStripped() {
        val source = scanDexResolverSource(
            "Sample.kt",
            """
                /*
                 * A multiline comment removed by the scanner.
                 */

                object Sample : IResolveDex {
                    private val method by dexMethod { matcher { name = "m" } }
                }
            """.trimIndent(),
        )!!

        assertEquals(6, source.blocks.single().startLine)
    }

    @Test
    fun extractsBlocksOnlyFromTheIResolveDexDeclaration() {
        val source = scanDexResolverSource(
            "Sample.kt",
            """
                object Helper {
                    private val ignored by dexMethod {
                        matcher { declaredClass(classHelper.clazz) }
                    }

                    override fun resolveDex(dexKit: DexKitBridge) {
                        error("not a resolver")
                    }
                }

                object Sample : IResolveDex {
                    private val included by dexClass { matcher { name = "sample" } }
                }
            """.trimIndent(),
        )!!

        assertEquals(listOf(ResolveBlockKind.INLINE_CLASS), source.blocks.map { it.kind })
        assertEquals(emptyList(), findDesktopIncompatibleAccesses(source))
    }

    @Test
    fun extractsClassAndConstructorInlineDelegateKinds() {
        val source = scanDexResolverSource(
            "Sample.kt",
            """
                object Sample : IResolveDex {
                    private val clazz by dexClass { matcher { name = "C" } }
                    private val ctor by dexConstructor { matcher { declaredClass(clazz.clazz) } }
                }
            """.trimIndent(),
        )!!

        assertEquals(
            listOf(ResolveBlockKind.INLINE_CLASS, ResolveBlockKind.INLINE_CONSTRUCTOR),
            source.blocks.map { it.kind },
        )
    }

    @Test
    fun ignoresForbiddenAccessTextInsideStrings() {
        val source = scanDexResolverSource(
            "Sample.kt",
            """
                object Sample : IResolveDex {
                    private val method by dexMethod {
                        matcher { usingStrings("classOwner.clazz HostInfo.versionCode") }
                    }
                }
            """.trimIndent(),
        )!!

        assertEquals(emptyList(), findDesktopIncompatibleAccesses(source))
    }

    @Test
    fun reportsViolationLineAfterMultilineComment() {
        val source = scanDexResolverSource(
            "Sample.kt",
            """
                object Sample : IResolveDex {
                    private val method by dexMethod {
                        /*
                         * This comment must not shift diagnostics.
                         */
                        matcher { declaredClass(classOwner.clazz) }
                    }
                }
            """.trimIndent(),
        )!!

        assertEquals(6, findDesktopIncompatibleAccesses(source).single().line)
        val block = source.blocks.single()
        assertEquals(6, source.sourceLinesByBlock[block]!![block.text.indexOf("classOwner.clazz")])
    }

    @Test
    fun extractsTechnicalIdFromResolverDeclaration() {
        val source = scanDexResolverSource(
            "Sample.kt",
            """
                package sample
                object Sample : BaseFeature(), IResolveDex {
                    override val technicalId = "防撤回"
                    private val method by dexMethod { matcher { name = "m" } }
                }
            """.trimIndent(),
        )!!

        assertEquals("防撤回", source.technicalId)
    }

    @Test
    fun technicalIdIsNullOrMissingOrNonLiteral() {
        assertEquals(
            null,
            scanDexResolverSource(
                "Missing.kt",
                """
                    object Sample : IResolveDex {
                        private val method by dexMethod { matcher { name = "m" } }
                    }
                """.trimIndent(),
            )!!.technicalId,
        )
        assertEquals(
            null,
            scanDexResolverSource(
                "NonLiteral.kt",
                """
                    object Sample : IResolveDex {
                        override val technicalId = BuildConfig.ID
                        private val method by dexMethod { matcher { name = "m" } }
                    }
                """.trimIndent(),
            )!!.technicalId,
        )
        assertEquals(
            null,
            scanDexResolverSource(
                "Nested.kt",
                """
                    object Sample : IResolveDex {
                        fun install() {
                            val log = "technicalId = \"spoiled\""
                        }
                        private val method by dexMethod { matcher { name = "m" } }
                    }
                """.trimIndent(),
            )!!.technicalId,
        )
    }

    @Test
    fun unescapesTechnicalIdLiteral() {
        val source = scanDexResolverSource(
            "Sample.kt",
            """
                object Sample : IResolveDex {
                    override val technicalId = "a\"b\\c"
                    private val method by dexMethod { matcher { name = "m" } }
                }
            """.trimIndent(),
        )!!

        assertEquals("""a"b\c""", source.technicalId)
    }

    private companion object {
        val sampleSource =
            """
                package sample
                object Sample : IResolveDex {
                    private val method by dexMethod {
                        matcher { declaredClass(classOwner.clazz) }
                    }

                    override fun resolveDex(dexKit: DexKitBridge) {
                        if (HostInfo.versionCode > 1) {
                            method.find(dexKit) { matcher { name = "m" } }
                        }
                    }

                    fun install() {
                        classOwner.clazz.getDeclaredMethod("outsideResolution")
                    }
                }
            """.trimIndent()
    }
}
