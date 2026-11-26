package app.tvcal.android.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import app.tvcal.kit.CameraProfile
import app.tvcal.kit.CameraSettings
import app.tvcal.kit.MeasureError
import app.tvcal.kit.Meter
import app.tvcal.kit.MeterClock
import app.tvcal.kit.MeterReading
import app.tvcal.kit.Vec3
import app.tvcal.kit.fmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min

// The meter, as the app sees it

class CameraReading(
    val rgb: DoubleArray,        // dark-corrected sensor signal per second of exposure
    val duration: Double,
    val uneven: Double,
    val peak: Double,            // brightest channel as a share of full scale
    val settings: CameraSettings,
    /** When the light was captured (seconds, the meter clock). */
    val capturedAt: Double,
)

/** Sensor baseline (black) measured with the lens covered at a short and a long shutter time. */
@Serializable
data class DarkLevel(val short: List<Double>, val long: List<Double>) {
    /** Baseline for any shutter time (straight line through the two measurements). */
    fun at(t: Double): DoubleArray {
        val f = (t - tShort) / (tLong - tShort)
        return DoubleArray(3) { short[it] + (long[it] - short[it]) * f }
    }

    companion object {
        const val tShort = 1.0 / 30
        const val tLong = 0.25
    }
}

private class Shot(val stats: RawStats?, val used: Double, val iso: Int, val at: Double)

/** All state here is read and written on the main thread (Compose observes it). */
class CameraMeter(private val context: Context) {
    val engine = CameraEngine(context.applicationContext)
    var running by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf("The camera is off.")
        private set
    var dark by mutableStateOf<DarkLevel?>(null)
        private set
    var lastReading by mutableStateOf<CameraReading?>(null)
        private set
    val logLines = mutableStateListOf<String>()

    /** The app has no camera permission yet: the screen showing the camera asks for it. */
    var needsPermission by mutableStateOf(false)
        private set
    private var duration = 1.0 / 250

    /** Extra listener for log lines (Lab mode forwards them to the Mac). */
    var onLog: ((String) -> Unit)? = null

    /** Only one measurement uses the camera at a time; others wait their turn. */
    private val inUse = Mutex()
    private val prefs = context.applicationContext.getSharedPreferences("tvcal", Context.MODE_PRIVATE)
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val stampFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    init {
        engine.logger = { line -> mainHandler.post { log(line) } }
        engine.onLost = { why ->
            mainHandler.post {
                running = false
                message = "The camera stopped and couldn't be started again ($why). Start it again in Camera setup."
            }
        }
        prefs.getString("darkLevel", null)?.let { text ->
            runCatching { Json.decodeFromString(DarkLevel.serializer(), text) }.getOrNull()?.let { d ->
                if (d.short.size == 3 && d.long.size == 3) {
                    dark = d
                    engine.setFloor(d.short.max())
                }
            }
        }
    }

    fun log(line: String) {
        android.util.Log.i("TVCal", line)
        logLines.add("${stampFormat.format(Date())}  $line")
        if (logLines.size > 200) logLines.removeRange(0, logLines.size - 200)
        onLog?.invoke("camera: $line")
    }

    val ready: Boolean get() = running && dark != null
    val settings: CameraSettings get() = engine.settings
    val hasPermission: Boolean
        get() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    /**
     * Starts the camera. `aperture`: the f-number to lock (variable-aperture phones); null leaves the
     * aperture as the camera sets it.
     */
    suspend fun start(aperture: Double? = null) {
        if (running) return
        if (!hasPermission) {
            needsPermission = true
            message = "TV Calibrator needs the camera to measure the TV. Allow it when asked, or in Settings > Apps > Permissions."
            return
        }
        needsPermission = false
        message = "Starting the camera…"
        engine.wantedAperture = aperture
        val error: String? = suspendCancellableCoroutine { cont ->
            engine.start { err -> mainHandler.post { if (cont.isActive) cont.resume(err) } }
        }
        if (error != null) {
            message = error
        } else {
            running = true
            message = if (dark == null) "Cover the lens and measure the darkness once." else "Ready to measure."
        }
    }

    fun stop() {
        engine.stop()
        running = false
        message = "The camera is off."
    }

    private suspend fun shot(seconds: Double, dark: Boolean = false): Shot = suspendCancellableCoroutine { cont ->
        engine.capture(seconds, learnsWhite = !dark) { stats, used, iso, at ->
            mainHandler.post { if (cont.isActive) cont.resume(Shot(stats, used, iso, at)) }
        }
    }

