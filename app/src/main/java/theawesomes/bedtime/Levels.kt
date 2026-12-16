package theawesomes.bedtime

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-wide Dimming and Quiet levels (story #124), 1..10: level L means L x 10% of the
 * original brightness or volume, so 10 is no change. Kept in memory only and reset to 10
 * by [BedtimeService] each time Bedtime starts. The effects (#126, #128) collect them.
 */
object Levels {
    const val MIN = 1
    const val MAX = 10

    private val dimmingState = MutableStateFlow(MAX)
    private val quietState = MutableStateFlow(MAX)

    val dimming: StateFlow<Int> = dimmingState.asStateFlow()
    val quiet: StateFlow<Int> = quietState.asStateFlow()

    fun setDimming(level: Int) { dimmingState.value = level.coerceIn(MIN, MAX) }

    fun setQuiet(level: Int) { quietState.value = level.coerceIn(MIN, MAX) }

    /** Both levels back to 10 (no change); called when Bedtime starts. */
    fun reset() {
        setDimming(MAX)
        setQuiet(MAX)
    }
}
