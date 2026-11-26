package app.tvcal.android.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import app.tvcal.kit.CameraSettings
import app.tvcal.kit.Mat3
import app.tvcal.kit.fmt
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

// The phone camera as a light meter.
// It takes RAW frames (straight from the sensor: no tone curve, no white balance, no processing),
// averages the red, green and blue photosites in a box in the centre of the frame, and turns them into
// real colour (XYZ) with this phone's profile.
//
// Everything that affects the numbers is locked: lens (back main camera), focus (closest, so the TV's
// pixel grid blurs out), ISO (lowest) and RAW format. Only the shutter time changes, and readings are
// divided by it.
//
// The exact same code runs in Lab mode when a new phone model is trained on the Mac, so a profile
// always matches the camera pipeline that uses it.

// Reading the RAW sensor data

class RawStats(
    val mean: DoubleArray,   // average R, G, B photosite value in the centre box (raw counts)
    val clipped: Boolean,    // photosites at the sensor's ceiling
    val uneven: Double,      // brightness spread across the box's four quarters (0 = even)
    val maxRaw: Double,      // the brightest photosite in the box
    val plateau: Boolean,    // many photosites pile up at that brightest value: the sensor's real ceiling
)

object RawAnalysis {
    /** The iPhone's 14-bit scale, which the upstream thresholds were tuned on. Android sensors report their own. */
    const val referenceScale = 16383.0

    /** 2x2 cell colours, indexed (y % 2) * 2 + (x % 2): 0 red, 1 green, 2 blue. */
    fun cell(cfa: Int): IntArray? = when (cfa) {
        CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB -> intArrayOf(0, 1, 1, 2)
        CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG -> intArrayOf(1, 0, 2, 1)
        CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG -> intArrayOf(1, 2, 0, 1)
        CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR -> intArrayOf(2, 1, 1, 0)
        else -> null
    }

    fun cfaName(cfa: Int): String = when (cfa) {
        CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB -> "RGGB"
        CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG -> "GRBG"
        CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG -> "GBRG"
        CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR -> "BGGR"
        else -> "CFA$cfa"
    }

    /**
     * `white`: the level at which this sensor's photosites saturate (what the camera reports, or learned).
     * `fullScale`: the sensor's reported white level; the thresholds tuned on 14-bit data are scaled by it.
     * Clipping is also caught when many photosites sit at the same top value, whatever the sensor's ceiling.
     * `floor`: the level a covered lens reads (0 if not known yet). With the lens covered, or on a black
     * patch, every photosite sits at that same low level, which must not be taken for a ceiling.
     */
    fun measure(image: Image, cfa: Int, white: Double, fullScale: Double, floor: Double = 0.0): RawStats? {
        val cell = cell(cfa) ?: return null
        if (image.format != ImageFormat.RAW_SENSOR) return null
        val plane = image.planes.firstOrNull() ?: return null
        val shorts = plane.buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
        val width = image.width
        val height = image.height
        val rowShorts = plane.rowStride / 2
        val k = fullScale / referenceScale

        // Centre box: 10% of the width and height, aligned to whole 2x2 cells.
        val boxW = (width / 10) and 1.inv()
        val boxH = (height / 10) and 1.inv()
        val x0 = (width / 2 - boxW / 2) and 1.inv()
        val y0 = (height / 2 - boxH / 2) and 1.inv()

        val sum = DoubleArray(3)
        val count = DoubleArray(3)
        val quarter = DoubleArray(4)
        val quarterN = DoubleArray(4)
        var clipped = false
        val clipLevel = (min(max(white, 1000 * k), fullScale) * 0.98).toInt()
        var maxRaw = 0
        val histogram = IntArray(65536)
        val row = ShortArray(boxW)

        for (y in y0 until y0 + boxH) {
            shorts.position(y * rowShorts + x0)
            shorts.get(row, 0, boxW)
            val qy = if (y < y0 + boxH / 2) 0 else 2
            val parity = (y and 1) * 2
            for (i in 0 until boxW) {
                val x = x0 + i
                val raw = row[i].toInt() and 0xFFFF
                if (raw >= clipLevel) clipped = true
                if (raw > maxRaw) maxRaw = raw
                histogram[raw] += 1
                val v = raw.toDouble()
                val c = cell[parity + (x and 1)]
                sum[c] += v
                count[c] += 1.0
                val q = qy + (if (x < x0 + boxW / 2) 0 else 1)
                quarter[q] += v
                quarterN[q] += 1.0
            }
        }
        val mean = DoubleArray(3) { if (count[it] > 0) sum[it] / count[it] else 0.0 }
        val qMeans = DoubleArray(4) { if (quarterN[it] > 0) quarter[it] / quarterN[it] else 0.0 }
        val qAvg = qMeans.sum() / 4
        val uneven = if (qAvg > 0) (qMeans.max() - qMeans.min()) / qAvg else 0.0
        // A real patch's brightest photosites are a thin tail of the noise; at the sensor's ceiling they
        // pile up. More than 1% of the box within a hair of the top value means it's clipped.
        val top = maxRaw
        val band = max(2, top * 3 / 1000)
        var nearTop = 0
        for (i in max(0, top - band)..top) nearTop += histogram[i]
        val total = boxW * boxH
        val plateau = top > max(2000 * k, floor * 2) && total > 0 && nearTop.toDouble() / total > 0.01
        if (plateau) clipped = true
        return RawStats(mean, clipped, uneven, maxRaw.toDouble(), plateau)
    }
}

