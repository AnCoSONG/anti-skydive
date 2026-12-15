import Foundation

/// Built-in detectors and their defaults. Algorithms, defaults and `reason` strings match the
/// Web core (`packages/core/src/detectors.ts`) exactly.
///
/// Every speed threshold derives from one number, `maxSpeedup` (default ``defaultMaxSpeedup``):
/// input is superhuman when it is sustained faster than `maxSpeedup ×` a typical human doing the
/// same operation, i.e. faster than `baseline / maxSpeedup` per operation.
public enum Detectors {
    /// Default speed limit: 3× a typical human. Practised power users run about 1.5–2× the
    /// typical cadence; agents are marketed at 10–50×.
    public static let defaultMaxSpeedup: Double = 3

    /// Typical interval (ms) between two consecutive deliberate operations of a kind by an
    /// ordinary human user. Every speed-based threshold is `baseline / maxSpeedup`.
    public static let humanBaselineMs: KindTable<Double> = KindTable(
        [.click: 400, .pointerdown: 400, .touch: 400, .keydown: 180, .input: 180, .submit: 3000, .navigation: 1500],
        fallback: 400
    )

    /// Physiological ceiling (operations / second) for repetitive pointer input on the same spot
    /// (spam-tapping a button). Absolute: it does not scale with `maxSpeedup`.
    public static let physiologicalMaxPerSecond: KindTable<Int> = [.click: 15, .pointerdown: 15, .touch: 15]

    static let pointerKinds: Set<InputKind> = [.click, .pointerdown, .touch]

    /// The detectors used when none are passed explicitly, all derived from `maxSpeedup`:
    /// `rateWindow`, `minInterval`, `fittsLaw`, `timingRegularity`, `pointerTeleport`, `pointerPath`.
    public static func defaults(maxSpeedup: Double = defaultMaxSpeedup, baselineMs: KindTable<Double>? = nil) -> [any Detector] {
        [
            RateWindowDetector(maxSpeedup: maxSpeedup, baselineMs: baselineMs),
            MinIntervalDetector(maxSpeedup: maxSpeedup, baselineMs: baselineMs),
            FittsLawDetector(maxSpeedup: maxSpeedup),
            TimingRegularityDetector(),
            PointerTeleportDetector(),
            PointerPathDetector(),
        ]
    }

    static func speedup(for kind: InputKind, observedMs: Double, baselines: KindTable<Double> = humanBaselineMs) -> Double? {
        guard let base = baselines[kind], base != 0 else { return nil }
        return base / max(observedMs, 1)
    }

    /// A non-positive `maxSpeedup` falls back to the default, as on Web.
    static func resolve(_ maxSpeedup: Double) -> Double {
        maxSpeedup > 0 ? maxSpeedup : defaultMaxSpeedup
    }

    /// Explicit per-kind baseline only (no fallback): kinds without one get no derived limit.
    static func explicitBaseline(_ baselines: KindTable<Double>, _ kind: InputKind) -> Double? {
        guard let base = baselines.values[kind], base != 0 else { return nil }
        return base
    }
}

private func hasXY(_ s: InputSample) -> Bool { s.x != nil && s.y != nil }

/// Sustained rate above `maxSpeedup ×` human, measured over a sliding window.
public struct RateWindowDetector: Detector {
    public let name = "rateWindow"
    /// Sliding window size in ms. Default `2000`.
    public var windowMs: Double
    public var maxSpeedup: Double
    /// Human baselines (defaults merged with overrides).
    public var baselines: KindTable<Double>
    /// Explicit max operations per window, per kind; wins over derived limits.
    public var maxEvents: KindTable<Int>

