package theawesomes.bedtime

import android.content.Intent
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import theawesomes.bedtime.Bedtime.PKG
import theawesomes.bedtime.Bedtime.TIMEOUT
import theawesomes.bedtime.Bedtime.context
import theawesomes.bedtime.Bedtime.device
import theawesomes.bedtime.Bedtime.onText
import theawesomes.bedtime.Bedtime.str

/**
 * Story #124 (g): a launcher open that creates MainActivity (first start, after the card was
 * closed by a tap outside or Back, after Stop) shows the splash "Bedtime" for 0.5-2 s, then
 * #123's flow. A notification tap never shows it; neither does bringing back a card left open
 * with Home. Black-box with UiAutomator polling (~every 20-60 ms) and deliberately WITHOUT a
 * Compose test rule: while a Compose test rule is active it drives every composition in the
 * process with its virtual clock, which would freeze or skip a splash timed in Compose. The
 * card's content is checked by ControlBoxTest. Runs in a plain connectedDebugAndroidTest.
 */
@RunWith(AndroidJUnit4::class)
class SplashTest {

    private val appName get() = str(R.string.app_name)
    private val splashText get() = By.pkg(PKG).text(appName) // exact "Bedtime", not "Bedtime is on"

    /** Texts of the screens that may follow the splash (the card, or the permission explanations). */
    private val afterSplash get() = listOf(
        onText,
        str(R.string.accessibility_permission_explanation),
        str(R.string.notification_permission_explanation),
    )

    private fun afterSplashShown() = afterSplash.any { device.hasObject(By.pkg(PKG).text(it)) }

    @Before
    fun setUp() {
        Bedtime.stopEverything()
        Bedtime.grantAll()
    }

    @After
    fun tearDown() = Bedtime.stopEverything()

