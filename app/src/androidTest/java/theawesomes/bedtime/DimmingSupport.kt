package theawesomes.bedtime

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import androidx.compose.ui.graphics.toArgb
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import theawesomes.bedtime.Bedtime.PKG
import theawesomes.bedtime.Bedtime.TIMEOUT
import theawesomes.bedtime.Bedtime.context
import theawesomes.bedtime.Bedtime.device
import theawesomes.bedtime.ui.theme.ControlBoxBackground
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Shared helpers for the story #126 instrumented tests (dimming overlay).
 *
 * Agreed pins (design round, comment #165 + the story's decisions):
 *  - the dimming service is an accessibility service, component [SERVICE]; tests grant/revoke
 *    it through `settings put secure enabled_accessibility_services` (preserving the other
 *    entries) plus `accessibility_enabled 1` when enabling, and wait for the system to bind it.
 *    A programmatic settings change shows no confirmation dialog.
 *  - decision 4: at level L the screen shows L x 10% brightness, i.e. every pixel is
 *    multiplied by (1 - alpha) with alpha = (10 - L) / 10, pixel value scaling, no gamma.
 *    The helpers here compute the expected values independently of the production [dimmingAlpha]
 *    (which the JVM tests pin separately), so a wrong mapping fails on the device too.
 *  - the overlay window is identified in `dumpsys window windows` by a line mentioning Bedtime's
 *    package; callers must have MainActivity closed (its window would also match) and the test
 *    app's windows (theawesomes.bedtime.test) never match.
 */
object Dimming {

    /** The accessibility service of #126, flattened: what `enabled_accessibility_services` holds. */
    const val SERVICE = "theawesomes.bedtime/.DimmingService"

    /** Time the overlay gets to follow a level change before a screenshot is sampled. */
    const val SETTLE_MS = 1_000L

    /**
     * Pause between clearing and re-writing `enabled_accessibility_services` when enabling, so the
     * accessibility framework processes the removal before the re-add and restarts the bind (see
     * [setServiceEnabled]).
     */
    const val BIND_SETTLE_MS = 2_000L

    /** Standard pixel agreement: at least this fraction of sampled pixels within +/-8 per channel. */
    const val FRACTION = 0.9

    /**
     * D9 floor (tester's choice, following #124's +/-8-per-channel precedent): at level 1 the
     * brightest content pixel of the card must keep at least this value per channel. White
     * content dims to ~26 (255 x 0.1), so the floor passes a correct overlay with margin while
     * anything dimmer than ~94% black (i.e. "completely black" within the +/-8 noise band) fails.
     */
    const val D9_FLOOR = 16

    /** (e) D10 band (tester's choice): the new darkness must be visible within this delay. */
    const val DELAY_BAND_MS = 2_000L

    // ------------------------------------------------------------------ the accessibility permission

    /** The raw Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES value ("", "null" or a list). */
    fun enabledServicesRaw(): String {
        val out = Bedtime.shell("settings get secure enabled_accessibility_services").trim()
        return if (out == "null") "" else out
    }

    /** Whether [SERVICE] is in the enabled list (via the production predicate). */
    fun serviceEnabled(): Boolean = isAccessibilityServiceEnabled(enabledServicesRaw(), SERVICE)

    /**
     * Adds or removes [SERVICE] from the enabled list, preserving every other entry. Enabling
     * also flips the accessibility master switch on; disabling leaves it alone.
     *
     * Enabling first REMOVES the entry and lets the framework settle before re-adding it. A bare
     * `settings put` of a value that already contains the service is a no-op for the accessibility
     * framework: when Bedtime's process has died (am instrument force-stops it, a revoke kills
     * it), `dumpsys accessibility` lists the service under "Crashed services" and re-writing the
     * same value never rebinds it, so [waitForServiceBound] would hang. The remove-then-add cycle
     * forces a fresh bind. (The bind itself also needs [Bedtime.UI_AUTOMATION_FLAGS]: a default
     * UiAutomation suppresses every other accessibility service.)
     */
    fun setServiceEnabled(enabled: Boolean) {
        val others = enabledServicesRaw().split(":").filter { it.isNotBlank() && it != SERVICE }
        val list = if (enabled) others + SERVICE else others
        if (enabled) {
            // Force a fresh bind: drop the entry, let the framework process the removal, then add it back.
            Bedtime.shell("settings delete secure enabled_accessibility_services")
            Thread.sleep(BIND_SETTLE_MS)
        }
        if (list.isEmpty()) {
            Bedtime.shell("settings delete secure enabled_accessibility_services")
        } else {
            // No surrounding quotes: UiAutomation.executeShellCommand passes each whitespace-separated
            // token straight to the settings provider without a shell to strip quoting, so quotes would
            // be stored literally ('pkg/.Svc') and never exact-match the service. Service components
            // contain no whitespace, so the unquoted form is safe (same as BedtimeTestSupport.setOverlayAllowed).
            Bedtime.shell("settings put secure enabled_accessibility_services ${list.joinToString(":")}")
        }
        if (enabled) Bedtime.shell("settings put secure accessibility_enabled 1")
        assertTrue("setting the service enabled failed", serviceEnabled() == enabled)
    }

    /** Waits until the system has bound [SERVICE] (it appears in the services dump). */
    fun waitForServiceBound(timeoutMs: Long = TIMEOUT) =
        Bedtime.waitFor("accessibility service $SERVICE bound") {
            Bedtime.shell("dumpsys activity services $SERVICE").contains("ServiceRecord{")
        }

    // ------------------------------------------------------------------ the overlay window

    /**
     * True when `dumpsys window windows` lists a window belonging to Bedtime (the overlay).
     * MainActivity must be closed for this to mean "the overlay is showing"; the test app's
     * windows live in theawesomes.bedtime.test and never match.
     */
    fun overlayWindowPresent(): Boolean =
        Bedtime.shell("dumpsys window windows").lines().any {
            it.contains(PKG) && !it.contains("$PKG.test")
        }

    fun waitForOverlay(timeoutMs: Long = 5_000) =
        Bedtime.waitFor("the dimming overlay window to appear") { overlayWindowPresent() }

    fun waitForNoOverlay(timeoutMs: Long = 5_000) =
        Bedtime.waitFor("the dimming overlay window to disappear") { !overlayWindowPresent() }

    // ------------------------------------------------------------------ scenes

    /** Sets the Dimming level and opens Bedtime like the launcher does; waits for the "on" card. */
    fun startOn(level: Int) {
        Levels.setDimming(level)
        Bedtime.openFromLauncher()
        Bedtime.assertOnScreen(Bedtime.onText)
        Bedtime.waitFor("service in the foreground") { Bedtime.isServiceForeground() }
    }

    /** Closes the card with Back and waits until MainActivity is gone. */
    fun closeCard() = ControlBox.closeWithBack()

    /** Goes to the launcher home screen and lets the transition settle. */
    fun home() {
        device.pressHome()
        Thread.sleep(SETTLE_MS)
    }

    // ------------------------------------------------------------------ rotation

    private var rotationSaved: Pair<String, String>? = null

    /**
     * Rotates the display like the emulator's rotation settings do (0 = portrait, 1 = rotated
     * 90 degrees). Waits until a screenshot confirms the new orientation, then settles.
     *
     * `user_rotation` alone is not enough on a phone: the app in front can veto it with its
     * requested orientation, and the Pixel launcher requests SCREEN_ORIENTATION_NOSENSOR, so with
     * the home screen in front the display stays portrait (story #126 testing: this, not the
     * emulator image, is why rotation looked "ignored" on Medium_Phone_API_37.0). The display is
     * therefore also fixed to the user rotation (`cmd window fixed-to-user-rotation enabled`),
     * which makes it follow `user_rotation` whatever the front app requests; [restoreRotation]
     * resets that to the default. If the display still does not rotate the test is SKIPPED
     * (a device capability the app does not control).
     */
    fun rotateTo(degrees: Int) {
        if (rotationSaved == null) {
            rotationSaved =
                Bedtime.shell("settings get system accelerometer_rotation").trim() to
                Bedtime.shell("settings get system user_rotation").trim()
        }
        Bedtime.shell("cmd window fixed-to-user-rotation enabled")
        Bedtime.shell("settings put system accelerometer_rotation 0")
        Bedtime.shell("settings put system user_rotation $degrees")
        val end = System.currentTimeMillis() + Bedtime.TIMEOUT
        var rotated = false
        while (System.currentTimeMillis() < end) {
            val shot = ControlBox.screenshot()
            rotated = when (degrees) {
                0 -> shot.width <= shot.height
                else -> shot.width > shot.height
            }
            if (rotated) break
            Thread.sleep(250)
        }
        assumeTrue(
            "this device does not apply display rotation (user_rotation with " +
                "fixed-to-user-rotation enabled had no effect)",
            rotated,
        )
        Thread.sleep(SETTLE_MS)
    }

    /** Restores the rotation settings [rotateTo] found, if it changed them. */
    fun restoreRotation() {
        val (accel, user) = rotationSaved ?: return
        rotationSaved = null
        Bedtime.shell("cmd window fixed-to-user-rotation default")
        Bedtime.shell("settings put system accelerometer_rotation $accel")
        if (user == "null" || user.isEmpty()) {
            Bedtime.shell("settings delete system user_rotation")
        } else {
            Bedtime.shell("settings put system user_rotation $user")
        }
        Thread.sleep(SETTLE_MS)
    }

    // ------------------------------------------------------------------ pixel maths (decision 4)

    /** The alpha of level L, computed here independently of the production [dimmingAlpha]. */
    fun alphaOf(level: Int): Float = (Levels.MAX - level) / Levels.MAX.toFloat()

    /** What [baseline] looks like at level [level]: every channel x (1 - alpha), rounded. */
    fun dimmedPixel(baseline: Int, level: Int): Int {
        val f = 1f - alphaOf(level)
        return Color.argb(
            255,
            (Color.red(baseline) * f).roundToInt(),
            (Color.green(baseline) * f).roundToInt(),
            (Color.blue(baseline) * f).roundToInt(),
        )
    }

    private val step: Int get() = max(4, (4 * ControlBox.dp).toInt())

    /**
     * Fraction of sampled pixels in [area] whose colour is within +/-8 per channel (the repo's
     * fixed tolerance) of [expected] at the same position. The lambda parameter is last so the
     * trailing-lambda call form works (Kotlin binds it to the last parameter only).
     */
    fun fractionMatching(shot: Bitmap, area: Rect, expected: (x: Int, y: Int) -> Int): Double {
        var total = 0
        var match = 0
        for (y in area.top until area.bottom step step) for (x in area.left until area.right step step) {
            total++
            if (ControlBox.close(shot.getPixel(x, y), expected(x, y))) match++
        }
        assertTrue("no pixels in $area to compare", total > 0)
        return match.toDouble() / total
    }

    /**
     * Takes screenshots until at least [want] of [area]'s sampled pixels match [expected] (+/-8),
     * for up to [timeoutMs]; returns the last measured fraction (the caller asserts). [expected]
     * is last so the trailing-lambda call form works.
     */
    fun awaitFraction(
        area: Rect,
        want: Double = FRACTION,
        timeoutMs: Long = 5_000L,
        expected: (x: Int, y: Int) -> Int,
    ): Double {
        val end = SystemClock.uptimeMillis() + timeoutMs
        var fraction = 0.0
        while (SystemClock.uptimeMillis() < end) {
            fraction = fractionMatching(ControlBox.screenshot(), area, expected)
            if (fraction >= want) return fraction
            Thread.sleep(150)
        }
        return fraction
    }

    /** Mean WCAG luminance of [area]'s sampled pixels (for the monotonicity check of (b)). */
    fun meanLuminance(shot: Bitmap, area: Rect): Double {
        var total = 0
        var sum = 0.0
        for (y in area.top until area.bottom step step) for (x in area.left until area.right step step) {
            sum += ControlBox.luminance(shot.getPixel(x, y))
            total++
        }
        return sum / total
    }

    /** The highest single channel value among [area]'s pixels: "is any light content left?". */
    fun brightestChannel(shot: Bitmap, area: Rect): Int {
        var brightest = 0
        for (y in area.top until area.bottom step 2) for (x in area.left until area.right step 2) {
            val p = shot.getPixel(x, y)
            brightest = maxOf(brightest, Color.red(p), Color.green(p), Color.blue(p))
        }
        return brightest
    }

    /** The card's background colour as it looks at level [level] (D9 checks this). */
    fun dimmedCardBackground(level: Int): Int = dimmedPixel(ControlBoxBackground.toArgb(), level)
}