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
    /// How often each picture was turned since the start, so that it is drawn again.
    @MainActor static let turned = Turned()
    @MainActor @Observable final class Turned { fileprivate(set) var times: [String: Int] = [:] }
    /// Turns the stored picture a quarter to the right, for good. It keeps its name, because documents and earlier turns hold it.
    /// `next` hears of the turned bytes before they take the place of the old ones.
    @MainActor static func turn(_ url: URL, _ next: (Data) -> Void = { _ in }) async -> Bool {
        guard let out = await quarter(url) else { return false }
        next(out)
        guard (try? out.write(to: url, options: .atomic)) != nil else { return false }
        turned.times[url.lastPathComponent, default: 0] += 1
        return true
    }
    @concurrent private static func quarter(_ url: URL) async -> Data? {
        guard let data = try? Data(contentsOf: url), let s = CGImageSourceCreateWithData(data as CFData, nil), let image = CGImageSourceCreateImageAtIndex(s, 0, nil) else { return nil }
        let side = max(image.width, image.height)
        // The same way in which it is shown, so that one that is only marked as turned starts from what the person sees.
        guard let seen = small(data, CGFloat(side))?.cgImage else { return nil }
        let size = CGSize(width: seen.height, height: seen.width), format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let next = UIGraphicsImageRenderer(size: size, format: format).image { _ in UIImage(cgImage: seen, scale: 1, orientation: .right).draw(in: CGRect(origin: .zero, size: size)) }
        return data.starts(with: [0xFF, 0xD8]) ? next.jpegData(compressionQuality: 0.92) : next.pngData()
    }
    /// In one message, sent or drawn.
    static let most = 4
    /// What is sent and kept of a photo: small enough for a request, turned the way it was held, and without the place it was taken at.
    @concurrent static func photo(_ data: Data) async -> Data? { small(data, 1536)?.jpegData(compressionQuality: 0.85) }
}
