package app.circleselect.ui.overlay

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.circleselect.capture.CaptureHolder
import app.circleselect.ui.theme.OverlayTheme

/** Shows the frozen screenshot full screen, with everything you can do on it. */
class OverlayActivity : ComponentActivity() {
    private val vm: OverlayViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        val capture = CaptureHolder.take()
        if (capture != null) {
            vm.load(capture)
        } else if (vm.screenshot == null && vm.note == null) {
            finish()
            return
        }
        setContent {
            OverlayTheme {
                BackHandler { if (!vm.back()) finishQuietly() }
                OverlayScreen(vm, onClose = ::finishQuietly)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        CaptureHolder.take()?.let { vm.load(it) }
    }

    override fun onStop() {
        super.onStop()
        // Leaving the overlay (home, another app) ends it, as the screenshot is out of date.
        if (!isChangingConfigurations) finishQuietly()
    }

    private fun finishQuietly() {
        if (isFinishing) return
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
