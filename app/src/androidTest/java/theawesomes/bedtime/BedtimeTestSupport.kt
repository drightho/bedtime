package theawesomes.bedtime

import android.app.Activity
import android.app.Instrumentation
import android.app.ActivityManager
import android.app.Notification
import android.app.UiAutomation
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.service.notification.StatusBarNotification
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import java.util.concurrent.atomic.AtomicInteger
import java.util.regex.Pattern

/** Test double for #123 (a)/(d): counts the service's apply/remove calls. */
class FakeEffect : BedtimeEffect {
    val applied = AtomicInteger()
    val removed = AtomicInteger()
    override fun apply(context: Context) { applied.incrementAndGet() }
    override fun remove(context: Context) { removed.incrementAndGet() }
}

/** Shared helpers for the story #123 instrumented tests (UiAutomator, black-box UI). */
object Bedtime {
    const val PKG = "theawesomes.bedtime"
    const val SYSTEMUI = "com.android.systemui"
    const val SETTINGS = "com.android.settings"
    const val TIMEOUT = 10_000L
    private const val STOP_ATTEMPTS = 3

    val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    val context: Context get() = instrumentation.targetContext

    /**
     * Story #126: the flags EVERY UiAutomation connection of this suite uses. By default a
     * connected UiAutomation suppresses all other accessibility services, so Bedtime's
     * DimmingService (an accessibility service) would never bind while the tests run.
     * Instrumentation caches one UiAutomation per flag set and reconnects it when asked for
     * different flags, so all access paths (UiDevice via [Configurator], shell, screenshots,
     * input injection) must go through [uiAutomation] / [device] and use these flags.
     */
    const val UI_AUTOMATION_FLAGS = UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES

    /** The instrumentation's UiAutomation, connected without suppressing accessibility services. */
    val uiAutomation: UiAutomation get() = instrumentation.getUiAutomation(UI_AUTOMATION_FLAGS)

    val device: UiDevice
        get() {
            Configurator.getInstance().uiAutomationFlags = UI_AUTOMATION_FLAGS
            return UiDevice.getInstance(instrumentation)
        }

    fun str(id: Int): String = context.getString(id)
    val onText get() = str(R.string.bedtime_is_on)
    val stopText get() = str(R.string.stop)

