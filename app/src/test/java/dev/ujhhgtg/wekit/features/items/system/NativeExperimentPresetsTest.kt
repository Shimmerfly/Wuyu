package dev.ujhhgtg.wekit.features.items.system

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class NativeExperimentPresetsTest {
    @Test fun listsAllTwentyEntriesAndGatesSevenToTheVerifiedHost() {
        val entries = NativeExperimentPresets.entries
        assertEquals(20, entries.size)
        assertEquals(20, entries.map { it.key }.distinct().size)
        assertEquals(13, entries.count { it.supports(3220L) })
        assertEquals(20, entries.count { it.supports(3240L) })
        assertEquals(0, entries.count { it.supports(3260L) })
    }

    @Test fun noOverrideForDefaultsInvalidOptionsOrUnlistedKeys() {
        val paste = "clicfg_chatfooter_paste_bubble"
        assertEquals("2", NativeExperimentPresets.overrideFor(3240, paste, "2"))
        assertNull(NativeExperimentPresets.overrideFor(3240, paste, null))
        assertNull(NativeExperimentPresets.overrideFor(3240, paste, "9"))
        assertNull(NativeExperimentPresets.overrideFor(3240, "unlisted", "1"))
        assertNull(NativeExperimentPresets.overrideFor(3220, "clicfg_fav_chat_multi_select_enable", "1"))
    }
}
