package dev.ujhhgtg.wekit.features.items.moments

import dev.ujhhgtg.wekit.activity.settings.wuyu.WuyuCatalog
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DisableMomentsFoldingTest {
    private enum class HostKey {
        clicfg_sns_ws_un_fold_total_switch,
        unrelated,
    }

    private enum class OtherKey {
        clicfg_sns_ws_un_fold_total_switch,
    }

    @Test
    fun onlyTheHostUnfoldEnumKeyMatches() {
        val keyType = HostKey::class.java
        val unfold = HostKey.clicfg_sns_ws_un_fold_total_switch
        assertTrue(isMomentsUnfoldKey(unfold, keyType))
        assertFalse(isMomentsUnfoldKey(unfold.name, keyType))
        assertFalse(isMomentsUnfoldKey(HostKey.unrelated, keyType))
        assertFalse(isMomentsUnfoldKey(OtherKey.clicfg_sns_ws_un_fold_total_switch, keyType))
        assertFalse(isMomentsUnfoldKey(null, keyType))
    }

    @Test
    fun restoredSettingUsesTheOriginalPreferenceKeyAndMomentsCategory() {
        val id = "禁用朋友圈折叠"
        assertEquals(id, DisableMomentsFolding.technicalId)
        assertEquals(listOf(FeatureCategoryIds.MOMENTS), DisableMomentsFolding.categoryIds)
        assertFalse(DisableMomentsFolding.defaultEnabled)
        val entry = WuyuCatalog.byTechnicalId.getValue(id)
        assertEquals(id, entry.title)
        assertEquals(FeatureCategoryIds.MOMENTS, entry.categoryId)
        assertTrue(entry.isSetting)
    }
}
