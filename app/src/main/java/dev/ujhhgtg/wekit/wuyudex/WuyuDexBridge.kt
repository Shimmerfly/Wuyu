package dev.ujhhgtg.wekit.wuyudex

import dev.ujhhgtg.wekit.wuyudex.query.*
import dev.ujhhgtg.wekit.wuyudex.query.matchers.TextRule
import dev.ujhhgtg.wekit.wuyudex.query.enums.StringMatchType
import dev.ujhhgtg.wekit.wuyudex.result.*
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.util.zip.ZipFile

/** Runtime and desktop use this same reader/query engine. No native library or host class loading. */
class WuyuDexBridge private constructor(private var readers: List<DexReader>, private val temporaryFiles: List<File> = emptyList()) : Closeable {
    private val definitions = LinkedHashMap<String, ClassData>()
    @Volatile var isValid = true
        private set
    init {
        readers.forEach { r ->
            for (i in 0 until r.classCount) {
                val descriptor = r.types[r.i32(r.classStart + i * 32)]
                // Split APKs may repeat shared definitions; loader order determines precedence.
                if (descriptor !in definitions) definitions[descriptor] = ClassData(this, r, i, descriptor)
            }
        }
    }
    fun getDexNum(): Int { check(isValid); return readers.size }
    fun getClassData(name: String): ClassData? { check(isValid); return definitions[DexNames.descriptor(name)] }
    fun classReference(descriptor: String): ClassData = getClassData(descriptor) ?: ClassData(this, null, -1, DexNames.descriptor(descriptor))
    fun getMethodData(descriptor: String): MethodData? = getClassData(descriptor.substringBefore("->"))?.methods?.firstOrNull { it.descriptor == descriptor }
    fun getFieldData(descriptor: String): FieldData? = getClassData(descriptor.substringBefore("->"))?.fields?.firstOrNull { it.descriptor == descriptor }

    /** A later DEX may reference a class, but its duplicate definition is never loaded. */
    fun isDefiningReader(reader: DexReader, ownerDescriptor: String): Boolean {
        check(isValid)
        return definitions[ownerDescriptor]?.reader === reader
    }

