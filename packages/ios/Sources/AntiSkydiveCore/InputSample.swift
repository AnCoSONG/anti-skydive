import Foundation

/// The kind of operation a sample represents.
///
/// Raw values are identical on every platform (see the cross-platform contract), so reports
/// from Web, iOS and Android can be aggregated by one backend.
///
/// Native mapping on iOS: a tap is ``touch`` on touch-down and ``click`` on touch-up inside;
/// hardware keys are ``keydown``; screen transitions are ``navigation``; text changes are ``input``.
public enum InputKind: String, Codable, CaseIterable, Hashable, Sendable {
    case click
    case pointerdown
    case pointermove
    case keydown
    case input
    case submit
    case navigation
    case scroll
    case touch
    case custom
}

/// A single normalized input observation. Platform bindings convert native events into samples.
public struct InputSample: Codable, Hashable, Sendable {
    public var kind: InputKind
    /// Monotonic timestamp in milliseconds (`CACurrentMediaTime() * 1000` / `UIEvent.timestamp * 1000`).
    public var t: Double
    public var x: Double?
    public var y: Double?
    /// `"mouse"`, `"touch"`, `"pen"` or a platform-specific value.
    public var pointerType: String?
    /// `false` when the platform reports a synthetic (programmatically dispatched) event.
    public var trusted: Bool?
    /// Optional free-form label of the target (accessibility identifier, view controller, route...).
    public var target: String?

    public init(
        kind: InputKind,
        t: Double,
        x: Double? = nil,
        y: Double? = nil,
        pointerType: String? = nil,
        trusted: Bool? = nil,
        target: String? = nil
    ) {
        self.kind = kind
        self.t = t
        self.x = x
        self.y = y
        self.pointerType = pointerType
        self.trusted = trusted
        self.target = target
    }
}

/// A per-``InputKind`` table of values with an optional fallback, mirroring the Web
/// `Partial<Record<InputKind | 'default', T>>` option shape.
///
/// ```swift
/// RateWindowDetector(maxEvents: [.click: 5])
/// MinIntervalDetector(minMs: KindTable([.keydown: 100], fallback: 50))
/// ```
public struct KindTable<Value>: ExpressibleByDictionaryLiteral {
    public var values: [InputKind: Value]
    /// Used for kinds without an explicit entry (the Web `default` key).
    public var fallback: Value?

    public init(_ values: [InputKind: Value] = [:], fallback: Value? = nil) {
        self.values = values
        self.fallback = fallback
    }

    public init(dictionaryLiteral elements: (InputKind, Value)...) {
        self.init(Dictionary(elements, uniquingKeysWith: { _, last in last }))
    }

    public subscript(kind: InputKind) -> Value? {
        values[kind] ?? fallback
    }

    /// Entries of `overrides` win over `self` (the Web `{ ...defaults, ...options }` spread).
    public func merging(_ overrides: KindTable<Value>?) -> KindTable<Value> {
        guard let overrides else { return self }
        return KindTable(
            values.merging(overrides.values, uniquingKeysWith: { _, new in new }),
            fallback: overrides.fallback ?? fallback
        )
    }
}

extension KindTable: Sendable where Value: Sendable {}
extension KindTable: Equatable where Value: Equatable {}
