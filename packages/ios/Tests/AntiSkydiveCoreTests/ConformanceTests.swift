import AntiSkydiveCore
import XCTest

/// The conformance vectors from `docs/guide/contract.md`. Every SDK must pass these.
final class ConformanceTests: XCTestCase {
    func testMinIntervalClicks10msApartDetectOnFourthWithSpeedup40() {
        let analyzer = SkydiveAnalyzer(detectors: [MinIntervalDetector()])
        let results = [0.0, 10, 20, 30].map { analyzer.feed(click($0)) }
        XCTAssertNil(results[0])
        XCTAssertNil(results[1])
        XCTAssertNil(results[2])
        let error = try? XCTUnwrap(results[3])
        XCTAssertEqual(error?.detector, "minInterval")
        XCTAssertEqual(error?.speedup ?? 0, 40, accuracy: 0.5)
    }

    func testTimingRegularityClicksEvery300msDetectOnNinth() {
        let analyzer = SkydiveAnalyzer(detectors: [TimingRegularityDetector()])
        let results = (0...8).map { analyzer.feed(click(Double($0) * 300)) }
        XCTAssertTrue(results[0..<8].allSatisfy { $0 == nil })
        XCTAssertEqual(results[8]?.detector, "timingRegularity")
    }

    func testHumanDoubleClicksWithMinIntervalNoDetection() {
        let analyzer = SkydiveAnalyzer(detectors: [MinIntervalDetector()])
        for t in [0.0, 45, 700, 1300, 1345, 2100] {
            XCTAssertNil(analyzer.feed(click(t)))
        }
    }

    func testPointerTeleportMouseDetectsAndTouchDoesNot() {
        let mouse = SkydiveAnalyzer(detectors: [PointerTeleportDetector()])
        _ = mouse.feed(InputSample(kind: .pointermove, t: 0, x: 10, y: 10, pointerType: "mouse"))
        XCTAssertEqual(mouse.feed(click(5, x: 800, y: 500, pointerType: "mouse"))?.detector, "pointerTeleport")

        let touch = SkydiveAnalyzer(detectors: [PointerTeleportDetector()])
        _ = touch.feed(InputSample(kind: .pointermove, t: 0, x: 10, y: 10, pointerType: "touch"))
        XCTAssertNil(touch.feed(click(5, x: 800, y: 500, pointerType: "touch")))
    }

    func testRateWindowSixClicksWithMaxFiveDetectsOnSixthOnly() {
        let analyzer = SkydiveAnalyzer(detectors: [RateWindowDetector(maxEvents: [.click: 5])])
        let results = stride(from: 0.0, through: 500, by: 100).map { analyzer.feed(click($0)) }
        XCTAssertEqual(results.count, 6)
        XCTAssertTrue(results[0..<5].allSatisfy { $0 == nil })
        XCTAssertEqual(results[5]?.detector, "rateWindow")
    }

    func testErrorJSONShapeMatchesContract() throws {
        let analyzer = SkydiveAnalyzer(AnalyzerOptions(detectors: [MinIntervalDetector()], source: "checkout"))
        var error: SkydiveDetectedError?
        for t in [0.0, 15, 30, 45] { error = analyzer.feed(click(t)) ?? error }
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
        XCTAssertEqual(json["reason"] as? String, "3 consecutive click intervals below 60ms (median 15.0ms)")
        XCTAssertEqual(
            json["message"] as? String,
            "[anti-skydive] Superhuman click input detected by \"minInterval\": 3 consecutive click intervals below 60ms (median 15.0ms) (~26.7x human speed)"
        )
        XCTAssertEqual(json["speedup"] as? Double ?? 0, 26.67, accuracy: 0.01)
        let timestamp = try XCTUnwrap(json["timestamp"] as? Double)
        XCTAssertEqual(timestamp, Date().timeIntervalSince1970 * 1000, accuracy: 60_000)
        let findings = try XCTUnwrap(json["findings"] as? [[String: Any]])
        XCTAssertEqual(findings.first?["detector"] as? String, "minInterval")
        XCTAssertNotNil(findings.first?["details"] as? [String: Any])
    }
}
