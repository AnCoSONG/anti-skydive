import AntiSkydiveCore
import Foundation
import XCTest
#if canImport(Combine)
import Combine
#endif

private struct Boom: Error {}

private func sampleError(source: String? = nil) -> SkydiveDetectedError {
    SkydiveDetectedError(
        findings: [Finding(detector: "minInterval", reason: "test", score: 0.9, speedup: 26)],
        sample: click(0),
        source: source
    )
}

final class GlobalHandlerTests: XCTestCase {
    override func tearDown() {
        AntiSkydive.clearSkydiveHandlers()
        super.tearDown()
    }

    func testHandlersRunInRegistrationOrderAndThrowingHandlerDoesNotBreakOthers() {
        var calls: [String] = []
        var logged: [String] = []
        let originalLog = AntiSkydive.log
        AntiSkydive.log = { logged.append($0) }
        defer { AntiSkydive.log = originalLog }
        AntiSkydive.onSkydive { _ in calls.append("a") }
        AntiSkydive.onSkydive { _ in throw Boom() }
        AntiSkydive.onSkydive { _ in calls.append("c") }
        AntiSkydive.emit(sampleError())
        XCTAssertEqual(calls, ["a", "c"])
        XCTAssertEqual(logged.count, 1)
    }

    func testCancelAndClear() {
        var count = 0
        let token = AntiSkydive.onSkydive { _ in count += 1 }
        AntiSkydive.onSkydive { _ in count += 10 }
        XCTAssertEqual(AntiSkydive.handlerCount, 2)
        token.cancel()
        AntiSkydive.emit(sampleError())
        XCTAssertEqual(count, 10)
        AntiSkydive.clearSkydiveHandlers()
        AntiSkydive.emit(sampleError())
        XCTAssertEqual(count, 10)
        XCTAssertEqual(AntiSkydive.handlerCount, 0)
    }

    func testDiscardedTokenKeepsHandlerRegistered() {
        var count = 0
        do { _ = AntiSkydive.onSkydive { _ in count += 1 } }
        AntiSkydive.emit(sampleError())
        XCTAssertEqual(count, 1)
    }

    func testEventModePostsNotificationAfterGlobalAndLocalHandlers() throws {
        var order: [String] = []
        AntiSkydive.onSkydive { _ in order.append("global") }
        let observer = NotificationCenter.default.addObserver(forName: .skydiveDetected, object: nil, queue: nil) { note in
            XCTAssertTrue(note.userInfo?["error"] is SkydiveDetectedError)
            order.append("notification")
        }
        defer { NotificationCenter.default.removeObserver(observer) }
        try AntiSkydive.dispatch(sampleError(), options: DispatchOptions(mode: .event, onDetect: { _ in order.append("local") }))
        XCTAssertEqual(order, ["global", "local", "notification"])
    }

    func testThrowModeThrowsAfterHandlers() {
        var called = false
        AntiSkydive.onSkydive { _ in called = true }
        XCTAssertThrowsError(try AntiSkydive.dispatch(sampleError(), options: DispatchOptions(mode: .throw))) {
            XCTAssertTrue(isSkydiveError($0))
        }
        XCTAssertTrue(called)
    }

    func testReportModeCallsReportAndPostsNoNotification() throws {
        var reported: SkydiveDetectedError?
        var notified = false
        var globalCalled = false
        AntiSkydive.onSkydive { _ in globalCalled = true }
        let observer = NotificationCenter.default.addObserver(forName: .skydiveDetected, object: nil, queue: nil) { _ in notified = true }
        defer { NotificationCenter.default.removeObserver(observer) }
        try AntiSkydive.dispatch(sampleError(source: "pay"), options: DispatchOptions(mode: .report, report: { reported = $0 }))
        XCTAssertEqual(reported?.source, "pay")
        XCTAssertFalse(notified)
        XCTAssertTrue(globalCalled)
    }

    func testAsyncStreamReceivesDetections() async throws {
        let stream = AntiSkydive.detections
        let task = Task { () -> SkydiveDetectedError? in
            for await error in stream { return error }
            return nil
        }
        // Give the stream a moment to register before emitting.
        try await Task.sleep(nanoseconds: 50_000_000)
        AntiSkydive.emit(sampleError(source: "stream"))
        let received = await task.value
        XCTAssertEqual(received?.source, "stream")
    }

    func testAsyncStreamSurvivesClearSkydiveHandlers() async throws {
        let stream = AntiSkydive.detections
        AntiSkydive.clearSkydiveHandlers()
        let task = Task { () -> String? in
            for await error in stream { return error.source }
            return nil
        }
        try await Task.sleep(nanoseconds: 50_000_000)
        AntiSkydive.emit(sampleError(source: "kept"))
        let source = await task.value
        XCTAssertEqual(source, "kept")
    }

    func testConcurrentRegistrationAndEmitIsSafe() {
        let lock = NSLock()
        var total = 0
        DispatchQueue.concurrentPerform(iterations: 16) { i in
            let token = AntiSkydive.onSkydive { _ in
                lock.lock()
                total += 1
                lock.unlock()
            }
            AntiSkydive.emit(sampleError())
            if i % 2 == 0 { token.cancel() }
        }
        XCTAssertGreaterThan(total, 0)
        XCTAssertEqual(AntiSkydive.handlerCount, 8)
    }

    #if canImport(Combine)
    func testCombinePublisherReceivesDetections() {
        var received: [String?] = []
        let subscription = AntiSkydive.publisher.sink { received.append($0.source) }
        AntiSkydive.emit(sampleError(source: "combine"))
        XCTAssertEqual(received, ["combine"])
        subscription.cancel()
        AntiSkydive.emit(sampleError(source: "after-cancel"))
        XCTAssertEqual(received, ["combine"])
    }

    func testCombinePublisherOnMainQueueReceivesDetections() {
        let delivered = expectation(description: "delivered on main")
        let subscription = AntiSkydive.publisher
            .receive(on: DispatchQueue.main)
            .sink {
                XCTAssertTrue(Thread.isMainThread)
                XCTAssertEqual($0.source, "main")
                delivered.fulfill()
            }
        DispatchQueue.global().async { AntiSkydive.emit(sampleError(source: "main")) }
        wait(for: [delivered], timeout: 2)
        subscription.cancel()
    }
    #endif
}
