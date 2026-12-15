package dev.antiskydive

/** Error code shared by every platform. */
public const val SKYDIVE_ERROR_CODE: String = "SKYDIVE_DETECTED"

/** Cross-platform error name (Web/iOS `SkydiveDetectedError`). */
public const val SKYDIVE_ERROR_NAME: String = "SkydiveDetectedError"

/**
 * The single, global error raised whenever superhuman input is detected, on every platform
 * (Web/iOS `SkydiveDetectedError`, Android `SkydiveDetectedException`).
 *
 * The strongest finding (highest [score]) provides [detector], [reason] and [score];
 * [speedup] is the maximum speedup over all [findings].
 *
 * @param findings findings that crossed the threshold, in any order (stored sorted by score desc).
 * @param sample the sample that triggered the detection.
 * @param source free-form label identifying the guard (e.g. `"checkout"`).
 * @param timestamp wall-clock epoch milliseconds.
 */
public class SkydiveDetectedException @JvmOverloads constructor(
    findings: List<Finding>,
    public val sample: InputSample,
    public val source: String? = null,
    public val timestamp: Long = System.currentTimeMillis(),
) : RuntimeException(buildMessage(findings, sample)) {

    /** Always `"SkydiveDetectedError"`, the cross-platform name. */
    public val name: String get() = SKYDIVE_ERROR_NAME

    /** Always `"SKYDIVE_DETECTED"`. */
    public val code: String get() = SKYDIVE_ERROR_CODE

    /** Findings sorted by score, strongest first. */
    public val findings: List<Finding> = findings.sortedByDescending { it.score }

    private val top: Finding = this.findings.firstOrNull() ?: Finding("unknown", "superhuman input", 1.0)

    /** Name of the strongest finding's detector. */
    public val detector: String get() = top.detector

    /** Explanation of the strongest finding. */
    public val reason: String get() = top.reason

    /** Score of the strongest finding. */
    public val score: Double get() = top.score

    /** Estimated multiple of human speed (max over findings), when measurable. */
    public val speedup: Double? = maxSpeedup(findings)

    /** Kind of the triggering sample. */
    public val kind: InputKind get() = sample.kind

    /**
     * JSON-safe payload with exactly the cross-platform keys (`name`, `code`, `message`,
     * `detector`, `reason`, `score`, `speedup`, `kind`, `source`, `timestamp`, `findings`).
     * Absent optional values (`speedup`, `source`) are omitted.
     */
    public fun toMap(): Map<String, Any?> {
        val m = LinkedHashMap<String, Any?>()
        m["name"] = name
        m["code"] = code
        m["message"] = message
        m["detector"] = detector
        m["reason"] = reason
        m["score"] = score
        speedup?.let { m["speedup"] = it }
        m["kind"] = kind.wire
        source?.let { m["source"] = it }
        m["timestamp"] = timestamp
        m["findings"] = findings.map { f ->
            val fm = LinkedHashMap<String, Any?>()
            fm["detector"] = f.detector
            fm["reason"] = f.reason
            fm["score"] = f.score
            f.speedup?.let { fm["speedup"] = it }
            fm["details"] = f.details
            fm
        }
        return m
    }

    /** [toMap] serialized as compact JSON, suitable for logs and report endpoints. */
    public fun toJson(): String = Json.stringify(toMap())

    override fun toString(): String = "$SKYDIVE_ERROR_NAME: $message"

    private companion object {
        private const val serialVersionUID = 1L

        fun maxSpeedup(findings: List<Finding>): Double? = findings.mapNotNull { it.speedup }.maxOrNull()

        fun buildMessage(findings: List<Finding>, sample: InputSample): String {
            val top = findings.maxByOrNull { it.score } ?: Finding("unknown", "superhuman input", 1.0)
            val speedup = maxSpeedup(findings)
            val suffix = if (speedup != null && speedup != 0.0) " (~${speedup.toFixed(1)}x human speed)" else ""
            return "[anti-skydive] Superhuman ${sample.kind.wire} input detected by \"${top.detector}\": ${top.reason}$suffix"
        }
    }
}

/** Cross-platform name for [SkydiveDetectedException]. */
public typealias SkydiveDetectedError = SkydiveDetectedException

/** `true` when [value] is a [SkydiveDetectedException] (also through `cause` chains). */
public fun isSkydiveError(value: Any?): Boolean {
    var t: Any? = value
    var depth = 0
    while (t is Throwable && depth++ < 16) {
        if (t is SkydiveDetectedException) return true
        t = t.cause
    }
    return false
}

/** Minimal dependency-free JSON writer for error payloads. */
internal object Json {
    fun stringify(value: Any?): String = StringBuilder().also { write(it, value) }.toString()

    private fun write(sb: StringBuilder, v: Any?) {
        when (v) {
            null -> sb.append("null")
            is String -> string(sb, v)
            is Boolean -> sb.append(v)
            is Double -> number(sb, v)
            is Float -> number(sb, v.toDouble())
            is Number -> sb.append(v.toString())
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, value) in v) {
                    if (!first) sb.append(',')
                    first = false
                    string(sb, k.toString())
                    sb.append(':')
                    write(sb, value)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (item in v) {
                    if (!first) sb.append(',')
                    first = false
                    write(sb, item)
                }
                sb.append(']')
            }
            is Array<*> -> write(sb, v.asList())
            is Enum<*> -> string(sb, v.toString())
            else -> string(sb, v.toString())
        }
    }

    private fun number(sb: StringBuilder, d: Double) {
        if (d.isNaN() || d.isInfinite()) sb.append("null") else sb.append(d.js())
    }

    private fun string(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c < ' ') sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
            }
        }
        sb.append('"')
    }
}
