package theawesomes.bedtime

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.math.max

/**
 * Story #122 (g), and "opens without crashing" from (b): the REAL MainActivity opens
 * to a screen that shows the placeholder text "Bedtime", centred on the screen.
 *
 * Insets (status/navigation bars) make the content area asymmetric, so the text centre
 * may be off the root centre by up to max(10% of the root's width/height, 48dp).
 */
@RunWith(AndroidJUnit4::class)
class MainScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun mainScreen_showsBedtimeText() {
        composeRule.onNodeWithText("Bedtime").assertIsDisplayed()
    }

    @Test
    fun bedtimeText_isCentredOnScreen() {
        val text = composeRule.onNodeWithText("Bedtime").fetchSemanticsNode().boundsInWindow
        val root = composeRule.onRoot().fetchSemanticsNode().boundsInWindow
        val minTolerancePx = with(composeRule.density) { 48.dp.toPx() }

        val toleranceX = max(root.width * 0.10f, minTolerancePx)
        val toleranceY = max(root.height * 0.10f, minTolerancePx)
        val dx = abs(text.center.x - root.center.x)
        val dy = abs(text.center.y - root.center.y)

        assertTrue(
            "\"Bedtime\" not centred horizontally: text centre x=${text.center.x}, " +
                "root centre x=${root.center.x}, allowed=$toleranceX",
            dx <= toleranceX,
        )
        assertTrue(
            "\"Bedtime\" not centred vertically: text centre y=${text.center.y}, " +
                "root centre y=${root.center.y}, allowed=$toleranceY",
            dy <= toleranceY,
        )
    }
}
