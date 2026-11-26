package app.tvcal.android.measure

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.tvcal.android.camera.CameraXYZMeter
import app.tvcal.kit.Guided
import app.tvcal.kit.LiveAnalysis
import app.tvcal.kit.LiveReading
import app.tvcal.kit.MeasureError
import app.tvcal.kit.Measurements
import app.tvcal.kit.Meter
import app.tvcal.kit.MeterClock
import app.tvcal.kit.MeterReading
import app.tvcal.kit.Patch
import app.tvcal.kit.PatchKind
import app.tvcal.kit.PatternSequence
import app.tvcal.kit.Sweep
import app.tvcal.kit.SweepEvent
import app.tvcal.kit.Vec3
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope

// Everything here lives on the main thread; Compose observes the state.

/**
 * Follows a pattern video with the camera: waits for the sync flashes, then measures each patch.
 * Publishes progress for the measuring card.
 */
class SweepRunner {
    sealed class Phase {
        object Idle : Phase()
        object Waiting : Phase()
        object Measuring : Phase()
        object Done : Phase()
        object Cancelled : Phase()
        data class Failed(val why: String) : Phase()
    }

    data class PatchProgress(val id: String, val name: String, val kind: PatchKind, val Y: Double? = null, val done: Boolean = false)

    var phase by mutableStateOf<Phase>(Phase.Idle)
        private set
    val patches = mutableStateListOf<PatchProgress>()
    var index by mutableStateOf(-1)
        private set

    /** Recent brightness readings, for the little live graph. */
    val recent = mutableStateListOf<Double>()
    var latestY by mutableStateOf<Double?>(null)
        private set

    /** What the meter last saw, for the "what the camera sees" line while waiting. */
    var latest by mutableStateOf<Vec3?>(null)
        private set

    /** Readings so far in this run, and how many in a row came back empty. */
    var readings by mutableStateOf(0)
        private set
    var misses by mutableStateOf(0)
        private set

    /** This run measures with the phone's camera (not the demo's simulated meter). */
    var usesCamera by mutableStateOf(false)
        private set
    private var task: Deferred<Measurements?>? = null

    /** Passes readings through, keeping the latest for the screen. */
    private inner class Watched(val inner: Meter) : Meter {
        override val integration: Double get() = inner.integration
        override fun now(): Double = inner.now()
        override suspend fun sleep(seconds: Double) = inner.sleep(seconds)
        override suspend fun read(): MeterReading {
            val r = inner.read()
            val xyz = r.xyz
            if (xyz != null) {
                latest = xyz
                readings += 1
                misses = 0
            } else {
                misses += 1
            }
            return r
        }
    }

    val running: Boolean get() = phase == Phase.Waiting || phase == Phase.Measuring

    /** Measures a video. Returns null if cancelled or failed (the phase says why). */
    suspend fun run(meter: Meter, sequence: PatternSequence, checkOrder: Boolean = false): Measurements? {
        cancel()
        phase = Phase.Waiting
        index = -1
        recent.clear()
        latestY = null
        latest = null
        readings = 0
        misses = 0
        val camera = meter as? CameraXYZMeter
        usesCamera = camera != null
        // The sync flashes must read as greys. With the approximate camera profile a grey can read some way
        // off, so give it more room; a trained profile keeps the engine's tight limit.
        val neutralLimit = if (camera != null && !camera.checkSettings) 0.10 else 0.05
        val watched = Watched(meter)
        patches.clear()
        patches.addAll(sequence.patches.map { PatchProgress(it.id, it.name, it.kind) })
        return supervisorScope {
            val work = async(Dispatchers.Main.immediate) {
                try {
                    val meas = Sweep.sweep(watched, sequence, neutralLimit) { handle(it) }
                    if (checkOrder && Sweep.outOfOrder(meas, sequence.hdr)) {
                        phase = Phase.Failed(MeasureError.OutOfOrder.message ?: "")
                        null
                    } else {
                        phase = Phase.Done
                        meas
                    }
                } catch (e: CancellationException) {
                    phase = Phase.Cancelled
                    throw e
                } catch (e: Exception) {
                    phase = Phase.Failed(e.message ?: "Something went wrong while measuring.")
                    null
                }
            }
            task = work
            try {
                work.await()
            } catch (e: CancellationException) {
                phase = Phase.Cancelled
                currentCoroutineContext().ensureActive()   // the caller itself was cancelled: pass it on
                null
            }
        }
    }

    fun cancel() {
        task?.cancel()
        task = null
    }

    fun reset() {
        cancel()
        phase = Phase.Idle
    }

    private fun handle(e: SweepEvent) {
        when (e) {
            SweepEvent.Waiting -> phase = Phase.Waiting
            is SweepEvent.Reading -> {
                latestY = e.y
                e.y?.let { y ->
                    recent.add(y)
                    if (recent.size > 40) recent.removeRange(0, recent.size - 40)
                }
            }
            SweepEvent.Synced -> phase = Phase.Measuring
            is SweepEvent.PatchStart -> index = e.index
            is SweepEvent.PatchDone -> if (e.index < patches.size) {
                patches[e.index] = patches[e.index].copy(done = true, Y = e.xyz?.y)
            }
        }
    }
}

/** Reads one pattern continuously for the live guided steps, and says how far off it is. */
class LiveSession {
    var reading by mutableStateOf<LiveReading?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var patch by mutableStateOf<Patch?>(null)
        private set

    private val readings = ArrayList<Vec3>()
    private var since = 0.0
    private var hdr = false
    private var whiteY: Double? = null
    private var basis: List<Vec3>? = null
    private var meter: Meter? = null
    private var loop: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Starts (or switches to) reading a pattern. */
    fun show(p: Patch, hdr: Boolean, whiteY: Double?, basis: List<Vec3>?, meter: Meter) {
        this.patch = p
        this.hdr = hdr
        this.whiteY = whiteY
        this.basis = basis
        this.meter = meter
        readings.clear()
        reading = null
        error = null
        since = MeterClock.now()
        if (loop == null) loop = scope.launch { run() }
    }

    /** Use after changing a setting, to see its effect sooner. */
    fun restartAverage() {
        readings.clear()
        since = MeterClock.now()
    }

    fun stop() {
        loop?.cancel()
        loop = null
        patch = null
        reading = null
    }

    private suspend fun run() {
        while (currentCoroutineContext().isActive) {
            val p = patch
            val meter = meter
            if (p == null || meter == null) {
                delay(200)
                continue
            }
            val started = MeterClock.now()
            try {
                val r = meter.read()
                error = null
                // ignore readings that began before this pattern was asked for
                val xyz = r.xyz
                if (xyz != null && patch?.id == p.id && started >= since + 0.6) {
                    readings.add(xyz)
                    while (readings.size > 14) readings.removeAt(0)
                    reading = Guided.evaluate(p, readings.toList(), hdr, whiteY, basis)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "The camera couldn't take a reading."
                delay(1000)
            }
        }
    }
}

/** The free-running live meter (no pattern needed). */
class FreeMeter {
    var analysis by mutableStateOf<LiveAnalysis?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var loop: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun start(meter: Meter, hdr: Boolean) {
        stop()
        loop = scope.launch {
            while (isActive) {
                try {
                    val r = meter.read()
                    r.xyz?.let { analysis = LiveAnalysis.of(it, hdr) }
                    error = null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = e.message ?: "The camera couldn't take a reading."
                    delay(1000)
                }
            }
        }
    }

    fun stop() {
        loop?.cancel()
        loop = null
    }
}
