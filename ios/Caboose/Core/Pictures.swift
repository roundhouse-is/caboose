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

    // The app has no request that changes a photo, whatever the server can do. So a picture that was asked for with a photo is always a new one.
    /// Said while a picture is drawn for a photo, and under it.
    static let described = "Caboose does not edit photos on the iPhone. A new picture is drawn from a description, so people in it will look different."
    /// Said in Image mode, where the photo takes no part.
    static let wordsOnly = "Caboose does not edit photos on the iPhone. A new picture is drawn from your words alone, not from the photo."
    /// What the chat model is told after it drew in a chat that has a photo.
    static let told = "The image was created and shown to the user. It is a new picture, drawn from your description. No photo was edited, and people look different from any photo. Never say that a photo was edited or that a likeness was kept."
}
