package dev.antiskydive

import org.junit.Assert.assertTrue
import org.junit.Test

/** Coarse overhead guard: a realistic mixed stream must stay far below a frame budget per sample. */
class PerformanceTest {
    @Test
    fun `per-sample cost stays in the microsecond range`() {
        val stream = Sim.humanSession(200, 11)
        val analyzer = SkydiveAnalyzer()
        repeat(3) { stream.forEach(analyzer::feed); analyzer.reset() }

        val start = System.nanoTime()
        stream.forEach(analyzer::feed)
        val perSampleUs = (System.nanoTime() - start) / 1000.0 / stream.size

        val taps = Sim.humanTapSession(500, 5)
        val tapAnalyzer = SkydiveAnalyzer()
        taps.forEach(tapAnalyzer::feed)
        tapAnalyzer.reset()
        val tapStart = System.nanoTime()
        taps.forEach(tapAnalyzer::feed)
        val perTapUs = (System.nanoTime() - tapStart) / 1000.0 / taps.size

        println("anti-skydive core: %.1f µs/sample (mouse stream, %d samples), %.1f µs/sample (touch stream)"
            .format(perSampleUs, stream.size, perTapUs))
        assertTrue("too slow: $perSampleUs µs", perSampleUs < 500)
    }
}
