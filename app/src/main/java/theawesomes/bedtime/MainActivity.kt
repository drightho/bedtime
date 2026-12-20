package theawesomes.bedtime

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.lifecycleScope
import kotlin.math.roundToInt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import theawesomes.bedtime.audio.QuietEffect
import theawesomes.bedtime.audio.QuietState
import theawesomes.bedtime.ui.theme.BedtimeTheme
import theawesomes.bedtime.ui.theme.ControlBoxAccent
import theawesomes.bedtime.ui.theme.ControlBoxBackground
import theawesomes.bedtime.ui.theme.ControlBoxInactiveTrack
import theawesomes.bedtime.ui.theme.ControlBoxText
import theawesomes.bedtime.ui.theme.ControlBoxTheme

/** What the main screen shows. */
sealed interface ScreenState {
    data object Checking : ScreenState
    data object ExplainNotifications : ScreenState
    data object NeedAccessibility : ScreenState
    /** The service was enabled once and Android has since switched it off (story #139). */
    data object NeedAccessibilityDropped : ScreenState
    data class On(val notificationsOff: Boolean) : ScreenState
}

/**
 * The control box (story #124): a see-through activity showing a centred card over the app
 * behind; a tap outside the card or Back finishes it, Bedtime keeps running. A launcher open
 * that creates it shows a 1 s splash first.
 *
 * Opening Bedtime turns it on. The permissions are checked on every resume: first the
 * notification explanation and dialog (Android 13+, once), then the dimming overlay's
 * accessibility service (#126); when that is enabled the service is started. The service is
 * started only from here.
 */
