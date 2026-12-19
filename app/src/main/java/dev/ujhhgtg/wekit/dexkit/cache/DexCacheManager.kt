package dev.ujhhgtg.wekit.dexkit.cache

import dev.ujhhgtg.wekit.data.WeKitDatabase
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.DexClassDelegate
import dev.ujhhgtg.wekit.dexkit.dsl.DexFieldDelegate
import dev.ujhhgtg.wekit.dexkit.dsl.DexMethodDelegate
import dev.ujhhgtg.wekit.dexkit.dsl.DexConstructorDelegate
import dev.ujhhgtg.wekit.dexkit.resolution.DexResolutionStatus
import java.util.concurrent.ConcurrentHashMap
import dev.ujhhgtg.wekit.features.core.BaseFeature
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.unreachable

/** Host-versioned Dex descriptors stored inside the shared Room database. */
object DexCacheManager {
    private const val TAG = "DexCacheManager"
    private lateinit var hostVersion: String
    private val verifiedExpected = ConcurrentHashMap<String, Map<String, String>>()

    fun init(currentVer: String) {
        hostVersion = currentVer
        verifiedExpected.clear()
        WeLogger.i(TAG, "using Room Dex cache version: $currentVer")
    }

    fun isItemCacheValid(item: IResolveDex): Boolean {
        if (item !is BaseFeature) unreachable()
        val record = read(item.technicalId) ?: return false
        val currentHash = runCatching { methodHash(item) }.getOrElse {
            WeLogger.w(TAG, "host DEX inputs unavailable; cache cannot be reused", it)
            return false
        }
        if (record.methodHash != currentHash) return false
        val missing = item.dexDelegates.filter { record.descriptors[it.key].isNullOrEmpty() }
        if (missing.isNotEmpty()) {
            WeLogger.d(TAG, "cache incomplete for ${item.technicalPath}: ${missing.map { it.key }}")
            return false
        }
        if (runCatching { DexCacheMetadata.expected(record.descriptors, item.dexDelegates.map { it.key }.toSet()) }.isFailure) {
            WeLogger.w(TAG, "cache has unclassified placeholders for ${item.technicalPath}; resolving once")
            return false
        }
        return true
    }

