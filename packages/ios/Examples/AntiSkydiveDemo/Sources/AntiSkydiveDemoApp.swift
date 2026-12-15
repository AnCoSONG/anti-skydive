import AntiSkydive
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
                .onSkydive { log.recordModifier($0) }
        }
    }
}

final class DetectionLog: ObservableObject {
    static let shared = DetectionLog()

    @Published private(set) var entries: [SkydiveDetectedError] = []
    /// Detections seen by the global `AntiSkydive.onSkydive` handler.
    @Published private(set) var handlerCount = 0

    func recordHandler(_ error: SkydiveDetectedError) {
        handlerCount += 1
    }

    /// Detections seen by the SwiftUI `.onSkydive` modifier.
    func recordModifier(_ error: SkydiveDetectedError) {
        entries.insert(error, at: 0)
    }
}
