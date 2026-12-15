import AntiSkydive
import SwiftUI
import UIKit
import UIKit.UIGestureRecognizerSubclass

struct ContentView: View {
    @EnvironmentObject private var log: DetectionLog
    @ObservedObject private var probe = TouchProbe.shared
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
                    Text(diagnostics)
                        .font(.caption2)
                        .accessibilityIdentifier("diag")
                        .background(TouchProbeInstaller())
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
                    Button("Hop touch burst every 15 ms") { startHopBurst() }
                        .accessibilityIdentifier("agent-touch-burst")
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

    private var diagnostics: String {
        "pub=\(log.publisherCount) stream=\(log.streamCount) stateObjectModifier=\(log.stateObjectModifierCount) "
            + "touches=\(probe.downTimes.count) gaps=\(probe.recentGaps)"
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

    /// Agent-speed touches hopping between targets (not same-spot spam); fed through the guard like
    /// `sendEvent` samples after the bridge maps native input.
    private func startHopBurst() {
        stopAgent()
        let skydiveGuard = skydiveGuard
        agentTask = Task { @MainActor in
            for i in 0..<24 where !Task.isCancelled {
                let x = (i % 2 == 0) ? 120.0 : 280.0
                skydiveGuard?.record(.touch, x: x, y: 300, pointerType: "touch", target: "human-button")
                try? await Task.sleep(nanoseconds: 15_000_000)
            }
        }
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

/// Records the timestamp of every touch-down that reaches the window, to measure the cadence of
/// test-driven input. Never recognizes, so it does not interfere with the app's gestures.
final class TouchProbe: ObservableObject {
    static let shared = TouchProbe()
    @Published private(set) var downTimes: [Double] = []

    /// Intervals (ms) between the last 13 touch-downs.
    var recentGaps: String {
        let tail = downTimes.suffix(13)
        return zip(tail.dropFirst(), tail).map { String(Int(($0 - $1).rounded())) }.joined(separator: ",")
    }

    func record(_ t: Double) { downTimes.append(t) }
}

private final class TouchProbeRecognizer: UIGestureRecognizer, UIGestureRecognizerDelegate {
    override init(target: Any?, action: Selector?) {
        super.init(target: target, action: action)
        cancelsTouchesInView = false
        delaysTouchesBegan = false
        delaysTouchesEnded = false
        delegate = self
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent) {
        for touch in touches { TouchProbe.shared.record(touch.timestamp * 1000) }
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent) {
        if event.allTouches?.allSatisfy({ $0.phase == .ended || $0.phase == .cancelled }) ?? true { state = .failed }
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent) { state = .failed }

    func gestureRecognizer(_ g: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool { true }
}

private struct TouchProbeInstaller: UIViewRepresentable {
    final class ProbeView: UIView {
        override func didMoveToWindow() {
            super.didMoveToWindow()
            guard let window, !(window.gestureRecognizers ?? []).contains(where: { $0 is TouchProbeRecognizer }) else { return }
            window.addGestureRecognizer(TouchProbeRecognizer(target: nil, action: nil))
        }
    }

    func makeUIView(context: Context) -> ProbeView {
        let view = ProbeView()
        view.isUserInteractionEnabled = false
        return view
    }

    func updateUIView(_ view: ProbeView, context: Context) {}
}
