package app.circleselect.capture

import android.graphics.Bitmap

/** What the overlay should show: a screenshot, or why there is none. */
sealed interface Capture {
    class Shot(val bitmap: Bitmap) : Capture
    data class Problem(val reason: Reason) : Capture

    enum class Reason { FAILED, ASSIST_NO_SCREENSHOT }
}

/** Hands the latest capture from the capturing service to the overlay, in memory only. */
object CaptureHolder {
    @Volatile
    private var latest: Capture? = null

    fun put(c: Capture) {
        latest = c
    }

    fun take(): Capture? = latest.also { latest = null }
}
