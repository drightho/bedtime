package theawesomes.bedtime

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
 *  - (c) the overlay covers the launcher and the full-screen test app in both orientations and
 *    leaves the status/navigation bar strips undimmed. Immersive case (assumption, dev's
 *    suggestion): the overlay excludes the *current* window insets, so a full-screen app with the
 *    bars hidden is dimmed over its whole screen;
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

    // ------------------------------------------------------------------ (c)

    @Test
    fun coverage_launcher_portrait_appAreaDimmed_barsNotDimmed() {
        assertLauncherCoverage(portrait = true)
    }

    @Test
    fun coverage_launcher_landscape_appAreaDimmed_barsNotDimmed() {
        Dimming.rotateTo(1)
        assertLauncherCoverage(portrait = false)
    }

    private fun assertLauncherCoverage(portrait: Boolean) {
        Dimming.home()
        val baseline = ControlBox.screenshot()
        val w = baseline.width
        val h = baseline.height
        assertEquals("the screen did not rotate as expected", portrait, w <= h)
        val area = ControlBox.screenWithoutBars(w, h)
        val statusStrip = Rect(0, 0, w, ControlBox.dimen("status_bar_height"))
        val navHeight = ControlBox.dimen("navigation_bar_height")

        Dimming.setServiceEnabled(true)
        Dimming.startOn(3)
        Dimming.closeCard()
        Thread.sleep(ControlBox.SETTLE_MS)
        // The app area (minus the bar strips) dims to the expected pixels at level 3:
        val fraction = Dimming.awaitFraction(area) { x, y -> Dimming.dimmedPixel(baseline.getPixel(x, y), 3) }
        assertTrue(
            "the launcher's app area: only ${"%.2f".format(fraction)} of the pixels match dst x (1 - 0.7) (+/-8)",
            fraction >= Dimming.FRACTION,
        )
        // The status bar strip is NOT dimmed: compare the dimmed shot with the same scene at
        // level 10 taken seconds later (the clock may tick over; 0.75 absorbs that).
        val dimmed = ControlBox.screenshot()
        Levels.setDimming(10)
        Thread.sleep(ControlBox.SETTLE_MS)
        val undimmed = ControlBox.screenshot()
        val statusBarFraction = Dimming.fractionMatching(dimmed, statusStrip) { x, y -> undimmed.getPixel(x, y) }
        assertTrue(
            "the status bar is dimmed too: only ${"%.2f".format(statusBarFraction)} of its pixels are unchanged",
            statusBarFraction >= 0.75,
        )
        if (navHeight > 0) {
            val navStrip = Rect(0, h - navHeight, w, h)
            val navFraction = Dimming.fractionMatching(dimmed, navStrip) { x, y -> undimmed.getPixel(x, y) }
            assertTrue(
                "the navigation bar is dimmed too: only ${"%.2f".format(navFraction)} of its pixels are unchanged",
                navFraction >= 0.75,
            )
        } else {
            Log.i(TAG, "(c) no navigation bar on this device (gesture navigation): the bottom area is app content")
        }
    }

    @Test
    fun coverage_fullScreenApp_immersive_wholeScreenDimmed() {
        assertFullScreenAppCoverage(portrait = true)
    }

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
        // Assumption (the dev's suggestion): the overlay excludes the current window insets; the
        // test app hides the system bars, so there are no insets to exclude and the whole screen
        // is dimmed.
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