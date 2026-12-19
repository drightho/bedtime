package theawesomes.bedtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import theawesomes.bedtime.audio.attenuationDb
import theawesomes.bedtime.audio.gainToDb
import theawesomes.bedtime.audio.quietGain
import theawesomes.bedtime.audio.quietReachable
import kotlin.math.log10

/**
 * Story #128 (a), (b), (g): the pure parts. quietGain(L) = 0.1 x L (linear amplitude, Decision 1),
 * clamped to the Levels range 1..10; gainToDb(g) = 20 log10(g) as a Float; quietReachable(types) is
 * false when any active output type is Bluetooth, USB, HDMI, IP/cast or BUS (decision of 2026-12-18:
 * only the built-in speaker and wired headphones are "reached").
 *
 * The reachability list is of CONNECTED outputs (AudioManager.getDevices), not of the one the sound is routed
 * to, and it follows the owner's list: USB headset (22) is flagged like the other USB types. Type 25 (remote
 * submix) is deliberately not pinned either way.
 *
 * This is the EXACT evidence for (a) and (b). That the sound really is that much quieter is the
 * #127 real-device measurement (-21.4 dB for -20 dB); the headless -no-audio emulator cannot hear.
 */
class QuietGainTest {

    // ---------------------------------------------------------------- (a)

    /** (a) level 10 is gain 1.0 exactly and 0 dB exactly (passes with the stub: guard). */
    @Test
    fun level10_isGainOne_andZeroDb_exactly() {
        assertEquals(1.0, quietGain(10), 0.0)
        assertEquals(0f, gainToDb(1.0), 0f)
    }

    // ---------------------------------------------------------------- (b)

    @Test
    fun level1_isTenPercent_aboutMinus20dB() {
        assertEquals(0.1, quietGain(1), 1e-12)
        assertEquals(-20f, gainToDb(quietGain(1)), 0.01f)
        assertEquals(-20f, gainToDb(0.1), 0.01f)
    }

    @Test
    fun everyLevel_isLinear_pointOneTimesL() {
        for (l in 1..10) assertEquals("quietGain($l)", l / 10.0, quietGain(l), 1e-12)
    }

    @Test
    fun everyLowerLevel_isStrictlyQuieter() {
        for (l in 2..10) {
            assertTrue("quietGain($l) > quietGain(${l - 1})", quietGain(l) > quietGain(l - 1))
            assertTrue("dB at $l > dB at ${l - 1}", gainToDb(quietGain(l)) > gainToDb(quietGain(l - 1)))
        }
    }

    @Test
    fun outOfRangeLevels_clampLikeLevels() {
        assertEquals(0.1, quietGain(0), 1e-12)
        assertEquals(0.1, quietGain(-5), 1e-12)
        assertEquals(0.1, quietGain(Int.MIN_VALUE), 1e-12)
        assertEquals(1.0, quietGain(11), 0.0)
        assertEquals(1.0, quietGain(Int.MAX_VALUE), 0.0)
    }

    @Test
    fun gainToDb_isTwentyLog10_forEveryLevel() {
        for (l in 1..10) {
            val expected = 20.0 * log10(l / 10.0)
            assertEquals("gainToDb for level $l", expected, gainToDb(quietGain(l)).toDouble(), 0.001)
        }
        assertEquals(-6.02f, gainToDb(0.5), 0.01f)
    }

    /** The #127 ruler agrees with the gain curve: the amplitude ratio quietGain(L)/1.0 is attenuationDb. */
    @Test
    fun gainToDb_agreesWith127Ruler() {
        assertEquals(-20.0, attenuationDb(1.0, quietGain(1)), 0.01)
        for (l in 1..10) {
            assertEquals("level $l", attenuationDb(1.0, quietGain(l)), gainToDb(quietGain(l)).toDouble(), 0.001)
        }
    }

    @Test
    fun gainToDb_rejectsNonPositiveGain() {
        for (g in doubleArrayOf(0.0, -0.1, -1.0)) {
            try {
                val db = gainToDb(g)
                fail("gain $g must be rejected, got $db")
            } catch (expected: IllegalArgumentException) {
                assertTrue(true)
            }
        }
    }

    // ---------------------------------------------------------------- (g)

    private val flagged = mapOf(
        "Bluetooth" to setOf(7, 8, 23, 26, 27, 30),
        "USB" to setOf(11, 12, 22),
        "HDMI" to setOf(9, 10, 29),
        "IP/cast" to setOf(20),
        "BUS" to setOf(21),
    )

    @Test
    fun builtInSpeaker_isReachable() {
        assertTrue(quietReachable(setOf(2)))
    }

    @Test
    fun builtInAndWiredOutputs_areReachable() {
        assertTrue(quietReachable(setOf(1, 2, 3, 4, 18)))
    }

    @Test
    fun emptyAndUnknownSets_areReachable() {
        assertTrue(quietReachable(emptySet()))
        assertTrue(quietReachable(setOf(0, 999)))
    }

    @Test
    fun everyFlaggedType_alone_isUnreachable() {
        for ((kind, types) in flagged) for (t in types) {
            assertFalse("$kind type $t alone must be unreachable", quietReachable(setOf(t)))
        }
    }

    @Test
    fun speakerPlusAFlaggedOutput_isUnreachable() {
        for ((kind, types) in flagged) for (t in types) {
            assertFalse("speaker + $kind type $t must be unreachable", quietReachable(setOf(2, t)))
        }
        assertFalse(quietReachable(setOf(2, 8)))
        assertFalse(quietReachable(setOf(2, 11)))
        assertFalse(quietReachable(setOf(2, 9)))
        assertFalse(quietReachable(setOf(2, 26)))
        assertFalse(quietReachable(setOf(2, 20)))
    }
}
