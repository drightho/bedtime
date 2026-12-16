package theawesomes.bedtime

import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import theawesomes.bedtime.Bedtime.PKG
import theawesomes.bedtime.Bedtime.device
import theawesomes.bedtime.Bedtime.isServiceForeground
import theawesomes.bedtime.Bedtime.isServiceRunning
import theawesomes.bedtime.Bedtime.waitFor
import theawesomes.bedtime.ControlBox.DIMMING_LABEL
import theawesomes.bedtime.ControlBox.DIMMING_SLIDER
import theawesomes.bedtime.ControlBox.QUIET_LABEL
import theawesomes.bedtime.ControlBox.QUIET_SLIDER
import java.util.Collections

/**
 * Story #125 in a plain connectedDebugAndroidTest (no process death; that is LevelsGatedTest,
 * run by scripts/verify-levels.sh): (a) levels set on the card survive Stop and a launcher open,
 * (d) every change is saved to the SharedPreferences file "bedtime", including each integer
 * step of a drag while the finger is still down.
 */
@RunWith(AndroidJUnit4::class)
class LevelsPersistenceTest {

    @get:Rule
    val rule = createEmptyComposeRule()

    @Before
    fun setUp() {
        Bedtime.stopEverything()
        Bedtime.grantAll()
    }

    @After
    fun tearDown() = Bedtime.stopEverything()

    private fun assertLabels(dimming: Int, quiet: Int) {
        ControlBox.waitForLabel(rule, DIMMING_LABEL, "Dimming $dimming")
        ControlBox.waitForLabel(rule, QUIET_LABEL, "Quiet $quiet")
    }

    /** (a) set 3/4 on the card, Stop, open from the launcher: 3/4 shown and in Levels once the service runs. */
    @Test
    fun setOnCard_stop_launcherOpen_showsSavedLevels() {
        ControlBox.openOn(rule)
        Stored.dragSliderTo(DIMMING_SLIDER, Levels.dimming, 3)
        Stored.dragSliderTo(QUIET_SLIDER, Levels.quiet, 4)
        assertLabels(3, 4)
        device.findObject(By.pkg(PKG).text(Bedtime.stopText)).click()
        waitFor("service stopped by the card's Stop") { !isServiceRunning() }
        waitFor("task removed after Stop", 5_000) { Bedtime.appTasks().isEmpty() }

        ControlBox.openOn(rule)
        assertLabels(3, 4)
        waitFor("service in the foreground") { isServiceForeground() }
        assertEquals("Levels.dimming after the start", 3, Levels.dimming.value)
        assertEquals("Levels.quiet after the start", 4, Levels.quiet.value)
        assertEquals(3, Stored.inMemory(Stored.DIMMING))
        assertEquals(4, Stored.inMemory(Stored.QUIET))
    }

    /**
     * (d) dragging Dimming 10 -> 6 saves every integer step: when the collector sees a level, the
     * prefs already hold it; with the finger still down, bedtime.xml on disk holds 6.
     */
    @Test
    fun dragDimming_savesEveryStep_whileFingerDown() {
        ControlBox.openOn(rule)
        ControlBox.setLevels(10, 10)
        assertLabels(10, 10)
        val r = ControlBox.screenRect(ControlBox.node(rule, DIMMING_SLIDER))
        val y = r.exactCenterY()
        val step = r.width() / 9f / 4f
        val seen = Collections.synchronizedList(mutableListOf<Pair<Int, Int?>>())
        val job = CoroutineScope(Dispatchers.Unconfined).launch {
            Levels.dimming.collect { seen += it to Stored.inMemory(Stored.DIMMING) }
        }
        try {
            var x = r.right - r.width() * 0.04f
            val finger = ControlBox.Finger(x, y)
            try {
                Thread.sleep(100)
                val stopAt = r.left + r.width() * 0.04f
                while (Levels.dimming.value > 6) {
                    assertTrue("drag reached the left end before level 6", x > stopAt)
                    x -= step
                    finger.moveTo(x, y)
                    Thread.sleep(40)
                }
                assertEquals("drag overshot level 6", 6, Levels.dimming.value)
                Thread.sleep(200)
                // Finger still down: the file holds 6.
                Stored.waitOnDisk(Stored.DIMMING, 6)
                val snapshot = seen.toList()
                assertEquals("levels seen while the finger was down", (10 downTo 6).toList(), snapshot.map { it.first })
                snapshot.forEach { (level, stored) ->
                    assertEquals("prefs value when Levels.dimming became $level", level, stored)
                }
            } finally {
                finger.up()
            }
        } finally {
            job.cancel()
        }
        assertEquals(6, Stored.inMemory(Stored.DIMMING))
    }

    /** (d) changes made through the setters are saved too, as the clamped value, for both levels. */
    @Test
    fun setters_saveClampedValues() {
        ControlBox.openOn(rule) // the app has loaded the levels
        Levels.setQuiet(4)
        assertEquals(4, Stored.inMemory(Stored.QUIET))
        Stored.waitOnDisk(Stored.QUIET, 4)
        Levels.setDimming(7)
        assertEquals(7, Stored.inMemory(Stored.DIMMING))
        Stored.waitOnDisk(Stored.DIMMING, 7)
        Levels.setDimming(0)
        assertEquals("setDimming(0) stores the clamped value", 1, Stored.inMemory(Stored.DIMMING))
        Levels.setQuiet(11)
        assertEquals("setQuiet(11) stores the clamped value", 10, Stored.inMemory(Stored.QUIET))
        Stored.waitOnDisk(Stored.DIMMING, 1)
        Stored.waitOnDisk(Stored.QUIET, 10)
        assertLabels(1, 10)
    }
}
