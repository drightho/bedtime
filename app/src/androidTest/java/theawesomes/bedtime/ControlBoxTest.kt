package theawesomes.bedtime

import android.graphics.Rect
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import theawesomes.bedtime.Bedtime.PKG
import theawesomes.bedtime.Bedtime.TIMEOUT
import theawesomes.bedtime.Bedtime.device
import theawesomes.bedtime.Bedtime.foregroundNotifications
import theawesomes.bedtime.Bedtime.isServiceForeground
import theawesomes.bedtime.Bedtime.isServiceRunning
import theawesomes.bedtime.Bedtime.onText
import theawesomes.bedtime.Bedtime.stopText
import theawesomes.bedtime.Bedtime.str
import theawesomes.bedtime.Bedtime.waitFor
import theawesomes.bedtime.ControlBox.DIMMING_LABEL
import theawesomes.bedtime.ControlBox.DIMMING_SLIDER
import theawesomes.bedtime.ControlBox.QUIET_LABEL
import theawesomes.bedtime.ControlBox.QUIET_SLIDER
import theawesomes.bedtime.ControlBox.SETTLE_MS
import theawesomes.bedtime.ControlBox.dp
import java.util.Collections

/**
 * Story #124, the control box on the REAL MainActivity: (a) centred card over the launcher and
 * over a full-screen app, (b) content and slider direction (LTR), (c) live drag and clamping,
 * (d) closing by a tap outside and by Back, (e) last levels on reopen and saved levels at each start (#125),
 * (f) contrast at Dimming level 10. Runs in a plain connectedDebugAndroidTest (permissions are
 * granted from the test; no setup by a script). RTL and text size: ControlBoxComposableTest.
 * Splash (g): SplashTest.
 */
@RunWith(AndroidJUnit4::class)
class ControlBoxTest {

    @get:Rule
    val rule = createEmptyComposeRule()

    @Before
    fun setUp() {
        Bedtime.stopEverything()
        Bedtime.grantAll()
        Levels.setDimming(10)
        Levels.setQuiet(10)
    }

    @After
    fun tearDown() {
        Bedtime.stopEverything()
        ControlBox.finishFullScreenApp()
    }

    private fun assertLabels(dimming: Int, quiet: Int) {
        ControlBox.waitForLabel(rule, DIMMING_LABEL, "Dimming $dimming")
        ControlBox.waitForLabel(rule, QUIET_LABEL, "Quiet $quiet")
        rule.waitForIdle()
        ControlBox.assertIsLevelSlider(ControlBox.node(rule, DIMMING_SLIDER), "Dimming slider", dimming)
        ControlBox.assertIsLevelSlider(ControlBox.node(rule, QUIET_SLIDER), "Quiet slider", quiet)
    }

    private fun assertBedtimeKeepsRunning(dimming: Int, quiet: Int) {
        assertTrue("service no longer in the foreground", isServiceForeground())
        assertEquals("Bedtime's notification is gone", 1, foregroundNotifications().size)
        assertEquals("Levels.dimming changed by closing the card", dimming, Levels.dimming.value)
        assertEquals("Levels.quiet changed by closing the card", quiet, Levels.quiet.value)
    }

    /** The test app stays visible and is not stopped while the card is over it. */
    private fun assertTestAppVisibleNotStopped() {
        val state = ControlBox.fullScreenAppState()
        assertTrue("test app activity state is \"$state\", expected PAUSED or RESUMED", state == "PAUSED" || state == "RESUMED")
        assertTrue("dumpsys does not report the test app's activity visible", ControlBox.fullScreenAppVisible())
    }

    private fun assertMagentaAroundCard() {
        Thread.sleep(SETTLE_MS)
        val card = ControlBox.cardRect(rule)
        val shot = ControlBox.screenshot()
        ControlBox.assertCentred(card, shot.width, shot.height)
        // #126: the dimming overlay is real now, so at Dimming level L the test app shows through
        // dimmed to L x 10% (identical to the plain colour at level 10).
        val expected = Dimming.dimmedPixel(FullScreenTestActivity.COLOR, Levels.dimming.value)
        val f = ControlBox.fractionUnchangedAround(shot, card) { _, _ -> expected }
        assertTrue("only ${"%.1f".format(f * 100)}% of the pixels around the card show the test app (need 90%)", f >= 0.9)
    }

