package dev.antiskydive

import dev.antiskydive.Stats.clamp01
import dev.antiskydive.Stats.coefficientOfVariation
import dev.antiskydive.Stats.distance
import dev.antiskydive.Stats.intervals
import dev.antiskydive.Stats.median
import dev.antiskydive.Stats.pointLineDistance
import dev.antiskydive.Stats.timingEntropy
import kotlin.math.ceil
import kotlin.math.log2
import kotlin.math.min

/**
 * The built-in detectors. Names, defaults and scoring formulas are identical to the Web core
 * (`packages/core/src/detectors.ts`) and the cross-platform contract.
 *
 * Every speed threshold derives from one option, `maxSpeedup` (default [DEFAULT_MAX_SPEEDUP] = 3):
 * input is superhuman when it is *sustained* faster than `maxSpeedup ×` a typical human doing the
 * same operation, i.e. faster than `baseline / maxSpeedup` ms per operation.
 */
public object Detectors {
    /**
     * Default speed limit. 3× leaves room for practised power users (~1.5–2× the typical cadence)
     * while catching agents long before marketing-level speeds like 26×.
     */
    public const val DEFAULT_MAX_SPEEDUP: Double = 3.0

    /**
     * Typical interval (ms) between two consecutive deliberate operations of a kind by an
     * ordinary human. Speed thresholds are `baseline / maxSpeedup`; `speedup = baseline / observed`.
     */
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

    /**
     * Physiological ceiling (operations / second) for repetitive pointer input on the same spot
     * (spam-tapping a button). Absolute: does **not** scale with `maxSpeedup`.
     */
    @JvmField
    public val PHYSIOLOGICAL_MAX_PER_SECOND: Map<InputKind, Double> = mapOf(
        InputKind.CLICK to 15.0,
        InputKind.POINTER_DOWN to 15.0,
        InputKind.TOUCH to 15.0,
    )

    /** Default kinds analysed by [timingRegularity]: discrete operations. */
    @JvmField
    public val DISCRETE_KINDS: Set<InputKind> =
        setOf(InputKind.CLICK, InputKind.POINTER_DOWN, InputKind.TOUCH, InputKind.KEY_DOWN)

    private val POINTER_KINDS = setOf(InputKind.CLICK, InputKind.POINTER_DOWN, InputKind.TOUCH)
    private val UNLIMITED_KINDS = setOf(InputKind.POINTER_MOVE, InputKind.SCROLL, InputKind.CUSTOM)

    /** Estimated multiple of human speed for an observed interval of [observedMs]. */
    @JvmStatic
    @JvmOverloads
    public fun speedupFor(
        kind: InputKind,
        observedMs: Double,
        baselineMs: Map<InputKind, Double> = HUMAN_BASELINE_MS,
    ): Double {
        val base = baselineMs[kind] ?: DEFAULT_HUMAN_BASELINE_MS
        return base / maxOf(observedMs, 1.0)
    }

    private fun speed(maxSpeedup: Double, baselineMs: Map<InputKind, Double>): Pair<Double, Map<InputKind, Double>> =
        (if (maxSpeedup > 0) maxSpeedup else DEFAULT_MAX_SPEEDUP) to HUMAN_BASELINE_MS + baselineMs

    private fun hasXY(s: InputSample): Boolean = s.x != null && s.y != null

