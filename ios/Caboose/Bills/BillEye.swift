import CoreImage
import PDFKit
import Vision

/// What was read on a paper: the words of each page, line by line, and its payment codes.
nonisolated struct Paper: Sendable {
    var pages: [[String]] = [], codes: [String] = []
    var lines: [String] { pages.flatMap(\.self) }
    var isEmpty: Bool { pages.isEmpty && codes.isEmpty }
    func bill(today: String) -> Bill { BillRead.read(pages, codes: codes, today: today) }
    static func + (a: Paper, b: Paper) -> Paper { Paper(pages: a.pages + b.pages, codes: a.codes + b.codes) }
}

/// Looks at the pages of a paper on the phone: the codes, the words of a photo, and the places where a person has to compare. Nothing leaves
/// the phone for it.
nonisolated enum BillEye {
    /// The long side of A4 at 300 dots per inch. At half of that a dense code is missed.
    static let fine: CGFloat = 3_508

    /// What the payment codes of a page hold. Codes of other kinds are left out.
    static func codes(_ page: PDFPage) async -> [String] {
        guard let picture = autoreleasepool(invoking: { PageEye.draw(page, fine) }) else { return [] }
        let whole = await codes(in: picture)
        if !whole.isEmpty { return whole }
        // A small code on a large page is found in a part of it. The parts overlap, so that none is cut in all of them.
        var found: [String] = []
        let w = picture.width * 3 / 5, h = picture.height * 3 / 5
        for y in [0, picture.height - h] {
            for x in [0, picture.width - w] {
                guard let part = picture.cropping(to: CGRect(x: x, y: y, width: w, height: h)) else { continue }
                for c in await codes(in: part) where !found.contains(c) { found.append(c) }
            }
        }
        return found
    }
    static func codes(in picture: CGImage) async -> [String] {
        // On a simulator Vision has no model for codes, and asking it can stall on its preflight, so the older reader is the only one there.
        #if targetEnvironment(simulator)
        let seen: [String] = []
        #else
        var ask = DetectBarcodesRequest()
        ask.symbologies = [.qr]
        let seen = ((try? await ask.perform(on: picture)) ?? []).compactMap(\.payloadString).filter { BillCode.read($0) != nil }
        #endif
        guard seen.isEmpty else { return seen }
        let older = CIDetector(ofType: CIDetectorTypeQRCode, context: nil, options: [CIDetectorAccuracy: CIDetectorAccuracyHigh])
        return (older?.features(in: CIImage(cgImage: picture)) ?? []).compactMap { ($0 as? CIQRCodeFeature)?.messageString }.filter { BillCode.read($0) != nil }
    }

    /// The words of a photo, row by row. An amount stands at the right edge, far from the word that says what it is, and a reader of paragraphs
    /// takes the two for columns. A photo is never quite straight, so the rows are found along the slope of its lines.
    static func rows(_ page: PDFPage) async throws -> [String] {
        guard let drawn = autoreleasepool(invoking: { PageEye.draw(page, fine) }) else { return [] }
        // A page that lies on its side is turned upright first.
        let picture = await PageTurn.rotated(drawn, PageTurn.of(drawn).turn) ?? drawn
        let size = CGSize(width: picture.width, height: picture.height)
        struct Piece { let x: CGFloat, y: CGFloat, high: CGFloat, words: String }
        var slopes: [(slope: CGFloat, wide: CGFloat)] = []
        let seen = try await lines(picture).compactMap { l -> (NormalizedPoint, CGFloat, String)? in
            guard let t = l.topCandidates(1).first?.string else { return nil }
            let a = l.topLeft.toImageCoordinates(size, origin: .upperLeft), b = l.topRight.toImageCoordinates(size, origin: .upperLeft), c = l.bottomLeft.toImageCoordinates(size, origin: .upperLeft)
            if b.x - a.x > 100 { slopes.append(((b.y - a.y) / (b.x - a.x), b.x - a.x)) }
            return (l.topLeft, hypot(c.x - a.x, c.y - a.y), t)
        }
        let all = slopes.reduce(0) { $0 + $1.wide }, slope = all > 0 ? slopes.reduce(0) { $0 + $1.slope * $1.wide } / all : 0
        let pieces = seen.map { p, high, t in let at = p.toImageCoordinates(size, origin: .upperLeft); return Piece(x: at.x, y: at.y - at.x * slope + high / 2, high: high, words: t) }.sorted { $0.y < $1.y }
        var out: [[Piece]] = []
        for p in pieces { if let last = out.last?.last, abs(last.y - p.y) < min(last.high, p.high) * 0.6 { out[out.count - 1].append(p) } else { out.append([p]) } }
        return out.map { $0.sorted { $0.x < $1.x }.map(\.words).joined(separator: " ") }
    }
    private static func lines(_ picture: CGImage) async throws -> [RecognizedTextObservation] {
        var ask = RecognizeTextRequest()
        ask.automaticallyDetectsLanguage = true
        // It would turn numbers into words that it knows.
        ask.usesLanguageCorrection = false
        return try await ask.perform(on: picture)
    }

    /// Photos or a shared PDF as the pages to read. Nil when it is neither.
    @concurrent static func pages(_ photos: [Data]) async -> Data? {
        var small: [Data] = []
        for p in photos { guard let d = Pictures.small(p, fine)?.jpegData(compressionQuality: 0.85) else { return nil }; small.append(d) }
        return await PhotoPages.pdf(small)
    }

    /// Several files as one paper. Nil when there is none.
    @concurrent static func joined(_ all: [Data?]) async -> Data? {
        let all = all.compactMap(\.self)
        guard all.count > 1 else { return all.first }
        let d = PDFDocument()
        for one in all.compactMap({ PDFDocument(data: $0) }) { for i in 0..<one.pageCount { if let p = one.page(at: i) { d.insert(p, at: d.pageCount) } } }
        return d.dataRepresentation()
    }
    /// Reads every page. `step` hears which of how many it is.
    @concurrent static func read(_ pdf: Data, step: @Sendable (Int, Int) async -> Void = { _, _ in }) async throws -> Paper {
        guard let d = PDFDocument(data: pdf) else { throw ToolFault(Zip.broken) }
        guard !d.isLocked else { throw ToolFault(FileReader.locked) }
        guard d.pageCount <= most else { throw ToolFault("This file has \(d.pageCount) pages. Share only the pages of the paper.") }
        var pages: [[String]] = [], found: [String] = []
        for i in 0..<d.pageCount {
            try Task.checkCancellation()
            await step(i + 1, d.pageCount)
            guard let page = d.page(at: i) else { continue }
            found += await codes(page)
            let t = autoreleasepool { page.string ?? "" }
            pages.append(FileText.readable(t) ? t.components(separatedBy: .newlines) : try await rows(page))
        }
        return Paper(pages: pages, codes: found)
    }
    static let most = 30
    /// Looking for a code takes a moment for each page, so a longer file in a chat is only read for its words.
    static let mostInChat = 12
    /// Only the codes, for a file that may be anything.
    @concurrent static func codes(of pdf: Data, most: Int = most) async -> [String] {
        guard let d = PDFDocument(data: pdf), !d.isLocked, d.pageCount <= most else { return [] }
        var all: [String] = []
        for i in 0..<d.pageCount where !Task.isCancelled { if let p = d.page(at: i) { all += await codes(p) } }
        return all
    }

    /// Cuts the place of each value out of its page, as wide as the page and a little higher than its line.
    @concurrent static func cuts(_ pdf: Data, _ values: [String: String]) async -> [String: Data] {
        guard let d = PDFDocument(data: pdf), !values.isEmpty else { return [:] }
        var out: [String: Data] = [:]
        for i in (0..<d.pageCount).reversed() where out.count < values.count {
            guard let page = d.page(at: i), let picture = autoreleasepool(invoking: { PageEye.draw(page, 2_000) }) else { continue }
            guard let lines = try? await lines(picture) else { return out }
            for (name, value) in values where out[name] == nil {
                guard let l = lines.first(where: { shows($0.topCandidates(1).first?.string ?? "", name, value) }) else { continue }
                let box = l.boundingBox.toImageCoordinates(CGSize(width: picture.width, height: picture.height), origin: .upperLeft), room = box.height * 0.6
                let place = box.insetBy(dx: -box.height * 2, dy: -room).intersection(CGRect(x: 0, y: 0, width: picture.width, height: picture.height))
                out[name] = picture.cropping(to: place).flatMap { UIImage(cgImage: $0).jpegData(compressionQuality: 0.8) }
            }
        }
        return out
    }
    /// An amount is printed with its own signs, and a whole one often without its cents.
    private static func shows(_ line: String, _ name: String, _ value: String) -> Bool {
        guard name == "amount", let c = BillCheck.cents(value) else { return BillCheck.bare(line).contains(BillCheck.bare(value)) }
        return BillCheck.amounts(line, spaces: true).contains(c) || c % 100 == 0 && BillRead.quoted("\(c / 100)", line) != nil
    }
}
