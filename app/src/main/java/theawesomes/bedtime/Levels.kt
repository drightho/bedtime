package theawesomes.bedtime

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-wide Dimming and Quiet levels (story #124), 1..10: level L means L x 10% of the
 * original brightness or volume, so 10 is no change. The effects (#126, #128) collect them.
 *
 * Story #125: the levels are remembered in the SharedPreferences file "bedtime" (keys "dimming"
 * and "quiet"). [load] reads them once per process; after it, every change is written there
 * (with `apply()`) before it is published. Before [load] the setters work in memory only, and a
 * level set before [load] wins over the stored one and is written through by [load].
 */
object Levels {
    const val MIN = 1
    const val MAX = 10

    private const val PREFS_NAME = "bedtime"
    private const val KEY_DIMMING = "dimming"
    private const val KEY_QUIET = "quiet"

    private val dimmingState = MutableStateFlow(MAX)
    private val quietState = MutableStateFlow(MAX)

    val dimming: StateFlow<Int> = dimmingState.asStateFlow()
    val quiet: StateFlow<Int> = quietState.asStateFlow()

    private var prefs: SharedPreferences? = null
    private var dimmingSet = false
    private var quietSet = false

    @Synchronized
    fun setDimming(level: Int) {
        dimmingSet = true
        set(dimmingState, KEY_DIMMING, level)
    }

    @Synchronized
    fun setQuiet(level: Int) {
        quietSet = true
        set(quietState, KEY_QUIET, level)
    }

    /** Both levels back to 10 (no change). Not called at start any more (story #125). */
    fun reset() {
        setDimming(MAX)
        setQuiet(MAX)
    }

    /**
     * Restores the saved levels; only the first call in a process does anything. A level that
     * is missing, out of 1..10, of the wrong type, or in an unreadable file becomes 10.
     */
    @Synchronized
    fun load(context: Context) {
        if (prefs != null) return
        val stored = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = stored.edit()
        if (dimmingSet) editor.putInt(KEY_DIMMING, dimmingState.value) else dimmingState.value = read(stored, KEY_DIMMING)
        if (quietSet) editor.putInt(KEY_QUIET, quietState.value) else quietState.value = read(stored, KEY_QUIET)
        if (dimmingSet || quietSet) editor.apply()
        prefs = stored
    }

    private fun set(state: MutableStateFlow<Int>, key: String, level: Int) {
        val value = level.coerceIn(MIN, MAX)
        // Saved before it is published, so a collector already finds the new value in the prefs.
        prefs?.edit()?.putInt(key, value)?.apply()
        state.value = value
    }

    private fun read(stored: SharedPreferences, key: String): Int =
        try {
            stored.getInt(key, MAX).takeIf { it in MIN..MAX } ?: MAX
        } catch (e: ClassCastException) {
            MAX
        }
}