    fun saveItemCache(item: IResolveDex) {
        if (item !is BaseFeature) error("item is not BaseFeature")
        val descriptors = descriptorsForSave(item)
        val db = database()
        db.beginTransaction()
        try {
            db.execSQL("DELETE FROM dex_cache_descriptors WHERE hostVersion = ? AND technicalId = ?", arrayOf<Any?>(hostVersion, item.technicalId))
            db.execSQL("INSERT OR REPLACE INTO dex_cache_entries(hostVersion, technicalId, methodHash, timestamp) VALUES (?, ?, ?, ?)", arrayOf<Any?>(hostVersion, item.technicalId, methodHash(item), System.currentTimeMillis()))
            descriptors.forEach { (key, value) ->
                db.execSQL("INSERT OR REPLACE INTO dex_cache_descriptors(hostVersion, technicalId, descriptorKey, descriptorValue) VALUES (?, ?, ?, ?)", arrayOf<Any?>(hostVersion, item.technicalId, key, value))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun loadItemCache(item: IResolveDex): Map<String, Any>? {
        if (item !is BaseFeature) error("item is not BaseFeature")
        val record = read(item.technicalId) ?: return null
        // Another process can replace the record after the initial out-of-date check.
        // Validate the hash of the same snapshot from which we load descriptors.
        if (record.methodHash != methodHash(item)) return null
        return record.descriptors.mapValues { it.value as Any }
    }

    /** Detached probes validate actual host members without resetting a live delegate. */
    fun validateDescriptors(item: IResolveDex, cache: Map<String, *>, rememberExpected: Boolean = false) {
        val expected = DexCacheMetadata.expected(cache, item.dexDelegates.map { it.key }.toSet())
        item.dexDelegates.forEach { delegate ->
            val descriptor = cache.getValue(delegate.key) as String
            val probe = when (delegate) {
                is DexClassDelegate -> DexClassDelegate(delegate.key)
                is DexFieldDelegate -> DexFieldDelegate(delegate.key)
                is DexMethodDelegate -> DexMethodDelegate(delegate.key)
                is DexConstructorDelegate -> DexConstructorDelegate(delegate.key)
            }
            probe.owner = delegate.owner
            probe.loadDescriptor(descriptor)
            if (probe.isPlaceholder) {
                require(expected[delegate.key] == descriptor) { "Unclassified Dex placeholder: ${delegate.key}" }
            } else {
                require(delegate.key !in expected) { "Expected-failure marker on a callable member" }
                try {
                    when (probe) {
                        is DexClassDelegate -> probe.clazz
                        is DexFieldDelegate -> probe.field
                        is DexMethodDelegate -> probe.method
                        is DexConstructorDelegate -> probe.constructor
                    }
                } catch (error: Exception) {
                    throw IllegalStateException(
                        "Host member validation failed: ${(item as BaseFeature).technicalPath}/${delegate.key} = $descriptor",
                        error,
                    )
                } catch (error: LinkageError) {
                    throw IllegalStateException(
                        "Host member linkage failed: ${(item as BaseFeature).technicalPath}/${delegate.key} = $descriptor",
                        error,
                    )
                }
            }
        }
        if (rememberExpected) verifiedExpected[(item as BaseFeature).technicalId] = expected
    }

    /** Only local EXPECTED_FAILURE or a previously validated startup cache may authorize a sentinel. */
    fun descriptorsForSave(item: IResolveDex): Map<String, String> {
        val descriptors = item.collectDescriptors()
        val inherited = verifiedExpected[(item as BaseFeature).technicalId].orEmpty()
        val expected = item.dexDelegates.filter { delegate ->
            delegate.isPlaceholder && (
                delegate.diagnostic.status == DexResolutionStatus.EXPECTED_FAILURE ||
                    (delegate.diagnostic.status == DexResolutionStatus.SUCCESS && inherited[delegate.key] == descriptors[delegate.key])
                )
        }.map { it.key }.toSet()
        return DexCacheMetadata.attach(descriptors, expected)
    }

    fun deleteCache(technicalId: String) {
        val db = database()
        db.beginTransaction()
        try {
            // The descriptor table intentionally has no FK so imported databases can preserve
            // file-backed metadata. Delete both halves together to avoid orphan descriptors.
            db.execSQL("DELETE FROM dex_cache_descriptors WHERE hostVersion = ? AND technicalId = ?", arrayOf<Any?>(hostVersion, technicalId))
            db.execSQL("DELETE FROM dex_cache_entries WHERE hostVersion = ? AND technicalId = ?", arrayOf<Any?>(hostVersion, technicalId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Clears only the current host-version partition; older versions remain available. */
    fun clearAllCache() {
        val db = database()
        db.beginTransaction()
        try {
            db.execSQL("DELETE FROM dex_cache_descriptors WHERE hostVersion = ?", arrayOf<Any?>(hostVersion))
            db.execSQL("DELETE FROM dex_cache_entries WHERE hostVersion = ?", arrayOf<Any?>(hostVersion))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        WeLogger.i(TAG, "cleared Room Dex cache for $hostVersion")
    }

    fun getOutdatedItems(items: List<IResolveDex>): List<IResolveDex> =
        items.filter { !isItemCacheValid(it) }

    fun importCloudCaches(entries: List<CloudDexCacheEntry>) {
        val db = database()
        db.beginTransaction()
        try {
            entries.forEach { entry ->
                db.execSQL("DELETE FROM dex_cache_descriptors WHERE hostVersion = ? AND technicalId = ?", arrayOf<Any?>(hostVersion, entry.technicalId))
                db.execSQL("INSERT OR REPLACE INTO dex_cache_entries(hostVersion, technicalId, methodHash, timestamp) VALUES (?, ?, ?, ?)", arrayOf<Any?>(hostVersion, entry.technicalId, entry.methodHash, System.currentTimeMillis()))
                entry.descriptors.forEach { (key, value) ->
                    db.execSQL("INSERT OR REPLACE INTO dex_cache_descriptors(hostVersion, technicalId, descriptorKey, descriptorValue) VALUES (?, ?, ?, ?)", arrayOf<Any?>(hostVersion, entry.technicalId, key, value))
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun methodHash(item: IResolveDex): String {
        val hash = GeneratedMethodHashes.HASHES[(item as BaseFeature).technicalId]
        if (hash.isNullOrBlank()) error("failed to retrieve method hash for item ${item.technicalId}")
        val hostInputs = dev.ujhhgtg.wekit.utils.reflection.HostDexInputs.current().fingerprint
        val input = "${dev.ujhhgtg.wekit.wuyudex.WuyuDexBridge.ENGINE_VERSION}:$hostInputs:$hash"
        return java.security.MessageDigest.getInstance("MD5").digest(input.toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    private data class CacheRecord(val methodHash: String, val descriptors: Map<String, String>)

    private fun read(technicalId: String): CacheRecord? = runCatching {
        // Read the entry and all descriptors through one SQL statement.  Two independent
        // queries can observe different generations while another process replaces a cache.
        val descriptors = LinkedHashMap<String, String>()
        var methodHash: String? = null
        database().query(
            "SELECT e.methodHash, d.descriptorKey, d.descriptorValue " +
                    "FROM dex_cache_entries e LEFT JOIN dex_cache_descriptors d " +
                    "ON d.hostVersion = e.hostVersion AND d.technicalId = e.technicalId " +
                    "WHERE e.hostVersion = ? AND e.technicalId = ?",
            arrayOf(hostVersion, technicalId),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                methodHash = cursor.getString(0)
                if (!cursor.isNull(1)) descriptors[cursor.getString(1)] = cursor.getString(2)
            }
        }
        val resolvedMethodHash = methodHash ?: return@runCatching null
        // 1.0 caches predate the metadata namespace introduced in 1.1.  Their
        // expected-failure delegates still contain one of the canonical
        // placeholders, but no side-band marker.  Treat only those exact
        // placeholders as legacy EXPECTED_FAILURE entries; arbitrary stale
        // descriptors remain invalid and are resolved normally.
        val normalized = if (resolvedMethodHash == GeneratedMethodHashes.HASHES[technicalId])
            DexCacheMetadata.migrateLegacy(descriptors, GeneratedMethodHashes.LEGACY_EXPECTED_KEYS[technicalId].orEmpty())
        else descriptors
        CacheRecord(resolvedMethodHash, normalized)
    }.onFailure { WeLogger.e(TAG, "failed to read Room Dex cache for $technicalId", it) }.getOrNull()

    private fun database() = WeKitDatabase.instance.openHelper.writableDatabase
}
