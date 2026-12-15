package dev.antiskydive

/**
 * Platform-independent half of a guard: analyzer, cooldown, blocking and dispatch, with the
 * exact semantics of the Web `createSkydiveGuard().feed()`. Platform bindings (the Android
 * `SkydiveGuard`, Compose) convert native events into samples and call [feed].
 *
 * Thread-safe. Dispatch (handlers, `onDetect`, throwing) happens outside the internal lock,
 * so handlers may call back into the engine.
 */
public class SkydiveGuardEngine @JvmOverloads constructor(
    options: SkydiveGuardOptions = SkydiveGuardOptions(),
    private val clock: SkydiveClock = options.clock ?: SystemClock,
) {
    /** The underlying pure engine. */
    public val analyzer: SkydiveAnalyzer = SkydiveAnalyzer(options.analyzerOptions())

    private val mode = options.mode
    private val block = options.block
    private val blockForMs = options.blockForMs
    private val cooldownMs = options.cooldownMs
    private val onDetect = options.onDetect
    private val report = options.report
    private val reportUrl = options.reportUrl
    private val reportSender = options.reportSender

    private val lock = Any()
    private var lastDispatchAt = Double.NEGATIVE_INFINITY
    private var blockUntil = Double.NEGATIVE_INFINITY

    @Volatile
    private var _lastError: SkydiveDetectedException? = null

    /** Last dispatched detection, if any. */
    public val lastError: SkydiveDetectedException? get() = _lastError

    /** `true` while blocking input after a detection. */
    public val blocking: Boolean get() = synchronized(lock) { clock.now() < blockUntil }

    /** Current time of this engine's clock. */
    public fun now(): Double = clock.now()

    /**
     * Feeds a fully formed sample.
     *
     * @param cancel invoked synchronously when the sample's native event must be cancelled
     *   (only when `block` is enabled), before any dispatch.
     * @return the detection, also during cooldown (when it is not dispatched again), or `null`.
     * @throws SkydiveDetectedException in [SkydiveMode.THROW] mode when the detection is dispatched.
     */
    @JvmOverloads
    public fun feed(sample: InputSample, cancel: Runnable? = null): SkydiveDetectedException? {
        val error: SkydiveDetectedException?
        val shouldCancel: Boolean
        val shouldDispatch: Boolean
        synchronized(lock) {
            error = analyzer.feed(sample)
            if (error == null) {
                shouldCancel = block && sample.t < blockUntil && sample.kind != InputKind.POINTER_MOVE
                shouldDispatch = false
            } else {
                if (block) blockUntil = sample.t + blockForMs
                shouldCancel = block
                shouldDispatch = sample.t - lastDispatchAt >= cooldownMs
                if (shouldDispatch) {
                    lastDispatchAt = sample.t
                    _lastError = error
                }
            }
        }
        if (shouldCancel) cancel?.run()
        if (error != null && shouldDispatch) {
            dispatchSkydive(error, mode, onDetect, report, reportUrl, reportSender)
        }
        return error
    }

    /** Records an operation of [kind] at the current time (custom actions, navigation, API calls...). */
    @JvmOverloads
    public fun record(
        kind: InputKind,
        x: Double? = null,
        y: Double? = null,
        pointerType: String? = null,
        trusted: Boolean? = null,
        target: String? = null,
    ): SkydiveDetectedException? = feed(InputSample(kind, clock.now(), x, y, pointerType, trusted, target))

    /** Clears history, cooldown, blocking and [lastError]. */
    public fun reset() {
        synchronized(lock) {
            analyzer.reset()
            _lastError = null
            lastDispatchAt = Double.NEGATIVE_INFINITY
            blockUntil = Double.NEGATIVE_INFINITY
        }
    }

    private object SystemClock : SkydiveClock {
        override fun now(): Double = System.nanoTime() / 1_000_000.0
    }
}
