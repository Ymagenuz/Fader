package app.fader.audio

import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign

data class EngineStatus(
    /** A gain stage is attached to the output and shaping the sound. */
    val engaged: Boolean = false,
    val backend: String? = null,
    /** Quietest level the attached stage can reach. */
    val floorDb: Float = GainEffects.MUTE_DB,
    val error: String? = null,
) {
    /** True when the stage cannot fade all the way to silence (the Equalizer fallback). */
    val limited: Boolean get() = engaged && floorDb > GainEngine.AUDIBLE_FLOOR_DB
}

/**
 * Owns the system-wide gain stage and moves it towards the requested level.
 *
 * The gain is never jumped while audible: every change is broken into steps of at most a
 * decibel or so, a hundred times a second, which the ear hears as one continuous glide.
 * All effect calls happen on a private thread, so dragging the fader never waits on the
 * audio server.
 */
class GainEngine(private val onStatus: (EngineStatus) -> Unit) {

    private val thread = HandlerThread("fader-gain").apply { start() }
    private val handler = Handler(thread.looper)

    // What the app wants; written from any thread.
    private val lock = Any()
    private var wantActive = false
    private var wantDb = 0f
    private var snapPending = false
    private var onlyBackend: Backend? = null
    private var reopenPending = false

    // What the audio server has; engine thread only.
    private var effect: GainEffect? = null
    private var appliedDb = 0f
    private var ramping = false
    private var retryMs = RETRY_MIN_MS
    private var lastStatus = EngineStatus()

    /**
     * @param active whether the gain stage should be in the signal path at all. Going inactive
     *   fades back up to the untouched level and then detaches.
     * @param snap apply the level at once instead of gliding to it. Used when earphones have
     *   just connected, where gliding down from full level would start with a loud moment.
     */
    fun request(active: Boolean, gainDb: Float, snap: Boolean = false) {
        synchronized(lock) {
            wantActive = active
            wantDb = gainDb
            if (snap) snapPending = true
        }
        handler.post(wake)
    }

    /** Debug hook: force a particular effect type, or null for automatic choice. */
    fun restrictTo(backend: Backend?) {
        synchronized(lock) {
            onlyBackend = backend
            reopenPending = true
            snapPending = true
        }
        handler.post(wake)
    }

    private val wake: Runnable = Runnable {
        if (!ramping) {
            ramping = true
            handler.removeCallbacks(watchdog)
            tick()
        }
    }

    private val tickAgain = Runnable { tick() }

    private fun tick() {
        val active: Boolean
        val requestedDb: Float
        val snap: Boolean
        val only: Backend?
        val reopen: Boolean
        synchronized(lock) {
            active = wantActive
            requestedDb = wantDb
            snap = snapPending
            snapPending = false
            only = onlyBackend
            reopen = reopenPending
            reopenPending = false
        }
        if (reopen) close()

        var fx = effect
        var fresh = false
        if (fx == null) {
            if (!active) {
                settle()
                return
            }
            fx = try {
                GainEffects.open(only)
            } catch (t: Throwable) {
                failed(t)
                return
            }
            effect = fx
            appliedDb = 0f
            fresh = true
            Log.i(TAG, "gain stage attached: ${fx.name}, floor ${fx.floorDb} dB")
        }

        val goal = when {
            !active -> 0f
            requestedDb <= AUDIBLE_FLOOR_DB -> fx.floorDb
            else -> max(requestedDb, fx.floorDb)
        }
        val next = if (snap) goal else glide(appliedDb, goal, if (active) MAX_STEP_DB else RELEASE_STEP_DB)
        try {
            if (fresh || next != appliedDb) fx.setGainDb(next)
            // A new stage is given its level before it is switched on, so it never passes
            // a single buffer at the wrong volume.
            if (fresh) fx.setEnabled(true)
        } catch (t: Throwable) {
            close()
            failed(t)
            return
        }
        appliedDb = next
        retryMs = RETRY_MIN_MS
        if (fresh) publish()

        if (next != goal) {
            handler.postDelayed(tickAgain, TICK_MS)
            return
        }
        if (!active) close()
        settle()
    }

    /** One step from [current] towards [goal]: eased, and never more than [maxStep] dB. */
    private fun glide(current: Float, goal: Float, maxStep: Float): Float {
        // Nothing below the floor is audible, so only the audible stretch is worth ramping.
        val from = max(current, AUDIBLE_FLOOR_DB)
        val to = max(goal, AUDIBLE_FLOOR_DB)
        val gap = to - from
        if (abs(gap) <= ARRIVE_DB) return goal
        val move = (gap * EASE).coerceIn(-maxStep, maxStep)
        return from + if (abs(move) < ARRIVE_DB) sign(gap) * ARRIVE_DB else move
    }

    private fun settle() {
        ramping = false
        publish()
        if (effect != null) handler.postDelayed(watchdog, WATCHDOG_MS)
    }

    private fun failed(t: Throwable) {
        ramping = false
        Log.w(TAG, "gain stage failed: $t")
        publish(error = t.message ?: t.javaClass.simpleName)
        // Keep trying: the audio server may be restarting, or another app may let go.
        // When it comes back the sound is at full level, so restore the trim at once.
        synchronized(lock) { snapPending = true }
        handler.removeCallbacks(wake)
        handler.postDelayed(wake, retryMs)
        retryMs = min(retryMs * 2, RETRY_MAX_MS)
    }

    private val watchdog: Runnable = object : Runnable {
        override fun run() {
            val fx = effect ?: return
            val healthy = try {
                fx.isHealthy()
            } catch (t: Throwable) {
                false
            }
            if (healthy) {
                handler.postDelayed(this, WATCHDOG_MS)
            } else {
                Log.w(TAG, "gain stage lost, reattaching")
                close()
                synchronized(lock) { snapPending = true }
                wake.run()
            }
        }
    }

    private fun close() {
        val fx = effect ?: return
        effect = null
        appliedDb = 0f
        try {
            fx.setEnabled(false)
        } catch (_: Throwable) {
        }
        try {
            fx.release()
        } catch (_: Throwable) {
        }
        Log.i(TAG, "gain stage detached")
    }

    private fun publish(error: String? = null) {
        val fx = effect
        val status = EngineStatus(
            engaged = fx != null,
            backend = fx?.name,
            floorDb = fx?.floorDb ?: GainEffects.MUTE_DB,
            error = error,
        )
        if (status != lastStatus) {
            lastStatus = status
            onStatus(status)
        }
    }

    companion object {
        private const val TAG = "Fader"

        /** Below this the signal is inaudible; the fader treats it as silence. */
        const val AUDIBLE_FLOOR_DB = -80f

        private const val TICK_MS = 10L
        private const val EASE = 0.3f
        private const val MAX_STEP_DB = 1.5f       // 150 dB/s while following the fader
        private const val RELEASE_STEP_DB = 0.4f   // 40 dB/s when handing the volume back
        private const val ARRIVE_DB = 0.02f
        private const val WATCHDOG_MS = 3_000L
        private const val RETRY_MIN_MS = 500L
        private const val RETRY_MAX_MS = 30_000L
    }
}
