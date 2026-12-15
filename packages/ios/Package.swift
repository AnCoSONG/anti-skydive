// swift-tools-version:5.9
import PackageDescription

let package = Package(
    name: "AntiSkydive",
    platforms: [
        .iOS(.v14),
        .tvOS(.v14),
        .macOS(.v11),
    ],
    products: [
        // UIKit / SwiftUI bindings plus everything in AntiSkydiveCore (re-exported).
        .library(name: "AntiSkydive", targets: ["AntiSkydive"]),
        // Platform-independent detection engine only (no UIKit), for extensions, servers and tests.
        .library(name: "AntiSkydiveCore", targets: ["AntiSkydiveCore"]),
    ],
    targets: [
        .target(name: "AntiSkydiveCore"),
        .target(name: "AntiSkydive", dependencies: ["AntiSkydiveCore"]),
        .executableTarget(
            name: "SkydiveSimulator",
            dependencies: ["AntiSkydiveCore"],
            path: "Examples/SkydiveSimulator"
        ),
        .testTarget(name: "AntiSkydiveCoreTests", dependencies: ["AntiSkydiveCore"]),
        .testTarget(name: "AntiSkydiveTests", dependencies: ["AntiSkydive"]),
    ]
)
