import AntiSkydiveCore
import XCTest

/// The conformance vectors from `docs/guide/contract.md`, in order. Every SDK must pass these.
final class ConformanceTests: XCTestCase {
    private func keys(every gap: Double) -> [InputSample] {
        (0..<6).map { InputSample(kind: .keydown, t: Double($0) * gap) }
    }

    private func detections(_ samples: [InputSample], _ detectors: [any Detector]) -> [SkydiveDetectedError] {
        let analyzer = SkydiveAnalyzer(detectors: detectors)
        return samples.compactMap { analyzer.feed($0) }
    }

    // 1. Clicks without coordinates at t = 0, 10, 20, 30, 40 with minInterval only.
    func testMinIntervalClicks10msApartDetectOnFifthWithSpeedup40() {
        let analyzer = SkydiveAnalyzer(detectors: [MinIntervalDetector()])
        let results = [0.0, 10, 20, 30, 40].map { analyzer.feed(click($0)) }
        XCTAssertTrue(results[0..<4].allSatisfy { $0 == nil })
        XCTAssertEqual(results[4]?.detector, "minInterval")
        XCTAssertEqual(results[4]?.speedup ?? 0, 40, accuracy: 0.5)
    }

    // 2. Keys every 100 ms: fine at 3×, caught at maxSpeedup 1.5; keys every 50 ms are caught at 3×.
    func testMinIntervalThresholdsDeriveFromMaxSpeedup() {
        XCTAssertTrue(detections(keys(every: 100), [MinIntervalDetector()]).isEmpty)
        XCTAssertFalse(detections(keys(every: 100), [MinIntervalDetector(maxSpeedup: 1.5)]).isEmpty)
        XCTAssertFalse(detections(keys(every: 50), [MinIntervalDetector()]).isEmpty)
    }

    // 3. 10 clicks at the same point every 90 ms: same-spot repeats are human.
    func testMinIntervalExemptsSameSpotClicks() {
        let analyzer = SkydiveAnalyzer(detectors: [MinIntervalDetector()])
        for i in 0..<10 {
            XCTAssertNil(analyzer.feed(click(Double(i) * 90, x: 100, y: 100)))
        }
    }

    // 4. Mouse clicks across the screen every 120 ms violate Fitts' law; every 450 ms they don't.
    func testFittsLaw() {
        let points: [(Double, Double)] = [(50, 50), (600, 400), (50, 400), (600, 50)]
        let fast = SkydiveAnalyzer(detectors: [FittsLawDetector()])
        let results = points.enumerated().map { i, p in
            fast.feed(click(Double(i) * 120, x: p.0, y: p.1, pointerType: "mouse"))
        }
        XCTAssertNil(results[1])
        XCTAssertEqual(results[2]?.detector, "fittsLaw")

        let human = SkydiveAnalyzer(detectors: [FittsLawDetector()])
        for (i, p) in points.enumerated() {
            XCTAssertNil(human.feed(click(Double(i) * 450, x: p.0, y: p.1)))
        }
    }

    // 5. Clicks every 300 ms (9 samples) with timingRegularity only.
    func testTimingRegularityClicksEvery300msDetectOnNinth() {
        let analyzer = SkydiveAnalyzer(detectors: [TimingRegularityDetector()])
        let results = (0...8).map { analyzer.feed(click(Double($0) * 300)) }
        XCTAssertTrue(results[0..<8].allSatisfy { $0 == nil })
        XCTAssertEqual(results[8]?.detector, "timingRegularity")
    }

