// swift-tools-version: 5.10
import PackageDescription
let package = Package(
    name: "Vaivem",
    platforms: [.macOS(.v13)],
    targets: [.executableTarget(name: "Vaivem", path: "Sources/Vaivem")]
)