    // ------------------------------------------------------------------ (a)

    /** (a) launcher open with Bedtime on: centred card, the launcher visible around it. */
    @Test
    fun launcherOpen_showsCentredCard_launcherVisibleAround() {
        ControlBox.openOn(rule)
        ControlBox.closeWithBack()
        device.pressHome()
        Thread.sleep(SETTLE_MS)
        val home = ControlBox.screenshot()

        Bedtime.openFromLauncher()
        ControlBox.waitForCard(rule)
        Thread.sleep(SETTLE_MS)
        val card = ControlBox.cardRect(rule)
        val shot = ControlBox.screenshot()
        ControlBox.assertCentred(card, shot.width, shot.height)
        val f = ControlBox.fractionUnchangedAround(shot, card) { x, y -> home.getPixel(x, y) }
        assertTrue("only ${"%.1f".format(f * 100)}% of the pixels around the card still show the launcher (need 90%)", f >= 0.9)
    }

    /** (a) notification tap over a full-screen app: card over it, the app visible around it and not stopped. */
    @Test
    fun notificationOpen_overFullScreenApp_cardOverApp_appNotStopped() {
        ControlBox.openOn(rule)
        ControlBox.closeWithBack()
        ControlBox.startFullScreenApp()

        ControlBox.openFromNotification(rule)
        Bedtime.assertOnScreen(onText)
        assertMagentaAroundCard()
        assertTestAppVisibleNotStopped()

        ControlBox.closeWithBack()
        val status = ControlBox.fullScreenAppStatus()
        assertNotNull("test app status not readable after closing the card", status)
        assertTrue("the test app was stopped while the card was open ($status)", status!!.endsWith("stops=0"))
    }

    /**
     * (a)(e) card left open with Home, then the notification over a full-screen app: the card
     * shows the last levels, the app stays visible and is not stopped.
     */
    @Test
    fun notificationOpen_afterHome_overFullScreenApp_showsLastLevels_appNotStopped() {
        ControlBox.openOn(rule)
        ControlBox.setLevels(7, 4)
        assertLabels(7, 4)
        device.pressHome()
        assertTrue("Bedtime still in front after Home", device.wait(Until.gone(By.pkg(PKG).depth(0)), TIMEOUT))
        ControlBox.startFullScreenApp()

        ControlBox.openFromNotification(rule)
        assertLabels(7, 4)
        assertMagentaAroundCard()
        assertTestAppVisibleNotStopped()
        assertEquals(7, Levels.dimming.value)
        assertEquals(4, Levels.quiet.value)
    }

    // ------------------------------------------------------------------ (b)

    /** (b) the "on" card: #123's text and Stop, exactly two level sliders with their label rows. */
    @Test
    fun onState_cardHoldsOnTextStop_andExactlyTwoLevelSliders() {
        assertEquals("Dimming", ControlBox.stringByName("dimming"))
        assertEquals("Quiet", ControlBox.stringByName("quiet"))
        ControlBox.openOn(rule)
        ControlBox.assertInsideCard(rule, onText)
        ControlBox.assertInsideCard(rule, stopText)
        assertFalse(
            "refused-notifications warning shown although notifications are allowed",
            device.hasObject(By.pkg(PKG).text(str(R.string.notification_refused_warning))),
        )
        assertEquals("number of sliders in the card", 2, ControlBox.slidersInCard(rule).size)
        assertLabels(10, 10)
        ControlBox.setLevels(7, 4)
        assertLabels(7, 4)
    }

    private fun tapEnd(tag: String, leftEnd: Boolean) {
        val r = ControlBox.screenRect(ControlBox.node(rule, tag))
        // 4% of the width from the end: closer to the end level than to its neighbour (11% away).
        val x = if (leftEnd) r.left + (r.width() * 0.04f).toInt() else r.right - (r.width() * 0.04f).toInt()
        assertTrue(device.click(x, r.centerY()))
    }

