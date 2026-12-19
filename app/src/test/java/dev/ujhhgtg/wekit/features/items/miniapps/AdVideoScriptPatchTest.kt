package dev.ujhhgtg.wekit.features.items.miniapps

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class AdVideoScriptPatchTest {
    private val fixture = "/*insertVideoPlayer scene:this.scene onVideoTimeUpdate*/" +
        "if(player)if(player.emitter.emit(event,data),\"onVideoProgress\"!==event){data.position}else player.buffered=data.buffered"

    @Test fun unknownAndAmbiguousDispatchersAreLeftUntouched() {
        assertNull(AdVideoScriptPatch.patch("onVideoTimeUpdate"))
        assertNull(AdVideoScriptPatch.patch(fixture + fixture))
        assertNull(AdVideoScriptPatch.patch(fixture.replace("scene:this.scene", "scene:unverified")))
    }

    @Test fun confirmedDispatcherSupportsRenamingAndRepeatedLoading() {
        val patched = AdVideoScriptPatch.patch(fixture)
        assertNotNull(patched)
        assertEquals(patched, AdVideoScriptPatch.patch(patched!!))
        assertNotNull(AdVideoScriptPatch.patch(fixture.replace("player", "p1").replace("event", "e2").replace("data", "d3")))
    }
}
