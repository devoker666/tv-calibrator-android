package app.tvcal.android.profiles

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.tvcal.android.BuildConfig
import app.tvcal.android.camera.SensorInfo
import app.tvcal.android.storage.PanelType
import app.tvcal.kit.BuiltInProfiles
import app.tvcal.kit.CameraProfile
import app.tvcal.kit.CameraSettings
import app.tvcal.kit.ProfileCatalog
import app.tvcal.kit.ProfileStats
import app.tvcal.kit.fmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Date
import kotlin.math.max

object Config {
    /**
     * The optional server: a copy of upstream's server/ folder (index.json, profiles/, patterns.json), set at
     * build time with -Ptvcal.server=https://.../ . Without it the app runs on what it has: the profiles and
     * links built in, the approximate profile and anything imported.
     */
    val server: String? = BuildConfig.SERVER_URL.trim().takeIf { it.startsWith("https://") }
        ?.let { if (it.endsWith("/")) it else "$it/" }

    /** The catalog format this app reads. */
    const val catalogFormat = 1

    val serverConfigured: Boolean get() = server != null
}

/** The hardware model of this phone, e.g. "Google Pixel 9 Pro". Profiles are per model. */
object DeviceModel {
    val identifier: String = run {
        val maker = Build.MANUFACTURER.orEmpty().trim().replaceFirstChar { it.uppercase() }
        val model = Build.MODEL.orEmpty().trim()
        if (model.startsWith(maker, ignoreCase = true)) model else "$maker $model".trim()
    }
}

object Http {
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; isLenient = true }

    /** GET over https (or http for the Lab's Mac). Throws on anything but 200. */
    suspend fun get(url: String, timeoutMs: Int = 10_000): ByteArray = withContext(Dispatchers.IO) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
            c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
    }
}

/**
 * Picks this phone's camera profile, in this order:
 * 1. one imported by hand (a profile trained for this phone in Lab mode);
 * 2. this model's own profile: built into the app, or downloaded from the profile server when it has a
 *    newer version;
 * 3. the approximate profile, worked out from the sensor's own colour data, when this model has no
 *    profile of its own yet.
 */
class ProfileService(private val context: Context) {
    sealed class Status {
        object Checking : Status()
        object Ready : Status()

        /** No profile for this model, and nothing to work an approximate one out from. */
        object Unsupported : Status()

        /** Couldn't reach the server and there's no profile to use. */
        data class Offline(val why: String) : Status()
        object NotConfigured : Status()
    }

    enum class Source {
        /** This model's profile, shipped inside the app. */
        BUILT_IN,

        /** This model's profile, downloaded from the server. */
        DOWNLOADED,

        /** Imported from a file. */
        IMPORTED,

        /** The approximate profile, used because this model has none yet. */
        STANDARD,
    }

    var profile by mutableStateOf<CameraProfile?>(null)
        private set
    var source by mutableStateOf<Source?>(null)
        private set
    var status by mutableStateOf<Status>(Status.Checking)
        private set
    var catalog by mutableStateOf<ProfileCatalog?>(null)
        private set
    var lastChecked by mutableStateOf<Date?>(null)
        private set

    /** The profile came from a file, not the app or the server. */
    val isImported: Boolean get() = source == Source.IMPORTED

    /** Using the approximate profile because this model has none of its own. */
    val isStandard: Boolean get() = source == Source.STANDARD

    val model = DeviceModel.identifier
    val builtIn: BuiltInProfiles
    private val dir = File(context.filesDir, "Profiles").apply { mkdirs() }
    private val json = Http.json

    /** Why the camera can't be used at all on this phone (no RAW, no manual exposure), or null. */
    val cameraProblem: String?
    private val generic: CameraProfile?

    init {
        builtIn = runCatching {
            context.assets.open("builtin-profiles.json").use { json.decodeFromString(BuiltInProfiles.serializer(), it.readBytes().decodeToString()) }
        }.getOrNull() ?: BuiltInProfiles()
        val (sensor, problem) = SensorInfo.find(context)
        cameraProblem = problem
        generic = sensor?.let { GenericProfile.build(it, model, model) }
        catalog = load(ProfileCatalog.serializer(), "catalog.json")
        choose()
    }

    private fun <T> load(serializer: KSerializer<T>, name: String): T? = runCatching {
        json.decodeFromString(serializer, File(dir, name).readText())
    }.getOrNull()

    private fun <T> save(serializer: KSerializer<T>, value: T, name: String) {
        runCatching {
            val tmp = File(dir, "$name.tmp")
            tmp.writeText(json.encodeToString(serializer, value))
            tmp.renameTo(File(dir, name))
        }
    }

