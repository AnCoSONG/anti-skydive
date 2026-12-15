package dev.antiskydive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        val a = only(Detectors.rateWindow(windowMs = 1000.0, maxEvents = mapOf(InputKind.CLICK to 5)))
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
    fun `minInterval requires N consecutive too-fast intervals (default 4)`() {
        val a = only(Detectors.minInterval())
        for (t in listOf(0.0, 10.0, 20.0, 30.0)) assertNull(a.feed(InputSample(InputKind.CLICK, t)))
        val err = a.feed(InputSample(InputKind.CLICK, 40.0))!!
        assertEquals("minInterval", err.detector)
        assertEquals(40.0, err.speedup!!, 0.5)
        assertEquals("4 consecutive click intervals below 133ms (median 10.0ms)", err.reason)
        assertEquals(0.85 + (1 - 10.0 / (400.0 / 3)) * 0.15, err.score, 1e-9)
        assertEquals(3.0, err.findings[0].details["maxSpeedup"])
    }

    @Test
    fun `minInterval derives its limit from maxSpeedup and baselineMs`() {
        fun fires(gap: Double, d: Detector): Boolean {
            val a = only(d)
            return (0 until 6).any { a.feed(InputSample(InputKind.CLICK, it * gap)) != null }
        }
        // 400 / 3 = 133.3 ms
        assertTrue(fires(130.0, Detectors.minInterval()))
        assertFalse(fires(140.0, Detectors.minInterval()))
        // 400 / 2 = 200 ms
        assertTrue(fires(190.0, Detectors.minInterval(maxSpeedup = 2.0)))
        // 900 / 3 = 300 ms
        assertTrue(fires(290.0, Detectors.minInterval(baselineMs = mapOf(InputKind.CLICK to 900.0))))
    }

    @Test
    fun `minInterval exempts pointer repeats on the same spot but not keys`() {
        val taps = only(Detectors.minInterval())
        for (i in 0 until 10) {
            assertNull(taps.feed(InputSample(InputKind.TOUCH, i * 20.0, 100.0 + i % 3 * 10, 100.0, PointerType.TOUCH)))
        }
        val spread = only(Detectors.minInterval())
        val res = (0 until 6).map { spread.feed(InputSample(InputKind.TOUCH, it * 20.0, it * 30.0, 100.0)) }
        assertEquals("minInterval", res[4]?.detector)
        val noExemption = only(Detectors.minInterval(sameSpotPx = 0.0))
        val same = (0 until 6).map { noExemption.feed(InputSample(InputKind.CLICK, it * 20.0, 100.0, 100.0)) }
        assertEquals("minInterval", same[4]?.detector)
    }

    @Test
    fun `rateWindow derives limits from maxSpeedup with an absolute pointer ceiling`() {
        fun limit(kind: InputKind, d: Detector): Int {
            val a = only(d)
            var i = 0
            while (a.feed(InputSample(kind, i.toDouble())) == null) i++
            return i
        }
        assertEquals(30, limit(InputKind.CLICK, Detectors.rateWindow()))
        assertEquals(30, limit(InputKind.TOUCH, Detectors.rateWindow(maxSpeedup = 10.0)))
        assertEquals(34, limit(InputKind.KEY_DOWN, Detectors.rateWindow()))
        assertEquals(34, limit(InputKind.INPUT, Detectors.rateWindow()))
        assertEquals(2, limit(InputKind.SUBMIT, Detectors.rateWindow()))
        assertEquals(4, limit(InputKind.NAVIGATION, Detectors.rateWindow()))
        assertEquals(23, limit(InputKind.KEY_DOWN, Detectors.rateWindow(maxSpeedup = 2.0)))
        val err = only(Detectors.rateWindow()).let { a -> (0..30).map { a.feed(InputSample(InputKind.CLICK, it * 10.0)) }.last()!! }
        assertEquals("31 click events in 2000ms (max 30)", err.reason)
    }

    @Test
    fun `minInterval supports per-kind overrides`() {
        val a = only(Detectors.minInterval(minMs = mapOf(InputKind.KEY_DOWN to 100.0), consecutive = 2))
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
    fun `fittsLaw skips touch and needs a violating latest transition`() {
        val pts = listOf(50.0 to 50.0, 600.0 to 400.0, 50.0 to 400.0, 600.0 to 50.0)
        val touch = only(Detectors.fittsLaw())
        pts.forEachIndexed { i, (x, y) ->
            assertNull(touch.feed(InputSample(InputKind.CLICK, i * 120.0, x, y, PointerType.TOUCH)))
        }
        val slowLast = only(Detectors.fittsLaw())
        val times = listOf(0.0, 120.0, 240.0, 1240.0)
        val res = pts.mapIndexed { i, (x, y) -> slowLast.feed(InputSample(InputKind.CLICK, times[i], x, y, PointerType.MOUSE)) }
        assertEquals("fittsLaw", res[2]?.detector)
        assertNull(res[3])
        val fast = only(Detectors.fittsLaw())
        val err = pts.mapIndexed { i, (x, y) -> fast.feed(InputSample(InputKind.CLICK, i * 120.0, x, y, PointerType.MOUSE)) }[2]!!
        assertTrue(err.reason, err.reason.startsWith("2 click-to-click moves faster than Fitts' law allows at 3x human (~"))
        assertTrue(err.speedup!! > 3)
    }

    @Test
    fun `pointerTeleport single jump never fires and reset clears jumps`() {
        val a = only(Detectors.pointerTeleport())
        a.feed(InputSample(InputKind.POINTER_MOVE, 0.0, 10.0, 10.0, PointerType.MOUSE))
        assertNull(a.feed(InputSample(InputKind.POINTER_MOVE, 500.0, 500.0, 300.0, PointerType.MOUSE)))
        a.reset()
        a.feed(InputSample(InputKind.POINTER_MOVE, 600.0, 500.0, 300.0, PointerType.MOUSE))
        assertNull(a.feed(InputSample(InputKind.POINTER_MOVE, 1100.0, 60.0, 420.0, PointerType.MOUSE)))
        val err = a.feed(InputSample(InputKind.POINTER_MOVE, 1600.0, 500.0, 50.0, PointerType.MOUSE))!!
        assertEquals("pointer jumped 575px in a single event (2 jumps in 10s)", err.reason)
        // Jumps older than jumpWindowMs are forgotten.
        assertNull(a.feed(InputSample(InputKind.POINTER_MOVE, 20_000.0, 60.0, 420.0, PointerType.MOUSE)))
    }

    @Test
    fun `defaults follow the contract order and honour maxSpeedup`() {
        assertEquals(
            listOf("rateWindow", "minInterval", "fittsLaw", "timingRegularity", "pointerTeleport", "pointerPath"),
            SkydiveAnalyzer().detectors.map { it.name },
        )
        val keys = (0 until 8).map { InputSample(InputKind.KEY_DOWN, it * 100.0 + (it % 2) * 7) }
        assertEquals(0, run(keys).size)
        assertTrue(run(keys, AnalyzerOptions(maxSpeedup = 1.5)).isNotEmpty())
        assertEquals(1.5, SkydiveAnalyzer(AnalyzerOptions(maxSpeedup = 1.5)).maxSpeedup, 0.0)
    }

    @Test
    fun `default detectors flag a 3-5x jittered agent but not a 2x power user`() {
        for (seed in 1..25) {
            val r = Sim.rng(seed)
            fun session(minX: Double, maxX: Double): List<InputSample> {
                var t = 1000.0
                return (0 until 12).flatMap { i ->
                    val x = 60.0 + (i * 173 % 800)
                    val y = 200.0 + (i * 89 % 600)
                    val down = InputSample(InputKind.TOUCH, t, x, y, PointerType.TOUCH)
                    val up = InputSample(InputKind.CLICK, t + 30 + r() * 20, x, y, PointerType.TOUCH)
                    t += 400.0 / (minX + r() * (maxX - minX))
                    listOf(down, up)
                }
            }
            assertTrue("seed $seed", run(session(3.2, 5.0)).any { it.detector == "minInterval" })
            assertEquals("seed $seed", 0, run(session(1.5, 2.0)).size)
        }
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
        assertEquals(7, a.detectors.size)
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