class MainActivity : ComponentActivity() {
    private var state by mutableStateOf<ScreenState>(ScreenState.Checking)
    private var splash by mutableStateOf(false)
    private var sawRunning = false
    private val entered = CompletableDeferred<Unit>()
    private val prefs by lazy { getSharedPreferences(Levels.PREFS_NAME, MODE_PRIVATE) }
    private val requestNotifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* onResume checks again */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Restore the saved levels before the card shows, so it never shows 10 first (#125).
        Levels.load(this)
        enableEdgeToEdge()
        // Back closes the card like a tap outside (on Android 12+ the default would only move the task back).
        onBackPressedDispatcher.addCallback(this) { finish() }
        // The splash shows only when a launcher open creates this activity (not a notification tap, not a recreation).
        // The 1 s is counted from the end of the window's open animation, so the splash is fully
        // shown for about 1 s even when the open waits for a closing task (e.g. right after Stop).
        if (savedInstanceState == null && !intent.getBooleanExtra(EXTRA_FROM_NOTIFICATION, false)) {
            splash = true
            lifecycleScope.launch {
                withTimeoutOrNull(SPLASH_MAX_ENTER_WAIT_MS) { entered.await() }
                delay(SPLASH_MS)
                splash = false
            }
        }
        // Stop from the notification while this screen exists closes it (it is not shown again).
        lifecycleScope.launch {
            BedtimeService.running.collect { running ->
                if (running) sawRunning = true else if (sawRunning) finishAndRemoveTask()
            }
        }
        setContent {
            BedtimeTheme {
                val dimming by Levels.dimming.collectAsState()
                val quiet by Levels.quiet.collectAsState()
                if (splash) Splash() else MainScreen(
                    state = state,
                    dimming = dimming,
                    quiet = quiet,
                    onDimmingChange = Levels::setDimming,
                    onQuietChange = Levels::setQuiet,
                    onContinue = ::askNotifications,
                    onOpenAccessibilitySettings = {
                        // There is no reliable deep link to a specific service page.
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    onOpenNotificationSettings = {
                        startActivity(
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
                        )
                    },
                    onStop = {
                        startService(BedtimeService.stopIntent(this))
                        finishAndRemoveTask()
                    },
                    onDismiss = ::finish,
                )
            }
        }
    }

    override fun onEnterAnimationComplete() {
        super.onEnterAnimationComplete()
        entered.complete(Unit)
    }

    override fun onResume() {
        super.onResume()
        check()
    }

    private fun check() {
        // Bedtime was stopped (notification Stop) while this screen was open: never turn it on again here.
        if (sawRunning && !BedtimeService.running.value) {
            finishAndRemoveTask()
            return
        }
        val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        val serviceEnabled = isAccessibilityServiceEnabled(
            Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
            DIMMING_SERVICE_COMPONENT,
        )
        // Remembered once seen enabled, never cleared: tells "switched off later" from "never enabled".
        val wasEnabled = prefs.getBoolean(KEY_WAS_ENABLED, false)
        if (accessibilityWasEnabled(wasEnabled, serviceEnabled) != wasEnabled) {
            prefs.edit { putBoolean(KEY_WAS_ENABLED, true) }
        }
        state = when {
            shouldAskNotificationPermission(Build.VERSION.SDK_INT, granted, prefs.getBoolean(KEY_ASKED, false)) ->
                ScreenState.ExplainNotifications
            else -> when (accessibilityScreenState(serviceEnabled, wasEnabled)) {
                AccessibilityDecision.NeedAccessibility -> ScreenState.NeedAccessibility
                AccessibilityDecision.NeedAccessibilityDropped -> ScreenState.NeedAccessibilityDropped
                AccessibilityDecision.On -> {
                    ContextCompat.startForegroundService(this, BedtimeService.startIntent(this))
                    ScreenState.On(notificationsOff = !NotificationManagerCompat.from(this).areNotificationsEnabled())
                }
            }
        }
    }

    private fun askNotifications() {
        prefs.edit { putBoolean(KEY_ASKED, true) }
        requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    companion object {
        /** Set on the notification's open intent: a notification tap goes straight to the card, with no splash. */
        const val EXTRA_FROM_NOTIFICATION = "theawesomes.bedtime.extra.FROM_NOTIFICATION"
        private const val KEY_ASKED = "notification_permission_asked"
        private const val KEY_WAS_ENABLED = "accessibility_was_enabled"
        private const val SPLASH_MS = 1_000L
        /** Upper bound on waiting for the open animation, should onEnterAnimationComplete not come. */
        private const val SPLASH_MAX_ENTER_WAIT_MS = 700L
    }
}

/**
 * The control box: a centred card over a full-screen see-through layer. A tap on the layer
 * outside the card calls [onDismiss]; the card itself consumes its taps. It shows #123's
 * states and, when Bedtime is on, the Dimming and Quiet sliders (levels 1..10).
 */
@Composable
fun MainScreen(
    state: ScreenState,
    dimming: Int,
    quiet: Int,
    onDimmingChange: (Int) -> Unit,
    onQuietChange: (Int) -> Unit,
    onContinue: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onStop: () -> Unit,
    onDismiss: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    SeeThroughLayer(modifier.pointerInput(onDismiss) { detectTapGestures { onDismiss() } }) {
        ControlBoxTheme {
            // Card(onClick) consumes taps on the card without blocking the sliders (pointerInput did block them).
            Card(
                onClick = {},
                modifier = Modifier.testTag(TAG_CONTROL_BOX).widthIn(max = 480.dp).fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(containerColor = ControlBoxBackground, contentColor = ControlBoxText),
            ) {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    when (state) {
                        ScreenState.Checking -> Unit
                        ScreenState.ExplainNotifications -> {
                            Message(stringResource(R.string.notification_permission_explanation))
                            Button(onClick = onContinue) { ButtonText(stringResource(R.string.continue_label)) }
                        }
                        ScreenState.NeedAccessibility -> {
                            Message(stringResource(R.string.accessibility_permission_explanation))
                            Button(onClick = onOpenAccessibilitySettings) { ButtonText(stringResource(R.string.open_accessibility_settings)) }
                        }
                        ScreenState.NeedAccessibilityDropped -> {
                            Text(
                                stringResource(R.string.accessibility_dropped_note),
                                Modifier.testTag(TAG_ACCESSIBILITY_DROPPED_NOTE),
                                textAlign = TextAlign.Center,
                                fontSize = 18.sp,
                            )
                            Message(stringResource(R.string.accessibility_permission_explanation))
                            Button(onClick = onOpenAccessibilitySettings) { ButtonText(stringResource(R.string.open_accessibility_settings)) }
                        }
                        is ScreenState.On -> {
                            Text(stringResource(R.string.bedtime_is_on), style = MaterialTheme.typography.headlineMedium)
                            LevelSlider(stringResource(R.string.dimming), dimming, onDimmingChange, TAG_DIMMING_LABEL, TAG_DIMMING_SLIDER)
                            LevelSlider(stringResource(R.string.quiet), quiet, onQuietChange, TAG_QUIET_LABEL, TAG_QUIET_SLIDER)
                            val quietState by QuietEffect.state.collectAsState()
                            if (quietState is QuietState.Unreachable) {
                                Text(stringResource(R.string.quiet_unreachable), Modifier.testTag(TAG_QUIET_NOTE))
                            }
                            Button(onClick = onStop) { ButtonText(stringResource(R.string.stop)) }
                            if (state.notificationsOff) {
                                Message(stringResource(R.string.notification_refused_warning))
                                OutlinedButton(onClick = onOpenNotificationSettings) {
                                    ButtonText(stringResource(R.string.open_notification_settings))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A label row "Name N" and a Material 3 slider over the integer levels 1..10 (left = 1, mirrored in RTL). */
@Composable
private fun LevelSlider(name: String, level: Int, onChange: (Int) -> Unit, labelTag: String, sliderTag: String) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            "$name $level",
            modifier = Modifier.testTag(labelTag),
            fontSize = LEVEL_TEXT_SIZE,
            fontWeight = FontWeight.Medium,
        )
        Slider(
            value = level.toFloat(),
            // Called on every move while dragging: each integer level is published at once.
            onValueChange = { onChange(it.roundToInt()) },
            modifier = Modifier.testTag(sliderTag).fillMaxWidth(),
            valueRange = Levels.MIN.toFloat()..Levels.MAX.toFloat(),
            steps = Levels.MAX - Levels.MIN - 1,
            colors = SliderDefaults.colors(
                thumbColor = ControlBoxAccent,
                activeTrackColor = ControlBoxAccent,
                activeTickColor = Color.Transparent,
                inactiveTrackColor = ControlBoxInactiveTrack,
                inactiveTickColor = ControlBoxAccent,
            ),
        )
    }
}

/** The launcher-open splash: the app name, centred, without the card. Not part of [MainScreen]. */
@Composable
fun Splash(modifier: Modifier = Modifier) {
    SeeThroughLayer(modifier.pointerInput(Unit) { detectTapGestures { } }) {
        ControlBoxTheme {
            Surface(
                modifier = Modifier.testTag(TAG_SPLASH),
                shape = RoundedCornerShape(28.dp),
                color = ControlBoxBackground,
                contentColor = ControlBoxText,
            ) {
                Text(
                    stringResource(R.string.app_name),
                    modifier = Modifier.padding(horizontal = 48.dp, vertical = 32.dp),
                    style = MaterialTheme.typography.displaySmall,
                )
            }
        }
    }
}

/** Full-screen, transparent, content centred; test tags are exposed as resource ids for UiAutomator. */
@Composable
private fun SeeThroughLayer(modifier: Modifier, content: @Composable () -> Unit) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .semantics { testTagsAsResourceId = true }
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun Message(text: String) = Text(text, textAlign = TextAlign.Center, fontSize = 18.sp)

@Composable
private fun ButtonText(text: String) = Text(text, fontSize = 18.sp)

private val LEVEL_TEXT_SIZE = 20.sp

const val TAG_CONTROL_BOX = "controlBox"
const val TAG_DIMMING_SLIDER = "dimmingSlider"
const val TAG_QUIET_SLIDER = "quietSlider"
const val TAG_DIMMING_LABEL = "dimmingLabel"
const val TAG_QUIET_LABEL = "quietLabel"
const val TAG_SPLASH = "splash"
const val TAG_QUIET_NOTE = "quietNote"
const val TAG_ACCESSIBILITY_DROPPED_NOTE = "accessibilityDroppedNote"

@Preview(showBackground = true)
@Composable
fun MainScreenPreview() {
    BedtimeTheme {
        MainScreen(ScreenState.On(notificationsOff = true), 7, 4, {}, {}, {}, {}, {}, {})
    }
}
