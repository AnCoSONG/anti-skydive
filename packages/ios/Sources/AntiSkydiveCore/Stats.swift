import Foundation

/// Statistics helpers shared by the built-in detectors. Formulas match the Web core `stats.ts`.
public enum SkydiveStats {
    public static func intervals(_ ts: [Double]) -> [Double] {
        guard ts.count > 1 else { return [] }
        var out: [Double] = []
        out.reserveCapacity(ts.count - 1)
        for i in 1..<ts.count { out.append(ts[i] - ts[i - 1]) }
        return out
    }

    public static func mean(_ xs: [Double]) -> Double {
        guard !xs.isEmpty else { return 0 }
        return xs.reduce(0, +) / Double(xs.count)
    }

    /// Sample standard deviation (n - 1).
    public static func stddev(_ xs: [Double]) -> Double {
        guard xs.count >= 2 else { return 0 }
        let m = mean(xs)
        var s = 0.0
        for x in xs { s += (x - m) * (x - m) }
        return (s / Double(xs.count - 1)).squareRoot()
    }

    /// Coefficient of variation (stddev / mean). Humans are noisy: typically 0.2 - 0.6 for taps and keys.
    public static func coefficientOfVariation(_ xs: [Double]) -> Double {
        let m = mean(xs)
        return m > 0 ? stddev(xs) / m : 0
    }

    public static func median(_ xs: [Double]) -> Double {
        guard !xs.isEmpty else { return 0 }
        let s = xs.sorted()
        let mid = s.count / 2
        return s.count % 2 == 1 ? s[mid] : (s[mid - 1] + s[mid]) / 2
    }

    /// Shannon entropy (bits) of values bucketed into `binMs` bins. Scripted timing collapses into 1-2 bins.
    public static func timingEntropy(_ xs: [Double], binMs: Double = 10) -> Double {
        guard !xs.isEmpty else { return 0 }
        var counts: [Double: Int] = [:]
        for x in xs { counts[(x / binMs).rounded(.down), default: 0] += 1 }
        var h = 0.0
        let n = Double(xs.count)
        for c in counts.values {
            let p = Double(c) / n
            h -= p * log2(p)
        }
        return h
    }

    public static func distance(_ ax: Double, _ ay: Double, _ bx: Double, _ by: Double) -> Double {
        hypot(bx - ax, by - ay)
    }

    /// Perpendicular distance from point P to the line through A and B.
    public static func pointLineDistance(
        _ px: Double, _ py: Double, _ ax: Double, _ ay: Double, _ bx: Double, _ by: Double
    ) -> Double {
        let len = distance(ax, ay, bx, by)
        if len == 0 { return distance(px, py, ax, ay) }
        return abs((bx - ax) * (ay - py) - (ax - px) * (by - ay)) / len
    }

    public static func clamp01(_ x: Double) -> Double {
        x < 0 ? 0 : (x > 1 ? 1 : x)
    }
}

/// Number formatting identical to JavaScript, so `reason` / `message` strings match the Web SDK.
enum JSNumber {
    /// `Number.prototype.toFixed(digits)`.
    static func fixed(_ x: Double, _ digits: Int) -> String {
        guard x.isFinite else { return x.isNaN ? "NaN" : (x > 0 ? "Infinity" : "-Infinity") }
        let s = String(format: "%.\(digits)f", x)
        return s.hasPrefix("-") && Double(s) == 0 ? String(s.dropFirst()) : s
    }

    /// `String(number)` for the values detectors print (integers and short decimals).
    static func string(_ x: Double) -> String {
        guard x.isFinite else { return x.isNaN ? "NaN" : (x > 0 ? "Infinity" : "-Infinity") }
        if x == x.rounded(), abs(x) < 1e15 { return String(Int64(x)) }
        return "\(x)"
    }
}