    /// - Parameters:
    ///   - maxEvents: explicit limits. Derived defaults: `ceil(windowMs / (baseline / maxSpeedup))`
    ///     for keys, inputs, submits and navigations; the physiological ceiling (15/s) for
    ///     click / pointerdown / touch; no limit for pointermove, scroll and custom.
    public init(
        windowMs: Double = 2000,
        maxSpeedup: Double = Detectors.defaultMaxSpeedup,
        baselineMs: KindTable<Double>? = nil,
        maxEvents: KindTable<Int>? = nil
    ) {
        self.windowMs = windowMs
        self.maxSpeedup = Detectors.resolve(maxSpeedup)
        self.baselines = Detectors.humanBaselineMs.merging(baselineMs)
        self.maxEvents = maxEvents ?? KindTable([:])
    }

    /// The max operations per window for `kind`, or `nil` when the kind is not limited.
    public func limit(for kind: InputKind) -> Int? {
        if let explicit = maxEvents[kind] { return explicit }
        if Detectors.pointerKinds.contains(kind) {
            guard let perSec = Detectors.physiologicalMaxPerSecond[kind] else { return nil }
            return Int((Double(perSec) * windowMs / 1000).rounded(.up))
        }
        if kind == .pointermove || kind == .scroll || kind == .custom { return nil }
        guard let base = Detectors.explicitBaseline(baselines, kind) else { return nil }
        return max(1, Int((windowMs / (base / maxSpeedup)).rounded(.up)))
    }

    public func inspect(_ sample: InputSample, context: DetectionContext) -> Finding? {
        guard let max = limit(for: sample.kind) else { return nil }
        let lower = sample.t - windowMs
        var count = 0
        for s in context.history(sample.kind) where s.t > lower { count += 1 }
        guard count > max else { return nil }
        let observed = windowMs / Double(count)
        return Finding(
            detector: name,
            reason: "\(count) \(sample.kind.rawValue) events in \(JSNumber.string(windowMs))ms (max \(max))",
            score: SkydiveStats.clamp01(0.8 + (Double(count) / Double(max) - 1) * 0.4),
            speedup: Detectors.speedup(for: sample.kind, observedMs: observed, baselines: baselines),
            details: [
                "count": .number(Double(count)), "max": .number(Double(max)),
                "windowMs": .number(windowMs), "maxSpeedup": .number(maxSpeedup),
            ]
        )
    }
}

/// Consecutive operations faster than `maxSpeedup ×` human.
public struct MinIntervalDetector: Detector {
    public let name = "minInterval"
    public var maxSpeedup: Double
    public var baselines: KindTable<Double>
    /// Explicit minimum interval (ms) per kind; wins over the derived `baseline / maxSpeedup`.
    public var minMs: KindTable<Double>
    /// Number of consecutive too-fast intervals required. Default `4`.
    public var consecutive: Int
    /// Pointer operations (click / pointerdown / touch) closer than this many points count as
    /// repeats on the same spot and are exempt. Default `24`.
    public var sameSpotPx: Double

    public init(
        maxSpeedup: Double = Detectors.defaultMaxSpeedup,
        baselineMs: KindTable<Double>? = nil,
        minMs: KindTable<Double>? = nil,
        consecutive: Int = 4,
        sameSpotPx: Double = 24
    ) {
        self.maxSpeedup = Detectors.resolve(maxSpeedup)
        self.baselines = Detectors.humanBaselineMs.merging(baselineMs)
        self.minMs = minMs ?? KindTable([:])
        self.consecutive = Swift.max(1, consecutive)
        self.sameSpotPx = sameSpotPx
    }

    /// The minimum plausible interval (ms) for `kind`, or `nil` when the kind is not limited.
    public func limit(for kind: InputKind) -> Double? {
        if let explicit = minMs[kind] { return explicit }
        if kind == .pointermove || kind == .scroll || kind == .custom { return nil }
        guard let base = Detectors.explicitBaseline(baselines, kind) else { return nil }
        return base / maxSpeedup
    }

