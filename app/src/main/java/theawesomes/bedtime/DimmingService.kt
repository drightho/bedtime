package theawesomes.bedtime

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * The dimming overlay (story #126): ONE [WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY]
 * window that darkens the whole display with black at alpha (10 - L) x 10% (decision 4),
 * including the status bar, the navigation bar or gesture-handle strip and the display cutout
 * areas (story #140). The window is neither focusable nor touchable, so taps, swipes and typing reach
 * the app underneath - the reason this mechanism replaces an ordinary overlay (decision 1). At
 * level 10 the window is entirely absent.
 *
 * The service draws nothing while Bedtime is off (the service being enabled in the system
 * settings is not Bedtime running): it only renders while [BedtimeService.running] is true, and
 * it removes the window when Bedtime stops. Everything is event-driven: [BedtimeService.running]
 * and [Levels.dimming] are collected, and the insets are re-queried on accessibility
 * window-state events (rotation, bars shown or hidden). If the permission is revoked while
 * Bedtime runs, the system unbinds the service, which removes the window cleanly (D8).
 */
class DimmingService : AccessibilityService() {

    private val wm: WindowManager by lazy { getSystemService(WindowManager::class.java) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectJob: Job? = null
    private var overlay: OverlayView? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        startCollecting()
    }

    override fun onRebind(intent: Intent?) {
        startCollecting()
    }

    /** Window-state changes (rotation, bars shown or hidden): the insets may have changed. */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) overlay?.refreshInsets()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        stopCollecting()
        removeOverlay()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        stopCollecting()
        removeOverlay()
        scope.cancel()
        super.onDestroy()
    }

    override fun onInterrupt() {}

    private fun startCollecting() {
        collectJob?.cancel()
        collectJob = scope.launch {
            combine(BedtimeService.running, Levels.dimming) { running, level -> running to level }
                .collect { (running, level) -> render(running, level) }
        }
    }

    private fun stopCollecting() {
        collectJob?.cancel()
        collectJob = null
    }

    private fun render(running: Boolean, level: Int) {
        if (!running || level >= Levels.MAX) {
            removeOverlay()
            return
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            alpha = dimmingAlpha(level)
            gravity = Gravity.TOP or Gravity.START
            // Reach into the cutout area so the window covers the physical screen edges.
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        val view = overlay
        if (view == null) {
            val created = OverlayView(this)
            overlay = created
            wm.addView(created, params)
        } else {
            view.refreshInsets()
            wm.updateViewLayout(view, params)
        }
    }

    private fun removeOverlay() {
        val view = overlay ?: return
        overlay = null
        wm.removeViewImmediate(view)
    }

    /** The full-screen translucent overlay: paints black over the whole display, bars and cutout included. */
    private inner class OverlayView(context: Context) : View(context) {

        private val paint = Paint(android.graphics.Color.BLACK)
        private val content = Rect()

        init {
            refreshInsets()
        }

        fun refreshInsets() {
            val width = width
            val height = height
            if (width == 0 || height == 0) return
            val area = overlayContentRect(width, height, 0, 0, 0, 0)
            content.set(area.left, area.top, area.right, area.bottom)
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            refreshInsets()
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawRect(content, paint)
        }
    }
}

/**
 * The four edges of the rectangle the dimming overlay paints: the whole display, bars and
 * cutout areas included (story #140). A pure value type (no Android classes) so the geometry
 * contract is unit-testable on the JVM; see DimmingGeometryTest.
 */
internal data class OverlayContent(val left: Int, val top: Int, val right: Int, val bottom: Int)

/**
 * The overlay's content rectangle: always the full display (0, 0, width, height). The inset
 * arguments are kept for the contract the geometry test pins but are ignored: no bar or cutout
 * area is excluded.
 */
@Suppress("UNUSED_PARAMETER")
internal fun overlayContentRect(
    width: Int,
    height: Int,
    insetsLeft: Int,
    insetsTop: Int,
    insetsRight: Int,
    insetsBottom: Int,
): OverlayContent = OverlayContent(0, 0, width, height)
