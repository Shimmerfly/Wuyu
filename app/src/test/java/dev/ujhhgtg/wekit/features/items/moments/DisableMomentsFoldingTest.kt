package dev.ujhhgtg.wekit.features.items.moments

import dev.ujhhgtg.wekit.activity.settings.wuyu.WuyuCatalog
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DisableMomentsFoldingTest {
    @Test
    fun legacyTimelineSettingKeepsItsPreferenceKeyAndMomentsCategory() {
        val id = "禁用朋友圈折叠"
        assertEquals(id, DisableMomentsFolding.technicalId)
        assertEquals(listOf(FeatureCategoryIds.MOMENTS), DisableMomentsFolding.categoryIds)
        assertFalse(DisableMomentsFolding.defaultEnabled)
        val entry = WuyuCatalog.byTechnicalId.getValue(id)
        assertEquals("强制使用旧版朋友圈", entry.title)
        assertEquals(FeatureCategoryIds.MOMENTS, entry.categoryId)
        assertTrue(entry.isSetting)
    }
}
