import Foundation

/// Options for ``SkydiveAnalyzer``. Defaults match the cross-platform contract.
public struct AnalyzerOptions {
    /// Detection strategies. `nil` uses ``Detectors/defaults()``.
    public var detectors: [any Detector]?
    /// Extra detectors appended to the defaults (ignored when ``detectors`` is set).
    public var extraDetectors: [any Detector]
    /// Max sustained multiple of typical human speed before input counts as superhuman. Every
    /// default speed threshold derives from it. Default `3`. Ignored when ``detectors`` is set
    /// (pass `maxSpeedup` to each detector instead).
    public var maxSpeedup: Double
    /// Per-kind human baselines (ms) overriding ``Detectors/humanBaselineMs``.
    public var baselineMs: KindTable<Double>?
    /// A finding fires when `score >= threshold`. Default `0.8`.
    public var threshold: Double
    /// Max samples kept in memory. Default `512`.
    public var historySize: Int
    /// Samples older than this (ms) are dropped. Default `10000`.
    public var historyMs: Double
    /// Label attached to raised errors.
    public var source: String?

    public init(
        detectors: [any Detector]? = nil,
        extraDetectors: [any Detector] = [],
        maxSpeedup: Double = Detectors.defaultMaxSpeedup,
        baselineMs: KindTable<Double>? = nil,
        threshold: Double = 0.8,
        historySize: Int = 512,
        historyMs: Double = 10_000,
        source: String? = nil
    ) {
        self.detectors = detectors
        self.extraDetectors = extraDetectors
        self.maxSpeedup = maxSpeedup
        self.baselineMs = baselineMs
        self.threshold = threshold
        self.historySize = historySize
        self.historyMs = historyMs
        self.source = source
    }
}

/// Platform-independent detection engine. It never touches UIKit, so it runs in apps,
/// app extensions, on Linux servers and in unit tests. It mirrors the Web `createAnalyzer` exactly.
///
/// Thread-safe: every call is serialized by an internal lock. Cost per sample is a handful of
/// filters over at most ``AnalyzerOptions/historySize`` samples.
///
/// ```swift
/// let analyzer = SkydiveAnalyzer()
/// if let error = analyzer.feed(InputSample(kind: .click, t: 30)) { ... }
/// try analyzer.check(InputSample(kind: .click, t: 40)) // throws SkydiveDetectedError
/// ```
public final class SkydiveAnalyzer: @unchecked Sendable {
    public let detectors: [any Detector]
    public let threshold: Double
    public let maxSpeedup: Double
    public let options: AnalyzerOptions

    private let storage = HistoryStorage()
    private let lock = NSLock()

    public init(_ options: AnalyzerOptions = AnalyzerOptions()) {
        self.options = options
        self.maxSpeedup = options.maxSpeedup
        self.detectors = options.detectors
            ?? (Detectors.defaults(maxSpeedup: options.maxSpeedup, baselineMs: options.baselineMs) + options.extraDetectors)
        self.threshold = options.threshold
    }

    public convenience init(detectors: [any Detector], threshold: Double = 0.8) {
        self.init(AnalyzerOptions(detectors: detectors, threshold: threshold))
    }

    /// Feed one sample. Returns an error (not thrown) when the sample is superhuman, otherwise `nil`.
    public func feed(_ sample: InputSample) -> SkydiveDetectedError? {
        let hits = inspect(sample).filter { $0.score >= threshold }
        return hits.isEmpty ? nil : SkydiveDetectedError(findings: hits, sample: sample, source: options.source)
    }

    /// Feed one sample and throw the ``SkydiveDetectedError`` if it is superhuman (`throw` mode).
    public func check(_ sample: InputSample) throws {
        if let error = feed(sample) { throw error }
    }

    /// All findings for a sample, including those below the threshold. The sample is recorded.
    public func inspect(_ sample: InputSample) -> [Finding] {
        lock.lock()
        defer { lock.unlock() }
        storage.push(sample, historySize: max(0, options.historySize), historyMs: options.historyMs)
        let context = DetectionContext(now: sample.t, storage: storage)
        var findings: [Finding] = []
        for detector in detectors {
            if let kinds = detector.kinds, !kinds.contains(sample.kind) { continue }
            if let finding = detector.inspect(sample, context: context) { findings.append(finding) }
        }
        return findings
    }

    public func reset() {
        lock.lock()
        defer { lock.unlock() }
        storage.clear()
        for detector in detectors { detector.reset() }
    }

    /// Number of samples currently retained.
    public var historyCount: Int {
        lock.lock()
        defer { lock.unlock() }
        return storage.all.count
    }
}
