package theawesomes.bedtime

import android.os.SystemClock
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import theawesomes.bedtime.Bedtime.isServiceForeground
import theawesomes.bedtime.Bedtime.waitFor
import theawesomes.bedtime.ControlBox.QUIET_SLIDER

/**
 * Story #128 (d): changing Quiet during playback changes the volume within about 1 s, without
 * stopping or restarting the playback.
 *
 * Design assumption (the tester's call, per Decision 3): the band is 0 < latency <= 2 s, from
 * Levels.setQuiet(target) (what the slider calls) until the gain read back from the live effect is
 * within 0.5 dB of the target. There is NO lower bound: unlike #124's splash timer, an immediate
 * change is the ideal here. "No stop/restart" = the same effect instance (open() count stays 1,
 * close() count stays 0) and the foreground service keeps running.
 *
 * PROXY: this measures the effect parameter, not audio. Gaps and clicks are not detectable on the
 * -no-audio emulator; the smoothness of an in-place gain change rests on #127's real-device run.
 */
@RunWith(AndroidJUnit4::class)
class QuietLatencyTest {

    @get:Rule
    val rule = createEmptyComposeRule()

    private lateinit var sink: FakeGainSink

    @Before
    fun setUp() {
        Bedtime.stopEverything()
        Bedtime.grantAll()
        sink = FakeGainSink()
        Quiet.install(sink)
        ControlBox.setLevels(10, 10)
        ControlBox.openOn(rule)
        waitFor("effect opened") { sink.openCalls.get() == 1 }
    }

    @After
    fun tearDown() = Bedtime.stopEverything()

    private fun change(from: Int, to: Int) {
        Levels.setQuiet(from)
        Quiet.awaitGain("level $from", Quiet.expectedDb(from), tol = Quiet.DB_TOL) { sink.appliedGainDb() }
        val before = SystemClock.elapsedRealtime()
        Levels.setQuiet(to)
        val ms = Quiet.awaitGain("level $from -> $to", Quiet.expectedDb(to), timeoutMs = 2_000, tol = 0.5f) { sink.appliedGainDb() }
        val total = SystemClock.elapsedRealtime() - before
        assertTrue("$from -> $to took ${ms}ms (measured ${total}ms), over the 2 s band", total <= 2_000)
        assertTrue("service still in the foreground after $from -> $to", isServiceForeground())
        assertEquals("same effect, never re-opened ($from -> $to)", 1, sink.openCalls.get())
        assertEquals("never closed ($from -> $to)", 0, sink.closeCalls.get())
    }

    @Test
    fun level10to1_withinBand_noRestart() = change(10, 1)

    @Test
    fun level1to5_withinBand_noRestart() = change(1, 5)

    @Test
    fun level5to10_withinBand_noRestart() = change(5, 10)

    /** Through the real slider: dragged 10 -> 2, every level passed is applied and the effect is never re-created. */
    @Test
    fun dragSlider_appliesEachLevel_withoutRestart() {
        Stored.dragSliderTo(QUIET_SLIDER, Levels.quiet, 2)
        Quiet.awaitGain("slider at 2", Quiet.expectedDb(2), timeoutMs = 2_000, tol = Quiet.DB_TOL) { sink.appliedGainDb() }
        assertTrue("service still running", isServiceForeground())
        assertEquals(1, sink.openCalls.get())
        assertEquals(0, sink.closeCalls.get())
        assertTrue("setGainDb was called for the dragged levels: ${sink.gains}", sink.gains.size >= 2)
    }
}
