// swift-tools-version: 6.0
import PackageDescription

// The speech runtime as its makers release it for iOS. The addresses and sums are those of the Package.swift of sherpa-onnx 2.0.4 and of
// onnxruntime-libs 1.28.2. Taking those packages themselves would clone two large repositories for the same two files.
let package = Package(
    name: "Hearing",
    platforms: [.iOS(.v18)],
    products: [.library(name: "Hearing", targets: ["Hearing"])],
    targets: [
        .binaryTarget(
            name: "SherpaOnnxIOS",
            url: "https://github.com/k2-fsa/sherpa-onnx/releases/download/xcframework/sherpa-onnx-v2.0.4-ios-static.xcframework.zip",
            checksum: "4a4e58ea56acfb240003cb2fcf15c88117b3afbc75e779ab7fa12c7a005c8979"),
        .binaryTarget(
            name: "OnnxruntimeIOS",
            url: "https://github.com/csukuangfj/onnxruntime-libs/releases/download/v1.28.2/onnxruntime-ios-static-xcframework-1.28.2.xcframework.zip",
            checksum: "2c2299acbb461d26d4bac4bc85985d40e7c7177ed6072703ae0846d88b0b4599"),
        .target(
            name: "Hearing", dependencies: ["SherpaOnnxIOS", "OnnxruntimeIOS"],
            linkerSettings: [.linkedFramework("CoreML"), .linkedFramework("Foundation"), .linkedLibrary("c++")]),
    ]
)