    private fun launcherIntent() = context.packageManager.getLaunchIntentForPackage(PKG)!!
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)

    /**
     * Runs [block] with UiAutomator's wait for an idle screen turned off, so each query reads the
     * screen at once. By default every query first waits for 500 ms without any accessibility
     * event in the whole system, which can take longer than the 1 s splash (story #125 testing).
     */
    private fun <T> withoutIdleWait(block: () -> T): T {
        val config = Configurator.getInstance()
        val previous = config.waitForIdleTimeout
        config.waitForIdleTimeout = 0
        try {
            return block()
        } finally {
            config.waitForIdleTimeout = previous
        }
    }

    /**
     * Runs [open] and measures the splash: it must appear, stay 0.5-2 s with nothing of the next
     * screen at the same time, and then give way to [next].
     */
    private fun assertSplashThen(next: String, open: () -> Unit) {
        val start = SystemClock.uptimeMillis()
        open()
        var first = -1L
        var gone = -1L
        withoutIdleWait {
            while (SystemClock.uptimeMillis() - start < 8_000) {
                val seen = device.hasObject(splashText)
                val now = SystemClock.uptimeMillis()
                if (seen) {
                    if (first < 0) first = now
                    // Splash, next screen, splash again: both shown at once (a single pair of queries
                    // would race with the switch from the splash to the next screen).
                    assertFalse(
                        "the next screen is shown together with the splash",
                        afterSplashShown() && device.hasObject(splashText),
                    )
                } else if (first >= 0) {
                    gone = now
                    break
                }
                Thread.sleep(20)
            }
        }
        if (first < 0) fail("no splash \"$appName\" within 8 s of the launcher open")
        if (gone < 0) fail("the splash was still shown 8 s after the launcher open")
        val ms = gone - first
        assertTrue("splash shown for ${ms}ms, expected 500-2000ms", ms in 500..2000)
        Bedtime.assertOnScreen(next)
    }

    /** Runs [open] and checks that the card comes with no splash at any time. */
    private fun assertNoSplash(open: () -> Unit) {
        open()
        val end = SystemClock.uptimeMillis() + TIMEOUT
        withoutIdleWait {
            while (SystemClock.uptimeMillis() < end) {
                assertFalse("splash \"$appName\" shown", device.hasObject(splashText))
                if (device.hasObject(By.pkg(PKG).text(onText))) break
                Thread.sleep(20)
            }
        }
        Bedtime.assertOnScreen(onText)
        Bedtime.assertOnScreen(Bedtime.stopText)
        assertFalse("splash \"$appName\" shown", device.hasObject(splashText))
    }

    /** Opens Bedtime from the launcher (splash not measured here) and waits for the "on" card. */
    private fun openOn() {
        Bedtime.openFromLauncher()
        Bedtime.assertOnScreen(onText)
        Bedtime.waitFor("service in the foreground") { Bedtime.isServiceForeground() }
    }

    private fun openOnAndClose(close: () -> Unit) {
        openOn()
        close()
    }

    /** (g) first launcher open (Bedtime stopped, no task): splash, then the card. */
    @Test
    fun launcherOpen_firstStart_showsSplash_thenCard() {
        assertSplashThen(onText) { context.startActivity(launcherIntent()) }
        Bedtime.assertOnScreen(Bedtime.stopText)
    }

    /** (g) launcher open after the card was closed while Bedtime runs: splash again (twice). */
    @Test
    fun launcherOpen_afterCardClosed_whileRunning_showsSplash() {
        openOnAndClose { ControlBox.closeWithBack() }
        assertTrue(Bedtime.isServiceForeground())
        assertSplashThen(onText) { context.startActivity(launcherIntent()) }
        ControlBox.closeWithBack()
        assertSplashThen(onText) { context.startActivity(launcherIntent()) }
        Bedtime.assertOnScreen(Bedtime.stopText)
    }

    /** (g) launcher open after Stop: splash again. */
    @Test
    fun launcherOpen_afterStop_showsSplash() {
        openOn()
        device.findObject(By.pkg(PKG).text(Bedtime.stopText)).click()
        Bedtime.waitFor("service stopped") { !Bedtime.isServiceRunning() }
        Bedtime.waitFor("task removed", 5_000) { Bedtime.appTasks().isEmpty() }
        assertSplashThen(onText) { context.startActivity(launcherIntent()) }
    }

    /** (g) splash, then the permission flow: without the accessibility service (#126) its explanation. */
    @Test
    fun launcherOpen_withoutOverlay_showsSplash_thenOverlayExplanation() {
        Bedtime.setOverlayAllowed(false)
        val explanation = str(R.string.accessibility_permission_explanation)
        assertSplashThen(explanation) { context.startActivity(launcherIntent()) }
        Bedtime.assertOnScreen(str(R.string.open_accessibility_settings))
        assertFalse(Bedtime.isServiceRunning())
    }

    /** (g) notification tap after the card was closed: the card, no splash. */
    @Test
    fun notificationTap_afterCardClosed_noSplash() {
        openOnAndClose { ControlBox.closeWithBack() }
        assertNoSplash { Bedtime.openShadeAndFindNotification().click() }
    }

    /** (g) notification tap with the card left open by Home (Bedtime in the background): no splash. */
    @Test
    fun notificationTap_afterHome_noSplash() {
        openOnAndClose { device.pressHome() }
        assertTrue("Bedtime still in front after Home", device.wait(Until.gone(By.pkg(PKG).depth(0)), TIMEOUT))
        assertNoSplash { Bedtime.openShadeAndFindNotification().click() }
    }

    /** (g) user decision: a card left open with Home and brought back from the launcher shows no splash. */
    @Test
    fun launcherOpen_afterHome_cardAsItWas_noSplash() {
        openOnAndClose { device.pressHome() }
        assertTrue("Bedtime still in front after Home", device.wait(Until.gone(By.pkg(PKG).depth(0)), TIMEOUT))
        assertNoSplash { context.startActivity(launcherIntent()) }
        assertNotNull(device.wait(Until.findObject(By.pkg(PKG).text(onText)), TIMEOUT))
    }
}
