import AntiSkydive
import SwiftUI

@main
struct AntiSkydiveDemoApp: App {
    @StateObject private var log = DetectionLog()

    init() {
        // One global handler for the whole app: this is where an R&D team handles every detection.
        AntiSkydive.onSkydive { error in
            print("[demo] \(error.code) \(error.detector) speedup=\(error.speedup ?? 0)")
        }
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(log)
                .skydiveGuard(GuardOptions(source: "demo", block: true, blockForMs: 2000))
                .onSkydive { log.append($0) }
        }
    }
}

final class DetectionLog: ObservableObject {
    @Published private(set) var entries: [SkydiveDetectedError] = []

    func append(_ error: SkydiveDetectedError) {
        entries.insert(error, at: 0)
    }
}
