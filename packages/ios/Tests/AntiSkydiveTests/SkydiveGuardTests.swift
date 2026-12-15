@testable import AntiSkydive
import Foundation
import XCTest

private final class Clock {
    var t = 0.0
    func tick(_ ms: Double) { t += ms }
}

private func makeGuard(_ clock: Clock, _ configure: (inout GuardOptions) -> Void = { _ in }) -> SkydiveGuard {
    var options = GuardOptions(detectors: [MinIntervalDetector(sameSpotPx: 0)], autoStart: false, now: { clock.t })
    configure(&options)
    return SkydiveGuard(options)
}

/// Port of `packages/core/test/guard.test.ts` (native events are simulated with `record`, and
/// UIKit cancellation through the same internal path the UIKit bridge uses).
final class SkydiveGuardTests: XCTestCase {
    override func tearDown() {
        AntiSkydive.clearSkydiveHandlers()
        super.tearDown()
    }

    func testEventModeCallsGlobalHandlersAndPostsNotification() {
        let clock = Clock()
        var handled: [SkydiveDetectedError] = []
        AntiSkydive.onSkydive { handled.append($0) }
        let skydiveGuard = makeGuard(clock)
        var notified = 0
        let observer = NotificationCenter.default.addObserver(forName: .skydiveDetected, object: nil, queue: nil) { note in
            XCTAssertEqual((note.userInfo?["error"] as? SkydiveDetectedError)?.detector, "minInterval")
            notified += 1
        }
        defer { NotificationCenter.default.removeObserver(observer) }
        for _ in 0..<5 {
            clock.tick(10)
            skydiveGuard.record(.click)
        }
        XCTAssertEqual(handled.count, 1)
        XCTAssertEqual(notified, 1)
        XCTAssertEqual(skydiveGuard.lastError?.code, "SKYDIVE_DETECTED")
    }

    func testThrowModeSendsToFatalHandlerAndCheckThrows() {
        let clock = Clock()
        var fatal: SkydiveDetectedError?
        let skydiveGuard = makeGuard(clock) {
            $0.mode = .throw
            $0.fatalHandler = { fatal = $0 }
        }
        for _ in 0..<5 {
            clock.tick(5)
            skydiveGuard.record(.click)
        }
        XCTAssertNotNil(fatal)

        let other = makeGuard(clock) { $0.mode = .throw }
        var caught: Error?
        do {
            for _ in 0..<5 {
                clock.tick(5)
                try other.check(.click)
            }
        } catch {
            caught = error
        }
        XCTAssertTrue(isSkydiveError(caught))
    }

    func testReportModeCallsReportAndPostsNoNotification() {
        let clock = Clock()
        var reported = 0
        var notified = 0
        let observer = NotificationCenter.default.addObserver(forName: .skydiveDetected, object: nil, queue: nil) { _ in
            notified += 1
        }
        defer { NotificationCenter.default.removeObserver(observer) }
        let skydiveGuard = makeGuard(clock) {
            $0.mode = .report
            $0.report = { _ in reported += 1 }
        }
        for _ in 0..<5 {
            clock.tick(5)
            skydiveGuard.record(.click)
        }
        XCTAssertEqual(reported, 1)
        XCTAssertEqual(notified, 0)
    }

    func testCooldownLimitsDispatchesWhileEveryDetectionIsReturned() {
        let clock = Clock()
        var handled = 0
        AntiSkydive.onSkydive { _ in handled += 1 }
        let skydiveGuard = makeGuard(clock) { $0.cooldownMs = 1000 }
        var results: [SkydiveDetectedError?] = []
        for _ in 0..<20 {
            clock.tick(5)
            results.append(skydiveGuard.record(.click))
        }
        XCTAssertGreaterThan(results.compactMap { $0 }.count, 1)
        XCTAssertEqual(handled, 1)
    }

    func testBlockCancelsOffendingEventAndKeepsBlockingForBlockForMs() {
        let clock = Clock()
        let skydiveGuard = makeGuard(clock) {
            $0.block = true
            $0.blockForMs = 500
        }
        var delivered = 0
        func nativeClick() {
            clock.tick(10)
            if !skydiveGuard.handleNative(InputSample(kind: .click, t: clock.t)) { delivered += 1 }
        }
        for _ in 0..<5 { nativeClick() }
        XCTAssertEqual(delivered, 4)
        clock.tick(300)
        nativeClick()
        XCTAssertEqual(delivered, 4)
        XCTAssertTrue(skydiveGuard.blocking)
        XCTAssertFalse(skydiveGuard.handleNative(InputSample(kind: .pointermove, t: clock.t, x: 1, y: 1)), "moves are never blocked")
        clock.tick(600)
        XCTAssertFalse(skydiveGuard.blocking)
        XCTAssertFalse(skydiveGuard.handleNative(InputSample(kind: .click, t: clock.t)))
    }

    func testWithoutBlockNothingIsCancelled() {
        let clock = Clock()
        let skydiveGuard = makeGuard(clock)
        for _ in 0..<10 {
            clock.tick(5)
            XCTAssertFalse(skydiveGuard.handleNative(InputSample(kind: .click, t: clock.t)))
        }
        XCTAssertFalse(skydiveGuard.blocking)
    }

