package dev.ujhhgtg.wekit.features.items.shortcuts

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TitleSearchBoundsTest {
    @Test fun avoidsAvatarAndRightSearchPlusButtons() {
        assertEquals(TitleSearchBounds.Span(148,272),TitleSearchBounds.fit(0,400,210,
            listOf(TitleSearchBounds.Span(0,140),TitleSearchBounds.Span(280,330),TitleSearchBounds.Span(345,400)),8,88))
    }
    @Test fun narrowToolbarNeverCoversActions() {
        assertNull(TitleSearchBounds.fit(0,220,110,listOf(TitleSearchBounds.Span(0,100),TitleSearchBounds.Span(135,220)),6,88))
    }
    @Test fun noControlsUsesAvailableWidthAndIgnoresOutsideObstacles() {
        assertEquals(TitleSearchBounds.Span(12,300),TitleSearchBounds.fit(12,300,120,listOf(TitleSearchBounds.Span(310,350)),6,88))
    }
    @Test fun obstacleCoveringAnchorDoesNotOverlayIt() {
        assertNull(TitleSearchBounds.fit(0,400,200,listOf(TitleSearchBounds.Span(100,250)),6,88))
    }
    @Test fun invalidGeometryNeverProducesNegativeOrOffscreenSize() {
        assertNull(TitleSearchBounds.fit(50,20,30,emptyList(),6,88))
        assertNull(TitleSearchBounds.fit(0,200,300,emptyList(),6,88))
        assertNull(TitleSearchBounds.fit(0,200,100,emptyList(),-1,88))
    }
}
