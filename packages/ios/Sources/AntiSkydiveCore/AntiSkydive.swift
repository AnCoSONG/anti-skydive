import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
#if canImport(Combine)
import Combine
#endif

/// A global detection handler. A throwing handler is caught and logged and never stops the others.
public typealias SkydiveHandler = (SkydiveDetectedError) throws -> Void

extension Notification.Name {
    /// Posted in ``SkydiveMode/event`` mode. `userInfo["error"]` holds the ``SkydiveDetectedError``.
    public static let skydiveDetected = Notification.Name("AntiSkydive.skydiveDetected")
}

/// Handle returned by ``AntiSkydive/onSkydive(_:)``. Call ``cancel()`` to unregister.
///
/// Unlike Combine's `AnyCancellable`, it does **not** unregister on `deinit`: a global handler
/// installed at launch keeps working even if the token is discarded.
public final class SkydiveCancellable: Hashable, @unchecked Sendable {
    private let onCancel: (SkydiveCancellable) -> Void

    init(_ onCancel: @escaping (SkydiveCancellable) -> Void) {
        self.onCancel = onCancel
    }

    public func cancel() { onCancel(self) }

    public static func == (lhs: SkydiveCancellable, rhs: SkydiveCancellable) -> Bool { lhs === rhs }
    public func hash(into hasher: inout Hasher) { hasher.combine(ObjectIdentifier(self)) }
}

#if canImport(Combine)
extension SkydiveCancellable: Cancellable {}
#endif

/// Options for ``AntiSkydive/dispatch(_:options:)``.
public struct DispatchOptions {
    /// Default ``SkydiveMode/event``.
    public var mode: SkydiveMode
    /// Local handler for this guard only, called after global handlers.
    public var onDetect: ((SkydiveDetectedError) -> Void)?
    /// Called in ``SkydiveMode/report`` mode.
    public var report: ((SkydiveDetectedError) -> Void)?
    /// In ``SkydiveMode/report`` mode, POST the error JSON here (fire-and-forget).
    public var reportURL: URL?
    /// Session used for `reportURL`. Default `URLSession.shared`.
    public var urlSession: URLSession?

    public init(
        mode: SkydiveMode = .event,
        onDetect: ((SkydiveDetectedError) -> Void)? = nil,
        report: ((SkydiveDetectedError) -> Void)? = nil,
        reportURL: URL? = nil,
        urlSession: URLSession? = nil
    ) {
        self.mode = mode
        self.onDetect = onDetect
        self.report = report
        self.reportURL = reportURL
        self.urlSession = urlSession
    }
}

/// Process-wide entry points: the global handler registry and mode dispatch.
///
/// Register one handler at launch and let your R&D team handle every detection centrally:
///
/// ```swift
/// AntiSkydive.onSkydive { error in
///     Telemetry.log(error.code, try error.jsonData())
///     SessionManager.lockOut(reason: error.reason)
/// }
/// ```
///
/// All members are thread-safe. Handlers run synchronously on the thread that detected the
/// input (the main thread for UIKit input).
public enum AntiSkydive {
    private static let lock = NSLock()
    private static var handlers: [(id: ObjectIdentifier, token: SkydiveCancellable, handler: SkydiveHandler)] = []
    private static var sinks: [UUID: (SkydiveDetectedError) -> Void] = [:]

    /// Where handler failures and `throw`-mode guard errors are logged. Default `NSLog`.
    public static var log: (String) -> Void = { NSLog("%@", $0) }

    /// Register a global handler invoked for every detection, from every guard, in every mode.
    /// Handlers run in registration order.
    @discardableResult
    public static func onSkydive(_ handler: @escaping SkydiveHandler) -> SkydiveCancellable {
        let token = SkydiveCancellable { offSkydive($0) }
        lock.lock()
        handlers.append((ObjectIdentifier(token), token, handler))
        lock.unlock()
        return token
    }

    /// Unregister a handler returned by ``onSkydive(_:)``.
    public static func offSkydive(_ token: SkydiveCancellable) {
        lock.lock()
        handlers.removeAll { $0.id == ObjectIdentifier(token) }
        lock.unlock()
    }

    /// Remove every global handler. Async streams and Combine subscribers are unaffected.
    public static func clearSkydiveHandlers() {
        lock.lock()
        handlers.removeAll()
        lock.unlock()
    }

    /// Number of registered global handlers.
    public static var handlerCount: Int {
        lock.lock()
        defer { lock.unlock() }
        return handlers.count
    }

    /// Deliver an error to every global handler, then to async streams and Combine subscribers.
    /// A throwing handler never breaks the others.
    public static func emit(_ error: SkydiveDetectedError) {
        lock.lock()
        let snapshot = handlers.map(\.handler)
        let sinkSnapshot = Array(sinks.values)
        lock.unlock()
        for handler in snapshot {
            do {
                try handler(error)
            } catch {
                log("[anti-skydive] onSkydive handler failed: \(error)")
            }
        }
        for sink in sinkSnapshot { sink(error) }
    }

    /// Route a detection through global handlers and the configured mode.
    ///
    /// - Throws: the error itself in ``SkydiveMode/throw`` mode.
    public static func dispatch(_ error: SkydiveDetectedError, options: DispatchOptions = DispatchOptions(), sender: Any? = nil) throws {
        emit(error)
        options.onDetect?(error)
        switch options.mode {
        case .throw:
            throw error
        case .event:
            NotificationCenter.default.post(name: .skydiveDetected, object: sender, userInfo: ["error": error])
        case .report:
            options.report?(error)
            if let url = options.reportURL { sendReport(error, to: url, session: options.urlSession ?? .shared) }
        }
    }

    /// Every detection delivered by ``emit(_:)``, as an `AsyncStream`. Each access creates a new
    /// stream; it unregisters itself when the consuming task ends.
    ///
    /// ```swift
    /// for await error in AntiSkydive.detections { print(error.reason) }
    /// ```
    public static var detections: AsyncStream<SkydiveDetectedError> {
        AsyncStream { continuation in
            let id = addSink { continuation.yield($0) }
            continuation.onTermination = { _ in removeSink(id) }
        }
    }

    static func addSink(_ sink: @escaping (SkydiveDetectedError) -> Void) -> UUID {
        let id = UUID()
        lock.lock()
        sinks[id] = sink
        lock.unlock()
        return id
    }

    static func removeSink(_ id: UUID) {
        lock.lock()
        sinks[id] = nil
        lock.unlock()
    }

    private static func sendReport(_ error: SkydiveDetectedError, to url: URL, session: URLSession) {
        guard let body = try? error.jsonData() else { return }
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.httpBody = body
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        // Reporting must never break the host app: failures are ignored.
        session.dataTask(with: request) { _, _, _ in }.resume()
    }
}

#if canImport(Combine)
extension AntiSkydive {
    /// Every detection delivered by ``emit(_:)``, as a Combine publisher (on the detecting thread).
    @available(iOS 13.0, macOS 10.15, tvOS 13.0, watchOS 6.0, *)
    public static var publisher: AnyPublisher<SkydiveDetectedError, Never> {
        Deferred { () -> AnyPublisher<SkydiveDetectedError, Never> in
            let subject = PassthroughSubject<SkydiveDetectedError, Never>()
            let id = addSink { subject.send($0) }
            return subject.handleEvents(receiveCancel: { removeSink(id) }).eraseToAnyPublisher()
        }
        .eraseToAnyPublisher()
    }
}
#endif
