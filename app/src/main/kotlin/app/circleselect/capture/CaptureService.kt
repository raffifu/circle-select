package app.circleselect.capture

import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import app.circleselect.ui.overlay.OverlayActivity

/**
 * Takes a screenshot when asked (the Quick Settings tile or the accessibility button)
 * and opens the overlay on it. It listens to no accessibility events and reads no
 * window content.
 */
class CaptureService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private var lastShot = 0L
    private val buttonCallback = object : AccessibilityButtonController.AccessibilityButtonCallback() {
        override fun onClicked(controller: AccessibilityButtonController) = capture(delayMs = 0)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        accessibilityButtonController.registerAccessibilityButtonCallback(buttonCallback)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        accessibilityButtonController.unregisterAccessibilityButtonCallback(buttonCallback)
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    /** Closes the notification shade if asked, waits [delayMs], then takes the screenshot. */
    fun capture(delayMs: Long = 0, closeShade: Boolean = false) {
        if (closeShade && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        }
        // The system allows about one screenshot a second.
        val wait = maxOf(delayMs, lastShot + 1100 - SystemClock.uptimeMillis())
        main.postDelayed({ shoot() }, wait.coerceAtLeast(0))
    }

    private fun shoot() {
        lastShot = SystemClock.uptimeMillis()
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(result: ScreenshotResult) {
                val hw = result.hardwareBuffer
                val shot = try {
                    Bitmap.wrapHardwareBuffer(hw, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                } finally {
                    hw.close()
                }
                CaptureHolder.put(if (shot != null) Capture.Shot(shot) else Capture.Problem(Capture.Reason.FAILED))
                openOverlay(this@CaptureService)
            }

            override fun onFailure(errorCode: Int) {
                android.util.Log.w("CircleSelect", "screenshot failed: $errorCode")
                CaptureHolder.put(Capture.Problem(Capture.Reason.FAILED))
                openOverlay(this@CaptureService)
            }
        })
    }

    companion object {
        @Volatile
        var instance: CaptureService? = null
            private set

        fun openOverlay(context: Context) {
            context.startActivity(
                Intent(context, OverlayActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
            )
        }
    }
}
