package app.tvcal.kit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReferenceFitTests {
    /** A made-up camera: XYZ -> camera RGB. */
    private val toCamera: Mat3 = listOf(listOf(1800.0, 900.0, 200.0), listOf(600.0, 3100.0, 400.0), listOf(100.0, 500.0, 2600.0))
    private val leak = Vec3(40.0, 55.0, 35.0)

    private fun samples(nits: Double, noise: Double = 0.0): List<ReferenceFit.Sample> {
        val rnd = SeededRandom(5)
        return ReferenceFit.patches.map { p ->
            val c = ColourMath.matvec(toCamera, ReferenceFit.targetXYZ(p, nits)) + leak
            ReferenceFit.Sample(p, c.map { it * (1 + noise * rnd.gauss(0.0, 1.0)) })
        }
    }

    @Test
    fun recoversTheMatrix() {
        val r = assertNotNull(ReferenceFit.fit(samples(400.0), 400.0))
        val truth = ColourMath.inverse(toCamera)
        for (i in 0 until 3) for (j in 0 until 3) assertEquals(truth[i][j], r.matrix[i][j], 1e-10)
        assertTrue(r.deMax < 1e-6)
    }

    @Test
    fun whiteReadsAsD65AtTheStatedBrightness() {
        val s = samples(500.0, noise = 0.004)
        val r = assertNotNull(ReferenceFit.fit(s, 500.0))
        val white = s.first { it.patch.id == "white" }.camera - s.first { it.patch.isBlack }.camera
        val xyz = ColourMath.matvec(r.matrix, white)
        assertEquals(500.0, xyz.y, 10.0)
        assertTrue(ColourMath.whiteDE(xyz) < 1.0)
        assertTrue(r.deAvg < 1.0)
    }

    @Test
    fun refusesReadingsWithNoColourInThem() {
        val flat = ReferenceFit.patches.map { ReferenceFit.Sample(it, Vec3(100.0, 100.0, 100.0) * (it.r + it.g + it.b + 1.0)) }
        assertNull(ReferenceFit.fit(flat, 400.0))
        assertNull(ReferenceFit.fit(samples(400.0).take(4), 400.0))
    }
}
