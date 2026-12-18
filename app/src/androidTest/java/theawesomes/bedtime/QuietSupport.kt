package theawesomes.bedtime

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.SystemClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import theawesomes.bedtime.audio.GainSink
import theawesomes.bedtime.audio.QuietEffect
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.log10

/**
 * Test double for story #128's [GainSink]: behaves like a session-0 effect that applies a gain
 * (open -> setGainDb -> appliedGainDb read-back -> close) and counts every call. [openResult] = false
 * makes open() fail like an effect that cannot be created/enabled.
 */
class FakeGainSink(@Volatile var openResult: Boolean = true) : GainSink {
    val openCalls = AtomicInteger()
    val closeCalls = AtomicInteger()
    /** Every setGainDb() call, in order. */
    val gains = CopyOnWriteArrayList<Float>()
    @Volatile private var isOpen = false
    @Volatile private var gain: Float? = null

    override fun open(): Boolean { openCalls.incrementAndGet(); isOpen = openResult; return openResult }
    override fun setGainDb(db: Float) { gains += db; if (isOpen) gain = db }
    override fun appliedGainDb(): Float? = if (isOpen) gain else null
    override fun close() { closeCalls.incrementAndGet(); isOpen = false; gain = null }
}

/** Shared helpers for the story #128 instrumented tests. */
object Quiet {
    /** The gain in dB that level [level] must give: 20 log10(0.1 x L), computed here, not by the code under test. */
    fun expectedDb(level: Int): Float = (20.0 * log10(0.1 * level)).toFloat()

    /** Tolerance when comparing a read-back gain with the expected one. */
    const val DB_TOL = 0.05f

    /** The test's own effect: replaces whatever is registered (BedtimeApp's registration is not relied on). */
    fun install(sink: GainSink, outputTypes: (Context) -> Set<Int> = { setOf(2) }): QuietEffect {
        val effect = QuietEffect(sink, outputTypes)
        Effects.registered.clear()
        Effects.registered += effect
        return effect
    }

    fun near(actual: Float?, expected: Float, tol: Float = DB_TOL) = actual != null && abs(actual - expected) <= tol

    /** Polls every 20 ms until [read] is within [tol] of [expected]; returns the ms it took, or fails after [timeoutMs]. */
    fun awaitGain(what: String, expected: Float, timeoutMs: Long = 3_000, tol: Float = 0.5f, read: () -> Float?): Long {
        val t0 = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - t0 <= timeoutMs) {
            if (near(read(), expected, tol)) return SystemClock.elapsedRealtime() - t0
            Thread.sleep(20)
        }
        fail("$what: gain read back is ${read()} dB after ${timeoutMs}ms, expected $expected dB (+-$tol)")
        return -1
    }

    fun audioManager(): AudioManager = Bedtime.context.getSystemService(AudioManager::class.java)

    private val STREAMS = linkedMapOf(
        "MUSIC" to AudioManager.STREAM_MUSIC,
        "RING" to AudioManager.STREAM_RING,
        "ALARM" to AudioManager.STREAM_ALARM,
        "NOTIFICATION" to AudioManager.STREAM_NOTIFICATION,
        "SYSTEM" to AudioManager.STREAM_SYSTEM,
        "VOICE_CALL" to AudioManager.STREAM_VOICE_CALL,
    )

    /** Every stream volume, the mute state of MUSIC and the ringer mode: the system volume settings Bedtime must not touch. */
    fun streamSnapshot(): Map<String, Int> {
        val am = audioManager()
        val m = linkedMapOf<String, Int>()
        for ((name, s) in STREAMS) m["volume $name"] = am.getStreamVolume(s)
        m["muted MUSIC"] = if (am.isStreamMute(AudioManager.STREAM_MUSIC)) 1 else 0
        m["ringerMode"] = am.ringerMode
        return m
    }

    fun assertSnapshotUnchanged(what: String, before: Map<String, Int>) =
        assertEquals("system volume settings changed $what", before, streamSnapshot())

    /** The real output types as AudioDeviceInfo.type, for comparison with QuietEffect.systemOutputTypes. */
    fun realOutputTypes(): Set<Int> =
        audioManager().getDevices(AudioManager.GET_DEVICES_OUTPUTS).map(AudioDeviceInfo::getType).toSet()

    fun stopByIntent() { Bedtime.context.startService(BedtimeService.stopIntent(Bedtime.context)) }

    fun stopByDestroy() { Bedtime.context.stopService(Intent(Bedtime.context, BedtimeService::class.java)) }

    fun assertTrueEventually(what: String, timeoutMs: Long = 3_000, cond: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < end) { if (cond()) return; Thread.sleep(20) }
        assertTrue("timed out after ${timeoutMs}ms: $what", cond())
    }
}
