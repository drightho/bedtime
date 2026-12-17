package theawesomes.bedtime

import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import theawesomes.bedtime.Bedtime.PKG
import theawesomes.bedtime.Bedtime.TIMEOUT
import theawesomes.bedtime.Bedtime.assertOnScreen
import theawesomes.bedtime.Bedtime.assertStays
import theawesomes.bedtime.Bedtime.device
import theawesomes.bedtime.Bedtime.foregroundNotifications
import theawesomes.bedtime.Bedtime.isServiceForeground
import theawesomes.bedtime.Bedtime.isServiceRunning
import theawesomes.bedtime.Bedtime.mainActivityOpen
import theawesomes.bedtime.Bedtime.str
import theawesomes.bedtime.Bedtime.waitFor
import java.util.regex.Pattern

/**
 * Story #123 (g) on API 37, and (f). #126: the accessibility explanation replaces the old
 * "Display over other apps" step, with the order pinned: notification explanation first.
 * Needs a FRESH install (POST_NOTIFICATIONS never asked,
 * not granted), so it only runs when scripts/verify-service.sh passes
 * `-e bedtimeFreshInstall true`; under connectedDebugAndroidTest (installed with -g) it is
 * skipped, and the script does not count a skip as a pass. One test per fresh install.
 */
@RunWith(AndroidJUnit4::class)
class FirstOpenNotificationTest {

    private val effect = FakeEffect()
    private val allowButton = dialogButton("permission_allow_button")
    private val denyButton = dialogButton("permission_deny_button")

    private fun dialogButton(id: String): BySelector =
        By.res(Pattern.compile(".*permissioncontroller:id/$id"))

    @Before
    fun setUp() {
        assumeTrue(
            "needs a fresh install; run via scripts/verify-service.sh",
            InstrumentationRegistry.getArguments().getString("bedtimeFreshInstall") == "true",
        )
        Effects.registered += effect
    }

    @After
    fun tearDown() = Bedtime.stopEverything()

    /** Explanation first (no system dialog yet), then Continue shows the system dialog. */
    private fun explanationThenDialog() {
        assertOnScreen(str(R.string.notification_permission_explanation))
        assertFalse("system dialog shown before the explanation", device.hasObject(allowButton))
        assertEquals("Continue", str(R.string.continue_label))
        device.findObject(By.pkg(PKG).text(str(R.string.continue_label))).click()
        assertNotNull("system permission dialog not shown", device.wait(Until.findObject(denyButton), TIMEOUT))
    }

    /** (g) grant -> (a). Both permissions missing: the notification prompt comes first, then #126's accessibility step. */
    @Test
    fun firstOpen_grant_leadsToOn() {
        Bedtime.setOverlayAllowed(false)
        Bedtime.openFromLauncher()
        // #126's pinned order: the notification explanation comes first; the accessibility
        // explanation is not shown before the notification step is done.
        assertFalse(
            "accessibility explanation shown before the notification step",
            device.hasObject(By.pkg(PKG).text(str(R.string.accessibility_permission_explanation))),
        )
        explanationThenDialog()
        device.findObject(allowButton).click()

        // Then the accessibility explanation, in the old overlay slot.
        assertOnScreen(str(R.string.accessibility_permission_explanation))
        assertStays("no service without the accessibility permission") { !isServiceRunning() }
        Bedtime.clickAndCaptureSettingsIntent(
            str(R.string.open_accessibility_settings), Settings.ACTION_ACCESSIBILITY_SETTINGS,
        )
        Bedtime.setOverlayAllowed(true)
        device.pressBack()

        assertOnScreen(Bedtime.onText)
        assertOnScreen(Bedtime.stopText)
        waitFor("service in the foreground") { isServiceForeground() }
        waitFor("one foreground notification") { foregroundNotifications().size == 1 }
        assertFalse(device.hasObject(By.pkg(PKG).text(str(R.string.notification_refused_warning))))
    }

    /** (g) refuse -> (f); Stop works as in (d); no second prompt; settings button; later grant. */
    @Test
    fun firstOpen_refuse_leadsToWarning_stopWorks_noAskAgain() {
        Bedtime.setOverlayAllowed(true)
        Bedtime.openFromLauncher()
        explanationThenDialog()
        device.findObject(denyButton).click()

        // (f): Bedtime is on anyway, with the warning and the settings button.
        assertOnScreen(Bedtime.onText)
        assertOnScreen(Bedtime.stopText)
        assertOnScreen(str(R.string.notification_refused_warning))
        assertOnScreen(str(R.string.open_notification_settings))
        waitFor("service in the foreground despite the refusal") { isServiceForeground() }
        assertEquals(1, effect.applied.get())

        // Its Stop works as in (d).
        device.findObject(By.pkg(PKG).text(Bedtime.stopText)).click()
        waitFor("remove called") { effect.removed.get() == 1 }
        waitFor("service stopped") { !isServiceRunning() }
        waitFor("task removed (finishAndRemoveTask)", 5_000) { Bedtime.appTasks().isEmpty() }
        assertStays("does not start again by itself") { !isServiceRunning() && !mainActivityOpen() }

        // Later opens go straight to (f): no explanation, no dialog.
        Bedtime.openFromLauncher()
        assertOnScreen(str(R.string.notification_refused_warning))
        assertStays("asked again (explanation or system dialog on a later open)") {
            !device.hasObject(By.pkg(PKG).text(str(R.string.notification_permission_explanation))) &&
                !device.hasObject(denyButton)
        }
        waitFor("service in the foreground") { isServiceForeground() }

        // The button opens the app's notification settings; a grant there removes the warning on resume.
        val intent = Bedtime.clickAndCaptureSettingsIntent(
            str(R.string.open_notification_settings), Settings.ACTION_APP_NOTIFICATION_SETTINGS,
        )
        assertEquals(PKG, intent.getStringExtra(Settings.EXTRA_APP_PACKAGE))
        Bedtime.assertSettingsPageNamesBedtime()
        Bedtime.grantNotifications()
        device.pressBack()
        assertOnScreen(Bedtime.onText)
        assertTrue(
            "warning still shown after granting",
            device.wait(Until.gone(By.pkg(PKG).text(str(R.string.notification_refused_warning))), TIMEOUT),
        )
    }
}
