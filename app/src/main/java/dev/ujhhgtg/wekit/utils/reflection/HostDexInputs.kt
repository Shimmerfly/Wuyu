package dev.ujhhgtg.wekit.utils.reflection

import dalvik.system.BaseDexClassLoader
import dalvik.system.DexFile
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.wekit.utils.HostInfo
import java.io.File
import java.util.Collections
import java.util.IdentityHashMap

data class HostDexInputPlan(
    val groups: List<List<String>>,
    val policy: String,
    val fingerprint: String,
    val sources: List<String>,
    val skipped: List<String>,
) {
    val paths: List<String> get() = groups.flatten()
}

/** One immutable view of the already-installed host loader, shared by cache and parser. */
object HostDexInputs {
    // Cache a successful immutable plan, not an exception from a transient
    // loader/file-read failure. Kotlin lazy retries initialization after a throw.
    @Volatile private var collected: HostDexInputPlan? = null
    fun current(): HostDexInputPlan = collected ?: synchronized(this) {
        collected ?: collect().also { collected = it }
    }

    /** Explicit repair re-reads the live loader; a failed read never replaces a valid plan.
     * Call on the IO worker, before the batch starts using delegates. */
    @Synchronized fun refresh(): HostDexInputPlan {
        val fresh = collect()
        val previous = collected
        check(previous == null || previous.fingerprint == fresh.fingerprint) {
            "微信运行期间的热补丁或DEX加载顺序已变化，请彻底重启微信后重新解析；本次保留正在使用的缓存，未将旧Hook标记为适配成功。"
        }
        collected = fresh
        return fresh
    }

    private fun collect(): HostDexInputPlan {
        val visited = Collections.newSetFromMap(IdentityHashMap<ClassLoader, Boolean>())
        val seenPaths = linkedSetOf<String>()
        val groups = mutableListOf<List<String>>()
        val sources = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        var unreadableHostDex = false
        fun publish() {
            WuyuDexInputDiagnostics.snapshot = WuyuDexInputSnapshot(
                paths = groups.flatten(), skipped = skipped.toList(), sources = sources.toList(),
            )
        }
        fun isTinker(path: String): Boolean {
            val normalized = path.replace('\\', '/')
            return "/tinker/" in normalized && "/dex/" in normalized &&
                (normalized.endsWith("/tinker_classN.apk") || normalized.endsWith(".dex"))
        }
        fun optionalField(loader: ClassLoader, fieldName: String): Any? =
            loader.reflekt().firstFieldOrNull { name = fieldName; superclass(true) }?.get()
        fun addPaths(raw: List<String?>, owner: String, strict: Boolean) {
            var chunk = mutableListOf<String>()
            var patchChunk: Boolean? = null
            fun flush() {
                if (chunk.isNotEmpty()) {
                    groups += chunk.toList()
                    sources += "$owner: ${if (patchChunk == true) "Tinker DEX" else "DEX"}"
                    chunk = mutableListOf()
                }
            }
            raw.forEach { path ->
                val file = path?.takeIf(String::isNotBlank)?.let(::File)
                if (file == null || !file.isFile || !file.canRead()) {
                    skipped += "$owner: ${path ?: "<memory>"}"
                    if (strict) unreadableHostDex = true
                } else {
                    val canonical = file.canonicalPath
                    if (seenPaths.add(canonical)) {
                        val patch = isTinker(canonical)
                        if (patchChunk != null && patchChunk != patch) flush()
                        patchChunk = patch
                        chunk += canonical
                    }
                }
            }
            flush()
            publish()
        }
        val hostLoader = ClassLoaders.HOST
        check(HostInfo.application.baseContext.classLoader === hostLoader) {
            "微信的类加载器已更换，请彻底重启微信后重新解析；未使用旧加载器安装新 Hook。"
        }
        fun own(loader: BaseDexClassLoader) {
            val pathList = loader.reflekt().getField("pathList", true)!!
            val elements = pathList.reflekt().getField("dexElements") as Array<*>
            val paths = elements.mapNotNull { element ->
                val dex = element!!.reflekt().getField("dexFile") as DexFile?
                // A resource-only element legitimately has no DEX. An in-memory DexFile does.
                dex?.let { listOf(it.name) }
            }.flatten()
            addPaths(paths, loader.javaClass.name, loader === hostLoader)
        }
        fun walk(loader: ClassLoader?) {
            if (loader == null || !visited.add(loader)) return
            val names = generateSequence(loader.javaClass as Class<*>?) { it.superclass }.map { it.name }.toSet()
            val tinker = "com.tencent.tinker.loader.TinkerClassLoader" in names
            val delegateLast = "dalvik.system.DelegateLastClassLoader" in names
            // TinkerClassLoader overrides findClass, but inherits parent-first loadClass.
            val childFirst = delegateLast
            if (!childFirst) walk(loader.parent)
            if (loader is BaseDexClassLoader) {
                (optionalField(loader, "sharedLibraryLoaders") as Array<*>?)?.forEach { walk(it as ClassLoader) }
                own(loader)
                (optionalField(loader, "sharedLibraryLoadersAfter") as Array<*>?)?.forEach { walk(it as ClassLoader) }
            }
            if (tinker) {
                val origin = loader.reflekt().getField("mOriginAppClassLoader", true) as ClassLoader
                walk(origin)
            } else if (childFirst) walk(loader.parent)
        }
        walk(hostLoader)
        // Metadata is a fallback after the loader's real inputs, never an override of them.
        val info = HostInfo.appInfo
        addPaths(listOf(info.sourceDir) + info.splitSourceDirs.orEmpty(), "ApplicationInfo fallback", false)
        check(!unreadableHostDex) {
            "当前宿主包含不可读取或仅在内存中的 DEX；不能使用旧基础包替代。请复制诊断。"
        }
        check(groups.isNotEmpty()) { "Wuyu自研解析未找到可读取的宿主 DEX" }
        // Different names can coexist even across a patch. Keep them visible to structural
        // matchers instead of selecting an arbitrary newer candidate. Only same-name classes
        // obey first-definition lookup order.
        val selectedGroups = listOf(groups.flatten())
        val policy = "host-class-lookup-order-v2"
        val fingerprint = DexInputFingerprint.calculate(selectedGroups, policy)
        return HostDexInputPlan(selectedGroups, policy, fingerprint, sources.toList(), skipped.toList()).also {
            WuyuDexInputDiagnostics.snapshot = WuyuDexInputSnapshot(
                paths = it.paths, skipped = it.skipped, sources = it.sources,
                policy = it.policy, fingerprint = it.fingerprint,
            )
        }
    }
}
