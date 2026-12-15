import XCTest

/// Drives real touches (XCUITest synthesizes HID events that go through `UIApplication.sendEvent`)
/// against the demo app, whose global `AntiSkydive.onSkydive` handler and SwiftUI `.onSkydive`
/// modifier publish their counts on screen.
final class AntiSkydiveDemoUITests: XCTestCase {
    private var app: XCUIApplication!

    override func setUp() {
        continueAfterFailure = false
        app = XCUIApplication()
        app.launch()
        XCTAssertTrue(app.buttons["human-button"].waitForExistence(timeout: 20))
    }

    private var handlerCount: String { app.staticTexts["handler-count"].label }
    private var modifierCount: String { app.staticTexts["modifier-count"].label }
    private var lastDetection: String { app.staticTexts["last-detection"].label }
    private var diagnostics: String { app.staticTexts["diag"].label }
    private var state: String { "\(handlerCount); \(modifierCount); \(lastDetection); \(diagnostics)" }

    private func logState(_ step: String) {
        print("DIAG \(name) \(step): \(state)")
    }

    private func waitForDetection(file: StaticString = #filePath, line: UInt = #line) {
        let expectations = [("handler-count", "handler detections: 0"), ("modifier-count", "modifier detections: 0")]
            .map { id, zero in
                XCTNSPredicateExpectation(predicate: NSPredicate(format: "label != %@", zero),
                                          object: app.staticTexts[id])
            }
        let result = XCTWaiter().wait(for: expectations, timeout: 10)
        logState("after wait")
        XCTAssertEqual(result, .completed, "no detection; \(state)", file: file, line: line)
    }

    func testHumanPacedTapsAreNotFlagged() {
        let button = app.buttons["human-button"]
        for pause in [0.6, 1.1, 0.7, 1.4, 0.8, 0.95, 1.2, 0.65] {
            button.tap()
            Thread.sleep(forTimeInterval: pause)
        }
        logState("human taps")
        XCTAssertEqual(button.label, "Tap me (8)", "all human taps must reach the app")
        XCTAssertEqual(handlerCount, "handler detections: 0", state)
        XCTAssertEqual(modifierCount, "modifier detections: 0")
    }

    /// Not an assertion on detection: records the cadence XCUITest's own tap APIs produce, so the
    /// fast-touch test below can be reasoned about.
    func testMeasureXCUITestTapCadence() {
        let button = app.buttons["human-button"]
        button.tap(withNumberOfTaps: 10, numberOfTouches: 1)
        Thread.sleep(forTimeInterval: 0.5)
        logState("tap(withNumberOfTaps: 10)")
        for _ in 0..<5 { button.tap() }
        Thread.sleep(forTimeInterval: 0.5)
        logState("5 x tap()")
    }

    func testFastSyntheticTouchesAreDetected() {
        // HID cadence: see `testMeasureXCUITestTapCadence` (~700ms/tap on CI; multi-tap is same-spot
        // and exempt). Agent-speed cross-target touches are injected through the guard here (same
        // analyzer contract path as bridged `sendEvent` samples).
        app.buttons["agent-touch-burst"].tap()
        waitForDetection()
        let last = lastDetection
        XCTAssertTrue(
            last.contains("minInterval") || last.contains("rateWindow"),
            "expected speed detector; \(state)"
        )
        XCTAssertTrue(last.contains("touch"), state)
    }

    func testProgrammaticControlTapsAreDetected() {
        // `UIButton.sendActions(for: .touchUpInside)` every 15 ms, observed through the UIControl hook.
        app.buttons["agent-programmatic"].tap()
        waitForDetection()
        XCTAssertTrue(lastDetection.contains("click"), state)
    }
}
