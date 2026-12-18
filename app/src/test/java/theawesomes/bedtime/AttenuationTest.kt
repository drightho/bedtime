package theawesomes.bedtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import theawesomes.bedtime.audio.attenuationDb
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Story #127: the ruler for the spike's objective dB measurement. attenuationDb(before, after)
 * = 20 * log10(after / before) on RMS values. Defined edge cases: silence after the effect
 * (after == 0) is negative infinity; a non-positive "before", or a negative, NaN or infinite RMS, is
 * rejected with IllegalArgumentException. The result is never NaN.
 */
class AttenuationTest {

    private fun sine(amplitude: Double, n: Int = 4800, cycles: Int = 48) =
        DoubleArray(n) { amplitude * sin(2 * PI * cycles * it / n) }

    private fun rms(x: DoubleArray) = sqrt(x.sumOf { it * it } / x.size)

    @Test
    fun identicalLevels_are0dB() {
        assertEquals(0.0, attenuationDb(0.5, 0.5), 1e-9)
        assertEquals(0.0, attenuationDb(rms(sine(0.8)), rms(sine(0.8))), 1e-9)
    }

    @Test
    fun tenthAmplitudeSine_isMinus20dB() {
        val db = attenuationDb(rms(sine(1.0)), rms(sine(0.1)))
        assertEquals(-20.0, db, 0.1)
    }

    @Test
    fun halfAmplitude_isAboutMinus6dB_andDoubleIsPlus6dB() {
        assertEquals(-6.02, attenuationDb(1.0, 0.5), 0.01)
        assertEquals(6.02, attenuationDb(0.5, 1.0), 0.01)
    }

    @Test
    fun silenceAfter_isNegativeInfinity_notNaN() {
        val db = attenuationDb(0.5, 0.0)
        assertFalse(db.isNaN())
        assertEquals(Double.NEGATIVE_INFINITY, db, 0.0)
    }

    @Test
    fun silenceBefore_isRejected_notNaNOrInfinity() {
        for (after in doubleArrayOf(0.0, 0.5)) {
            try {
                val db = attenuationDb(0.0, after)
                fail("before = 0 must be rejected, got $db")
            } catch (expected: IllegalArgumentException) {
                assertTrue(true)
            }
        }
    }

    @Test
    fun negativeOrNaNInput_isRejected() {
        val bad = listOf(-1.0 to 0.5, 0.5 to -1.0, Double.NaN to 0.5, 0.5 to Double.NaN)
        for ((b, a) in bad) {
            try {
                attenuationDb(b, a)
                fail("($b, $a) must be rejected")
            } catch (expected: IllegalArgumentException) {
                assertTrue(true)
            }
        }
    }

    @Test
    fun infiniteInput_isRejected() {
        val bad = listOf(
            Double.POSITIVE_INFINITY to 0.5, Double.NEGATIVE_INFINITY to 0.5,
            0.5 to Double.POSITIVE_INFINITY, 0.5 to Double.NEGATIVE_INFINITY,
        )
        for ((b, a) in bad) {
            try {
                attenuationDb(b, a)
                fail("($b, $a) must be rejected")
            } catch (expected: IllegalArgumentException) {
                assertTrue(true)
            }
        }
    }
}
