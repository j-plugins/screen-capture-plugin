// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "SCShim",
    platforms: [.macOS(.v13)],
    products: [
        .library(name: "SCShim", type: .dynamic, targets: ["SCShim"]),
    ],
    targets: [
        .target(name: "SCShim"),
    ]
)
