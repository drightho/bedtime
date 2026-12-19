package theawesomes.bedtime

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Process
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

    // ------------------------------------------------------------------ dumpsys media.audio_flinger

    /** One effect of the output mix as `dumpsys media.audio_flinger` lists it. */
    data class DumpedEffect(val id: Int, val session: Int, val name: String, val enabled: Boolean, val clientPids: List<Int>)

    /**
     * The effects listed under "N effects for session S" in `dumpsys media.audio_flinger` (shell, via
     * UiAutomation). Format checked on Medium_Phone_API_37.0: after the header comes `Effect ID 11:`, then the
     * line `Session State Registered Internal Enabled Suspended:` and the values `00000 003 y n y n`
     * (Enabled is the 3rd y/n), `- name: Dynamics Processing`, and a Clients table with the client pid first.
     * The dump prints NO gain value, so the gain is checked through the sink's own read-back instead.
     */
    fun dumpedEffects(): List<DumpedEffect> {
        val out = mutableListOf<DumpedEffect>()
        var session = -1
        var id = -1; var name = ""; var enabled = false; var pids = mutableListOf<Int>()
        var inClients = false; var inBlock = false
        fun flush() { if (inBlock) out += DumpedEffect(id, session, name, enabled, pids); inBlock = false; pids = mutableListOf(); inClients = false }
        for (line in Bedtime.shell("dumpsys media.audio_flinger").lines()) {
            Regex("""^\s*(\d+) effects for session (\d+)""").find(line)?.let { flush(); session = it.groupValues[2].toInt(); return@let }
            Regex("""^\s*Effect ID (\d+):\s*$""").find(line)?.let { flush(); id = it.groupValues[1].toInt(); name = ""; enabled = false; inBlock = true; return@let }
            if (!inBlock) continue
            if (line.contains("HAL dump")) { flush(); continue }
            Regex("""^\s*\d+\s+\d+\s+([yn])\s+([yn])\s+([yn])\s+([yn])\s*$""").find(line)?.let { enabled = it.groupValues[3] == "y" }
            Regex("""- name: (.*)$""").find(line)?.let { name = it.groupValues[1].trim() }
            if (line.contains("Pid Priority Ctrl")) { inClients = true; continue }
            if (inClients) Regex("""^\s*(\d+)\s+\d+\s+(yes|no)""").find(line)?.let { pids += it.groupValues[1].toInt() } ?: run { inClients = false }
        }
        flush()
        return out
    }

    /** Enabled Dynamics Processing effects on session 0 held by THIS process (the instrumentation runs in the app's process). */
    fun ownSession0Effects(): List<DumpedEffect> =
        dumpedEffects().filter { it.session == 0 && it.name == "Dynamics Processing" && it.enabled && Process.myPid() in it.clientPids }

    // ------------------------------------------------------------------ a real USAGE_MEDIA track

    /** A looping 44.1 kHz mono tone on a USAGE_MEDIA AudioTrack; [stop] ends and releases it. */
    class Playback {
        private val sr = 44_100
        private val track: AudioTrack
        @Volatile private var running = true
        private val writer: Thread

        init {
            val min = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(sr).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(min * 4).setTransferMode(AudioTrack.MODE_STREAM).build()
            track.play()
            val tone = ShortArray(4_410) { (8_000 * Math.sin(it * 0.1)).toInt().toShort() }
            writer = Thread { while (running) track.write(tone, 0, tone.size) }.also { it.start() }
        }

        val isPlaying get() = track.playState == AudioTrack.PLAYSTATE_PLAYING
        /** Frames the track has played; keeps advancing under -no-audio (checked: about 44,000 frames per second). */
        val head get() = track.playbackHeadPosition

        /** True if the head advanced by at least [minFrames] within [windowMs]. */
        fun advances(windowMs: Long = 500, minFrames: Int = 10_000): Boolean {
            val h0 = head
            Thread.sleep(windowMs)
            return head - h0 >= minFrames
        }

        fun stop() { running = false; writer.join(2_000); try { track.stop() } catch (_: IllegalStateException) {}; track.release() }
    }
}