/** What the phone says about its main back camera's sensor, before the camera is even opened. */
class SensorInfo(
    val cameraId: String,
    val rawSize: Size,
    val cfa: Int,
    val whiteLevel: Double,
    /** The sensor's baseline as the phone reports it (average over the 2x2 cell); the measured darkness is what's used. */
    val blackLevel: Double,
    val minIso: Int,
    val minExposure: Double,
    val maxExposure: Double,
    /** Closest focus, dioptres (0: fixed focus). */
    val minFocusDistance: Float,
    val apertures: FloatArray,
    /** XYZ -> this camera's raw RGB under each reference illuminant (calibration x colour matrix), when reported. */
    val xyzToCamera1: Mat3?,
    val xyzToCamera2: Mat3?,
    val illuminant1: Int?,
    val illuminant2: Int?,
    /** A modest 4:3 size for the live picture. */
    val previewSize: Size,
) {
    val formatDescription: String get() = "${rawSize.width}x${rawSize.height} ${RawAnalysis.cfaName(cfa)}"
    val lensDescription: String get() = "Back camera $cameraId"
    val aperture: Double get() = (apertures.firstOrNull() ?: 0f).toDouble()

    companion object {
        private fun mat(t: ColorSpaceTransform?): Mat3? {
            t ?: return null
            return List(3) { r -> List(3) { c -> t.getElement(c, r).toDouble() } }
        }

        private fun mul(a: Mat3, b: Mat3): Mat3 =
            List(3) { r -> List(3) { c -> a[r][0] * b[0][c] + a[r][1] * b[1][c] + a[r][2] * b[2][c] } }

        /** The back camera that can take RAW frames with manual exposure, or why there isn't one. */
        fun find(context: Context): Pair<SensorInfo?, String?> {
            val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
                ?: return null to "This phone has no camera service."
            var sawBack = false
            try {
                for (id in manager.cameraIdList) {
                    val ch = manager.getCameraCharacteristics(id)
                    if (ch.get(CameraCharacteristics.LENS_FACING) != CameraMetadata.LENS_FACING_BACK) continue
                    sawBack = true
                    val caps = ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: continue
                    if (CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW !in caps) continue
                    if (CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR !in caps) continue
                    val cfa = ch.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT) ?: continue
                    if (RawAnalysis.cell(cfa) == null) continue
                    val sizes = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                        ?.getOutputSizes(ImageFormat.RAW_SENSOR) ?: continue
                    val raw = sizes.maxByOrNull { it.width.toLong() * it.height } ?: continue
                    val previews = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                        ?.getOutputSizes(android.graphics.SurfaceTexture::class.java) ?: emptyArray()
                    val preview = previews.filter { it.width <= 1440 && it.width * 3 == it.height * 4 }.maxByOrNull { it.width }
                        ?: previews.filter { it.width <= 1920 }.maxByOrNull { it.width } ?: Size(1280, 960)
                    val white = ch.get(CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL) ?: continue
                    val black = ch.get(CameraCharacteristics.SENSOR_BLACK_LEVEL_PATTERN)
                    val blackAvg = if (black != null) (0 until 4).sumOf { black.getOffsetForIndex(it % 2, it / 2) } / 4.0 else 0.0
                    val isoRange = ch.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE) ?: continue
                    val expRange = ch.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE) ?: continue
                    val cm1 = mat(ch.get(CameraCharacteristics.SENSOR_COLOR_TRANSFORM1))
                    val cm2 = mat(ch.get(CameraCharacteristics.SENSOR_COLOR_TRANSFORM2))
                    val cc1 = mat(ch.get(CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM1))
                    val cc2 = mat(ch.get(CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM2))
                    val info = SensorInfo(
                        cameraId = id, rawSize = raw, cfa = cfa, whiteLevel = white.toDouble(), blackLevel = blackAvg,
                        minIso = isoRange.lower,
                        minExposure = max(expRange.lower / 1e9, 1.0 / 8000),
                        maxExposure = min(expRange.upper / 1e9, 0.25),
                        minFocusDistance = ch.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f,
                        apertures = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES) ?: FloatArray(0),
                        xyzToCamera1 = cm1?.let { m -> cc1?.let { mul(it, m) } ?: m },
                        xyzToCamera2 = cm2?.let { m -> cc2?.let { mul(it, m) } ?: m },
                        illuminant1 = ch.get(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT1),
                        illuminant2 = ch.get(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT2)?.toInt(),
                        previewSize = preview,
                    )
                    return info to null
                }
            } catch (e: CameraAccessException) {
                return null to "Couldn't look at the cameras: ${e.message}"
            } catch (e: RuntimeException) {
                return null to "Couldn't look at the cameras: ${e.message}"
            }
            return null to if (sawBack) "This phone's camera can't take RAW photos with manual exposure, which the camera meter needs."
            else "This phone has no back camera."
        }
    }
}