    /** (b) left-to-right: level 1 at the left end, level 10 at the right end, for both sliders. */
    @Test
    fun sliders_ltr_level1AtLeftEnd_level10AtRightEnd() {
        ControlBox.openOn(rule)
        ControlBox.setLevels(5, 5)
        assertLabels(5, 5)
        tapEnd(DIMMING_SLIDER, leftEnd = true)
        waitFor("Dimming 1 after a tap at the left end", 5_000) { Levels.dimming.value == 1 }
        tapEnd(QUIET_SLIDER, leftEnd = true)
        waitFor("Quiet 1 after a tap at the left end", 5_000) { Levels.quiet.value == 1 }
        assertLabels(1, 1)
        tapEnd(DIMMING_SLIDER, leftEnd = false)
        waitFor("Dimming 10 after a tap at the right end", 5_000) { Levels.dimming.value == 10 }
        tapEnd(QUIET_SLIDER, leftEnd = false)
        waitFor("Quiet 10 after a tap at the right end", 5_000) { Levels.quiet.value == 10 }
        assertLabels(10, 10)
    }

    // ------------------------------------------------------------------ (c)

    /**
     * Drags the slider [tag] from level [from] to [to] in moves smaller than one step, about 40 ms
     * apart, while a collector on Dispatchers.Unconfined records [flow]. Checks the label while the
     * finger is still down, and returns the values seen BEFORE the finger is lifted.
     */
    private fun dragAndCollect(tag: String, label: String, name: String, flow: StateFlow<Int>, from: Int, to: Int): List<Int> {
        val r: Rect = ControlBox.screenRect(ControlBox.node(rule, tag))
        val edge = r.width() * 0.04f // inside the track, closer to the end level than to its neighbour
        val leftX = r.left + edge
        val rightX = r.right - edge
        val startX = if (from == 1) leftX else rightX
        val endX = if (to == 1) leftX else rightX
        val y = r.exactCenterY()
        val step = (r.width() / 9f) / 4f
        val seen = Collections.synchronizedList(mutableListOf<Int>())
        val job = CoroutineScope(Dispatchers.Unconfined).launch { flow.collect { seen += it } }
        try {
            val finger = ControlBox.Finger(startX, y)
            try {
                Thread.sleep(100)
                var x = startX
                val dir = if (endX > startX) 1 else -1
                var checkedMiddle = false
                while ((endX - x) * dir > 0) {
                    x = if ((endX - x) * dir <= step) endX else x + dir * step
                    finger.moveTo(x, y)
                    Thread.sleep(40)
                    if (!checkedMiddle && abs(x - (startX + endX) / 2) <= step) {
                        // Finger still down in the middle of the track: the label shows the current level.
                        rule.waitForIdle()
                        ControlBox.waitForLabel(rule, label, "$name ${flow.value}")
                        checkedMiddle = true
                    }
                }
                Thread.sleep(200)
                rule.waitForIdle()
                ControlBox.waitForLabel(rule, label, "$name $to")
                return seen.toList() // snapshot before the finger is lifted
            } finally {
                finger.up()
            }
        } finally {
            job.cancel()
        }
    }

    private fun abs(f: Float) = kotlin.math.abs(f)

    /** (c) dragging Dimming 10 -> 1 publishes 10, 9, ..., 1 to Levels.dimming before the finger is lifted. */
    @Test
    fun dragDimming_publishesEveryLevel_whileFingerDown() {
        ControlBox.openOn(rule)
        assertLabels(10, 10)
        val seen = dragAndCollect(DIMMING_SLIDER, DIMMING_LABEL, "Dimming", Levels.dimming, 10, 1)
        assertEquals("Levels.dimming values seen while the finger was down", (10 downTo 1).toList(), seen)
        assertEquals("Quiet changed by the Dimming slider", 10, Levels.quiet.value)
        assertLabels(1, 10)
    }

    /** (c) dragging Quiet 1 -> 10 publishes 1, 2, ..., 10 to Levels.quiet before the finger is lifted. */
    @Test
    fun dragQuiet_publishesEveryLevel_whileFingerDown() {
        ControlBox.openOn(rule)
        ControlBox.setLevels(10, 1)
        assertLabels(10, 1)
        val seen = dragAndCollect(QUIET_SLIDER, QUIET_LABEL, "Quiet", Levels.quiet, 1, 10)
        assertEquals("Levels.quiet values seen while the finger was down", (1..10).toList(), seen)
        assertEquals("Dimming changed by the Quiet slider", 10, Levels.dimming.value)
        assertLabels(10, 10)
    }

