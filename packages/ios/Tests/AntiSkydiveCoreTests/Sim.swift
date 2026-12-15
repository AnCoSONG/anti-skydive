import AntiSkydiveCore
import Foundation

/// Port of `packages/core/test/sim.ts`: same Mulberry32 PRNG, so seeds produce identical sessions.
enum Sim {
    static func rng(_ seed: UInt32 = 42) -> () -> Double {
        var s = seed
        return {
            s = s &+ 0x6D2B_79F5
            var t = s
            t = (t ^ (t >> 15)) &* (t | 1)
            t ^= t &+ ((t ^ (t >> 7)) &* (t | 61))
            return Double(t ^ (t >> 14)) / 4_294_967_296
        }
    }

    /// A human: curved, jittery mouse paths, then a click; 250-900 ms between actions; noisy typing.
    static func humanSession(actions: Int = 30, seed: UInt32 = 7) -> [InputSample] {
        let r = rng(seed)
        var out: [InputSample] = []
        var t = 1000.0
        var x = 100.0
        var y = 100.0
        for i in 0..<actions {
            let tx = 50 + r() * 800
            let ty = 50 + r() * 500
            let steps = 12 + Int((r() * 10).rounded(.down))
            let bend = (r() - 0.5) * 120
            for s in 1...steps {
                let p = Double(s) / Double(steps)
                let ease = p * p * (3 - 2 * p)
                t += 8 + r() * 12
                let mx = x + (tx - x) * ease + sin(p * .pi) * bend + (r() - 0.5) * 2
                let my = y + (ty - y) * ease + (r() - 0.5) * 2
                out.append(InputSample(kind: .pointermove, t: t, x: mx, y: my, pointerType: "mouse"))
            }
            x = tx
            y = ty
            t += 60 + r() * 120
            out.append(InputSample(kind: .pointerdown, t: t, x: x, y: y, pointerType: "mouse"))
            t += 40 + r() * 80
            out.append(InputSample(kind: .click, t: t, x: x, y: y, pointerType: "mouse"))
            if i % 5 == 0 {
                for _ in 0..<12 {
                    t += 70 + r() * 200
                    out.append(InputSample(kind: .keydown, t: t))
                }
            }
            t += 250 + r() * 650
        }
        return out
    }

    /// A computer-use agent at ~26x human speed: teleporting clicks at a fixed cadence.
    static func skydiveSession(actions: Int = 30, intervalMs: Double = 15) -> [InputSample] {
        var out: [InputSample] = []
        var t = 1000.0
        for i in 0..<actions {
            out.append(InputSample(kind: .click, t: t, x: Double((i * 137) % 900), y: Double((i * 89) % 600), pointerType: "mouse"))
            t += intervalMs
        }
        return out
    }

    /// A human tapping on a touch screen: touch-down then click (touch-up inside), 300-1200 ms apart.
    static func humanTouchSession(taps: Int = 60, seed: UInt32 = 3) -> [InputSample] {
        let r = rng(seed)
        var out: [InputSample] = []
        var t = 500.0
        for _ in 0..<taps {
            let x = 20 + r() * 350
            let y = 40 + r() * 700
            out.append(InputSample(kind: .touch, t: t, x: x, y: y, pointerType: "touch"))
            t += 60 + r() * 90
            out.append(InputSample(kind: .click, t: t, x: x, y: y, pointerType: "touch"))
            t += 250 + r() * 950
        }
        return out
    }
}

func runAnalyzer(_ samples: [InputSample], _ options: AnalyzerOptions = AnalyzerOptions()) -> [SkydiveDetectedError] {
    let analyzer = SkydiveAnalyzer(options)
    return samples.compactMap { analyzer.feed($0) }
}

func click(_ t: Double, x: Double? = nil, y: Double? = nil, pointerType: String? = nil) -> InputSample {
    InputSample(kind: .click, t: t, x: x, y: y, pointerType: pointerType)
}