    /**
     * Sustained rate above `maxSpeedup ×` human, over a sliding window.
     *
     * Limit per kind: [maxEvents] if given; else for click / pointerdown / touch
     * `ceil(PHYSIOLOGICAL_MAX_PER_SECOND × windowMs / 1000)` (30 per 2 s); else for keys, inputs,
     * submits and navigations `max(1, ceil(windowMs / (baseline / maxSpeedup)))`; pointer moves,
     * scrolls and custom kinds are unlimited. Fires when `count > limit` with
     * `score = clamp01(0.8 + (count / limit - 1) * 0.4)`.
     *
     * @param windowMs sliding window size in ms.
     * @param maxSpeedup max sustained multiple of typical human speed.
     * @param baselineMs per-kind human baselines, merged over [HUMAN_BASELINE_MS].
     * @param maxEvents explicit max operations per window, per kind (wins over derived limits).
     * @param defaultMaxEvents explicit limit for every kind without a [maxEvents] entry.
     */
    @JvmStatic
    @JvmOverloads
    public fun rateWindow(
        windowMs: Double = 2000.0,
        maxSpeedup: Double = DEFAULT_MAX_SPEEDUP,
        baselineMs: Map<InputKind, Double> = emptyMap(),
        maxEvents: Map<InputKind, Int> = emptyMap(),
        defaultMaxEvents: Int? = null,
    ): Detector {
        val (speedup, baselines) = speed(maxSpeedup, baselineMs)
        val limits = InputKind.entries.associateWith { kind ->
            maxEvents[kind] ?: defaultMaxEvents ?: when (kind) {
                in POINTER_KINDS -> PHYSIOLOGICAL_MAX_PER_SECOND[kind]?.let { ceil(it * windowMs / 1000).toInt() }
                in UNLIMITED_KINDS -> null
                else -> baselines[kind]?.let { maxOf(1, ceil(windowMs / (it / speedup)).toInt()) }
            }
        }
        return Detector("rateWindow") { sample, ctx ->
            val max = limits[sample.kind] ?: return@Detector null
            var count = 0
            for (s in ctx.history(sample.kind)) if (s.t > sample.t - windowMs) count++
            if (count <= max) return@Detector null
            Finding(
                detector = "rateWindow",
                reason = "$count ${sample.kind.wire} events in ${windowMs.js()}ms (max $max)",
                score = clamp01(0.8 + (count.toDouble() / max - 1) * 0.4),
                speedup = speedupFor(sample.kind, windowMs / count, baselines),
                details = mapOf("count" to count, "max" to max, "windowMs" to windowMs, "maxSpeedup" to speedup),
            )
        }
    }

    /**
     * Consecutive operations faster than `maxSpeedup ×` human.
     *
     * Limit = [minMs] entry or `baseline / maxSpeedup` (none for moves, scrolls, custom). Fires when
     * the last [consecutive] intervals of a kind are **all** below it, with
     * `score = clamp01(0.85 + (1 - median / limit) * 0.15)` and `speedup = baseline / median`.
     * Pointer repeats closer than [sameSpotPx] (spam-tapping one button) are exempt; the
     * absolute rate limit of [rateWindow] covers them.
     *
     * @param maxSpeedup max sustained multiple of typical human speed.
     * @param baselineMs per-kind human baselines, merged over [HUMAN_BASELINE_MS].
     * @param minMs explicit minimum interval per kind (wins over the derived limit).
     * @param consecutive number of consecutive too-fast intervals required (at least 1).
     * @param sameSpotPx click / pointerdown / touch pairs closer than this are human repeats.
     * @param defaultMinMs explicit minimum for every kind without a [minMs] entry.
     */
    @JvmStatic
    @JvmOverloads
    public fun minInterval(
        maxSpeedup: Double = DEFAULT_MAX_SPEEDUP,
        baselineMs: Map<InputKind, Double> = emptyMap(),
        minMs: Map<InputKind, Double> = emptyMap(),
        consecutive: Int = 4,
        sameSpotPx: Double = 24.0,
        defaultMinMs: Double? = null,
    ): Detector {
        val (speedup, baselines) = speed(maxSpeedup, baselineMs)
        val n = maxOf(1, consecutive)
        val limits = InputKind.entries.associateWith { kind ->
            minMs[kind] ?: defaultMinMs ?: if (kind in UNLIMITED_KINDS) null else baselines[kind]?.div(speedup)
        }
        return Detector("minInterval") { sample, ctx ->
            val limit = limits[sample.kind] ?: return@Detector null
            val hist = ctx.history(sample.kind)
            if (hist.size < n + 1) return@Detector null
            val tail = hist.subList(hist.size - (n + 1), hist.size)
            val gaps = ArrayList<Double>(n)
            for (i in 1 until tail.size) {
                val a = tail[i - 1]
                val b = tail[i]
                if (sample.kind in POINTER_KINDS && hasXY(a) && hasXY(b) &&
                    distance(a.x!!, a.y!!, b.x!!, b.y!!) < sameSpotPx
                ) {
                    return@Detector null
                }
                gaps.add(b.t - a.t)
            }
            if (!gaps.all { it < limit }) return@Detector null
            val med = median(gaps)
            Finding(
                detector = "minInterval",
                reason = "$n consecutive ${sample.kind.wire} intervals below ${limit.toFixed(0)}ms (median ${med.toFixed(1)}ms)",
                score = clamp01(0.85 + (1 - med / limit) * 0.15),
                speedup = speedupFor(sample.kind, med, baselines),
                details = mapOf("intervals" to gaps, "minMs" to limit, "maxSpeedup" to speedup),
            )
        }
    }

