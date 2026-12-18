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
import app.fader.audio.Eq
import app.fader.audio.GainEngine
import app.fader.audio.Taper
import app.fader.service.FaderService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class FaderState(
    val enabled: Boolean = false,
    /** Where media is playing now. */
    val output: Output = Output.SPEAKER,
    /** The settings of [output]. */
    val device: DeviceSettings = DeviceSettings(),
    /**
     * Fader works on this output: its settings changed the sound when Fader was switched on or
     * the sound arrived here, or have been changed since. An output left at its neutral settings
     * is left alone, without the audio effect in its path.
     */
    val touched: Boolean = false,
    val systemVolume: Int = 0,
    val systemVolumeMin: Int = 0,
    val systemVolumeMax: Int = 15,
    val engine: EngineStatus = EngineStatus(),
    /** How Fader shows that it is on, chosen in its settings. */
    val notificationStyle: NotificationStyle = NotificationStyle.ISLAND,
) {
    /** Fader travel on this output, 0 (silent) to 1 (untouched system volume). */
    val position: Float get() = device.position
    val eq: EqSettings get() = device.eq
    val gainDb: Float get() = Taper.dbAt(position)

    /** Fader is on and works on this output, so its effect is attached. */
    val shaping: Boolean get() = enabled && touched

    /** The effect should be attached and the phone refused it. */
    val failed: Boolean get() = shaping && engine.error != null

    /** Fader is on and doing what it should here. */
    val live: Boolean get() = enabled && !failed && (engine.engaged || !shaping)
}

/**
 * The single source of truth for the app: user settings, the audio output, the system volume,
 * and the gain engine that turns the settings into sound. Lives for the whole process; the
 * activities, the notification, the tile and the boot receiver all talk to this one object.
 *
 * The fader level and the equalizer belong to the output media is playing on. Each output
 * keeps its own, and when the sound moves to another one its settings take over at once,
 * except that its equalizer starts off.
 */
class FaderController(private val app: Application) {

