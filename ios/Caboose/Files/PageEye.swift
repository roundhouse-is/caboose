import PDFKit
import Vision

/// Reads the words of a page that is only a picture, such as a scan. The phone does this by itself, so it needs no model that can see and
/// nothing leaves the phone for it.
nonisolated enum PageEye {
    /// The long side in pixels: enough for the small print of a letter, and what a model gets to see.
    private static let fine: CGFloat = 2_600, plain: CGFloat = 1_400

    /// Empty when the page shows no words.
    static func words(_ page: PDFPage) async throws -> String {
        guard let picture = draw(page, fine) else { return "" }
        var ask = RecognizeDocumentsRequest()
        ask.textRecognitionOptions.automaticallyDetectLanguage = true
        guard let d = try await ask.perform(on: picture).first?.document else { return "" }
        // A table is read row by row. Its words are among the paragraphs too.
        var tables = d.tables.map { (box: $0.boundingRegion.boundingBox.cgRect, text: rows($0)) }.filter { !$0.text.isEmpty }
        let boxes = tables.map(\.box)
        var out: [String] = []
        for p in d.paragraphs {
            let box = p.boundingRegion.boundingBox.cgRect, middle = CGPoint(x: box.midX, y: box.midY)
            if boxes.contains(where: { $0.contains(middle) }) { continue }
            // The origin is at the bottom.
            for t in tables where t.box.midY > middle.y { out.append(t.text) }
            tables.removeAll { $0.box.midY > middle.y }
            out.append(p.transcript)
        }
        return (out + tables.map(\.text)).joined(separator: "\n\n")
    }
    private static func rows(_ t: DocumentObservation.Container.Table) -> String {
        t.rows.map { "| " + $0.map { $0.content.text.transcript.replacingOccurrences(of: "\n", with: " ") }.joined(separator: " | ") + " |" }.joined(separator: "\n")
    }

    /// For a model that sees. Nil when nothing is on the page.
    static func picture(_ page: PDFPage) -> Data? { draw(page, plain).flatMap { UIImage(cgImage: $0).jpegData(compressionQuality: 0.85) } }

    private static func draw(_ page: PDFPage, _ pixels: CGFloat) -> CGImage? {
        let box = page.bounds(for: .cropBox), turned = page.rotation % 180 != 0, size = turned ? CGSize(width: box.height, height: box.width) : box.size
        // A damaged file can give any size.
        guard size.width.isFinite, size.height.isFinite, size.width > 1, size.height > 1 else { return nil }
        let scale = pixels / max(size.width, size.height), width = max(Int(size.width * scale), 1), height = max(Int(size.height * scale), 1)
        guard let c = CGContext(data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue) else { return nil }
        c.setFillColor(gray: 1, alpha: 1); c.fill(CGRect(x: 0, y: 0, width: width, height: height))
        c.scaleBy(x: scale, y: scale)
        page.draw(with: .cropBox, to: c)
        guard let dots = c.data, UnsafeRawBufferPointer(start: dots, count: c.bytesPerRow * height).enumerated().contains(where: { $0.offset % c.bytesPerRow < width && $0.element < 250 }) else { return nil }
        return c.makeImage()
    }
}
