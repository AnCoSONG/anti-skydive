import AntiSkydive
import SwiftUI
import UIKit

struct ContentView: View {
    @EnvironmentObject private var log: DetectionLog
    @Environment(\.skydiveGuard) private var skydiveGuard
    @State private var taps = 0
    @State private var controlTaps = 0
    @State private var agentTask: Task<Void, Never>?

    var body: some View {
        NavigationView {
            List {
                Section(header: Text("Status")) {
                    Text("handler detections: \(log.handlerCount)")
                        .accessibilityIdentifier("handler-count")
                    Text("modifier detections: \(log.entries.count)")
                        .accessibilityIdentifier("modifier-count")
                    Text("last: \(log.entries.first.map { "\($0.detector) \($0.reason)" } ?? "none")")
                        .accessibilityIdentifier("last-detection")
                }

                Section(header: Text("Be a human")) {
                    Button("Tap me (\(taps))") { taps += 1 }
                        .accessibilityIdentifier("human-button")
                    TextField("Type something", text: .constant(""))
                }

                Section(header: Text("Be the Skydive agent")) {
                    LegacyButton(title: "UIKit button (\(controlTaps))") { controlTaps += 1 }
                        .frame(height: 44)
                    Button("Programmatic taps every 15 ms") { startAgent(programmatic: true) }
                        .accessibilityIdentifier("agent-programmatic")
                    Button("Recorded taps every 15 ms") { startAgent(programmatic: false) }
                    Button("Stop agent", role: .destructive, action: stopAgent)
                }

                Section(header: Text("Detections")) {
                    ForEach(Array(log.entries.enumerated()), id: \.offset) { _, error in
                        VStack(alignment: .leading, spacing: 4) {
                            Text(error.detector).font(.headline)
                            Text(error.reason).font(.caption)
                            if let speedup = error.speedup {
                                Text(String(format: "~%.1fx human speed", speedup)).font(.caption2)
                            }
                        }
                    }
                }
            }
            .navigationTitle("anti-skydive")
            .skydiveScreen("Home")
        }
        .navigationViewStyle(.stack)
    }

    /// Simulates a computer-use agent. `programmatic` drives a real `UIButton` with
    /// `sendActions(for: .touchUpInside)` (observed by the UIControl hook, `trusted: false`);
    /// otherwise taps are recorded directly into the guard.
    private func startAgent(programmatic: Bool) {
        stopAgent()
        let skydiveGuard = skydiveGuard
        agentTask = Task { @MainActor in
            for _ in 0..<40 where !Task.isCancelled {
                if programmatic {
                    LegacyButton.lastButton?.sendActions(for: .touchUpInside)
                } else {
                    skydiveGuard?.record(.touch, x: 120, y: 300, pointerType: "touch", target: "agent")
                }
                try? await Task.sleep(nanoseconds: 15_000_000)
            }
        }
    }

    private func stopAgent() {
        agentTask?.cancel()
        agentTask = nil
    }
}

/// A plain `UIButton`, to demonstrate the UIControl hooks.
struct LegacyButton: UIViewRepresentable {
    @MainActor static weak var lastButton: UIButton?
    let title: String
    let action: () -> Void

    func makeUIView(context: Context) -> UIButton {
        let button = UIButton(type: .system)
        button.accessibilityIdentifier = "uikit-button"
        let coordinator = context.coordinator
        button.addAction(UIAction { _ in coordinator.action() }, for: .touchUpInside)
        LegacyButton.lastButton = button
        return button
    }

    func updateUIView(_ button: UIButton, context: Context) {
        button.setTitle(title, for: .normal)
        context.coordinator.action = action
    }

    func makeCoordinator() -> Coordinator { Coordinator(action: action) }

    final class Coordinator {
        var action: () -> Void
        init(action: @escaping () -> Void) { self.action = action }
    }
}
