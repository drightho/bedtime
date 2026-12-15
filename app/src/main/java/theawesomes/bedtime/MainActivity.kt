package theawesomes.bedtime

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import theawesomes.bedtime.ui.theme.BedtimeTheme

/** What the main screen shows. */
sealed interface ScreenState {
    data object Checking : ScreenState
    data object ExplainNotifications : ScreenState
    data object NeedOverlay : ScreenState
    data class On(val notificationsOff: Boolean) : ScreenState
}

/**
 * Opening Bedtime turns it on. The permissions are checked on every resume: first the
 * notification explanation and dialog (Android 13+, once), then "Display over other apps";
 * when that is granted the service is started. The service is started only from here.
 */
class MainActivity : ComponentActivity() {
    private var state by mutableStateOf<ScreenState>(ScreenState.Checking)
    private var sawRunning = false
    private val prefs by lazy { getSharedPreferences("bedtime", MODE_PRIVATE) }
    private val requestNotifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* onResume checks again */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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
                MainScreen(
                    state = state,
                    dimming = dimming,
                    quiet = quiet,
                    onDimmingChange = Levels::setDimming,
                    onQuietChange = Levels::setQuiet,
                    onContinue = ::askNotifications,
                    onOpenOverlaySettings = {
                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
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
                )
            }
        }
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
        state = when {
            shouldAskNotificationPermission(Build.VERSION.SDK_INT, granted, prefs.getBoolean(KEY_ASKED, false)) ->
                ScreenState.ExplainNotifications
            !Settings.canDrawOverlays(this) -> ScreenState.NeedOverlay
            else -> {
                ContextCompat.startForegroundService(this, BedtimeService.startIntent(this))
                ScreenState.On(notificationsOff = !NotificationManagerCompat.from(this).areNotificationsEnabled())
            }
        }
    }

    private fun askNotifications() {
        prefs.edit { putBoolean(KEY_ASKED, true) }
        requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private companion object {
        const val KEY_ASKED = "notification_permission_asked"
    }
}

@Composable
fun MainScreen(
    state: ScreenState,
    // Story #124 parameters (signature agreed with the tester; not used yet: DESIGN STUB).
    dimming: Int,
    quiet: Int,
    onDimmingChange: (Int) -> Unit,
    onQuietChange: (Int) -> Unit,
    onContinue: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onStop: () -> Unit,
    onDismiss: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Scaffold(modifier = modifier.fillMaxSize()) { innerPadding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(innerPadding).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (state) {
                ScreenState.Checking -> Unit
                ScreenState.ExplainNotifications -> {
                    Message(stringResource(R.string.notification_permission_explanation))
                    Button(onClick = onContinue) { Text(stringResource(R.string.continue_label)) }
                }
                ScreenState.NeedOverlay -> {
                    Message(stringResource(R.string.overlay_permission_explanation))
                    Button(onClick = onOpenOverlaySettings) { Text(stringResource(R.string.open_overlay_settings)) }
                }
                is ScreenState.On -> {
                    Text(stringResource(R.string.bedtime_is_on), style = MaterialTheme.typography.headlineMedium)
                    Button(onClick = onStop) { Text(stringResource(R.string.stop)) }
                    if (state.notificationsOff) {
                        Message(stringResource(R.string.notification_refused_warning))
                        OutlinedButton(onClick = onOpenNotificationSettings) {
                            Text(stringResource(R.string.open_notification_settings))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Message(text: String) = Text(text, textAlign = TextAlign.Center)

@Preview(showBackground = true)
@Composable
fun MainScreenPreview() {
    BedtimeTheme {
        MainScreen(ScreenState.On(notificationsOff = true), 7, 4, {}, {}, {}, {}, {}, {})
    }
}
