package app.tvcal.kit

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class AnalysisTests {
    @Test
    fun testAnalyseMatchesPython() {
        for (item in list(Fixture.load("analyse"))) {
            val c = dict(item)
            val label = str(c["label"]) ?: "?"
            val hdr = bool(c["hdr"]) ?: false
            val meas = Fixture.decode(Measurements.serializer(), c["meas"]!!)
            val rep = Analysis.analyse(meas, hdr)
            val want = dict(c["report"])
            val greys = list(want["greys"])
            assertEquals(greys.size, rep.greys.size, "$label greys")
            for ((g, wi) in rep.greys.zip(greys)) {
                val w = dict(wi)
                assertEquals(str(w["id"]), g.id, label)
                assertClose(g.Y, num(w["Y"]), 1e-9, "$label ${g.id} Y")
                assertClose(g.targetY, num(w["targetY"]), 1e-9, "$label ${g.id} target")
                assertClose(g.bal, vec3(w["bal"]), 1e-9, "$label ${g.id} balance")
                assertClose(g.de, num(w["de"]), 1e-9, "$label ${g.id} dE")
                assertEquals(bool(w["clipped"]), g.clipped, "$label ${g.id} clipped")
            }
            val cols = list(want["colours"])
            assertEquals(cols.size, rep.colours.size, "$label colours")
            for ((col, wi) in rep.colours.zip(cols)) {
                val w = dict(wi)
                assertEquals(str(w["name"]), col.name, label)
                assertClose(col.sat, num(w["sat"]), 1e-9, "$label ${col.name} sat")
                assertClose(col.hue, num(w["hue"]), 1e-9, "$label ${col.name} hue")
                assertClose(col.lum, num(w["lum"]), 1e-9, "$label ${col.name} lum")
                assertClose(col.de, num(w["de"]), 1e-9, "$label ${col.name} dE")
                assertClose(col.target, vec3(w["target"]), 1e-9, "$label ${col.name} target")
            }
            assertEquals(list(want["warnings"]).size, rep.warnings.size, "$label warnings: ${rep.warnings}")
            assertClose(rep.drift, num(want["drift"]), 1e-9, "$label drift")
            assertClose(rep.peak, num(want["peak"]), 1e-9, "$label peak")
            assertClose(Analysis.greyAverage(rep, hdr), num(want["grey_avg"]), 1e-9, "$label grey avg")
            assertClose(Analysis.greyMax(rep, hdr), num(want["grey_max"]), 1e-9, "$label grey max")
            assertClose(Analysis.colourAverage(rep), num(want["colour_avg"]), 1e-9, "$label colour avg")
        }
    }
}

