package app.tvcal.android

import android.app.Application
import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import app.tvcal.android.camera.CameraMeter
import app.tvcal.android.camera.CameraXYZMeter
import app.tvcal.android.lab.LabLink
import app.tvcal.android.profiles.LinksService
import app.tvcal.android.profiles.ProfileService
import app.tvcal.android.storage.Brand
import app.tvcal.android.storage.Multipoint
import app.tvcal.android.storage.TVRecord
import app.tvcal.android.storage.TVStore
import app.tvcal.kit.ColourMenu
import app.tvcal.kit.Meter
import app.tvcal.kit.PatternSequence
import app.tvcal.kit.ShownPatch
import app.tvcal.kit.SimLiveMeter
import app.tvcal.kit.SimMeter
import app.tvcal.kit.SimTV
import java.util.UUID

class TVCalApp : Application() {
    val model: AppModel by lazy { AppModel(this) }

    override fun onCreate() {
        super.onCreate()
        Chime.init(this)
    }
}

/** The app's one model. Main thread only; Compose observes the state. */
class AppModel(val context: Context) {
    val tvs = mutableStateListOf<TVRecord>()

    val store = TVStore(context)
    val camera = CameraMeter(context)
    val profiles = ProfileService(context)
    val links = LinksService(context)
    val lab: LabLink by lazy { LabLink(context, camera) }
    private val sims = HashMap<String, SimTV>()

    init {
        tvs.addAll(store.loadTVs())
    }

    // TVs

    fun add(tv: TVRecord) {
        store.save(tv)
        tvs.add(tv)
    }

    fun update(tv: TVRecord) {
        store.save(tv)
        val i = tvs.indexOfFirst { it.id == tv.id }
        if (i >= 0) tvs[i] = tv
    }

    fun delete(tv: TVRecord) {
        store.delete(tv)
        tvs.removeAll { it.id == tv.id }
        sims.keys.filter { it.startsWith(tv.id) }.forEach { sims.remove(it) }
    }

    fun tv(id: String): TVRecord? = tvs.firstOrNull { it.id == id }

    fun addDemoTV(): TVRecord {
        val n = tvs.count { it.isDemo }
        val tv = TVRecord(name = if (n == 0) "Demo Screen" else "Demo Screen ${n + 1}", brand = Brand.SAMSUNG,
            multipoint = Multipoint.TWENTY, colourMenu = ColourMenu.RGB_SLIDERS, isDemo = true)
        add(tv)
        return tv
    }

    // demo TVs

    fun simTV(tv: TVRecord, hdr: Boolean): SimTV {
        val key = "${tv.id}-$hdr"
        sims[key]?.let { return it }
        // the first three bytes of the id, like the iPhone app
        val msb = runCatching { UUID.fromString(tv.id).mostSignificantBits }.getOrDefault(tv.id.hashCode().toLong())
        val seed = (((msb ushr 56) and 0xFF) shl 16) or (((msb ushr 48) and 0xFF) shl 8) or ((msb ushr 40) and 0xFF)
        val saved = store.simState(tv, hdr)
        val s = SimTV(hdr, saved, seed)
        if (saved == null) {
            s.s = s.s.copy(p20Shift = 0.10)          // demo: the multipoint controls act 10% above their label
            store.saveSim(s.s, tv, hdr)
        }
        sims[key] = s
        return s
    }

    /** Demo: "press the remote". */
    fun demoApply(tv: TVRecord, hdr: Boolean, changes: Map<String, Int>) {
        val s = simTV(tv, hdr)
        s.apply(changes)
        store.saveSim(s.s, tv, hdr)
    }

    // meters

    /** Why the camera can't measure yet, or null when it's ready. */
    val cameraBlocker: String?
        get() {
            if (profiles.profile == null) return profiles.summary
            if (!camera.running) return "Start the camera (Camera setup)."
            if (camera.dark == null) return "Measure the camera's darkness once (Camera setup)."
            return null
        }

    suspend fun startCamera() {
        // Readings must be taken the way the profile was trained: at the aperture it records, or with the
        // aperture left alone if it records none. Fixed-aperture phones ignore it.
        camera.start(aperture = profiles.profile?.camera?.aperture)
    }

    private fun cameraMeter(tv: TVRecord): Meter? {
        val p = profiles.profile
        if (cameraBlocker != null || p == null) return null
        return CameraXYZMeter(camera, p, checkSettings = !profiles.isStandard, panel = tv.panel.profileKey)
    }

    /** A meter that follows a pattern video. */
    fun videoMeter(tv: TVRecord, hdr: Boolean, sequence: PatternSequence): Meter? {
        if (tv.isDemo) {
            return SimMeter(simTV(tv, hdr), sequence, playAt = 2.0, realTime = 0.1,
                seed = (System.currentTimeMillis() / 1000) % 100_000)
        }
        return cameraMeter(tv)
    }

    /** A meter for the live guided steps. In the demo it reads whatever pattern is being asked for. */
    fun liveMeter(tv: TVRecord, hdr: Boolean, shown: ShownPatch): Meter? {
        if (tv.isDemo) return SimLiveMeter(simTV(tv, hdr), shown)
        return cameraMeter(tv)
    }

    /** The free-running live meter (no TV chosen): the general conversion. */
    fun freeMeter(): Meter? {
        val p = profiles.profile
        if (cameraBlocker != null || p == null) return null
        return CameraXYZMeter(camera, p, checkSettings = !profiles.isStandard, panel = null)
    }
}
