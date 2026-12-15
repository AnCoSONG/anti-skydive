package dev.antiskydive

import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.sin

/** Port of `packages/core/test/sim.ts`, bit-for-bit identical PRNG (mulberry32). */
object Sim {
    fun rng(seed: Int = 42): () -> Double {
        var s = seed
        return {
            s += 0x6d2b79f5
            var t = s
            t = (t xor (t ushr 15)) * (t or 1)
            t = t xor (t + (t xor (t ushr 7)) * (t or 61))
            ((t xor (t ushr 14)).toLong() and 0xffffffffL).toDouble() / 4294967296.0
        }
    }

    /** A human: curved, jittery mouse paths, then a click; 250-900 ms between actions; noisy typing. */
    fun humanSession(actions: Int = 30, seed: Int = 7): List<InputSample> {
        val r = rng(seed)
        val out = ArrayList<InputSample>()
        var t = 1000.0
        var x = 100.0
        var y = 100.0
        for (i in 0 until actions) {
            val tx = 50 + r() * 800
            val ty = 50 + r() * 500
            val steps = 12 + floor(r() * 10).toInt()
            val bend = (r() - 0.5) * 120
            for (s in 1..steps) {
                val p = s.toDouble() / steps
                val ease = p * p * (3 - 2 * p)
                t += 8 + r() * 12
                val mx = x + (tx - x) * ease + sin(p * PI) * bend + (r() - 0.5) * 2
                val my = y + (ty - y) * ease + (r() - 0.5) * 2
                out += InputSample(InputKind.POINTER_MOVE, t, mx, my, PointerType.MOUSE)
            }
            x = tx
            y = ty
            t += 60 + r() * 120
            out += InputSample(InputKind.POINTER_DOWN, t, x, y, PointerType.MOUSE)
            t += 40 + r() * 80
            out += InputSample(InputKind.CLICK, t, x, y, PointerType.MOUSE)
            if (i % 5 == 0) {
                repeat(12) {
                    t += 70 + r() * 200
                    out += InputSample(InputKind.KEY_DOWN, t)
                }
            }
            t += 250 + r() * 650
        }
        return out
    }

    /** A computer-use agent at ~26x human speed: teleporting clicks at a fixed cadence. */
    fun skydiveSession(actions: Int = 30, intervalMs: Double = 15.0): List<InputSample> {
        val out = ArrayList<InputSample>()
        var t = 1000.0
        for (i in 0 until actions) {
            out += InputSample(InputKind.CLICK, t, ((i * 137) % 900).toDouble(), ((i * 89) % 600).toDouble(), PointerType.MOUSE)
            t += intervalMs
        }
        return out
    }

    /** A finger-only phone user: taps (touch + click) 300-1200 ms apart with jittered positions. */
    fun humanTapSession(taps: Int = 40, seed: Int = 3): List<InputSample> {
        val r = rng(seed)
        val out = ArrayList<InputSample>()
        var t = 1000.0
        for (i in 0 until taps) {
            val x = 40 + r() * 1000
            val y = 100 + r() * 2000
            out += InputSample(InputKind.TOUCH, t, x, y, PointerType.TOUCH)
            t += 50 + r() * 90
            out += InputSample(InputKind.CLICK, t, x + r() * 4, y + r() * 4, PointerType.TOUCH)
            t += 300 + r() * 900
        }
        return out
    }
}
