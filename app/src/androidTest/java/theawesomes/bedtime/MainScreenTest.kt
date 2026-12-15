package theawesomes.bedtime

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Story #122 (g) as replaced by #123: the REAL MainActivity, with both permissions granted,
 * opens without crashing and shows "Bedtime is on" and a Stop button.
 * (#122's centred "Bedtime" placeholder was dropped by #123.)
 */
@RunWith(AndroidJUnit4::class)
class MainScreenTest {

    @Before
    fun setUp() {
        Bedtime.stopEverything()
        Bedtime.grantAll()
    }

    @After
    fun tearDown() = Bedtime.stopEverything()

    @Test
    fun mainScreen_showsBedtimeIsOnAndStop() {
        Bedtime.openFromLauncher()
        Bedtime.assertOnScreen("Bedtime is on")
        Bedtime.assertOnScreen("Stop")
    }
}
