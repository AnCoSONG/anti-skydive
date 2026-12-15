import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
#if canImport(AntiSkydiveCore)
@_exported import AntiSkydiveCore
#endif

/// Native signals a ``SkydiveGuard`` observes. Same names as the Web `ObservedSignal`.
public enum ObservedSignal: String, CaseIterable, Hashable, Sendable {
    /// Touch-up inside (tap) and programmatic `sendActions(for: .touchUpInside)`.
    case click
    /// Trackpad / mouse button down (iPadOS pointer).
    case pointerdown
    /// Trackpad / mouse drags (iPadOS pointer). Finger moves are never recorded.
    case pointermove
    /// Hardware keyboard key down. Characters are never recorded.
    case keydown
    /// `UITextField` / `UITextView` text changes.
    case input
    /// Only via ``SkydiveGuard/record(_:x:y:pointerType:trusted:target:)``.
    case submit
    /// `UIViewController.viewDidAppear` of non-container controllers.
    case navigation
    /// Finger / Pencil touch-down.
    case touch
}

/// Options for ``SkydiveGuard``: analyzer options, dispatch options and guard behaviour.
/// Defaults match the cross-platform contract.
public struct GuardOptions {
    // MARK: Analyzer

    /// Detection strategies. `nil` uses ``Detectors/defaults()``.
    public var detectors: [any Detector]?
    /// Extra detectors appended to the defaults (ignored when ``detectors`` is set).
    public var extraDetectors: [any Detector]
    /// Max sustained multiple of typical human speed; every default speed threshold derives
    /// from it. Default `3`. Lower it (e.g. `2`) for high-value flows, raise it for games.
    public var maxSpeedup: Double
    /// Per-kind human baselines (ms) overriding ``Detectors/humanBaselineMs``.
    public var baselineMs: KindTable<Double>?
    /// A finding fires when `score >= threshold`. Default `0.8`.
    public var threshold: Double
    /// Max samples kept. Default `512`.
    public var historySize: Int
    /// Samples older than this (ms) are dropped. Default `10000`.
    public var historyMs: Double
    /// Label copied to the error (e.g. `"checkout"`).
    public var source: String?

    // MARK: Dispatch

    /// Default ``SkydiveMode/event``.
    public var mode: SkydiveMode
    /// Local handler for this guard only, called after global handlers.
    public var onDetect: ((SkydiveDetectedError) -> Void)?
    /// Called in ``SkydiveMode/report`` mode.
    public var report: ((SkydiveDetectedError) -> Void)?
    /// In ``SkydiveMode/report`` mode, POST the error JSON here.
    public var reportURL: URL?
    /// Session used for ``reportURL``. Default `URLSession.shared`.
    public var urlSession: URLSession?
    /// Receives the error in ``SkydiveMode/throw`` mode when it is raised from a UIKit event or a
    /// non-throwing entry point. Default: log through ``AntiSkydive/log``, never crash.
    public var fatalHandler: (SkydiveDetectedError) -> Void

    // MARK: Guard

    /// Cancel the offending input and every following operation (not moves) for ``blockForMs``. Default `false`.
    public var block: Bool
    /// How long to keep blocking after a detection. Default `2000`.
    public var blockForMs: Double
    /// Minimum time between two dispatched detections (blocking is unaffected). Default `1000`.
    public var cooldownMs: Double
    /// Which native signals to observe. Default: all of them.
    public var observe: Set<ObservedSignal>
    /// Start observing immediately. Default `true`.
    public var autoStart: Bool
    /// Monotonic clock in ms, overridable for tests. Default `ProcessInfo.systemUptime * 1000`,
    /// the same clock as `UIEvent.timestamp`.
    public var now: () -> Double