    public func inspect(_ sample: InputSample, context: DetectionContext) -> Finding? {
        guard let limit = limit(for: sample.kind) else { return nil }
        let hist = context.history(sample.kind)
        guard hist.count >= consecutive + 1 else { return nil }
        let tail = Array(hist.suffix(consecutive + 1))
        let pointer = Detectors.pointerKinds.contains(sample.kind)
        var gaps: [Double] = []
        gaps.reserveCapacity(consecutive)
        for i in 1..<tail.count {
            let a = tail[i - 1], b = tail[i]
            if pointer, let ax = a.x, let ay = a.y, let bx = b.x, let by = b.y,
                SkydiveStats.distance(ax, ay, bx, by) < sameSpotPx
            {
                return nil
            }
            gaps.append(b.t - a.t)
        }
        guard gaps.allSatisfy({ $0 < limit }) else { return nil }
        let med = SkydiveStats.median(gaps)
        return Finding(
            detector: name,
            reason: "\(consecutive) consecutive \(sample.kind.rawValue) intervals below \(JSNumber.fixed(limit, 0))ms (median \(JSNumber.fixed(med, 1))ms)",
            score: SkydiveStats.clamp01(0.85 + (1 - med / limit) * 0.15),
            speedup: Detectors.speedup(for: sample.kind, observedMs: med, baselines: baselines),
            details: ["intervals": .numbers(gaps), "minMs": .number(limit), "maxSpeedup": .number(maxSpeedup)]
        )
    }
}

/// Click-to-click time vs. distance. A human needs roughly `a + b × log2(D / W + 1)` ms to acquire
/// a target D points away (Fitts' law); fires when transitions are repeatedly faster than that
/// divided by `maxSpeedup`. Mouse / pen only: touch input is skipped, and spam-tapping the same
/// spot is unaffected.
public struct FittsLawDetector: Detector {
    public let name = "fittsLaw"
    public let kinds: Set<InputKind>? = [.click]
    public var maxSpeedup: Double
    /// Fitts' law intercept for a typical human, ms. Default `100`.
    public var aMs: Double
    /// Fitts' law slope for a typical human, ms/bit. Default `150`.
    public var bMs: Double
    /// Assumed target width. Default `48`.
    public var targetWidthPx: Double
    /// Ignore moves shorter than this. Default `48`.
    public var minDistancePx: Double
    /// Violations required among the last `window` click-to-click transitions. Default `2` of `3`.
    public var violations: Int
    public var window: Int

    public init(
        maxSpeedup: Double = Detectors.defaultMaxSpeedup,
        aMs: Double = 100,
        bMs: Double = 150,
        targetWidthPx: Double = 48,
        minDistancePx: Double = 48,
        violations: Int = 2,
        window: Int = 3
    ) {
        self.maxSpeedup = Detectors.resolve(maxSpeedup)
        self.aMs = aMs
        self.bMs = bMs
        self.targetWidthPx = targetWidthPx
        self.minDistancePx = minDistancePx
        self.violations = violations
        self.window = window
    }

    public func inspect(_ sample: InputSample, context: DetectionContext) -> Finding? {
        guard hasXY(sample), sample.pointerType != "touch" else { return nil }
        let clicks = Array(context.history(.click).filter(hasXY).suffix(window + 1))
        guard clicks.count >= 2 else { return nil }
        var ratios: [Double] = []
        var count = 0
        var lastViolates = false
        for i in 1..<clicks.count {
            let p = clicks[i - 1], q = clicks[i]
            let d = SkydiveStats.distance(p.x!, p.y!, q.x!, q.y!)
            if d < minDistancePx { continue }
            let human = aMs + bMs * log2(d / targetWidthPx + 1)
            let dt = max(q.t - p.t, 1)
            if dt < human / maxSpeedup {
                count += 1
                ratios.append(human / dt)
                if i == clicks.count - 1 { lastViolates = true }
            }
        }
        guard count >= violations, lastViolates else { return nil }
        let speedup = SkydiveStats.median(ratios)
        return Finding(
            detector: name,
            reason: "\(count) click-to-click moves faster than Fitts' law allows at \(JSNumber.string(maxSpeedup))x human (~\(JSNumber.fixed(speedup, 1))x)",
            score: SkydiveStats.clamp01(0.82 + min(speedup / maxSpeedup - 1, 1) * 0.15),
            speedup: speedup,
            details: ["violations": .number(Double(count)), "maxSpeedup": .number(maxSpeedup)]
        )
    }
}

