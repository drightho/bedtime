package theawesomes.bedtime

import android.content.pm.PackageManager
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
import theawesomes.bedtime.audio.DynamicsGainSink
import theawesomes.bedtime.audio.QuietEffect
import theawesomes.bedtime.audio.QuietState

/**
 * Story #128 (a), (b) on device, (c), (e), (f), and the real-effect smoke test, on the headless
 * -no-audio emulator Medium_Phone_API_37.0.
 *
 * WHAT THESE TESTS PROVE, HONESTLY: the emulator has no audio output to measure, so loudness is NOT
 * measured here. The user decided (2026-12-18) that proxies are an acceptable meaning of "automated
 * test" for (a), (c), (f) and the audible part of (d): (1) the gain function, exactly (QuietGainTest);
 * (2) the gain read back from the sink, i.e. what was applied to the output mix; (3) no stream
 * volume or ringer setting was changed. The loudness evidence remains the #127 real-device
 * measurement (TCL 9469X, API 35: -21.4 dB for a -20 dB DynamicsProcessing on YouTube Music, session 0).
 *
 * All tests but [realDynamicsSink_openSetReadClose] use a [FakeGainSink] through
 * QuietEffect(fake, ...) and must never be skipped.
 */
@RunWith(AndroidJUnit4::class)
class QuietEffectTest {

    @get:Rule
    val rule = createEmptyComposeRule()

    private lateinit var sink: FakeGainSink

    @Before
    fun setUp() {
        Bedtime.stopEverything()
        Bedtime.grantAll()
        sink = FakeGainSink()
        Quiet.install(sink)
    }

    @After
    fun tearDown() = Bedtime.stopEverything()

    private fun startOn() = ControlBox.openOn(rule)

    private fun readBack() = sink.appliedGainDb()

    // ------------------------------------------------------------------ manifest

    /** The real effect needs MODIFY_AUDIO_SETTINGS (a normal permission); static check of the main manifest is in verify-quiet.sh. */
    @Test
    fun modifyAudioSettings_isRequestedByBedtime() {
        val info = Bedtime.context.packageManager.getPackageInfo(PKG, PackageManager.GET_PERMISSIONS)
        assertTrue("MODIFY_AUDIO_SETTINGS is not requested: ${info.requestedPermissions?.toList()}",
            info.requestedPermissions.orEmpty().contains("android.permission.MODIFY_AUDIO_SETTINGS"))
    }

    // ------------------------------------------------------------------ start applies the saved level

    /** (b) at start the effect is opened once and set to the saved Quiet level. */
    @Test
    fun start_opensEffectOnce_atTheSavedLevel() {
        ControlBox.setLevels(10, 4)
        startOn()
        waitFor("effect opened") { sink.openCalls.get() == 1 }
        Quiet.awaitGain("level 4 at start", Quiet.expectedDb(4)) { readBack() }
        assertTrue("sink gain ${readBack()} for level 4", Quiet.near(readBack(), Quiet.expectedDb(4)))
        assertTrue("QuietEffect.appliedGainDb() ${QuietEffect.appliedGainDb()}", Quiet.near(QuietEffect.appliedGainDb(), Quiet.expectedDb(4)))
        assertEquals(QuietState.Active, QuietEffect.state.value)
        assertEquals("open() is called once per start", 1, sink.openCalls.get())
    }

    // ------------------------------------------------------------------ (a)

    /**
     * (a) at level 10 the effective gain is 0 dB: the effect is open at 0 dB, or absent. Passes with
     * the stub (guard) for the "absent" form; [levelBackTo10_returnsToZeroDb] needs the real feature.
     */
    @Test
    fun level10_effectiveGainIsZeroDb() {
        ControlBox.setLevels(10, 10)
        startOn()
        Thread.sleep(500)
        val g = readBack()
        assertTrue("at level 10 the gain must be 0 dB or the effect absent, was $g", g == null || Math.abs(g) < 0.01f)
    }

