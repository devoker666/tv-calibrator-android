package app.tvcal.kit

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.max
import kotlin.math.min

// Measurements

/** A patch that got no reading (too dark for the meter, or the meter too slow). */
@Serializable
data class MissedPatch(
    val name: String,
    /** How long each reading attempt took, in seconds. */
    @SerialName("readings_s") val readings: List<Double>,
    /** Seconds the patch was on screen. */
    @SerialName("hold_s") val hold: Double,
)

/**
 * One round's readings: XYZ per patch id. Encodes like the Mac app's history files:
 * {"W0": [X, Y, Z], "G5": null, ..., "_missed": {...}}.
 */
@Serializable(with = MeasurementsSerializer::class)
data class Measurements(
    val values: MutableMap<String, Vec3> = LinkedHashMap(),
    val missed: MutableMap<String, MissedPatch> = LinkedHashMap(),
) {
    operator fun get(id: String): Vec3? = values[id]
    operator fun set(id: String, v: Vec3?) {
        if (v == null) values.remove(id) else values[id] = v
    }

    fun copyDeep(): Measurements = Measurements(LinkedHashMap(values), LinkedHashMap(missed))
}

object MeasurementsSerializer : KSerializer<Measurements> {
    private val json = Json { ignoreUnknownKeys = true }
    override val descriptor: SerialDescriptor = JsonObject.serializer().descriptor

    override fun deserialize(decoder: Decoder): Measurements {
        val obj = decoder.decodeSerializableValue(JsonObject.serializer())
        val m = Measurements()
        for ((k, v) in obj) {
            if (k == "_missed") {
                if (v is JsonObject) {
                    for ((mk, mv) in v) m.missed[mk] = json.decodeFromJsonElement(MissedPatch.serializer(), mv)
                }
            } else if (v is JsonArray && v.size == 3) {
                m.values[k] = Vec3(v[0].jsonPrimitive.double, v[1].jsonPrimitive.double, v[2].jsonPrimitive.double)
            }
        }
        return m
    }

    override fun serialize(encoder: Encoder, value: Measurements) {
        val out = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>()
        for ((k, v) in value.values) {
            out[k] = JsonArray(listOf(JsonPrimitive(v.x), JsonPrimitive(v.y), JsonPrimitive(v.z)))
        }
        for (k in value.missed.keys) if (k !in value.values) out[k] = JsonNull
        if (value.missed.isNotEmpty()) {
            out["_missed"] = JsonObject(value.missed.mapValues { json.encodeToJsonElement(MissedPatch.serializer(), it.value) })
        }
        encoder.encodeSerializableValue(JsonObject.serializer(), JsonObject(out))
    }
}

// Meters

/** One reading: when it started and ended (on the meter's own clock, seconds) and what it saw. */
data class MeterReading(val start: Double, val end: Double, val xyz: Vec3?)

/** Anything that measures the TV: the phone camera (with its profile), or a simulation. */
interface Meter {
    /** Seconds on the meter's clock (monotonic). Simulations use a virtual clock. */
    fun now(): Double
    suspend fun sleep(seconds: Double)
    suspend fun read(): MeterReading

    /** How long before a reading's end the light it reports was captured (the sync uses this). */
    val integration: Double
}

/** Real-time clock helpers for meters that measure real light. */
object MeterClock {
    fun now(): Double = System.nanoTime() / 1e9
    suspend fun sleep(seconds: Double) {
        if (seconds > 0) delay((seconds * 1000).toLong())
    }
}

sealed class MeasureError(message: String) : Exception(message) {
    object NoSync : MeasureError(
        "No sync flashes seen. Check the camera is pointed at the centre of the screen and the video is playing from the start."
    )

    object OutOfOrder : MeasureError(
        "The greys came in out of order, so the camera and the video got out of step. Start the measurement, then play the video from the very beginning."
    )

    class Message(val text: String) : MeasureError(text) {
        override fun equals(other: Any?) = other is Message && other.text == text
        override fun hashCode() = text.hashCode()
    }
}

/** Progress while a video is being measured. */
sealed class SweepEvent {
    object Waiting : SweepEvent()
    data class Reading(val y: Double?) : SweepEvent()
    object Synced : SweepEvent()
    data class PatchStart(val index: Int, val id: String, val name: String) : SweepEvent()
    data class PatchDone(val index: Int, val id: String, val name: String, val xyz: Vec3?) : SweepEvent()
}

// Following a pattern video

object Sweep {
    internal fun median(v: List<Double>): Double {
        val s = v.sorted()
        return s[s.size / 2]
    }

    internal fun neutral(v: Vec3, limit: Double = 0.05): Boolean =
        v.y > 0 && ColourMath.polar(ColourMath.xyzToXY(v)).r < limit

    internal class Run(val ys: MutableList<Double>, val ts: MutableList<Double>, val xyz: MutableList<Vec3>)

