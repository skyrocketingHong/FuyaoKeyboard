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
        .binaryTarget(name: "CRime", path: "Native/build/CRime.xcframework"),
        .target(name: "RimeKit", dependencies: ["CRime"],
                resources: [.copy("Resources/Notices"), .copy("Resources/opencc")],
                linkerSettings: [.linkedLibrary("c++")]),
        .testTarget(name: "RimeKitTests", dependencies: ["RimeKit"], resources: [.copy("Fixtures")]),
        .target(name: "CConversion", dependencies: ["CRime"]),
        .target(name: "KeyboardCore", dependencies: ["ZIPFoundation", "RimeKit", "CConversion"]),
        .testTarget(name: "KeyboardCoreTests", dependencies: ["KeyboardCore"]),
        // Exercise the same AppKit implementation as the settings preview and IMK.
        // These targets are not part of the KeyboardCore product.
        .target(name: "MacCandidateUI", dependencies: ["KeyboardCore"], path: "macOS",
                exclude: ["App", "InputMethod", "Settings"]),
        .testTarget(name: "MacCandidateUITests", dependencies: ["KeyboardCore", "MacCandidateUI"])
    ]
)
