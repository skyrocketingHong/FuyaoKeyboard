// swift-tools-version: 6.4
import PackageDescription

let package = Package(
    name: "FuyaoKeyboardKit",
    platforms: [.iOS(.v27), .macOS(.v27)],
    products: [.library(name: "KeyboardCore", targets: ["KeyboardCore"])],
    dependencies: [
        .package(url: "https://github.com/weichsel/ZIPFoundation.git", exact: "0.9.21")
    ],
    targets: [
        .target(name: "KeyboardCore", dependencies: ["ZIPFoundation"]),
        .testTarget(name: "KeyboardCoreTests", dependencies: ["KeyboardCore"])
    ]
)
