package app.fader

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.activity.addCallback
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fader.ui.FaderTheme
import app.fader.ui.PanelScreen

/**
 * The panel as the tile's dialog (TileService.showDialog) instead of an activity.
 *
 * Opening an activity pauses the app in front, and some video apps stop playing then, at least
 * on the speaker. A dialog leaves that app running as it was. The notification has no such
 * window to show without an extra permission, so it opens [PanelActivity].
 *
 * @param onOpenApp starts the main screen.
 */
class PanelDialog(context: Context, private val onOpenApp: () -> Unit) :
    ComponentDialog(context, R.style.Theme_Fader_PanelWindow) {

    private val controller = context.fader
    private val shown = MutableTransitionState(false)

    // Home, Recents and the screen going off: as with the panel activity, a panel left behind
    // would only be in the way later.
    private val closer = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = close()
    }

    init {
        window?.apply {
            setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            // The panel slides in and out by itself and draws its own dimming.
            setWindowAnimations(0)
            WindowCompat.setDecorFitsSystemWindows(this, false)
            attributes = attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        onBackPressedDispatcher.addCallback(this) { close() }
        setContentView(
            ComposeView(this.context).apply {
                setContent {
                    FaderTheme {
                        val state by controller.state.collectAsStateWithLifecycle()
                        PanelScreen(
                            state = state,
                            visible = shown,
                            onDismissRequest = ::close,
                            onDismissed = ::dismiss,
                            onEnabledChange = controller::setEnabled,
                            onPositionChange = controller::setPosition,
                            onNudge = controller::nudge,
                            onOpenApp = {
                                onOpenApp()
                                dismiss()
                            },
                        )
                    }
                }
            }
        )
    }

    override fun onStart() {
        super.onStart()
        controller.refresh()
        ContextCompat.registerReceiver(
            context,
            closer,
            IntentFilter().apply {
                // Deprecated only for apps sending it; the system still sends it for Home and Recents.
                @Suppress("DEPRECATION")
                addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
                addAction(Intent.ACTION_SCREEN_OFF)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        shown.targetState = true
    }

    override fun onStop() {
        context.unregisterReceiver(closer)
        super.onStop()
    }

    /** Slides the panel out, then closes the window. */
    fun close() {
        shown.targetState = false
    }

}
