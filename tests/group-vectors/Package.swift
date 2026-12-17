// swift-tools-version: 5.9
import PackageDescription

// Built by generate.sh in a temporary folder, next to bitchat's own BitFoundation package.
let package = Package(
    name: "GroupVectors",
    platforms: [.macOS(.v13)],
    dependencies: [.package(path: "../localPackages/BitFoundation")],
    targets: [
        .executableTarget(
            name: "GroupVectors",
            dependencies: [.product(name: "BitFoundation", package: "BitFoundation")]
        )
    ]
)
