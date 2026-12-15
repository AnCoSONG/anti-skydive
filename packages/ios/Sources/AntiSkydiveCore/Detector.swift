import Foundation

/// What a ``Detector`` reports about a sample.
public struct Finding: Codable, Hashable, Sendable {
    /// Name of the detector that produced the finding.
    public var detector: String
    /// Human readable explanation.
    public var reason: String
    /// Confidence in `[0, 1]`. A detection fires when `score >= threshold`.
    public var score: Double
    /// Estimated multiple of human speed, when measurable (e.g. `26` for 26x).
    public var speedup: Double?
    public var details: [String: JSONValue]?

    public init(
        detector: String,
        reason: String,
        score: Double,
        speedup: Double? = nil,
        details: [String: JSONValue]? = nil
    ) {
        self.detector = detector
        self.reason = reason
        self.score = score
        self.speedup = speedup
        self.details = details
    }
}

/// Read-only view of the analyzer state handed to detectors.
public struct DetectionContext {
    /// Timestamp (ms) of the sample being inspected.
    public let now: Double
    private let storage: HistoryStorage

    init(now: Double, storage: HistoryStorage) {
        self.now = now
        self.storage = storage
    }

    /// Recent samples, oldest first, **including** the current one.
    public func history() -> [InputSample] {
        storage.all
    }

    /// Recent samples of the given kinds, oldest first, **including** the current one.
    public func history(_ kinds: InputKind...) -> [InputSample] {
        storage.filtered(Set(kinds))
    }

    /// Recent samples of the given kinds, oldest first, **including** the current one.
    public func history(_ kinds: Set<InputKind>) -> [InputSample] {
        storage.filtered(kinds)
    }
}

/// A pluggable detection strategy.
///
/// Detectors are called under the analyzer's lock, one sample at a time, so they need no
/// synchronization of their own; they must not call back into the analyzer.
///
/// ```swift
/// struct NoPasteDetector: Detector {
///     let name = "noPaste"
///     let kinds: Set<InputKind>? = [.custom]
///     func inspect(_ sample: InputSample, context: DetectionContext) -> Finding? {
///         sample.target == "paste" ? Finding(detector: name, reason: "pasted", score: 0.9) : nil
///     }
/// }
/// ```
public protocol Detector {
    var name: String { get }
    /// Kinds this detector cares about. `nil` to receive every sample.
    var kinds: Set<InputKind>? { get }
    func inspect(_ sample: InputSample, context: DetectionContext) -> Finding?
    func reset()
}

extension Detector {
    public var kinds: Set<InputKind>? { nil }
    public func reset() {}
}

/// How a guard surfaces a detection once global handlers have run.
public enum SkydiveMode: String, Codable, Hashable, Sendable {
    /// Throw the error: `try analyzer.check(_:)` / `try skydiveGuard.check(_:)` throw, and other guard
    /// entry points hand it to `fatalHandler` (default: log, no crash).
    case `throw`
    /// Post ``Foundation/Notification/Name/skydiveDetected`` (`userInfo["error"]`). The default.
    case event
    /// Call the `report` closure and/or POST the error JSON to `reportURL`.
    case report
}

/// Backing store for analyzer history with a per-inspection cache of kind-filtered views.
final class HistoryStorage {
    private(set) var all: [InputSample] = []
    private var cache: [Set<InputKind>: [InputSample]] = [:]

    func filtered(_ kinds: Set<InputKind>) -> [InputSample] {
        if let hit = cache[kinds] { return hit }
        let out = all.filter { kinds.contains($0.kind) }
        cache[kinds] = out
        return out
    }

    func push(_ sample: InputSample, historySize: Int, historyMs: Double) {
        cache.removeAll(keepingCapacity: true)
        all.append(sample)
        let cutoff = sample.t - historyMs
        var drop = 0
        while drop < all.count && all[drop].t < cutoff { drop += 1 }
        if all.count - drop > historySize { drop = all.count - historySize }
        if drop > 0 { all.removeFirst(drop) }
    }

    func clear() {
        all.removeAll()
        cache.removeAll()
    }
}
