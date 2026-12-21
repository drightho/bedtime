package theawesomes.bedtime

import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import theawesomes.bedtime.Bedtime.PKG
import theawesomes.bedtime.Bedtime.TIMEOUT
import theawesomes.bedtime.Bedtime.assertStays
import theawesomes.bedtime.Bedtime.device
import theawesomes.bedtime.Bedtime.isServiceRunning
import theawesomes.bedtime.Bedtime.stopText

/**
 * Story #126, the behavioural criteria, on the device:
 *
 *  - (d) at level 1 (90% black, the worst case) touches pass through: a tap on the full-screen
 *    test app's text field focuses it, and typing lands in it;
 *  - (e) D10 (tester's band [Dimming.DELAY_BAND_MS]): after the Dimming slider settles, the new
 *    darkness is visible within the band;
 *  - (f) + technical pin: Stop removes the overlay, the screen is back to normal, and nothing
 *    draws again afterwards even if the service stays enabled in the settings;
 *  - technical pin: an enabled service draws nothing while Bedtime is off (enabled != running).
 */
@RunWith(AndroidJUnit4::class)
class DimmingBehaviourTest {

    private val effect = FakeEffect()
    private val SYSTEMUI = "com.android.systemui"

    @Before
    fun setUp() {
        Bedtime.stopEverything()
        Bedtime.grantNotifications()
        Dimming.setServiceEnabled(false)
        Effects.registered += effect
    }

    @After
    fun tearDown() {
        Dimming.setServiceEnabled(false)
        Bedtime.stopEverything()
        ControlBox.finishFullScreenApp()
    }

    // ------------------------------------------------------------------ (d)

    @Test
    fun level1_tapsAndTypingReachTheApp_underneath() {
        ControlBox.startFullScreenApp(edit = true)
        Dimming.setServiceEnabled(true)
        Dimming.startOn(1) // 90% black: the worst case for touch pass-through
        Dimming.closeCard()
        Thread.sleep(ControlBox.SETTLE_MS)
        val field = device.wait(
            Until.findObject(By.pkg(ControlBox.TEST_PKG).clazz("android.widget.EditText")),
            TIMEOUT,
        )
        assertNotNull("the test app shows no text field", field)
        field!!.click() // a real touch at the field's centre
        Bedtime.waitFor("the tap reached the app (touch counter)", 5_000) {
            ControlBox.fullScreenAppStatus() == "touches=1 stops=0"
        }
        Bedtime.waitFor("the text field took focus from the tap", 5_000) { field.isFocused }
        Bedtime.shell("input text Bedtime")
        Bedtime.waitFor("the typed text reached the field", 5_000) {
            device.findObject(By.pkg(ControlBox.TEST_PKG).clazz("android.widget.EditText"))?.text == "Bedtime"
        }
    }

    // passes now (guard) - story #140 (c): the overlay now sits over the system bars; a swipe
    // that starts on the status bar must still reach SystemUI and open the notification shade.
    // Asserts on the touch getting through (the shade appears), not on the shade being dimmed.
    @Test
    fun level3_swipeFromStatusBar_opensNotificationShade_throughTheOverlay() {
        Dimming.home()
        Dimming.setServiceEnabled(true)
        Dimming.startOn(3)
        Dimming.closeCard()
        Dimming.waitForOverlay()
        Thread.sleep(ControlBox.SETTLE_MS)
        val shade = By.pkg(SYSTEMUI).res(java.util.regex.Pattern.compile("com\\.android\\.systemui:id/(notification_panel|notification_stack_scroller|quick_settings_panel|shade_header|split_shade_status_bar|qs_.*)"))
        assertFalse("precondition: the shade is not open", device.hasObject(shade))
        try {
            assertTrue("openNotification (a swipe from the top edge) failed", device.openNotification())
            assertTrue(
                "the swipe from the status bar did not open the notification shade through the overlay",
                device.wait(Until.hasObject(shade), TIMEOUT),
            )
            Log.i(TAG, "(c) the notification shade opened through the overlay")
        } finally {
            device.pressBack()
            device.wait(Until.gone(shade), 5_000)
            device.pressHome()
        }
    }

    // ------------------------------------------------------------------ (e)