    /**
     * Click-to-click time vs. distance. A human needs roughly `a + b × log2(D / W + 1)` ms to
     * acquire a target D px away (Fitts' law); fires when transitions are repeatedly faster than
     * that divided by `maxSpeedup`. Mouse / stylus only: touch is skipped (fingers lift and land).
     *
     * Looks at the last [window] transitions between positioned clicks at least [minDistancePx]
     * apart; fires when at least [violations] of them, including the latest, violate the limit,
     * with `speedup = median(human / dt)` and
     * `score = clamp01(0.82 + min(speedup / maxSpeedup - 1, 1) * 0.15)`.
     */
    @JvmStatic
    @JvmOverloads
    public fun fittsLaw(
        maxSpeedup: Double = DEFAULT_MAX_SPEEDUP,
        aMs: Double = 100.0,
        bMs: Double = 150.0,
        targetWidthPx: Double = 48.0,
        minDistancePx: Double = 48.0,
        violations: Int = 2,
        window: Int = 3,
    ): Detector {
        val (speedup) = speed(maxSpeedup, emptyMap())
        return Detector("fittsLaw", setOf(InputKind.CLICK)) { sample, ctx ->
            if (!hasXY(sample) || sample.pointerType == PointerType.TOUCH) return@Detector null
            val clicks = ctx.history(InputKind.CLICK).filter(::hasXY).takeLast(window + 1)
            if (clicks.size < 2) return@Detector null
            val ratios = ArrayList<Double>(window)
            var count = 0
            var lastViolates = false
            for (i in 1 until clicks.size) {
                val p = clicks[i - 1]
                val q = clicks[i]
                val d = distance(p.x!!, p.y!!, q.x!!, q.y!!)
                if (d < minDistancePx) continue
                val human = aMs + bMs * log2(d / targetWidthPx + 1)
                val dt = maxOf(q.t - p.t, 1.0)
                if (dt < human / speedup) {
                    count++
                    ratios.add(human / dt)
                    if (i == clicks.size - 1) lastViolates = true
                }
            }
            if (count < violations || !lastViolates) return@Detector null
            val observed = median(ratios)
            Finding(
                detector = "fittsLaw",
                reason = "$count click-to-click moves faster than Fitts' law allows at ${speedup.js()}x human " +
                    "(~${observed.toFixed(1)}x)",
                score = clamp01(0.82 + min(observed / speedup - 1, 1.0) * 0.15),
                speedup = observed,
                details = mapOf("violations" to count, "maxSpeedup" to speedup),
            )
        }
    }

    /**
     * Perfectly regular intervals at any speed: humans are never metronomes. Ignores `maxSpeedup`.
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
     * The pointer teleports: a press lands far from the last known position faster than a hand can
     * move, or the pointer repeatedly jumps hundreds of px in a single event (`adb shell input`,
     * scripted mice). Touch and pen are exempt, so on phones this only applies to mouse input.
     *
     * Stateful: jumps of at least [jumpPx] are remembered for [jumpWindowMs] (cleared by
     * [Detector.reset]). A press with `d >= minDistancePx` and `speed > maxSpeedPxPerMs` scores
     * `clamp01(0.85 + (speed / maxSpeed - 1) * 0.05)`; otherwise a jump fires with `0.88` once
     * [jumps] jumps happened in the window. A single jump (cursor re-entering) never fires.
     */
    @JvmStatic
    @JvmOverloads
    public fun pointerTeleport(
        maxSpeedPxPerMs: Double = 8.0,
        minDistancePx: Double = 40.0,
        jumpPx: Double = 200.0,
        jumps: Int = 2,
        jumpWindowMs: Double = 10_000.0,
    ): Detector = PointerTeleport(maxSpeedPxPerMs, minDistancePx, jumpPx, jumps, jumpWindowMs)