    func testStartAndStop() {
        let clock = Clock()
        let skydiveGuard = SkydiveGuard(GuardOptions(now: { clock.t }))
        XCTAssertTrue(skydiveGuard.running)
        skydiveGuard.stop()
        XCTAssertFalse(skydiveGuard.running)
        skydiveGuard.start()
        XCTAssertTrue(skydiveGuard.running)
        XCTAssertFalse(makeGuard(clock).running)
    }

    func testThrowingGlobalHandlerDoesNotBreakOthers() {
        struct Boom: Error {}
        let clock = Clock()
        let originalLog = AntiSkydive.log
        AntiSkydive.log = { _ in }
        defer { AntiSkydive.log = originalLog }
        var good = 0
        AntiSkydive.onSkydive { _ in throw Boom() }
        AntiSkydive.onSkydive { _ in good += 1 }
        let skydiveGuard = makeGuard(clock)
        for _ in 0..<5 {
            clock.tick(5)
            skydiveGuard.record(.click)
        }
        XCTAssertEqual(good, 1)
    }

    func testLocalOnDetectRunsAfterGlobalHandlers() {
        let clock = Clock()
        var order: [String] = []
        AntiSkydive.onSkydive { _ in order.append("global") }
        let skydiveGuard = makeGuard(clock) { $0.onDetect = { _ in order.append("local") } }
        for _ in 0..<5 {
            clock.tick(5)
            skydiveGuard.record(.click)
        }
        XCTAssertEqual(order, ["global", "local"])
    }

    func testSerializesToJSONWithSource() throws {
        let clock = Clock()
        let skydiveGuard = makeGuard(clock) { $0.source = "checkout" }
        var error: SkydiveDetectedError?
        for _ in 0..<5 {
            clock.tick(5)
            error = skydiveGuard.record(.click) ?? error
        }
        let json = try XCTUnwrap(JSONSerialization.jsonObject(with: XCTUnwrap(error).jsonData()) as? [String: Any])
        XCTAssertEqual(json["name"] as? String, "SkydiveDetectedError")
        XCTAssertEqual(json["code"] as? String, "SKYDIVE_DETECTED")
        XCTAssertEqual(json["detector"] as? String, "minInterval")
        XCTAssertEqual(json["kind"] as? String, "click")
        XCTAssertEqual(json["source"] as? String, "checkout")
    }

    func testResetClearsStateAndBlocking() {
        let clock = Clock()
        let skydiveGuard = makeGuard(clock) { $0.block = true }
        for _ in 0..<5 {
            clock.tick(5)
            skydiveGuard.record(.click)
        }
        XCTAssertTrue(skydiveGuard.blocking)
        skydiveGuard.reset()
        XCTAssertFalse(skydiveGuard.blocking)
        XCTAssertNil(skydiveGuard.lastError)
        XCTAssertEqual(skydiveGuard.analyzer.historyCount, 0)
    }

    func testDefaultDetectorsCatchA26xTapBurstButNotHumanTaps() {
        let clock = Clock()
        var handled: [SkydiveDetectedError] = []
        AntiSkydive.onSkydive { handled.append($0) }
        let skydiveGuard = SkydiveGuard(GuardOptions(autoStart: false, now: { clock.t }))
        // Human: tap every ~0.5-1 s.
        for i in 0..<20 {
            clock.tick(450 + Double((i * 97) % 500))
            skydiveGuard.record(.touch, x: 100, y: 200, pointerType: "touch")
            clock.tick(80)
            skydiveGuard.record(.click, x: 100, y: 200, pointerType: "touch")
        }
        XCTAssertTrue(handled.isEmpty)
        // Agent: a tap every 15 ms (~26x human speed).
        for _ in 0..<10 {
            clock.tick(15)
            skydiveGuard.record(.touch, x: 300, y: 600, pointerType: "touch")
        }
        XCTAssertEqual(handled.count, 1)
        XCTAssertGreaterThan(handled.first?.speedup ?? 0, 20)
    }

    func testMaxSpeedupOptionReachesTheAnalyzer() {
        let clock = Clock()
        let relaxed = SkydiveGuard(GuardOptions(maxSpeedup: 10, autoStart: false, now: { clock.t }))
        XCTAssertEqual(relaxed.analyzer.maxSpeedup, 10)
        // Taps hopping between two targets every 50 ms: 8x human, allowed at 10x, flagged at 3x.
        let strict = SkydiveGuard(GuardOptions(autoStart: false, now: { clock.t }))
        var relaxedHits = 0, strictHits = 0
        for i in 0..<6 {
            clock.tick(50)
            let x = Double(i % 2) * 150
            if relaxed.record(.touch, x: x, y: 300, pointerType: "touch") != nil { relaxedHits += 1 }
            if strict.record(.touch, x: x, y: 300, pointerType: "touch") != nil { strictHits += 1 }
        }
        XCTAssertEqual(relaxedHits, 0)
        XCTAssertGreaterThan(strictHits, 0)
    }

    func testConcurrentRecordingIsSafe() {
        let skydiveGuard = SkydiveGuard(GuardOptions(autoStart: false))
        DispatchQueue.concurrentPerform(iterations: 8) { _ in
            for _ in 0..<500 { skydiveGuard.record(.pointermove, x: 1, y: 1, pointerType: "mouse") }
        }
        XCTAssertLessThanOrEqual(skydiveGuard.analyzer.historyCount, 512)
    }
}