    /** (c) on the device too: Levels clamps to 1..10 (the JVM LevelsTest checks the same). */
    @Test
    fun levels_clampTo1to10_onDevice() {
        for ((value, want) in listOf(0 to 1, -5 to 1, Int.MIN_VALUE to 1, 11 to 10, Int.MAX_VALUE to 10)) {
            ControlBox.setLevels(5, 5)
            Levels.setDimming(value)
            Levels.setQuiet(value)
            assertEquals("dimming $value", want, Levels.dimming.value)
            assertEquals("quiet $value", want, Levels.quiet.value)
        }
        for (l in 1..10) {
            ControlBox.setLevels(l, 11 - l)
        }
    }

    // ------------------------------------------------------------------ (d)

    private fun openCardOverFullScreenApp(dimming: Int, quiet: Int) {
        ControlBox.openOn(rule)
        ControlBox.setLevels(dimming, quiet)
        ControlBox.closeWithBack()
        ControlBox.startFullScreenApp()
        ControlBox.openFromNotification(rule)
        assertLabels(dimming, quiet)
        Thread.sleep(SETTLE_MS)
    }

    private fun assertTestAppInFrontUntouched() {
        assertTrue("the test app is not in front again", device.wait(Until.hasObject(By.pkg(ControlBox.TEST_PKG).depth(0)), TIMEOUT))
        assertEquals("the tap reached the test app, or it was stopped", "touches=0 stops=0", ControlBox.fullScreenAppStatus())
    }

    /** (d) a tap outside the card closes it; the tap does not reach the app; Bedtime keeps running. */
    @Test
    fun tapOutside_closesCard_tapNotPassedToApp_bedtimeKeepsRunning() {
        openCardOverFullScreenApp(3, 6)
        ControlBox.tapOutsideCard(rule)
        ControlBox.waitUntilClosed("a tap outside the card")
        assertBedtimeKeepsRunning(3, 6)
        assertTestAppInFrontUntouched()
        Bedtime.assertStays("service keeps running", 2_000) { isServiceRunning() }
    }

    /** (d) Back closes the card; Bedtime keeps running and the levels stay. */
    @Test
    fun back_closesCard_bedtimeKeepsRunning() {
        openCardOverFullScreenApp(8, 2)
        ControlBox.closeWithBack()
        assertBedtimeKeepsRunning(8, 2)
        assertTestAppInFrontUntouched()
        Bedtime.assertStays("service keeps running", 2_000) { isServiceRunning() }
    }

    // ------------------------------------------------------------------ (e)

    /** (e) reopening from the launcher after closing the card shows the last levels. */
    @Test
    fun reopenFromLauncher_afterClose_showsLastLevels() {
        ControlBox.openOn(rule)
        ControlBox.setLevels(7, 4)
        assertLabels(7, 4)
        ControlBox.tapOutsideCard(rule)
        ControlBox.waitUntilClosed("a tap outside the card")
        Bedtime.openFromLauncher()
        ControlBox.waitForCard(rule)
        assertLabels(7, 4)
        ControlBox.closeWithBack()
        Bedtime.openFromLauncher()
        ControlBox.waitForCard(rule)
        assertLabels(7, 4)
    }

    /** (e) reopening from the notification after closing the card shows the last levels. */
    @Test
    fun reopenFromNotification_afterClose_showsLastLevels() {
        ControlBox.openOn(rule)
        ControlBox.setLevels(2, 9)
        assertLabels(2, 9)
        ControlBox.closeWithBack()
        ControlBox.openFromNotification(rule)
        assertLabels(2, 9)
    }

    /**
     * (e) as changed by #125: a start of Bedtime (with it stopped before, and after a Stop) shows
     * the saved levels, not 10. (10 only on the very first start: #125's LevelsGatedTest.)
     */
    @Test
    fun everyStart_showsSavedLevels() {
        ControlBox.setLevels(3, 4) // Bedtime is stopped (setUp)
        ControlBox.openOn(rule)
        waitFor("Levels 3/4 kept at start", 5_000) { Levels.dimming.value == 3 && Levels.quiet.value == 4 }
        assertLabels(3, 4)

        ControlBox.setLevels(2, 9)
        assertLabels(2, 9)
        device.findObject(By.pkg(PKG).text(stopText)).click()
        waitFor("service stopped by the card's Stop") { !isServiceRunning() }
        waitFor("task removed after Stop", 5_000) { Bedtime.appTasks().isEmpty() }

        ControlBox.openOn(rule)
        waitFor("Levels 2/9 kept at the start after Stop", 5_000) { Levels.dimming.value == 2 && Levels.quiet.value == 9 }
        assertLabels(2, 9)
    }

