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
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        status = TextView(this).apply {
            setBackgroundColor(COLOR)
            setTextColor(Color.BLACK)
            textSize = 14f
            gravity = Gravity.CENTER
        }
        if (intent.getBooleanExtra(EXTRA_EDIT, false)) {
            // Story #126 (d): a text field to tap into and type into under the overlay.
            val edit = EditText(this).apply {
                hint = "type here"
                textSize = 18f
                setTextColor(Color.BLACK)
                gravity = Gravity.CENTER
            }
            val layout = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(COLOR)
                addView(status, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                addView(edit, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { gravity = Gravity.CENTER })
            }
            setContentView(layout)
        } else {
            setContentView(status)
        }
        window.setDecorFitsSystemWindows(false)
        window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        show()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            touches++
            Log.i(TAG, "touch at ${ev.rawX},${ev.rawY}")
            show()
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onResume() { super.onResume(); Log.i(TAG, "onResume") }
    override fun onPause() { Log.i(TAG, "onPause"); super.onPause() }

    override fun onStop() {
        stops++
        Log.i(TAG, "onStop")
        show()
        super.onStop()
    }

    private fun show() { status.text = "touches=$touches stops=$stops" }

    companion object {
        const val TAG = "BedtimeFullScreen"
        const val EXTRA_FINISH = "finish"
        const val EXTRA_EDIT = "edit"
        const val COLOR = 0xFFFF00FF.toInt() // magenta
    }
}
