package dev.antiskydive

/**
 * Kind of operation a sample represents. [wire] is the cross-platform name used in
 * JSON payloads (identical to the Web `InputKind` strings).
 *
 * Native mapping: a tap is [TOUCH] (on touch-down) and [CLICK] (on touch-up inside), hardware
 * keys are [KEY_DOWN], screen transitions are [NAVIGATION] and text changes are [INPUT].
 */
public enum class InputKind(public val wire: String) {
    CLICK("click"),
    POINTER_DOWN("pointerdown"),
    POINTER_MOVE("pointermove"),
    KEY_DOWN("keydown"),
    INPUT("input"),
    SUBMIT("submit"),
    NAVIGATION("navigation"),
    SCROLL("scroll"),
    TOUCH("touch"),
    CUSTOM("custom");

    override fun toString(): String = wire

    public companion object {
        /** Looks up a kind by its cross-platform [wire] name. */
        @JvmStatic
        public fun fromWire(wire: String): InputKind? = entries.firstOrNull { it.wire == wire }
    }
}

/** Well-known values for [InputSample.pointerType]. */
public object PointerType {
    public const val MOUSE: String = "mouse"
    public const val TOUCH: String = "touch"
    public const val PEN: String = "pen"
}

/**
 * A single normalized input observation. Platform bindings convert native events into samples.
 *
 * @property kind what kind of operation this is.
 * @property t monotonic timestamp in milliseconds (`SystemClock.uptimeMillis` on Android).
 * @property x horizontal position in pixels, when known.
 * @property y vertical position in pixels, when known.
 * @property pointerType `"mouse"`, `"touch"`, `"pen"` (see [PointerType]) or another device name.
 * @property trusted `false` when the platform reports a synthetic / injected event, `null` when unknown.
 * @property target optional free-form label of the target (view id, route, screen name...).
 * @property signals Android extension (not part of the cross-platform JSON): names of the
 *   injection signals that made the binding mark this sample untrusted, e.g. `"virtual-device"`.
 */
public data class InputSample @JvmOverloads constructor(
    val kind: InputKind,
    val t: Double,
    val x: Double? = null,
    val y: Double? = null,
    val pointerType: String? = null,
    val trusted: Boolean? = null,
    val target: String? = null,
    val signals: Set<String> = emptySet(),
)

/**
 * One detector's verdict about a sample.
 *
 * @property detector name of the detector that produced the finding.
 * @property reason human readable explanation.
 * @property score confidence in `[0, 1]`; a detection fires when `score >= threshold`.
 * @property speedup estimated multiple of human speed (e.g. `26.0` for 26x), when measurable.
 * @property details detector-specific, JSON-friendly diagnostic values.
 */
public data class Finding @JvmOverloads constructor(
    val detector: String,
    val reason: String,
    val score: Double,
    val speedup: Double? = null,
    val details: Map<String, Any?> = emptyMap(),
)

/** What a [Detector] can see while inspecting a sample. */
public interface DetectionContext {
    /** Timestamp of the sample being inspected. */
    public val now: Double

    /** Recent samples, oldest first, **including** the current one. */
    public fun history(): List<InputSample>

    /** Recent samples of [kind], oldest first, including the current one if it matches. */
    public fun history(kind: InputKind): List<InputSample>

    /** Recent samples whose kind is in [kinds], oldest first. */
    public fun history(kinds: Collection<InputKind>): List<InputSample>
}

/**
 * A pluggable detection strategy. Most detectors derive everything from
 * [DetectionContext.history]; stateful ones (like `pointerTeleport`) clear their state in [reset].
 *
 * An analyzer invokes its detectors under its own lock. Do not share a stateful detector instance
 * between analyzers.
 */
public interface Detector {
    /** Name reported in [Finding.detector] and [SkydiveDetectedException.detector]. */
    public val name: String

    /** Kinds this detector cares about; `null` receives every sample. */
    public val kinds: Set<InputKind>? get() = null

    /** Returns a finding for [sample], or `null` when it looks human. */
    public fun inspect(sample: InputSample, ctx: DetectionContext): Finding?

    /** Clears any internal state. Called by [SkydiveAnalyzer.reset]. */
    public fun reset() {}
}

/**
 * Creates a [Detector] from a lambda.
 *
 * ```kotlin
 * val noPaste = Detector("noPaste", setOf(InputKind.CUSTOM)) { s, _ ->
 *     if (s.target == "paste") Finding("noPaste", "pasted", 0.9) else null
 * }
 * ```
 */
public fun Detector(
    name: String,
    kinds: Set<InputKind>? = null,
    inspect: (sample: InputSample, ctx: DetectionContext) -> Finding?,
): Detector {
    val n = name
    val k = kinds
    return object : Detector {
        override val name: String = n
        override val kinds: Set<InputKind>? = k
        override fun inspect(sample: InputSample, ctx: DetectionContext): Finding? = inspect(sample, ctx)
    }
}

/**
 * How a dispatched detection is surfaced after global handlers ran.
 *
 * - [EVENT] (default): emitted on [AntiSkydive.events].
 * - [THROW]: the [SkydiveDetectedException] is thrown from `feed()` / `record()`.
 * - [REPORT]: passed to the `report` lambda and/or POSTed to `reportUrl`; nothing is thrown.
 */
public enum class SkydiveMode { THROW, EVENT, REPORT }
