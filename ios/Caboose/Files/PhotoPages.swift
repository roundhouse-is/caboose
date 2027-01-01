import PDFKit

/// Photos of paper as the pages of one PDF, so that the reader of files takes them like any other scan.
nonisolated enum PhotoPages {
    /// As fine as `PageEye` reads a page.
    private static let side: CGFloat = 2_600

    /// Upright, no larger than it is read, and without the place it was taken at. Nil when it is no picture.
    @concurrent static func small(_ photo: Data) async -> Data? { Pictures.stripMetadata(photo, maxEdge: side, quality: 0.8, forceJpeg: true) }
    @concurrent static func small(_ photo: UIImage) async -> Data? { if let d = photo.jpegData(compressionQuality: 0.95) { await small(d) } else { nil } }

    /// `photo` from `small`, turned so that its words stand upright when they lie on their side.
    @concurrent static func upright(_ photo: Data) async -> Data {
        guard let image = UIImage(data: photo)?.cgImage else { return photo }
        let (turn, _) = await PageTurn.of(image)
        guard turn != 0, let up = PageTurn.rotated(image, turn), let data = UIImage(cgImage: up).jpegData(compressionQuality: 0.8) else { return photo }
        return data
    }

    /// `photos` come from `small`.
    @concurrent static func pdf(_ photos: [Data]) async -> Data? {
        let d = PDFDocument()
        for p in photos {
            guard let image = UIImage(data: p), let page = PDFPage(image: image) else { return nil }
            d.insert(page, at: d.pageCount)
        }
        guard d.pageCount > 0, let raw = d.dataRepresentation() else { return nil }
        return PdfMetadata.strip(raw, keepTitle: false)
    }
}