    public init(
        detectors: [any Detector]? = nil,
        extraDetectors: [any Detector] = [],
        maxSpeedup: Double = Detectors.defaultMaxSpeedup,
        baselineMs: KindTable<Double>? = nil,
        threshold: Double = 0.8,
        historySize: Int = 512,
        historyMs: Double = 10_000,
        source: String? = nil,
        mode: SkydiveMode = .event,
        onDetect: ((SkydiveDetectedError) -> Void)? = nil,
        report: ((SkydiveDetectedError) -> Void)? = nil,
        reportURL: URL? = nil,
        urlSession: URLSession? = nil,
        fatalHandler: ((SkydiveDetectedError) -> Void)? = nil,
        block: Bool = false,
        blockForMs: Double = 2000,
        cooldownMs: Double = 1000,
        observe: Set<ObservedSignal> = Set(ObservedSignal.allCases),
        autoStart: Bool = true,
        now: (() -> Double)? = nil
    ) {
        self.detectors = detectors
        self.extraDetectors = extraDetectors
        self.maxSpeedup = maxSpeedup
        self.baselineMs = baselineMs
        self.threshold = threshold
        self.historySize = historySize
        self.historyMs = historyMs
        self.source = source
        self.mode = mode
        self.onDetect = onDetect
        self.report = report
        self.reportURL = reportURL
        self.urlSession = urlSession
        self.fatalHandler = fatalHandler ?? { AntiSkydive.log("[anti-skydive] \($0.message)") }
        self.block = block
        self.blockForMs = blockForMs
        self.cooldownMs = cooldownMs
        self.observe = observe
        self.autoStart = autoStart
        self.now = now ?? { ProcessInfo.processInfo.systemUptime * 1000 }
    }

    public var analyzerOptions: AnalyzerOptions {
        AnalyzerOptions(
            detectors: detectors,
            extraDetectors: extraDetectors,
            maxSpeedup: maxSpeedup,
            baselineMs: baselineMs,
            threshold: threshold,
            historySize: historySize,
            historyMs: historyMs,
            source: source
        )
    }

    public var dispatchOptions: DispatchOptions {
        DispatchOptions(mode: mode, onDetect: onDetect, report: report, reportURL: reportURL, urlSession: urlSession)
    }
}

/// Binds a ``SkydiveAnalyzer`` to the app's input and routes detections through global handlers
/// and the configured ``SkydiveMode``. The Swift counterpart of the Web `createSkydiveGuard`.
///
/// On iOS / iPadOS / tvOS, ``start()`` intercepts `UIApplication.sendEvent(_:)` (touches, Pencil,
/// trackpad, hardware keys), programmatic `UIControl` actions, view-controller appearances and
/// text changes. Elsewhere (Linux, macOS without UIKit) it is an inert guard that still accepts
/// ``record(_:x:y:pointerType:trusted:target:)`` and ``feed(_:)``.
///
/// ```swift
/// let checkoutGuard = SkydiveGuard(GuardOptions(source: "checkout", mode: .event, block: true))
/// AntiSkydive.onSkydive { error in Telemetry.send(error) }
/// ```
///
/// Thread-safe. UIKit events are handled on the main thread.
public final class SkydiveGuard: @unchecked Sendable {
    public let analyzer: SkydiveAnalyzer
    public let options: GuardOptions

    private let lock = NSLock()
    private var _running = false
    private var _lastError: SkydiveDetectedError?
    private var lastDispatchAt = -Double.infinity
    private var blockUntil = -Double.infinity

    public init(_ options: GuardOptions = GuardOptions()) {
        self.options = options
        self.analyzer = SkydiveAnalyzer(options.analyzerOptions)
        if options.autoStart { start() }
    }

    deinit {
        #if canImport(UIKit) && os(iOS)
        SkydiveUIKitBridge.unregister(self)
        #endif
    }

    /// `true` while the guard observes native input.
    public var running: Bool {
        lock.lock()
        defer { lock.unlock() }
        return _running
    }

    /// Last dispatched detection, if any.
    public var lastError: SkydiveDetectedError? {
        lock.lock()
        defer { lock.unlock() }
        return _lastError
    }

    /// `true` while the guard is blocking input after a detection.
    public var blocking: Bool {
        isBlocking(at: options.now())
    }