    /** (a) going back to level 10 restores 0 dB (gain 1.0) on the live effect. */
    @Test
    fun levelBackTo10_returnsToZeroDb() {
        ControlBox.setLevels(10, 10)
        startOn()
        waitFor("effect opened") { sink.openCalls.get() == 1 }
        Levels.setQuiet(1)
        Quiet.awaitGain("level 1", Quiet.expectedDb(1)) { readBack() }
        Levels.setQuiet(10)
        Quiet.awaitGain("level 10", 0f, tol = 0.01f) { readBack() }
        assertEquals(1, sink.openCalls.get())
    }

    // ------------------------------------------------------------------ (b)

    /** (b) every level 1..10 sets 20 log10(0.1 L) dB on the live effect, without re-opening it. */
    @Test
    fun everyLevel_setsItsGain_onTheSameEffect() {
        ControlBox.setLevels(10, 10)
        startOn()
        waitFor("effect opened") { sink.openCalls.get() == 1 }
        for (l in (9 downTo 1) + (2..10)) {
            Levels.setQuiet(l)
            Quiet.awaitGain("level $l", Quiet.expectedDb(l), tol = Quiet.DB_TOL) { readBack() }
        }
        assertEquals("the effect is never re-opened on a level change", 1, sink.openCalls.get())
        assertEquals("the effect is not closed while Bedtime runs", 0, sink.closeCalls.get())
    }

    // ------------------------------------------------------------------ (c)

    /**
     * (c) with the system music volume at its lowest step the effect is still active and applies
     * -20 dB at level 1, and Bedtime leaves the music volume where it was. PROXY: this does not
     * prove the sound is quieter than the lowest step (no audio output here); that is the #127
     * real-device measurement.
     */
    @Test
    fun atLowestMusicVolume_effectStaysActive_minus20dB() {
        val am = Quiet.audioManager()
        val music = android.media.AudioManager.STREAM_MUSIC
        val original = am.getStreamVolume(music)
        try {
            am.setStreamVolume(music, am.getStreamMinVolume(music), 0)
            assertEquals("precondition: music at its minimum", am.getStreamMinVolume(music), am.getStreamVolume(music))
            val before = Quiet.streamSnapshot()
            ControlBox.setLevels(10, 1)
            startOn()
            Quiet.awaitGain("level 1 at lowest music volume", -20f, tol = 0.05f) { readBack() }
            assertEquals(QuietState.Active, QuietEffect.state.value)
            Quiet.assertSnapshotUnchanged("while the effect runs at the lowest music step", before)
        } finally {
            am.setStreamVolume(music, original, 0)
        }
    }

    // ------------------------------------------------------------------ (e)

    /**
     * (e, revised by Decision 8) Bedtime does not change any system volume setting: every stream
     * volume, the music mute state and the ringer mode are the same before, while sweeping all
     * levels, and after Stop. Deliberately NO assertion about alarm/ringtone/notification being
     * attenuated or spared (the session-0 effect hits them; measured on a real device in #127).
     */
    @Test
    fun streamVolumesAndRingerMode_unchanged_beforeDuringAfter() {
        val before = Quiet.streamSnapshot()
        ControlBox.setLevels(10, 10)
        startOn()
        waitFor("effect opened (the feature ran)") { sink.openCalls.get() == 1 }
        Quiet.assertSnapshotUnchanged("after start", before)
        for (l in listOf(1, 5, 10, 3, 1)) {
            Levels.setQuiet(l)
            Quiet.awaitGain("level $l", Quiet.expectedDb(l)) { readBack() }
            Quiet.assertSnapshotUnchanged("at Quiet level $l", before)
        }
        device.findObject(By.pkg(PKG).text(Bedtime.stopText)).click()
        waitFor("service stopped") { !isServiceRunning() }
        Quiet.assertSnapshotUnchanged("after Stop", before)
    }

    // ------------------------------------------------------------------ (f) restore on stop

