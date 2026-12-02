// swift-tools-version:5.9
import PackageDescription

let package = Package(
    name: "ScreenDockTouch",
    platforms: [.macOS(.v13)],
    dependencies: [
        // Self-updates from screendock.cressu.com/mac/appcast.xml (MIT licence).
        .package(url: "https://github.com/sparkle-project/Sparkle", exact: "2.10.1"),
    ],
    targets: [
        // Pure protocol + mapping logic (unit-tested, shared vectors with the Android app).
        .target(name: "TouchCore"),
        // Menu-bar app: listener, pairing prompt, input injection, updates.
        .executableTarget(
            name: "ScreenDockTouch",
            dependencies: ["TouchCore", .product(name: "Sparkle", package: "Sparkle")],
            linkerSettings: [.unsafeFlags(["-Xlinker", "-rpath", "-Xlinker", "@executable_path/../Frameworks"])]
        ),
        .testTarget(name: "TouchCoreTests", dependencies: ["TouchCore"]),
    ]
)
