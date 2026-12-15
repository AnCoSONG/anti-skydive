import AntiSkydive
import Combine
import SwiftUI

@main
struct AntiSkydiveDemoApp: App {
    @StateObject private var log = DetectionLog.shared

    init() {
        // One global handler for the whole app: this is where an R&D team handles every detection.
        AntiSkydive.onSkydive { error in
            print("[demo] \(error.code) \(error.detector) speedup=\(error.speedup ?? 0)")
            DetectionLog.shared.recordHandler(error)
        }
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(log)
                .skydiveGuard(GuardOptions(source: "demo", block: true, blockForMs: 2000))
                .onSkydive { DetectionLog.shared.recordModifier($0) }
                // Same modifier, but reaching the log through the App's @StateObject.
                .onSkydive { log.recordStateObjectModifier($0) }
        }
    }
}

final class DetectionLog: ObservableObject {
    static let shared = DetectionLog()

    @Published private(set) var entries: [SkydiveDetectedError] = []
    /// Detections seen by the global `AntiSkydive.onSkydive` handler.
    @Published private(set) var handlerCount = 0
    /// Detections seen through `AntiSkydive.publisher` and `AntiSkydive.detections` directly.
    @Published private(set) var publisherCount = 0
    @Published private(set) var streamCount = 0
    @Published private(set) var stateObjectModifierCount = 0

    private var subscription: AnyCancellable?

    private init() {
        subscription = AntiSkydive.publisher.sink { _ in
            DispatchQueue.main.async { DetectionLog.shared.publisherCount += 1 }
        }
        Task { @MainActor in
            for await _ in AntiSkydive.detections { DetectionLog.shared.streamCount += 1 }
        }
    }

    func recordHandler(_ error: SkydiveDetectedError) {
        handlerCount += 1
    }

    /// Detections seen by the SwiftUI `.onSkydive` modifier.
    func recordStateObjectModifier(_ error: SkydiveDetectedError) {
        stateObjectModifierCount += 1
    }

    func recordModifier(_ error: SkydiveDetectedError) {
        entries.insert(error, at: 0)
    }
}
