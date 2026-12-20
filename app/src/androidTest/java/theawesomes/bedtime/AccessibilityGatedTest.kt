package theawesomes.bedtime

import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import theawesomes.bedtime.Bedtime.assertOnScreen
import theawesomes.bedtime.Bedtime.device
import theawesomes.bedtime.Bedtime.isServiceRunning
import theawesomes.bedtime.Bedtime.onText
import theawesomes.bedtime.Bedtime.openFromLauncher

/**
 * Story #139 steps that need a fresh process, run by scripts/verify-accessibility.sh with
 * `-e bedtimeAccessibility true`, one method per `am instrument` run; skipped in a plain
 * connectedDebugAndroidTest (the script does not count a skip as a pass).
 *
 * `am instrument` restarts the app process, so these methods never assume the service is
 * enabled when they start: the script has already driven the app (host-side adb steps) and the
 * methods wait until the setting is stably gone. The steps that must NOT go through an
 * instrumentation start (a plain kill, install -r) are checked host-side by the script.
 *
 * No Compose test rule here (see LevelsGatedTest).
 */
@RunWith(AndroidJUnit4::class)
class AccessibilityGatedTest {

    private val args get() = InstrumentationRegistry.getArguments()

    @Before
    fun setUp() {
        assumeTrue(
            "needs a fresh process and adb steps; run via scripts/verify-accessibility.sh",
            args.getString("bedtimeAccessibility") == "true",
        )
        Bedtime.grantNotifications()
    }

    @After
    fun tearDown() {
        Dimming.setServiceEnabled(false)
        Bedtime.stopEverything()
    }

    private fun assertNeitherExplanationNorNote() {
        assertFalse(A11y.onScreen(A11y.EXPLANATION))
        assertFalse(A11y.onScreen(A11y.NOTE))
    }

    /**
     * (b2) The script has opened the app with the service enabled (the flag is persisted) and
     * force-stopped it. The service is gone: the note above the explanation above the button, the
     * service does not start, again on a second open; enabling it and resuming returns to "on".
     */
    @Test
    fun afterForceStop_showsNoteAboveExplanation_serviceStaysOff_thenEnableReturnsOn() {
        A11y.waitServiceStablyGone()
        openFromLauncher()
        assertOnScreen(A11y.NOTE)
        assertOnScreen(A11y.EXPLANATION)
        assertOnScreen(A11y.OPEN_SETTINGS)
        A11y.assertNoteAboveExplanationAboveButton()
        Bedtime.assertStays("the service must not start while it is off") { !isServiceRunning() }
        assertFalse(device.hasObject(androidx.test.uiautomator.By.pkg(Bedtime.PKG).text(onText)))

        // Opened again (Home, then the launcher): the note is shown both times.
        device.pressHome()
        openFromLauncher()
        assertOnScreen(A11y.NOTE)
        A11y.assertNoteAboveExplanationAboveButton()

        // The user enables the service and comes back: "on", the note and the explanation are gone.
        Bedtime.clickAndCaptureSettingsIntent(A11y.OPEN_SETTINGS, Settings.ACTION_ACCESSIBILITY_SETTINGS)
        Dimming.setServiceEnabled(true)
        Dimming.waitForServiceBound()
        device.pressBack()
        assertOnScreen(onText)
        Bedtime.waitFor("the note is gone once on") { !A11y.onScreen(A11y.NOTE) }
        assertNeitherExplanationNorNote()
    }

    /**
     * (b2) A user who deliberately disables the service also gets the note: the flag is set
     * (seeded, as if the app had seen the service enabled), the setting lacks the service.
     */
    @Test
    fun deliberatelyDisabled_showsTheNote() {
        A11y.seedWasEnabled()
        Dimming.setServiceEnabled(false)
        A11y.waitServiceStablyGone()
        openFromLauncher()
        assertOnScreen(A11y.NOTE)
        assertOnScreen(A11y.OPEN_SETTINGS)
        assertFalse(isServiceRunning())
    }

    /**
     * (b3) After `pm clear` and after a fresh install (the script did it): the first-time
     * explanation shows without the note, and never gains it over repeated resumes.
     * passes now (guard): the first-time screen exists today.
     */
    @Test
    fun firstStart_showsExplanationWithoutNote_overRepeatedResumes() {
        A11y.waitServiceStablyGone()
        assertEquals("the app data was wiped: no accessibility_was_enabled flag", false,
            Stored.prefs().getBoolean(A11y.WAS_ENABLED_KEY, false))
        openFromLauncher()
        assertOnScreen(A11y.EXPLANATION)
        assertOnScreen(A11y.OPEN_SETTINGS)
        A11y.assertNoNoteFor()
        repeat(3) {
            device.pressHome()
            openFromLauncher()
            assertOnScreen(A11y.EXPLANATION)
            A11y.assertNoNoteFor(1_000)
        }
        assertFalse("the service must not start without the permission", isServiceRunning())
        assertTrue("the flag stays false while the service was never enabled",
            !Stored.prefs().getBoolean(A11y.WAS_ENABLED_KEY, false))
    }
}
