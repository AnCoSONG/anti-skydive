import Foundation

/// Built-in detectors and their defaults. Algorithms, defaults and `reason` strings match the
/// Web core (`packages/core/src/detectors.ts`) exactly.
public enum Detectors {
    /// Typical human interval (ms) between two consecutive operations of a kind.
    /// Used to express findings as "N x human speed".
    public static let humanBaselineMs: KindTable<Double> = KindTable(
        [.click: 400, .pointerdown: 400, .touch: 400, .keydown: 180, .input: 180, .submit: 3000, .navigation: 1500],
        fallback: 400
    )

    public static let defaultMaxEvents: KindTable<Int> = [
        .click: 15, .pointerdown: 15, .touch: 15, .keydown: 25, .input: 30, .submit: 2, .navigation: 4,
    ]

    public static let defaultMinIntervalMs: KindTable<Double> = [
        .click: 60, .pointerdown: 60, .touch: 60, .keydown: 25, .input: 20, .submit: 400, .navigation: 250,
    ]

    /// The detectors used when none are passed explicitly:
    /// `rateWindow`, `minInterval`, `timingRegularity`, `pointerTeleport`, `pointerPath`.
    public static func defaults() -> [any Detector] {
        [RateWindowDetector(), MinIntervalDetector(), TimingRegularityDetector(), PointerTeleportDetector(), PointerPathDetector()]
    }

    static func speedup(for kind: InputKind, observedMs: Double) -> Double? {
        guard let base = humanBaselineMs[kind] else { return nil }
        return base / max(observedMs, 1)
    }
}

/// Too many operations of the same kind inside a sliding window.
public struct RateWindowDetector: Detector {
    public let name = "rateWindow"
    /// Sliding window size in ms. Default `1000`.
    public var windowMs: Double
    /// Max operations per window, per kind. Kinds without an entry are ignored.
    public var maxEvents: KindTable<Int>

    public init(windowMs: Double = 1000, maxEvents: KindTable<Int>? = nil) {
        self.windowMs = windowMs
        self.maxEvents = Detectors.defaultMaxEvents.merging(maxEvents)
    }

    public func inspect(_ sample: InputSample, context: DetectionContext) -> Finding? {
        guard let max = maxEvents[sample.kind] else { return nil }
        let lower = sample.t - windowMs
        var count = 0
        for s in context.history(sample.kind) where s.t > lower { count += 1 }
        guard count > max else { return nil }
        let observed = windowMs / Double(count)
        return Finding(
            detector: name,
            reason: "\(count) \(sample.kind.rawValue) events in \(JSNumber.string(windowMs))ms (max \(max))",
            score: SkydiveStats.clamp01(0.8 + (Double(count) / Double(max) - 1) * 0.4),
            speedup: Detectors.speedup(for: sample.kind, observedMs: observed),
            details: ["count": .number(Double(count)), "max": .number(Double(max)), "windowMs": .number(windowMs)]
        )
    }
}

/// Consecutive operations arriving faster than any human can produce them.
public struct MinIntervalDetector: Detector {
    public let name = "minInterval"
    /// Minimum plausible human interval in ms between two operations, per kind.
    public var minMs: KindTable<Double>
    /// Number of consecutive too-fast intervals required. Default `3`.
    public var consecutive: Int

    public init(minMs: KindTable<Double>? = nil, consecutive: Int = 3) {
        self.minMs = Detectors.defaultMinIntervalMs.merging(minMs)
        self.consecutive = Swift.max(1, consecutive)
    }

