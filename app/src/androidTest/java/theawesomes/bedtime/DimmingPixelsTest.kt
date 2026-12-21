package theawesomes.bedtime

import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import theawesomes.bedtime.Bedtime.TIMEOUT
import theawesomes.bedtime.Bedtime.assertStays
import theawesomes.bedtime.Bedtime.device
import theawesomes.bedtime.Bedtime.isServiceForeground

/**
 * Story #126, the pixel and coverage criteria, measured with screenshots (decision 4: at level L
 * every pixel shows L x 10% brightness, i.e. dst x (1 - alpha) with alpha = (10 - L) / 10, no
 * gamma correction; tolerance +/-8 per channel, #124's precedent).
 *
 *  - (a) level 10 draws no overlay: pixels unchanged and no overlay window in dumpsys;
 *  - (b) all ten levels dim to the expected pixels, monotonically darker as the level drops;
 *  - (c) the overlay covers the launcher and the full-screen test app in both orientations.
 *    Story #140 reverses #126's "bars not dimmed": the status bar strip and, if the device has
 *    one, the navigation strip dim like the app area, measured against the baseline taken before
 *    Bedtime started; a full-screen app with the bars hidden is dimmed over its whole screen
 *    (cutout included), and its bars dim again when shown;
 *  - D9 (comment #165): at level 1 the card is dimmed but light content stays distinguishable
 *    from black (the tester's floor: [Dimming.D9_FLOOR] per channel).
 *
 * Scenes: the full-screen test app (solid magenta, immersive) for the pixel maths, the launcher
 * for the bar strips. Every test starts from Bedtime off and the accessibility service disabled,
 * enables the service through settings, then starts Bedtime on the given level.
 */
@RunWith(AndroidJUnit4::class)
class DimmingPixelsTest {

    @Before
    fun setUp() {
        Bedtime.stopEverything()
        Bedtime.grantNotifications()
        Dimming.setServiceEnabled(false)
    }

    @After
    fun tearDown() {
        Dimming.setServiceEnabled(false)
        Bedtime.stopEverything()
        ControlBox.finishFullScreenApp()
        Dimming.restoreRotation()
    }

    // ------------------------------------------------------------------ (a)

    @Test
    fun level10_bedtimeOn_drawsNoOverlay_pixelsUnchanged() {
        ControlBox.startFullScreenApp()
        val baseline = ControlBox.screenshot()
        val area = Rect(0, 0, baseline.width, baseline.height) // immersive: no bar strips
        Dimming.setServiceEnabled(true)
        Dimming.startOn(10)
        Dimming.closeCard()
        assertNotNull(
            "the test app is not in front after the card closed",
            device.wait(Until.findObject(By.pkg(ControlBox.TEST_PKG).textStartsWith("touches=")), TIMEOUT),
        )
        Thread.sleep(ControlBox.SETTLE_MS)
        Bedtime.assertStays("level 10 keeps the screen unchanged with no overlay window") {
            val f = Dimming.fractionMatching(ControlBox.screenshot(), area) { x, y -> baseline.getPixel(x, y) }
            !Dimming.overlayWindowPresent() && f >= 0.95
        }
        assertTrue("Bedtime itself is on (level 10 is a state of a running Bedtime)", Bedtime.isServiceForeground())
    }

    // ------------------------------------------------------------------ (b)

    @Test
    fun allTenLevels_dimToExpectedPixels_monotonicallyDarker() {
        ControlBox.startFullScreenApp()
        val baseline = ControlBox.screenshot()
        val area = Rect(0, 0, baseline.width, baseline.height)
        Dimming.setServiceEnabled(true)
        Dimming.startOn(10)
        Dimming.closeCard()
        Thread.sleep(ControlBox.SETTLE_MS)
        assertNotNull(
            "the test app is not in front after the card closed",
            device.wait(Until.findObject(By.pkg(ControlBox.TEST_PKG).textStartsWith("touches=")), TIMEOUT),
        )

        var previousLuminance = -1.0
        for (level in 1..10) {
            Levels.setDimming(level)
            val alpha = Dimming.alphaOf(level)
            val fraction = Dimming.awaitFraction(area) { x, y -> Dimming.dimmedPixel(baseline.getPixel(x, y), level) }
            assertTrue(
                "level $level: only ${"%.2f".format(fraction)} of the screen matches dst x (1 - $alpha) (+/-8)",
                fraction >= Dimming.FRACTION,
            )
            val luminance = Dimming.meanLuminance(ControlBox.screenshot(), area)
            if (level > 1) {
                assertTrue(
                    "level $level (luminance $luminance) is not brighter than level ${level - 1} ($previousLuminance): the dimming must be monotonic",
                    luminance > previousLuminance,
                )
            }
            previousLuminance = luminance
            Log.i(TAG, "(b) level $level: fraction $fraction, luminance $luminance")
        }
    }

