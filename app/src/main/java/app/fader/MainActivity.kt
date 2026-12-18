package app.fader

import android.Manifest
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.fader.service.FaderService
import app.fader.service.FaderTileService
import app.fader.ui.FaderScreen
import app.fader.ui.FaderTheme
import app.fader.ui.NotificationUi
import app.fader.ui.UpdateUi
import app.fader.update.UpdateState
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val controller by lazy { fader }
    private val updates by lazy { updater }

    /** Whether the phone may freeze Fader in the background; re-read whenever this screen returns. */
    private var mayBeFrozen by mutableStateOf(false)

    /** What the phone lets each notification style do; re-read whenever this screen returns. */
    private var notificationSupport by mutableStateOf(NotificationSupport())

    /** Set while the user is on Android's page for letting Fader install updates. */
    private var installWhenAllowed = false

    /** Whether this screen has asked for the notification permission since it was created. */
    private var askedForNotifications = false

    // Without the permission Fader still runs, just without its notification. With it, the
    // notification the service posted while blocked has to be put up again to show.
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted && controller.state.value.enabled) FaderService.repost(this)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // The hardware volume buttons are left entirely to the system. This only makes sure
        // they act on media volume while Fader is on screen, even when nothing is playing.
        volumeControlStream = AudioManager.STREAM_MUSIC
        setContent {
            FaderTheme {
                val state by controller.state.collectAsStateWithLifecycle()
                val update by updates.state.collectAsStateWithLifecycle()
                FaderScreen(
                    state = state,
                    onEnabledChange = ::setEnabled,
                    onPositionChange = controller::setPosition,
                    onNudge = controller::nudge,
                    onSystemVolumeChange = controller::setSystemVolume,
                    onEqChange = controller::setEq,
                    mayBeFrozen = mayBeFrozen,
                    onLiftLimits = { BackgroundLimits.askToLift(this) },
                    onAddTile = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ::addTile else null,
                    notification = NotificationUi(
                        support = notificationSupport,
                        islandName = if (Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)) {
                            R.string.pref_notification_island
                        } else {
                            R.string.pref_notification_live
                        },
                        onStyleChange = controller::setNotificationStyle,
                        onAllowIsland = { Notifications.openIslandSettings(this) },
                        onHide = { Notifications.openHiddenSettings(this) },
                    ),
                    update = UpdateUi(
                        state = update,
                        installedVersion = updates.installedVersion,
                        onCheck = { updates.check() },
                        onInstall = ::installUpdate,
                    ),
                )
            }
        }

        // Android's install confirmation is opened only while this screen is in front.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                updates.state.collect { update ->
                    if (update is UpdateState.Confirm) {
                        updates.onConfirmShown()
                        startActivity(update.intent)
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        controller.refresh()
        if (controller.state.value.enabled) {
            // Covers a start the system refused while the app was in the background (e.g. after boot).
            FaderService.start(this)
            // Fader can be on with its notification blocked: switched on before the permission was
            // given, or the permission taken back since. Without it the notification and its
            // controls never show, so ask again here, once per visit, unless none was chosen. Android stops showing the
            // request by itself after the user has turned it down twice.
            if (!askedForNotifications) askForNotifications()
        }
        updates.checkIfDue()
    }

    override fun onResume() {
        super.onResume()
        mayBeFrozen = !BackgroundLimits.lifted(this)
        notificationSupport = Notifications.support(this)
        if (installWhenAllowed) {
            installWhenAllowed = false
            if (packageManager.canRequestPackageInstalls()) updates.install()
        }
    }

    private fun setEnabled(on: Boolean) {
        controller.setEnabled(on)
        if (on) askForNotifications()
    }

    private fun askForNotifications() {
        askedForNotifications = true
        // Not for someone who chose to have none.
        if (controller.state.value.notificationStyle != NotificationStyle.NONE &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun installUpdate() {
        if (packageManager.canRequestPackageInstalls()) {
            updates.install()
            return
        }
        // Before an app may install anything, Android has the user allow it on a settings page.
        // The update starts on return if they did.
        installWhenAllowed = true
        Toast.makeText(this, R.string.update_allow_install, Toast.LENGTH_LONG).show()
        startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", packageName, null)))
    }

    /** Shows the system's own prompt for adding the tile; it says by itself when the tile was added. */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun addTile() {
        getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(this, FaderTileService::class.java),
            getString(R.string.tile_label),
            Icon.createWithResource(this, R.drawable.ic_stat_fader),
            mainExecutor,
        ) { result ->
            val message = when (result) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED,
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> return@requestAddTileService
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> R.string.tile_already_added
                // Some phones do not offer the prompt at all.
                else -> R.string.tile_add_failed
            }
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }
    }
}