    /** This model's own profile, built in or downloaded, whichever is newer. */
    private val ownProfile: Pair<CameraProfile, Source>?
        get() {
            val shipped = builtIn.profile(model)
            val downloaded = load(CameraProfile.serializer(), "current.json")?.takeIf { it.model == model && it.isValid }
            return when {
                shipped != null && downloaded != null ->
                    if (downloaded.version > shipped.version) downloaded to Source.DOWNLOADED else shipped to Source.BUILT_IN
                shipped != null -> shipped to Source.BUILT_IN
                downloaded != null -> downloaded to Source.DOWNLOADED
                else -> null
            }
        }

    /** Picks the profile to use from what's on the phone. No network. */
    private fun choose() {
        val imported = load(CameraProfile.serializer(), "imported.json")?.takeIf { it.isValid }
        val own = ownProfile
        when {
            imported != null -> use(imported, Source.IMPORTED)
            own != null -> use(own.first, own.second)
            generic != null -> use(generic, Source.STANDARD)
            else -> {
                profile = null
                source = null
            }
        }
        status = if (profile == null) Status.Unsupported else Status.Ready
    }

    private fun use(p: CameraProfile, from: Source) {
        profile = p
        source = from
    }

    /**
     * Asks the server whether there's a profile for this model that the phone doesn't have yet.
     * Whatever happens, the phone keeps a usable profile.
     */
    suspend fun refresh() {
        if (isImported) return
        val server = Config.server
        if (server == null) {
            status = if (profile == null) Status.Unsupported else Status.Ready
            return
        }
        if (profile == null) status = Status.Checking
        try {
            val cat = json.decodeFromString(ProfileCatalog.serializer(), Http.get(server + "index.json").decodeToString())
            val minFormat = cat.minAppFormat
            if (minFormat != null && minFormat > Config.catalogFormat) {
                if (profile == null) status = Status.Offline("The profile server needs a newer version of the app.")
                return
            }
            catalog = cat
            save(ProfileCatalog.serializer(), cat, "catalog.json")
            lastChecked = Date()
            val entry = cat.entry(model)
            if (entry == null) {
                status = if (profile == null) Status.Unsupported else Status.Ready
                return
            }
            val own = ownProfile
            if (own != null && own.first.version >= entry.version) {
                status = Status.Ready
                return
            }
            val data = Http.get(URL(URL(server), entry.file).toString())
            val digest = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
            if (digest != entry.sha256.lowercase()) throw java.io.IOException("the profile file doesn't match its checksum")
            val p = json.decodeFromString(CameraProfile.serializer(), data.decodeToString())
            if (p.model != model || !p.isValid) throw java.io.IOException("the profile file isn't usable")
            save(CameraProfile.serializer(), p, "current.json")
            choose()
        } catch (e: Exception) {
            // Offline or a bad download: keep using what the phone has.
            status = if (profile == null) Status.Offline("Couldn't reach the profile server: ${e.message}") else Status.Ready
        }
    }

    /**
     * Imports a profile file: one from a profile server, or a "camera profile.json" exported by the
     * Mac lab tool (Camera profiles > Export).
     */
    fun importProfile(uri: Uri) {
        val data = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw ProfileImport.Problem("Couldn't read that file.")
        val p = ProfileImport.parse(data)
        if (p.model != model) {
            throw ProfileImport.Problem("That profile is for ${p.name.ifEmpty { p.model }}, not this phone ($model).")
        }
        save(CameraProfile.serializer(), p, "imported.json")
        choose()
    }

    /**
     * Uses a profile this phone just made for itself (against a reference display). Kept like an imported
     * one, so it takes priority and "Remove imported profile" goes back to what the phone had.
     */
    fun useMeasured(p: CameraProfile) {
        if (!p.isValid) return
        save(CameraProfile.serializer(), p, "imported.json")
        choose()
    }

    /** Stops using the imported profile. */
    suspend fun clearImported() {
        File(dir, "imported.json").delete()
        choose()
        refresh()
    }

    /** e.g. "Google Pixel 9 Pro v1 (built in)". */
    val profileLabel: String
        get() {
            val p = profile ?: return "None"
            if (isStandard) return "${p.name.ifEmpty { p.model }} (approximate)"
            val from = when (source) {
                Source.BUILT_IN -> "built in"
                Source.DOWNLOADED -> "downloaded"
                Source.IMPORTED -> "imported"
                else -> ""
            }
            return "${p.name.ifEmpty { p.model }} v${p.version}" + (if (from.isEmpty()) "" else " ($from)")
        }

