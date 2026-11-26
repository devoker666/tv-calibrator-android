package app.tvcal.android.profiles

import android.hardware.camera2.CameraMetadata
import app.tvcal.android.camera.SensorInfo
import app.tvcal.kit.CameraProfile
import app.tvcal.kit.CameraSettings
import app.tvcal.kit.ColourMath
import app.tvcal.kit.Mat3
import app.tvcal.kit.ProfileStats
import kotlin.math.abs

/**
 * The approximate profile: camera RGB -> XYZ worked out from what the phone itself says about its sensor
 * (the colour matrices every RAW-capable Android camera publishes for DNG files), instead of being
 * trained against a colorimeter.
 *
 * Colour (white balance, hue, saturation) comes from the sensor's D65 colour matrix. Brightness comes from
 * the photographic exposure equation, so absolute cd/m² can be well off; everything the app judges relative
 * to the TV's own white (white balance, gamma, colour errors) doesn't depend on it.
 *
 * A real profile for this phone, trained in Lab mode with the Mac tool and a colorimeter, replaces it.
 */
object GenericProfile {
    const val version = 0

    /** Colour temperature of a DNG reference illuminant, for picking the one nearest D65. */
    private fun kelvin(illuminant: Int?): Double? = when (illuminant) {
        CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D65 -> 6504.0
        CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_DAYLIGHT -> 5500.0
        CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_FINE_WEATHER -> 5500.0
        CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D55 -> 5503.0
        CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D50 -> 5003.0
        CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D75 -> 7504.0
        CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_CLOUDY_WEATHER -> 6500.0
        CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_SHADE -> 7500.0
        CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_FLASH -> 5500.0
        CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_DAYLIGHT_FLUORESCENT -> 6430.0
        CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_DAY_WHITE_FLUORESCENT -> 5000.0
        CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_COOL_WHITE_FLUORESCENT -> 4230.0
        CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_WHITE_FLUORESCENT -> 3450.0
        CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_STANDARD_A -> 2856.0
        CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_TUNGSTEN -> 2850.0
        CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_STANDARD_B -> 4874.0
        CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_STANDARD_C -> 6774.0
        CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_ISO_STUDIO_TUNGSTEN -> 3200.0
        else -> null
    }

    private fun usable(m: Mat3?): Boolean =
        m != null && m.size == 3 && m.all { row -> row.size == 3 && row.all { it.isFinite() } } &&
            m.sumOf { row -> row.sumOf { abs(it) } } > 0

    /** XYZ -> camera RGB for the reference illuminant nearest D65. */
    private fun xyzToCamera(info: SensorInfo): Mat3? {
        val a = info.xyzToCamera1.takeIf { usable(it) }
        val b = info.xyzToCamera2.takeIf { usable(it) }
        if (a == null) return b
        if (b == null) return a
        val ka = kelvin(info.illuminant1) ?: return b
        val kb = kelvin(info.illuminant2) ?: return a
        return if (abs(ka - 6504) <= abs(kb - 6504)) a else b
    }

    /** Null when the phone doesn't publish its sensor's colour matrices (then there is nothing to go on). */
    fun build(info: SensorInfo, model: String, name: String): CameraProfile? {
        val toCamera = xyzToCamera(info) ?: return null
        val toXYZ = ColourMath.inverse(toCamera)
        if (!usable(toXYZ)) return null
        // The colour matrices work on sensor values scaled 0-1 (black to white level), with a D65 white of
        // Y = 1 just filling the fullest channel. The exposure equation ties that to light: a sensor rated
        // ISO S saturates at H = 78 / S lux-seconds, and a lens at f/N passes H = 0.65 L t / N² from a
        // surface of L cd/m², so L = 120 N² / (S t) x (share of saturation).
        val white = ColourMath.matvec(toCamera, ColourMath.xyYToXYZ(ColourMath.d65, 1.0))
        val fullest = white.maxComponent()
        if (!(fullest > 0)) return null
        val n = if (info.aperture > 0) info.aperture else 1.8
        val range = (info.whiteLevel - info.blackLevel).takeIf { it > 0 } ?: info.whiteLevel
        val nitsPerShare = 120.0 * n * n / info.minIso.coerceAtLeast(1)
        val k = fullest * nitsPerShare / range
        val matrix: Mat3 = toXYZ.map { row -> row.map { it * k } }
        return CameraProfile(
            model = model, name = name, version = version, matrix = matrix,
            camera = CameraSettings(iso = info.minIso.toDouble(), format = info.formatDescription, lens = info.lensDescription),
            stats = ProfileStats(),
        )
    }
}
