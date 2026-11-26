package app.tvcal.android.storage

import android.content.Context
import app.tvcal.android.BuildConfig
import app.tvcal.android.profiles.DeviceModel
import app.tvcal.kit.CameraProfile
import app.tvcal.kit.ColourMenu
import app.tvcal.kit.Measurements
import app.tvcal.kit.SignalMode
import app.tvcal.kit.SimTV
import app.tvcal.kit.Vec3
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.util.UUID

fun nowStamp(): String = Instant.now().toString()

/** One TV the user calibrates. */
@Serializable
data class TVRecord(
    val id: String = UUID.randomUUID().toString().uppercase(),
    val name: String,
    val brand: Brand = Brand.OTHER,
    val multipoint: Multipoint = Multipoint.TWENTY,
    val colourMenu: ColourMenu = ColourMenu.HSL,
    /**
     * False until the user has told us what the TV's menus look like ("Not sure" when adding the TV).
     * The app then asks when it reaches the step that needs it.
     */
    val multipointKnown: Boolean = true,
    val colourMenuKnown: Boolean = true,
    /** The kind of screen, which picks the camera's conversion. */
    val panel: PanelType = PanelType.UNKNOWN,
    /** A simulated TV for trying the app without a real one. */
    val isDemo: Boolean = false,
    /** ISO 8601. */
    val created: String = nowStamp(),
)

/** The guided steps, in order. "fine" (multipoint fine-tune) is reached from the Check step. */
@Serializable
enum class GuideStep(val raw: String, val label: String) {
    @SerialName("setup") SETUP("setup", "Set up"),
    @SerialName("before") BEFORE("before", "Before"),
    @SerialName("bright") BRIGHT("bright", "Bright end"),
    @SerialName("dark") DARK("dark", "Dark end"),
    @SerialName("check") CHECK("check", "Check"),
    @SerialName("colours") COLOURS("colours", "Colours"),
    @SerialName("after") AFTER("after", "After"),
    @SerialName("fine") FINE("fine", "Fine-tune");

    val id: String get() = raw
    val next: GuideStep?
        get() {
            val i = stepper.indexOf(this)
            return if (i >= 0 && i + 1 < stepper.size) stepper[i + 1] else null
        }

    companion object {
        val stepper = listOf(SETUP, BEFORE, BRIGHT, DARK, CHECK, COLOURS, AFTER)
    }
}

@Serializable
data class GuideProgress(
    val step: GuideStep = GuideStep.SETUP,
    val done: List<GuideStep> = emptyList(),
    /** Colours finished (or marked "as close as it gets"). */
    val colours: List<String> = emptyList(),
    /** Steps and colours that hit the TV's limit. */
    val limits: List<String> = emptyList(),
    val colour: String? = null,
    val finePid: String? = null,
)

@Serializable
data class GuidedSession(
    /** ISO 8601. */
    val started: String = nowStamp(),
    val before: Measurements? = null,
    val after: Measurements? = null,
    val finished: String? = null,
)

@Serializable
data class FinderData(
    val base: Measurements? = null,
    val nudged: Measurements? = null,
    /** Grey id -> TV control the user found by hand. */
    val overrides: Map<String, Int> = emptyMap(),
)

class Reference(val whiteY: Double?, val basis: List<Vec3>?)

/** One TV's guided calibration for one signal mode. */
@Serializable
data class GuideState(
    val sessions: List<GuidedSession> = emptyList(),
    /** The latest Check step measurement, so its result is still there after leaving the step. */
    val check: Measurements? = null,
    val finder: FinderData = FinderData(),
    val progress: GuideProgress = GuideProgress(),
) {
    /** This TV's own white and primaries, from the latest Before/After check (for colour hints). */
    val reference: Reference
        get() {
            val checks = sessions.asReversed().flatMap { listOfNotNull(it.after, it.before) }
            val white = checks.firstNotNullOfOrNull { it["W0"]?.y }
            val basis = checks.map { m -> listOf("RED", "GREEN", "BLUE").mapNotNull { m[it] } }.firstOrNull { it.size == 3 }
            return Reference(white, basis)
        }
}

/** Everything is kept as JSON files in the app's files folder, under TVs/<id>/. */
class TVStore(private val context: Context) {
    val root = File(context.filesDir, "TVs").apply { mkdirs() }

    // Saved files must keep loading after an app update adds a field: missing fields take their defaults,
    // unknown ones are skipped, and a value this version doesn't know falls back to the default.
    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
        coerceInputValues = true
        allowSpecialFloatingPointValues = true
    }

    fun folder(tv: TVRecord): File = File(root, tv.id).apply { mkdirs() }

    private fun <T> read(serializer: KSerializer<T>, file: File): T? =
        runCatching { json.decodeFromString(serializer, file.readText()) }.getOrNull()

    private fun <T> write(serializer: KSerializer<T>, value: T, file: File) {
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(serializer, value))
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
    }

    // TVs

    fun loadTVs(): List<TVRecord> {
        val dirs = root.listFiles()?.filter { it.isDirectory } ?: emptyList()
        // A folder with no tv.json is left over from a deleted screen: tidy it away.
        for (d in dirs) if (!File(d, "tv.json").exists()) d.deleteRecursively()
        return dirs.mapNotNull { read(TVRecord.serializer(), File(it, "tv.json")) }.sortedBy { it.created }
    }

    fun save(tv: TVRecord) = write(TVRecord.serializer(), tv, File(folder(tv), "tv.json"))

    fun delete(tv: TVRecord) {
        File(root, tv.id).deleteRecursively()
    }

    // guided (per signal mode)

    fun guideState(tv: TVRecord, mode: SignalMode): GuideState =
        read(GuideState.serializer(), File(folder(tv), "guide-${mode.raw}.json")) ?: GuideState()

    fun save(st: GuideState, tv: TVRecord, mode: SignalMode) =
        write(GuideState.serializer(), st, File(folder(tv), "guide-${mode.raw}.json"))

    // demo TVs

    fun simState(tv: TVRecord, hdr: Boolean): SimTV.State? =
        read(SimTV.State.serializer(), File(folder(tv), if (hdr) "sim-hdr.json" else "sim-sdr.json"))

    fun saveSim(s: SimTV.State, tv: TVRecord, hdr: Boolean) =
        write(SimTV.State.serializer(), s, File(folder(tv), if (hdr) "sim-hdr.json" else "sim-sdr.json"))

    // readable log + export

    fun appendLog(tv: TVRecord, text: String) {
        runCatching { File(folder(tv), "log.md").appendText(text) }
    }

    @Serializable
    private data class Export(
        val exported: String,
        val app: String,
        val tv: TVRecord,
        val phone: String,
        val profile: CameraProfile?,
        val guided: Map<String, GuideState>,
    )

    /** One file with everything about this TV, to share for troubleshooting. */
    fun export(tv: TVRecord, profile: CameraProfile?): File? {
        val guided = LinkedHashMap<String, GuideState>()
        for (mode in SignalMode.entries) {
            val st = guideState(tv, mode)
            if (st.sessions.isNotEmpty() || st.finder.base != null) guided[mode.raw] = st
        }
        val e = Export(nowStamp(), BuildConfig.VERSION_NAME, tv, DeviceModel.identifier, profile, guided)
        val safe = tv.name.replace(Regex("[/\\\\:*?\"<>|]"), "-")
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        val file = File(dir, "$safe - TV Calibrator export.json")
        return runCatching {
            file.writeText(json.encodeToString(Export.serializer(), e))
            file
        }.getOrNull()
    }
}
