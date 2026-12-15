package app.fader.audio

import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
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
    /** False when the attached stage cannot equalize, even with the equalizer switched on. */
    val equalizes: Boolean = true,
    val error: String? = null,
) {
    /** True when the stage cannot fade all the way to silence (the Equalizer fallback). */
    val limited: Boolean get() = engaged && floorDb > GainEngine.AUDIBLE_FLOOR_DB
}

/**
 * Owns the system-wide gain stage and moves it towards the requested level and equalizer curve.
 *
 * Nothing is jumped while audible: every change is broken into steps of at most a decibel or
 * so, a hundred times a second, which the ear hears as one continuous glide. All effect calls
 * happen on a private thread, so dragging the fader or a band never waits on the audio server.
 */
class GainEngine(private val onStatus: (EngineStatus) -> Unit) {

    private val thread = HandlerThread("fader-gain").apply { start() }
    private val handler = Handler(thread.looper)

    // What the app wants; written from any thread.
    private val lock = Any()
    private var wantActive = false
    private var wantDb = 0f
    private var wantEq: List<Float>? = null
    private var snapPending = false
    private var onlyBackend: Backend? = null
    private var reopenPending = false

    // What the audio server has; engine thread only.
    private var effect: GainEffect? = null
    private var appliedDb = 0f
    private var appliedEq = FloatArray(0)
    private var ramping = false
    private var retryMs = RETRY_MIN_MS
    private var lastStatus = EngineStatus()

    /** The phone refused a DynamicsProcessing stage with equalizer bands. Until reattached. */
    private var eqRefused = false

    /** A stage of the other kind could not take over. The one attached stays until reattached. */
    private var swapRefused = false

