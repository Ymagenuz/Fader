package app.fader

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fader.service.FaderService
import app.fader.ui.FaderTheme
import app.fader.ui.PanelScreen

/**
 * The fader on its own, in a see-through window over whatever app is in front. Opened from
 * the notification and the Quick Settings tile, so the level can be changed without leaving
 * that app. It lives in a task of its own, so opening it never brings the main screen along.
 */
class PanelActivity : ComponentActivity() {

    private val controller by lazy { fader }
    private val shown = MutableTransitionState(false)

    // As on the main screen: without the permission Fader still runs, just without its notification,
    // and once it is given the notification is put up again.
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted && controller.state.value.enabled) FaderService.repost(this)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Leaves the volume buttons to the system, as the main screen does.
        volumeControlStream = AudioManager.STREAM_MUSIC
        onBackPressedDispatcher.addCallback(this) { dismiss() }
        setContent {
            FaderTheme {
                val state by controller.state.collectAsStateWithLifecycle()
                PanelScreen(
                    state = state,
                    visible = shown,
                    onDismissRequest = ::dismiss,
                    onDismissed = ::finish,
                    onEnabledChange = ::setEnabled,
                    onPositionChange = controller::setPosition,
                    onNudge = controller::nudge,
                    onOpenApp = ::openApp,
                )
            }
        }
        shown.targetState = true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        shown.targetState = true
    }

    override fun onStart() {
        super.onStart()
        controller.refresh()
        if (controller.state.value.enabled) FaderService.start(this)
    }

    override fun onStop() {
        super.onStop()
        // A panel left behind by Home or the screen going off would only be in the way later.
        if (!isChangingConfigurations) finish()
    }

    private fun dismiss() {
        shown.targetState = false
    }

    private fun openApp() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    private fun setEnabled(on: Boolean) {
        controller.setEnabled(on)
        if (on &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    companion object {
        fun intent(context: Context): Intent =
            Intent(context, PanelActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