    // ------------------------------------------------------------------ (a) bars dimmed (story #140)

    @Test
    fun coverage_launcher_portrait_appAreaAndBarsDimmed() {
        assertLauncherCoverage(portrait = true)
    }

    @Test
    fun coverage_launcher_landscape_appAreaAndBarsDimmed() {
        Dimming.rotateTo(1)
        assertLauncherCoverage(portrait = false)
    }

    /** The navigation mode the device runs in, for the log: 3-button, 2-button or gesture. */
    private fun navigationMode(): String {
        val id = Bedtime.context.resources.getIdentifier("config_navBarInteractionMode", "integer", "android")
        return when (if (id != 0) Bedtime.context.resources.getInteger(id) else -1) {
            0 -> "3-button"
            1 -> "2-button"
            2 -> "gesture"
            else -> "unknown"
        }
    }

    /**
     * Story #140 (a): at least [Dimming.FRACTION] of [strip]'s sampled pixels equal the BASELINE
     * (taken before Bedtime started) dimmed to [level], +/-8 per channel, within the settle time.
     */
    private fun assertStripDimmed(what: String, baseline: Bitmap, strip: Rect, level: Int) {
        val fraction = Dimming.awaitFraction(strip) { x, y -> Dimming.dimmedPixel(baseline.getPixel(x, y), level) }
        Log.i(TAG, "(a) $what $strip: fraction $fraction")
        assertTrue(
            "$what: only ${"%.2f".format(fraction)} of its pixels match baseline x (1 - ${Dimming.alphaOf(level)}) (+/-8): the bar is not dimmed",
            fraction >= Dimming.FRACTION,
        )
    }

    /** The status strip, and the navigation strip if the device has one, are dimmed like the app area. */
    private fun assertBarsDimmed(baseline: Bitmap, level: Int) {
        val w = baseline.width
        val h = baseline.height
        val navHeight = ControlBox.dimen("navigation_bar_height")
        assertStripDimmed("the status bar strip", baseline, Rect(0, 0, w, ControlBox.dimen("status_bar_height")), level)
        if (navHeight > 0) {
            Log.i(TAG, "(a) navigation mode ${navigationMode()}, navigation strip $navHeight px")
            assertStripDimmed("the navigation bar strip", baseline, Rect(0, h - navHeight, w, h), level)
        } else {
            Log.i(TAG, "(a) navigation mode ${navigationMode()}: no navigation strip on this device, assertion skipped")
        }
    }

    private fun assertLauncherCoverage(portrait: Boolean) {
        Dimming.home()
        val baseline = ControlBox.screenshot() // before Bedtime started
        val w = baseline.width
        val h = baseline.height
        assertEquals("the screen did not rotate as expected", portrait, w <= h)
        val area = ControlBox.screenWithoutBars(w, h)

        Dimming.setServiceEnabled(true)
        Dimming.startOn(3)
        Dimming.closeCard()
        Thread.sleep(ControlBox.SETTLE_MS)
        // The app area dims to the expected pixels at level 3 (unchanged from #126):
        val fraction = Dimming.awaitFraction(area) { x, y -> Dimming.dimmedPixel(baseline.getPixel(x, y), 3) }
        assertTrue(
            "the launcher's app area: only ${"%.2f".format(fraction)} of the pixels match dst x (1 - 0.7) (+/-8)",
            fraction >= Dimming.FRACTION,
        )
        // Story #140 (a): the bars dim by the same amount.
        assertBarsDimmed(baseline, 3)
    }

    // ------------------------------------------------------------------ (b) full-screen app (story #140)

    // passes now (guard): the immersive app is already dimmed over its whole screen, including
    // the cutout area (the test activity lays out with LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS);
    // #140 must keep it so once the overlay goes full-display.
    @Test
    fun coverage_fullScreenApp_immersive_wholeScreenDimmed() {
        assertFullScreenAppCoverage(portrait = true)
    }

    // passes now (guard)
    @Test
    fun coverage_fullScreenApp_landscape_wholeScreenDimmed() {
        Dimming.rotateTo(1)
        assertFullScreenAppCoverage(portrait = false)
    }

    private fun assertFullScreenAppCoverage(portrait: Boolean) {
        ControlBox.startFullScreenApp()
        val baseline = ControlBox.screenshot()
        val w = baseline.width
        val h = baseline.height
        assertEquals("the screen did not rotate as expected", portrait, w <= h)
        // The test app hides the system bars and lays out into the cutout: the whole display,
        // bar strips and cutout area included, must be dimmed.
        val area = Rect(0, 0, w, h)
        Dimming.setServiceEnabled(true)
        Dimming.startOn(3)
        Dimming.closeCard()
        Thread.sleep(ControlBox.SETTLE_MS)
        assertNotNull(
            "the test app is not in front after the card closed",
            device.wait(Until.findObject(By.pkg(ControlBox.TEST_PKG).textStartsWith("touches=")), TIMEOUT),
        )
        val fraction = Dimming.awaitFraction(area) { x, y -> Dimming.dimmedPixel(baseline.getPixel(x, y), 3) }
        assertTrue(
            "the full-screen app: only ${"%.2f".format(fraction)} of the screen matches dst x (1 - 0.7) (+/-8)",
            fraction >= Dimming.FRACTION,
        )
    }

