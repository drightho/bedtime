package theawesomes.bedtime

import android.content.Context
import android.graphics.Rect
import android.os.SystemClock
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertNotNull
import org.junit.Assert.fail
import theawesomes.bedtime.Bedtime.PKG
import theawesomes.bedtime.Bedtime.TIMEOUT
import theawesomes.bedtime.Bedtime.context
import theawesomes.bedtime.Bedtime.device
import java.io.File

/**
 * Helpers for the story #125 tests (remember the levels). Agreed with the dev: the levels are
 * stored in the SharedPreferences file "bedtime" (MODE_PRIVATE) as ints under the keys
 * "dimming" and "quiet", written with apply() before the StateFlow publishes; a missing,
 * unreadable or out-of-range stored value gives 10, per level.
 */
object Stored {
    const val FILE = "bedtime"
    const val DIMMING = "dimming"
    const val QUIET = "quiet"

    fun prefs() = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** The in-memory value of the prefs (what apply() has put there), or null if absent or not an int. */
    fun inMemory(key: String): Int? = try {
        if (prefs().contains(key)) prefs().getInt(key, -1) else null
    } catch (e: ClassCastException) {
        null
    }

    private val dir get() = File(context.applicationInfo.dataDir, "shared_prefs")
    val file get() = File(dir, "$FILE.xml")
    private val backup get() = File(dir, "$FILE.xml.bak")

    /** The int value of [key] in bedtime.xml on disk, or null. */
    fun onDisk(key: String): Int? {
        val f = file
        if (!f.exists()) return null
        val m = Regex("""<int\s+name="$key"\s+value="(-?\d+)"\s*/>""").find(f.readText())
        return m?.groupValues?.get(1)?.toInt()
    }

    fun waitOnDisk(key: String, want: Int, timeoutMs: Long = 2_000) {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < end) {
            if (onDisk(key) == want) return
            Thread.sleep(50)
        }
        fail("bedtime.xml on disk has $key=${onDisk(key)} after ${timeoutMs}ms, expected $want\n" +
            (if (file.exists()) file.readText() else "(no file)"))
    }

    /**
     * Seeds bedtime.xml BEFORE anything in this process opens the "bedtime" prefs or loads
     * Levels. [dimming]/[quiet]: a number, "missing", or "string:<text>" (wrong type);
     * [corrupt] writes a file that is not XML. Deletes bedtime.xml.bak (SharedPreferences
     * would restore from it).
     */
    fun seed(dimming: String, quiet: String, corrupt: Boolean) {
        dir.mkdirs()
        backup.delete()
        if (corrupt) {
            file.writeText("this is not <map> XML \u0000\u0001 <int name=\"dimming\" value=\"3\"")
            return
        }
        fun entry(key: String, v: String): String = when {
            v == "missing" -> ""
            v.startsWith("string:") -> "    <string name=\"$key\">${v.removePrefix("string:")}</string>\n"
            else -> "    <int name=\"$key\" value=\"${v.toInt()}\" />\n"
        }
        file.writeText(
            "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n" +
                entry(DIMMING, dimming) + entry(QUIET, quiet) + "</map>\n",
        )
    }

    // ------------------------------------------------------------------ the card, without a Compose rule

    /** Screen bounds of a Compose node exposed as a resource id (MainActivity sets testTagsAsResourceId). */
    fun boundsOf(tag: String): Rect {
        val o = device.wait(Until.findObject(By.pkg(PKG).res(tag)), TIMEOUT)
        assertNotNull("no node \"$tag\" visible to UiAutomator", o)
        return o!!.visibleBounds
    }

    /** The x of level [level] on a slider with bounds [r]: (L-1)/9 along the track, 4% insets. */
    private fun xOf(r: Rect, level: Int) = r.left + r.width() * (0.04f + (level - 1) / 9f * 0.92f)

    /**
     * Sets a slider on the card like a user: the finger goes down on the thumb (the current
     * level) and moves toward [target] in steps smaller than one level until [flow] shows
     * [target], then lifts. (Pressing away from the thumb and then dragging is unreliable
     * with the M3 Slider.)
     */
    fun dragSliderTo(tag: String, flow: StateFlow<Int>, target: Int) {
        val r = boundsOf(tag)
        val y = r.exactCenterY()
        val minX = r.left + r.width() * 0.02f
        val maxX = r.right - r.width() * 0.02f
        val step = r.width() / 9f / 4f
        var x = xOf(r, flow.value)
        val finger = ControlBox.Finger(x, y)
        try {
            Thread.sleep(100)
            while (flow.value != target) {
                val dir = if (target > flow.value) 1 else -1
                if ((dir > 0 && x >= maxX) || (dir < 0 && x <= minX)) fail("$tag never reached level $target (at ${flow.value})")
                x = (x + dir * step).coerceIn(minX, maxX)
                finger.moveTo(x, y)
                Thread.sleep(40)
            }
            Thread.sleep(100)
        } finally {
            finger.up()
        }
        if (flow.value != target) fail("$tag moved off level $target when the finger was lifted (at ${flow.value})")
    }

    /**
     * Polls Bedtime's window with UiAutomator (real time, no Compose rule) until the card shows
     * "Dimming [dimming]" and "Quiet [quiet]". Fails if a label shows 10 on the way when the
     * expected level is not 10 (the card must never flash 10).
     */
    fun awaitLabelsNever10(dimming: Int, quiet: Int, timeoutMs: Long = 15_000) {
        val dName = Bedtime.str(R.string.dimming)
        val qName = Bedtime.str(R.string.quiet)
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < end) {
            if (dimming != 10 && device.hasObject(By.pkg(PKG).text("$dName 10"))) fail("the card showed \"$dName 10\" before \"$dName $dimming\"")
            if (quiet != 10 && device.hasObject(By.pkg(PKG).text("$qName 10"))) fail("the card showed \"$qName 10\" before \"$qName $quiet\"")
            if (device.hasObject(By.pkg(PKG).text("$dName $dimming")) && device.hasObject(By.pkg(PKG).text("$qName $quiet"))) return
            Thread.sleep(20)
        }
        val shown = device.findObjects(By.pkg(PKG).textStartsWith(dName)).map { it.text } +
            device.findObjects(By.pkg(PKG).textStartsWith(qName)).map { it.text }
        fail("the card did not show \"$dName $dimming\" and \"$qName $quiet\" within ${timeoutMs}ms (shown: $shown)")
    }
}
