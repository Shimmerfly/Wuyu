package dev.ujhhgtg.wekit.dexkit.cache

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class DexCacheMetadataMigrationTest {
    private val placeholder = "Lcom/tencent/mm/ui/LauncherUI;->getInstance()Lcom/tencent/mm/ui/LauncherUI;"
    private val oldImageApiCache = linkedMapOf(
        "classMsgInfo" to "com.tencent.mm.storage.MsgInfo",
        "methodImgUploadFeatureServiceNewPathProbe" to placeholder,
        "methodImgUploadFeatureServiceSendImage" to placeholder,
    )
    private val expectedKeys = oldImageApiCache.keys - "classMsgInfo"

    @Test
    fun oldImageApiCacheWasRejectedButQualifiedMigrationRestoresIt() {
        assertThrows(IllegalArgumentException::class.java) {
            DexCacheMetadata.expected(oldImageApiCache, oldImageApiCache.keys)
        }
        val migrated = DexCacheMetadata.migrateLegacy(oldImageApiCache, expectedKeys)
        assertEquals(expectedKeys.associateWith { placeholder }, DexCacheMetadata.expected(migrated, oldImageApiCache.keys))
        assertEquals("com.tencent.mm.storage.MsgInfo", migrated["classMsgInfo"])
        assertEquals(3, oldImageApiCache.size)
        assertEquals(migrated, DexCacheMetadata.migrateLegacy(migrated, expectedKeys))
    }

    @Test
    fun unknownSentinelIsStillRejectedAndCannotPartiallyMigrate() {
        val cache = oldImageApiCache + ("requiredMethod" to placeholder)
        val unchanged = DexCacheMetadata.migrateLegacy(cache, expectedKeys)
        assertEquals(cache, unchanged)
        assertThrows(IllegalArgumentException::class.java) { DexCacheMetadata.expected(unchanged, cache.keys) }
    }

    @Test
    fun damagedModernMetadataIsNotRelabeledAsLegacy() {
        val marked = oldImageApiCache + (DexCacheMetadata.EXPECTED_PREFIX + expectedKeys.first() to placeholder)
        val unchanged = DexCacheMetadata.migrateLegacy(marked, expectedKeys)
        assertEquals(marked, unchanged)
        assertThrows(IllegalArgumentException::class.java) { DexCacheMetadata.expected(unchanged, oldImageApiCache.keys) }
        val invalid = marked + (DexCacheMetadata.EXPECTED_PREFIX + expectedKeys.first() to "wrong descriptor")
        assertEquals(invalid, DexCacheMetadata.migrateLegacy(invalid, expectedKeys))
        assertThrows(IllegalArgumentException::class.java) { DexCacheMetadata.expected(invalid, oldImageApiCache.keys) }
    }

    @Test
    fun realDescriptorsAndRequiredEmptyValuesRemainUnmodified() {
        val normal = mapOf("method" to "Lhost/Owner;->get()V", "class" to "host.Owner")
        assertEquals(normal, DexCacheMetadata.migrateLegacy(normal, emptySet()))
        assertEquals(emptyMap<String, String>(), DexCacheMetadata.expected(normal, normal.keys))
        val broken = normal + ("method" to "")
        assertThrows(IllegalArgumentException::class.java) {
            DexCacheMetadata.expected(DexCacheMetadata.migrateLegacy(broken, emptySet()), broken.keys)
        }
    }
}
