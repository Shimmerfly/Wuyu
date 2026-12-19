package dev.ujhhgtg.wekit.features.items.beautify.theme2

import java.io.File
import java.util.UUID

/** Process-local preview ownership, bounded live leases and startup orphan recovery. */
class Theme2AssetLeases(private val root: File, private val committed: () -> Set<String>) {
    private data class Owner(val references: MutableSet<String>, val created: MutableSet<String> = LinkedHashSet())
    private val owners = LinkedHashMap<String, Owner>()
    // Closed owners remain reserved here until their external writer actually finishes.
    private val inFlight = LinkedHashSet<String>()
    private var initialized = false
    class Lease(val id: String)
    @Synchronized fun initialize() {
        if (initialized) return
        check(root.isDirectory || root.mkdirs())
        val retained = assetNames(committed())
        // Runs once before this process creates any previews; only this repository's assets/staging.
        root.listFiles().orEmpty().forEach { file ->
            if (file.name.startsWith("asset-") && file.name !in retained) file.delete()
            if (file.name.startsWith(".pick-") || file.name.startsWith(".archive-")) file.deleteRecursively()
        }
        initialized = true
    }
    @Synchronized fun open(): Lease {
        initialize(); check(owners.size < 4) { "同时打开的主题2预览过多，请先关闭其他设置页" }
        return Lease(UUID.randomUUID().toString()).also { owners[it.id] = Owner(assetNames(committed()).toMutableSet()) }
    }
    /** Reserve briefly, perform provider/bitmap IO unlocked, then publish or delete after closure. */
    fun <T> create(lease: Lease, write: (File) -> T): Pair<File, T> {
        val file = synchronized(this) {
            val owned = owners[lease.id] ?: error("预览已关闭")
            check(owned.created.size < 8) { "预览图片数量超过限制" }
            check(inFlight.size < 4) { "正在读取的预览图片过多，请稍后重试" }
            File(root, "asset-${UUID.randomUUID()}.png").also {
                owned.created += it.name
                inFlight += it.name
            }
        }
        val result = try { write(file) }
        catch (error: Throwable) {
            synchronized(this) {
                inFlight.remove(file.name)
                owners[lease.id]?.created?.remove(file.name)
                deleteUnretained(listOf(file.name))
            }
            throw error
        }
        return synchronized(this) {
            inFlight.remove(file.name)
            if (owners[lease.id]?.created?.contains(file.name) != true) {
                deleteUnretained(listOf(file.name))
                error("预览已关闭或已替换")
            }
            file to result
        }
    }
    @Synchronized fun retain(lease: Lease, names: Set<String>) {
        val owned = owners[lease.id] ?: error("预览已关闭")
        val retained = assetNames(names)
        val removed = (owned.references + owned.created).filterNot { it in retained }
        owned.references.clear(); owned.references.addAll(retained)
        owned.created.retainAll(retained)
        deleteUnretained(removed)
    }
    @Synchronized fun discard(lease: Lease, names: Set<String>) {
        val owner = owners[lease.id] ?: return
        val removed = owner.created.intersect(assetNames(names))
        owner.created.removeAll(removed)
        deleteUnretained(removed)
    }
    @Synchronized fun close(lease: Lease) {
        val owner = owners.remove(lease.id) ?: return
        deleteUnretained(owner.references + owner.created)
    }
    @Synchronized fun cleanup() {
        initialize()
        deleteUnretained(root.listFiles().orEmpty().filter { it.name.startsWith("asset-") }.map { it.name })
    }
    private fun deleteUnretained(candidates: Collection<String>) {
        val retained = assetNames(committed()) + inFlight + owners.values.flatMap { it.references + it.created }
        assetNames(candidates).filterNot { it in retained }.forEach { name ->
            check(File(root, name).delete() || !File(root, name).exists()) { "预览图片清理失败" }
        }
    }
    /** A blank tab is a valid missing-image sentinel, never a filesystem reference. */
    private fun assetNames(names: Collection<String>): Set<String> = names.filter(String::isNotBlank).toSet().also { assets ->
        assets.forEach { require(Regex("asset-[a-f0-9-]+\\.png").matches(it)) }
    }
}
