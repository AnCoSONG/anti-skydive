#if canImport(UIKit) && os(iOS)
import ObjectiveC.runtime
import UIKit
#if canImport(AntiSkydiveCore)
import AntiSkydiveCore
#endif

/// Converts UIKit input into ``InputSample``s for running guards and decides whether an event
/// may reach the app.
///
/// Event handling is main-actor isolated (UIKit delivers events on the main thread); guard
/// registration may happen on any thread and is locked.
@MainActor
enum SkydiveUIKitBridge {
    private final class WeakGuard {
        weak var value: SkydiveGuard?
        init(_ value: SkydiveGuard) { self.value = value }
    }

    nonisolated(unsafe) private static let lock = NSLock()
    nonisolated(unsafe) private static var guards: [ObjectIdentifier: WeakGuard] = [:]
    nonisolated(unsafe) private static var installed = false

    private static var blockedTouches = Set<ObjectIdentifier>()
    private static var blockedPresses = Set<ObjectIdentifier>()
    private static var touchDispatchDepth = 0
    private static let textObserver = SkydiveTextObserver()

    nonisolated static func register(_ skydiveGuard: SkydiveGuard) {
        lock.lock()
        guards[ObjectIdentifier(skydiveGuard)] = WeakGuard(skydiveGuard)
        let needsInstall = !installed
        installed = true
        lock.unlock()
        if needsInstall {
            Task { @MainActor in install() }
        }
    }

    nonisolated static func unregister(_ skydiveGuard: SkydiveGuard) {
        lock.lock()
        guards[ObjectIdentifier(skydiveGuard)] = nil
        lock.unlock()
    }

    nonisolated static var activeGuards: [SkydiveGuard] {
        lock.lock()
        defer { lock.unlock() }
        return guards.values.compactMap(\.value)
    }