class AutoRoundTests {
    /** Every simulated round from the Python engine: same state in, same plan and learning out. */
    @Test
    fun testPlanRoundMatchesPython() {
        for (item in list(Fixture.load("plan"))) {
            val c = dict(item)
            val label = str(c["label"]) ?: "?"
            val hdr = bool(c["hdr"]) ?: false
            val points = (num(c["points"]) ?: 20.0).toInt()
            val cms = ColourMenu.fromRaw(str(c["cms"]) ?: "off") ?: ColourMenu.OFF
            val st = Fixture.decode(AutoState.serializer(), c["state_before"]!!)
            val plan = AutoCalibration.planRound(st, hdr, points, cms)
            val want = dict(c["plan"])

            assertEquals(str(want["kind"]), plan.kind?.raw, "$label kind")
            val wantChanges = dict(want["changes"]).mapValues { (num(it.value) ?: 0.0).toInt() }
            assertEquals(wantChanges, plan.changes, "$label changes")
            assertEquals(bool(want["done"]) ?: false, plan.done, "$label done")
            assertEquals(bool(want["discard"]) ?: false, plan.discard, "$label discard")
            assertEquals(str(want["stage"]), plan.stage?.raw, "$label stage")
            assertEquals(str(want["banner"]) ?: "correct", plan.banner.raw, "$label banner")
            assertEquals(str(want["title"]) ?: "", plan.title, "$label title")
            assertEquals(list(want["notes"]).size, plan.notes.size, "$label notes ${plan.notes}")

            // what was learned
            val after = Fixture.decode(AutoState.serializer(), c["state_after"]!!)
            val a = st.sens
            val b = after.sens
            assertEquals(b.learned, a.learned, "$label learned")
            assertEquals(b.p20Learned, a.p20Learned, "$label p20 learned")
            assertEquals(b.p20Dead, a.p20Dead, "$label p20 dead")
            assertEquals(b.hslLearned.toSet(), a.hslLearned.toSet(), "$label hsl learned")
            assertClose(a.k, b.k, 1e-9, "$label k")
            assertClose(a.kScale, b.kScale, 1e-9, "$label k scale")
            for (C in listOf("R", "B")) {
                assertClose(a.goScale?.get(C), b.goScale?.get(C), 1e-9, "$label go scale $C")
                assertClose(a.rel20?.get(C), b.rel20?.get(C), 1e-9, "$label rel20 $C")
                val mineKeys = (a.relG?.get(C) ?: emptyMap()).keys.toSet()
                val wantKeys = (b.relG?.get(C) ?: emptyMap()).keys.toSet()
                assertEquals(wantKeys, mineKeys, "$label relG keys")
                for ((k, v) in b.relG?.get(C) ?: emptyMap()) assertClose(a.relG?.get(C)?.get(k), v, 1e-9, "$label relG $C $k")
                for ((k, v) in b.relO?.get(C) ?: emptyMap()) assertClose(a.relO?.get(C)?.get(k), v, 1e-9, "$label relO $C $k")
            }
            for ((axis, v) in b.hslK ?: emptyMap()) assertClose(a.hslK?.get(axis), v, 1e-9, "$label hsl $axis")
            for ((key, v) in b.p20Track) {
                assertClose(a.p20Track[key]?.firstOrNull(), v.firstOrNull(), 1e-9, "$label track $key clicks")
                assertClose(a.p20Track[key]?.lastOrNull(), v.lastOrNull(), 1e-9, "$label track $key response")
            }
            assertEquals(after.rounds.lastOrNull()?.stage, st.rounds.lastOrNull()?.stage, "$label round stage")
            assertEquals(after.notes.size, st.notes.size, "$label state notes")
        }
    }

    /** The Kotlin simulator end to end: learning, corrections, and the TV getting close to target. */
    @Test
    fun testSimulatedCalibrationConverges() {
        runBlocking {
            for ((hdr, cms) in listOf(false to ColourMenu.RGB_SLIDERS, false to ColourMenu.HSL, true to ColourMenu.RGB_SLIDERS)) {
                val tv = SimTV(hdr = hdr, seed = 11)
                val st = AutoState()
                var first: Double? = null
                var last = Double.NaN
                for (r in 0 until 10) {
                    val meter = SimMeter(tv, Patterns.sequence(hdr), seed = (r + 1).toLong())
                    val meas = Sweep.sweep(meter, Patterns.sequence(hdr))
                    st.rounds = st.rounds + AutoRound(time = "r$r", meas = meas, setup = RoundSetup(phone = "sim"))
                    val plan = AutoCalibration.planRound(st, hdr, 20, cms)
                    last = Analysis.greyAverage(plan.report, hdr)
                    if (first == null) first = last
                    if (plan.done) break
                    AutoCalibration.recordRound(st, plan.pending, ok = true)
                    tv.apply(plan.changes)
                }
                assertTrue(last < 2.0, "HDR $hdr $cms: greyscale dE ended at $last")
                assertTrue(last < (first ?: 0.0), "HDR $hdr $cms: it should improve")
            }
        }
    }

