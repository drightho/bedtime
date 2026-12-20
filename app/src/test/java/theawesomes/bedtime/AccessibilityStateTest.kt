package theawesomes.bedtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Story #139, (b3): the state decision for the dimming accessibility service, as agreed with the dev.
 *
 * Agreed names (public, top level in Dimming.kt, so class `theawesomes.bedtime.DimmingKt`):
 *   fun accessibilityScreenState(serviceEnabled: Boolean, wasEverEnabled: Boolean): AccessibilityDecision
 *   enum class AccessibilityDecision { On, NeedAccessibility, NeedAccessibilityDropped }
 *   fun accessibilityWasEnabled(previous: Boolean, serviceEnabled: Boolean): Boolean   // previous || serviceEnabled
 *
 * The functions do not exist yet, so they are called by reflection: the tests compile now and
 * fail with a clear assertion until the implementation adds them (a stub would not do: no
 * production code in the design phase).
 */
class AccessibilityStateTest {

    private val dimmingKt: Class<*>? = try {
        Class.forName("theawesomes.bedtime.DimmingKt")
    } catch (e: ClassNotFoundException) {
        null
    }

    private fun call(name: String, vararg args: Boolean): Any? {
        val kt = dimmingKt ?: fail("class theawesomes.bedtime.DimmingKt is missing").let { return null }
        val method = try {
            kt.getMethod(name, *Array(args.size) { Boolean::class.javaPrimitiveType })
        } catch (e: NoSuchMethodException) {
            fail("the function $name(${args.joinToString { "Boolean" }}) is missing from Dimming.kt")
            return null
        }
        return method.invoke(null, *args.toTypedArray())
    }

    /** The name of the decision's enum constant. */
    private fun decide(serviceEnabled: Boolean, wasEverEnabled: Boolean): String {
        val d = call("accessibilityScreenState", serviceEnabled, wasEverEnabled)
        assertTrue("accessibilityScreenState must return an enum (AccessibilityDecision), got $d", d is Enum<*>)
        assertEquals("theawesomes.bedtime.AccessibilityDecision", d!!.javaClass.name)
        return (d as Enum<*>).name
    }

    private fun wasEnabled(previous: Boolean, serviceEnabled: Boolean): Boolean =
        call("accessibilityWasEnabled", previous, serviceEnabled) as Boolean

    // ---------------------------------------------------------------- (b3) the decision

    @Test
    fun neverEnabled_serviceMissing_showsFirstTimeExplanation() {
        assertEquals("NeedAccessibility", decide(serviceEnabled = false, wasEverEnabled = false))
    }

    @Test
    fun wasEnabled_serviceNowMissing_showsTheNote() {
        assertEquals("NeedAccessibilityDropped", decide(serviceEnabled = false, wasEverEnabled = true))
    }

    @Test
    fun serviceEnabled_isOn_whateverTheFlag() {
        assertEquals("On", decide(serviceEnabled = true, wasEverEnabled = false))
        assertEquals("On", decide(serviceEnabled = true, wasEverEnabled = true))
    }

    // ---------------------------------------------------------------- the persisted flag

    @Test
    fun flag_isSetOnlyWhenTheServiceIsSeenEnabled() {
        assertFalse("not seen enabled: stays false", wasEnabled(previous = false, serviceEnabled = false))
        assertTrue("seen enabled: becomes true", wasEnabled(previous = false, serviceEnabled = true))
    }

    @Test
    fun flag_isNeverClearedWhenTheServiceIsLaterMissing() {
        assertTrue(wasEnabled(previous = true, serviceEnabled = false))
        assertTrue(wasEnabled(previous = true, serviceEnabled = true))
    }

    /** Walks a lifetime: first start, enabled, dropped (note), repeated resumes keep the note. */
    @Test
    fun lifetime_firstStartThenEnabledThenDroppedKeepsShowingTheNote() {
        var flag = false
        val seen = mutableListOf<String>()
        for (enabled in listOf(false, false, true, true, false, false, false)) {
            flag = wasEnabled(flag, enabled)
            seen += decide(enabled, flag)
        }
        assertEquals(
            listOf("NeedAccessibility", "NeedAccessibility", "On", "On",
                "NeedAccessibilityDropped", "NeedAccessibilityDropped", "NeedAccessibilityDropped"),
            seen,
        )
    }

    // ---------------------------------------------------------------- guard

    /** passes now (guard): the enabled-services match #139 builds on stays as #126 pinned it. */
    @Test
    fun guard_isAccessibilityServiceEnabled_unchanged() {
        val svc = "theawesomes.bedtime/.DimmingService"
        assertTrue(isAccessibilityServiceEnabled("other/.X:$svc", svc))
        assertFalse(isAccessibilityServiceEnabled("other/.X", svc))
        assertFalse(isAccessibilityServiceEnabled(null, svc))
    }
}
