package dev.antiskydive

import dev.antiskydive.Stats.clamp01
import dev.antiskydive.Stats.coefficientOfVariation
import dev.antiskydive.Stats.distance
import dev.antiskydive.Stats.intervals
import dev.antiskydive.Stats.median
import dev.antiskydive.Stats.pointLineDistance
import dev.antiskydive.Stats.timingEntropy

/**
 * The built-in detectors. Names, defaults and scoring formulas are identical to the Web core
 * (`packages/core/src/detectors.ts`) and the cross-platform contract.
 *
 * Per-kind tables accept a `default...` fallback for kinds without an explicit entry, like the
 * `default` key of the Web `PerKind` tables.
 */
public object Detectors {
    /** Typical human interval (ms) between two operations of a kind; used for `speedup`. */
    @JvmField
    public val HUMAN_BASELINE_MS: Map<InputKind, Double> = mapOf(
        InputKind.CLICK to 400.0,
        InputKind.POINTER_DOWN to 400.0,
        InputKind.TOUCH to 400.0,
        InputKind.KEY_DOWN to 180.0,
        InputKind.INPUT to 180.0,
        InputKind.SUBMIT to 3000.0,
        InputKind.NAVIGATION to 1500.0,
    )

    /** Baseline for kinds missing from [HUMAN_BASELINE_MS]. */
    public const val DEFAULT_HUMAN_BASELINE_MS: Double = 400.0

    /** Default `maxEvents` per 1 s window for [rateWindow]. */
    @JvmField
    public val DEFAULT_MAX_EVENTS: Map<InputKind, Int> = mapOf(
        InputKind.CLICK to 15,
        InputKind.POINTER_DOWN to 15,
        InputKind.TOUCH to 15,
        InputKind.KEY_DOWN to 25,
        InputKind.INPUT to 30,
        InputKind.SUBMIT to 2,
        InputKind.NAVIGATION to 4,
    )

    /** Default minimum human interval (ms) for [minInterval]. */
    @JvmField
    public val DEFAULT_MIN_INTERVAL_MS: Map<InputKind, Double> = mapOf(
        InputKind.CLICK to 60.0,
        InputKind.POINTER_DOWN to 60.0,
        InputKind.TOUCH to 60.0,
        InputKind.KEY_DOWN to 25.0,
        InputKind.INPUT to 20.0,
        InputKind.SUBMIT to 400.0,
        InputKind.NAVIGATION to 250.0,
    )

    /** Default kinds analysed by [timingRegularity]: discrete operations. */
    @JvmField
    public val DISCRETE_KINDS: Set<InputKind> =
        setOf(InputKind.CLICK, InputKind.POINTER_DOWN, InputKind.TOUCH, InputKind.KEY_DOWN)

    /** Estimated multiple of human speed for an observed interval of [observedMs]. */
    @JvmStatic
    public fun speedupFor(kind: InputKind, observedMs: Double): Double {
        val base = HUMAN_BASELINE_MS[kind] ?: DEFAULT_HUMAN_BASELINE_MS
        return base / maxOf(observedMs, 1.0)
    }

    /**
     * Too many operations of the same kind inside a sliding window.
     *
     * Fires when `count > max` with `score = clamp01(0.8 + (count / max - 1) * 0.4)`.
     *
     * @param windowMs sliding window size in ms.
     * @param maxEvents max operations per window, per kind; merged over [DEFAULT_MAX_EVENTS].
     * @param defaultMaxEvents limit for kinds without an entry; `null` ignores those kinds.
     */
    @JvmStatic
    @JvmOverloads
    public fun rateWindow(
        windowMs: Double = 1000.0,
        maxEvents: Map<InputKind, Int> = emptyMap(),
        defaultMaxEvents: Int? = null,
    ): Detector {
        val table = DEFAULT_MAX_EVENTS + maxEvents
        return Detector("rateWindow") { sample, ctx ->
            val max = table[sample.kind] ?: defaultMaxEvents ?: return@Detector null
            val hist = ctx.history(sample.kind)
            var count = 0
            for (s in hist) if (s.t > sample.t - windowMs) count++
            if (count <= max) return@Detector null
            val observed = windowMs / count
            Finding(
                detector = "rateWindow",
                reason = "$count ${sample.kind.wire} events in ${windowMs.js()}ms (max $max)",
                score = clamp01(0.8 + (count.toDouble() / max - 1) * 0.4),
                speedup = speedupFor(sample.kind, observed),
                details = mapOf("count" to count, "max" to max, "windowMs" to windowMs),
            )
        }
    }

