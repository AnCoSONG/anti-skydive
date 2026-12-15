import Foundation

/// The single, global error raised whenever superhuman input is detected, on every platform
/// (Web `SkydiveDetectedError`, Android `SkydiveDetectedException`).
///
/// Its `Codable` form is identical to the Web `toJSON()` payload:
///
/// ```json
/// { "name": "SkydiveDetectedError", "code": "SKYDIVE_DETECTED", "message": "...",
///   "detector": "minInterval", "reason": "...", "score": 0.97, "speedup": 26.7,
///   "kind": "click", "source": "checkout", "timestamp": 1765771200000, "findings": [...] }
/// ```
public struct SkydiveDetectedError: Error, Codable, Hashable, Sendable, CustomStringConvertible {
    public static let errorCode = "SKYDIVE_DETECTED"

    public let name: String
    /// Always ``errorCode`` (`"SKYDIVE_DETECTED"`).
    public let code: String
    public let message: String
    /// Detector of the strongest finding.
    public let detector: String
    public let reason: String
    public let score: Double
    /// Estimated multiple of human speed (max over findings), if measurable.
    public let speedup: Double?
    public let kind: InputKind
    /// Label of the guard that raised the error (e.g. `"checkout"`).
    public let source: String?
    /// Wall-clock epoch milliseconds.
    public let timestamp: Double
    /// Findings sorted by `score`, strongest first.
    public let findings: [Finding]
    /// The sample that triggered the detection. Not part of the JSON payload.
    public let sample: InputSample?

    private enum CodingKeys: String, CodingKey {
        case name, code, message, detector, reason, score, speedup, kind, source, timestamp, findings
    }

    public init(findings: [Finding], sample: InputSample, source: String? = nil, timestamp: Date = Date()) {
        let sorted = findings.enumerated()
            .sorted { $0.element.score != $1.element.score ? $0.element.score > $1.element.score : $0.offset < $1.offset }
            .map(\.element)
        let top = sorted.first ?? Finding(detector: "unknown", reason: "superhuman input", score: 1)
        let speedup = sorted.compactMap(\.speedup).max()
        var message = "[anti-skydive] Superhuman \(sample.kind.rawValue) input detected by \"\(top.detector)\": \(top.reason)"
        if let speedup, speedup != 0 {
            message += " (~\(JSNumber.fixed(speedup, 1))x human speed)"
        }
        self.name = "SkydiveDetectedError"
        self.code = Self.errorCode
        self.message = message
        self.detector = top.detector
        self.reason = top.reason
        self.score = top.score
        self.speedup = speedup
        self.kind = sample.kind
        self.source = source
        self.timestamp = (timestamp.timeIntervalSince1970 * 1000).rounded(.down)
        self.findings = sorted
        self.sample = sample
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try c.decode(String.self, forKey: .name)
        code = try c.decode(String.self, forKey: .code)
        message = try c.decode(String.self, forKey: .message)
        detector = try c.decode(String.self, forKey: .detector)
        reason = try c.decode(String.self, forKey: .reason)
        score = try c.decode(Double.self, forKey: .score)
        speedup = try c.decodeIfPresent(Double.self, forKey: .speedup)
        kind = try c.decode(InputKind.self, forKey: .kind)
        source = try c.decodeIfPresent(String.self, forKey: .source)
        timestamp = try c.decode(Double.self, forKey: .timestamp)
        findings = try c.decode([Finding].self, forKey: .findings)
        sample = nil
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(name, forKey: .name)
        try c.encode(code, forKey: .code)
        try c.encode(message, forKey: .message)
        try c.encode(detector, forKey: .detector)
        try c.encode(reason, forKey: .reason)
        try c.encode(score, forKey: .score)
        try c.encodeIfPresent(speedup, forKey: .speedup)
        try c.encode(kind, forKey: .kind)
        try c.encodeIfPresent(source, forKey: .source)
        try c.encode(timestamp, forKey: .timestamp)
        try c.encode(findings, forKey: .findings)
    }

    /// JSON payload (`Data`), suitable for logging or POSTing to a backend.
    public func jsonData() throws -> Data {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        return try encoder.encode(self)
    }

    public var description: String { message }
}

extension SkydiveDetectedError: LocalizedError {
    public var errorDescription: String? { message }
}

/// `true` when `error` is a ``SkydiveDetectedError`` (the Swift counterpart of Web `isSkydiveError`).
public func isSkydiveError(_ error: Error?) -> Bool {
    error is SkydiveDetectedError
}
