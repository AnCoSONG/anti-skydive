#if canImport(UIKit) && os(iOS)
import UIKit
#if canImport(AntiSkydiveCore)
import AntiSkydiveCore
#endif

/// A `UIWindow` that feeds its own events to one ``SkydiveGuard``, without intercepting the
/// whole application. Use it when only part of the app (e.g. a payment flow window) is guarded.
///
/// Create the guard with `autoStart: false`; a started guard is already fed application-wide.
///
/// ```swift
/// let window = SkydiveWindow(windowScene: scene)
/// window.skydiveGuard = SkydiveGuard(GuardOptions(source: "payment", block: true, autoStart: false))
/// ```
open class SkydiveWindow: UIWindow {
    public var skydiveGuard: SkydiveGuard?

    open override func sendEvent(_ event: UIEvent) {
        if let skydiveGuard, !SkydiveUIKitBridge.shouldDeliver(event, to: [skydiveGuard]) { return }
        super.sendEvent(event)
    }
}

@MainActor
private final class SkydiveGestureObserver: NSObject {
    weak var skydiveGuard: SkydiveGuard?
    let kind: InputKind
    let target: String?

    init(skydiveGuard: SkydiveGuard, kind: InputKind, target: String?) {
        self.skydiveGuard = skydiveGuard
        self.kind = kind
        self.target = target
    }

    @objc func handle(_ recognizer: UIGestureRecognizer) {
        guard recognizer.state == .ended, let skydiveGuard else { return }
        let p = recognizer.location(in: nil)
        skydiveGuard.record(
            kind,
            x: Double(p.x),
            y: Double(p.y),
            trusted: true,
            target: target ?? SkydiveUIKitBridge.label(for: recognizer.view)
        )
    }
}

private var gestureObserversKey: UInt8 = 0

extension UIGestureRecognizer {
    /// Record `kind` into `skydiveGuard` every time this recognizer recognizes (discrete) or
    /// ends (continuous). Useful for custom gestures that stand for an operation, e.g. a
    /// swipe-to-confirm recorded as `.submit`.
    public func skydiveRecord(_ kind: InputKind = .custom, into skydiveGuard: SkydiveGuard, target: String? = nil) {
        let observer = SkydiveGestureObserver(skydiveGuard: skydiveGuard, kind: kind, target: target)
        addTarget(observer, action: #selector(SkydiveGestureObserver.handle(_:)))
        var observers = objc_getAssociatedObject(self, &gestureObserversKey) as? [SkydiveGestureObserver] ?? []
        observers.append(observer)
        objc_setAssociatedObject(self, &gestureObserversKey, observers, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
    }
}
#endif
