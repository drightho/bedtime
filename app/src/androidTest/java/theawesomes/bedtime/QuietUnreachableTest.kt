package theawesomes.bedtime

import android.content.Context
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import theawesomes.bedtime.ControlBox.QUIET_SLIDER
import theawesomes.bedtime.audio.QuietEffect
import theawesomes.bedtime.audio.QuietState
import theawesomes.bedtime.audio.Reason

/**
 * Story #128 (g): when Bedtime cannot reach the audio it says so instead of silently leaving media
 * at full volume. Decision of 2026-12-18: "cannot be reached" = the effect cannot be created/enabled
 * (Reason.EFFECT) OR the active output is not the built-in speaker / wired headphones (Reason.OUTPUT:
 * Bluetooth, USB, HDMI, cast). The note is ONE persistent Text with test tag "quietNote" below the
 * Quiet slider, only while Bedtime is on; it is gone when Bedtime stops.
 *
 * The emulator cannot produce a failing effect or a Bluetooth output, so both conditions are made
 * with a FakeGainSink (open() = false) and an injected output-type provider ({2,8} = speaker +
 * Bluetooth A2DP). The rule itself is the JVM table in QuietGainTest.
 */
@RunWith(AndroidJUnit4::class)
class QuietUnreachableTest {

    @get:Rule
    val rule = createEmptyComposeRule()

    @Volatile private var outputs: Set<Int> = setOf(2)
    private lateinit var sink: FakeGainSink

    @Before
    fun setUp() {
        Bedtime.stopEverything()
        Bedtime.grantAll()
        sink = FakeGainSink()
        outputs = setOf(2)
        Quiet.install(sink) { _: Context -> outputs }
        ControlBox.setLevels(10, 10)
    }

    @After
    fun tearDown() = Bedtime.stopEverything()

    private val note get() = ControlBox.stringByName("quiet_unreachable")

    private fun noteShown() = ControlBox.hasTag(rule, TAG_QUIET_NOTE)

    private fun assertNoteShownInsideCard() {
        rule.waitUntil(5_000) { noteShown() }
        assertTrue("the note must not be empty", note.isNotBlank())
        ControlBox.assertInsideCard(rule, note)
        // single persistent node
        assertEquals(1, rule.onAllNodes(androidx.compose.ui.test.hasTestTag(TAG_QUIET_NOTE), useUnmergedTree = true)
            .fetchSemanticsNodes().size)
    }

    /** (g) the effect cannot be opened: the note is shown, Bedtime keeps running, no gain was applied. */
    @Test
    fun effectCannotOpen_showsNote_bedtimeKeepsRunning() {
        sink.openResult = false
        ControlBox.openOn(rule)
        waitFor("open() was tried") { sink.openCalls.get() == 1 }
        assertEquals(QuietState.Unreachable(Reason.EFFECT), QuietEffect.state.value)
        assertNoteShownInsideCard()
        assertTrue("Bedtime keeps running", isServiceForeground())
        assertTrue("no gain is applied when open() failed: ${sink.gains}", sink.gains.isEmpty())
        // the slider still works and does not retry open()
        Stored.dragSliderTo(QUIET_SLIDER, Levels.quiet, 5)
        assertEquals(5, Levels.quiet.value)
        assertTrue(noteShown())
        assertEquals("open() is not retried on a level change", 1, sink.openCalls.get())
    }

    /** (g) the active output is not covered (speaker + Bluetooth): note shown, the effect stays open and applied. */
    @Test
    fun outputNotCovered_showsNote_effectStaysOpen() {
        outputs = setOf(2, 8)
        ControlBox.setLevels(10, 4)
        ControlBox.openOn(rule)
        waitFor("effect opened") { sink.openCalls.get() == 1 }
        assertEquals(QuietState.Unreachable(Reason.OUTPUT), QuietEffect.state.value)
        assertNoteShownInsideCard()
        assertTrue("the effect stays open and applied: ${sink.appliedGainDb()}", Quiet.near(sink.appliedGainDb(), Quiet.expectedDb(4)))
        assertTrue("Bedtime keeps running", isServiceForeground())
        Stored.dragSliderTo(QUIET_SLIDER, Levels.quiet, 2)
        Quiet.awaitGain("slider at 2", Quiet.expectedDb(2), tol = Quiet.DB_TOL) { sink.appliedGainDb() }
        assertTrue(noteShown())
    }

    /** (g) a reachable output and a working effect: no note, and none appears later. */
    @Test
    fun reachable_showsNoNote() {
        ControlBox.openOn(rule)
        waitFor("effect opened") { sink.openCalls.get() == 1 }
        Quiet.awaitGain("level 10 applied", 0f, tol = 0.01f) { sink.appliedGainDb() }
        assertEquals(QuietState.Active, QuietEffect.state.value)
        Bedtime.assertStays("no note while reachable", 2_000) { !noteShown() }
    }

    /** (g) the note is cleared at Stop (state Off) and does not come back at the next start when the output is fine. */
    @Test
    fun noteClearedAtStop_andAbsentAtNextReachableStart() {
        outputs = setOf(2, 8)
        ControlBox.openOn(rule)
        waitFor("effect opened") { sink.openCalls.get() == 1 }
        assertNoteShownInsideCard()
        device.findObject(By.pkg(PKG).text(Bedtime.stopText)).click()
        waitFor("service stopped") { !isServiceRunning() }
        assertEquals("state after Stop", QuietState.Off, QuietEffect.state.value)
        waitFor("task removed after Stop", 5_000) { Bedtime.appTasks().isEmpty() }

        outputs = setOf(2)
        ControlBox.openOn(rule)
        waitFor("effect opened again") { sink.openCalls.get() == 2 }
        assertEquals(QuietState.Active, QuietEffect.state.value)
        Bedtime.assertStays("no note after a reachable restart", 1_500) { !noteShown() }
        assertFalse(noteShown())
    }

    /**
     * The real output rule on this emulator: systemOutputTypes() reports exactly the types of the
     * outputs AudioManager lists (whatever they are on this image), so the rule sees real devices.
     */
    @Test
    fun systemOutputTypes_matchesAudioManager() {
        assertEquals(Quiet.realOutputTypes(), QuietEffect.systemOutputTypes(Bedtime.context))
    }
}
