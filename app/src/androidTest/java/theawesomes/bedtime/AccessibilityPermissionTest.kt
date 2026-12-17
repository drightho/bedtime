package theawesomes.bedtime

import android.graphics.Rect
import android.provider.Settings
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import theawesomes.bedtime.Bedtime.PKG
import theawesomes.bedtime.Bedtime.assertOnScreen
import theawesomes.bedtime.Bedtime.assertStays
import theawesomes.bedtime.Bedtime.device
import theawesomes.bedtime.Bedtime.foregroundNotifications
import theawesomes.bedtime.Bedtime.isServiceForeground
import theawesomes.bedtime.Bedtime.isServiceRunning
import theawesomes.bedtime.Bedtime.onText
import theawesomes.bedtime.Bedtime.openFromLauncher
import theawesomes.bedtime.Bedtime.stopText

/**
 * Story #126, D7/D8 and comment #147 (g)/(h): the accessibility-service permission replaces
 * #123's "Display over other apps" gate.
 *
 *  - (g): without the permission the card shows an explanation with a button that launches the
 *    system's accessibility settings (Settings.ACTION_ACCESSIBILITY_SETTINGS; there is no
 *    reliable deep link to a specific service page, so the action is what is pinned). The
 *    service must not start without it; once the user enables the service and comes back, the
 *    re-check on resume starts Bedtime ("on").
 *  - (h), D8/D11: revoking the permission mid-run does not crash anything; the process, the
 *    foreground service and the notification survive, the dimming effect is removed cleanly, the
 *    fake effect is untouched; the next open shows the #123-style explanation instead of "on"
 *    while Bedtime keeps running; re-granting and resuming returns the card to "on" and the
 *    overlay resumes.
 *
 * The explanation strings do not exist yet; they are looked up by name
 * (ControlBox.stringByName) so these tests compile before the implementation adds them, and the
 * names below are the pin for what the implementation must call them.
 */
@RunWith(AndroidJUnit4::class)
class AccessibilityPermissionTest {

    private val effect = FakeEffect()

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

    // ------------------------------------------------------------------ (g)

    @Test
    fun withoutAccessibility_explains_offersSettings_doesNotStart_thenStartsAfterGrant() {
        val expl = explanationText()
        val openSettings = openSettingsText()
        Bedtime.openFromLauncher()

        // Without the accessibility permission: the explanation, not "on", and the service stays off.
        assertOnScreen(expl)
        assertOnScreen(openSettings)
        assertTrue("the explanation must name the system's Accessibility setting", expl.contains("Accessibility"))
        assertStays("the service must not start without the accessibility permission") { !isServiceRunning() }
        assertFalse(device.hasObject(By.pkg(PKG).text(onText)))
        assertEquals(0, effect.applied.get())
        assertTrue("the app is no longer in front (crashed?)", device.hasObject(By.pkg(PKG).depth(0)))

        // The button launches the system's accessibility settings.
        Bedtime.clickAndCaptureSettingsIntent(openSettings, Settings.ACTION_ACCESSIBILITY_SETTINGS)

        // The user enables the service while Bedtime is paused, then comes back: the re-check on
        // resume starts Bedtime and shows "on".
        Dimming.setServiceEnabled(true)
        Dimming.waitForServiceBound()
        device.pressBack()
        assertOnScreen(onText)
        assertOnScreen(stopText)
        waitForServiceForeground()
        assertEquals(1, effect.applied.get())
        Log.i(TAG, "(g) the explanation led to the system accessibility settings and the grant started Bedtime")
    }

    // ------------------------------------------------------------------ (h)

    @Test
    fun revokeWhileRunning_noCrash_serviceSurvives_explainsOnNextOpen_regantResumes() {
        // Start Bedtime with the permission granted and the overlay active.
        ControlBox.startFullScreenApp()
        val baseline = ControlBox.screenshot()
        val area = Rect(0, 0, baseline.width, baseline.height) // immersive: no bar strips
        Dimming.setServiceEnabled(true)
        Dimming.waitForServiceBound()
        Dimming.startOn(3)
        Dimming.closeCard()
        Dimming.waitForOverlay()
        Thread.sleep(ControlBox.SETTLE_MS)
        val pid = Bedtime.shell("pidof $PKG").trim()

        // Revoke the permission while Bedtime runs (D8/D11):
        Dimming.setServiceEnabled(false)
        Dimming.waitForNoOverlay() // the dimming effect is removed cleanly
        Thread.sleep(ControlBox.SETTLE_MS)

        // Nothing crashed: the process, the foreground service and the notification survive.
        assertEquals(
            "the Bedtime process survived the revoke (pid $pid)",
            pid,
            Bedtime.shell("pidof $PKG").trim(),
        )
        assertTrue("the service is still running after the revoke", isServiceRunning())
        assertTrue("the service is still in the foreground after the revoke", isServiceForeground())
        assertEquals("the foreground notification survived the revoke", 1, foregroundNotifications().size)
        assertEquals("the fake effect is untouched by the revoke (D11)", 0, effect.removed.get())
        assertEquals(1, effect.applied.get())

        // The next open shows the #123-style explanation instead of "on" (D8), and Bedtime keeps
        // running in the background.
        openFromLauncher()
        assertOnScreen(explanationText())
        assertFalse(device.hasObject(By.pkg(PKG).text(onText)))
        assertTrue(
            "Bedtime keeps running in the background (D8)",
            isServiceRunning() && isServiceForeground(),
        )

        // Re-grant through the explanation's button, resume: the card returns to "on" and the
        // overlay resumes at the remembered level.
        assertOnScreen(openSettingsText())
        Bedtime.clickAndCaptureSettingsIntent(openSettingsText(), Settings.ACTION_ACCESSIBILITY_SETTINGS)
        Dimming.setServiceEnabled(true)
        Dimming.waitForServiceBound()
        device.pressBack()
        assertOnScreen(onText)
        waitForServiceForeground()
        Dimming.closeCard()
        Dimming.waitForOverlay()
        Thread.sleep(ControlBox.SETTLE_MS)
        val fraction = Dimming.fractionMatching(ControlBox.screenshot(), area) { x, y ->
            Dimming.dimmedPixel(baseline.getPixel(x, y), 3)
        }
        assertTrue("the overlay resumed at the remembered level 3", fraction >= Dimming.FRACTION)
        Log.i(TAG, "(h) revoke and re-grant: nothing crashed, the explanation showed, the overlay resumed")
    }

    // ------------------------------------------------------------------ shared

    private fun waitForServiceForeground() {
        Bedtime.waitFor("the service is in the foreground") { isServiceForeground() }
    }

    /**
     * The explanation strings do not exist yet; ControlBox.stringByName fails with a clear message
     * when one is missing, so these tests compile before the implementation adds them.
     */
    private fun explanationText(): String = ControlBox.stringByName("accessibility_permission_explanation")

    private fun openSettingsText(): String = ControlBox.stringByName("open_accessibility_settings")

    private companion object {
        const val TAG = "BedtimeDimmingTest"
    }
}