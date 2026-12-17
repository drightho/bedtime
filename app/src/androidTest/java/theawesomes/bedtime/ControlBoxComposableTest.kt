package theawesomes.bedtime

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import theawesomes.bedtime.Bedtime.str
import theawesomes.bedtime.ControlBox.DIMMING_LABEL
import theawesomes.bedtime.ControlBox.DIMMING_SLIDER
import theawesomes.bedtime.ControlBox.QUIET_LABEL
import theawesomes.bedtime.ControlBox.QUIET_SLIDER
import theawesomes.bedtime.ui.theme.BedtimeTheme

/**
 * Story #124, the card composable on its own (MainScreen with the agreed #124 parameters):
 * (b) content per state, two level sliders, label rows, direction in LTR and RTL; (f) text size
 * of the label rows at font scale 1. Runs in a plain connectedDebugAndroidTest.
 */
@RunWith(AndroidJUnit4::class)
class ControlBoxComposableTest {

    @get:Rule
    val rule = createComposeRule()

    private var dimming by mutableStateOf(5)
    private var quiet by mutableStateOf(5)

    private fun show(state: ScreenState, direction: LayoutDirection = LayoutDirection.Ltr) {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalLayoutDirection provides direction,
                LocalDensity provides Density(density.density, fontScale = 1f),
            ) {
                BedtimeTheme {
                    MainScreen(
                        state = state,
                        dimming = dimming,
                        quiet = quiet,
                        onDimmingChange = { dimming = it },
                        onQuietChange = { quiet = it },
                        onContinue = {},
                        onOpenAccessibilitySettings = {},
                        onOpenNotificationSettings = {},
                        onStop = {},
                    )
                }
            }
        }
        rule.waitForIdle()
        assertTrue("the card (test tag \"${ControlBox.CARD}\") is not shown", ControlBox.hasTag(rule, ControlBox.CARD))
    }

    private fun sliderCount() = ControlBox.slidersInCard(rule).size

    /** (b) "on": exactly two level sliders 1..10, with label rows "Dimming 7" and "Quiet 4". */
    @Test
    fun onState_twoLevelSliders_withLabelRows() {
        dimming = 7; quiet = 4
        show(ScreenState.On(notificationsOff = false))
        assertEquals("number of sliders in the card", 2, sliderCount())
        ControlBox.assertIsLevelSlider(ControlBox.node(rule, DIMMING_SLIDER), "Dimming slider", 7)
        ControlBox.assertIsLevelSlider(ControlBox.node(rule, QUIET_SLIDER), "Quiet slider", 4)
        assertEquals("Dimming 7", ControlBox.labelText(rule, DIMMING_LABEL))
        assertEquals("Quiet 4", ControlBox.labelText(rule, QUIET_LABEL))
        ControlBox.assertInsideCard(rule, Bedtime.onText)
        ControlBox.assertInsideCard(rule, Bedtime.stopText)
        dimming = 1; quiet = 10
        rule.waitForIdle()
        assertEquals("Dimming 1", ControlBox.labelText(rule, DIMMING_LABEL))
        assertEquals("Quiet 10", ControlBox.labelText(rule, QUIET_LABEL))
    }

    /** (b) the refused-notifications warning and its button are inside the card, with the sliders. */
    @Test
    fun onState_notificationsOff_warningInsideCard() {
        show(ScreenState.On(notificationsOff = true))
        ControlBox.assertInsideCard(rule, Bedtime.onText)
        ControlBox.assertInsideCard(rule, Bedtime.stopText)
        ControlBox.assertInsideCard(rule, str(R.string.notification_refused_warning))
        ControlBox.assertInsideCard(rule, str(R.string.open_notification_settings))
        assertEquals("number of sliders in the card", 2, sliderCount())
    }

    /** Scope: the permission explanations are inside the card; sliders only in the "on" state. */
    @Test
    fun explanationStates_insideCard_withoutSliders() {
        var state by mutableStateOf<ScreenState>(ScreenState.ExplainNotifications)
        rule.setContent {
            BedtimeTheme {
                MainScreen(
                    state = state, dimming = 10, quiet = 10, onDimmingChange = {}, onQuietChange = {},
                    onContinue = {}, onOpenAccessibilitySettings = {}, onOpenNotificationSettings = {}, onStop = {},
                )
            }
        }
        rule.waitForIdle()
        ControlBox.assertInsideCard(rule, str(R.string.notification_permission_explanation))
        ControlBox.assertInsideCard(rule, str(R.string.continue_label))
        assertEquals("sliders shown before Bedtime is on", 0, sliderCount())
        state = ScreenState.NeedAccessibility
        rule.waitForIdle()
        ControlBox.assertInsideCard(rule, str(R.string.accessibility_permission_explanation))
        ControlBox.assertInsideCard(rule, str(R.string.open_accessibility_settings))
        assertEquals("sliders shown before Bedtime is on", 0, sliderCount())
    }

    private fun tapEnd(tag: String, leftEnd: Boolean) {
        rule.onNodeWithTag(tag).performTouchInput {
            // 4% of the width from the end: closer to the end level than to its neighbour (11% away).
            click(Offset(if (leftEnd) left + width * 0.04f else right - width * 0.04f, centerY))
        }
        rule.waitForIdle()
    }

    private fun checkDirection(direction: LayoutDirection) {
        show(ScreenState.On(notificationsOff = false), direction)
        val oneAtLeft = direction == LayoutDirection.Ltr
        for ((tag, get) in listOf(DIMMING_SLIDER to { dimming }, QUIET_SLIDER to { quiet })) {
            tapEnd(tag, leftEnd = true)
            assertEquals("$direction: $tag level after a tap at the LEFT end", if (oneAtLeft) 1 else 10, get())
            tapEnd(tag, leftEnd = false)
            assertEquals("$direction: $tag level after a tap at the RIGHT end", if (oneAtLeft) 10 else 1, get())
        }
    }

    /** (b) left-to-right: level 1 at the left end, 10 at the right end. */
    @Test
    fun sliders_ltr_level1Left_level10Right() = checkDirection(LayoutDirection.Ltr)

    /** (b) right-to-left: mirrored, level 1 at the right end, 10 at the left end. */
    @Test
    fun sliders_rtl_level1Right_level10Left() = checkDirection(LayoutDirection.Rtl)

    /** (f) label and level-number text is at least 18sp (font scale 1). */
    @Test
    fun labelRows_textAtLeast18sp() {
        dimming = 7; quiet = 4
        show(ScreenState.On(notificationsOff = false))
        for (label in listOf(DIMMING_LABEL, QUIET_LABEL)) {
            val matcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) and
                (hasTestTag(label) or hasAnyAncestor(hasTestTag(label)))
            val all = rule.onAllNodes(matcher, useUnmergedTree = true)
            val count = all.fetchSemanticsNodes().size
            assertTrue("no text in $label", count > 0)
            var sawNumber = false
            for (i in 0 until count) {
                val node = all[i]
                val text = node.fetchSemanticsNode().config[SemanticsProperties.Text].joinToString(" ") { it.text }
                if (text.isBlank()) continue // a separator, not label or number text
                if (text.any { it.isDigit() }) sawNumber = true
                val results = mutableListOf<TextLayoutResult>()
                node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
                assertTrue("no text layout for \"$text\" in $label", results.isNotEmpty())
                val size = results[0].layoutInput.style.fontSize
                assertTrue("font size of \"$text\" in $label is $size, not in sp", size.isSp)
                assertTrue("font size of \"$text\" in $label is $size, below 18sp", size.value >= 18f)
            }
            assertTrue("no level number in $label", sawNumber)
        }
    }
}