    @Test
    fun fullScreenApp_barsHiddenThenShown_portrait_barsDimmedWhenShown() {
        assertBarsShownAgainDimmed(portrait = true)
    }

    @Test
    fun fullScreenApp_barsHiddenThenShown_landscape_barsDimmedWhenShown() {
        Dimming.rotateTo(1)
        assertBarsShownAgainDimmed(portrait = false)
    }

    /**
     * Story #140 (b): with Bedtime running, a full-screen app that hides the bars is dimmed over
     * its whole screen; then the bars are shown again (the launcher), and their strips dim too.
     */
    private fun assertBarsShownAgainDimmed(portrait: Boolean) {
        Dimming.setServiceEnabled(true)
        ControlBox.startFullScreenApp()
        val hiddenBaseline = ControlBox.screenshot()
        assertEquals("the screen did not rotate as expected", portrait, hiddenBaseline.width <= hiddenBaseline.height)
        Dimming.startOn(3)
        Dimming.closeCard()
        Thread.sleep(ControlBox.SETTLE_MS)
        assertNotNull(
            "the test app is not in front after the card closed",
            device.wait(Until.findObject(By.pkg(ControlBox.TEST_PKG).textStartsWith("touches=")), TIMEOUT),
        )
        val whole = Rect(0, 0, hiddenBaseline.width, hiddenBaseline.height)
        val hidden = Dimming.awaitFraction(whole) { x, y -> Dimming.dimmedPixel(hiddenBaseline.getPixel(x, y), 3) }
        assertTrue(
            "bars hidden: only ${"%.2f".format(hidden)} of the whole screen matches baseline x (1 - 0.7) (+/-8)",
            hidden >= Dimming.FRACTION,
        )
        // Show the bars again: leave the full-screen app for the launcher (a scene whose bars show
        // real content; the test app's own bars are black, where dimmed equals undimmed). The
        // baseline of this scene is taken with the overlay removed (level 10).
        Levels.setDimming(10)
        ControlBox.finishFullScreenApp()
        Dimming.home()
        val shownBaseline = ControlBox.screenshot()
        Levels.setDimming(3)
        Thread.sleep(ControlBox.SETTLE_MS)
        val shownWhole = Rect(0, 0, shownBaseline.width, shownBaseline.height)
        val shown = Dimming.awaitFraction(shownWhole) { x, y -> Dimming.dimmedPixel(shownBaseline.getPixel(x, y), 3) }
        assertTrue(
            "bars shown: only ${"%.2f".format(shown)} of the whole screen matches baseline x (1 - 0.7) (+/-8)",
            shown >= Dimming.FRACTION,
        )
        assertBarsDimmed(shownBaseline, 3)
    }

    // ------------------------------------------------------------------ D9

    @Test
    fun level1_cardDimmed_butLightContentStaysDistinguishable() {
        Dimming.home()
        Dimming.setServiceEnabled(true)
        Dimming.startOn(1)
        Thread.sleep(ControlBox.SETTLE_MS)
        val card = Stored.boundsOf(ControlBox.CARD)
        val shot = ControlBox.screenshot()
        // The card itself is dimmed per decision 4: its background is the dimmed card colour.
        val dominant = ControlBox.dominantColour(shot, card)
        assertNotNull("no colours sampled inside the card $card", dominant)
        val want = Dimming.dimmedCardBackground(1)
        assertTrue(
            "the card background ${ControlBox.hex(dominant!!)} is not the level-1 dimmed card background ${ControlBox.hex(want)} (+/-8)",
            ControlBox.close(dominant, want, 8),
        )
        // D9 floor: light content on the card stays distinguishable from black. White text dims
        // to ~26 per channel; the floor is 16 (see Dimming.D9_FLOOR).
        val brightest = Dimming.brightestChannel(shot, card)
        assertTrue(
            "at level 1 the card is completely black: the brightest channel is $brightest, floor ${Dimming.D9_FLOOR}",
            brightest >= Dimming.D9_FLOOR,
        )
        Log.i(TAG, "(D9) brightest card channel at level 1: $brightest (floor ${Dimming.D9_FLOOR})")
    }

    private companion object {
        const val TAG = "BedtimeDimmingTest"
    }
}