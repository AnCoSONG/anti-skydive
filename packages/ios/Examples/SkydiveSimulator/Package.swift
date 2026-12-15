// swift-tools-version:5.9
import PackageDescription

// Command-line replay of a human vs. a 26x agent session:  swift run --package-path Examples/SkydiveSimulator
let package = Package(
    name: "SkydiveSimulator",
    platforms: [.macOS(.v11)],
    dependencies: [.package(path: "../..")],
    targets: [
        .executableTarget(
            name: "SkydiveSimulator",
            dependencies: [.product(name: "AntiSkydiveCore", package: "ios")]
        ),
    ]
)