    private fun candidates(r: DexReader, rules: List<TextRule>): IntArray? {
        if (rules.isEmpty()) return null
        // Use the smallest literal-reference posting list, then evaluate every predicate normally.
        return rules.map { rule ->
            val matching = if (rule.mode == StringMatchType.Equals && !rule.ignoreCase)
                listOfNotNull(r.strings.binarySearch(rule.text).takeIf { it >= 0 })
                else r.strings.indices.filter { rule.matches(r.strings[it]) }
            matching.flatMap { r.stringUsers[it]?.toList().orEmpty() }
                .filter { isDefiningReader(r, r.methodOwner(it)) }.distinct().toIntArray()
        }.minBy { it.size }
    }
    fun findClass(block: FindClass.() -> Unit): List<ClassData> {
        check(isValid)
        val query = FindClass().apply(block)
        val matcher = query.matcher
        val source = query.classes ?: if (matcher?.className != null) listOfNotNull(getClassData(matcher.className!!)) else {
            if (!matcher?.anchorStrings.isNullOrEmpty()) readers.flatMap { r ->
                candidates(r, matcher!!.anchorStrings)!!.asSequence().mapNotNull { getClassData(r.methodOwner(it)) }.distinct().toList()
            }.distinct() else definitions.values.toList()
        }
        return source.filter { query.accepts(it.name) && (matcher?.matches(it) != false) }
    }
    fun findMethod(block: FindMethod.() -> Unit): List<MethodData> {
        check(isValid)
        val query = FindMethod().apply(block)
        val matcher = query.matcher
        val owners = query.classes ?: matcher?.declaredClass?.let { listOfNotNull(getClassData(it)) }
            ?: matcher?.ownerRule?.let { rule -> findClass { matcher(rule) } }
        if (owners != null) return owners.asSequence().filter { query.accepts(it.name) }.flatMap { it.methods.asSequence() }
            .filter { matcher?.matches(it) != false }.toList()
        val result = ArrayList<MethodData>()
        readers.forEach { r ->
            val ids = candidates(r, matcher?.strings.orEmpty())
            fun inspect(id: Int) {
                if (r.methodAccess[id] < 0 || !isDefiningReader(r, r.methodOwner(id)) ||
                    !query.accepts(DexNames.name(r.methodOwner(id)))) return
                val item = MethodData(this, r, id)
                if (matcher?.matches(item) != false) result.add(item)
            }
            if (ids == null) for (id in 0 until r.methodCount) inspect(id) else ids.forEach(::inspect)
        }
        return result.distinctBy { it.descriptor }
    }
    fun findField(block: FindField.() -> Unit): List<FieldData> {
        check(isValid)
        val query = FindField().apply(block)
        val matcher = query.matcher
        val owners = query.classes ?: matcher?.declaredClass?.let { listOfNotNull(getClassData(it)) } ?: definitions.values.toList()
        return owners.asSequence().filter { query.accepts(it.name) }.flatMap { it.fields.asSequence() }
            .filter { matcher?.matches(it) != false }.toList()
    }
    fun callers(descriptor: String): List<MethodData> = users(descriptor, null)
    fun fieldUsers(descriptor: String, writes: Boolean): List<MethodData> = users(descriptor, writes)
    private fun users(descriptor: String, writes: Boolean?): List<MethodData> {
        check(isValid)
        val owner = descriptor.substringBefore("->")
        return readers.flatMap { r ->
            val id = r.memberIds(owner, writes == null).firstOrNull {
                (if (writes == null) r.methodDescriptor(it) else r.fieldDescriptor(it)) == descriptor
            } ?: return@flatMap emptyList()
            val ids = when (writes) { null -> r.relations.calls[id]; true -> r.relations.writes[id]; false -> r.relations.reads[id] }
            ids.filter { isDefiningReader(r, r.methodOwner(it)) }.map { MethodData(this, r, it) }
        }.distinctBy { it.descriptor }
    }
    override fun close() {
        isValid = false
        definitions.clear()
        readers.forEach { it.close() }
        readers = emptyList()
        temporaryFiles.forEach { if (it.exists()) it.delete() }
    }
    companion object {
        const val ENGINE_VERSION = "wuyu-dex-4"
        const val DISPLAY_NAME = "Wuyu自研解析"
        fun create(dexFiles: Array<ByteArray>): WuyuDexBridge {
            require(dexFiles.isNotEmpty())
            return WuyuDexBridge(dexFiles.mapIndexed { index, bytes -> DexReader(bytes.copyOf(), "memory:$index") })
        }
        fun create(path: String): WuyuDexBridge = create(listOf(path))
        fun create(paths: List<String>): WuyuDexBridge = create(paths, File(System.getProperty("java.io.tmpdir")))
        fun create(paths: List<String>, scratchDirectory: File): WuyuDexBridge {
            require(paths.isNotEmpty()) { "No host APK paths" }
            check(scratchDirectory.isDirectory || scratchDirectory.mkdirs()) { "Cannot create parser scratch directory" }
            val readers = ArrayList<DexReader>()
            val temporaryFiles = ArrayList<File>()
            fun map(file: File, origin: String): DexReader = RandomAccessFile(file, "r").use { input ->
                require(input.length() in 112..256L * 1024 * 1024) { "Invalid DEX size: $origin" }
                DexReader(input.channel.map(FileChannel.MapMode.READ_ONLY, 0, input.length()), origin)
            }
            try {
                paths.map { File(it).canonicalPath }.distinct().forEach { path ->
                    if (path.endsWith(".dex", true)) readers.add(map(File(path), path))
                    else ZipFile(path).use { zip ->
                        val names = zip.entries().asSequence().map { it.name }
                            .filter { Regex("classes(?:[2-9]|[1-9][0-9]+)?\\.dex").matches(it) }
                            .sortedBy { it.removePrefix("classes").removeSuffix(".dex").toIntOrNull() ?: 1 }.toList()
                        for (name in names) {
                            val entry = zip.getEntry(name)
                            require(entry.size in 112..256L * 1024 * 1024) { "Invalid DEX size: $path!$name" }
                            val file = File.createTempFile("wuyu-parser-", ".dex", scratchDirectory)
                            temporaryFiles.add(file)
                            // Stream into a mapped backing file; never duplicate an entire DEX in Java heap.
                            zip.getInputStream(entry).use { input -> file.outputStream().use { output ->
                                val chunk = ByteArray(32 * 1024)
                                var written = 0L
                                while (true) {
                                    val count = input.read(chunk)
                                    if (count < 0) break
                                    written += count
                                    require(written <= entry.size) { "DEX exceeds declared ZIP size" }
                                    output.write(chunk, 0, count)
                                }
                                require(written == entry.size) { "Truncated DEX entry" }
                            } }
                            readers.add(map(file, "$path!$name"))
                            // Android/Linux can unlink a mapped file immediately. Windows retries on close.
                            if (!file.delete()) file.deleteOnExit()
                        }
                    }
                }
                require(readers.isNotEmpty()) { "No standard DEX files in host APKs" }
                return WuyuDexBridge(readers, temporaryFiles)
            } catch (error: Throwable) {
                readers.forEach { it.close() }
                temporaryFiles.forEach { it.delete() }
                throw error
            }
        }
    }
}
