import UIKit

nonisolated enum Pictures {
    /// A picture no larger than the screen needs, read away from the main thread.
    @concurrent static func load(_ url: URL, most: CGFloat) async -> UIImage? {
        (try? Data(contentsOf: url)).flatMap { small($0, most) }
    }
    static func small(_ data: Data, _ most: CGFloat) -> UIImage? {
        guard let s = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        let o: [CFString: Any] = [kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceThumbnailMaxPixelSize: most, kCGImageSourceCreateThumbnailWithTransform: true]
        return CGImageSourceCreateThumbnailAtIndex(s, 0, o as CFDictionary).map { UIImage(cgImage: $0) }
    }
    /// In one message.
    static let most = 4
    /// What is sent and kept of a photo: small enough for a request, turned the way it was held, and without the place it was taken at.
    @concurrent static func photo(_ data: Data) async -> Data? { small(data, 1536)?.jpegData(compressionQuality: 0.85) }
}
