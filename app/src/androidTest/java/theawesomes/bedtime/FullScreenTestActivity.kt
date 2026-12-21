package theawesomes.bedtime

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Story #124 (a)/(d): the full-screen activity of a "test app" inside the test APK. It runs in
 * the test package's own process, so it reports to the tests (in Bedtime's process) through
 * UiAutomator-readable text: "touches=N stops=N". A fresh instance (FLAG_ACTIVITY_CLEAR_TASK)
 * is started for every test, so the counters always start at 0 (no stale logcat lines).
 * It paints a solid magenta background, so the tests can check that it stays visible around
 * Bedtime's card. Started with the extra "finish" = true it finishes at once (teardown).
 * Story #126 (d): started with the extra "edit" = true it additionally shows a text field, so
 * the tests can check that taps and typing reach the app underneath the dimming overlay.
 *
 * IMPORTANT — do not "modernise" the body below back to `.apply { … }` / `?.let { … }`.
 * This activity runs in the test package's own process (theawesomes.bedtime.test), whose only
 * dex is the androidTest APK. AGP 9.x's built-in Kotlin support packages the Kotlin runtime
 * (kotlin-stdlib) into the APP apk only, never into the androidTest apk, so `kotlin.Unit` and
 * `kotlin.jvm.internal.Intrinsics` are NOT present in this process. Every `.apply` / `.let`
 * block the compiler inlines materialises a `Lkotlin/Unit;` reference, and every non-null
 * parameter emits an `Intrinsics.checkNotNullParameter` call — either one throws
 * `NoClassDefFoundError: Lkotlin/Unit` (or `Intrinsics`) the moment it runs here. The explicit
 * statements below are deliberately runtime-free; keep them that way. (The `lateinit` and the
 * `companion object` are fine: their Intrinsics/DefaultConstructorMarker paths are never taken.)
 */
class FullScreenTestActivity : Activity() {
    private var touches = 0
    private var stops = 0
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.getBooleanExtra(EXTRA_FINISH, false)) {
            finish()
            return
        }
        val attrs = window.attributes
        attrs.layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        window.attributes = attrs
        val statusView = TextView(this)
        statusView.setBackgroundColor(COLOR)
        statusView.setTextColor(Color.BLACK)
        statusView.textSize = 14f
        statusView.gravity = Gravity.CENTER
        status = statusView
        if (intent.getBooleanExtra(EXTRA_EDIT, false)) {
            // Story #126 (d): a text field to tap into and type into under the overlay.
            val edit = EditText(this)
            edit.hint = "type here"
            edit.textSize = 18f
            edit.setTextColor(Color.BLACK)
            edit.gravity = Gravity.CENTER
            val layout = LinearLayout(this)
            layout.orientation = LinearLayout.VERTICAL
            layout.setBackgroundColor(COLOR)
            layout.addView(
                status,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            val editParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            editParams.gravity = Gravity.CENTER
            layout.addView(edit, editParams)
            setContentView(layout)
        } else {
            setContentView(status)
        }
        window.setDecorFitsSystemWindows(false)
        val insetsController = window.insetsController
        // Story #140 (b): with the extra "bars" = true the bars stay shown (the "bars shown
        // again" scene); the layout is still edge-to-edge, so the app paints under them.
        if (insetsController != null && !intent.getBooleanExtra(EXTRA_BARS, false)) {
            insetsController.hide(WindowInsets.Type.systemBars())
            insetsController.systemBarsBehavior =
                WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        show()
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (ev != null && ev.actionMasked == MotionEvent.ACTION_DOWN) {
            touches++
            Log.i(TAG, "touch at " + ev.rawX + "," + ev.rawY)
            show()
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onResume() {
        super.onResume()
        Log.i(TAG, "onResume")
    }

    override fun onPause() {
        Log.i(TAG, "onPause")
        super.onPause()
    }

    override fun onStop() {
        stops++
        Log.i(TAG, "onStop")
        show()
        super.onStop()
    }

    private fun show() {
        status.text = "touches=" + touches + " stops=" + stops
    }

    companion object {
        const val TAG = "BedtimeFullScreen"
        const val EXTRA_FINISH = "finish"
        const val EXTRA_EDIT = "edit"
        const val EXTRA_BARS = "bars"
        const val COLOR = 0xFFFF00FF.toInt() // magenta
    }
}