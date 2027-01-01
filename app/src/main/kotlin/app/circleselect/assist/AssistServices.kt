package app.circleselect.assist

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import app.circleselect.capture.Capture
import app.circleselect.capture.CaptureHolder
import app.circleselect.capture.CaptureService
import app.circleselect.ui.overlay.OverlayActivity

/** Makes Circle Select selectable as the default digital assistant. */
class AssistService : VoiceInteractionService()

class AssistSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = AssistSession(this)
}

/**
 * One assistant invocation. The system hands over a screenshot of what was on screen
 * (when "Use screenshot" is on); the overlay opens on it.
 */
class AssistSession(context: Context) : VoiceInteractionSession(context) {
    private val main = Handler(Looper.getMainLooper())
    private var handled = false
    private val fallback = Runnable {
        if (handled) return@Runnable
        handled = true
        val service = CaptureService.instance
        hide()
        if (service != null) {
            service.capture(delayMs = 300)
        } else {
            CaptureHolder.put(Capture.Problem(Capture.Reason.ASSIST_NO_SCREENSHOT))
            open()
        }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        handled = false
        // No screenshot is coming when the flag is off; wait a little either way.
        val wait = if (showFlags and SHOW_WITH_SCREENSHOT != 0) 1500L else 100L
        main.postDelayed(fallback, wait)
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onHandleScreenshot(screenshot: Bitmap?) {
        if (handled) return
        handled = true
        main.removeCallbacks(fallback)
        val copy = screenshot?.copy(Bitmap.Config.ARGB_8888, false)
        // A null screenshot means the screen on show doesn't allow capture.
        CaptureHolder.put(if (copy != null) Capture.Shot(copy) else Capture.Problem(Capture.Reason.FAILED))
        open()
    }

    override fun onHide() {
        main.removeCallbacks(fallback)
        super.onHide()
    }

    private fun open() {
        val intent = Intent(context, OverlayActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
        runCatching { startAssistantActivity(intent) }.onFailure {
            CaptureService.openOverlay(context)
        }
        hide()
    }
}

/** Required by the assistant role; Circle Select does no speech recognition. */
class AssistRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        listener?.error(android.speech.SpeechRecognizer.ERROR_CLIENT)
    }

    override fun onCancel(listener: Callback?) = Unit

    override fun onStopListening(listener: Callback?) = Unit
}
