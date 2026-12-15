#if canImport(SwiftUI) && canImport(UIKit) && os(iOS)
import Combine
import SwiftUI
#if canImport(AntiSkydiveCore)
import AntiSkydiveCore
#endif

private struct SkydiveGuardKey: EnvironmentKey {
    static let defaultValue: SkydiveGuard? = nil
}

extension EnvironmentValues {
    /// The guard installed by the nearest ``SwiftUI/View/skydiveGuard(_:)-swift.method`` ancestor.
    public var skydiveGuard: SkydiveGuard? {
        get { self[SkydiveGuardKey.self] }
        set { self[SkydiveGuardKey.self] = newValue }
    }
}

private final class SkydiveGuardHolder: ObservableObject {
    let skydiveGuard: SkydiveGuard

    init(_ options: GuardOptions) {
        var options = options
        options.autoStart = false
        skydiveGuard = SkydiveGuard(options)
    }
}

private struct OwnedSkydiveGuardModifier: ViewModifier {
    @StateObject private var holder: SkydiveGuardHolder

    init(options: GuardOptions) {
        _holder = StateObject(wrappedValue: SkydiveGuardHolder(options))
    }

    func body(content: Content) -> some View {
        content.modifier(SharedSkydiveGuardModifier(skydiveGuard: holder.skydiveGuard))
    }
}

private struct SharedSkydiveGuardModifier: ViewModifier {
    let skydiveGuard: SkydiveGuard

    func body(content: Content) -> some View {
        content
            .environment(\.skydiveGuard, skydiveGuard)
            .onAppear { skydiveGuard.start() }
            .onDisappear { skydiveGuard.stop() }
    }
}

private struct SkydiveScreenModifier: ViewModifier {
    let name: String
    @Environment(\.skydiveGuard) private var skydiveGuard

    func body(content: Content) -> some View {
        content.onAppear { skydiveGuard?.record(.navigation, trusted: true, target: name) }
    }
}

/// Latest `perform` closure for a view-attached global handler (updated every SwiftUI body pass).
private final class SkydiveOnSkydiveAction: @unchecked Sendable {
    var perform: (SkydiveDetectedError) -> Void
    init(_ perform: @escaping (SkydiveDetectedError) -> Void) { self.perform = perform }
}

/// Registers ``AntiSkydive/onSkydive(_:)`` while the view is visible. Combine/`onReceive` lost
/// events when another handler’s `@Published` update re-rendered the hierarchy during `emit(_:)`.
private final class SkydiveOnSkydiveRegistration: ObservableObject {
    let actionBox = SkydiveOnSkydiveAction { _ in }
    private var token: SkydiveCancellable?

    func start() {
        guard token == nil else { return }
        let box = actionBox
        token = AntiSkydive.onSkydive { error in box.perform(error) }
    }

    func stop() {
        token?.cancel()
        token = nil
    }
}

private struct OnSkydiveModifier: ViewModifier {
    let action: (SkydiveDetectedError) -> Void
    @StateObject private var registration = SkydiveOnSkydiveRegistration()

    func body(content: Content) -> some View {
        registration.actionBox.perform = action
        return content
            .onAppear { registration.start() }
            .onDisappear { registration.stop() }
    }
}

extension View {
    /// Guard this view hierarchy while it is on screen: the guard starts on appear and stops on
    /// disappear. SwiftUI input flows through `UIApplication.sendEvent`, so taps, Pencil,
    /// trackpad and hardware keys are all observed.
    ///
    /// ```swift
    /// CheckoutView()
    ///     .skydiveGuard(GuardOptions(source: "checkout", block: true))
    /// ```
    public func skydiveGuard(_ options: GuardOptions = GuardOptions()) -> some View {
        modifier(OwnedSkydiveGuardModifier(options: options))
    }

    /// Attach an existing guard (started on appear, stopped on disappear).
    public func skydiveGuard(_ skydiveGuard: SkydiveGuard) -> some View {
        modifier(SharedSkydiveGuardModifier(skydiveGuard: skydiveGuard))
    }

    /// Run `action` on the main thread for every detection (global, from every guard).
    public func onSkydive(perform action: @escaping (SkydiveDetectedError) -> Void) -> some View {
        modifier(OnSkydiveModifier(action: action))
    }

    /// Record a `navigation` operation named `name` into the enclosing guard when this screen appears.
    /// Use it for SwiftUI navigation that does not present a new view controller.
    public func skydiveScreen(_ name: String) -> some View {
        modifier(SkydiveScreenModifier(name: name))
    }
}
#endif
