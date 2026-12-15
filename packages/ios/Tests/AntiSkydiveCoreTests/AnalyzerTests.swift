import AntiSkydiveCore
import XCTest

private struct NoPasteDetector: Detector {
    let name = "noPaste"
    let kinds: Set<InputKind>? = [.custom]
    func inspect(_ sample: InputSample, context: DetectionContext) -> Finding? {
        sample.target == "paste" ? Finding(detector: name, reason: "pasted", score: 0.9) : nil
    }
}

private final class CountingDetector: Detector {
    let name = "counting"
    var seen: [Int] = []
    var resets = 0
    func inspect(_ sample: InputSample, context: DetectionContext) -> Finding? {
        seen.append(context.history().count)
        return nil
    }
    func reset() { resets += 1 }
}

final class AnalyzerTests: XCTestCase {
    func testHonoursThreshold() {
        let analyzer = SkydiveAnalyzer(detectors: [SyntheticEventsDetector()], threshold: 1.01)
        XCTAssertNil(analyzer.feed(InputSample(kind: .click, t: 0, trusted: false)))
        XCTAssertEqual(analyzer.inspect(InputSample(kind: .click, t: 1, trusted: false)).count, 1)
    }

    func testSupportsCustomDetectorsViaExtraDetectors() {
        let analyzer = SkydiveAnalyzer(AnalyzerOptions(extraDetectors: [NoPasteDetector()]))
        XCTAssertEqual(analyzer.detectors.count, 7)
        XCTAssertEqual(analyzer.feed(InputSample(kind: .custom, t: 0, target: "paste"))?.detector, "noPaste")
    }

    func testDetectorsReplaceDefaults() {
        let analyzer = SkydiveAnalyzer(AnalyzerOptions(detectors: [NoPasteDetector()], extraDetectors: [SyntheticEventsDetector()]))
        XCTAssertEqual(analyzer.detectors.map(\.name), ["noPaste"])
    }

    func testDefaultDetectorOrder() {
        XCTAssertEqual(
            SkydiveAnalyzer().detectors.map(\.name),
            ["rateWindow", "minInterval", "fittsLaw", "timingRegularity", "pointerTeleport", "pointerPath"]
        )
    }

    func testMaxSpeedupAndBaselinesFlowIntoDefaultDetectors() {
        let keys = (0..<6).map { InputSample(kind: .keydown, t: Double($0) * 100) }
        XCTAssertEqual(SkydiveAnalyzer().maxSpeedup, 3)
        XCTAssertTrue(keys.compactMap(SkydiveAnalyzer().feed).isEmpty)
        let strict = SkydiveAnalyzer(AnalyzerOptions(maxSpeedup: 1.5))
        XCTAssertEqual(strict.maxSpeedup, 1.5)
        XCTAssertEqual(keys.compactMap(strict.feed).first?.detector, "minInterval")
        let slowTypist = SkydiveAnalyzer(AnalyzerOptions(baselineMs: [.keydown: 400]))
        XCTAssertEqual(keys.compactMap(slowTypist.feed).first?.detector, "minInterval")
    }

    func testBoundsHistoryAndSupportsReset() {
        let counting = CountingDetector()
        let analyzer = SkydiveAnalyzer(AnalyzerOptions(detectors: [MinIntervalDetector(), counting], historySize: 2))
        for i in 0..<10 { XCTAssertNil(analyzer.feed(click(Double(i)))) }
        XCTAssertEqual(counting.seen.max(), 2)
        XCTAssertEqual(analyzer.historyCount, 2)
        analyzer.reset()
        XCTAssertEqual(analyzer.historyCount, 0)
        XCTAssertEqual(counting.resets, 1)
    }

    func testDropsSamplesOlderThanHistoryMs() {
        let counting = CountingDetector()
        let analyzer = SkydiveAnalyzer(AnalyzerOptions(detectors: [counting], historyMs: 100))
        for t in [0.0, 50, 100, 150, 400] { _ = analyzer.feed(click(t)) }
        XCTAssertEqual(counting.seen, [1, 2, 3, 3, 1])
    }

