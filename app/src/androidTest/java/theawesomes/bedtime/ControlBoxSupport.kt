package theawesomes.bedtime

import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import theawesomes.bedtime.Bedtime.TIMEOUT
import theawesomes.bedtime.Bedtime.context
import theawesomes.bedtime.Bedtime.device
import theawesomes.bedtime.Bedtime.instrumentation
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Shared helpers for the story #124 tests (control box). Agreed with the dev:
 * Compose test tags [CARD], [DIMMING_SLIDER], [QUIET_SLIDER], [DIMMING_LABEL], [QUIET_LABEL],
 * [SPLASH]; a label row's texts joined with a space read e.g. "Dimming 7"; each slider has
 * ProgressBarRangeInfo 1f..10f with steps = 8.
 */
object ControlBox {
    const val CARD = "controlBox"
    const val DIMMING_SLIDER = "dimmingSlider"
    const val QUIET_SLIDER = "quietSlider"
    const val DIMMING_LABEL = "dimmingLabel"
    const val QUIET_LABEL = "quietLabel"
    const val SPLASH = "splash"

    const val TEST_PKG = "theawesomes.bedtime.test"
    const val TEST_ACTIVITY = "theawesomes.bedtime.FullScreenTestActivity"

    /** Time for window animations to settle before a screenshot. */
    const val SETTLE_MS = 1_500L

    val dp: Float get() = context.resources.displayMetrics.density

    /**
     * Resource ids of strings that #124 adds (`dimming`, `quiet`). Looked up by name so the tests
     * compile before the resources exist; 0 means missing.
     */
    fun stringId(name: String): Int = context.resources.getIdentifier(name, "string", Bedtime.PKG)

    fun stringByName(name: String): String {
        val id = stringId(name)
        assertTrue("string resource `$name` is missing", id != 0)
        return context.getString(id)
    }

    // ------------------------------------------------------------------ Levels

    /** Sets both levels and checks that Levels took them (fails on a stub that ignores setters). */
    fun setLevels(dimming: Int, quiet: Int) {
        Levels.setDimming(dimming)
        Levels.setQuiet(quiet)
        assertEquals("precondition: Levels.setDimming($dimming) took effect", dimming, Levels.dimming.value)
        assertEquals("precondition: Levels.setQuiet($quiet) took effect", quiet, Levels.quiet.value)
    }

    // ------------------------------------------------------------------ Compose access

    private fun nodes(rule: SemanticsNodeInteractionsProvider, matcher: SemanticsMatcher, unmerged: Boolean = false) =
        try {
            rule.onAllNodes(matcher, useUnmergedTree = unmerged).fetchSemanticsNodes(atLeastOneRootRequired = false)
        } catch (e: IllegalStateException) {
            emptyList() // no Compose hierarchy (yet)
        } catch (e: AssertionError) {
            emptyList()
        }

    fun hasTag(rule: ComposeTestRule, tag: String) = nodes(rule, hasTestTag(tag)).isNotEmpty()

    /** Waits until Bedtime's card is shown (MainActivity's Compose content, tag [CARD]). */
    fun waitForCard(rule: ComposeTestRule, timeoutMs: Long = TIMEOUT) {
        try {
            rule.waitUntil(timeoutMs) { hasTag(rule, CARD) }
        } catch (e: Throwable) {
            fail("the control box (Compose test tag \"$CARD\") was not shown within ${timeoutMs}ms")
        }
    }

    fun node(rule: ComposeTestRule, tag: String, unmerged: Boolean = false): SemanticsNode {
        val found = nodes(rule, hasTestTag(tag), unmerged)
        assertTrue("no node with test tag \"$tag\"", found.isNotEmpty())
        assertEquals("more than one node with test tag \"$tag\"", 1, found.size)
        return found.single()
    }

    /** The node's bounds on the screen, in pixels. */
    fun screenRect(n: SemanticsNode): Rect {
        val p = n.positionOnScreen
        return Rect(p.x.roundToInt(), p.y.roundToInt(), (p.x + n.size.width).roundToInt(), (p.y + n.size.height).roundToInt())
    }

    fun cardRect(rule: ComposeTestRule) = screenRect(node(rule, CARD))

