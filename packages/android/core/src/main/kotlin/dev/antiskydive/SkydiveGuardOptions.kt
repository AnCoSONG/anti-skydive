package dev.antiskydive

/** Monotonic millisecond clock. */
public fun interface SkydiveClock {
    public fun now(): Double
}

/** Native signals a platform guard observes (Web: `ObservedSignal`). */
public enum class ObservedSignal {
    /** Touch-up inside a tap / mouse click → [InputKind.CLICK]. */
    CLICK,

    /** Mouse or stylus press → [InputKind.POINTER_DOWN]. */
    POINTER_DOWN,

    /** Mouse / stylus movement and hover → [InputKind.POINTER_MOVE]. */
    POINTER_MOVE,

    /** Hardware or injected key presses (not repeats) → [InputKind.KEY_DOWN]. */
    KEY_DOWN,

    /** Text changes (accessibility events, `TextWatcher` helper) → [InputKind.INPUT]. */
    INPUT,

    /** Activity resumes → [InputKind.NAVIGATION]. */
    NAVIGATION,

    /** Finger touch-down → [InputKind.TOUCH]. */
    TOUCH,

    /** End of a drag gesture → [InputKind.SCROLL]. */
    SCROLL,

    /** Clicks performed by accessibility services without physical input → [InputKind.CLICK]. */
    ACCESSIBILITY_ACTION,
}

/**
 * Guard options. Names and defaults mirror the Web `GuardOptions` and the cross-platform
 * contract. Mutable for a Kotlin DSL / Java setters; a guard snapshots the values when created.
 *
 * ```kotlin
 * AntiSkydive.install(application) {
 *     mode = SkydiveMode.REPORT
 *     reportUrl = "https://example.com/skydive"
 *     block = true
 * }
 * ```
 */
public class SkydiveGuardOptions {
    /** See [SkydiveMode]. Default [SkydiveMode.EVENT]. */
    public var mode: SkydiveMode = SkydiveMode.EVENT

    /**
     * Max sustained multiple of typical human speed before input counts as superhuman. Every
     * default speed threshold is `baseline / maxSpeedup`. Default `3`. Lower it (e.g. `2`) for
     * high-value flows, raise it for games. Ignored when [detectors] is set.
     */
    public var maxSpeedup: Double = Detectors.DEFAULT_MAX_SPEEDUP

    /** Per-kind human baselines (ms) overriding [Detectors.HUMAN_BASELINE_MS]. */
    public var baselineMs: Map<InputKind, Double> = emptyMap()

    /** A finding fires when `score >= threshold`. Default `0.8`. */
    public var threshold: Double = 0.8

    /** Max samples kept. Default `512`. */
    public var historySize: Int = 512

    /** Samples older than this are dropped. Default `10000` ms. */
    public var historyMs: Double = 10_000.0

    /** Min time between two dispatched detections; the detection is still returned. Default `1000` ms. */
    public var cooldownMs: Double = 1_000.0

    /**
     * Cancel the offending event and all following operations (not moves) for [blockForMs].
     * On Android a blocked gesture is cancelled for the views (`ACTION_CANCEL`). Default `false`.
     */
    public var block: Boolean = false

    /** How long to keep blocking after a detection. Default `2000` ms. */
    public var blockForMs: Double = 2_000.0

    /** Label copied to [SkydiveDetectedException.source]. */
    public var source: String? = null

    /** Replaces the default detectors when non-null. */
    public var detectors: List<Detector>? = null

    /** Appended to the default detectors (ignored when [detectors] is set). */
    public var extraDetectors: List<Detector> = emptyList()

    /** Local handler for this guard only, called after global handlers. */
    public var onDetect: ((SkydiveDetectedException) -> Unit)? = null

    /** Called in [SkydiveMode.REPORT] mode. */
    public var report: ((SkydiveDetectedException) -> Unit)? = null

    /** In [SkydiveMode.REPORT] mode, POST the error JSON here (requires the `INTERNET` permission). */
    public var reportUrl: String? = null

    /** Transport used for [reportUrl]. */
    public var reportSender: ReportSender = ReportSender.HTTP

    /**
     * Receives exceptions thrown in [SkydiveMode.THROW] mode from input the guard observes by
     * itself (window callbacks, Compose), where nobody can catch them. The default logs and
     * lets the app keep running; use `{ throw it }` to crash into your crash reporter.
     * Direct `feed()` / `record()` calls always throw to their caller.
     */
    public var fatalHandler: (SkydiveDetectedException) -> Unit = { e ->
        AntiSkydive.logger.log("uncaught ${e.name} in throw mode: ${e.message}", null)
    }

    /** Native signals to observe. Default: all of them. */
    public var observe: Set<ObservedSignal> = ObservedSignal.entries.toSet()

    /**
     * Android: injection signals that mark a sample `trusted = false`. Default: all signals
     * except `"obscured"`, which only indicates an overlay. See the Android docs for the list.
     */
    public var untrustedSignals: Set<String> = DEFAULT_UNTRUSTED_SIGNALS

    /**
     * Android: also mark clicks performed by an accessibility service (no physical input
     * before them) as untrusted. Default `false`, so screen-reader users are never flagged by
     * [Detectors.syntheticEvents]; speed detectors still apply to them like to everyone.
     */
    public var accessibilityActionsUntrusted: Boolean = false

    /** Monotonic clock in ms, overridable for tests. `null` uses the platform default. */
    public var clock: SkydiveClock? = null

    /** Builds the analyzer options from these values. */
    public fun analyzerOptions(): AnalyzerOptions =
        AnalyzerOptions(detectors, extraDetectors, threshold, historySize, historyMs, source, maxSpeedup, baselineMs)

    public companion object {
        /** See [untrustedSignals]. */
        @JvmField
        public val DEFAULT_UNTRUSTED_SIGNALS: Set<String> = setOf(
            "virtual-device",
            "unregistered-device",
            "unknown-tool",
            "unknown-source",
            "generated-gesture",
            "virtual-key",
            "accessibility-action",
        )
    }
}

/** Kotlin DSL helper: `skydiveGuardOptions { mode = SkydiveMode.THROW }`. */
public inline fun skydiveGuardOptions(block: SkydiveGuardOptions.() -> Unit): SkydiveGuardOptions =
    SkydiveGuardOptions().apply(block)
