package app.fader.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.fader.FaderState
import app.fader.MainActivity
import app.fader.PanelDialog
import app.fader.R
import app.fader.fader
import app.fader.ui.formatDb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * A Quick Settings tile that shows the current level and opens the panel, so the fader can be
 * reached from inside any app. Long-pressing it opens the main screen.
 */
class FaderTileService : TileService() {

    private var listening: CoroutineScope? = null

    override fun onStartListening() {
        super.onStartListening()
        // Opening Quick Settings also wakes this process if the phone had frozen it.
        fader.refresh()
        listening?.cancel()
        listening = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scope ->
            scope.launch {
                fader.state
                    .map { TileContent.of(it, this@FaderTileService) }
                    .distinctUntilChanged()
                    .collect(::show)
            }
        }
    }

    override fun onStopListening() {
        listening?.cancel()
        listening = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun(::openPanel) else openPanel()
    }

    /**
     * Shows the panel as the tile's own dialog, which closes Quick Settings and needs no
     * permission. Being a window rather than an activity, it leaves the app in front playing.
     */
    private fun openPanel() {
        showDialog(PanelDialog(this) { collapseInto(Intent(this, MainActivity::class.java)) })
    }

    // The Intent form is refused from Android 14 on, where the PendingIntent form exists.
    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun collapseInto(intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun show(content: TileContent) {
        val tile = qsTile ?: return
        tile.state = if (content.enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = content.subtitle
        tile.updateTile()
    }

    /** Exactly what the tile shows, so it is only redrawn when that changes. */
    private data class TileContent(val enabled: Boolean, val subtitle: String) {
        companion object {
            fun of(state: FaderState, service: TileService) = TileContent(
                enabled = state.enabled,
                subtitle = when {
                    !state.enabled -> service.getString(R.string.tile_off)
                    state.position <= 0f -> service.getString(R.string.db_silent)
                    else -> service.getString(R.string.db_value, formatDb(state.gainDb))
                },
            )
        }
    }
}