    public func inspect(_ sample: InputSample, context: DetectionContext) -> Finding? {
        guard let min = minMs[sample.kind] else { return nil }
        let hist = context.history(sample.kind)
        guard hist.count >= consecutive + 1 else { return nil }
        let gaps = SkydiveStats.intervals(hist.suffix(consecutive + 1).map(\.t))
        guard gaps.allSatisfy({ $0 < min }) else { return nil }
        let med = SkydiveStats.median(gaps)
        return Finding(
            detector: name,
            reason: "\(consecutive) consecutive \(sample.kind.rawValue) intervals below \(JSNumber.string(min))ms (median \(JSNumber.fixed(med, 1))ms)",
            score: SkydiveStats.clamp01(0.85 + (1 - med / min) * 0.15),
            speedup: Detectors.speedup(for: sample.kind, observedMs: med),
            details: ["intervals": .numbers(gaps), "minMs": .number(min)]
        )
    }
}

/// Perfectly regular intervals: humans are never metronomes.
public struct TimingRegularityDetector: Detector {
    public let name = "timingRegularity"
    public let kinds: Set<InputKind>?
    /// Number of most recent intervals to analyse. Default `8`.
    public var samples: Int
    /// Only intervals shorter than this are considered part of a burst. Default `2000`.
    public var maxGapMs: Double
    /// Coefficient of variation below which timing is "machine-regular". Default `0.06`.
    public var maxCv: Double
    /// Shannon entropy (bits, 10 ms bins) below which timing is suspicious. Default `0.5`.
    public var minEntropy: Double

    public init(
        kinds: Set<InputKind> = [.click, .pointerdown, .touch, .keydown],
        samples: Int = 8,
        maxGapMs: Double = 2000,
        maxCv: Double = 0.06,
        minEntropy: Double = 0.5
    ) {
        self.kinds = kinds
        self.samples = samples
        self.maxGapMs = maxGapMs
        self.maxCv = maxCv
        self.minEntropy = minEntropy
    }

    public func inspect(_ sample: InputSample, context: DetectionContext) -> Finding? {
        let hist = context.history(sample.kind)
        guard hist.count >= samples + 1 else { return nil }
        let gaps = SkydiveStats.intervals(hist.suffix(samples + 1).map(\.t))
        guard !gaps.contains(where: { $0 > maxGapMs }) else { return nil }
        let cv = SkydiveStats.coefficientOfVariation(gaps)
        let entropy = SkydiveStats.timingEntropy(gaps)
        guard cv <= maxCv, entropy <= minEntropy else { return nil }
        return Finding(
            detector: name,
            reason: "\(samples) \(sample.kind.rawValue) intervals with variation \(JSNumber.fixed(cv * 100, 1))% (humans > \(JSNumber.fixed(maxCv * 100, 0))%)",
            score: SkydiveStats.clamp01(0.8 + (1 - cv / maxCv) * 0.2),
            speedup: Detectors.speedup(for: sample.kind, observedMs: SkydiveStats.median(gaps)),
            details: ["cv": .number(cv), "entropy": .number(entropy), "intervals": .numbers(gaps)]
        )
    }
}

/// A click/press lands far away from the last known pointer position with no movement in between:
/// the pointer "teleported". Touch and pen input are exempt (fingers legitimately teleport).
public struct PointerTeleportDetector: Detector {
    public let name = "pointerTeleport"
    public let kinds: Set<InputKind>? = [.click, .pointerdown]
    /// Max plausible pointer speed in points/ms. Default `8` (8000 pt/s).
    public var maxSpeedPxPerMs: Double
    /// Ignore jumps shorter than this. Default `40`.
    public var minDistancePx: Double

    public init(maxSpeedPxPerMs: Double = 8, minDistancePx: Double = 40) {
        self.maxSpeedPxPerMs = maxSpeedPxPerMs
        self.minDistancePx = minDistancePx
    }

