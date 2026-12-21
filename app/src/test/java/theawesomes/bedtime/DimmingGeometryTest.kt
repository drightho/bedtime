package theawesomes.bedtime

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Story #140 (e), reversing #126 decision 3: the dimming overlay paints the WHOLE display,
 * (0, 0, width, height), with no system-bar or display-cutout exclusion. `overlayContentRect`
 * keeps its signature as the tested contract; whatever insets a caller passes, the painted
 * rectangle is the full display. The end-to-end portrait and landscape pixel coverage runs on the
 * emulator in DimmingPixelsTest.coverage_* (Dimming.rotateTo fixes the display to the user
 * rotation so the launcher cannot veto landscape).
 */
class DimmingGeometryTest {

    @Test
    fun portrait_statusBarTop_navBarBottom_wholeDisplayDimmed() {
        // 1080x2400 portrait: a 50px status bar on top, a 100px navigation bar at the bottom.
        val area = overlayContentRect(
            width = 1080, height = 2400,
            insetsLeft = 0, insetsTop = 50, insetsRight = 0, insetsBottom = 100,
        )
        assertEquals(OverlayContent(left = 0, top = 0, right = 1080, bottom = 2400), area)
    }

    @Test
    fun landscape_statusBarTop_navBarSide_wholeDisplayDimmed() {
        // 2400x1080 landscape: a 50px status bar on top, a 100px navigation bar on the side.
        val area = overlayContentRect(
            width = 2400, height = 1080,
            insetsLeft = 0, insetsTop = 50, insetsRight = 100, insetsBottom = 0,
        )
        assertEquals(OverlayContent(left = 0, top = 0, right = 2400, bottom = 1080), area)
    }

    // passes now (guard): zero insets (immersive, bars hidden) already give the full display;
    // it must stay so on every Android version.
    @Test
    fun immersiveBarsHidden_zeroInsets_wholeDisplayDimmed() {
        val area = overlayContentRect(
            width = 2400, height = 1080,
            insetsLeft = 0, insetsTop = 0, insetsRight = 0, insetsBottom = 0,
        )
        assertEquals(OverlayContent(left = 0, top = 0, right = 2400, bottom = 1080), area)
    }

    @Test
    fun cutoutAndGestureInsets_areNotExcluded() {
        // A 90px camera cutout on top plus a 60px gesture-handle strip at the bottom: still the whole display.
        val area = overlayContentRect(
            width = 1080, height = 2400,
            insetsLeft = 0, insetsTop = 90, insetsRight = 0, insetsBottom = 60,
        )
        assertEquals(OverlayContent(left = 0, top = 0, right = 1080, bottom = 2400), area)
    }
}
