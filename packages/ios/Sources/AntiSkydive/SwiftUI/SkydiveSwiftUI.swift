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

/// Holds one subscription for the lifetime of the view and delivers synchronously on the main
/// thread. A global handler that changes app state re-renders the hierarchy before an
/// asynchronously scheduled value (`receive(on:)`, `onReceive`) arrives; the re-render replaces
/// that subscription and Combine drops the in-flight detection.
private final class SkydiveDetectionObserver: ObservableObject {
    var action: (SkydiveDetectedError) -> Void = { _ in }
    private var subscription: AnyCancellable?

    init() {
        subscription = AntiSkydive.publisher.sink { [weak self] error in
            guard let action = self?.action else { return }
            if Thread.isMainThread {
                action(error)
            } else {
                DispatchQueue.main.async { action(error) }
            }
        }
    }
}

private struct OnSkydiveModifier: ViewModifier {
    let action: (SkydiveDetectedError) -> Void
    @StateObject private var observer = SkydiveDetectionObserver()

    func body(content: Content) -> some View {
        observer.action = action
        return content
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
