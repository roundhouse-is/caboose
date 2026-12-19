import CoreGraphics
import Vision

/// How well the phone read a picture, by Vision's own confidence for each line: `mean` of them, and `sure` the share of lines that it is sure
/// of. A word list says nothing here, whatever the language. The same rule as on Android, see `ReadQuality` there.
///
/// Measured on the pages drawn in `PaperTurnTests` (11 lines of a receipt): Vision reads the page upright and on its side alike, at mean 1.0
/// with all lines sure, in every turn, so its confidence cannot tell the turns apart, see `PageTurn.of`. Noise and a photo without words
/// give no lines at all, so mean 0 and none sure. The limits are those of Android, 0.7 and 0.6, for what lies between: a page that Vision
/// reads with doubt in more than a third of its lines is not one to make entries from.
nonisolated struct ReadQuality: Equatable, Sendable {
    var mean = 0.0, sure = 0.0
    static let meanMin = 0.7, sureMin = 0.6, lineSure = 0.7
    var poor: Bool { mean < Self.meanMin || sure < Self.sureMin }
    /// Higher is better.
    var score: Double { mean * sure }
}

/// Finds the turn that puts the words of a picture upright, and turns it.
nonisolated enum PageTurn {
    /// The turn is chosen on a copy with this long side.
    static let small: CGFloat = 1_400
    /// How long Vision has for one look at a picture.
    static let patience = Duration.seconds(20)

    /// What Vision makes of `picture` as it is, and how many quarter turns to the right its lines of words lie: 0 for upright text, 1 when
    /// the words run from the top to the bottom, 2 upside down, 3 from the bottom to the top. Vision gives each line's own direction, from
    /// its top left corner to its top right one, and the longest lines decide.
    static func look(_ picture: CGImage) async -> (quality: ReadQuality, lying: Int) {
        var ask = RecognizeTextRequest()
        ask.automaticallyDetectsLanguage = true
        // Vision can stall for ever on a machine without a graphics unit, and a call into it cannot be stopped. The page is then read as it is.
        let request = ask, seen = await first(within: patience) { try? await request.perform(on: picture) }
        guard let lines = seen ?? nil, !lines.isEmpty else { return (ReadQuality(), 0) }
        let c = lines.map { Double($0.confidence) }
        let size = CGSize(width: picture.width, height: picture.height)
        var votes = [Double](repeating: 0, count: 4)
        for l in lines {
            let a = l.topLeft.toImageCoordinates(size, origin: .upperLeft), b = l.topRight.toImageCoordinates(size, origin: .upperLeft)
            let angle = atan2(b.y - a.y, b.x - a.x)
            votes[((Int((angle / (.pi / 2)).rounded()) % 4) + 4) % 4] += hypot(b.x - a.x, b.y - a.y)
        }
        let lying = votes.indices.max { votes[$0] < votes[$1] } ?? 0
        return (ReadQuality(mean: c.reduce(0, +) / Double(c.count), sure: Double(c.filter { $0 >= ReadQuality.lineSure }.count) / Double(c.count)), lying)
    }

    /// What Vision makes of `picture` as it is.
    static func quality(_ picture: CGImage) async -> ReadQuality { await look(picture).quality }

    /// How many quarter turns to the right put the words upright (0 when they are, or when nothing can be said), and how well that reads.
    /// Only a small copy is read, and the turned one once more when it has to be turned.
    static func of(_ picture: CGImage) async -> (turn: Int, quality: ReadQuality) {
        let s = shrunk(picture), first = await look(s)
        let turn = (4 - first.lying) % 4
        guard turn != 0, let up = rotated(s, turn) else { return (0, first.quality) }
        return (turn, await quality(up))
    }

    static func shrunk(_ p: CGImage) -> CGImage {
        let long = CGFloat(max(p.width, p.height)); guard long > small else { return p }
        let k = small / long, w = max(Int(CGFloat(p.width) * k), 1), h = max(Int(CGFloat(p.height) * k), 1)
        guard let c = CGContext(data: nil, width: w, height: h, bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue) else { return p }
        c.interpolationQuality = .high
        c.draw(p, in: CGRect(x: 0, y: 0, width: w, height: h))
        return c.makeImage() ?? p
    }

    /// `picture` turned `quarters` to the right.
    static func rotated(_ picture: CGImage, _ quarters: Int) -> CGImage? {
        let q = ((quarters % 4) + 4) % 4; if q == 0 { return picture }
        let w = picture.width, h = picture.height, sideways = q != 2, nw = sideways ? h : w, nh = sideways ? w : h
        guard let c = CGContext(data: nil, width: nw, height: nh, bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue) else { return nil }
        c.setFillColor(gray: 1, alpha: 1); c.fill(CGRect(x: 0, y: 0, width: nw, height: nh))
        // The origin is at the bottom left, so a turn to the right is a negative angle.
        c.translateBy(x: CGFloat(nw) / 2, y: CGFloat(nh) / 2)
        c.rotate(by: -CGFloat(q) * .pi / 2)
        c.draw(picture, in: CGRect(x: -CGFloat(w) / 2, y: -CGFloat(h) / 2, width: CGFloat(w), height: CGFloat(h)))
        return c.makeImage()
    }
}
