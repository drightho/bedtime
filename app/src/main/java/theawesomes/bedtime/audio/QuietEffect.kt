package theawesomes.bedtime.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import theawesomes.bedtime.BedtimeEffect
import theawesomes.bedtime.Levels

/** What Quiet is doing: not running, working, or running but possibly not reaching the audio. */
sealed interface QuietState {
    object Off : QuietState
    object Active : QuietState
    data class Unreachable(val reason: Reason) : QuietState
}

/** Why Quiet may not reach the audio: the effect could not be opened, or a connected output is not covered. */
enum class Reason { EFFECT, OUTPUT }

/**
 * Story #128: Bedtime's Quiet effect. While Bedtime is on it opens the [sink] once, sets the gain
 * of the Quiet level (0.1 x level) and updates it in place when the level changes. The system
 * volume is never touched. If the effect cannot be opened, or a connected output is not covered
 * ([quietReachable]), the state is [QuietState.Unreachable] so the control box can tell the user.
 */
class QuietEffect(
    private val sink: GainSink = DynamicsGainSink(),
    private val outputTypes: (Context) -> Set<Int> = { systemOutputTypes(it) },
) : BedtimeEffect {
    private val lock = Any()
    private var applied = false
    private var effectOpen = false
    private var appContext: Context? = null
    private var scope: CoroutineScope? = null
    private var lastLevel: Int? = null
    private var deviceCallback: AudioDeviceCallback? = null

    override fun apply(context: Context) {
        synchronized(lock) {
            if (applied) return
            applied = true
            val app = context.applicationContext ?: context
            appContext = app
            current = this
            effectOpen = sink.open()
            if (effectOpen) {
                lastLevel = Levels.quiet.value
                sink.setGainDb(gainToDb(quietGain(Levels.quiet.value)))
                val s = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                scope = s
                s.launch { collectLevels() }
            }
            publish()
            registerCallback(app)
        }
    }

    override fun remove(context: Context) {
        synchronized(lock) {
            if (!applied) return
            applied = false
            unregisterCallback()
            scope?.cancel()
            scope = null
            sink.close()
            effectOpen = false
            lastLevel = null
            appContext = null
            if (current === this) {
                current = null
                stateFlow.value = QuietState.Off
            }
        }
    }

    /**
     * Re-evaluates the connected outputs now; the AudioDeviceCallback calls it too. A no-op when
     * not applied. An effect failure keeps priority over an output problem.
     */
    fun refreshOutputs() {
        synchronized(lock) {
            if (!applied) return
            publish()
        }
    }

    private suspend fun collectLevels() {
        Levels.quiet.collect { level ->
            synchronized(lock) {
                if (!applied || !effectOpen || level == lastLevel) return@collect
                lastLevel = level
                sink.setGainDb(gainToDb(quietGain(level)))
            }
        }
    }

    private fun publish() {
        if (current !== this) return
        val reachable = appContext?.let { quietReachable(outputTypes(it)) } ?: true
        stateFlow.value = when {
            !effectOpen -> QuietState.Unreachable(Reason.EFFECT)
            !reachable -> QuietState.Unreachable(Reason.OUTPUT)
            else -> QuietState.Active
        }
    }

    private fun registerCallback(context: Context) {
        try {
            val callback = object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = refreshOutputs()
                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = refreshOutputs()
            }
            context.getSystemService(AudioManager::class.java)
                ?.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
            deviceCallback = callback
        } catch (_: Throwable) {
            deviceCallback = null
        }
    }

    private fun unregisterCallback() {
        val callback = deviceCallback ?: return
        deviceCallback = null
        try {
            appContext?.getSystemService(AudioManager::class.java)?.unregisterAudioDeviceCallback(callback)
        } catch (_: Throwable) {
        }
    }

    // Used by the companion to read the applied instance's gain.
    private fun readGain(): Float? = synchronized(lock) { if (applied && effectOpen) sink.appliedGainDb() else null }

    companion object {
        private val stateFlow = MutableStateFlow<QuietState>(QuietState.Off)

        @Volatile
        private var current: QuietEffect? = null

        /** The state of the currently applied instance; Off when none. */
        val state: StateFlow<QuietState> = stateFlow

        /** The gain read back from the currently applied instance's sink; null when none. */
        fun appliedGainDb(): Float? = current?.readGain()

        val shared: QuietEffect by lazy { QuietEffect() }

        /** The types of the connected audio outputs ([AudioDeviceInfo.getType]). */
        fun systemOutputTypes(context: Context): Set<Int> =
            context.getSystemService(AudioManager::class.java)
                ?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                ?.map { it.type }?.toSet() ?: emptySet()
    }
}
