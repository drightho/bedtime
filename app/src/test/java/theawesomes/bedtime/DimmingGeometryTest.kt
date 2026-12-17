package theawesomes.bedtime

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Story #126, decision 3 geometry, pinned as a unit test: the dimming overlay paints the
 * display minus the current system-bar insets, so the app area dims while the bars' strips stay
 * undimmed. This test pins the geometry contract on the JVM; the end-to-end portrait and
 * landscape pixel coverage runs on the emulator in DimmingPixelsTest.coverage_* (Dimming.rotateTo
 * fixes the display to the user rotation so the launcher cannot veto landscape).
 */
class DimmingGeometryTest {

    @Test
    fun portrait_statusBarTop_navBarBottom_appAreaDimmed_barsUndimmed() {
        // 1080x2400 portrait: a 50px status bar on top, a 100px navigation bar at the bottom.
        val area = overlayContentRect(
            width = 1080, height = 2400,
            insetsLeft = 0, insetsTop = 50, insetsRight = 0, insetsBottom = 100,
        )
        assertEquals(OverlayContent(left = 0, top = 50, right = 1080, bottom = 2300), area)
    }

    @Test
    fun landscape_statusBarTop_navBarSide_appAreaDimmed_barsUndimmed() {
        // 2400x1080 landscape: a 50px status bar on top, a 100px navigation bar on the side.
        val area = overlayContentRect(
            width = 2400, height = 1080,
            insetsLeft = 0, insetsTop = 50, insetsRight = 100, insetsBottom = 0,
        )
        assertEquals(OverlayContent(left = 0, top = 50, right = 2300, bottom = 1080), area)
    }

    @Test
    fun immersiveBarsHidden_zeroInsets_wholeScreenDimmed() {
        // A full-screen immersive app hides the system bars: zero insets, so the whole screen
        // dims. (Below API 30 the service also passes zero insets - there is no public insets
        // source for this window type - so the bars dim too there; that limitation was accepted by
        // the user in the #126 PR review and does not affect the API 37 device the suite runs on.)
        val area = overlayContentRect(
            width = 2400, height = 1080,
            insetsLeft = 0, insetsTop = 0, insetsRight = 0, insetsBottom = 0,
        )
        assertEquals(OverlayContent(left = 0, top = 0, right = 2400, bottom = 1080), area)
    }
}