package dev.antiskydive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Port of `packages/core/test/detectors.test.ts` plus Android-specific cases. */
class DetectorsTest {
    private fun run(samples: List<InputSample>, options: AnalyzerOptions = AnalyzerOptions()): List<SkydiveDetectedException> {
        val a = SkydiveAnalyzer(options)
        return samples.mapNotNull { a.feed(it) }
    }

    private fun only(vararg d: Detector) = SkydiveAnalyzer(AnalyzerOptions(detectors = d.toList()))

    @Test
    fun `default detectors never flag a simulated human across many seeds`() {
        for (seed in 1..25) assertEquals("seed $seed", 0, run(Sim.humanSession(40, seed)).size)
    }

    @Test
    fun `default detectors never flag a simulated phone user`() {
        for (seed in 1..25) assertEquals("seed $seed", 0, run(Sim.humanTapSession(40, seed)).size)
    }

    @Test
    fun `default detectors flag a 26x skydive session`() {
        val errors = run(Sim.skydiveSession(30))
        assertTrue(errors.isNotEmpty())
        assertEquals("pointerTeleport", errors[0].detector)
        assertTrue(errors.any { (it.speedup ?: 0.0) > 20 })
    }

    @Test
    fun `default detectors flag a 26x tapping agent on a touchscreen`() {
        val a = SkydiveAnalyzer()
        var t = 1000.0
        val errors = (0 until 30).mapNotNull { i ->
            val x = (i * 137 % 900).toDouble()
            a.feed(InputSample(InputKind.TOUCH, t, x, 300.0, PointerType.TOUCH)).also { t += 5 }
                ?: a.feed(InputSample(InputKind.CLICK, t, x, 300.0, PointerType.TOUCH)).also { t += 10 }
        }
        assertTrue(errors.isNotEmpty())
        assertTrue(errors.any { (it.speedup ?: 0.0) > 20 })
    }

    @Test
    fun `rateWindow fires when more than maxEvents happen within the window`() {
        val a = only(Detectors.rateWindow(1000.0, mapOf(InputKind.CLICK to 5)))
        val res = listOf(0.0, 100.0, 200.0, 300.0, 400.0, 500.0).map { a.feed(InputSample(InputKind.CLICK, it)) }
        assertTrue(res.take(5).all { it == null })
        assertEquals("rateWindow", res[5]?.detector)
        assertEquals("6 click events in 1000ms (max 5)", res[5]?.reason)
    }

    @Test
    fun `rateWindow ignores kinds without a limit`() {
        val a = only(Detectors.rateWindow())
        for (t in 0 until 200) assertNull(a.feed(InputSample(InputKind.POINTER_MOVE, t.toDouble())))
    }

    @Test
    fun `rateWindow default limit applies to kinds without an entry`() {
        val a = only(Detectors.rateWindow(defaultMaxEvents = 2))
        assertNull(a.feed(InputSample(InputKind.CUSTOM, 0.0)))
        assertNull(a.feed(InputSample(InputKind.CUSTOM, 1.0)))
        assertEquals("rateWindow", a.feed(InputSample(InputKind.CUSTOM, 2.0))?.detector)
    }

    @Test
    fun `minInterval requires N consecutive too-fast intervals`() {
        val a = only(Detectors.minInterval(consecutive = 3))
        assertNull(a.feed(InputSample(InputKind.CLICK, 0.0)))
        assertNull(a.feed(InputSample(InputKind.CLICK, 10.0)))
        assertNull(a.feed(InputSample(InputKind.CLICK, 20.0)))
        val err = a.feed(InputSample(InputKind.CLICK, 30.0))!!
        assertEquals("minInterval", err.detector)
        assertEquals(40.0, err.speedup!!, 0.5)
        assertEquals("3 consecutive click intervals below 60ms (median 10.0ms)", err.reason)
        assertEquals(0.85 + (1 - 10.0 / 60) * 0.15, err.score, 1e-9)
    }

    @Test
    fun `minInterval supports per-kind overrides`() {
        val a = only(Detectors.minInterval(mapOf(InputKind.KEY_DOWN to 100.0), consecutive = 2))
        a.feed(InputSample(InputKind.KEY_DOWN, 0.0))
        a.feed(InputSample(InputKind.KEY_DOWN, 80.0))
        assertEquals("minInterval", a.feed(InputSample(InputKind.KEY_DOWN, 160.0))?.detector)
    }

    @Test
    fun `timingRegularity accepts natural jitter`() {
        val a = only(Detectors.timingRegularity())
        for (t in listOf(0, 310, 590, 1010, 1260, 1700, 1950, 2400, 2610, 3100)) {
            assertNull(a.feed(InputSample(InputKind.CLICK, t.toDouble())))
        }
    }

    @Test
    fun `timingRegularity ignores kinds outside its set`() {
        val a = only(Detectors.timingRegularity())
        for (i in 0..20) assertNull(a.feed(InputSample(InputKind.NAVIGATION, i * 300.0)))
    }

    @Test
    fun `pointerTeleport accepts a fast but continuous human flick`() {
        val a = only(Detectors.pointerTeleport())
        a.feed(InputSample(InputKind.POINTER_MOVE, 0.0, 0.0, 0.0, PointerType.MOUSE))
        a.feed(InputSample(InputKind.POINTER_MOVE, 100.0, 400.0, 0.0, PointerType.MOUSE))
        assertNull(a.feed(InputSample(InputKind.CLICK, 200.0, 405.0, 2.0, PointerType.MOUSE)))
    }

