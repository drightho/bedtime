package theawesomes.bedtime

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import theawesomes.bedtime.Bedtime.PKG
import theawesomes.bedtime.Bedtime.context
import theawesomes.bedtime.Bedtime.device
import theawesomes.bedtime.Bedtime.isServiceForeground
import theawesomes.bedtime.Bedtime.isServiceRunning
import theawesomes.bedtime.Bedtime.waitFor

/**
 * Story #125 steps that need a fresh app process, a force-stop, `pm clear`, a (re)install or a
 * seeded prefs file. They only run when scripts/verify-levels.sh passes `-e bedtimeLevels true`,
 * one method per `am instrument` run (so each starts in a fresh process); in a plain
 * connectedDebugAndroidTest they are skipped (the script does not count a skip as a pass).
 *
 * No Compose test rule here: it would drive the app's compositions with a virtual clock.
 * The tests never call a Levels setter before the app has loaded the levels.
 *
 * Arguments: setDimming/setQuiet (default 3/4), expectDimming/expectQuiet (default 3/4),
 * storedDimming/storedQuiet (a number, "missing" or "string:<text>"), storedCorrupt (true/false).
 */
@RunWith(AndroidJUnit4::class)
class LevelsGatedTest {

    private val args get() = InstrumentationRegistry.getArguments()
    private fun intArg(name: String, default: Int) = args.getString(name)?.toInt() ?: default

    @Before
    fun setUp() {
        assumeTrue(
            "needs a fresh process and adb steps; run via scripts/verify-levels.sh",
            args.getString("bedtimeLevels") == "true",
        )
        Bedtime.grantAll()
    }

    @After
    fun tearDown() = Bedtime.stopEverything()

    private fun openFromLauncherNoWait() {
        context.startActivity(
            context.packageManager.getLaunchIntentForPackage(PKG)!!
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
        )
    }

    /** Opens from the launcher; the card shows [d]/[q] (never 10 on the way unless expected), and Levels too once the service runs. */
    private fun assertLauncherOpenShows(d: Int, q: Int) {
        assertFalse("Bedtime is already running before the open", isServiceRunning())
        openFromLauncherNoWait()
        Stored.awaitLabelsNever10(d, q)
        waitFor("service in the foreground") { isServiceForeground() }
        assertEquals("Levels.dimming once the service has started", d, Levels.dimming.value)
        assertEquals("Levels.quiet once the service has started", q, Levels.quiet.value)
        Bedtime.assertStays("the card keeps showing the levels", 1_000) {
            device.hasObject(By.pkg(PKG).text("Dimming $d")) && device.hasObject(By.pkg(PKG).text("Quiet $q"))
        }
    }

    /** Sets the levels on the card (like a user), waits until they are on disk, then presses Stop. */
    @Test
    fun setOnCard_thenStop() {
        val d = intArg("setDimming", 3)
        val q = intArg("setQuiet", 4)
        Bedtime.openFromLauncher()
        Bedtime.assertOnScreen(Bedtime.onText)
        waitFor("service in the foreground") { isServiceForeground() }
        Stored.dragSliderTo(ControlBox.DIMMING_SLIDER, Levels.dimming, d)
        Stored.dragSliderTo(ControlBox.QUIET_SLIDER, Levels.quiet, q)
        Bedtime.assertOnScreen("Dimming $d")
        Bedtime.assertOnScreen("Quiet $q")
        Stored.waitOnDisk(Stored.DIMMING, d)
        Stored.waitOnDisk(Stored.QUIET, q)
        device.findObject(By.pkg(PKG).text(Bedtime.stopText)).click()
        waitFor("service stopped by the card's Stop") { !isServiceRunning() }
    }

    /** (a)(b)(c)(d) a launcher open in a fresh process shows the expected (saved or default) levels. */
    @Test
    fun launcherOpen_showsStoredLevels() {
        assertLauncherOpenShows(intArg("expectDimming", 3), intArg("expectQuiet", 4))
    }

    /** (c) a seeded missing / wrong-type / out-of-range value or a corrupt file gives 10 for that level. */
    @Test
    fun storedValues_fallBackTo10() {
        // Seeded first, before anything in this process opens the "bedtime" prefs or loads Levels.
        Stored.seed(
            dimming = args.getString("storedDimming") ?: "missing",
            quiet = args.getString("storedQuiet") ?: "missing",
            corrupt = args.getString("storedCorrupt") == "true",
        )
        assertLauncherOpenShows(intArg("expectDimming", 10), intArg("expectQuiet", 10))
    }
}
