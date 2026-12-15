package theawesomes.bedtime

import android.app.Notification
import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import theawesomes.bedtime.Bedtime.PKG
import theawesomes.bedtime.Bedtime.assertOnScreen
import theawesomes.bedtime.Bedtime.assertStays
import theawesomes.bedtime.Bedtime.device
import theawesomes.bedtime.Bedtime.foregroundNotifications
import theawesomes.bedtime.Bedtime.isServiceForeground
import theawesomes.bedtime.Bedtime.isServiceRunning
import theawesomes.bedtime.Bedtime.mainActivityOpen
import theawesomes.bedtime.Bedtime.onText
import theawesomes.bedtime.Bedtime.openFromLauncher
import theawesomes.bedtime.Bedtime.stopText
import theawesomes.bedtime.Bedtime.waitFor

/**
 * Story #123 (a), (b) Home / other app, (c), (d), with both permissions granted.
 * The recents swipe of (b) runs black-box from scripts/verify-service.sh.
 */
@RunWith(AndroidJUnit4::class)
class BedtimeServiceTest {

    private val effect1 = FakeEffect()
    private val effect2 = FakeEffect()

    @Before
    fun setUp() {
        Bedtime.stopEverything()
        Bedtime.grantAll()
        Effects.registered += effect1
        Effects.registered += effect2
    }

    @After
    fun tearDown() = Bedtime.stopEverything()

    private fun openAndWaitUntilOn() {
        openFromLauncher()
        assertOnScreen(onText)
        assertOnScreen(stopText)
        waitFor("service in the foreground") { isServiceForeground() }
        waitFor("one foreground notification") { foregroundNotifications().size == 1 }
    }

    @Test
    fun texts_areTheAgreedWording() {
        assertEquals("Bedtime is on", onText)
        assertEquals("Stop", stopText)
    }

    /** (a) */
    @Test
    fun open_startsForegroundService_withLowImportanceOngoingNotification() {
        openAndWaitUntilOn()
        assertEquals(1, effect1.applied.get())
        assertEquals(0, effect1.removed.get())

        val sbn = foregroundNotifications().single()
        val n = sbn.notification
        assertTrue("notification is not ongoing", n.flags and Notification.FLAG_ONGOING_EVENT != 0 || sbn.isOngoing)
        assertEquals(onText, n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        val actionTitles = n.actions.orEmpty().map { it.title.toString() }
        assertTrue("no \"$stopText\" action: $actionTitles", actionTitles.contains(stopText))

        val channel = Bedtime.context.getSystemService(NotificationManager::class.java)
            .getNotificationChannel(n.channelId)
        assertNotNull("channel ${n.channelId} missing", channel)
        assertEquals("channel importance", NotificationManager.IMPORTANCE_LOW, channel!!.importance)
        assertNull("channel has a sound", channel.sound)
    }

    /** (a) opening again while it runs does not start a second service. */
    @Test
    fun openAgain_doesNotStartSecondService() {
        openAndWaitUntilOn()
        device.pressHome()
        openFromLauncher()
        assertOnScreen(onText)
        assertStays("apply must stay 1 after reopening") { effect1.applied.get() == 1 }
        assertEquals(1, foregroundNotifications().size)
        assertTrue(isServiceForeground())
    }

    /** (b) Home and another app. */
    @Test
    fun service_keepsRunning_afterHome_andAfterOpeningAnotherApp() {
        openAndWaitUntilOn()
        device.pressHome()
        assertStays("still foreground after Home") { isServiceForeground() }

        Bedtime.context.startActivity(
            android.content.Intent(android.provider.Settings.ACTION_SETTINGS)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        assertTrue(device.wait(Until.hasObject(By.pkg(Bedtime.SETTINGS).depth(0)), Bedtime.TIMEOUT))
        assertStays("still foreground with another app in front") { isServiceForeground() }
        assertEquals(0, effect1.removed.get())
    }

    /** (c) a real tap on the notification in the shade opens the main screen. */
    @Test
    fun tapNotification_opensMainScreen() {
        openAndWaitUntilOn()
        device.pressHome()
        assertTrue("Bedtime still in front after Home", device.wait(Until.gone(By.pkg(PKG).depth(0)), Bedtime.TIMEOUT))
        Bedtime.openShadeAndFindNotification().click()
        assertOnScreen(onText)
        assertEquals(PKG, device.currentPackageName)
        waitFor("MainActivity resumed") {
            Bedtime.activitiesIn(androidx.test.runner.lifecycle.Stage.RESUMED).any { it is MainActivity }
        }
    }

    /** (d) the notification's Stop action, with the main screen open. */
    @Test
    fun notificationStop_removesEffects_stopsService_closesScreen() {
        openAndWaitUntilOn()
        assertTrue(mainActivityOpen())
        val title = Bedtime.openShadeAndFindNotification()
        Bedtime.findStopActionInShade(title).click()

        waitFor("remove called on every effect") { effect1.removed.get() == 1 && effect2.removed.get() == 1 }
        waitFor("service stopped") { !isServiceRunning() }
        waitFor("notification removed") { foregroundNotifications().isEmpty() }
        waitFor("main screen closed") { !mainActivityOpen() }
        device.pressHome()
        assertStays("Bedtime must not start again by itself") { !isServiceRunning() && !mainActivityOpen() }
        assertEquals(1, effect1.applied.get())
    }

    /** (d) the usual night-time path: the notification's Stop action with Bedtime in the background. */
    @Test
    fun notificationStop_fromBackground_removesEffects_stopsService() {
        openAndWaitUntilOn()
        device.pressHome()
        assertTrue("Bedtime still in front after Home", device.wait(Until.gone(By.pkg(PKG).depth(0)), Bedtime.TIMEOUT))
        val title = Bedtime.openShadeAndFindNotification()
        Bedtime.findStopActionInShade(title).click()

        waitFor("remove called on every effect") { effect1.removed.get() == 1 && effect2.removed.get() == 1 }
        waitFor("service stopped") { !isServiceRunning() }
        waitFor("notification removed") { foregroundNotifications().isEmpty() }
        device.pressHome()
        assertStays("Bedtime must not start again by itself") { !isServiceRunning() && !mainActivityOpen() }
    }

    /** (d) extra check (never instead of the UI one): the Stop action's own PendingIntent. */
    @Test
    fun notificationStopActionIntent_stopsService() {
        openAndWaitUntilOn()
        val stop = foregroundNotifications().single().notification.actions.single { it.title.toString() == stopText }
        stop.actionIntent.send()
        waitFor("remove called on every effect") { effect1.removed.get() == 1 && effect2.removed.get() == 1 }
        waitFor("service stopped") { !isServiceRunning() }
        waitFor("notification removed") { foregroundNotifications().isEmpty() }
    }

    /** (d) the main screen's Stop button; then only the launcher turns Bedtime on again. */
    @Test
    fun mainScreenStop_removesEffects_stopsService_removesTask_untilLauncherOpen() {
        openAndWaitUntilOn()
        device.findObject(By.pkg(PKG).text(stopText)).click()

        waitFor("remove called on every effect") { effect1.removed.get() == 1 && effect2.removed.get() == 1 }
        waitFor("service stopped") { !isServiceRunning() }
        waitFor("notification removed") { foregroundNotifications().isEmpty() }
        waitFor("task removed (finishAndRemoveTask)", 5_000) { Bedtime.appTasks().isEmpty() }
        assertStays("Bedtime must not start again by itself") { !isServiceRunning() && !mainActivityOpen() }

        openAndWaitUntilOn()
        assertEquals(2, effect1.applied.get())
    }
}
