import AntiSkydiveCore
import Foundation

// Replays a human tapping session and a "Skydive" computer-use agent session through the
// default analyzer and prints what the global handler receives.
//
//   swift run --package-path Examples/SkydiveSimulator

AntiSkydive.onSkydive { error in
    print("  onSkydive -> \(error.message)")
}

func replay(_ title: String, _ samples: [InputSample]) {
    print("\(title): \(samples.count) samples")
    let analyzer = SkydiveAnalyzer(AnalyzerOptions(source: "simulator"))
    var lastDispatch = -Double.infinity
    var detections = 0
    for sample in samples {
        guard let error = analyzer.feed(sample) else { continue }
        detections += 1
        if sample.t - lastDispatch >= 1000 {
            lastDispatch = sample.t
            try? AntiSkydive.dispatch(error, options: DispatchOptions(mode: .report))
        }
    }
    print("  detections: \(detections)\n")
}

var human: [InputSample] = []
var t = 0.0
var seed: UInt64 = 0x2545_F491_4F6C_DD1D
func jitter() -> Double {
    seed ^= seed << 13
    seed ^= seed >> 7
    seed ^= seed << 17
    return Double(seed % 10_000) / 10_000
}
for _ in 0..<40 {
    t += 350 + jitter() * 900
    let x = 20 + jitter() * 350, y = 60 + jitter() * 700
    human.append(InputSample(kind: .touch, t: t, x: x, y: y, pointerType: "touch"))
    t += 60 + jitter() * 80
    human.append(InputSample(kind: .click, t: t, x: x, y: y, pointerType: "touch"))
}
replay("Human (1 tap / 0.4-1.3 s)", human)

var agent: [InputSample] = []
t = 0
for i in 0..<40 {
    t += 15
    let x = Double((i * 137) % 390), y = Double((i * 89) % 800)
    agent.append(InputSample(kind: .touch, t: t, x: x, y: y, pointerType: "touch"))
    agent.append(InputSample(kind: .click, t: t + 1, x: x, y: y, pointerType: "touch"))
}
replay("Skydive agent (1 tap / 15 ms, ~26x human)", agent)