    private class PointerTeleport(
        private val maxSpeed: Double,
        private val minDistancePx: Double,
        private val jumpPx: Double,
        private val needJumps: Int,
        private val jumpWindowMs: Double,
    ) : Detector {
        override val name: String = "pointerTeleport"
        override val kinds: Set<InputKind> = TELEPORT_KINDS
        private val jumpTimes = ArrayDeque<Double>()

        @Synchronized
        override fun reset() = jumpTimes.clear()

        private fun positionedMouse(s: InputSample) =
            hasXY(s) && s.pointerType != PointerType.TOUCH && s.pointerType != PointerType.PEN

        @Synchronized
        override fun inspect(sample: InputSample, ctx: DetectionContext): Finding? {
            if (!positionedMouse(sample)) return null
            val hist = ctx.history(TELEPORT_KINDS)
            var prev: InputSample? = null
            for (i in hist.size - 2 downTo 0) {
                if (positionedMouse(hist[i])) {
                    prev = hist[i]
                    break
                }
            }
            val p = prev ?: return null
            val d = distance(p.x!!, p.y!!, sample.x!!, sample.y!!)
            val dt = maxOf(sample.t - p.t, 0.5)
            val speed = d / dt

            if (d >= jumpPx) {
                while (jumpTimes.isNotEmpty() && jumpTimes.first() <= sample.t - jumpWindowMs) jumpTimes.removeFirst()
                jumpTimes.addLast(sample.t)
            }

            if (sample.kind != InputKind.POINTER_MOVE && d >= minDistancePx && speed > maxSpeed) {
                return Finding(
                    detector = "pointerTeleport",
                    reason = "pointer jumped ${d.toFixed(0)}px in ${dt.toFixed(1)}ms without moving (${speed.toFixed(1)} px/ms)",
                    score = clamp01(0.85 + (speed / maxSpeed - 1) * 0.05),
                    details = mapOf("distance" to d, "dt" to dt, "speed" to speed),
                )
            }
            if (d >= jumpPx && jumpTimes.size >= needJumps) {
                return Finding(
                    detector = "pointerTeleport",
                    reason = "pointer jumped ${d.toFixed(0)}px in a single event " +
                        "(${jumpTimes.size} jumps in ${(jumpWindowMs / 1000).js()}s)",
                    score = 0.88,
                    details = mapOf("distance" to d, "dt" to dt, "jumps" to jumpTimes.size),
                )
            }
            return null
        }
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

    /**
     * The detectors used when none are passed explicitly, in contract order:
     * rateWindow, minInterval, fittsLaw, timingRegularity, pointerTeleport, pointerPath.
     * Returns fresh instances (pointerTeleport is stateful).
     */
    @JvmStatic
    @JvmOverloads
    public fun defaults(
        maxSpeedup: Double = DEFAULT_MAX_SPEEDUP,
        baselineMs: Map<InputKind, Double> = emptyMap(),
    ): List<Detector> = listOf(
        rateWindow(maxSpeedup = maxSpeedup, baselineMs = baselineMs),
        minInterval(maxSpeedup = maxSpeedup, baselineMs = baselineMs),
        fittsLaw(maxSpeedup = maxSpeedup),
        timingRegularity(),
        pointerTeleport(),
        pointerPath(),
    )

    private val TELEPORT_KINDS: Set<InputKind> =
        setOf(InputKind.POINTER_MOVE, InputKind.POINTER_DOWN, InputKind.CLICK)
}
