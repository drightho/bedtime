package theawesomes.bedtime

import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import theawesomes.bedtime.Bedtime.PKG
import theawesomes.bedtime.Bedtime.TIMEOUT
import theawesomes.bedtime.Bedtime.device
import theawesomes.bedtime.Bedtime.str
import java.util.regex.Pattern

/**
 * Story #124 (b) on the real flow: after the notification permission is refused, the card holds
 * "Bedtime is on", Stop, the refused-notifications warning with its settings button, and the
 * two sliders. Needs a FRESH install (revoking the permission would kill the process), so it only
 * runs when scripts/verify-controlbox.sh passes `-e bedtimeFreshInstall true`; in a plain
 * connectedDebugAndroidTest it is skipped (the script does not count a skip as a pass).
 */
@RunWith(AndroidJUnit4::class)
class ControlBoxFreshInstallTest {

    @get:Rule
    val rule = createEmptyComposeRule()

    @Before
    fun setUp() {
        assumeTrue(
            "needs a fresh install; run via scripts/verify-controlbox.sh",
            InstrumentationRegistry.getArguments().getString("bedtimeFreshInstall") == "true",
        )
        Bedtime.setOverlayAllowed(true)
    }

    @After
    fun tearDown() = Bedtime.stopEverything()

    @Test
    fun refusedNotifications_warningAndSlidersInsideCard() {
        Bedtime.openFromLauncher()
        // Wait through the rule: it drives Compose's clock, so a splash timed in Compose ends.
        val explanation = By.pkg(PKG).text(str(R.string.notification_permission_explanation))
        rule.waitUntil(TIMEOUT) { device.hasObject(explanation) }
        // #126's pinned order: the notification explanation comes first; the accessibility
        // explanation (the service is already enabled here) is never shown before that step.
        assertFalse(
            "accessibility explanation shown instead of the notification step",
            device.hasObject(By.pkg(PKG).text(str(R.string.accessibility_permission_explanation))),
        )
        device.findObject(By.pkg(PKG).text(str(R.string.continue_label))).click()
        val deny = device.wait(Until.findObject(By.res(Pattern.compile(".*permissioncontroller:id/permission_deny_button"))), TIMEOUT)
        assertNotNull("system permission dialog not shown", deny)
        deny!!.click()

        ControlBox.waitForCard(rule)
        Bedtime.assertOnScreen(str(R.string.notification_refused_warning))
        ControlBox.assertInsideCard(rule, Bedtime.onText)
        ControlBox.assertInsideCard(rule, Bedtime.stopText)
        ControlBox.assertInsideCard(rule, str(R.string.notification_refused_warning))
        ControlBox.assertInsideCard(rule, str(R.string.open_notification_settings))
        assertEquals("number of sliders in the card", 2, ControlBox.slidersInCard(rule).size)
        ControlBox.assertIsLevelSlider(ControlBox.node(rule, ControlBox.DIMMING_SLIDER), "Dimming slider", 10)
        ControlBox.assertIsLevelSlider(ControlBox.node(rule, ControlBox.QUIET_SLIDER), "Quiet slider", 10)
    }
}