    public func inspect(_ sample: InputSample, context: DetectionContext) -> Finding? {
        guard let x = sample.x, let y = sample.y else { return nil }
        if sample.pointerType == "touch" || sample.pointerType == "pen" { return nil }
        let hist = context.history(.pointermove, .pointerdown, .click)
        var prev: InputSample?
        if hist.count >= 2 {
            for s in hist[..<(hist.count - 1)].reversed() where s.x != nil && s.y != nil && s.pointerType != "touch" {
                prev = s
                break
            }
        }
        guard let prev, let px = prev.x, let py = prev.y else { return nil }
        let d = SkydiveStats.distance(px, py, x, y)
        guard d >= minDistancePx else { return nil }
        let dt = max(sample.t - prev.t, 0.5)
        let speed = d / dt
        guard speed > maxSpeedPxPerMs else { return nil }
        return Finding(
            detector: name,
            reason: "pointer jumped \(JSNumber.fixed(d, 0))px in \(JSNumber.fixed(dt, 1))ms without moving (\(JSNumber.fixed(speed, 1)) px/ms)",
            score: SkydiveStats.clamp01(0.85 + (speed / maxSpeedPxPerMs - 1) * 0.05),
            details: ["distance": .number(d), "dt": .number(dt), "speed": .number(speed)]
        )
    }
}

/// Perfectly straight pointer paths at perfectly constant velocity (linear interpolation).
public struct PointerPathDetector: Detector {
    public let name = "pointerPath"
    public let kinds: Set<InputKind>? = [.pointermove]
    /// Number of recent moves to analyse. Default `10`.
    public var samples: Int
    /// Max perpendicular deviation (points) from a straight line. Default `0.75`.
    public var maxDeviationPx: Double
    /// Max coefficient of variation of the per-step velocity. Default `0.05`.
    public var maxVelocityCv: Double
    /// Ignore paths shorter than this. Default `80`.
    public var minLengthPx: Double

    public init(samples: Int = 10, maxDeviationPx: Double = 0.75, maxVelocityCv: Double = 0.05, minLengthPx: Double = 80) {
        self.samples = samples
        self.maxDeviationPx = maxDeviationPx
        self.maxVelocityCv = maxVelocityCv
        self.minLengthPx = minLengthPx
    }

    public func inspect(_ sample: InputSample, context: DetectionContext) -> Finding? {
        let moves = Array(
            context.history(.pointermove)
                .filter { $0.x != nil && $0.y != nil && $0.pointerType != "touch" }
                .suffix(samples)
        )
        guard moves.count >= samples, let a = moves.first, let b = moves.last else { return nil }
        let (ax, ay, bx, by) = (a.x!, a.y!, b.x!, b.y!)
        let len = SkydiveStats.distance(ax, ay, bx, by)
        guard len >= minLengthPx else { return nil }
        var maxSeen = 0.0
        var velocities: [Double] = []
        velocities.reserveCapacity(moves.count)
        for i in 1..<moves.count {
            let p = moves[i], q = moves[i - 1]
            maxSeen = max(maxSeen, SkydiveStats.pointLineDistance(p.x!, p.y!, ax, ay, bx, by))
            velocities.append(SkydiveStats.distance(q.x!, q.y!, p.x!, p.y!) / max(p.t - q.t, 0.5))
        }
        let vcv = SkydiveStats.coefficientOfVariation(velocities)
        guard maxSeen <= maxDeviationPx, vcv <= maxVelocityCv else { return nil }
        return Finding(
            detector: name,
            reason: "pointer moved \(JSNumber.fixed(len, 0))px in a perfect line (max deviation \(JSNumber.fixed(maxSeen, 2))px) at constant speed",
            score: 0.85,
            details: ["length": .number(len), "deviation": .number(maxSeen), "velocityCv": .number(vcv)]
        )
    }
}

/// Programmatically dispatched events (`trusted == false`). Opt-in: UI tests and some
/// accessibility paths also produce these.
public struct SyntheticEventsDetector: Detector {
    public let name = "syntheticEvents"

    public init() {}

    public func inspect(_ sample: InputSample, context: DetectionContext) -> Finding? {
        guard sample.trusted == false else { return nil }
        return Finding(detector: name, reason: "untrusted (script-dispatched) \(sample.kind.rawValue) event", score: 1)
    }
}