    /**
     * The phone's margin of error on this kind of screen, in dE, for the band around a score's marker:
     * about twice the profile's average error, and 3 when the profile is only approximate here.
     */
    fun marginDE(panel: PanelType): Double? {
        val p = profile ?: return null
        val de = if (!isStandard && panel != PanelType.UNKNOWN) p.panel(panel.profileKey)?.deAvg else null
        de ?: return 3.0
        return max(1.0, Math.round(de * 4) / 2.0)
    }

    fun marginNote(panel: PanelType): String? {
        val p = profile ?: return null
        if (isStandard) {
            return "This phone has no camera profile of its own yet and uses an approximate one worked out from its " +
                "sensor, so its readings are approximate: differences under about 3 dE may not be real, and " +
                "brightness in cd/m² is a rough estimate."
        }
        if (panel == PanelType.UNKNOWN) {
            return "The app doesn't know what kind of screen this is, so the readings are approximate. " +
                "Choose its screen type in Screen settings for accurate readings."
        }
        val de = p.panel(panel.profileKey)?.deAvg
            ?: return "This phone's camera profile hasn't been matched on a ${panel.label} screen yet, so the readings " +
                "are approximate: differences under about 3 dE may not be real."
        // Typical readings land within about twice the average error; round to half a dE, at least 1.
        val margin = max(1.0, Math.round(de * 4) / 2.0)
        return "A phone isn't a professional meter. On ${panel.label} screens this one's readings typically land " +
            "within about " + fmt(margin, if (margin % 1.0 == 0.0) 0 else 1) + " dE of one, so smaller differences may not be real."
    }

    /** Short text for the settings and camera screens. */
    val summary: String
        get() = when (val s = status) {
            Status.Checking -> "Checking for this phone's camera profile…"
            Status.Ready -> {
                val p = profile
                if (p == null) "Ready."
                else if (isStandard) {
                    "This phone ($model) doesn't have its own camera profile yet, so it uses an approximate one worked " +
                        "out from its sensor. Readings are approximate. A profile trained for this model (Lab mode) can be imported in Settings."
                } else {
                    "${p.name.ifEmpty { p.model }}, profile v${p.version}${if (isImported) " (imported)" else ""} - accuracy: ${p.accuracyWord}"
                }
            }
            Status.Unsupported -> cameraProblem
                ?: "This phone ($model) doesn't report its sensor's colour data, so there's no profile for it yet. You can still try the demo."
            is Status.Offline -> s.why
            Status.NotConfigured -> "This build has no camera profiles and no profile server."
        }
}

/** Reads profile files in either format. */
object ProfileImport {
    class Problem(val text: String) : Exception(text)

    fun parse(data: ByteArray): CameraProfile {
        val text = data.decodeToString()
        runCatching { Http.json.decodeFromString(CameraProfile.serializer(), text) }.getOrNull()
            ?.takeIf { it.isValid }?.let { return it }
        // The Mac app's export: {"tvcal_camera_profile": 1, "model", "name", "M", "camera", "stats", "sessions"}
        val obj = runCatching { Http.json.parseToJsonElement(text).jsonObject }.getOrNull()
        val model = obj?.get("model")?.jsonPrimitive?.contentOrNull
        if (obj == null || obj["tvcal_camera_profile"] == null || model == null) {
            throw Problem("That isn't a TV Calibrator camera profile.")
        }
        val m = runCatching {
            (obj["M"] as JsonArray).map { row -> row.jsonArray.map { it.jsonPrimitive.doubleOrNull ?: Double.NaN } }
        }.getOrNull()
        if (m == null || m.size != 3 || m.any { it.size != 3 }) {
            throw Problem("That profile has no trained matrix yet. Train it on at least one TV first.")
        }
        val cam = obj["camera"] as? JsonObject
        val stats = obj["stats"] as? JsonObject
        val tvs = (stats?.get("tvs") as? JsonObject)?.keys?.sorted() ?: emptyList()
        val settings = CameraSettings(
            iso = cam?.get("iso")?.jsonPrimitive?.doubleOrNull, format = cam?.get("format")?.jsonPrimitive?.contentOrNull,
            lens = cam?.get("lens")?.jsonPrimitive?.contentOrNull, aperture = cam?.get("aperture")?.jsonPrimitive?.doubleOrNull)
        val p = CameraProfile(model = model, name = obj["name"]?.jsonPrimitive?.contentOrNull ?: "", version = 0, matrix = m,
            camera = settings, stats = ProfileStats(deAvg = stats?.get("de_avg")?.jsonPrimitive?.doubleOrNull,
                unseen = stats?.get("unseen")?.jsonPrimitive?.doubleOrNull, tvs = tvs))
        if (!p.isValid) throw Problem("That profile's matrix isn't usable.")
        return p
    }
}
