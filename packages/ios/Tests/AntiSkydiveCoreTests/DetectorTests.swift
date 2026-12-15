import AntiSkydiveCore
import XCTest

/// Port of `packages/core/test/detectors.test.ts`, plus iOS-specific touch scenarios.
final class DetectorTests: XCTestCase {
    func testDefaultsNeverFlagSimulatedHumanAcrossManySeeds() {
        for seed in UInt32(1)...25 {
            XCTAssertEqual(runAnalyzer(Sim.humanSession(actions: 40, seed: seed)).count, 0, "seed \(seed)")
        }
    }

    func testDefaultsNeverFlagHumanTouchTapping() {
        for seed in UInt32(1)...25 {
            XCTAssertEqual(runAnalyzer(Sim.humanTouchSession(taps: 60, seed: seed)).count, 0, "seed \(seed)")
        }
    }

    func testDefaultsFlag26xSkydiveSession() throws {
        let errors = runAnalyzer(Sim.skydiveSession(actions: 30))
        XCTAssertFalse(errors.isEmpty)
        XCTAssertEqual(errors.first?.detector, "pointerTeleport")
        XCTAssertTrue(errors.contains { ($0.speedup ?? 0) > 20 })
    }

    func testDefaultsFlagSkydiveTapsOnTouchScreen() {
        // A computer-use agent tapping every 15 ms: touch is exempt from teleport, rate & interval catch it.
        var samples: [InputSample] = []
        for i in 0..<30 {
            let t = 1000 + Double(i) * 15
            samples.append(InputSample(kind: .touch, t: t, x: Double(i * 37 % 390), y: Double(i * 53 % 800), pointerType: "touch"))
        }
        let errors = runAnalyzer(samples)
        XCTAssertFalse(errors.isEmpty)
        XCTAssertEqual(errors.first?.kind, .touch)
        XCTAssertTrue(errors.contains { ($0.speedup ?? 0) > 20 })
    }

    // MARK: rateWindow

    func testRateWindowIgnoresKindsWithoutLimit() {
        let analyzer = SkydiveAnalyzer(detectors: [RateWindowDetector()])
        for t in 0..<200 { XCTAssertNil(analyzer.feed(InputSample(kind: .pointermove, t: Double(t)))) }
    }

    func testRateWindowFallbackAppliesToAllKinds() {
        let analyzer = SkydiveAnalyzer(detectors: [RateWindowDetector(maxEvents: KindTable(fallback: 3))])
        let results = (0..<4).map { analyzer.feed(InputSample(kind: .scroll, t: Double($0) * 10)) }
        XCTAssertEqual(results[3]?.detector, "rateWindow")
        XCTAssertEqual(results[3]?.reason, "4 scroll events in 1000ms (max 3)")
    }

    // MARK: minInterval

    func testMinIntervalRequiresConsecutiveFastIntervals() {
        let analyzer = SkydiveAnalyzer(detectors: [MinIntervalDetector(consecutive: 3)])
        XCTAssertNil(analyzer.feed(click(0)))
        XCTAssertNil(analyzer.feed(click(10)))
        XCTAssertNil(analyzer.feed(click(20)))
        let error = analyzer.feed(click(30))
        XCTAssertEqual(error?.detector, "minInterval")
        XCTAssertEqual(error?.speedup ?? 0, 40, accuracy: 0.5)
    }

    func testMinIntervalPerKindOverrides() {
        let analyzer = SkydiveAnalyzer(detectors: [MinIntervalDetector(minMs: [.keydown: 100], consecutive: 2)])
        _ = analyzer.feed(InputSample(kind: .keydown, t: 0))
        _ = analyzer.feed(InputSample(kind: .keydown, t: 80))
        XCTAssertEqual(analyzer.feed(InputSample(kind: .keydown, t: 160))?.detector, "minInterval")
    }

    func testMinIntervalKindsAreIndependent() {
        let analyzer = SkydiveAnalyzer(detectors: [MinIntervalDetector()])
        for i in 0..<10 {
            let kind: InputKind = i % 2 == 0 ? .touch : .click
            XCTAssertNil(analyzer.feed(InputSample(kind: kind, t: Double(i) * 50)))
        }
    }

    // MARK: timingRegularity

    func testTimingRegularityAcceptsNaturalJitter() {
        let analyzer = SkydiveAnalyzer(detectors: [TimingRegularityDetector()])
        for t in [0.0, 310, 590, 1010, 1260, 1700, 1950, 2400, 2610, 3100] {
            XCTAssertNil(analyzer.feed(click(t)))
        }
    }

    func testTimingRegularityIgnoresGapsAboveMaxGap() {
        let analyzer = SkydiveAnalyzer(detectors: [TimingRegularityDetector()])
        for i in 0...8 { XCTAssertNil(analyzer.feed(click(Double(i) * 2500))) }
    }

