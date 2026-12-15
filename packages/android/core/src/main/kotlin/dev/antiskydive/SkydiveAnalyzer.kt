package dev.antiskydive

/**
 * Options of the pure detection engine.
 *
 * @property detectors detection strategies; `null` uses [Detectors.defaults].
 * @property extraDetectors appended to the defaults (ignored when [detectors] is set).
 * @property threshold a finding fires when `score >= threshold`.
 * @property historySize max samples kept in memory.
 * @property historyMs samples older than this (ms, relative to the newest sample) are dropped.
 * @property source label copied to raised errors.
 * @property maxSpeedup max sustained multiple of typical human speed; every default speed threshold
 *   derives from it (`baseline / maxSpeedup`). Ignored when [detectors] is set: pass it to each
 *   detector instead.
 * @property baselineMs per-kind human baselines (ms) overriding [Detectors.HUMAN_BASELINE_MS].
 */
public data class AnalyzerOptions @JvmOverloads constructor(
    val detectors: List<Detector>? = null,
    val extraDetectors: List<Detector> = emptyList(),
    val threshold: Double = 0.8,
    val historySize: Int = 512,
    val historyMs: Double = 10_000.0,
    val source: String? = null,
    val maxSpeedup: Double = Detectors.DEFAULT_MAX_SPEEDUP,
    val baselineMs: Map<InputKind, Double> = emptyMap(),
)

/**
 * Platform-independent detection engine (Web: `createAnalyzer`). It never touches Android
 * APIs, so it runs on the JVM, in unit tests and on any thread.
 *
 * All methods are thread-safe: calls are serialized on an internal lock, and detectors are
 * invoked under that lock.
 */
public class SkydiveAnalyzer @JvmOverloads constructor(options: AnalyzerOptions = AnalyzerOptions()) {
    /** The active detectors, in evaluation order. */
    public val detectors: List<Detector> =
        (options.detectors ?: (Detectors.defaults(options.maxSpeedup, options.baselineMs) + options.extraDetectors)).toList()

    /** The speed limit the default detectors were built with. */
    public val maxSpeedup: Double = options.maxSpeedup

    /** Score at or above which a finding fires. */
    public val threshold: Double = options.threshold

    private val historySize = options.historySize.coerceAtLeast(1)
    private val historyMs = options.historyMs
    private val source = options.source
    private val lock = Any()
    private val history = ArrayDeque<InputSample>()

    /**
     * Feeds one sample. Returns an error (never thrown) when the sample is superhuman,
     * otherwise `null`.
     */
    public fun feed(sample: InputSample): SkydiveDetectedException? {
        val hits = inspect(sample).filter { it.score >= threshold }
        return if (hits.isEmpty()) null else SkydiveDetectedException(hits, sample, source)
    }

    /** Records [sample] and returns all findings for it, including those below [threshold]. */
    public fun inspect(sample: InputSample): List<Finding> = synchronized(lock) {
        push(sample)
        val ctx = Context(sample.t, history.toList())
        val findings = ArrayList<Finding>(2)
        for (d in detectors) {
            val kinds = d.kinds
            if (kinds != null && sample.kind !in kinds) continue
            d.inspect(sample, ctx)?.let(findings::add)
        }
        findings
    }

    /** Clears history and resets every detector. */
    public fun reset(): Unit = synchronized(lock) {
        history.clear()
        for (d in detectors) d.reset()
    }

    private fun push(sample: InputSample) {
        history.addLast(sample)
        val cutoff = sample.t - historyMs
        while (history.isNotEmpty() && history.first().t < cutoff) history.removeFirst()
        while (history.size > historySize) history.removeFirst()
    }

    private class Context(override val now: Double, private val all: List<InputSample>) : DetectionContext {
        private val byKind = HashMap<InputKind, List<InputSample>>(4)

        override fun history(): List<InputSample> = all

        override fun history(kind: InputKind): List<InputSample> =
            byKind.getOrPut(kind) { all.filter { it.kind == kind } }

        override fun history(kinds: Collection<InputKind>): List<InputSample> = all.filter { it.kind in kinds }
    }
}
