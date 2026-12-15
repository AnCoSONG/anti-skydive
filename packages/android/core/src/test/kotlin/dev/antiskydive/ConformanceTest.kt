package dev.antiskydive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The conformance vectors of `docs/guide/contract.md`, verbatim. */
class ConformanceTest {
    private fun click(t: Double, x: Double? = null, y: Double? = null, pointerType: String? = null) =
        InputSample(InputKind.CLICK, t, x, y, pointerType)

    private fun move(t: Double, x: Double, y: Double, pointerType: String = PointerType.MOUSE) =
        InputSample(InputKind.POINTER_MOVE, t, x, y, pointerType)

    private fun only(vararg d: Detector) = SkydiveAnalyzer(AnalyzerOptions(detectors = d.toList()))

    @Test
    fun `1 clicks without coordinates at 0-40 step 10 with minInterval detect on the 5th with speedup about 40`() {
        val a = only(Detectors.minInterval())
        val res = listOf(0.0, 10.0, 20.0, 30.0, 40.0).map { a.feed(click(it)) }
        res.take(4).forEach(::assertNull)
        assertNotNull(res[4])
        val err = res[4]!!
        assertEquals("minInterval", err.detector)
        assertEquals(40.0, err.speedup!!, 0.5)
    }

    @Test
    fun `2 keys every 100 ms pass at 3x, detect at maxSpeedup 1_5, keys every 50 ms detect`() {
        fun keys(gap: Double) = (0 until 6).map { InputSample(InputKind.KEY_DOWN, it * gap) }
        fun detections(gap: Double, d: Detector): Int {
            val a = only(d)
            return keys(gap).count { a.feed(it) != null }
        }
        assertEquals(0, detections(100.0, Detectors.minInterval()))
        assertTrue(detections(100.0, Detectors.minInterval(maxSpeedup = 1.5)) > 0)
        assertTrue(detections(50.0, Detectors.minInterval()) > 0)
    }

    @Test
    fun `3 ten clicks on the same point every 90 ms with minInterval are not detected`() {
        val a = only(Detectors.minInterval())
        for (i in 0 until 10) assertNull(a.feed(click(i * 90.0, 100.0, 100.0)))
    }

    @Test
    fun `4 fittsLaw detects far mouse clicks every 120 ms on the 3rd and passes them every 450 ms`() {
        val pts = listOf(50.0 to 50.0, 600.0 to 400.0, 50.0 to 400.0, 600.0 to 50.0)
        val fast = only(Detectors.fittsLaw())
        val res = pts.mapIndexed { i, (x, y) -> fast.feed(click(i * 120.0, x, y, PointerType.MOUSE)) }
        assertNull(res[1])
        assertEquals("fittsLaw", res[2]?.detector)

        val human = only(Detectors.fittsLaw())
        pts.forEachIndexed { i, (x, y) -> assertNull(human.feed(click(i * 450.0, x, y))) }
    }

    @Test
    fun `5 clicks every 300 ms with timingRegularity detect on the 9th`() {
        val a = only(Detectors.timingRegularity())
        val res = (0..8).map { a.feed(click(it * 300.0)) }
        res.take(8).forEach(::assertNull)
        assertEquals("timingRegularity", res[8]?.detector)
    }

    @Test
    fun `6 mouse teleport is detected and touch is exempt`() {
        val mouse = only(Detectors.pointerTeleport())
        mouse.feed(move(0.0, 10.0, 10.0))
        assertEquals("pointerTeleport", mouse.feed(click(5.0, 800.0, 500.0, PointerType.MOUSE))?.detector)

        val touch = only(Detectors.pointerTeleport())
        touch.feed(move(0.0, 10.0, 10.0, PointerType.TOUCH))
        assertNull(touch.feed(click(5.0, 800.0, 500.0, PointerType.TOUCH)))
    }

    @Test
    fun `7 pointerTeleport fires on the second single-event jump only`() {
        val a = only(Detectors.pointerTeleport())
        assertNull(a.feed(move(0.0, 10.0, 10.0)))
        assertNull(a.feed(move(500.0, 500.0, 300.0)))
        assertNull(a.feed(click(520.0, 500.0, 300.0, PointerType.MOUSE)))
        val err = a.feed(move(1100.0, 60.0, 420.0))
        assertEquals("pointerTeleport", err?.detector)
        assertEquals(0.88, err!!.score, 0.0)
    }

    @Test
    fun `8 six clicks in 500 ms with rateWindow 1000 ms max 5 detect on the 6th only`() {
        val a = only(Detectors.rateWindow(windowMs = 1000.0, maxEvents = mapOf(InputKind.CLICK to 5)))
        val res = listOf(0.0, 100.0, 200.0, 300.0, 400.0, 500.0).map { a.feed(click(it)) }
        res.take(5).forEach(::assertNull)
        assertEquals("rateWindow", res[5]?.detector)
    }
}
