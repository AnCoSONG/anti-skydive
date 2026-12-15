package dev.antiskydive

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.sqrt

/** Statistics helpers shared by the detectors. Mirrors `packages/core/src/stats.ts`. */
public object Stats {
    @JvmStatic
    public fun intervals(ts: List<Double>): List<Double> {
        if (ts.size < 2) return emptyList()
        val out = ArrayList<Double>(ts.size - 1)
        for (i in 1 until ts.size) out.add(ts[i] - ts[i - 1])
        return out
    }

    @JvmStatic
    public fun mean(xs: List<Double>): Double = if (xs.isEmpty()) 0.0 else xs.sum() / xs.size

    /** Sample standard deviation (n - 1). */
    @JvmStatic
    public fun stddev(xs: List<Double>): Double {
        if (xs.size < 2) return 0.0
        val m = mean(xs)
        var s = 0.0
        for (x in xs) s += (x - m) * (x - m)
        return sqrt(s / (xs.size - 1))
    }

    /** Coefficient of variation (stddev / mean). Humans are noisy: typically 0.2 - 0.6. */
    @JvmStatic
    public fun coefficientOfVariation(xs: List<Double>): Double {
        val m = mean(xs)
        return if (m > 0) stddev(xs) / m else 0.0
    }

    @JvmStatic
    public fun median(xs: List<Double>): Double {
        if (xs.isEmpty()) return 0.0
        val s = xs.sorted()
        val mid = s.size shr 1
        return if (s.size % 2 == 1) s[mid] else (s[mid - 1] + s[mid]) / 2
    }

    /** Shannon entropy (bits) of values bucketed into [binMs] bins. Scripted timing collapses into 1-2 bins. */
    @JvmStatic
    @JvmOverloads
    public fun timingEntropy(xs: List<Double>, binMs: Double = 10.0): Double {
        if (xs.isEmpty()) return 0.0
        val counts = HashMap<Long, Int>()
        for (x in xs) {
            val b = floor(x / binMs).toLong()
            counts[b] = (counts[b] ?: 0) + 1
        }
        var h = 0.0
        for (c in counts.values) {
            val p = c.toDouble() / xs.size
            h -= p * ln(p) / LN2
        }
        return h
    }

    @JvmStatic
    public fun distance(ax: Double, ay: Double, bx: Double, by: Double): Double = hypot(bx - ax, by - ay)

    /** Perpendicular distance from point P to the line through A and B. */
    @JvmStatic
    public fun pointLineDistance(px: Double, py: Double, ax: Double, ay: Double, bx: Double, by: Double): Double {
        val len = distance(ax, ay, bx, by)
        if (len == 0.0) return distance(px, py, ax, ay)
        return abs((bx - ax) * (ay - py) - (ax - px) * (by - ay)) / len
    }

    @JvmStatic
    public fun clamp01(x: Double): Double = if (x < 0) 0.0 else if (x > 1) 1.0 else x

    private val LN2 = ln(2.0)
}

/** Formats like JavaScript `Number.prototype.toFixed`, independent of the default locale. */
internal fun Double.toFixed(digits: Int): String = String.format(java.util.Locale.ROOT, "%.${digits}f", this)

/** Formats like JavaScript `String(number)` for the values detectors print (no trailing `.0`). */
internal fun Double.js(): String =
    if (this == floor(this) && !isInfinite() && abs(this) < 1e15) toLong().toString() else toString()