    @Test
    fun testSyncIsFoundAndEveryPatchMeasured() {
        runBlocking {
            for (hdr in listOf(false, true)) {
                val tv = SimTV(hdr = hdr, seed = 3)
                val seq = Patterns.quickSequence(hdr)
                val meas = Sweep.sweep(SimMeter(tv, seq, playAt = 7.0), seq)
                for (p in seq.patches) {
                    val m = meas[p.id]
                    assertNotNull(m, "HDR $hdr: ${p.id} missing")
                    assertClose(m.y, tv.render(p).y, 0.03, "HDR $hdr: ${p.id} brightness")
                }
                assertFalse(Sweep.outOfOrder(meas, hdr))
            }
        }
    }

    @Test
    fun testNoSyncWithoutAVideo() {
        runBlocking {
            val tv = SimTV(hdr = false)
            val meter = SimMeter(tv, PatternSequence(hdr = false, syncLow = 0.3, syncHigh = 1.0, patches = emptyList()),
                playAt = 1e9)
            var error: Throwable? = null
            try {
                Sweep.findSync(meter, timeout = 60.0)
            } catch (e: MeasureError) {
                error = e
            }
            if (error == null) fail("found a sync in black")
            assertEquals<Throwable?>(MeasureError.NoSync, error)
        }
    }
}

class GuidedTests {
    @Test
    fun testSettledAverageMatchesPython() {
        val f = dict(Fixture.load("guided"))
        for ((i, item) in list(f["settled"]).withIndex()) {
            val c = dict(item)
            val rs = list(c["readings"]).map { vec3(it) }
            val out = Guided.settledAverage(rs)
            assertClose(out.xyz, vec3(c["xyz"]), 1e-9, "settled $i XYZ")
            assertEquals(num(c["n"])!!.toInt(), out.count, "settled $i count")
            assertClose(out.wobble, num(c["wobble"]), 1e-9, "settled $i wobble")
        }
    }

    @Test
    fun testLiveReadingMatchesPython() {
        val f = dict(Fixture.load("guided"))
        for ((i, item) in list(f["live"]).withIndex()) {
            val c = dict(item)
            val hdr = bool(c["hdr"]) ?: false
            val p = Patterns.patch(hdr, str(c["patch_id"])!!)!!
            val basis: List<Vec3>? = if (c["basis"] == null || c["basis"] is JsonNull) null else list(c["basis"]).map { vec3(it) }
            val r = Guided.liveReading(patch = p, xyz = vec3(c["XYZ"]), hdr = hdr, whiteY = num(c["white_Y"]), basis = basis)
            val w = dict(c["out"])
            val label = "live $i ${p.id}"
            assertClose(r.uv, point(w["uv"]), 1e-9, label)
            assertEquals(bool(w["ok"]), r.ok, "$label ok")
            assertClose(r.de, num(w["de"]), 1e-9, "$label dE")
            val q = w["q"]
            if (q is JsonObject) {
                assertClose(r.qR, num(q["R"]), 1e-9, "$label qR")
                assertClose(r.qB, num(q["B"]), 1e-9, "$label qB")
            }
            if (p.kind == PatchKind.COLOUR) {
                assertClose(r.hue, num(w["hue"]), 1e-9, "$label hue")
                assertClose(r.sat, num(w["sat"]), 1e-9, "$label sat")
                assertClose(r.lum, num(w["lum"]), 1e-9, "$label lum")
                assertEquals(str(w["toward"]), r.toward, "$label toward")
                assertEquals(bool(w["rgb_approx"]) ?: false, r.rgbApprox, "$label approx")
                val h = w["rgb_hint"]
                if (h != null && h !is JsonNull) {
                    assertClose(r.rgbHint ?: Vec3(Double.NaN, Double.NaN, Double.NaN), vec3(h), 1e-9, "$label hint")
                } else {
                    assertNull(r.rgbHint, "$label hint")
                }
                val o = w["out_of_reach"]
                if (o is JsonObject) {
                    assertEquals<List<String>?>(list(o["channels"]).mapNotNull { str(it) }, r.outOfReach?.channels, "$label out of reach")
                    assertClose(r.outOfReach?.bestDE, num(o["best_de"]), 1e-9, "$label best dE")
                } else {
                    assertNull(r.outOfReach, "$label out of reach")
                }
            }
        }
    }