    /**
     * Consecutive operations arriving faster than any human can produce them.
     *
     * Fires when the last [consecutive] intervals of a kind are **all** `< minMs`, with
     * `score = clamp01(0.85 + (1 - median / min) * 0.15)` and `speedup = baseline / median`.
     *
     * @param minMs minimum plausible human interval per kind; merged over [DEFAULT_MIN_INTERVAL_MS].
     * @param consecutive number of consecutive too-fast intervals required (at least 1).
     * @param defaultMinMs minimum for kinds without an entry; `null` ignores those kinds.
     */
    @JvmStatic
    @JvmOverloads
    public fun minInterval(
        minMs: Map<InputKind, Double> = emptyMap(),
        consecutive: Int = 3,
        defaultMinMs: Double? = null,
    ): Detector {
        val table = DEFAULT_MIN_INTERVAL_MS + minMs
        val n = maxOf(1, consecutive)
        return Detector("minInterval") { sample, ctx ->
            val min = table[sample.kind] ?: defaultMinMs ?: return@Detector null
            val hist = ctx.history(sample.kind)
            if (hist.size < n + 1) return@Detector null
            val gaps = intervals(hist.subList(hist.size - (n + 1), hist.size).map { it.t })
            if (!gaps.all { it < min }) return@Detector null
            val med = median(gaps)
            Finding(
                detector = "minInterval",
                reason = "$n consecutive ${sample.kind.wire} intervals below ${min.js()}ms (median ${med.toFixed(1)}ms)",
                score = clamp01(0.85 + (1 - med / min) * 0.15),
                speedup = speedupFor(sample.kind, med),
                details = mapOf("intervals" to gaps, "minMs" to min),
            )
        }
    }

    /**
     * Perfectly regular intervals: humans are never metronomes.
     *
     * Looks at the last [samples] intervals (all `<= maxGapMs`) and fires when the coefficient of
     * variation is `<= maxCv` **and** the 10 ms-bin Shannon entropy is `<= minEntropy` bits.
     */
    @JvmStatic
    @JvmOverloads
    public fun timingRegularity(
        kinds: Set<InputKind> = DISCRETE_KINDS,
        samples: Int = 8,
        maxGapMs: Double = 2000.0,
        maxCv: Double = 0.06,
        minEntropy: Double = 0.5,
    ): Detector = Detector("timingRegularity", kinds) { sample, ctx ->
        val hist = ctx.history(sample.kind)
        if (hist.size < samples + 1) return@Detector null
        val gaps = intervals(hist.subList(hist.size - (samples + 1), hist.size).map { it.t })
        if (gaps.any { it > maxGapMs }) return@Detector null
        val cv = coefficientOfVariation(gaps)
        val entropy = timingEntropy(gaps)
        if (cv > maxCv || entropy > minEntropy) return@Detector null
        Finding(
            detector = "timingRegularity",
            reason = "$samples ${sample.kind.wire} intervals with variation ${(cv * 100).toFixed(1)}% " +
                "(humans > ${(maxCv * 100).toFixed(0)}%)",
            score = clamp01(0.8 + (1 - cv / maxCv) * 0.2),
            speedup = speedupFor(sample.kind, median(gaps)),
            details = mapOf("cv" to cv, "entropy" to entropy, "intervals" to gaps),
        )
    }