    func isBlocking(at t: Double) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return t < blockUntil
    }

    /// Start observing native input. No-op when already running or when UIKit is unavailable.
    public func start() {
        lock.lock()
        if _running {
            lock.unlock()
            return
        }
        _running = true
        lock.unlock()
        #if canImport(UIKit) && os(iOS)
        SkydiveUIKitBridge.register(self)
        #endif
    }

    public func stop() {
        lock.lock()
        _running = false
        lock.unlock()
        #if canImport(UIKit) && os(iOS)
        SkydiveUIKitBridge.unregister(self)
        #endif
    }

    /// Feed a fully-formed sample. Returns every detection; dispatch is rate-limited by `cooldownMs`.
    @discardableResult
    public func feed(_ sample: InputSample) -> SkydiveDetectedError? {
        let outcome = process(sample)
        deliver(outcome)
        return outcome.error
    }

    /// Manually record an operation (custom actions, submits, navigation, API calls...) at `now()`.
    @discardableResult
    public func record(
        _ kind: InputKind,
        x: Double? = nil,
        y: Double? = nil,
        pointerType: String? = nil,
        trusted: Bool? = nil,
        target: String? = nil
    ) -> SkydiveDetectedError? {
        feed(InputSample(kind: kind, t: options.now(), x: x, y: y, pointerType: pointerType, trusted: trusted, target: target))
    }

    /// Like ``feed(_:)`` but throws when the sample is superhuman, in every mode. In
    /// ``SkydiveMode/throw`` mode the error is thrown instead of going to `fatalHandler`.
    /// Use it to guard sensitive operations:
    ///
    /// ```swift
    /// try checkoutGuard.check(.submit, target: "pay-button")
    /// ```
    public func check(_ sample: InputSample) throws {
        let outcome = process(sample)
        if let error = outcome.dispatch {
            try? AntiSkydive.dispatch(error, options: options.dispatchOptions, sender: self)
        }
        if let error = outcome.error { throw error }
    }

    /// ``check(_:)`` for an operation happening now.
    public func check(_ kind: InputKind, target: String? = nil) throws {
        try check(InputSample(kind: kind, t: options.now(), target: target))
    }

    public func reset() {
        analyzer.reset()
        lock.lock()
        _lastError = nil
        lastDispatchAt = -.infinity
        blockUntil = -.infinity
        lock.unlock()
    }

    struct Outcome {
        /// Detection for this sample (also during cooldown).
        var error: SkydiveDetectedError?
        /// Detection to dispatch (outside cooldown).
        var dispatch: SkydiveDetectedError?
        /// The native event should be cancelled.
        var cancel: Bool
    }

    /// Analyze and update guard state; dispatching is left to the caller so it happens outside locks.
    func process(_ sample: InputSample) -> Outcome {
        let error = analyzer.feed(sample)
        lock.lock()
        defer { lock.unlock() }
        let wasBlocking = options.block && sample.t < blockUntil
        guard let error else {
            return Outcome(error: nil, dispatch: nil, cancel: wasBlocking && sample.kind != .pointermove)
        }
        if options.block { blockUntil = sample.t + options.blockForMs }
        if sample.t - lastDispatchAt < options.cooldownMs {
            return Outcome(error: error, dispatch: nil, cancel: options.block)
        }
        lastDispatchAt = sample.t
        _lastError = error
        return Outcome(error: error, dispatch: error, cancel: options.block)
    }

    /// Process a sample coming from a native event and dispatch; returns whether to cancel the event.
    func handleNative(_ sample: InputSample) -> Bool {
        let outcome = process(sample)
        deliver(outcome)
        return outcome.cancel
    }

    private func deliver(_ outcome: Outcome) {
        guard let error = outcome.dispatch else { return }
        do {
            try AntiSkydive.dispatch(error, options: options.dispatchOptions, sender: self)
        } catch let error as SkydiveDetectedError {
            options.fatalHandler(error)
        } catch {}
    }
}
