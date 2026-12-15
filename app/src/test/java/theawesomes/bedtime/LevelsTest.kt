package theawesomes.bedtime

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Story #124 (c): `Levels` clamps every value to 1..10, for both Dimming and Quiet.
 * An instrumented duplicate (ControlBoxTest#levels_clampTo1to10_onDevice) runs on the emulator.
 */
class LevelsTest {

    private fun check(set: (Int) -> Unit, get: () -> Int, name: String) {
        for (level in 1..10) {
            set(level)
            assertEquals("$name: $level is in range and kept", level, get())
        }
        mapOf(0 to 1, -5 to 1, Int.MIN_VALUE to 1, 11 to 10, 42 to 10, Int.MAX_VALUE to 10).forEach { (value, want) ->
            set(5) // start from a level that differs from the expected result
            set(value)
            assertEquals("$name: $value is clamped to $want", want, get())
        }
    }

    @Test
    fun dimming_isClampedTo1to10() = check(Levels::setDimming, { Levels.dimming.value }, "dimming")

    @Test
    fun quiet_isClampedTo1to10() = check(Levels::setQuiet, { Levels.quiet.value }, "quiet")

    @Test
    fun dimmingAndQuiet_areIndependent() {
        Levels.setDimming(3)
        Levels.setQuiet(8)
        assertEquals(3, Levels.dimming.value)
        assertEquals(8, Levels.quiet.value)
        Levels.setDimming(6)
        assertEquals("setting Dimming does not change Quiet", 8, Levels.quiet.value)
    }
}