/// Perfectly regular intervals at any speed: humans are never metronomes. Ignores `maxSpeedup`.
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

/// The pointer teleports: a press lands far from the last known position faster than a hand can
/// move, or the pointer repeatedly jumps hundreds of points in a single event (scripted
/// `page.click` / `xdotool` style). Touch and pen are exempt: fingers legitimately teleport.
///
/// Stateful (it remembers recent jumps); ``reset()`` clears it. It is a class so the state is
/// shared by copies, and it is locked so one instance may serve several analyzers.
public final class PointerTeleportDetector: Detector, @unchecked Sendable {
    public let name = "pointerTeleport"
    public let kinds: Set<InputKind>? = [.click, .pointerdown, .pointermove]
    /// Max plausible pointer speed in points/ms. Default `8` (8000 pt/s).
    public let maxSpeedPxPerMs: Double
    /// Ignore fast presses closer than this. Default `40`.
    public let minDistancePx: Double
    /// A single pointer event displaced by at least this much from the previous one is a jump
    /// (real mice report many small steps). Default `200`.
    public let jumpPx: Double
    /// Jumps within `jumpWindowMs` needed to fire; one jump can be the cursor re-entering. Default `2`.
    public let jumps: Int
    public let jumpWindowMs: Double

    private let lock = NSLock()
    private var jumpTimes: [Double] = []

    public init(
        maxSpeedPxPerMs: Double = 8,
        minDistancePx: Double = 40,
        jumpPx: Double = 200,
        jumps: Int = 2,
        jumpWindowMs: Double = 10_000
    ) {
        self.maxSpeedPxPerMs = maxSpeedPxPerMs
        self.minDistancePx = minDistancePx
        self.jumpPx = jumpPx
        self.jumps = jumps
        self.jumpWindowMs = jumpWindowMs
    }

    public func reset() {
        lock.lock()
        jumpTimes.removeAll()
        lock.unlock()
    }

    private static func isFinger(_ s: InputSample) -> Bool {
        s.pointerType == "touch" || s.pointerType == "pen"
    }

    public func inspect(_ sample: InputSample, context: DetectionContext) -> Finding? {
        guard let x = sample.x, let y = sample.y, !Self.isFinger(sample) else { return nil }
        let hist = context.history(.pointermove, .pointerdown, .click)
        var prev: InputSample?
        if hist.count >= 2 {
            for s in hist[..<(hist.count - 1)].reversed() where hasXY(s) && !Self.isFinger(s) {
                prev = s
                break
            }
        }
        guard let prev, let px = prev.x, let py = prev.y else { return nil }
        let d = SkydiveStats.distance(px, py, x, y)
        let dt = max(sample.t - prev.t, 0.5)
        let speed = d / dt

        lock.lock()
        if d >= jumpPx {
            jumpTimes.removeAll { $0 <= sample.t - jumpWindowMs }
            jumpTimes.append(sample.t)
        }
        let jumpCount = jumpTimes.count
        lock.unlock()

        if sample.kind != .pointermove, d >= minDistancePx, speed > maxSpeedPxPerMs {
            return Finding(
                detector: name,
                reason: "pointer jumped \(JSNumber.fixed(d, 0))px in \(JSNumber.fixed(dt, 1))ms without moving (\(JSNumber.fixed(speed, 1)) px/ms)",
                score: SkydiveStats.clamp01(0.85 + (speed / maxSpeedPxPerMs - 1) * 0.05),
                details: ["distance": .number(d), "dt": .number(dt), "speed": .number(speed)]
            )
        }
        if d >= jumpPx, jumpCount >= jumps {
            return Finding(
                detector: name,
                reason: "pointer jumped \(JSNumber.fixed(d, 0))px in a single event (\(jumpCount) jumps in \(JSNumber.string(jumpWindowMs / 1000))s)",
                score: 0.88,
                details: ["distance": .number(d), "dt": .number(dt), "jumps": .number(Double(jumpCount))]
            )
        }
        return nil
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