    /** (e) as changed by #125: after a Stop from the notification, the next start shows the saved levels. */
    @Test
    fun notificationStop_thenLauncherOpen_showsSavedLevels() {
        ControlBox.openOn(rule)
        ControlBox.setLevels(2, 9)
        assertLabels(2, 9)
        device.pressHome()
        assertTrue("Bedtime still in front after Home", device.wait(Until.gone(By.pkg(PKG).depth(0)), TIMEOUT))

        val title = Bedtime.openShadeAndFindNotification()
        Bedtime.findStopActionInShade(title).click()
        waitFor("service stopped by the notification's Stop") { !isServiceRunning() }
        Bedtime.closeShade()
        waitFor("task removed after Stop", 5_000) { Bedtime.appTasks().isEmpty() }

        ControlBox.openOn(rule)
        waitFor("Levels 2/9 kept at the start after the notification's Stop", 5_000) {
            Levels.dimming.value == 2 && Levels.quiet.value == 9
        }
        assertLabels(2, 9)
    }

    /** (e) a card left open with Home and brought back from the launcher shows the last levels. */
    @Test
    fun launcherOpen_afterHome_showsLastLevels() {
        ControlBox.openOn(rule)
        ControlBox.setLevels(7, 4)
        assertLabels(7, 4)
        device.pressHome()
        assertTrue("Bedtime still in front after Home", device.wait(Until.gone(By.pkg(PKG).depth(0)), TIMEOUT))

        Bedtime.openFromLauncher()
        ControlBox.waitForCard(rule)
        assertLabels(7, 4)
        assertEquals(7, Levels.dimming.value)
        assertEquals(4, Levels.quiet.value)
    }

    // ------------------------------------------------------------------ (f)

    /**
     * (f) at Dimming level 10: the label texts, the level numbers, each slider's active track and
     * its thumb have a contrast ratio of at least 7:1 against the card background (screenshot,
     * cropped to the card). Text size: ControlBoxComposableTest.
     */
    @Test
    fun contrast_labelsNumbersThumbAndActiveTrack_atLeast7to1_atLevel10() {
        ControlBox.openOn(rule)
        assertLabels(10, 10)
        Thread.sleep(SETTLE_MS)
        val card = ControlBox.cardRect(rule)
        val shot = ControlBox.screenshot()
        val bg = ControlBox.dominantColour(shot, card)!!
        val failures = mutableListOf<String>()
        fun check(what: String, r: Rect) {
            val c = ControlBox.elementColour(shot, r, bg)
            if (c == null) { failures += "$what: no colour different from the card background ${ControlBox.hex(bg)}"; return }
            val ratio = ControlBox.contrast(c, bg)
            if (ratio < 7.0) failures += "$what: ${ControlBox.hex(c)} on ${ControlBox.hex(bg)} = ${"%.2f".format(ratio)}:1"
        }
        for (label in listOf(DIMMING_LABEL, QUIET_LABEL)) {
            val texts = ControlBox.textNodes(rule, label)
            assertTrue("no text in $label", texts.isNotEmpty())
            texts.forEach { n ->
                val t = n.config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString { it.text }
                check("$label text \"$t\"", ControlBox.screenRect(n))
            }
        }
        for (slider in listOf(DIMMING_SLIDER, QUIET_SLIDER)) {
            val r = ControlBox.screenRect(ControlBox.node(rule, slider))
            check("$slider active track (whole slider at level 10)", r)
            // Thumb at the right end at level 10: a box as wide as the slider is high, at the right end.
            check("$slider thumb (right end)", Rect(r.right - r.height(), r.top, r.right, r.bottom))
        }
        assertTrue("contrast below 7:1:\n" + failures.joinToString("\n"), failures.isEmpty())
    }
}
