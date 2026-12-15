package theawesomes.bedtime

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Process-wide Dimming and Quiet levels (story #124).
 *
 * DESIGN STUB added by the tester so the #124 tests compile: the API is the one agreed in the
 * story; the bodies are NOT implemented (the setters do nothing, there is no clamping and no
 * reset at start). The dev replaces the bodies and keeps the signatures.
 */
object Levels {
    private val dimmingState = MutableStateFlow(10)
    private val quietState = MutableStateFlow(10)

    val dimming: StateFlow<Int> = dimmingState
    val quiet: StateFlow<Int> = quietState

    @Suppress("UNUSED_PARAMETER")
    fun setDimming(level: Int) { /* TODO(#124): clamp to 1..10 and publish */ }

    @Suppress("UNUSED_PARAMETER")
    fun setQuiet(level: Int) { /* TODO(#124): clamp to 1..10 and publish */ }
}
