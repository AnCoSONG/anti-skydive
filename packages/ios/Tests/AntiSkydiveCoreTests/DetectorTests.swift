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
        XCTAssertEqual(results[3]?.reason, "4 scroll events in 2000ms (max 3)")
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
            XCTAssertNil(analyzer.feed(InputSample(kind: kind, t: Double(i) * 80)))
        }
    }

    func testMinIntervalExemptsSameSpotTouchesButNotSpreadOutTaps() {
        // iOS maps the pointer rule to touches: hammering one button is human, hopping between
        // targets every 50 ms is not.
        let sameSpot = SkydiveAnalyzer(detectors: [MinIntervalDetector()])
        for i in 0..<10 {
            XCTAssertNil(sameSpot.feed(InputSample(kind: .touch, t: Double(i) * 50, x: 200 + Double(i % 3) * 5, y: 400, pointerType: "touch")))
        }
        let spread = SkydiveAnalyzer(detectors: [MinIntervalDetector()])
        let results = (0..<5).map { spread.feed(InputSample(kind: .touch, t: Double($0) * 50, x: Double($0 % 2) * 120, y: 400, pointerType: "touch")) }
        XCTAssertTrue(results[0..<4].allSatisfy { $0 == nil })
        XCTAssertEqual(results[4]?.detector, "minInterval")
        XCTAssertEqual(results[4]?.reason, "4 consecutive touch intervals below 133ms (median 50.0ms)")
    }

    func testMinIntervalSameSpotPxZeroDisablesExemption() {
        let analyzer = SkydiveAnalyzer(detectors: [MinIntervalDetector(sameSpotPx: 0)])
        let results = (0..<5).map { analyzer.feed(click(Double($0) * 20, x: 100, y: 100)) }
        XCTAssertEqual(results[4]?.detector, "minInterval")
    }

    func testDerivedLimitsAtDefaultMaxSpeedup() {
        let min = MinIntervalDetector()
        XCTAssertEqual(min.limit(for: .click) ?? 0, 133.33, accuracy: 0.01)
        XCTAssertEqual(min.limit(for: .keydown), 60)
        XCTAssertEqual(min.limit(for: .input), 60)
        XCTAssertEqual(min.limit(for: .submit), 1000)
        XCTAssertEqual(min.limit(for: .navigation), 500)
        XCTAssertNil(min.limit(for: .pointermove))
        XCTAssertNil(min.limit(for: .scroll))
        XCTAssertNil(min.limit(for: .custom))

        let rate = RateWindowDetector()
        XCTAssertEqual(rate.limit(for: .click), 30)
        XCTAssertEqual(rate.limit(for: .touch), 30)
        XCTAssertEqual(rate.limit(for: .keydown), 34)
        XCTAssertEqual(rate.limit(for: .input), 34)
        XCTAssertEqual(rate.limit(for: .submit), 2)
        XCTAssertEqual(rate.limit(for: .navigation), 4)
        XCTAssertNil(rate.limit(for: .pointermove))
        // The pointer ceiling is physiological, not relative to maxSpeedup.
        XCTAssertEqual(RateWindowDetector(maxSpeedup: 10).limit(for: .click), 30)
        XCTAssertEqual(RateWindowDetector(maxSpeedup: 10).limit(for: .keydown), 112)
        // Non-positive maxSpeedup falls back to 3.
        XCTAssertEqual(MinIntervalDetector(maxSpeedup: 0).limit(for: .keydown), 60)
    }

    func testRateWindowCatchesSameSpotTapSpamAbove15PerSecond() {
        let analyzer = SkydiveAnalyzer(detectors: [RateWindowDetector()])
        let results = (0..<31).map { analyzer.feed(InputSample(kind: .touch, t: Double($0) * 50, x: 200, y: 400, pointerType: "touch")) }
        XCTAssertTrue(results[0..<30].allSatisfy { $0 == nil })
        XCTAssertEqual(results[30]?.reason, "31 touch events in 2000ms (max 30)")
    }

    // MARK: fittsLaw

    func testFittsLawSkipsTouch() {
        let analyzer = SkydiveAnalyzer(detectors: [FittsLawDetector()])
        let points: [(Double, Double)] = [(50, 50), (600, 400), (50, 400), (600, 50)]
        for (i, p) in points.enumerated() {
            XCTAssertNil(analyzer.feed(click(Double(i) * 60, x: p.0, y: p.1, pointerType: "touch")))
        }
    }

    func testFittsLawReason() {
        let analyzer = SkydiveAnalyzer(detectors: [FittsLawDetector()])
        let points: [(Double, Double)] = [(50, 50), (600, 400), (50, 400)]
        var error: SkydiveDetectedError?
        for (i, p) in points.enumerated() { error = analyzer.feed(click(Double(i) * 120, x: p.0, y: p.1, pointerType: "mouse")) }
        let reason = try? XCTUnwrap(error?.reason)
        XCTAssertTrue(reason?.hasPrefix("2 click-to-click moves faster than Fitts' law allows at 3x human (~") ?? false, reason ?? "nil")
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

    func testPointerTeleportResetForgetsJumps() {
        let analyzer = SkydiveAnalyzer(detectors: [PointerTeleportDetector()])
        _ = analyzer.feed(InputSample(kind: .pointermove, t: 0, x: 10, y: 10))
        XCTAssertNil(analyzer.feed(InputSample(kind: .pointermove, t: 500, x: 500, y: 300)))
        analyzer.reset()
        _ = analyzer.feed(InputSample(kind: .pointermove, t: 600, x: 500, y: 300))
        XCTAssertNil(analyzer.feed(InputSample(kind: .pointermove, t: 1100, x: 60, y: 420)))
        XCTAssertEqual(analyzer.feed(InputSample(kind: .pointermove, t: 1600, x: 500, y: 300))?.reason,
                       "pointer jumped 456px in a single event (2 jumps in 10s)")
    }

    func testPointerTeleportJumpsExpireAfterJumpWindow() {
        let analyzer = SkydiveAnalyzer(AnalyzerOptions(detectors: [PointerTeleportDetector()], historyMs: 60_000))
        _ = analyzer.feed(InputSample(kind: .pointermove, t: 0, x: 10, y: 10))
        XCTAssertNil(analyzer.feed(InputSample(kind: .pointermove, t: 500, x: 500, y: 300)))
        XCTAssertNil(analyzer.feed(InputSample(kind: .pointermove, t: 11_000, x: 60, y: 420)))
    }

    func testPointerTeleportIgnoresTouchMoves() {
        let analyzer = SkydiveAnalyzer(detectors: [PointerTeleportDetector()])
        for i in 0..<6 {
            XCTAssertNil(analyzer.feed(InputSample(kind: .pointermove, t: Double(i) * 300, x: Double(i % 2) * 500, y: 0, pointerType: "touch")))
        }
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
