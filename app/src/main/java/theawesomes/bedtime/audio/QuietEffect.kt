package theawesomes.bedtime.audio

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import theawesomes.bedtime.BedtimeEffect

/** Story #128 STUB (wrong behaviour on purpose); see the contract in the story and tests. */
sealed interface QuietState {
    object Off : QuietState
    object Active : QuietState
    data class Unreachable(val reason: Reason) : QuietState
}

enum class Reason { EFFECT, OUTPUT }

class QuietEffect(
    private val sink: GainSink = DynamicsGainSink(),
    private val outputTypes: (Context) -> Set<Int> = { systemOutputTypes(it) },
) : BedtimeEffect {

    override fun apply(context: Context) = Unit

    override fun remove(context: Context) = Unit

    /** STUB. Contract: re-evaluates the output provider now (the AudioDeviceCallback calls it too); EFFECT failure keeps priority. */
    fun refreshOutputs() = Unit

    companion object {
        private val stateFlow = MutableStateFlow<QuietState>(QuietState.Off)

        /** The state of the currently applied instance; Off when none. */
        val state: StateFlow<QuietState> = stateFlow

        /** The gain read back from the currently applied instance's sink; null when none. */
        fun appliedGainDb(): Float? = null

        val shared: QuietEffect by lazy { QuietEffect() }

        fun systemOutputTypes(context: Context): Set<Int> = emptySet()
    }
}
