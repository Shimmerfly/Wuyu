package dev.ujhhgtg.wekit.dexkit.cache

/** Descriptor-map metadata avoids a database migration; the namespace is forbidden for delegates. */
object DexCacheMetadata {
    const val EXPECTED_PREFIX = "__wekit_expected_failure_v1__:"
    private val sentinels = setOf(
        "com.tencent.mm.ui.LauncherUI",
        "Lcom/tencent/mm/ui/LauncherUI;->getInstance()Lcom/tencent/mm/ui/LauncherUI;",
        "Lcom/tencent/mm/ui/LauncherUI;->INSTANCE:Lcom/tencent/mm/ui/LauncherUI;",
    )

    fun isPlaceholder(descriptor: String): Boolean = descriptor in sentinels

    /** Caller must already have matched the host partition and resolver hash. */
    fun migrateLegacy(cache: Map<String, String>, declaredExpectedKeys: Set<String>): Map<String, String> {
        // A partially/malformed marked cache is not a 1.0 cache; leave it for strict validation.
        if (cache.keys.any { it.startsWith(EXPECTED_PREFIX) }) return cache
        val placeholders = cache.filterValues(::isPlaceholder).keys
        if (placeholders.isEmpty() || !declaredExpectedKeys.containsAll(placeholders)) return cache
        return attach(cache, placeholders)
    }

    fun attach(descriptors: Map<String, String>, expected: Set<String>): Map<String, String> {
        require(descriptors.keys.none { it.startsWith(EXPECTED_PREFIX) }) { "Reserved Dex metadata key" }
        require(expected.all { it in descriptors && isPlaceholder(descriptors.getValue(it)) }) {
            "Expected-failure metadata must name a placeholder delegate"
        }
        require(descriptors.filterValues(::isPlaceholder).keys == expected) { "Unclassified Dex placeholder" }
        return LinkedHashMap(descriptors).apply {
            expected.forEach { key -> put(EXPECTED_PREFIX + key, descriptors.getValue(key)) }
        }
    }

    /** Exact descriptor values bind each qualification to the cached delegate generation. */
    fun expected(cache: Map<String, *>, delegateKeys: Set<String>): Map<String, String> {
        require(delegateKeys.none { it.startsWith(EXPECTED_PREFIX) }) { "Reserved Dex metadata key" }
        val expected = linkedMapOf<String, String>()
        cache.filterKeys { it.startsWith(EXPECTED_PREFIX) }.forEach { (metadataKey, value) ->
            val key = metadataKey.removePrefix(EXPECTED_PREFIX)
            require(key in delegateKeys && value is String && isPlaceholder(value) && cache[key] == value) {
                "Invalid expected-failure metadata: $key"
            }
            expected[key] = value
        }
        delegateKeys.forEach { key ->
            val value = cache[key]
            require(value is String && value.isNotBlank()) { "Missing Dex descriptor: $key" }
            require(!isPlaceholder(value) || key in expected) { "Unclassified Dex placeholder: $key" }
        }
        return expected
    }
}