    /**
     * A click/press lands far away from the last known pointer position with no movement in
     * between: the pointer "teleported". Touch and pen input are exempt (fingers legitimately
     * teleport), so on phones this only applies to mouse input.
     */
    @JvmStatic
    @JvmOverloads
    public fun pointerTeleport(maxSpeedPxPerMs: Double = 8.0, minDistancePx: Double = 40.0): Detector =
        Detector("pointerTeleport", setOf(InputKind.CLICK, InputKind.POINTER_DOWN)) { sample, ctx ->
            val sx = sample.x ?: return@Detector null
            val sy = sample.y ?: return@Detector null
            if (sample.pointerType == PointerType.TOUCH || sample.pointerType == PointerType.PEN) return@Detector null
            val hist = ctx.history(TELEPORT_KINDS)
            var prev: InputSample? = null
            for (i in hist.size - 2 downTo 0) {
                val s = hist[i]
                if (s.x != null && s.y != null && s.pointerType != PointerType.TOUCH) {
                    prev = s
                    break
                }
            }
            val p = prev ?: return@Detector null
            val d = distance(p.x!!, p.y!!, sx, sy)
            if (d < minDistancePx) return@Detector null
            val dt = maxOf(sample.t - p.t, 0.5)
            val speed = d / dt
            if (speed <= maxSpeedPxPerMs) return@Detector null
            Finding(
                detector = "pointerTeleport",
                reason = "pointer jumped ${d.toFixed(0)}px in ${dt.toFixed(1)}ms without moving (${speed.toFixed(1)} px/ms)",
                score = clamp01(0.85 + (speed / maxSpeedPxPerMs - 1) * 0.05),
                details = mapOf("distance" to d, "dt" to dt, "speed" to speed),
            )
        }

    /** Perfectly straight pointer paths at perfectly constant velocity (linear interpolation). */
    @JvmStatic
    @JvmOverloads
    public fun pointerPath(
        samples: Int = 10,
        maxDeviationPx: Double = 0.75,
        maxVelocityCv: Double = 0.05,
        minLengthPx: Double = 80.0,
    ): Detector = Detector("pointerPath", setOf(InputKind.POINTER_MOVE)) { _, ctx ->
        val moves = ctx.history(InputKind.POINTER_MOVE)
            .filter { it.x != null && it.y != null && it.pointerType != PointerType.TOUCH }
            .takeLast(samples)
        if (moves.size < samples || moves.isEmpty()) return@Detector null
        val a = moves.first()
        val b = moves.last()
        val len = distance(a.x!!, a.y!!, b.x!!, b.y!!)
        if (len < minLengthPx) return@Detector null
        var maxSeen = 0.0
        val velocities = ArrayList<Double>(moves.size - 1)
        for (i in 1 until moves.size) {
            val p = moves[i]
            val q = moves[i - 1]
            maxSeen = maxOf(maxSeen, pointLineDistance(p.x!!, p.y!!, a.x!!, a.y!!, b.x!!, b.y!!))
            velocities.add(distance(q.x!!, q.y!!, p.x!!, p.y!!) / maxOf(p.t - q.t, 0.5))
        }
        val vcv = coefficientOfVariation(velocities)
        if (maxSeen > maxDeviationPx || vcv > maxVelocityCv) return@Detector null
        Finding(
            detector = "pointerPath",
            reason = "pointer moved ${len.toFixed(0)}px in a perfect line (max deviation ${maxSeen.toFixed(2)}px) at constant speed",
            score = 0.85,
            details = mapOf("length" to len, "deviation" to maxSeen, "velocityCv" to vcv),
        )
    }

    /**
     * Synthetic / injected events (`trusted == false`) score 1. Opt-in: instrumentation tests and
     * `adb shell input` also produce these. On Android the finding lists the injection signals.
     */
    @JvmStatic
    public fun syntheticEvents(): Detector = Detector("syntheticEvents") { sample, _ ->
        if (sample.trusted != false) return@Detector null
        Finding(
            detector = "syntheticEvents",
            reason = "untrusted (script-dispatched) ${sample.kind.wire} event",
            score = 1.0,
            details = if (sample.signals.isEmpty()) emptyMap() else mapOf("signals" to sample.signals.sorted()),
        )
    }

    /** The detectors used when none are passed explicitly. */
    @JvmStatic
    public fun defaults(): List<Detector> =
        listOf(rateWindow(), minInterval(), timingRegularity(), pointerTeleport(), pointerPath())

    private val TELEPORT_KINDS: Set<InputKind> =
        setOf(InputKind.POINTER_MOVE, InputKind.POINTER_DOWN, InputKind.CLICK)
}