    private fun assertRestored(how: String) {
        waitFor("service stopped by $how") { !isServiceRunning() }
        Quiet.assertTrueEventually("sink gain is null after $how") { readBack() == null }
        assertNull("QuietEffect.appliedGainDb() after $how", QuietEffect.appliedGainDb())
        assertEquals("state after $how", QuietState.Off, QuietEffect.state.value)
        assertTrue("sink closed after $how", sink.closeCalls.get() >= 1)
    }

    private fun startAtLevel1() {
        ControlBox.setLevels(10, 1)
        startOn()
        Quiet.awaitGain("level 1 before stop", -20f, tol = 0.05f) { readBack() }
        assertEquals(QuietState.Active, QuietEffect.state.value)
    }

    /**
     * (f) PROXY: after stopping, the effect is released (read-back null, state Off). Original
     * loudness itself is not measurable here. Force-stop (process death) is not testable in-process,
     * the instrumentation dies with it; the system then releases the dead process's effects.
     */
    @Test
    fun stopIntent_releasesEffect() {
        startAtLevel1()
        Quiet.stopByIntent()
        assertRestored("the stop intent")
    }

    @Test
    fun cardStopButton_releasesEffect() {
        startAtLevel1()
        device.findObject(By.pkg(PKG).text(Bedtime.stopText)).click()
        assertRestored("the card's Stop button")
    }

    /**
     * Taps the Stop action of Bedtime's notification in the shade. The shared helper expands the
     * collapsed notification (API 37: no expand_button) with a swipe, which occasionally does not
     * take; on such a miss close the shade, reopen it and try again (up to 3 attempts). The test's
     * assertion (the tap really releases the effect) is unchanged and made by [assertRestored].
     */
    private fun tapStopInShade() {
        var last: AssertionError? = null
        repeat(3) {
            try {
                Bedtime.findStopActionInShade(Bedtime.openShadeAndFindNotification()).click()
                return
            } catch (e: AssertionError) {
                last = e
                Bedtime.closeShade()
            }
        }
        throw last!!
    }

    @Test
    fun notificationStop_releasesEffect() {
        startAtLevel1()
        device.pressHome()
        tapStopInShade()
        assertRestored("the notification's Stop action")
        Bedtime.closeShade()
    }

    @Test
    fun serviceDestroy_releasesEffect() {
        startAtLevel1()
        Quiet.stopByDestroy()
        assertRestored("stopService (onDestroy)")
    }

    /** (f) a second start/stop cycle works and re-applies the level in force at that time. */
    @Test
    fun secondCycle_reappliesCurrentLevel_andReleasesAgain() {
        startAtLevel1()
        Quiet.stopByIntent()
        assertRestored("the first stop")
        waitFor("task removed after Stop", 5_000) { Bedtime.appTasks().isEmpty() }
        Levels.setQuiet(3)
        startOn()
        Quiet.awaitGain("level 3 after restart", Quiet.expectedDb(3), tol = Quiet.DB_TOL) { readBack() }
        assertEquals("second start opens again", 2, sink.openCalls.get())
        assertEquals(QuietState.Active, QuietEffect.state.value)
        Quiet.stopByIntent()
        assertRestored("the second stop")
        assertEquals("one close per open", 2, sink.closeCalls.get())
    }

    // ------------------------------------------------------------------ slider -> effect, end to end

    /** (b)/(d) the real Quiet slider drives the effect: dragged to 3, the live gain is 20 log10(0.3). */
    @Test
    fun dragQuietSlider_setsEffectGain() {
        ControlBox.setLevels(10, 10)
        startOn()
        waitFor("effect opened") { sink.openCalls.get() == 1 }
        Stored.dragSliderTo(QUIET_SLIDER, Levels.quiet, 3)
        Quiet.awaitGain("slider at 3", Quiet.expectedDb(3), tol = Quiet.DB_TOL) { readBack() }
        assertEquals(1, sink.openCalls.get())
    }

    // ------------------------------------------------------------------ the real effect (NOT a fake): hard requirements

