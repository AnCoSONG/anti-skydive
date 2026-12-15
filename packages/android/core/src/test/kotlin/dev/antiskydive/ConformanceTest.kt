package dev.antiskydive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** The conformance vectors of `docs/guide/contract.md`, verbatim. */
class ConformanceTest {
    private fun click(t: Double, x: Double? = null, y: Double? = null, pointerType: String? = null) =
        InputSample(InputKind.CLICK, t, x, y, pointerType)

    @Test
    fun `clicks at 0, 10, 20, 30 with minInterval detect on the 4th with speedup about 40`() {
        val a = SkydiveAnalyzer(AnalyzerOptions(detectors = listOf(Detectors.minInterval())))
        val res = listOf(0.0, 10.0, 20.0, 30.0).map { a.feed(click(it)) }
        assertNull(res[0]); assertNull(res[1]); assertNull(res[2])
        assertNotNull(res[3])
        val err = res[3]!!
        assertEquals("minInterval", err.detector)
        assertEquals(40.0, err.speedup!!, 0.5)
    }

    @Test
    fun `clicks every 300 ms with timingRegularity detect on the 9th`() {
        val a = SkydiveAnalyzer(AnalyzerOptions(detectors = listOf(Detectors.timingRegularity())))
        val res = (0..8).map { a.feed(click(it * 300.0)) }
        res.take(8).forEach(::assertNull)
        assertEquals("timingRegularity", res[8]?.detector)
    }

    @Test
    fun `human double clicks with minInterval are not detected`() {
        val a = SkydiveAnalyzer(AnalyzerOptions(detectors = listOf(Detectors.minInterval())))
        for (t in listOf(0.0, 45.0, 700.0, 1300.0, 1345.0, 2100.0)) assertNull(a.feed(click(t)))
    }

    @Test
    fun `mouse teleport is detected and touch is exempt`() {
        val mouse = SkydiveAnalyzer(AnalyzerOptions(detectors = listOf(Detectors.pointerTeleport())))
        mouse.feed(InputSample(InputKind.POINTER_MOVE, 0.0, 10.0, 10.0, PointerType.MOUSE))
        assertEquals("pointerTeleport", mouse.feed(click(5.0, 800.0, 500.0, PointerType.MOUSE))?.detector)

        val touch = SkydiveAnalyzer(AnalyzerOptions(detectors = listOf(Detectors.pointerTeleport())))
        touch.feed(InputSample(InputKind.POINTER_MOVE, 0.0, 10.0, 10.0, PointerType.TOUCH))
        assertNull(touch.feed(click(5.0, 800.0, 500.0, PointerType.TOUCH)))
    }

    @Test
    fun `6 clicks in 500 ms with rateWindow max 5 detect on the 6th only`() {
        val a = SkydiveAnalyzer(
            AnalyzerOptions(detectors = listOf(Detectors.rateWindow(maxEvents = mapOf(InputKind.CLICK to 5)))),
        )
        val res = listOf(0.0, 100.0, 200.0, 300.0, 400.0, 500.0).map { a.feed(click(it)) }
        res.take(5).forEach(::assertNull)
        assertEquals("rateWindow", res[5]?.detector)
    }
}