    @Test
    fun testMismatchMatchesPython() {
        val f = dict(Fixture.load("guided"))
        for ((i, item) in list(f["mismatch"]).withIndex()) {
            val c = dict(item)
            val hdr = bool(c["hdr"]) ?: false
            val p = Patterns.patch(hdr, str(c["patch_id"])!!)!!
            val got = Guided.mismatch(patch = p, xyz = vec3(c["XYZ"]), hdr = hdr, whiteY = num(c["white_Y"]))
            val want = str(c["out"])
            assertEquals(want == null, got == null, "mismatch $i ${p.id}: $got vs $want")
        }
    }

    @Test
    fun testLiveAnalysisMatchesPython() {
        val f = dict(Fixture.load("guided"))
        for (item in list(f["live_analysis"])) {
            val c = dict(item)
            val r = LiveAnalysis.of(vec3(c["XYZ"]), hdr = bool(c["hdr"]) ?: false)
            val w = dict(c["out"])
            assertEquals(str(w["kind"]), if (r.kind == LiveAnalysis.Kind.WHITE) "white" else "colour")
            if (r.kind == LiveAnalysis.Kind.WHITE) {
                assertEquals(str(w["advice"]), r.advice)
                assertClose(r.de, num(w["de"]), 1e-9)
            } else {
                assertEquals(str(w["name"]), r.name)
                assertClose(r.hue, num(w["hue"]), 1e-9)
                assertClose(r.sat, num(w["sat"]), 1e-9)
            }
        }
    }
}

class PointFinderTests {
    @Test
    fun testFinderMapMatchesPython() {
        val f = dict(Fixture.load("finder"))
        for ((i, item) in list(f["cases"]).withIndex()) {
            val c = dict(item)
            val hdr = bool(c["hdr"]) ?: false
            val grid = num(c["grid"])!!.toInt()
            val base = Fixture.decode(Measurements.serializer(), c["base"]!!)
            val nudged = Fixture.decode(Measurements.serializer(), c["nudged"]!!)
            val map = PointFinder.map(base = base, nudged = nudged, hdr = hdr)
            val want = list(c["map"]).map { dict(it) }
            assertEquals(want.size, map.size, "finder $i points")
            for ((m, w) in map.zip(want)) {
                assertEquals(num(w["point"])!!.toInt(), m.point, "finder $i")
                assertEquals(str(w["channel"]), m.channel, "finder $i channel")
                assertClose(m.level, num(w["level"]), 1e-9, "finder $i level")
                assertClose(m.size, num(w["size"]), 1e-9, "finder $i size")
            }
            val sugg = PointFinder.suggestions(map = map, overrides = emptyMap(), hdr = hdr, grid = grid)
            for ((pid, v) in dict(c["suggest"])) {
                assertEquals(num(v)?.toInt(), sugg[pid], "finder $i suggestion $pid")
            }
        }
    }

    @Test
    fun testPointForLevelMatchesPython() {
        val f = dict(Fixture.load("finder"))
        for (item in list(f["point_for_level"])) {
            val c = dict(item)
            val pairs = list(c["pairs"]).map { p ->
                val d = dict(p)
                FinderPoint(point = num(d["point"])!!.toInt(), channel = "R", level = num(d["level"])!!, size = 1.0)
            }
            val got = PointFinder.pointForLevel(pairs, level = num(c["L"])!!, grid = num(c["grid"])!!.toInt())
            assertEquals(num(c["out"])?.toInt(), got, "L ${num(c["L"])!!} grid ${num(c["grid"])!!}")
        }
    }

    @Test
    fun testOverridesWin() {
        val map = listOf(FinderPoint(point = 20, channel = "R", level = 30.0, size = 6.0),
            FinderPoint(point = 40, channel = "B", level = 50.0, size = 4.0))
        val s = PointFinder.suggestions(map = map, overrides = mapOf("G50" to 45), hdr = false, grid = 5)
        assertEquals(45, s["G50"])
    }
}