    /**
     * @param active whether the gain stage should be in the signal path at all. Going inactive
     *   fades back up to the untouched level and flat response, and then detaches.
     * @param eq the equalizer's band settings (see [Eq]), or null for a flat response.
     * @param snap apply the level and curve at once instead of gliding to them. Used when the
     *   sound has just moved to another output, which should start at its own settings rather
     *   than glide there from the last one's.
     */
    fun request(active: Boolean, gainDb: Float, eq: List<Float>?, snap: Boolean = false) {
        synchronized(lock) {
            wantActive = active
            wantDb = gainDb
            wantEq = eq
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
        val requestedEq: List<Float>?
        val snap: Boolean
        val only: Backend?
        val reopen: Boolean
        synchronized(lock) {
            active = wantActive
            requestedDb = wantDb
            requestedEq = wantEq
            snap = snapPending
            snapPending = false
            only = onlyBackend
            reopen = reopenPending
            reopenPending = false
        }
        if (reopen) close()

        // Equalizer bands need long blocks, which delay the sound; the fader alone gets a stage
        // with short ones.
        val equalize = active && requestedEq != null
        var fx = effect
        var fresh = false
        if (fx == null) {
            if (!active) {
                settle()
                return
            }
            fx = try {
                GainEffects.open(only, equalize, 0f)
            } catch (t: Throwable) {
                failed(t)
                return
            }
            effect = fx
            appliedDb = 0f
            // A new stage starts flat.
            appliedEq = FloatArray(fx.eqCentersHz.size)
            if (equalize && !fx.equalizes) eqRefused = true
            fresh = true
            Log.i(TAG, "gain stage attached: ${fx.name}, floor ${fx.floorDb} dB, ${appliedEq.size} EQ bands")
        } else if (needsSwap(fx, active, equalize) && (equalize || snap || appliedEq.all { it == 0f })) {
            // Switched on, the equalizer's stage takes over first and the curve glides in on it.
            // Switched off, the curve glides out first and the short-block stage takes over once
            // the sound is flat again.
            fx = swap(fx, equalize) ?: fx
        }

        val goal = when {
            !active -> 0f
            requestedDb <= AUDIBLE_FLOOR_DB -> fx.floorDb
            else -> max(requestedDb, fx.floorDb)
        }
        val next = if (snap) goal else glide(appliedDb, goal, if (active) MAX_STEP_DB else RELEASE_STEP_DB)

        val eqGoal = if (active && requestedEq != null && appliedEq.isNotEmpty()) {
            Eq.targets(requestedEq, fx.eqCentersHz)
        } else {
            FloatArray(appliedEq.size)
        }
        val eqNext = FloatArray(eqGoal.size) { b ->
            if (snap) eqGoal[b] else step(appliedEq[b], eqGoal[b], EQ_STEP_DB)
        }

        try {
            if (fresh || next != appliedDb) fx.setGainDb(next)
            for (b in eqNext.indices) {
                if (eqNext[b] != appliedEq[b]) fx.setEqBand(b, eqNext[b])
            }
            // A new stage is given its level and curve before it is switched on, so it never
            // passes a single buffer at the wrong volume.
            if (fresh) fx.setEnabled(true)
        } catch (t: Throwable) {
            close()
            failed(t)
            return
        }
        appliedDb = next
        appliedEq = eqNext
        retryMs = RETRY_MIN_MS
        if (fresh) publish()

        if (next != goal || !eqNext.contentEquals(eqGoal) || needsSwap(fx, active, equalize)) {
            handler.postDelayed(tickAgain, TICK_MS)
            return
        }
        if (!active) close()
        settle()
    }

    /** Whether [fx] is the wrong kind of DynamicsProcessing stage for the equalizer's state. */
    private fun needsSwap(fx: GainEffect, active: Boolean, equalize: Boolean) =
        active && fx.backend == Backend.DYNAMICS && fx.equalizes != equalize &&
            !swapRefused && !(equalize && eqRefused)

    /**
     * Puts a DynamicsProcessing stage with or without equalizer bands in [old]'s place, at the
     * level [old] is at, and returns it; null if it could not be opened, leaving [old] in use.
     *
     * At the same priority the new stage takes the output's effect over from the old one, which
     * passes the sound at full level until the new stage's gain has arrived (see [OutputMute]).
     * So the old stage is turned all the way down first, the output is silenced while the new one
     * takes over, and then the new one is turned up: a short silence, fading out and in over one
     * of the stages' blocks. This runs on the engine's own thread, so nothing else waits for it.
     */
    private fun swap(old: GainEffect, equalize: Boolean): GainEffect? {
        try {
            old.setGainDb(GainEffects.MUTE_DB)
        } catch (t: Throwable) {
            Log.w(TAG, "could not turn the gain stage down: $t")
        }
        SystemClock.sleep(FADE_OUT_MS)
        val mute = OutputMute.open()
        if (mute != null) SystemClock.sleep(MUTE_START_MS)

        val next = try {
            replace(old, equalize)
        } finally {
            mute?.close()
        }
        try {
            (next ?: old).setGainDb(appliedDb)
        } catch (t: Throwable) {
            // The next tick finds out and reattaches.
            Log.w(TAG, "could not turn the gain stage back up: $t")
            appliedDb = GainEffects.MUTE_DB
        }
        if (next == null) return null
        effect = next
        appliedEq = FloatArray(next.eqCentersHz.size)
        Log.i(TAG, "gain stage now ${if (equalize) "with" else "without"} EQ bands")
        publish()
        return next
    }

    /** Opens a silent stage in [old]'s place and lets [old] go, or returns null and keeps it. */
    private fun replace(old: GainEffect, equalize: Boolean): GainEffect? {
        val kind = if (equalize) "with" else "without"
        val next = try {
            GainEffects.openDynamics(equalize, GainEffects.MUTE_DB)
        } catch (t: Throwable) {
            Log.w(TAG, "gain stage $kind EQ unavailable: $t")
            if (equalize) eqRefused = true else swapRefused = true
            return null
        }
        try {
            next.setGainDb(GainEffects.MUTE_DB)
            next.setEnabled(true)
        } catch (t: Throwable) {
            Log.w(TAG, "gain stage $kind EQ failed to start: $t")
            try {
                next.release()
            } catch (_: Throwable) {
            }
            swapRefused = true
            return null
        }
        // Not disabled first: should both share the output's effect, that would switch it off.
        try {
            old.release()
        } catch (_: Throwable) {
        }
        return next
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

    /** One step of at most [maxStep] dB from [current] towards [goal], landing on it exactly. */
    private fun step(current: Float, goal: Float, maxStep: Float): Float {
        val gap = goal - current
        return if (abs(gap) <= maxStep) goal else current + sign(gap) * maxStep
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
        appliedEq = FloatArray(0)
        eqRefused = false
        swapRefused = false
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
            // Whether it can, not whether it does: with the equalizer off the stage has no bands.
            equalizes = fx == null || fx.equalizes || (fx.backend == Backend.DYNAMICS && !eqRefused),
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
        private const val EQ_STEP_DB = 1f          // 100 dB/s for each equalizer band
        private const val ARRIVE_DB = 0.02f
        // Both allow for one of the output's buffers, 40 ms to Bluetooth on the test phone, and the
        // first also for the sound still in the stage's block.
        private const val FADE_OUT_MS = 60L
        private const val MUTE_START_MS = 60L
        private const val WATCHDOG_MS = 3_000L
        private const val RETRY_MIN_MS = 500L
        private const val RETRY_MAX_MS = 30_000L
    }
}
