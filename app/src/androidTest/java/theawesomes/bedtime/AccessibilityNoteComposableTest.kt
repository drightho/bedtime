package theawesomes.bedtime

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasAnyAncestor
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
 * shows the note as a SEPARATE text element (tag [A11y.NOTE_TAG]) above the explanation, above the
 * "Open accessibility settings" button; no other state shows it.
 *
 * Story #142 (a), (b), (c): both accessibility states show exactly the approved, short wording and
 * no other text. Runs in a plain connectedDebugAndroidTest.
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

    /**
     * Every text on the card, from the top. Unmerged tree: the clickable Card merges its plain Text
     * children into one node in the merged tree.
     */
    private fun cardTexts(): List<String> =
        rule.onAllNodes(hasAnyAncestor(hasTestTag(ControlBox.CARD)), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .sortedBy { it.boundsInRoot.top }
            .mapNotNull { textOf(it) }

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
        assertFalse("the note is its own element, not part of the explanation text", textOf(explNode)!!.contains("force-stopped"))
        val note = notes[0].boundsInRoot
        val expl = explNode.boundsInRoot
        val button = buttonNode.boundsInRoot
        assertTrue("the note ($note) is above the explanation ($expl)", note.bottom <= expl.top)
        assertTrue("the explanation ($expl) is above the button ($button)", expl.bottom <= button.top)
        ControlBox.assertInsideCard(rule, A11y.NOTE)
    }

    @Test
    fun dropped_showsExactlyNoteExplanationButton_andTheButtonStillOpensSettings() {
        show(A11y.droppedState())
        assertEquals(A11y.EXPLANATION, ControlBox.stringByName("accessibility_permission_explanation"))
        assertEquals(A11y.OPEN_SETTINGS, ControlBox.stringByName("open_accessibility_settings"))
        assertEquals(listOf(A11y.NOTE, A11y.EXPLANATION, A11y.OPEN_SETTINGS), cardTexts())
        ControlBox.assertInsideCard(rule, A11y.EXPLANATION)
        rule.onNodeWithText(A11y.OPEN_SETTINGS).performClick()
        assertEquals("the button still opens the accessibility settings", 1, settingsOpened)
    }

    @Test
    fun needAccessibility_showsExactlyExplanationAndButton_withoutTheNote() {
        show(ScreenState.NeedAccessibility)
        assertEquals("no note on a first start", 0, noteNodes().size)
        assertEquals(listOf(A11y.EXPLANATION, A11y.OPEN_SETTINGS), cardTexts())
        ControlBox.assertInsideCard(rule, A11y.EXPLANATION)
        ControlBox.assertInsideCard(rule, A11y.OPEN_SETTINGS)
    }

    /** #142 (c), on the longest version of the screen: everything the card shows in the dropped state. */
    @Test
    fun dropped_noteExplanationAndButton_areAtMost300WordsAnd300Characters() {
        show(A11y.droppedState())
        val texts = cardTexts()
        assertTrue("precondition: note, explanation and button are shown, got $texts", texts.size >= 3)
        val words = texts.sumOf { t -> t.split(Regex("\\s+")).count { it.isNotEmpty() } }
        val characters = texts.sumOf { it.length }
        assertTrue("$words words on the screen, at most 300 allowed: $texts", words <= 300)
        assertTrue("$characters characters on the screen, at most 300 allowed: $texts", characters <= 300)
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