    private val prefs = app.getSharedPreferences("fader", Context.MODE_PRIVATE)
    private val store = DeviceStore(app)
    private val audio = app.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    private val _state = MutableStateFlow(
        FaderState(
            enabled = prefs.getBoolean(KEY_ENABLED, false),
            notificationStyle = NotificationStyle.named(prefs.getString(KEY_NOTIFICATION, null)),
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

    private val recheck = Runnable { refresh() }

    /** Unsaved changes to the current output's settings. Main thread only. */
    private var dirty = false
    private val save = Runnable { saveNow() }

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
        val output = currentOutput()
        val device = settingsFor(output)
        _state.update { it.copy(output = output, device = device, touched = !device.neutral).withSystemVolume() }
        Log.i(TAG, "output: $output")
        // After a restart the sound is at full level, so put the settings back at once.
        apply(snap = true)
    }

    fun setEnabled(on: Boolean) {
        if (state.value.enabled == on) return
        _state.update { it.copy(enabled = on, touched = !it.device.neutral) }
        prefs.edit { putBoolean(KEY_ENABLED, on) }
        apply()
        if (on) FaderService.start(app) else FaderService.stop(app)
    }

    fun setNotificationStyle(style: NotificationStyle) {
        if (state.value.notificationStyle == style) return
        _state.update { it.copy(notificationStyle = style) }
        prefs.edit { putString(KEY_NOTIFICATION, style.name) }
    }

    fun setPosition(position: Float) = changeDevice { it.copy(position = position.coerceIn(0f, 1f)) }

    /** Moves the fader by a fraction of its travel; equal nudges sound about equally big. */
    fun nudge(delta: Float) = setPosition(state.value.position + delta)

    fun setEq(eq: EqSettings) = changeDevice {
        it.copy(eq = eq.copy(gains = List(Eq.BANDS) { b -> Eq.snap(eq.gains.getOrElse(b) { 0f }) }))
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

    /**
     * Re-reads everything the system may have changed while nobody was listening, or while the
     * phone had frozen this process (see [BackgroundLimits]): what changes then is never delivered.
     */
    fun refresh() {
        refreshOutput()
        refreshSystemVolume()
    }

    /** Debug hook, see [GainEngine.restrictTo]. */
    fun restrictBackend(backend: Backend?) = engine.restrictTo(backend)

    private inline fun changeDevice(change: (DeviceSettings) -> DeviceSettings) {
        val before = state.value.device
        val after = change(before)
        if (after == before) return
        // Once attached, the effect stays until the output or the switch changes, even back at
        // neutral settings: attaching or detaching it mid-song shifts the sound by the effect's
        // delay, which is heard as a gap or a skip.
        _state.update { it.copy(device = after, touched = it.touched || !after.neutral) }
        apply()
        // Dragging produces a stream of changes; the last one is what gets written.
        dirty = true
        main.removeCallbacks(save)
        main.postDelayed(save, SAVE_DELAY_MS)
    }

    private fun saveNow() {
        main.removeCallbacks(save)
        if (!dirty) return
        dirty = false
        val s = state.value
        store.save(s.output.key, s.device)
    }

    private fun apply(snap: Boolean = false) {
        val s = state.value
        engine.request(
            active = s.shaping,
            gainDb = s.gainDb,
            eq = s.eq.gains.takeIf { s.eq.enabled },
            snap = snap,
        )
    }

    private fun onRoutingMayHaveChanged() {
        // The volume too, even when the output is already known: the system switches to the new
        // output's volume a moment after the sound has moved, and does not announce it as a
        // volume change.
        refresh()
        // The device list updates a moment before routing actually switches over.
        main.removeCallbacks(recheck)
        main.postDelayed(recheck, ROUTE_RECHECK_MS)
    }

    private fun refreshOutput() {
        val output = currentOutput()
        if (output == state.value.output) return
        // What was just changed belongs to the output it was changed on.
        saveNow()
        // The equalizer comes back off, with its curve kept, and is switched on by hand: it
        // needs the audio effect, which delays the sound (see GainEffect).
        val stored = settingsFor(output)
        val device = stored.copy(eq = stored.eq.copy(enabled = false))
        if (device != stored) store.save(output.key, device)
        // Each output has its own system volume too.
        _state.update { it.copy(output = output, device = device, touched = !device.neutral).withSystemVolume() }
        Log.i(TAG, "output: $output, $device")
        // The new output starts at its own settings rather than gliding there from the last
        // one's: earphones that were turned down must not begin with a loud moment.
        apply(snap = true)
    }

    private fun settingsFor(output: Output): DeviceSettings {
        store.load(output.key)?.let { return it }
        // Earlier versions kept a single fader level, meant for Bluetooth earphones unless
        // "Bluetooth only" was switched off. The first output it applied to takes it over, so
        // the earphones do not come back louder after the update.
        if (prefs.contains(LEGACY_POSITION) &&
            (output.kind == OutputKind.BLUETOOTH || !prefs.getBoolean(LEGACY_BT_ONLY, true))
        ) {
            val settings = DeviceSettings(position = prefs.getFloat(LEGACY_POSITION, 1f).coerceIn(0f, 1f))
            prefs.edit {
                remove(LEGACY_POSITION)
                remove(LEGACY_BT_ONLY)
            }
            store.save(output.key, settings)
            Log.i(TAG, "earlier fader level ${settings.position} now belongs to $output")
            return settings
        }
        return DeviceSettings()
    }

    private fun refreshSystemVolume() = _state.update { it.withSystemVolume() }

    private fun FaderState.withSystemVolume() = copy(
        systemVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC),
        systemVolumeMin = audio.getStreamMinVolume(AudioManager.STREAM_MUSIC),
        systemVolumeMax = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
    )

    private fun currentOutput(): Output {
        // Android 13+ can say where media would play right now, which also covers the user
        // moving the sound to another output while the old one stays connected.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val devices = try {
                audio.getAudioDevicesForAttributes(MEDIA_ATTRIBUTES)
            } catch (t: Throwable) {
                emptyList()
            }
            Output.pick(devices)?.let { return it }
        }
        // Older versions: the connected output Android prefers for media is where it goes.
        return Output.pick(audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList(), mediaOnly = true)
            ?: Output.SPEAKER
    }

    companion object {
        private const val TAG = "Fader"

        private const val KEY_ENABLED = "enabled"
        private const val KEY_NOTIFICATION = "notification"

        // From before settings were kept per output.
        private const val LEGACY_POSITION = "position"
        private const val LEGACY_BT_ONLY = "bluetooth_only"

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
    }
}
