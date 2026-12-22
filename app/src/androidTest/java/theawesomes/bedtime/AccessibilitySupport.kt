package theawesomes.bedtime

import android.graphics.Rect
import android.os.SystemClock
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import theawesomes.bedtime.Bedtime.PKG
import theawesomes.bedtime.Bedtime.TIMEOUT
import theawesomes.bedtime.Bedtime.device

/**
 * Story #139 helpers (agreed with the dev). Names pinned for the implementation:
 *  - string resource `accessibility_dropped_note` with exactly [NOTE];
 *  - test tag [NOTE_TAG] on the note's Text, a separate element above the explanation (the
 *    `accessibility_permission_explanation` text and the `open_accessibility_settings`
 *    button);
 *  - `ScreenState.NeedAccessibilityDropped` (a nested data object);
 *  - the prefs key [WAS_ENABLED_KEY] (boolean) in the "bedtime" prefs file.
 *
 * Story #142 replaced the wording of the note and the explanation and added
 * [SERVICE_DESCRIPTION] (string resource `accessibility_service_description`).
 */
object A11y {
    /** The note, as story #142's approved wording gives it. */
    const val NOTE = "The Bedtime service was turned off. This can happen when the app is force-stopped."
    const val NOTE_RES = "accessibility_dropped_note"
    const val NOTE_TAG = "accessibilityDroppedNote"
    const val WAS_ENABLED_KEY = "accessibility_was_enabled"

    /** The explanation (#142's approved wording) and the #126 button label. */
    const val EXPLANATION = "To dim your screen, turn on the Bedtime service in the system Accessibility settings."
    const val OPEN_SETTINGS = "Open accessibility settings"

    /** What the service is given to report as its description to Android (#142). */
    const val SERVICE_DESCRIPTION = "Dims the screen below its lowest brightness while Bedtime is on."

    /** `ScreenState.NeedAccessibilityDropped`, by reflection so the tests compile before it exists. */
    fun droppedState(): ScreenState {
        val cls = try {
            Class.forName("theawesomes.bedtime.ScreenState\$NeedAccessibilityDropped")
        } catch (e: ClassNotFoundException) {
            fail("ScreenState.NeedAccessibilityDropped is missing")
            throw e
        }
        return cls.getField("INSTANCE").get(null) as ScreenState
    }

    // ------------------------------------------------------------------ the setting

    /** Waits until the service has been absent from enabled_accessibility_services for [stableMs] in a row. */
    fun waitServiceStablyGone(stableMs: Long = 3_000, timeoutMs: Long = 30_000) {
        val end = SystemClock.uptimeMillis() + timeoutMs
        var goneSince = -1L
        while (SystemClock.uptimeMillis() < end) {
            if (Dimming.serviceEnabled()) {
                goneSince = -1
            } else {
                val now = SystemClock.uptimeMillis()
                if (goneSince < 0) goneSince = now
                if (now - goneSince >= stableMs) return
            }
            Thread.sleep(250)
        }
        fail("the accessibility service is not stably removed from enabled_accessibility_services: " + Dimming.enabledServicesRaw())
    }

    /**
     * Writes bedtime.xml with the flag set, BEFORE anything in this process opens the "bedtime"
     * prefs (a fresh `am instrument` process): the app was once seen with the service enabled.
     */
    fun seedWasEnabled() {
        val dir = Stored.file.parentFile!!
        dir.mkdirs()
        java.io.File(dir, "${Stored.FILE}.xml.bak").delete()
        Stored.file.writeText(
            "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n" +
                "    <boolean name=\"$WAS_ENABLED_KEY\" value=\"true\" />\n</map>\n",
        )
    }

    // ------------------------------------------------------------------ the screen

    fun onScreen(text: String) = device.hasObject(By.pkg(PKG).text(text))

    fun bounds(text: String): Rect {
        val o = device.wait(Until.findObject(By.pkg(PKG).text(text)), TIMEOUT)
        assertNotNull("\"${text.take(40)}...\" is not on screen", o)
        return o!!.visibleBounds
    }

    /** The note, the explanation and the button are on screen, in this order from the top. */
    fun assertNoteAboveExplanationAboveButton() {
        val note = bounds(NOTE)
        val expl = bounds(EXPLANATION)
        val button = bounds(OPEN_SETTINGS)
        assertTrue("the note ($note) is not above the explanation ($expl)", note.bottom <= expl.top)
        assertTrue("the explanation ($expl) is not above the button ($button)", expl.bottom <= button.top)
    }

    /** The note stays absent for [periodMs] (it must never flash up either). */
    fun assertNoNoteFor(periodMs: Long = 1_500) =
        Bedtime.assertStays("the note is not shown", periodMs) { !onScreen(NOTE) }
}
