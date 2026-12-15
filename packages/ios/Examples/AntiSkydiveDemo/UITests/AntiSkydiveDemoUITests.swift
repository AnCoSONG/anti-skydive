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

    func testFastSyntheticTouchesAreDetected() throws {
        // 20 real HID touches requested 25 ms apart (10 ms each), hopping between two spots of the
        // button row: an agent working through targets. On CI simulators XCTest delivers the batch
        // even faster (equal timestamps). Hammering one spot would be exempt from minInterval
        // (sameSpotPx), as it is for humans.
        let frame = app.buttons["human-button"].frame
        let spots = [
            CGPoint(x: frame.minX + frame.width * 0.2, y: frame.midY),
            CGPoint(x: frame.minX + frame.width * 0.8, y: frame.midY),
        ]
        XCTAssertGreaterThan(spots[1].x - spots[0].x, 24, "button too narrow: \(frame)")
        try TouchSynthesizer.tapBurst(at: spots, count: 20, intervalSeconds: 0.025, holdSeconds: 0.010)
        waitForDetection()
        XCTAssertTrue(lastDetection.contains("minInterval"), state)
        XCTAssertTrue(lastDetection.contains("touch"), state)
    }

    func testProgrammaticControlTapsAreDetected() {
        // `UIButton.sendActions(for: .touchUpInside)` every 15 ms, observed through the UIControl hook.
        app.buttons["agent-programmatic"].tap()
        waitForDetection()
        XCTAssertTrue(lastDetection.contains("click"), state)
    }
}

/// Real touches through XCTest's event synthesizer (`XCSynthesizedEventRecord`
/// with one `XCPointerEventPath` per touch). These are the classes behind `XCUIElement.tap()`,
/// but XCTest has no public API to schedule touches closer together than its own gestures do.
enum TouchSynthesizer {
    struct Unavailable: Error, CustomStringConvertible {
        let description: String
    }

    private typealias InitPath = @convention(c) (UnsafeRawPointer, Selector, CGPoint, Double) -> UnsafeRawPointer?
    private typealias InitRecord = @convention(c) (UnsafeRawPointer, Selector, NSString, Int) -> UnsafeRawPointer?
    private typealias LiftUp = @convention(c) (AnyObject, Selector, Double) -> Void
    private typealias Synthesize = @convention(c) (AnyObject, Selector, OpaquePointer?) -> Bool

    /// `count` taps, cycling through `points`, one every `intervalSeconds`, each held `holdSeconds`.
    static func tapBurst(at points: [CGPoint], count: Int, intervalSeconds: Double, holdSeconds: Double) throws {
        let record = try make("XCSynthesizedEventRecord", "initWithName:interfaceOrientation:") { (imp, obj, sel) in
            unsafeBitCast(imp, to: InitRecord.self)(obj, sel, "anti-skydive burst" as NSString, 1) // portrait
        }
        let liftSel = NSSelectorFromString("liftUpAtOffset:")
        for i in 0..<count {
            let offset = Double(i) * intervalSeconds
            let point = points[i % points.count]
            let path = try make("XCPointerEventPath", "initForTouchAtPoint:offset:") { (imp, obj, sel) in
                unsafeBitCast(imp, to: InitPath.self)(obj, sel, point, offset)
            }
            guard let lift = path.method(for: liftSel) else { throw Unavailable(description: "liftUpAtOffset: missing") }
            unsafeBitCast(lift, to: LiftUp.self)(path, liftSel, offset + holdSeconds)
            _ = record.perform(NSSelectorFromString("addPointerEventPath:"), with: path)
        }
        let synthSel = NSSelectorFromString("synthesizeWithError:")
        guard let synth = record.method(for: synthSel) else { throw Unavailable(description: "synthesizeWithError: missing") }
        guard unsafeBitCast(synth, to: Synthesize.self)(record, synthSel, nil) else {
            throw Unavailable(description: "synthesizeWithError: returned NO")
        }
    }

    /// `[[cls alloc] init…]` with balanced ownership: `init…` consumes the `alloc` reference and
    /// returns a +1 reference.
    private static func make(
        _ className: String, _ initName: String,
        _ call: (IMP, UnsafeRawPointer, Selector) -> UnsafeRawPointer?
    ) throws -> NSObject {
        guard let cls = NSClassFromString(className) as? NSObject.Type else {
            throw Unavailable(description: "\(className) not found")
        }
        let initSel = NSSelectorFromString(initName)
        guard let imp = cls.instanceMethod(for: initSel) else { throw Unavailable(description: "\(className) \(initName) missing") }
        guard let allocated = (cls as AnyObject).perform(NSSelectorFromString("alloc")) else {
            throw Unavailable(description: "\(className) alloc failed")
        }
        guard let raw = call(imp, UnsafeRawPointer(allocated.toOpaque()), initSel),
            let object = Unmanaged<AnyObject>.fromOpaque(raw).takeRetainedValue() as? NSObject
        else {
            throw Unavailable(description: "\(className) \(initName) returned nil")
        }
        return object
    }
}
