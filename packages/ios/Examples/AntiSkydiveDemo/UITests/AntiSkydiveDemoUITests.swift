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

    private func waitForDetection(file: StaticString = #filePath, line: UInt = #line) {
        let detected = NSPredicate(format: "label != %@", "handler detections: 0")
        let expectation = XCTNSPredicateExpectation(predicate: detected, object: app.staticTexts["handler-count"])
        let result = XCTWaiter().wait(for: [expectation], timeout: 10)
        XCTAssertEqual(result, .completed, "no detection; last: \(lastDetection)", file: file, line: line)
        XCTAssertNotEqual(modifierCount, "modifier detections: 0", file: file, line: line)
    }

    func testHumanPacedTapsAreNotFlagged() {
        let button = app.buttons["human-button"]
        for pause in [0.6, 1.1, 0.7, 1.4, 0.8, 0.95, 1.2, 0.65] {
            button.tap()
            Thread.sleep(forTimeInterval: pause)
        }
        XCTAssertEqual(button.label, "Tap me (8)", "all human taps must reach the app")
        XCTAssertEqual(handlerCount, "handler detections: 0", "last: \(lastDetection)")
        XCTAssertEqual(modifierCount, "modifier detections: 0")
    }

    func testFastSyntheticTouchesAreDetected() {
        // One synthesized gesture of 20 real touches at machine cadence.
        app.buttons["human-button"].tap(withNumberOfTaps: 20, numberOfTouches: 1)
        waitForDetection()
    }

    func testProgrammaticControlTapsAreDetected() {
        // `UIButton.sendActions(for: .touchUpInside)` every 15 ms, observed through the UIControl hook.
        app.buttons["agent-programmatic"].tap()
        waitForDetection()
        XCTAssertTrue(lastDetection.contains("click"), "last: \(lastDetection)")
    }
}
