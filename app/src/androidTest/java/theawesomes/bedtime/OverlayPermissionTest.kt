package theawesomes.bedtime

import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import theawesomes.bedtime.Bedtime.PKG
import theawesomes.bedtime.Bedtime.assertOnScreen
import theawesomes.bedtime.Bedtime.assertStays
import theawesomes.bedtime.Bedtime.device
import theawesomes.bedtime.Bedtime.isServiceForeground
import theawesomes.bedtime.Bedtime.isServiceRunning
import theawesomes.bedtime.Bedtime.str
import theawesomes.bedtime.Bedtime.waitFor

/** Story #123 (e): "Display over other apps" missing (appop denied; this does not kill the process). */
@RunWith(AndroidJUnit4::class)
class OverlayPermissionTest {

    private val effect = FakeEffect()

    @Before
    fun setUp() {
        Bedtime.stopEverything()
        Bedtime.grantNotifications()
        Bedtime.setOverlayAllowed(false)
        Effects.registered += effect
    }

    @After
    fun tearDown() = Bedtime.stopEverything()

    @Test
    fun explanationText_mentionsTheSetting() {
        assertTrue(str(R.string.overlay_permission_explanation).contains("Display over other apps"))
    }

    @Test
    fun withoutOverlay_explains_offersSettings_doesNotStart_thenStartsAfterGrant() {
        Bedtime.openFromLauncher()
        assertOnScreen(str(R.string.overlay_permission_explanation))
        assertOnScreen(str(R.string.open_overlay_settings))
        assertStays("service must not start without the overlay permission") { !isServiceRunning() }
        assertFalse(device.hasObject(By.pkg(PKG).text(Bedtime.onText)))
        assertEquals(0, effect.applied.get())
        assertTrue("the app is no longer in front (crashed?)", device.hasObject(By.pkg(PKG).depth(0)))

        val intent = Bedtime.clickAndCaptureSettingsIntent(
            str(R.string.open_overlay_settings), Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        )
        assertEquals("package:$PKG", intent.dataString)

        // The user grants it while Bedtime is paused, then comes back (no relaunch).
        Bedtime.setOverlayAllowed(true)
        device.pressBack()
        assertOnScreen(Bedtime.onText)
        assertOnScreen(Bedtime.stopText)
        waitFor("service in the foreground after coming back") { isServiceForeground() }
        assertEquals(1, effect.applied.get())
    }
}
