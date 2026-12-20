package theawesomes.bedtime

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import theawesomes.bedtime.ui.theme.BedtimeTheme

/**
 * Story #139 (b2): the note in the control box composable. In NeedAccessibilityDropped the card
 * shows the note as a SEPARATE text element (tag [A11y.NOTE_TAG]) above the unchanged
 * explanation, above the unchanged "Open accessibility settings" button; no other state shows it.
 * Runs in a plain connectedDebugAndroidTest.
 */
@RunWith(AndroidJUnit4::class)
class AccessibilityNoteComposableTest {

    @get:Rule
    val rule = createComposeRule()

    private var settingsOpened = 0

    private fun show(state: ScreenState) {
        rule.setContent {
            BedtimeTheme {
                MainScreen(
                    state = state, dimming = 10, quiet = 10, onDimmingChange = {}, onQuietChange = {},
                    onContinue = {}, onOpenAccessibilitySettings = { settingsOpened++ },
                    onOpenNotificationSettings = {}, onStop = {},
                )
            }
        }
        rule.waitForIdle()
    }

    private fun noteNodes() = rule.onAllNodes(hasTestTag(A11y.NOTE_TAG), useUnmergedTree = true).fetchSemanticsNodes()

    private fun textOf(n: androidx.compose.ui.semantics.SemanticsNode) =
        n.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }

    @Test
    fun dropped_showsTheNote_asSeparateElement_aboveExplanation_aboveButton() {
        show(A11y.droppedState())

        // The string resource carries the exact text of the decision.
        assertEquals(A11y.NOTE, ControlBox.stringByName(A11y.NOTE_RES))

        val notes = noteNodes()
        assertEquals("exactly one note element (tag ${A11y.NOTE_TAG})", 1, notes.size)
        assertEquals(A11y.NOTE, textOf(notes[0]))

        // Unmerged tree: the card is a clickable Card(onClick), which merges the semantics of its plain
        // Text children (note + explanation) into one node in the merged tree.
        val explNode = rule.onNodeWithText(A11y.EXPLANATION, useUnmergedTree = true).fetchSemanticsNode()
        val buttonNode = rule.onNodeWithText(A11y.OPEN_SETTINGS, useUnmergedTree = true).fetchSemanticsNode()
        assertFalse("the note is its own element, not part of the explanation text", textOf(explNode)!!.contains("switched"))
        val note = notes[0].boundsInRoot
        val expl = explNode.boundsInRoot
        val button = buttonNode.boundsInRoot
        assertTrue("the note ($note) is above the explanation ($expl)", note.bottom <= expl.top)
        assertTrue("the explanation ($expl) is above the button ($button)", expl.bottom <= button.top)
        ControlBox.assertInsideCard(rule, A11y.NOTE)
    }

    @Test
    fun dropped_keepsExplanationAndButtonUnchanged_andTheButtonStillOpensSettings() {
        show(A11y.droppedState())
        assertTrue("the note is missing", noteNodes().size == 1)
        // Word for word the #126 strings.
        assertEquals(A11y.EXPLANATION, ControlBox.stringByName("accessibility_permission_explanation"))
        assertEquals(A11y.OPEN_SETTINGS, ControlBox.stringByName("open_accessibility_settings"))
        ControlBox.assertInsideCard(rule, A11y.EXPLANATION)
        rule.onNodeWithText(A11y.OPEN_SETTINGS).performClick()
        assertEquals("the button still opens the accessibility settings", 1, settingsOpened)
    }

    /** passes now (guard): the first-time explanation shows no note; the explanation and button are unchanged. */
    @Test
    fun guard_needAccessibility_showsNoNote() {
        show(ScreenState.NeedAccessibility)
        assertEquals("no note on a first start", 0, noteNodes().size)
        ControlBox.assertInsideCard(rule, A11y.EXPLANATION)
        ControlBox.assertInsideCard(rule, A11y.OPEN_SETTINGS)
    }

    /** passes now (guard): the "on" state never shows the note. */
    @Test
    fun guard_onState_showsNoNote() {
        show(ScreenState.On(false))
        assertEquals("no note when on", 0, noteNodes().size)
    }

    /** passes now (guard): the notification explanation never shows the note. */
    @Test
    fun guard_explainNotifications_showsNoNote() {
        show(ScreenState.ExplainNotifications)
        assertEquals("no note while explaining notifications", 0, noteNodes().size)
    }
}