    /**
     * With the lens covered: the sensor's baseline at a short and a long shutter time, subtracted from
     * every reading. Kept between launches; measure again after a system update.
     */
    suspend fun measureDark() = inUse.withLock {
        busy = true
        try {
            message = "Measuring with the lens covered…"
            // Three shutter times: the shortest the camera has, 1/30 s and 1/4 s. In real darkness all three read
            // the same (the sensor's own baseline, whatever its level on this phone). Any light makes the longer
            // ones read higher: a little leaking in (through a fingertip, say) shows between 1/30 s and 1/4 s;
            // a lot (the lens not covered) can fill the sensor at both, and shows against the shortest.
            val c = shot(engine.minDuration, dark = true)
            val a = shot(DarkLevel.tShort, dark = true)
            val b = shot(DarkLevel.tLong, dark = true)
            val cs = c.stats
            val asx = a.stats
            val bs = b.stats
            if (asx == null || bs == null || cs == null) {
                message = "Couldn't take a photo. Try again."
                return@withLock
            }
            val k = engine.scale
            val leak = (0 until 3).maxOf { bs.mean[it] - asx.mean[it] }
            val flood = (0 until 3).maxOf { asx.mean[it] - cs.mean[it] }
            if (leak > 120 * k || flood > 120 * k) {
                log("Dark rejected: brightest colour reads ${fmt(cs.mean.max(), 0)} at 1/${fmt(1 / c.used, 0)} s, " +
                    "${fmt(asx.mean.max(), 0)} at 1/${fmt(1 / a.used, 0)} s, ${fmt(bs.mean.max(), 0)} at 1/${fmt(1 / b.used, 0)} s " +
                    "(white level ${fmt(engine.whiteLevel, 0)})")
                message = if (max(leak, flood) > 2000 * k)
                    "Still seeing light. Lay the phone screen-up on a table, so the camera on the back is pressed flat against it, and try again."
                else "Some light is still getting in. A fingertip isn't enough: lay the phone screen-up on a table, so the camera on the back is pressed flat against it, and try again."
                return@withLock
            }
            val d = DarkLevel(asx.mean.toList(), bs.mean.toList())
            dark = d
            engine.setFloor(d.short.max())
            prefs.edit().putString("darkLevel", Json.encodeToString(DarkLevel.serializer(), d)).apply()
            log("Dark at 1/${fmt(1 / a.used, 0)} s: ${fmt(asx.mean[0], 1)} ${fmt(asx.mean[1], 1)} ${fmt(asx.mean[2], 1)}; " +
                "at 1/${fmt(1 / b.used, 0)} s: ${fmt(bs.mean[0], 1)} ${fmt(bs.mean[1], 1)} ${fmt(bs.mean[2], 1)} " +
                "(the phone reports a black level of ${fmt(engine.info?.blackLevel ?: 0.0, 1)})")
            message = "Ready. Point the box at the centre of the TV."
        } finally {
            busy = false
        }
    }

    /** One reading: finds a shutter time that exposes the patch well, then reports the signal. */
    suspend fun measure(): Pair<CameraReading?, String?> = inUse.withLock {
        val dark = dark
        if (!ready || dark == null) return@withLock null to "The camera isn't ready."
        busy = true
        try {
            var seconds = duration
            repeat(7) {
                val s = shot(seconds)
                val stats = s.stats
                if (stats == null) {
                    log("Measurement failed: no usable photo")
                    return@withLock null to "The phone couldn't take a photo."
                }
                val used = s.used
                val base = dark.at(used)
                val net = DoubleArray(3) { max(stats.mean[it] - base[it], 0.0) }
                val peak = net.max() / max(engine.whiteLevel - base.max(), 1000 * engine.scale)
                if (stats.clipped || peak > 0.75) {
                    if (used <= engine.minDuration * 1.01) {
                        return@withLock null to "Too bright for the camera. Move the phone a little further from the TV."
                    }
                    seconds = used / 4
                    return@repeat
                }
                if (peak < 0.15 && used < engine.maxDuration * 0.99) {
                    seconds = min(used * min(0.4 / max(peak, 0.002), 16.0), engine.maxDuration)
                    return@repeat
                }
                duration = used
                // The profile assumes the lowest ISO. A phone that used another one anyway is scaled back to it.
                val gain = if (s.iso > 0 && engine.iso > 0) engine.iso.toDouble() / s.iso else 1.0
                val reading = CameraReading(DoubleArray(3) { net[it] / used * gain }, used, stats.uneven, peak,
                    engine.settings, s.at)
                lastReading = reading
                return@withLock reading to null
            }
            null to "Couldn't find a good exposure for this patch."
        } finally {
            busy = false
        }
    }
}

/**
 * The camera as a Meter for the engine: each reading is the RAW camera signal turned into XYZ with
 * this phone's profile.
 */
class CameraXYZMeter(
    val camera: CameraMeter,
    val profile: CameraProfile,
    /**
     * Refuse to measure if the camera's locked settings differ from the profile's. Off for the approximate
     * profile, which is worked out from the sensor's own data and has no training settings to match.
     */
    val checkSettings: Boolean = true,
    /** The kind of screen being measured (a key in the profile's `panels`); null uses the general conversion. */
    val panel: String? = null,
) : Meter {
    /** The light in a reading is captured a little before the reading comes back (RAW processing). */
    override val integration: Double get() = 0.25
    override fun now(): Double = MeterClock.now()
    override suspend fun sleep(seconds: Double) = MeterClock.sleep(seconds)

    /** Readings in a row that came back empty. */
    private var misses = 0

    override suspend fun read(): MeterReading {
        val t0 = now()
        val (reading, problem) = withContext(Dispatchers.Main.immediate) { camera.measure() }
        val t1 = now()
        if (reading == null) {
            if (problem != null && problem.startsWith("Too bright")) throw MeasureError.Message(problem)
            misses += 1
            if (misses >= 10) {
                // The camera has stopped answering: say so, rather than waiting for flashes it can't see.
                misses = 0
                throw MeasureError.Message("The camera isn't returning readings (" + (problem ?: "no photo") +
                    "). Open Camera setup, check the camera is running and take a test reading, then measure again.")
            }
            // No photo (the camera was interrupted, or isn't ready): report a missed reading, after a short
            // pause so callers that keep trying don't spin.
            MeterClock.sleep(0.3)
            return MeterReading(t0, now(), null)
        }
        val diffs = if (checkSettings) profile.camera.mismatches(reading.settings) else emptyList()
        if (diffs.isNotEmpty()) {
            throw MeasureError.Message("The camera is running with different settings than its profile was trained with (" +
                diffs.joinToString("; ") + "). This can follow a system update: check for a newer profile in Settings.")
        }
        misses = 0
        val rgb = Vec3(reading.rgb[0], reading.rgb[1], reading.rgb[2])
        return MeterReading(t0, t1, profile.xyz(rgb, panel))
    }
}