    /**
     * The real session-0 DynamicsProcessing sink on Medium_Phone_API_37.0. NOT skippable: with
     * MODIFY_AUDIO_SETTINGS the effect opens on this emulator (verified when this test was written), so a
     * sink that cannot open there is a failure, not an assumption. open() succeeds, `dumpsys
     * media.audio_flinger` lists one enabled "Dynamics Processing" effect on session 0 for this process
     * while it is open and none after close(), the gain is set and read back, close() is idempotent.
     */
    @Test
    fun realDynamicsSink_openSetReadClose_listedOnSession0() {
        val real = DynamicsGainSink()
        assertNull("nothing is open before open()", real.appliedGainDb())
        assertTrue("no Dynamics Processing of this process on session 0 before open(): ${Quiet.ownSession0Effects()}", Quiet.ownSession0Effects().isEmpty())
        assertTrue("the real session-0 DynamicsProcessing must open on this emulator (needs MODIFY_AUDIO_SETTINGS)", real.open())
        try {
            val listed = Quiet.ownSession0Effects()
            assertEquals("exactly one enabled effect on session 0 while open: ${Quiet.dumpedEffects()}", 1, listed.size)
            real.setGainDb(-20f)
            assertTrue("read back ${real.appliedGainDb()}", Quiet.near(real.appliedGainDb(), -20f, 0.1f))
            real.setGainDb(-6f)
            assertTrue("read back ${real.appliedGainDb()}", Quiet.near(real.appliedGainDb(), -6f, 0.1f))
            real.setGainDb(0f)
            assertTrue("read back ${real.appliedGainDb()}", Quiet.near(real.appliedGainDb(), 0f, 0.01f))
            assertEquals("same effect after three gain changes", listed.single().id, Quiet.ownSession0Effects().single().id)
        } finally {
            real.close()
        }
        assertNull("released by close()", real.appliedGainDb())
        Quiet.assertTrueEventually("effect no longer listed after close(): ${Quiet.dumpedEffects()}") { Quiet.ownSession0Effects().isEmpty() }
        real.close() // idempotent
        assertNull(real.appliedGainDb())
    }

    /**
     * The real sink with real media playing: a USAGE_MEDIA AudioTrack plays while the gain goes
     * -20 -> -6 -> 0 dB through the real sink. The track stays PLAYING and its playback head keeps
     * advancing (it does under -no-audio, about 44,000 frames/s; this cannot show loudness), and the effect is
     * changed IN PLACE: the same effect id stays enabled on session 0 in dumpsys (a sink that rebuilds the
     * DynamicsProcessing inside setGainDb gets a new id and fails). After close() the track still plays.
     */
    @Test
    fun realDynamicsSink_gainChangesInPlace_whilePlaybackKeepsAdvancing() {
        val real = DynamicsGainSink()
        val track = Quiet.Playback()
        try {
            assertTrue("track plays", track.isPlaying)
            assertTrue("head advances before the effect", track.advances())
            assertTrue("the real sink must open on this emulator", real.open())
            val id = Quiet.ownSession0Effects().singleOrNull()?.id
            assertTrue("one enabled effect of this process on session 0 while open: ${Quiet.dumpedEffects()}", id != null)
            for (db in listOf(-20f, -6f, 0f)) {
                real.setGainDb(db)
                assertTrue("read back for $db dB: ${real.appliedGainDb()}", Quiet.near(real.appliedGainDb(), db, 0.1f))
                assertTrue("track still PLAYING at $db dB", track.isPlaying)
                assertTrue("head advances at $db dB", track.advances())
                assertEquals("same effect id at $db dB (updated in place, not rebuilt)", id, Quiet.ownSession0Effects().singleOrNull()?.id)
            }
            real.close()
            Quiet.assertTrueEventually("effect gone from dumpsys after close()") { Quiet.ownSession0Effects().isEmpty() }
            assertTrue("track still PLAYING after close()", track.isPlaying)
            assertTrue("head advances after close()", track.advances())
        } finally {
            real.close()
            track.stop()
        }
    }
}