    // 6. pointermove then a mouse click 790 px away 5 ms later teleports; touch is exempt.
    func testPointerTeleportMouseDetectsAndTouchDoesNot() {
        let mouse = SkydiveAnalyzer(detectors: [PointerTeleportDetector()])
        _ = mouse.feed(InputSample(kind: .pointermove, t: 0, x: 10, y: 10, pointerType: "mouse"))
        XCTAssertEqual(mouse.feed(click(5, x: 800, y: 500, pointerType: "mouse"))?.detector, "pointerTeleport")

        let touch = SkydiveAnalyzer(detectors: [PointerTeleportDetector()])
        _ = touch.feed(InputSample(kind: .pointermove, t: 0, x: 10, y: 10, pointerType: "touch"))
        XCTAssertNil(touch.feed(click(5, x: 800, y: 500, pointerType: "touch")))
    }

    // 7. One single-event jump is tolerated (cursor re-entering); the second one fires.
    func testPointerTeleportSecondSingleEventJumpDetects() {
        let analyzer = SkydiveAnalyzer(detectors: [PointerTeleportDetector()])
        XCTAssertNil(analyzer.feed(InputSample(kind: .pointermove, t: 0, x: 10, y: 10)))
        XCTAssertNil(analyzer.feed(InputSample(kind: .pointermove, t: 500, x: 500, y: 300)))
        XCTAssertNil(analyzer.feed(click(520, x: 500, y: 300)))
        let error = analyzer.feed(InputSample(kind: .pointermove, t: 1100, x: 60, y: 420))
        XCTAssertEqual(error?.detector, "pointerTeleport")
        XCTAssertEqual(error?.score, 0.88)
    }

    // 8. 6 clicks at 0..500 step 100 with rateWindow({ windowMs: 1000, maxEvents: { click: 5 } }).
    func testRateWindowSixClicksWithMaxFiveDetectsOnSixthOnly() {
        let analyzer = SkydiveAnalyzer(detectors: [RateWindowDetector(windowMs: 1000, maxEvents: [.click: 5])])
        let results = stride(from: 0.0, through: 500, by: 100).map { analyzer.feed(click($0)) }
        XCTAssertEqual(results.count, 6)
        XCTAssertTrue(results[0..<5].allSatisfy { $0 == nil })
        XCTAssertEqual(results[5]?.detector, "rateWindow")
    }

    func testErrorJSONShapeMatchesContract() throws {
        let analyzer = SkydiveAnalyzer(AnalyzerOptions(detectors: [MinIntervalDetector()], source: "checkout"))
        var error: SkydiveDetectedError?
        for t in [0.0, 15, 30, 45, 60] { error = analyzer.feed(click(t)) ?? error }
        let data = try XCTUnwrap(error).jsonData()
        let json = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
        XCTAssertEqual(
            Set(json.keys),
            ["name", "code", "message", "detector", "reason", "score", "speedup", "kind", "source", "timestamp", "findings"]
        )
        XCTAssertEqual(json["name"] as? String, "SkydiveDetectedError")
        XCTAssertEqual(json["code"] as? String, "SKYDIVE_DETECTED")
        XCTAssertEqual(json["detector"] as? String, "minInterval")
        XCTAssertEqual(json["kind"] as? String, "click")
        XCTAssertEqual(json["source"] as? String, "checkout")
        XCTAssertEqual(json["reason"] as? String, "4 consecutive click intervals below 133ms (median 15.0ms)")
        XCTAssertEqual(
            json["message"] as? String,
            "[anti-skydive] Superhuman click input detected by \"minInterval\": 4 consecutive click intervals below 133ms (median 15.0ms) (~26.7x human speed)"
        )
        XCTAssertEqual(json["speedup"] as? Double ?? 0, 26.67, accuracy: 0.01)
        let timestamp = try XCTUnwrap(json["timestamp"] as? Double)
        XCTAssertEqual(timestamp, Date().timeIntervalSince1970 * 1000, accuracy: 60_000)
        let findings = try XCTUnwrap(json["findings"] as? [[String: Any]])
        XCTAssertEqual(findings.first?["detector"] as? String, "minInterval")
        let details = try XCTUnwrap(findings.first?["details"] as? [String: Any])
        XCTAssertEqual(details["maxSpeedup"] as? Double, 3)
    }
}