    /** Runs a shell command as the shell user (via UiAutomation) and returns its output. */
    fun shell(cmd: String): String {
        val pfd = uiAutomation.executeShellCommand(cmd)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes().decodeToString() }
    }

    fun setOverlayAllowed(allowed: Boolean) {
        // #126: the dimming overlay is an accessibility service, not "Display over other apps".
        // The name and signature are kept for existing callers (#123/#124 tests); the mechanism changed.
        // Delegate to Dimming.setServiceEnabled: a bare `settings put` of the service list never
        // re-triggers the accessibility bind once the service is in the framework's "Crashed services"
        // list (its process died), so
        // every enable must go through the remove-then-add cycle there.
        Dimming.setServiceEnabled(allowed)
    }

    /** Granting does not kill the process (revoking would, so that is done host-side). */
    fun grantNotifications() = shell("pm grant $PKG android.permission.POST_NOTIFICATIONS")

    fun grantAll() { setOverlayAllowed(true); grantNotifications() }

    /** Opens Bedtime the way the launcher does. */
    fun openFromLauncher() {
        val intent = context.packageManager.getLaunchIntentForPackage(PKG)!!
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        context.startActivity(intent)
        assertTrue("Bedtime did not come to the front", device.wait(Until.hasObject(By.pkg(PKG).depth(0)), TIMEOUT))
    }

    fun servicesDump(): String = shell("dumpsys activity services $PKG/.BedtimeService")
    fun isServiceRunning() = servicesDump().contains("ServiceRecord{")
    fun isServiceForeground() = servicesDump().contains("isForeground=true")

    fun waitFor(what: String, timeoutMs: Long = TIMEOUT, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (cond()) return
            Thread.sleep(250)
        }
        if (!cond()) fail("timed out after ${timeoutMs}ms waiting for: $what")
    }

    /** Asserts that cond stays true for the whole period (e.g. "does not start again"). */
    fun assertStays(what: String, periodMs: Long = 3_000L, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + periodMs
        while (System.currentTimeMillis() < end) {
            assertTrue(what, cond())
            Thread.sleep(250)
        }
    }

    fun foregroundNotifications(): List<StatusBarNotification> =
        context.getSystemService(NotificationManager::class.java).activeNotifications
            .filter { it.notification.flags and Notification.FLAG_FOREGROUND_SERVICE != 0 }

    fun mainScreenText(text: String): BySelector = By.pkg(PKG).text(text)

    fun assertOnScreen(text: String) =
        assertNotNull("\"$text\" not shown by Bedtime", device.wait(Until.findObject(mainScreenText(text)), TIMEOUT))

    /** Bedtime's activities currently in the given stages (main thread, as the registry requires). */
    fun activitiesIn(vararg stages: Stage): List<Activity> {
        val out = mutableListOf<Activity>()
        instrumentation.runOnMainSync {
            val reg = ActivityLifecycleMonitorRegistry.getInstance()
            stages.forEach { out += reg.getActivitiesInStage(it) }
        }
        return out.filter { it.packageName == PKG }
    }

    fun mainActivityOpen() =
        activitiesIn(Stage.PRE_ON_CREATE, Stage.CREATED, Stage.STARTED, Stage.RESUMED, Stage.PAUSED)
            .any { it is MainActivity && !it.isFinishing }

    fun appTasks(): List<ActivityManager.AppTask> =
        context.getSystemService(ActivityManager::class.java).appTasks

    private fun ci(text: String): Pattern = Pattern.compile(Pattern.quote(text), Pattern.CASE_INSENSITIVE)

    /** Opens the stock SystemUI shade and returns Bedtime's notification title ("Bedtime is on"). */
    fun openShadeAndFindNotification(): UiObject2 {
        device.openNotification()
        val title = device.wait(Until.findObject(By.pkg(SYSTEMUI).text(ci(onText))), TIMEOUT)
        assertNotNull("notification \"$onText\" not found in the shade", title)
        return title!!
    }

    /**
     * The notification's "Stop" action in the shade; expands the notification first if needed.
     * On API 37 the notification starts collapsed with no expand button, so a swipe expands it, and
     * that gesture occasionally misses (a flake seen in BedtimeServiceTest and QuietEffectTest). A
     * miss is retried: the notification is looked up again, and from the second miss on the shade is
     * closed and reopened first. Gives up after three attempts with the original assertion message.
     */
    fun findStopActionInShade(title: UiObject2): UiObject2 {
        val stopSel = By.pkg(SYSTEMUI).text(ci(stopText))
        var current = title
        repeat(STOP_ATTEMPTS) { attempt ->
            device.findObject(stopSel)?.let { return it }
            val expand = device.findObject(By.pkg(SYSTEMUI).res(SYSTEMUI, "expand_button"))
            if (expand != null) {
                expand.click()
            } else {
                val b = runCatching { current.visibleBounds }.getOrNull()
                    ?: device.findObject(By.pkg(SYSTEMUI).text(ci(onText)))?.visibleBounds
                if (b != null) device.swipe(b.centerX(), b.centerY(), b.centerX(), b.centerY() + 400, 20)
            }
            device.wait(Until.findObject(stopSel), if (attempt == STOP_ATTEMPTS - 1) TIMEOUT else 5_000L)
                ?.let { return it }
            if (attempt < STOP_ATTEMPTS - 1) {
                if (attempt >= 1) {
                    closeShade()
                    current = openShadeAndFindNotification()
                } else {
                    current = device.findObject(By.pkg(SYSTEMUI).text(ci(onText))) ?: current
                }
            }
        }
        fail("Stop action not found in the expanded notification")
        throw AssertionError("unreachable")
    }

    fun closeShade() {
        device.pressBack()
        device.pressHome()
    }

    /** Teardown: stop Bedtime and restore the default permission state for the next test. */
    fun stopEverything() {
        context.stopService(Intent(context, BedtimeService::class.java))
        waitFor("service stopped in teardown") { !isServiceRunning() }
        Effects.registered.clear()
        setOverlayAllowed(true)
        // Remove Bedtime's tasks: a Settings page opened from Bedtime sits on top of its task.
        appTasks().forEach { it.finishAndRemoveTask() }
        waitFor("Bedtime's tasks removed in teardown", 5_000) { appTasks().isEmpty() }
        device.pressHome()
    }

    /**
     * Clicks Bedtime's button [buttonText] and returns the Intent it started with [action],
     * recorded by an in-process ActivityMonitor (dumpsys shows neither the original action of
     * Settings' redirect nor extras). Then asserts that Settings is in front.
     */
    fun clickAndCaptureSettingsIntent(buttonText: String, action: String): Intent {
        val recorder = object : Instrumentation.ActivityMonitor() {
            @Volatile var started: Intent? = null
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action == action) started = Intent(intent)
                return null // do not block: the real Settings page opens
            }
        }
        instrumentation.addMonitor(recorder)
        try {
            device.findObject(By.pkg(PKG).text(buttonText)).click()
            waitFor("Bedtime started an activity with $action") { recorder.started != null }
        } finally {
            instrumentation.removeMonitor(recorder)
        }
        assertTrue("Settings did not open", device.wait(Until.hasObject(By.pkg(SETTINGS).depth(0)), TIMEOUT))
        assertEquals(SETTINGS, device.currentPackageName)
        return recorder.started!!
    }

    /** The app's notification settings page names the app (e.g. "All Bedtime notifications"). */
    fun assertSettingsPageNamesBedtime() = assertNotNull(
        "the Settings page does not mention \"${str(R.string.app_name)}\"",
        device.wait(Until.findObject(By.pkg(SETTINGS).textContains(str(R.string.app_name))), TIMEOUT),
    )
}