    func testHistoryIncludesCurrentSampleAndFiltersByKind() {
        final class Probe: Detector {
            let name = "probe"
            var last: [InputKind] = []
            func inspect(_ sample: InputSample, context: DetectionContext) -> Finding? {
                last = context.history(.click, .touch).map(\.kind)
                XCTAssertEqual(context.now, sample.t)
                return nil
            }
        }
        let probe = Probe()
        let analyzer = SkydiveAnalyzer(detectors: [probe])
        _ = analyzer.feed(InputSample(kind: .touch, t: 0))
        _ = analyzer.feed(InputSample(kind: .keydown, t: 1))
        _ = analyzer.feed(click(2))
        XCTAssertEqual(probe.last, [.touch, .click])
    }

    func testCheckThrowsInThrowStyle() {
        let analyzer = SkydiveAnalyzer(detectors: [MinIntervalDetector()])
        XCTAssertNoThrow(try analyzer.check(click(0)))
        XCTAssertNoThrow(try analyzer.check(click(5)))
        XCTAssertNoThrow(try analyzer.check(click(10)))
        XCTAssertNoThrow(try analyzer.check(click(15)))
        XCTAssertThrowsError(try analyzer.check(click(20))) { error in
            XCTAssertTrue(isSkydiveError(error))
            XCTAssertEqual((error as? SkydiveDetectedError)?.code, "SKYDIVE_DETECTED")
        }
    }

    func testFindingsSortedByScoreAndSpeedupIsMax() {
        let analyzer = SkydiveAnalyzer(detectors: [RateWindowDetector(maxEvents: [.click: 2]), MinIntervalDetector(consecutive: 2)])
        var error: SkydiveDetectedError?
        for t in [0.0, 20, 40] { error = analyzer.feed(click(t)) ?? error }
        let e = try? XCTUnwrap(error)
        XCTAssertEqual(e?.findings.count, 2)
        XCTAssertEqual(e?.findings.map(\.score), e?.findings.map(\.score).sorted(by: >))
        XCTAssertEqual(e?.detector, e?.findings.first?.detector)
        XCTAssertEqual(e?.speedup, e?.findings.compactMap(\.speedup).max())
    }

    func testErrorRoundTripsThroughCodable() throws {
        let analyzer = SkydiveAnalyzer(detectors: [MinIntervalDetector()])
        var error: SkydiveDetectedError?
        for t in [0.0, 10, 20, 30, 40] { error = analyzer.feed(click(t)) ?? error }
        let original = try XCTUnwrap(error)
        let decoded = try JSONDecoder().decode(SkydiveDetectedError.self, from: original.jsonData())
        XCTAssertEqual(decoded.message, original.message)
        XCTAssertEqual(decoded.findings, original.findings)
        XCTAssertNil(decoded.sample)
        XCTAssertEqual(original.errorDescription, original.message)
    }

    func testConcurrentFeedingIsSafe() {
        let analyzer = SkydiveAnalyzer()
        DispatchQueue.concurrentPerform(iterations: 8) { worker in
            for i in 0..<2_000 {
                _ = analyzer.feed(InputSample(kind: .pointermove, t: Double(i), x: Double(worker), y: Double(i), pointerType: "mouse"))
            }
        }
        XCTAssertLessThanOrEqual(analyzer.historyCount, 512)
    }

    func testPerSampleOverheadIsLow() {
        let analyzer = SkydiveAnalyzer()
        let samples = Sim.humanSession(actions: 200, seed: 11)
        let start = Date()
        for s in samples { _ = analyzer.feed(s) }
        let perSampleMicros = Date().timeIntervalSince(start) / Double(samples.count) * 1_000_000
        // Generous bound: debug builds on contended CI simulators; release builds are ~13 µs/sample.
        XCTAssertLessThan(perSampleMicros, 2_000, "avg \(perSampleMicros) µs per sample")
    }
}
