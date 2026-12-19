import PDFKit
import Vision

/// Reads the words of a page that is only a picture, such as a scan. The phone does this by itself, so it needs no model that can see and
/// nothing leaves the phone for it.
nonisolated enum PageEye {
    /// The long side in pixels: enough for the small print of a letter, and what a model gets to see.
    private static let fine: CGFloat = 2_600, plain: CGFloat = 1_400

    /// What was read from a page picture: its words, and whether the phone could not read it well. A page with no words on it is empty and not poor.
    struct Read: Equatable, Sendable { var text = "", poor = false, turn = 0 }
    /// A page as it is looked at: upright, with how well the phone reads it.
    struct Look: Sendable { let picture: CGImage, quality: ReadQuality, turn: Int
        /// For a model that sees. The picture is upright.
        var jpeg: Data? { UIImage(cgImage: picture).jpegData(compressionQuality: 0.85) } }

    /// Empty when the page shows no words, or when the phone could not read them well. The server's model reads it first when `eye` is given and
    /// answers, as for a paper of a folder. The picture goes nowhere else.
    static func words(_ page: PDFPage, eye: (@Sendable (Data) async -> String?)? = nil) async throws -> String { try await wordsBy(page, eye: eye).text }

    /// The same, and who read it: nil for a page that shows no words.
    static func wordsBy(_ page: PDFPage, eye: (@Sendable (Data) async -> String?)? = nil) async throws -> (text: String, by: PaperReader?) {
        guard let l = await look(page) else { return ("", nil) }
        if let eye, let jpeg = l.jpeg, let said = await eye(jpeg), !said.isEmpty { return (said, .server) }
        let got = try await read(l)
        return (got.text, got.poor ? .poor : .phone)
    }

    /// The page drawn and turned upright, which is judged on a small copy. Nil for a page with nothing on it.
    static func look(_ page: PDFPage) async -> Look? {
        guard let drawn = draw(page, fine) else { return nil }
        let (turn, quality) = await PageTurn.of(drawn)
        return Look(picture: PageTurn.rotated(drawn, turn) ?? drawn, quality: quality, turn: turn)
    }

    /// The words of a page. A page that lies on its side is turned upright first, and one that is read poorly gives no words at all.
    static func read(_ page: PDFPage) async throws -> Read {
        guard let l = await look(page) else { return Read() }
        return try await read(l)
    }
    static func read(_ l: Look) async throws -> Read {
        guard !l.quality.poor else { return Read(poor: true, turn: l.turn) }
        // A page that Vision does not answer for counts as read poorly, so the server is the one to read it.
        guard let t = try await text(l.picture) else { return Read(poor: true, turn: l.turn) }
        return Read(text: t, turn: l.turn)
    }

    /// Nil when Vision gives no answer within `PageTurn.patience`.
    private static func text(_ picture: CGImage) async throws -> String? {
        var ask = RecognizeDocumentsRequest()
        ask.textRecognitionOptions.automaticallyDetectLanguage = true
        // Vision can stall for ever on a machine without a graphics unit, and a call into it cannot be stopped.
        let request = ask
        let seen = await first(within: PageTurn.patience) { () -> Result<[DocumentObservation], Error> in
            do { return .success(try await request.perform(on: picture)) } catch { return .failure(error) }
        }
        guard let seen else { return nil }
        guard let d = try seen.get().first?.document else { return "" }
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

    static func draw(_ page: PDFPage, _ pixels: CGFloat) -> CGImage? {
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
