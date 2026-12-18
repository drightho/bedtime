package theawesomes.bedtime

import android.media.audiofx.DynamicsProcessing
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Story #127 spike probe (passes now: guard). Records whether a DynamicsProcessing effect can be
 * created on the global output mix (session 0) on this device/API. It deliberately never asserts
 * success: a documented dead end is a valid outcome. The outcome goes to logcat (tag
 * "Story127Probe") and the instrumentation status bundle (keys "story127.device", "story127.api",
 * "story127.outcome").
 */
@RunWith(AndroidJUnit4::class)
class GlobalEffectProbeTest {

    @Test
    fun session0DynamicsProcessing_recordsOutcome() {
        assumeTrue("DynamicsProcessing needs API 28+", Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
        val outcome = try {
            @Suppress("DEPRECATION")
            val dp = DynamicsProcessing(0)
            try { "constructed: enabled=${dp.enabled}" } finally { dp.release() }
        } catch (t: Throwable) {
            "threw ${t.javaClass.name}: ${t.message}"
        }
        Log.i(TAG, "api=${Build.VERSION.SDK_INT} device=${Build.MODEL} session0 DynamicsProcessing -> $outcome")
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply {
            putString("story127.device", Build.MODEL)
            putString("story127.api", Build.VERSION.SDK_INT.toString())
            putString("story127.outcome", outcome)
        })
    }

    private companion object { const val TAG = "Story127Probe" }
}