    /** All texts of a node and its descendants (unmerged tree), in order. */
    private fun texts(n: SemanticsNode): List<String> {
        val own = (n.config.getOrNull(SemanticsProperties.Text) ?: emptyList()).map { it.text }
        return own + n.children.flatMap { texts(it) }
    }

    /** A label row's texts joined with a space, e.g. "Dimming 7". */
    fun labelText(rule: ComposeTestRule, tag: String): String =
        texts(node(rule, tag, unmerged = true)).joinToString(" ").trim().split(Regex("\\s+")).joinToString(" ")

    /** Non-blank text nodes (unmerged) under a tag: each one's semantics node. */
    fun textNodes(rule: ComposeTestRule, tag: String): List<SemanticsNode> {
        fun walk(n: SemanticsNode): List<SemanticsNode> =
            (if (n.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }?.isNotBlank() == true) listOf(n) else emptyList()) +
                n.children.flatMap { walk(it) }
        return walk(node(rule, tag, unmerged = true))
    }

    fun rangeInfo(n: SemanticsNode): ProgressBarRangeInfo? = n.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)

    /** Range/progress nodes inside the card (merged tree). */
    fun slidersInCard(rule: SemanticsNodeInteractionsProvider): List<SemanticsNode> =
        nodes(rule, SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo) and hasAnyAncestor(hasTestTag(CARD)))

    fun assertIsLevelSlider(n: SemanticsNode, name: String, level: Int) {
        val info = rangeInfo(n)
        assertNotNull("$name has no ProgressBarRangeInfo (not a Slider)", info)
        assertEquals("$name range start", 1f, info!!.range.start, 0f)
        assertEquals("$name range end", 10f, info.range.endInclusive, 0f)
        assertEquals("$name steps (integer levels 1..10)", 8, info.steps)
        assertEquals("$name current value", level.toFloat(), info.current, 0.01f)
    }

    /** Waits until the node with [tag] (merged or not) shows [want]. */
    fun waitForLabel(rule: ComposeTestRule, tag: String, want: String, timeoutMs: Long = 5_000) {
        var last = ""
        try {
            rule.waitUntil(timeoutMs) {
                last = try { labelText(rule, tag) } catch (e: AssertionError) { "<$tag missing>" }
                last == want
            }
        } catch (e: Throwable) {
            fail("label row \"$tag\" shows \"$last\", expected \"$want\"")
        }
    }

    fun assertInsideCard(rule: ComposeTestRule, text: String) {
        val inCard = nodes(rule, androidx.compose.ui.test.hasText(text) and hasAnyAncestor(hasTestTag(CARD)), unmerged = true)
        assertTrue("\"$text\" is not shown inside the control box", inCard.isNotEmpty())
    }

    // ------------------------------------------------------------------ opening and closing

    /** Opens Bedtime from the launcher and waits for the card in the "on" state (after any splash). */
    fun openOn(rule: ComposeTestRule) {
        Bedtime.openFromLauncher()
        waitForCard(rule)
        Bedtime.assertOnScreen(Bedtime.onText)
        Bedtime.waitFor("service in the foreground") { Bedtime.isServiceForeground() }
    }

    /** Taps Bedtime's notification in the shade and waits for the card. */
    fun openFromNotification(rule: ComposeTestRule) {
        Bedtime.openShadeAndFindNotification().click()
        waitForCard(rule)
    }

    fun waitUntilClosed(how: String) =
        Bedtime.waitFor("MainActivity finished after $how", 5_000) { !Bedtime.mainActivityOpen() }

    fun closeWithBack() {
        device.pressBack()
        waitUntilClosed("Back")
    }

    /**
     * A point outside the card and outside the system bars: horizontally centred, halfway between
     * the card's bottom edge and the navigation bar (or, if there is no room below, halfway
     * between the status bar and the card's top edge).
     */
    fun pointOutsideCard(card: Rect): Pair<Int, Int> {
        val area = screenWithoutBars(device.displayWidth, device.displayHeight)
        val margin = (16 * dp).toInt()
        return if (area.bottom - card.bottom > 2 * margin) {
            card.centerX() to (card.bottom + area.bottom) / 2
        } else {
            assertTrue("no room outside the card to tap (card $card, screen $area)", card.top - area.top > 2 * margin)
            card.centerX() to (area.top + card.top) / 2
        }
    }

    fun tapOutsideCard(rule: ComposeTestRule) {
        val (x, y) = pointOutsideCard(cardRect(rule))
        assertTrue("tap at $x,$y failed", device.click(x, y))
    }

    fun assertCentred(card: Rect, w: Int, h: Int) {
        val tol = 48 * dp
        assertTrue("card $card is not smaller than the screen ${w}x$h", card.width() < w && card.height() < h)
        assertTrue("card centre x ${card.centerX()} is more than 48dp from ${w / 2}", abs(card.centerX() - w / 2f) <= tol)
        assertTrue("card centre y ${card.centerY()} is more than 48dp from ${h / 2}", abs(card.centerY() - h / 2f) <= tol)
    }

    // ------------------------------------------------------------------ touch input

    private fun inject(action: Int, downTime: Long, x: Float, y: Float) {
        val ev = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
        ev.source = InputDevice.SOURCE_TOUCHSCREEN
        try {
            assertTrue("injecting $ev failed", Bedtime.uiAutomation.injectInputEvent(ev, true))
        } finally {
            ev.recycle()
        }
    }

    /** A finger that is put down, moved and lifted by hand (UiAutomation), so tests can look in between. */
    class Finger(x: Float, y: Float) {
        private val downTime = SystemClock.uptimeMillis()
        var x = x; private set
        var y = y; private set
        init { inject(MotionEvent.ACTION_DOWN, downTime, x, y) }
        fun moveTo(nx: Float, ny: Float) { x = nx; y = ny; inject(MotionEvent.ACTION_MOVE, downTime, x, y) }
        fun up() = inject(MotionEvent.ACTION_UP, downTime, x, y)
    }

    // ------------------------------------------------------------------ the full-screen test app

    private fun testAppIntent(edit: Boolean = false, showBars: Boolean = false) = Intent()
        .setComponent(ComponentName(TEST_PKG, TEST_ACTIVITY))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        .apply { if (edit) putExtra(FullScreenTestActivity.EXTRA_EDIT, true) }
        .apply { if (showBars) putExtra(FullScreenTestActivity.EXTRA_BARS, true) }

    /**
     * Starts a fresh instance of the full-screen test app (counters at 0) and waits until it is
     * in front. Story #126 (d): [edit] additionally shows a text field to tap and type into.
     * Story #140 (b): [showBars] keeps the system bars shown (the default hides them).
     */
    fun startFullScreenApp(edit: Boolean = false, showBars: Boolean = false) {
        // Otherwise SystemUI shows its one-time "Viewing full screen" hint with a scrim over the app.
        Bedtime.shell("settings put secure immersive_mode_confirmations confirmed")
        fullScreenAppStarted = true
        context.startActivity(testAppIntent(edit, showBars))
        assertNotNull(
            "the full-screen test app did not come to the front",
            device.wait(Until.findObject(By.pkg(TEST_PKG).text("touches=0 stops=0")), TIMEOUT),
        )
        Thread.sleep(SETTLE_MS)
    }

    /**
     * Finishes the test app if this test started it. Call it AFTER Bedtime.stopEverything():
     * starting the finishing activity while MainActivity is open would resume MainActivity
     * again, whose onResume starts the service again (#123).
     */
    fun finishFullScreenApp() {
        if (!fullScreenAppStarted) return
        fullScreenAppStarted = false
        context.startActivity(testAppIntent().putExtra(FullScreenTestActivity.EXTRA_FINISH, true))
        device.wait(Until.gone(By.pkg(TEST_PKG)), 5_000)
        device.pressHome()
    }

    private var fullScreenAppStarted = false

    /** The test app's "touches=N stops=N" text, readable when nothing covers it. */
    fun fullScreenAppStatus(): String? =
        device.wait(Until.findObject(By.pkg(TEST_PKG).textStartsWith("touches=")), TIMEOUT)?.text

    /** The test app's ActivityRecord block from `dumpsys activity activities`. */
    private fun testActivityRecord(): String {
        val dump = Bedtime.shell("dumpsys activity activities")
        val lines = dump.lines()
        val start = lines.indexOfFirst { it.trimStart().startsWith("* Hist") && it.contains("ActivityRecord{") && it.contains("$TEST_PKG/") }
        if (start < 0) return ""
        val indent = lines[start].indexOf('*')
        val out = mutableListOf(lines[start])
        for (l in lines.drop(start + 1)) {
            val i = l.indexOfFirst { !it.isWhitespace() }
            if (i in 0..indent || l.trimStart().startsWith("*")) break
            out += l
        }
        return out.joinToString("\n")
    }

    /** The test app's activity state (e.g. RESUMED, PAUSED, STOPPED) from dumpsys, or "" if not found. */
    fun fullScreenAppState(): String =
        Regex("""\bstate=([A-Z_]+)""").find(testActivityRecord())?.groupValues?.get(1) ?: ""

    /** True when dumpsys reports the test app's activity visible (visibleRequested / mVisibleRequested / visible). */
    fun fullScreenAppVisible(): Boolean =
        Regex("""\bmVisible=true""").containsMatchIn(testActivityRecord())

    // ------------------------------------------------------------------ screenshots and colours

    fun screenshot(): Bitmap {
        val shot = Bedtime.uiAutomation.takeScreenshot()
        assertNotNull("screenshot failed", shot)
        return shot!!.copy(Bitmap.Config.ARGB_8888, false)
    }

    fun dimen(name: String): Int {
        val id = context.resources.getIdentifier(name, "dimen", "android")
        return if (id != 0) context.resources.getDimensionPixelSize(id) else 0
    }

    /** The screen minus the status bar strip at the top and the navigation bar strip at the bottom. */
    fun screenWithoutBars(w: Int, h: Int) = Rect(0, dimen("status_bar_height"), w, h - max(dimen("navigation_bar_height"), (48 * dp).toInt()))

    fun close(a: Int, b: Int, tol: Int = 8) =
        abs(Color.red(a) - Color.red(b)) <= tol && abs(Color.green(a) - Color.green(b)) <= tol && abs(Color.blue(a) - Color.blue(b)) <= tol

    /**
     * Fraction of sampled pixels outside [card] (and outside the system bar strips) whose colour is
     * within ±8 per channel of [expected] at the same position.
     */
    fun fractionUnchangedAround(shot: Bitmap, card: Rect, expected: (x: Int, y: Int) -> Int): Double {
        val area = screenWithoutBars(shot.width, shot.height)
        var total = 0
        var same = 0
        val step = max(4, (4 * dp).toInt())
        for (y in area.top until area.bottom step step) for (x in area.left until area.right step step) {
            if (card.contains(x, y)) continue
            total++
            if (close(shot.getPixel(x, y), expected(x, y))) same++
        }
        assertTrue("no pixels outside the card to compare", total > 0)
        return same.toDouble() / total
    }

    private fun lin(c: Int): Double {
        val s = c / 255.0
        return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }

    fun luminance(c: Int) = 0.2126 * lin(Color.red(c)) + 0.7152 * lin(Color.green(c)) + 0.0722 * lin(Color.blue(c))

    /** WCAG 2 contrast ratio. */
    fun contrast(a: Int, b: Int): Double {
        val la = luminance(a); val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    private fun clipped(r: Rect, shot: Bitmap) =
        Rect(max(0, r.left), max(0, r.top), min(shot.width, r.right), min(shot.height, r.bottom))

    /** The most frequent opaque colour in [r]. */
    fun dominantColour(shot: Bitmap, r: Rect, exclude: (Int) -> Boolean = { false }): Int? {
        val counts = HashMap<Int, Int>()
        val c = clipped(r, shot)
        for (y in c.top until c.bottom) for (x in c.left until c.right) {
            val p = shot.getPixel(x, y) or 0xFF000000.toInt()
            if (!exclude(p)) counts[p] = (counts[p] ?: 0) + 1
        }
        return counts.maxByOrNull { it.value }?.key
    }

    /** Clearly different from the background: some channel differs by more than 48. */
    fun clearlyDifferent(a: Int, b: Int) = !close(a, b, 48)

    /** The colour of the element in [r]: its most frequent colour clearly different from [background]. */
    fun elementColour(shot: Bitmap, r: Rect, background: Int): Int? =
        dominantColour(shot, r) { !clearlyDifferent(it, background) }

    fun hex(c: Int) = String.format("#%06X", c and 0xFFFFFF)
}
