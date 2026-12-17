package theawesomes.bedtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Story #126, decision 4: the alpha mapping of the dimming overlay, alpha = (10 - L) / 10 with
 * the level coerced to 1..10 like [Levels] (level 10 = 0 = no overlay, level 1 = 0.9), pixel
 * value scaling without gamma correction.
 *
 * Story #126, decision 5 / D7: whether the dimming service is enabled, read from the raw
 * Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES string: a colon-separated list of flattened
 * components; an entry matches when it equals the short form "pkg/.Class" or the full form
 * "pkg/pkg.Class". No trimming, case-sensitive. The instrumented flow that grants/revokes the
 * permission through the real settings runs on the emulator (AccessibilityPermissionTest).
 */
class DimmingPolicyTest {

    private val service = "theawesomes.bedtime/.DimmingService"
    private val fullForm = "theawesomes.bedtime/theawesomes.bedtime.DimmingService"

    // ---------------------------------------------------------------- decision 4: the mapping

    @Test
    fun alpha_level10IsNoOverlay_level1Is90PercentBlack() {
        assertEquals("level 10 draws no overlay", 0f, dimmingAlpha(10), 0f)
        assertEquals("level 1 leaves 10% brightness (90% black)", 0.9f, dimmingAlpha(1), 1e-6f)
    }

    @Test
    fun alpha_everyLevel_isOneTenthPerLevel() {
        for (level in 1..10) {
            assertEquals("level $level", (10 - level) / 10f, dimmingAlpha(level), 1e-6f)
        }
    }

    @Test
    fun alpha_isMonotonicallyDarkerAsTheLevelDrops() {
        for (level in 1..9) {
            assertTrue(
                "level $level (alpha ${dimmingAlpha(level)}) must be darker than level ${level + 1} (alpha ${dimmingAlpha(level + 1)})",
                dimmingAlpha(level) > dimmingAlpha(level + 1),
            )
        }
    }

    @Test
    fun alpha_outOfRange_isClampedTo1to10LikeLevels() {
        assertEquals("0 clamps to level 1", 0.9f, dimmingAlpha(0), 1e-6f)
        assertEquals("-5 clamps to level 1", 0.9f, dimmingAlpha(-5), 1e-6f)
        assertEquals("Int.MIN_VALUE clamps to level 1", 0.9f, dimmingAlpha(Int.MIN_VALUE), 1e-6f)
        assertEquals("11 clamps to level 10", 0f, dimmingAlpha(11), 0f)
        assertEquals("42 clamps to level 10", 0f, dimmingAlpha(42), 0f)
        assertEquals("Int.MAX_VALUE clamps to level 10", 0f, dimmingAlpha(Int.MAX_VALUE), 0f)
    }

    // ---------------------------------------------------------------- decision 5 / D7: the predicate

    @Test
    fun enabledService_matchedByShortForm_aloneOrInAList() {
        assertTrue("alone", isAccessibilityServiceEnabled(service, service))
        assertTrue("first in a list", isAccessibilityServiceEnabled("$service:com.example/.Foo", service))
        assertTrue("last in a list", isAccessibilityServiceEnabled("com.example/.Foo:$service", service))
        assertTrue("in the middle", isAccessibilityServiceEnabled("com.a/.A:$service:com.b/.B", service))
    }

    @Test
    fun enabledService_fullFormMatchesTheShortForm() {
        assertTrue("full form alone", isAccessibilityServiceEnabled(fullForm, service))
        assertTrue("full form in a list", isAccessibilityServiceEnabled("com.example/.Foo:$fullForm", service))
    }

    @Test
    fun enabledService_nullEmptyOrOtherServiceIsFalse() {
        assertFalse("null", isAccessibilityServiceEnabled(null, service))
        assertFalse("empty", isAccessibilityServiceEnabled("", service))
        assertFalse("another service only", isAccessibilityServiceEnabled("com.example/.Foo", service))
        assertFalse("several other services", isAccessibilityServiceEnabled("com.a/.A:com.b/.B:com.c/.C", service))
    }

    @Test
    fun enabledService_similarNamesDoNotMatch() {
        // A different package, a different class, a subclass-looking name, wrong case: none match.
        assertFalse("different package", isAccessibilityServiceEnabled("theawesomes.bedtimes/.DimmingService", service))
        assertFalse("package prefix of another app", isAccessibilityServiceEnabled("theawesomes/.DimmingService", service))
        assertFalse("different class", isAccessibilityServiceEnabled("theawesomes.bedtime/.DimmingServices", service))
        assertFalse("other service of the same package", isAccessibilityServiceEnabled("theawesomes.bedtime/.BedtimeService", service))
        assertFalse("case-sensitive", isAccessibilityServiceEnabled("Theawesomes.bedtime/.DimmingService", service))
        // The test package must not be mistaken for the app (the test APK runs in its own process).
        assertFalse("test package", isAccessibilityServiceEnabled("theawesomes.bedtime.test/.DimmingService", service))
    }
}