    /**
     * Waits for the sync and returns the time (meter clock) the patch sequence starts.
     *
     * The video goes: black, grey, WHITE, grey, then the first (bright) patch. This looks for
     * bright -> grey (~6 s) -> bright, all three neutral (not a colour). Readings that straddle a
     * change are skipped, and anything shown before PLAY is ignored.
     *
     * `neutralLimit`: how far from D65 (u'v') a flash may read and still count as a grey. 0.05 keeps colour
     * patches out with a trained profile; a meter whose colour is only approximate needs more room.
     */
    suspend fun findSync(meter: Meter, timeout: Double = 240.0, neutralLimit: Double = 0.05,
                         onEvent: ((SweepEvent) -> Unit)? = null): Double {
        onEvent?.invoke(SweepEvent.Waiting)
        val tStart = meter.now()
        val runs = ArrayList<Run>()
        while (meter.now() - tStart < timeout) {
            currentCoroutineContext().ensureActive()
            val r = meter.read()
            val XYZ = r.xyz
            if (XYZ == null) {
                onEvent?.invoke(SweepEvent.Reading(null))
                continue
            }
            val t = r.end - meter.integration
            val y = max(XYZ.y, 1e-4)
            onEvent?.invoke(SweepEvent.Reading(XYZ.y))
            val last = runs.lastOrNull()
            if (last != null && 1 / 1.6 < y / median(last.ys) && y / median(last.ys) < 1.6) {
                last.ys.add(y)
                last.ts.add(t)
                last.xyz.add(XYZ)
            } else {
                runs.add(Run(mutableListOf(y), mutableListOf(t), mutableListOf(XYZ)))
            }
            while (runs.size > 10) runs.removeAt(0)
            // drop single-reading runs that sit between their neighbours (a reading caught mid-change)
            val clean = ArrayList<Run>()
            for ((i, run) in runs.withIndex()) {
                if (i > 0 && i < runs.size - 1 && run.ys.size == 1) {
                    val a = median(runs[i - 1].ys)
                    val b = run.ys[0]
                    val c = median(runs[i + 1].ys)
                    if (min(a, c) < b && b < max(a, c)) continue
                }
                clean.add(run)
            }
            if (clean.size < 3) continue
            val H1 = clean[clean.size - 3]
            val L = clean[clean.size - 2]
            val H2 = clean[clean.size - 1]
            val h1 = median(H1.ys)
            val l = median(L.ys)
            val h2 = median(H2.ys)
            // the sync's grey is a mid grey, not black: bright/grey ratio ~4-20, never ~1000
            if (!(2.0 <= h1 / l && h1 / l <= 40 && 1.6 <= h2 / l && h2 / l <= 40 && 0.3 < h1 / h2 && h1 / h2 < 3.5)) continue
            // all three must be greys/whites, not colour patches
            if (!listOf(H1, L, H2).all { neutral(it.xyz[it.xyz.size / 2], neutralLimit) }) continue
            // The grey started between the last bright reading and the first grey one, and ended
            // between the last grey reading and the first bright one: work with ranges.
            val fallLo = H1.ts[H1.ts.size - 1]
            val fallHi = L.ts[0]
            val riseLo = L.ts[L.ts.size - 1]
            val riseHi = H2.ts[0]
            val tol = 0.6
            if (!(riseLo - fallHi - tol <= Patterns.syncHold && Patterns.syncHold <= riseHi - fallLo + tol)) continue
            val lo = max(riseLo, fallLo + Patterns.syncHold)
            val hi = min(riseHi, fallHi + Patterns.syncHold)
            val est = if (lo <= hi) (lo + hi) / 2 else (riseLo + riseHi) / 2
            onEvent?.invoke(SweepEvent.Synced)
            return est
        }
        throw MeasureError.NoSync
    }

    /** Measures every patch of a pattern video, following its timeline from the sync. */
    suspend fun sweep(meter: Meter, sequence: PatternSequence, neutralLimit: Double = 0.05,
                      onEvent: ((SweepEvent) -> Unit)? = null): Measurements {
        val tSeq = findSync(meter, neutralLimit = neutralLimit, onEvent = onEvent)
        val offsets = sequence.offsets
        val meas = Measurements()
        for ((i, p) in sequence.patches.withIndex()) {
            val start = tSeq + offsets[i]
            val end = start + p.hold
            onEvent?.invoke(SweepEvent.PatchStart(i, p.id, p.name))
            while (meter.now() < start + 1.2) {
                currentCoroutineContext().ensureActive()
                meter.sleep(min(0.25, start + 1.2 - meter.now()))
            }
            val vals = ArrayList<Vec3>()
            val tries = ArrayList<Double>()
            while (meter.now() < end - 1.0) {
                currentCoroutineContext().ensureActive()
                val r = meter.read()
                tries.add(pyRound(r.end - r.start, 1))
                onEvent?.invoke(SweepEvent.Reading(r.xyz?.y))
                val XYZ = r.xyz
                if (XYZ == null || r.start < start + 0.5) continue
                if (r.end - meter.integration <= end - 0.15) {
                    vals.add(XYZ)
                }
                // bright patches: one more reading if there's clearly time
                if (r.end + (r.end - r.start) > end - 0.6) break
            }
            if (vals.isEmpty()) {
                meas.missed[p.id] = MissedPatch(p.name, tries, p.hold)
            } else {
                meas[p.id] = vals.sumVec() / vals.size.toDouble()
            }
            onEvent?.invoke(SweepEvent.PatchDone(i, p.id, p.name, meas[p.id]))
        }
        return meas
    }

    /** Readings in the wrong order mean the video and the meter got out of step. */
    fun outOfOrder(meas: Measurements, hdr: Boolean): Boolean {
        val ys = Patterns.sequence(hdr).patches.filter { it.kind == PatchKind.GREY }.mapNotNull { meas[it.id]?.y }
        return ys.zipWithNext().any { (a, b) -> b < a * 0.8 }
    }
}
