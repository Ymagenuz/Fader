package app.fader

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import app.fader.audio.Backend
import app.fader.audio.EngineStatus
import app.fader.audio.GainEngine
import app.fader.audio.Taper
import app.fader.service.FaderService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Where media audio is going right now. */
data class Route(val bluetooth: Boolean = false, val name: String? = null)

data class FaderState(
    val enabled: Boolean = false,
    /** Fader travel, 0 (silent) to 1 (untouched system volume). */
    val position: Float = 1f,
    val bluetoothOnly: Boolean = true,
    val route: Route = Route(),
    val systemVolume: Int = 0,
    val systemVolumeMin: Int = 0,
    val systemVolumeMax: Int = 15,
    val engine: EngineStatus = EngineStatus(),
) {
    val gainDb: Float get() = Taper.dbAt(position)

    /** The current output is one Fader is allowed to touch. */
    val routed: Boolean get() = route.bluetooth || !bluetoothOnly

    /** The fader is (or should be) shaping what the user hears. */
    val applying: Boolean get() = enabled && routed
}

/**
 * The single source of truth for the app: user settings, the audio route, the system volume,
 * and the gain engine that turns the fader position into sound. Lives for the whole process;
 * the activity, the notification and the boot receiver all talk to this one object.
 */
class FaderController(private val app: Application) {

    private val prefs = app.getSharedPreferences("fader", Context.MODE_PRIVATE)
    private val audio = app.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    private val _state = MutableStateFlow(
        FaderState(
            enabled = prefs.getBoolean(KEY_ENABLED, false),
            position = prefs.getFloat(KEY_POSITION, 1f).coerceIn(0f, 1f),
            bluetoothOnly = prefs.getBoolean(KEY_BT_ONLY, true),
        )
    )
    val state: StateFlow<FaderState> = _state.asStateFlow()

    private val engine = GainEngine { status -> _state.update { it.copy(engine = status) } }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = onRoutingMayHaveChanged()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = onRoutingMayHaveChanged()
    }

    private val audioReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_VOLUME_CHANGED -> refreshSystemVolume()
                ACTION_STREAM_DEVICES_CHANGED -> onRoutingMayHaveChanged()
            }
        }
    }

    private val recheckRoute = Runnable { refreshRoute() }
    private val savePosition = Runnable { prefs.edit { putFloat(KEY_POSITION, state.value.position) } }

    init {
        audio.registerAudioDeviceCallback(deviceCallback, main)
        ContextCompat.registerReceiver(
            app,
            audioReceiver,
            IntentFilter().apply {
                addAction(ACTION_VOLUME_CHANGED)
                addAction(ACTION_STREAM_DEVICES_CHANGED)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        _state.update { it.copy(route = currentRoute()) }
        refreshSystemVolume()
        // After a restart the sound is at full level, so put the trim back at once.
        apply(snap = true)
    }

    fun setEnabled(on: Boolean) {
        if (state.value.enabled == on) return
        _state.update { it.copy(enabled = on) }
        prefs.edit { putBoolean(KEY_ENABLED, on) }
        apply()
        if (on) FaderService.start(app) else FaderService.stop(app)
    }

    fun setPosition(position: Float) {
        val clamped = position.coerceIn(0f, 1f)
        if (clamped == state.value.position) return
        _state.update { it.copy(position = clamped) }
        apply()
        main.removeCallbacks(savePosition)
        main.postDelayed(savePosition, SAVE_DELAY_MS)
    }

    /** Moves the fader by a fraction of its travel; equal nudges sound about equally big. */
    fun nudge(delta: Float) = setPosition(state.value.position + delta)

    fun setBluetoothOnly(only: Boolean) {
        if (state.value.bluetoothOnly == only) return
        _state.update { it.copy(bluetoothOnly = only) }
        prefs.edit { putBoolean(KEY_BT_ONLY, only) }
        apply()
    }

    fun setSystemVolume(index: Int) {
        val s = state.value
        val target = index.coerceIn(s.systemVolumeMin, s.systemVolumeMax)
        if (target == s.systemVolume) return
        try {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        } catch (e: SecurityException) {
            Log.w(TAG, "system volume change refused: $e")
        }
        refreshSystemVolume()
    }

    /** Re-reads everything the system may have changed while nobody was listening. */
    fun refresh() {
        refreshRoute()
        refreshSystemVolume()
    }

    /** Debug hook, see [GainEngine.restrictTo]. */
    fun restrictBackend(backend: Backend?) = engine.restrictTo(backend)

    private fun apply(snap: Boolean = false) {
        val s = state.value
        engine.request(active = s.applying, gainDb = s.gainDb, snap = snap)
    }

    private fun onRoutingMayHaveChanged() {
        refreshRoute()
        // The device list updates a moment before routing actually switches over.
        main.removeCallbacks(recheckRoute)
        main.postDelayed(recheckRoute, ROUTE_RECHECK_MS)
    }

    private fun refreshRoute() {
        val route = currentRoute()
        val before = state.value
        if (route == before.route) return
        _state.update { it.copy(route = route) }
        val after = state.value
        Log.i(TAG, "route: $route")
        // Earphones that have just connected must start at the trimmed level, not glide to it.
        apply(snap = after.applying && !before.applying)
    }

    private fun refreshSystemVolume() {
        val volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val min = audio.getStreamMinVolume(AudioManager.STREAM_MUSIC)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        _state.update { it.copy(systemVolume = volume, systemVolumeMin = min, systemVolumeMax = max) }
    }

    private fun currentRoute(): Route {
        // Android 13+ can say where media would play right now, which also covers the user
        // switching back to the phone speaker while earphones stay connected.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val devices = try {
                audio.getAudioDevicesForAttributes(MEDIA_ATTRIBUTES)
            } catch (t: Throwable) {
                emptyList()
            }
            if (devices.isNotEmpty()) {
                val bluetooth = devices.firstOrNull { it.type in BLUETOOTH_MEDIA_TYPES }
                return Route(bluetooth != null, (bluetooth ?: devices.first()).displayName())
            }
        }
        // Older versions: a connected Bluetooth media device is where media goes.
        val bluetooth = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull { it.type in BLUETOOTH_MEDIA_TYPES }
        return Route(bluetooth != null, bluetooth?.displayName())
    }

    private fun AudioDeviceInfo.displayName(): String? =
        productName?.toString()?.trim()?.takeIf { it.isNotEmpty() }

    companion object {
        private const val TAG = "Fader"

        private const val KEY_ENABLED = "enabled"
        private const val KEY_POSITION = "position"
        private const val KEY_BT_ONLY = "bluetooth_only"

        private const val SAVE_DELAY_MS = 400L
        private const val ROUTE_RECHECK_MS = 600L

        // Sent by the system on every volume or routing change. Not in the public SDK, but
        // unchanged since Android 1.x and the only way to hear about hardware-button presses.
        private const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        private const val ACTION_STREAM_DEVICES_CHANGED = "android.media.STREAM_DEVICES_CHANGED_ACTION"

        private val MEDIA_ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        // Classic A2DP plus the LE Audio variants. Bluetooth SCO is the call channel and
        // deliberately absent: Fader is for media.
        private val BLUETOOTH_MEDIA_TYPES = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_HEARING_AID,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_BLE_BROADCAST,
        )
    }
}
