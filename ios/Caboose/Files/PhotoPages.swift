import PDFKit

/// Photos of paper as the pages of one PDF, so that the reader of files takes them like any other scan.
nonisolated enum PhotoPages {
    /// As fine as `PageEye` reads a page.
    private static let side: CGFloat = 2_600

    /// Upright, no larger than it is read, and without the place it was taken at. Nil when it is no picture.
    @concurrent static func small(_ photo: Data) async -> Data? { Pictures.small(photo, side)?.jpegData(compressionQuality: 0.8) }
    @concurrent static func small(_ photo: UIImage) async -> Data? { if let d = photo.jpegData(compressionQuality: 0.95) { await small(d) } else { nil } }

    /// `photos` come from `small`.
    @concurrent static func pdf(_ photos: [Data]) async -> Data? {
        let d = PDFDocument()
        for p in photos {
            guard let image = UIImage(data: p), let page = PDFPage(image: image) else { return nil }
            d.insert(page, at: d.pageCount)
        }
        return d.pageCount == 0 ? nil : d.dataRepresentation()
    }
}