    private static func install() {
        swizzle(UIApplication.self, #selector(UIApplication.sendEvent(_:)), #selector(UIApplication.skydive_sendEvent(_:)))
        swizzle(UIControl.self, #selector(UIControl.sendAction(_:to:for:)), #selector(UIControl.skydive_sendAction(_:to:for:)))
        swizzle(UIControl.self, #selector(UIControl.sendActions(for:)), #selector(UIControl.skydive_sendActions(for:)))
        swizzle(UIViewController.self, #selector(UIViewController.viewDidAppear(_:)), #selector(UIViewController.skydive_viewDidAppear(_:)))
        let center = NotificationCenter.default
        for name in [UITextField.textDidChangeNotification, UITextView.textDidChangeNotification] {
            center.addObserver(textObserver, selector: #selector(SkydiveTextObserver.textDidChange(_:)), name: name, object: nil)
        }
    }

    nonisolated private static func swizzle(_ cls: AnyClass, _ original: Selector, _ replacement: Selector) {
        guard let o = class_getInstanceMethod(cls, original), let r = class_getInstanceMethod(cls, replacement) else { return }
        if class_addMethod(cls, original, method_getImplementation(r), method_getTypeEncoding(r)) {
            class_replaceMethod(cls, replacement, method_getImplementation(o), method_getTypeEncoding(o))
        } else {
            method_exchangeImplementations(o, r)
        }
    }

    // MARK: Events

    /// Feed `event` to `targets` and return `false` when it must be swallowed.
    static func shouldDeliver(_ event: UIEvent, to targets: [SkydiveGuard]) -> Bool {
        switch event.type {
        case .touches:
            return handleTouches(event, targets)
        case .presses:
            return handlePresses(event, targets)
        default:
            return true
        }
    }

    static func withTouchDispatch(_ body: () -> Void) {
        touchDispatchDepth += 1
        defer { touchDispatchDepth -= 1 }
        body()
    }

    private static func handleTouches(_ event: UIEvent, _ targets: [SkydiveGuard]) -> Bool {
        guard let touches = event.allTouches, !touches.isEmpty else { return true }
        var deliver = true
        for touch in touches {
            let id = ObjectIdentifier(touch)
            if !targets.isEmpty, touch.phase == .moved || !isKeyboardTouch(touch) {
                let ptype = pointerType(of: touch)
                switch touch.phase {
                case .began:
                    let isMouse = ptype == "mouse"
                    let sample = sampleFor(touch, kind: isMouse ? .pointerdown : .touch, pointerType: ptype, withTarget: true)
                    if feed(sample, isMouse ? .pointerdown : .touch, targets) { blockedTouches.insert(id) }
                case .moved where ptype == "mouse":
                    _ = feed(sampleFor(touch, kind: .pointermove, pointerType: ptype, withTarget: false), .pointermove, targets)
                case .ended where isInside(touch):
                    // The touch-down was already delivered, so the event itself is not cancelled here;
                    // control actions are suppressed instead while a guard is blocking.
                    _ = feed(sampleFor(touch, kind: .click, pointerType: ptype, withTarget: true), .click, targets)
                default:
                    break
                }
            }
            if blockedTouches.contains(id) { deliver = false }
        }
        for touch in touches where touch.phase == .ended || touch.phase == .cancelled {
            blockedTouches.remove(ObjectIdentifier(touch))
        }
        return deliver
    }

    private static func handlePresses(_ event: UIEvent, _ targets: [SkydiveGuard]) -> Bool {
        guard let event = event as? UIPressesEvent else { return true }
        var deliver = true
        for press in event.allPresses {
            let id = ObjectIdentifier(press)
            if press.phase == .began, !targets.isEmpty {
                // Never record which key was pressed: anti-skydive is not a keylogger.
                let sample = InputSample(kind: .keydown, t: press.timestamp * 1000, trusted: true)
                if feed(sample, .keydown, targets) { blockedPresses.insert(id) }
            }
            if blockedPresses.contains(id) { deliver = false }
            if press.phase == .ended || press.phase == .cancelled { blockedPresses.remove(id) }
        }
        return deliver
    }

    /// Feed one sample to every guard observing `signal`; `true` when any guard asks to cancel.
    @discardableResult
    static func feed(_ sample: InputSample, _ signal: ObservedSignal, _ targets: [SkydiveGuard]) -> Bool {
        var cancel = false
        for target in targets where target.options.observe.contains(signal) {
            if target.handleNative(sample) { cancel = true }
        }
        return cancel
    }

    private static func pointerType(of touch: UITouch) -> String {
        switch touch.type {
        case .direct, .indirect: return "touch"
        case .pencil: return "pen"
        case .indirectPointer: return "mouse"
        @unknown default: return "touch"
        }
    }

    private static func sampleFor(_ touch: UITouch, kind: InputKind, pointerType: String, withTarget: Bool) -> InputSample {
        let p = touch.location(in: nil)
        return InputSample(
            kind: kind,
            t: touch.timestamp * 1000,
            x: Double(p.x),
            y: Double(p.y),
            pointerType: pointerType,
            trusted: true,
            target: withTarget ? label(for: touch.view) : nil
        )
    }

    /// Touches on the system keyboard (when they reach the app at all) are typing, which is
    /// observed through `input` text changes instead of as taps.
    private static func isKeyboardTouch(_ touch: UITouch) -> Bool {
        guard let window = touch.window else { return false }
        let name = String(describing: type(of: window))
        return name.contains("Keyboard") || name.contains("TextEffects")
    }

    private static func isInside(_ touch: UITouch) -> Bool {
        guard let view = touch.view else { return false }
        return view.bounds.contains(touch.location(in: view))
    }

    static func label(for view: UIView?) -> String? {
        guard let view else { return nil }
        if let id = view.accessibilityIdentifier, !id.isEmpty { return id }
        return typeName(view)
    }

    static func typeName(_ object: AnyObject) -> String {
        let name = String(describing: type(of: object))
        return name.firstIndex(of: "<").map { String(name[..<$0]) } ?? name
    }

    static var now: Double { ProcessInfo.processInfo.systemUptime * 1000 }

    // MARK: Controls, navigation, text

    static var anyBlocking: Bool {
        let t = now
        return activeGuards.contains { $0.options.block && $0.isBlocking(at: t) }
    }

    /// `sendActions(for: .touchUpInside)` outside of touch handling: a programmatic tap.
    /// Returns `true` when the action must be suppressed.
    static func programmaticAction(on control: UIControl) -> Bool {
        let targets = activeGuards
        guard !targets.isEmpty, touchDispatchDepth == 0 else { return false }
        // Assistive technologies can activate controls without touches; don't call them untrusted.
        let assistive = UIAccessibility.isVoiceOverRunning || UIAccessibility.isSwitchControlRunning
        let sample = InputSample(kind: .click, t: now, trusted: assistive ? nil : false, target: label(for: control))
        let cancel = feed(sample, .click, targets)
        return cancel || anyBlocking
    }

    static func viewDidAppear(_ controller: UIViewController) {
        if controller is UINavigationController || controller is UITabBarController
            || controller is UISplitViewController || controller is UIPageViewController
        {
            return
        }
        // UIKit-internal controllers (keyboard, alerts, remote views) are not screen transitions.
        if Bundle(for: type(of: controller)) == Bundle(for: UIViewController.self) { return }
        let targets = activeGuards
        guard !targets.isEmpty else { return }
        feed(InputSample(kind: .navigation, t: now, trusted: true, target: typeName(controller)), .navigation, targets)
    }

    static func textDidChange(_ view: UIView?) {
        let targets = activeGuards
        guard !targets.isEmpty else { return }
        feed(InputSample(kind: .input, t: now, trusted: true, target: label(for: view)), .input, targets)
    }
}

/// Text-change notifications are posted on the main thread by UIKit text views.
@MainActor
private final class SkydiveTextObserver: NSObject {
    @objc func textDidChange(_ note: Notification) {
        SkydiveUIKitBridge.textDidChange(note.object as? UIView)
    }
}

extension UIApplication {
    @objc dynamic func skydive_sendEvent(_ event: UIEvent) {
        guard SkydiveUIKitBridge.shouldDeliver(event, to: SkydiveUIKitBridge.activeGuards) else { return }
        if event.type == .touches {
            SkydiveUIKitBridge.withTouchDispatch { skydive_sendEvent(event) }
        } else {
            skydive_sendEvent(event)
        }
    }
}

extension UIControl {
    @objc dynamic func skydive_sendActions(for controlEvents: UIControl.Event) {
        if !controlEvents.isDisjoint(with: [.touchUpInside, .primaryActionTriggered]),
            SkydiveUIKitBridge.programmaticAction(on: self)
        {
            return
        }
        skydive_sendActions(for: controlEvents)
    }

    @objc dynamic func skydive_sendAction(_ action: Selector, to target: Any?, for event: UIEvent?) {
        if event != nil, SkydiveUIKitBridge.anyBlocking { return }
        skydive_sendAction(action, to: target, for: event)
    }
}

extension UIViewController {
    @objc dynamic func skydive_viewDidAppear(_ animated: Bool) {
        skydive_viewDidAppear(animated)
        SkydiveUIKitBridge.viewDidAppear(self)
    }
}
#endif