    @Test
    fun `pointerTeleport exempts pen`() {
        val a = only(Detectors.pointerTeleport())
        a.feed(InputSample(InputKind.POINTER_MOVE, 0.0, 10.0, 10.0, PointerType.MOUSE))
        assertNull(a.feed(InputSample(InputKind.CLICK, 5.0, 800.0, 500.0, PointerType.PEN)))
    }

    @Test
    fun `pointerPath flags perfectly linear constant-speed paths`() {
        val a = only(Detectors.pointerPath())
        var err: SkydiveDetectedException? = null
        for (i in 0 until 10) {
            err = a.feed(InputSample(InputKind.POINTER_MOVE, i * 16.0, i * 20.0, i * 10.0, PointerType.MOUSE))
        }
        assertEquals("pointerPath", err?.detector)
        assertEquals(0.85, err!!.score, 0.0)
    }

    @Test
    fun `pointerPath ignores touch moves`() {
        val a = only(Detectors.pointerPath())
        for (i in 0 until 20) {
            assertNull(a.feed(InputSample(InputKind.POINTER_MOVE, i * 16.0, i * 20.0, i * 10.0, PointerType.TOUCH)))
        }
    }

    @Test
    fun `syntheticEvents flags untrusted events only and lists Android signals`() {
        val a = only(Detectors.syntheticEvents())
        assertNull(a.feed(InputSample(InputKind.CLICK, 0.0, trusted = true)))
        assertNull(a.feed(InputSample(InputKind.CLICK, 0.5)))
        val err = a.feed(
            InputSample(InputKind.CLICK, 1.0, trusted = false, signals = setOf("virtual-device", "unknown-tool")),
        )!!
        assertEquals("syntheticEvents", err.detector)
        assertEquals(listOf("unknown-tool", "virtual-device"), err.findings[0].details["signals"])
    }

    @Test
    fun `analyzer honours threshold`() {
        val a = SkydiveAnalyzer(AnalyzerOptions(detectors = listOf(Detectors.syntheticEvents()), threshold = 1.01))
        assertNull(a.feed(InputSample(InputKind.CLICK, 0.0, trusted = false)))
        assertEquals(1, a.inspect(InputSample(InputKind.CLICK, 1.0, trusted = false)).size)
    }

    @Test
    fun `analyzer supports custom detectors`() {
        val noPaste = Detector("noPaste", setOf(InputKind.CUSTOM)) { s, _ ->
            if (s.target == "paste") Finding("noPaste", "pasted", 0.9) else null
        }
        val a = SkydiveAnalyzer(AnalyzerOptions(extraDetectors = listOf(noPaste)))
        assertEquals(6, a.detectors.size)
        assertEquals("noPaste", a.feed(InputSample(InputKind.CUSTOM, 0.0, target = "paste"))?.detector)
    }

    @Test
    fun `analyzer bounds history by size and age and supports reset`() {
        val bySize = SkydiveAnalyzer(AnalyzerOptions(detectors = listOf(Detectors.minInterval()), historySize = 2))
        for (i in 0 until 10) assertNull(bySize.feed(InputSample(InputKind.CLICK, i.toDouble())))

        var seen = 0
        val probe = Detector("probe") { _, ctx -> seen = ctx.history().size; null }
        val byAge = SkydiveAnalyzer(AnalyzerOptions(detectors = listOf(probe), historyMs = 100.0))
        byAge.feed(InputSample(InputKind.CLICK, 0.0))
        byAge.feed(InputSample(InputKind.CLICK, 50.0))
        assertEquals(2, seen)
        byAge.feed(InputSample(InputKind.CLICK, 140.0))
        assertEquals(2, seen)
        byAge.feed(InputSample(InputKind.CLICK, 260.0))
        assertEquals(1, seen)
        byAge.reset()
        byAge.feed(InputSample(InputKind.CLICK, 300.0))
        assertEquals(1, seen)
    }

    @Test
    fun `stats match the web implementation`() {
        assertEquals(listOf(10.0, 20.0), Stats.intervals(listOf(0.0, 10.0, 30.0)))
        assertEquals(2.5, Stats.median(listOf(4.0, 1.0, 2.0, 3.0)), 0.0)
        assertEquals(0.0, Stats.timingEntropy(listOf(300.0, 301.0, 305.0)), 0.0)
        assertEquals(1.0, Stats.timingEntropy(listOf(300.0, 320.0)), 1e-12)
        assertEquals(1.0, Stats.pointLineDistance(5.0, 1.0, 0.0, 0.0, 10.0, 0.0), 1e-12)
        assertEquals(0.0, Stats.coefficientOfVariation(listOf(5.0)), 0.0)
    }

    @Test
    fun `simulator prng matches the web mulberry32 output`() {
        val r = Sim.rng(42)
        // First values of mulberry32(42) as produced by packages/core/test/sim.ts.
        assertEquals(0.6011037519201636, r(), 1e-15)
        assertEquals(0.44829055899754167, r(), 1e-15)
    }
}