    func testTimingRegularityOnlyRunsForItsKinds() {
        let analyzer = SkydiveAnalyzer(detectors: [TimingRegularityDetector()])
        for i in 0...8 { XCTAssertNil(analyzer.feed(InputSample(kind: .input, t: Double(i) * 300))) }
    }

    // MARK: pointerTeleport

    func testPointerTeleportAcceptsFastContinuousFlick() {
        let analyzer = SkydiveAnalyzer(detectors: [PointerTeleportDetector()])
        _ = analyzer.feed(InputSample(kind: .pointermove, t: 0, x: 0, y: 0, pointerType: "mouse"))
        _ = analyzer.feed(InputSample(kind: .pointermove, t: 100, x: 400, y: 0, pointerType: "mouse"))
        XCTAssertNil(analyzer.feed(click(200, x: 405, y: 2, pointerType: "mouse")))
    }

    func testPointerTeleportExemptsPen() {
        let analyzer = SkydiveAnalyzer(detectors: [PointerTeleportDetector()])
        _ = analyzer.feed(InputSample(kind: .pointermove, t: 0, x: 10, y: 10, pointerType: "mouse"))
        XCTAssertNil(analyzer.feed(click(5, x: 800, y: 500, pointerType: "pen")))
    }

    func testPointerTeleportReason() {
        let analyzer = SkydiveAnalyzer(detectors: [PointerTeleportDetector()])
        _ = analyzer.feed(InputSample(kind: .pointermove, t: 0, x: 0, y: 0, pointerType: "mouse"))
        let error = analyzer.feed(click(5, x: 300, y: 400, pointerType: "mouse"))
        XCTAssertEqual(error?.reason, "pointer jumped 500px in 5.0ms without moving (100.0 px/ms)")
        XCTAssertEqual(error?.score, 1)
    }

    // MARK: pointerPath

    func testPointerPathFlagsLinearConstantSpeedPaths() {
        let analyzer = SkydiveAnalyzer(detectors: [PointerPathDetector()])
        var error: SkydiveDetectedError?
        for i in 0..<10 {
            error = analyzer.feed(InputSample(kind: .pointermove, t: Double(i) * 16, x: Double(i) * 20, y: Double(i) * 10, pointerType: "mouse"))
        }
        XCTAssertEqual(error?.detector, "pointerPath")
        XCTAssertEqual(error?.score, 0.85)
    }

    func testPointerPathIgnoresTouchMoves() {
        let analyzer = SkydiveAnalyzer(detectors: [PointerPathDetector()])
        for i in 0..<20 {
            XCTAssertNil(analyzer.feed(InputSample(kind: .pointermove, t: Double(i) * 16, x: Double(i) * 20, y: 0, pointerType: "touch")))
        }
    }

    func testPointerPathAcceptsCurvedPath() {
        let analyzer = SkydiveAnalyzer(detectors: [PointerPathDetector()])
        for i in 0..<10 {
            let x = Double(i) * 20
            XCTAssertNil(analyzer.feed(InputSample(kind: .pointermove, t: Double(i) * 16, x: x, y: sin(Double(i) / 3) * 15, pointerType: "mouse")))
        }
    }

    // MARK: syntheticEvents

    func testSyntheticEventsFlagsUntrustedOnly() {
        let analyzer = SkydiveAnalyzer(detectors: [SyntheticEventsDetector()])
        XCTAssertNil(analyzer.feed(InputSample(kind: .click, t: 0, trusted: true)))
        XCTAssertNil(analyzer.feed(InputSample(kind: .click, t: 1)))
        let error = analyzer.feed(InputSample(kind: .click, t: 2, trusted: false))
        XCTAssertEqual(error?.detector, "syntheticEvents")
        XCTAssertEqual(error?.reason, "untrusted (script-dispatched) click event")
        XCTAssertNil(error?.speedup)
    }

    // MARK: stats

    func testStatsMatchWebFormulas() {
        XCTAssertEqual(SkydiveStats.median([3, 1, 2]), 2)
        XCTAssertEqual(SkydiveStats.median([4, 1, 2, 3]), 2.5)
        XCTAssertEqual(SkydiveStats.stddev([2, 4, 4, 4, 5, 5, 7, 9]), 2.138, accuracy: 0.001)
        XCTAssertEqual(SkydiveStats.coefficientOfVariation([10, 10, 10]), 0)
        XCTAssertEqual(SkydiveStats.timingEntropy([10, 10, 10, 10]), 0)
        XCTAssertEqual(SkydiveStats.timingEntropy([5, 15]), 1)
        XCTAssertEqual(SkydiveStats.pointLineDistance(5, 5, 0, 0, 10, 0), 5)
        XCTAssertEqual(SkydiveStats.clamp01(1.4), 1)
        XCTAssertEqual(SkydiveStats.clamp01(-1), 0)
    }
}