// Camera control (runs on its own thread)

class CameraEngine(private val context: Context) {
    private val thread = HandlerThread("tvcal.camera").apply { start() }
    private val handler = Handler(thread.looper)
    private val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager

    // Everything below is only touched on the camera thread, apart from the @Volatile values.
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    /** Viewfinder surfaces on screen, oldest first. The newest valid one gets the picture. */
    private val previews = ArrayList<Surface>()
    private var previewRefused = false
    private val previewSurface: Surface? get() = if (previewRefused) null else previews.lastOrNull { it.isValid }
    private var sessionSurfaces: List<Surface> = emptyList()
    private var opening = false
    private var reconfiguring = false
    private val afterSync = ArrayList<() -> Unit>()
    private var wanted = false
    private var restarts = 0
    private var lastRestart = 0L

    @Volatile var info: SensorInfo? = null
        private set

    /** The size of the RAW frames actually delivered (known after the first one). */
    @Volatile var capturedSize: String = ""
        private set

    /**
     * The raw level at which this camera's photosites saturate: what the phone reports, or lower when a
     * clipped frame showed the real ceiling.
     */
    @Volatile var whiteLevel: Double = RawAnalysis.referenceScale
        private set

    /** The raw level a covered lens reads (the sensor's own baseline), once the darkness has been measured. */
    @Volatile var floorLevel: Double = 0.0
        private set

    /** The locked f-number on a variable-aperture lens; null when the lens has a fixed aperture. */
    @Volatile var lockedAperture: Double? = null
        private set

    /** The aperture to lock to (from the profile, so a reading matches its training). Set before start(). */
    @Volatile var wantedAperture: Double? = null
    @Volatile var logger: ((String) -> Unit)? = null

    val iso: Int get() = info?.minIso ?: 0
    val minDuration: Double get() = info?.minExposure ?: (1.0 / 8000)
    val maxDuration: Double get() = info?.maxExposure ?: 0.25
    val fullScale: Double get() = info?.whiteLevel ?: RawAnalysis.referenceScale

    /** Upstream's thresholds were tuned on 14-bit data; this scales them to this sensor. */
    val scale: Double get() = fullScale / RawAnalysis.referenceScale

    val settings: CameraSettings
        get() = CameraSettings(iso = iso.toDouble(), format = info?.formatDescription, lens = info?.lensDescription,
            aperture = lockedAperture)

    private fun log(line: String) {
        logger?.invoke(line)
    }

    // the capture being waited for
    private class Pending(val learnsWhite: Boolean, val done: (RawStats?, Double, Int, Double) -> Unit) {
        var answered = false
        var timestamp: Long? = null
        var exposure = 0.0
        var isoUsed = 0
        var started = 0.0
    }

    private var pending: Pending? = null
    private val statsByTime = HashMap<Long, RawStats?>()

    /** Called (on the camera thread) when the camera stopped and couldn't be started again. */
    @Volatile var onLost: ((String) -> Unit)? = null