    @Test
    fun sliderChange_newDarknessVisibleWithinBand() {
        ControlBox.startFullScreenApp()
        Dimming.setServiceEnabled(true)
        Dimming.startOn(10) // level 10: no dimming yet
        val cardRect = Stored.boundsOf(ControlBox.CARD)
        val shot0 = ControlBox.screenshot()
        val preFraction = ControlBox.fractionUnchangedAround(shot0, cardRect) { _, _ -> FullScreenTestActivity.COLOR }
        assertTrue("precondition: at level 10 the screen around the card is undimmed magenta", preFraction >= Dimming.FRACTION)

        // Drag the Dimming slider to 5; from the moment it settles, the new darkness must be
        // visible within the band (D10, the tester's choice).
        Stored.dragSliderTo(ControlBox.DIMMING_SLIDER, Levels.dimming, 5)
        val t0 = SystemClock.uptimeMillis()
        val deadline = t0 + Dimming.DELAY_BAND_MS
        var fraction = 0.0
        var reachedAt = -1L
        while (SystemClock.uptimeMillis() < deadline) {
            fraction = ControlBox.fractionUnchangedAround(ControlBox.screenshot(), cardRect) { _, _ ->
                Dimming.dimmedPixel(FullScreenTestActivity.COLOR, 5)
            }
            if (fraction >= Dimming.FRACTION) {
                reachedAt = SystemClock.uptimeMillis()
                break
            }
            Thread.sleep(100)
        }
        val delay = if (reachedAt >= 0) reachedAt - t0 else -1L
        Log.i(TAG, "(e) the level-5 darkness was visible $delay ms after the slider settled (band ${Dimming.DELAY_BAND_MS} ms)")
        assertTrue(
            "the level-5 darkness was not visible within ${Dimming.DELAY_BAND_MS} ms of the slider settling " +
                "(only ${"%.2f".format(fraction)} of the screen around the card matches)",
            reachedAt >= 0,
        )
    }

    // ------------------------------------------------------------------ (f) + technical pin

    @Test
    fun stop_removesOverlay_andNothingDrawsAgain_evenIfServiceStillEnabled() {
        ControlBox.startFullScreenApp()
        val baseline = ControlBox.screenshot()
        val area = Rect(0, 0, baseline.width, baseline.height) // immersive: no bar strips
        Dimming.setServiceEnabled(true)
        Dimming.startOn(3)
        Dimming.closeCard()
        Dimming.waitForOverlay()
        Thread.sleep(ControlBox.SETTLE_MS)
        val preFraction = Dimming.fractionMatching(ControlBox.screenshot(), area) { x, y ->
            Dimming.dimmedPixel(baseline.getPixel(x, y), 3)
        }
        assertTrue("precondition: level 3 dims the screen", preFraction >= Dimming.FRACTION)
        assertEquals(1, effect.applied.get())

        // Stop from the card (#123's flow):
        Bedtime.openFromLauncher()
        Bedtime.assertOnScreen(stopText)
        device.findObject(By.pkg(PKG).text(stopText))!!.click()
        Bedtime.waitFor("the service stopped by the card's Stop") { !isServiceRunning() }
        Dimming.waitForNoOverlay()
        Thread.sleep(ControlBox.SETTLE_MS)
        val afterFraction = Dimming.fractionMatching(ControlBox.screenshot(), area) { x, y -> baseline.getPixel(x, y) }
        assertTrue("after Stop the screen is back to normal", afterFraction >= 0.95)

        // Technical pin: after Stop nothing draws again, whether or not the service is still
        // enabled in the settings (the implementation may keep it enabled; it must not draw).
        Log.i(
            TAG,
            "(f) after Stop the service is ${if (Dimming.serviceEnabled()) "still enabled" else "no longer enabled"} in settings; nothing may draw either way",
        )
        Bedtime.assertStays("nothing draws again after Stop, even if the service stays enabled") {
            !Dimming.overlayWindowPresent()
        }
        assertEquals(1, effect.removed.get())
        assertEquals(1, effect.applied.get())
    }

    @Test
    fun serviceEnabled_butBedtimeOff_drawsNothing() {
        ControlBox.startFullScreenApp()
        val baseline = ControlBox.screenshot()
        val area = Rect(0, 0, baseline.width, baseline.height)
        // Bedtime is off; only the accessibility service is enabled in the settings:
        assertFalse("precondition: Bedtime is not running", isServiceRunning())
        Dimming.setServiceEnabled(true)
        Dimming.waitForServiceBound()
        Thread.sleep(ControlBox.SETTLE_MS)
        Bedtime.assertStays("an enabled service draws nothing while Bedtime is off (enabled is not running)") {
            !Dimming.overlayWindowPresent()
        }
        val offFraction = Dimming.fractionMatching(ControlBox.screenshot(), area) { x, y -> baseline.getPixel(x, y) }
        assertTrue("the screen is unchanged while Bedtime is off", offFraction >= 0.95)
        assertEquals("no effect applied: Bedtime never started", 0, effect.applied.get())
    }

    private companion object {
        const val TAG = "BedtimeDimmingTest"
    }
}