    /** Sets up the back main camera for RAW capture with focus, ISO and aperture locked. */
    fun start(done: (String?) -> Unit) {
        handler.post {
            wanted = true
            open(done)
        }
    }

    @SuppressLint("MissingPermission")
    private fun open(done: (String?) -> Unit) {
        if (device != null && session != null) {
            done(null)
            return
        }
        if (opening || reconfiguring) {
            done("The camera is still starting.")
            return
        }
        if (device != null) closeNow()          // open but without a session: start over
        log("Setting up the back main camera")
        val (found, problem) = SensorInfo.find(context)
        if (found == null) {
            done(problem ?: "Couldn't set up the camera.")
            return
        }
        info = found
        whiteLevel = found.whiteLevel
        if (floorLevel > 0 && whiteLevel < floorLevel * 3) floorLevel = 0.0
        val ap = wantedAperture
        lockedAperture = if (ap != null && found.apertures.size > 1) {
            found.apertures.minByOrNull { kotlin.math.abs(it - ap) }?.toDouble()
        } else null
        opening = true
        try {
            manager.openCamera(found.cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (!wanted) {              // stopped while it was opening
                        runCatching { camera.close() }
                        opening = false
                        done("The camera was stopped.")
                        return
                    }
                    device = camera
                    reader = ImageReader.newInstance(found.rawSize.width, found.rawSize.height, ImageFormat.RAW_SENSOR, 2)
                        .also { it.setOnImageAvailableListener({ r -> onImage(r) }, handler) }
                    log("RAW ${found.formatDescription}, ISO ${found.minIso}, white level ${found.whiteLevel.toInt()}, " +
                        (lockedAperture?.let { "aperture locked at f/${fmt(it, 2)}" } ?: "fixed aperture f/${fmt(found.aperture, 2)}"))
                    openSession { err ->
                        opening = false
                        if (err != null) closeNow()
                        done(err)
                        if (err == null) syncSession()      // the viewfinder may have come or gone meanwhile
                    }
                }

                override fun onDisconnected(camera: CameraDevice) = lost(camera, "The camera was taken by something else.", done)

                override fun onError(camera: CameraDevice, error: Int) = lost(camera, "The camera stopped (error $error).", done)
            }, handler)
        } catch (e: Exception) {
            opening = false
            log("Setup failed: ${e.message}")
            done("Couldn't set up the camera: ${e.message}")
        }
    }

    /** The camera went away (another app took it, or it failed). If it was running, start it again. */
    private fun lost(camera: CameraDevice, why: String, done: (String?) -> Unit) {
        log(why)
        val wasOpening = opening
        val current = device === camera || device == null
        runCatching { camera.close() }
        if (!current) return                    // an old camera object: the new one is unaffected
        closeNow()
        if (wasOpening) {
            opening = false
            done(why)
            return
        }
        restart(why)
    }

    private fun restart(why: String) {
        if (!wanted) return
        val now = System.nanoTime()
        if (now - lastRestart > 60_000_000_000L) restarts = 0
        lastRestart = now
        if (restarts >= 3) {
            wanted = false
            onLost?.invoke(why)
            return
        }
        restarts += 1
        log("Starting the camera again.")
        handler.postDelayed({
            if (wanted && device == null && !opening) {
                open { err ->
                    if (err != null) {
                        log(err)
                        wanted = false
                        onLost?.invoke(err)
                    }
                }
            }
        }, 700)
    }

    @Suppress("DEPRECATION")
    private fun openSession(done: (String?) -> Unit) {
        val dev = device
        val rd = reader
        if (dev == null || rd == null) {
            done("Couldn't set up the camera.")
            return
        }
        val surfaces = listOfNotNull(rd.surface, previewSurface)
        try {
            dev.createCaptureSession(surfaces, object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    if (device !== dev) {       // closed while the session was being set up
                        runCatching { s.close() }
                        done("The camera was closed.")
                        return
                    }
                    session = s
                    sessionSurfaces = surfaces
                    startPreview()
                    done(null)
                }

                override fun onConfigureFailed(s: CameraCaptureSession) {
                    if (device !== dev) {
                        done("The camera was closed.")
                    } else if (surfaces.size > 1) {
                        // Some phones can't run a preview next to full-size RAW: measure without the picture.
                        log("Couldn't run the preview next to RAW capture; carrying on without the picture.")
                        previewRefused = true
                        openSession(done)
                    } else {
                        done("Couldn't set up the camera for RAW photos.")
                    }
                }
            }, handler)
        } catch (e: Exception) {
            done("Couldn't set up the camera: ${e.message}")
        }
    }

    private fun lockFocus(b: CaptureRequest.Builder) {
        val near = info?.minFocusDistance ?: 0f
        if (near > 0f) {
            // Closest focus: at TV distance this softens the picture so the pixel grid averages out.
            b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
            b.set(CaptureRequest.LENS_FOCUS_DISTANCE, near)
        }
    }

    private fun startPreview() {
        val dev = device ?: return
        val s = session ?: return
        val surface = sessionSurfaces.getOrNull(1) ?: return
        if (!surface.isValid) return
        try {
            val b = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            b.addTarget(surface)
            lockFocus(b)
            s.setRepeatingRequest(b.build(), null, handler)
        } catch (e: Exception) {
            log("Preview failed: ${e.message}")
        }
    }

    /** A viewfinder came on screen: draw the live picture on its surface (the newest one wins). */
    fun addPreview(surface: Surface) {
        handler.post {
            previews.remove(surface)
            previews.add(surface)
            previewRefused = false
            syncSession()
        }
    }

    /**
     * A viewfinder left the screen. `then` runs (on the camera thread) once no camera session uses the
     * surface any more: only then is it safe to release it. Releasing a surface a running session still
     * draws on makes many phones' cameras fail outright.
     */
    fun removePreview(surface: Surface, then: () -> Unit) {
        handler.post {
            previews.remove(surface)
            afterSync.add(then)
            syncSession()
        }
    }

    /** Makes the session match the wanted preview. A session's surfaces are fixed, so a change means a new session. */
    private fun syncSession() {
        if (opening || reconfiguring) return        // runs again when that finishes
        val want = previewSurface
        val has = sessionSurfaces.getOrNull(1)
        if (device == null || (session != null && has === want)) {
            flushAfterSync()
            return
        }
        reconfiguring = true
        failPending()
        runCatching { session?.close() }
        session = null
        openSession { err ->
            reconfiguring = false
            if (err == null) {
                syncSession()
            } else {
                log(err)
                if (device != null) {
                    closeNow()
                    restart(err)
                } else {
                    flushAfterSync()
                }
            }
        }
    }

    private fun flushAfterSync() {
        if (afterSync.isEmpty()) return
        val run = afterSync.toList()
        afterSync.clear()
        run.forEach { runCatching { it() } }
    }

    private fun closeNow() {
        failPending()
        runCatching { session?.close() }
        session = null
        runCatching { device?.close() }
        device = null
        reader?.close()
        reader = null
        sessionSurfaces = emptyList()
        reconfiguring = false
        flushAfterSync()
    }

    fun stop() {
        handler.post {
            wanted = false
            closeNow()
        }
    }

    val isOpen: Boolean get() = device != null

    private fun failPending() {
        val p = pending ?: return
        pending = null
        if (!p.answered) {
            p.answered = true
            p.done(null, 0.0, 0, System.nanoTime() / 1e9)
        }
    }

    /**
     * Takes one RAW frame at the given shutter time (seconds). Reports the stats, the time actually used,
     * the ISO actually used and when the exposure happened (seconds, System.nanoTime clock). `done` is
     * called exactly once, even if the camera never answers: a missing frame comes back as null stats.
     * `learnsWhite`: false for frames of the darkness, which must never teach the sensor's ceiling.
     */
    fun capture(duration: Double, learnsWhite: Boolean = true, done: (RawStats?, Double, Int, Double) -> Unit) {
        handler.post { capture(duration, learnsWhite, done, 0) }
    }

    private fun capture(duration: Double, learnsWhite: Boolean, done: (RawStats?, Double, Int, Double) -> Unit, attempt: Int) {
        run {
            val dev = device
            val s = session
            val rd = reader
            val inf = info
            val d = min(max(duration, minDuration), maxDuration)
            if (s == null && wanted && attempt < 40) {
                // The session is being rebuilt (the viewfinder came or went) or the camera is restarting:
                // wait for it, up to four seconds, instead of losing the reading.
                handler.postDelayed({ capture(duration, learnsWhite, done, attempt + 1) }, 100)
                return
            }
            if (dev == null || s == null || rd == null || inf == null || pending != null) {
                done(null, d, 0, System.nanoTime() / 1e9)
                return
            }
            val p = Pending(learnsWhite, done)
            p.exposure = d
            pending = p
            statsByTime.clear()
            handler.postDelayed({
                if (!p.answered) {
                    p.answered = true
                    if (pending === p) pending = null
                    log("The camera didn't answer in time")
                    done(null, d, 0, System.nanoTime() / 1e9)
                }
            }, ((d + 8) * 1000).toLong())
            try {
                val b = dev.createCaptureRequest(CameraDevice.TEMPLATE_MANUAL)
                b.addTarget(rd.surface)
                b.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
                b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
                b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO)   // RAW ignores it
                b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, (d * 1e9).toLong())
                b.set(CaptureRequest.SENSOR_SENSITIVITY, inf.minIso)                             // lowest noise
                b.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_OFF)
                lockedAperture?.let { b.set(CaptureRequest.LENS_APERTURE, it.toFloat()) }
                lockFocus(b)
                s.capture(b.build(), object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureStarted(session: CameraCaptureSession, request: CaptureRequest, timestamp: Long,
                                                  frameNumber: Long) {
                        p.started = System.nanoTime() / 1e9
                    }

                    override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest,
                                                    result: TotalCaptureResult) {
                        p.timestamp = result.get(CaptureResult.SENSOR_TIMESTAMP)
                        result.get(CaptureResult.SENSOR_EXPOSURE_TIME)?.let { p.exposure = it / 1e9 }
                        p.isoUsed = result.get(CaptureResult.SENSOR_SENSITIVITY) ?: inf.minIso
                        finishIfComplete(p)
                    }

                    override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest,
                                                 failure: CaptureFailure) {
                        if (p.answered) return
                        p.answered = true
                        if (pending === p) pending = null
                        log("The camera finished without a photo (reason ${failure.reason})")
                        done(null, d, 0, System.nanoTime() / 1e9)
                    }
                }, handler)
            } catch (e: Exception) {
                p.answered = true
                pending = null
                log("Couldn't take a photo: ${e.message}")
                done(null, d, 0, System.nanoTime() / 1e9)
            }
        }
    }

    private fun onImage(r: ImageReader) {
        val image = try {
            r.acquireNextImage()
        } catch (e: Exception) {
            null
        } ?: return
        val inf = info
        val stats: RawStats?
        val ts = image.timestamp
        try {
            // Read the numbers here, while the frame's buffer is valid.
            stats = if (inf != null) RawAnalysis.measure(image, inf.cfa, whiteLevel, inf.whiteLevel, floorLevel) else null
            val size = "${image.width}x${image.height}"
            if (size != capturedSize) {
                capturedSize = size
                log("RAW photos are $size (only the centre 10% is read)")
            }
        } finally {
            image.close()
        }
        if (stats == null) log("RAW photo arrived but couldn't be read")
        statsByTime[ts] = stats
        pending?.let { finishIfComplete(it) }
    }

    private fun finishIfComplete(p: Pending) {
        if (p.answered || pending !== p) return
        val ts = p.timestamp ?: return
        // Only this capture sends frames to the RAW reader, so the frame that arrived is its frame. Its
        // timestamp normally equals the result's; a few phones stamp the two differently.
        val key = if (statsByTime.containsKey(ts)) ts else statsByTime.keys.singleOrNull() ?: return
        val stats = statsByTime[key]
        // A clipped frame shows where the sensor really tops out, if that's lower than we thought.
        if (p.learnsWhite && stats != null && stats.plateau && stats.maxRaw < whiteLevel * 0.98) {
            whiteLevel = stats.maxRaw
            log("Sensor white level ${stats.maxRaw.toInt()} (learned from a clipped photo)")
        }
        p.answered = true
        pending = null
        statsByTime.clear()
        val started = if (p.started > 0) p.started else System.nanoTime() / 1e9 - p.exposure
        p.done(stats, p.exposure, p.isoUsed, started + p.exposure / 2)
    }

    /**
     * Called with the measured darkness. A sensor's ceiling is many times its dark level, so a white level
     * within three times of it can't be right (learned from a dark photo): go back to the reported one and
     * let a clipped photo show the real one.
     */
    fun setFloor(level: Double) {
        floorLevel = level
        val was = whiteLevel
        if (level > 0 && was < level * 3) {
            whiteLevel = fullScale
            log("Sensor white level ${was.toInt()} is too close to the dark level ${level.toInt()}: ignoring it")
        }
    }
}
