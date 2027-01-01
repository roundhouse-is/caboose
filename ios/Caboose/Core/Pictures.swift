import ImageIO
import UIKit
import UniformTypeIdentifiers

nonisolated enum Pictures {
    private static let pngHeader: [UInt8] = [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A]
    private static let jpegHeader: [UInt8] = [0xFF, 0xD8, 0xFF]
    private static let pdfHeader: [UInt8] = [0x25, 0x50, 0x44, 0x46, 0x2D]
    private static let gif87Header: [UInt8] = [0x47, 0x49, 0x46, 0x38, 0x37, 0x61]
    private static let gif89Header: [UInt8] = [0x47, 0x49, 0x46, 0x38, 0x39, 0x61]
    private static let tiffLEHeader: [UInt8] = [0x49, 0x49, 0x2A, 0x00]
    private static let tiffBEHeader: [UInt8] = [0x4D, 0x4D, 0x00, 0x2A]
    private static let imageExtensions: Set<String> = ["jpg", "jpeg", "png", "heic", "heif", "webp", "tif", "tiff", "gif", "bmp"]
    private static let heifBrands: Set<String> = ["heic", "heix", "hevc", "hevx", "heif", "mif1", "msf1"]

    static func isPdf(_ data: Data, fileExtension: String = "") -> Bool {
        data.prefix(5).elementsEqual(pdfHeader) || fileExtension.lowercased() == "pdf"
    }

    static func isImage(_ data: Data, fileExtension: String = "") -> Bool {
        if data.starts(with: jpegHeader) || data.starts(with: pngHeader)
            || data.starts(with: gif87Header) || data.starts(with: gif89Header)
            || data.starts(with: tiffLEHeader) || data.starts(with: tiffBEHeader) {
            return true
        }
        if data.count >= 12 {
            let b = [UInt8](data.prefix(12))
            if b[0] == 0x52, b[1] == 0x49, b[2] == 0x46, b[3] == 0x46,
               b[8] == 0x57, b[9] == 0x45, b[10] == 0x42, b[11] == 0x50 {
                return true
            }
            if b[4] == 0x66, b[5] == 0x74, b[6] == 0x79, b[7] == 0x70 {
                let brand = String(decoding: b[8..<12], as: UTF8.self).lowercased()
                if heifBrands.contains(brand) { return true }
            }
        }
        if data.count >= 14 {
            let b = [UInt8](data.prefix(10))
            if b[0] == 0x42, b[1] == 0x4D, b[6] == 0, b[7] == 0, b[8] == 0, b[9] == 0 {
                return true
            }
        }
        return imageExtensions.contains(fileExtension.lowercased())
    }

    static func imageExtension(for data: Data) -> String {
        data.starts(with: pngHeader) ? "png" : "jpg"
    }

    static func renamedFileName(_ name: String, for imageData: Data) -> String {
        let outExt = imageExtension(for: imageData)
        let curExt = (name as NSString).pathExtension.lowercased()
        if curExt == outExt || (outExt == "jpg" && curExt == "jpeg") { return name }
        let base = curExt.isEmpty ? name : (name as NSString).deletingPathExtension
        return base.isEmpty ? "image.\(outExt)" : "\(base).\(outExt)"
    }

    static func renamedExtension(of url: URL, for imageData: Data) -> URL {
        let name = url.lastPathComponent
        let next = renamedFileName(name, for: imageData)
        return next == name ? url : url.deletingLastPathComponent().appending(path: next)
    }

    /// A picture no larger than the screen needs, read away from the main thread.
    @concurrent static func load(_ url: URL, most: CGFloat) async -> UIImage? {
        (try? Data(contentsOf: url)).flatMap { small($0, most) }
    }
    static func small(_ data: Data, _ most: CGFloat) -> UIImage? {
        guard let s = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        let o: [CFString: Any] = [kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceThumbnailMaxPixelSize: most, kCGImageSourceCreateThumbnailWithTransform: true]
        return CGImageSourceCreateThumbnailAtIndex(s, 0, o as CFDictionary).map { UIImage(cgImage: $0) }
    }
    /// Re-encodes an image from upright pixels with zero EXIF, GPS, TIFF, IPTC, MakerApple, XMP, or auxiliary metadata.
    /// Preserves orientation by baking the EXIF transform into the pixel buffer.
    /// Honest limit: text, faces, or watermarks rendered inside the image pixels cannot be stripped automatically.
    static func stripMetadata(_ data: Data, maxEdge: CGFloat? = nil, quality: CGFloat = 0.85, forceJpeg: Bool = false) -> Data? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        let props = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any]
        let rawW = props?[kCGImagePropertyPixelWidth] as? Int ?? 0
        let rawH = props?[kCGImagePropertyPixelHeight] as? Int ?? 0
        let fullSide = max(rawW, rawH)
        let cg: CGImage
        if fullSide > 0 {
            let target = max(1, Int(ceil(maxEdge.map { min($0, CGFloat(fullSide)) } ?? CGFloat(fullSide))))
            let opts: [CFString: Any] = [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceThumbnailMaxPixelSize: target,
                kCGImageSourceCreateThumbnailWithTransform: true,
            ]
            guard let thumb = CGImageSourceCreateThumbnailAtIndex(source, 0, opts as CFDictionary) else { return nil }
            cg = thumb
        } else {
            guard let raw = CGImageSourceCreateImageAtIndex(source, 0, nil) else { return nil }
            cg = raw
        }
        let hasAlpha = ![CGImageAlphaInfo.none, .noneSkipFirst, .noneSkipLast].contains(cg.alphaInfo)
        let usePng = !forceJpeg && (data.starts(with: pngHeader) || hasAlpha)
        let encodedImage: CGImage
        if !usePng && hasAlpha {
            let w = cg.width, h = cg.height
            guard w > 0, h > 0, let ctx = CGContext(
                data: nil,
                width: w,
                height: h,
                bitsPerComponent: 8,
                bytesPerRow: 0,
                space: CGColorSpaceCreateDeviceRGB(),
                bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue
            ) else { return nil }
            ctx.setFillColor(red: 1, green: 1, blue: 1, alpha: 1)
            ctx.fill(CGRect(x: 0, y: 0, width: w, height: h))
            ctx.draw(cg, in: CGRect(x: 0, y: 0, width: w, height: h))
            guard let flat = ctx.makeImage() else { return nil }
            encodedImage = flat
        } else {
            encodedImage = cg
        }
        let typeId = (usePng ? UTType.png : UTType.jpeg).identifier as CFString
        let out = NSMutableData()
        guard let dest = CGImageDestinationCreateWithData(out, typeId, 1, nil) else { return nil }
        let destOpts: [CFString: Any] = usePng ? [:] : [kCGImageDestinationLossyCompressionQuality: quality]
        CGImageDestinationAddImage(dest, encodedImage, destOpts as CFDictionary)
        guard CGImageDestinationFinalize(dest) else { return nil }
        return out as Data
    }
    /// Writes a shareable copy of `source` into `folder`, stripping EXIF/GPS from images and Info/XMP from PDFs.
    /// Fails closed (returns nil) if reading fails or stripping a recognized image fails.
    /// Signed containers (such as `.pkpass`) and other file types are copied untouched.
    static func shareCopy(
        of source: URL,
        into folder: URL,
        as fileName: String? = nil,
        contentType: UTType? = nil,
        options: Data.WritingOptions = [.atomic, .completeFileProtection]
    ) -> URL? {
        guard let data = try? Data(contentsOf: source) else { return nil }
        let requestedExt = (fileName as NSString?)?.pathExtension.lowercased() ?? ""
        let ext = requestedExt.isEmpty ? source.pathExtension.lowercased() : requestedExt
        var outName = fileName ?? source.lastPathComponent
        let clean: Data
        let isPdfFile = contentType?.conforms(to: .pdf) == true || isPdf(data, fileExtension: ext)
        let isImageFile = !isPdfFile && (contentType?.conforms(to: .image) == true || isImage(data, fileExtension: ext))
        if isPdfFile {
            clean = PdfMetadata.strip(data, keepTitle: false)
        } else if isImageFile {
            guard let stripped = stripMetadata(data, maxEdge: nil, quality: 0.9) else { return nil }
            clean = stripped
            outName = renamedFileName(outName, for: stripped)
        } else {
            clean = data
        }
        do {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            let dest = folder.appending(path: outName)
            try clean.write(to: dest, options: options)
            return dest
        } catch {
            return nil
        }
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
    @concurrent static func photo(_ data: Data) async -> Data? { stripMetadata(data, maxEdge: 1536, quality: 0.85, forceJpeg: true) }
}

/// Scrubs PDF Info entries (optionally keeping `/Title`) and XMP `/Metadata` streams in place
/// using ASCII spaces so all xref byte offsets stay valid. Shared by the app and Share extension.
/// Honest limits: does not rewrite PDF 1.5+ compressed `/ObjStm` object streams, embedded file
/// attachments, visual annotations, or metadata rendered inside page pixels.
nonisolated enum PdfMetadata {
    static func strip(_ data: Data, keepTitle: Bool = false) -> Data {
        guard data.count >= 5, data.prefix(5).elementsEqual([0x25, 0x50, 0x44, 0x46, 0x2D]) else { return data }
        var bytes = [UInt8](data)
        scrubInPlace(&bytes, keepTitle: keepTitle)
        return Data(bytes)
    }

    private struct DictEntry { let key: String; let keyStart: Int; let valStart: Int; let valEnd: Int }
    private struct ObjRef { let objNum: Int; let end: Int }
    private struct InfoRef { let objNum: Int; let entryStart: Int; let entryEnd: Int }

    private static let space: UInt8 = 0x20
    private static func isWs(_ c: UInt8) -> Bool { c == 0x00 || c == 0x09 || c == 0x0A || c == 0x0C || c == 0x0D || c == 0x20 }
    private static func isDelim(_ c: UInt8) -> Bool {
        c == 0x28 || c == 0x29 || c == 0x3C || c == 0x3E ||
        c == 0x5B || c == 0x5D || c == 0x7B || c == 0x7D || c == 0x2F || c == 0x25
    }
    private static func isSep(_ c: UInt8) -> Bool { isWs(c) || isDelim(c) }
    private static func isDigit(_ c: UInt8) -> Bool { c >= 0x30 && c <= 0x39 }
    private static func ascii(_ b: [UInt8], _ start: Int, _ end: Int) -> String {
        guard end > start else { return "" }
        return String(decoding: b[start..<end], as: UTF8.self)
    }
    private static func matchesAt(_ b: [UInt8], _ pos: Int, _ s: [UInt8]) -> Bool {
        guard pos >= 0, pos + s.count <= b.count else { return false }
        for i in 0..<s.count where b[pos + i] != s[i] { return false }
        return true
    }
    private static let kwDictOpen: [UInt8] = [0x3C, 0x3C]
    private static let kwObj: [UInt8] = Array("obj".utf8)
    private static let kwStream: [UInt8] = Array("stream".utf8)
    private static let kwEndstream: [UInt8] = Array("endstream".utf8)
    private static let kwEndobj: [UInt8] = Array("endobj".utf8)
    private static let kwTrailer: [UInt8] = Array("trailer".utf8)

    private static func skipWsAndComments(_ b: [UInt8], _ from: Int) -> Int {
        var i = from
        while i < b.count {
            let c = b[i]
            if isWs(c) {
                i += 1
            } else if c == 0x25 {
                i += 1
                while i < b.count {
                    let e = b[i]; i += 1
                    if e == 0x0A || e == 0x0D { break }
                }
            } else {
                return i
            }
        }
        return i
    }

    private static func parseUint(_ b: [UInt8], _ from: Int) -> (Int, Int)? {
        var i = from
        guard i < b.count, isDigit(b[i]) else { return nil }
        var v = 0
        while i < b.count, isDigit(b[i]) {
            let d = Int(b[i] - 0x30)
            guard v <= (Int.max - d) / 10 else { return nil }
            v = v * 10 + d
            i += 1
        }
        return (v, i)
    }

    private static func skipLiteralString(_ b: [UInt8], _ start: Int) -> Int {
        var i = start + 1
        var depth = 1
        while i < b.count {
            let c = b[i]
            if c == 0x5C {
                i += (i + 1 < b.count) ? 2 : 1
            } else if c == 0x28 {
                depth += 1; i += 1
            } else if c == 0x29 {
                depth -= 1; i += 1
                if depth == 0 { return i }
            } else {
                i += 1
            }
        }
        return -1
    }

    private static func skipHexString(_ b: [UInt8], _ start: Int) -> Int {
        var i = start + 1
        while i < b.count {
            if b[i] == 0x3E { return i + 1 }
            i += 1
        }
        return -1
    }

    private static func skipName(_ b: [UInt8], _ start: Int) -> Int {
        var i = start + 1
        while i < b.count, !isSep(b[i]) { i += 1 }
        return i
    }

    private static func findDictEnd(_ b: [UInt8], _ start: Int) -> Int {
        guard matchesAt(b, start, kwDictOpen) else { return -1 }
        var i = start + 2
        var depth = 1
        while i < b.count {
            let c = b[i]
            if c == 0x25 {
                i += 1
                while i < b.count {
                    let e = b[i]; i += 1
                    if e == 0x0A || e == 0x0D { break }
                }
            } else if c == 0x28 {
                let next = skipLiteralString(b, i)
                guard next >= 0 else { return -1 }
                i = next
            } else if c == 0x3C && i + 1 < b.count && b[i + 1] == 0x3C {
                depth += 1; i += 2
            } else if c == 0x3E && i + 1 < b.count && b[i + 1] == 0x3E {
                depth -= 1; i += 2
                if depth == 0 { return i }
            } else if c == 0x3C {
                let next = skipHexString(b, i)
                guard next >= 0 else { return -1 }
                i = next
            } else {
                i += 1
            }
        }
        return -1
    }

    private static func skipArray(_ b: [UInt8], _ start: Int) -> Int {
        var i = start + 1
        var depth = 1
        while i < b.count {
            let c = b[i]
            if c == 0x25 {
                i += 1
                while i < b.count {
                    let e = b[i]; i += 1
                    if e == 0x0A || e == 0x0D { break }
                }
            } else if c == 0x28 {
                let next = skipLiteralString(b, i)
                guard next >= 0 else { return -1 }
                i = next
            } else if c == 0x3C && i + 1 < b.count && b[i + 1] == 0x3C {
                let next = findDictEnd(b, i)
                guard next >= 0 else { return -1 }
                i = next
            } else if c == 0x3C {
                let next = skipHexString(b, i)
                guard next >= 0 else { return -1 }
                i = next
            } else if c == 0x5B {
                depth += 1; i += 1
            } else if c == 0x5D {
                depth -= 1; i += 1
                if depth == 0 { return i }
            } else {
                i += 1
            }
        }
        return -1
    }

    private static func readRef(_ b: [UInt8], _ start: Int) -> ObjRef? {
        guard let obj = parseUint(b, start) else { return nil }
        let ws1 = skipWsAndComments(b, obj.1)
        guard ws1 > obj.1, let gen = parseUint(b, ws1) else { return nil }
        let ws2 = skipWsAndComments(b, gen.1)
        guard ws2 > gen.1, ws2 < b.count, b[ws2] == 0x52 else { return nil }
        let end = ws2 + 1
        if end < b.count && !isSep(b[end]) { return nil }
        return ObjRef(objNum: obj.0, end: end)
    }

    private static func readValueEnd(_ b: [UInt8], _ start: Int) -> Int {
        guard start < b.count else { return -1 }
        let c = b[start]
        if matchesAt(b, start, kwDictOpen) { return findDictEnd(b, start) }
        if c == 0x3C { return skipHexString(b, start) }
        if c == 0x28 { return skipLiteralString(b, start) }
        if c == 0x5B { return skipArray(b, start) }
        if c == 0x2F { return skipName(b, start) }
        if isDigit(c), let ref = readRef(b, start) { return ref.end }
        var i = start
        while i < b.count, !isSep(b[i]) { i += 1 }
        return i
    }

    private static func parseDictEntries(_ b: [UInt8], _ dictStart: Int, _ dictEnd: Int) -> [DictEntry] {
        let limit = dictEnd - 2
        var out: [DictEntry] = []
        var i = skipWsAndComments(b, dictStart + 2)
        while i < limit {
            guard b[i] == 0x2F else { break }
            let keyEnd = skipName(b, i)
            let key = ascii(b, i, keyEnd)
            let valStart = skipWsAndComments(b, keyEnd)
            let valEnd = readValueEnd(b, valStart)
            guard valEnd > valStart, valEnd <= limit else { break }
            out.append(DictEntry(key: key, keyStart: i, valStart: valStart, valEnd: valEnd))
            i = skipWsAndComments(b, valEnd)
        }
        return out
    }

    private static func matchObjHeader(_ b: [UInt8], _ start: Int) -> (Int, Int)? {
        guard let obj = parseUint(b, start) else { return nil }
        let ws1 = skipWsAndComments(b, obj.1)
        guard ws1 > obj.1, let gen = parseUint(b, ws1) else { return nil }
        let ws2 = skipWsAndComments(b, gen.1)
        guard ws2 > gen.1, matchesAt(b, ws2, kwObj) else { return nil }
        let end = ws2 + 3
        if end < b.count && !isSep(b[end]) { return nil }
        return (obj.0, end)
    }

    private static func findStreamBounds(_ b: [UInt8], _ afterDict: Int, _ directLength: Int?) -> (Int, Int, Int)? {
        guard matchesAt(b, afterDict, kwStream) else { return nil }
        let e = afterDict + kwStream.count
        let streamStart: Int
        if e + 1 < b.count && b[e] == 0x0D && b[e + 1] == 0x0A {
            streamStart = e + 2
        } else if e < b.count && (b[e] == 0x0A || b[e] == 0x0D) {
            streamStart = e + 1
        } else {
            return nil
        }
        if let len = directLength, len >= 0, streamStart <= b.count - len {
            var k = streamStart + len
            while k < b.count && (b[k] == 0x20 || b[k] == 0x09 || b[k] == 0x0D || b[k] == 0x0A) { k += 1 }
            if matchesAt(b, k, kwEndstream) && (k + kwEndstream.count >= b.count || isSep(b[k + kwEndstream.count])) {
                return (streamStart, streamStart + len, k + kwEndstream.count)
            }
        }
        var i = streamStart
        while i + kwEndstream.count <= b.count {
            if matchesAt(b, i, kwEndstream) && (i + kwEndstream.count >= b.count || isSep(b[i + kwEndstream.count])) {
                let atStart = i == streamStart || b[i - 1] == 0x0A || b[i - 1] == 0x0D
                let followedByEndObj: Bool
                if atStart {
                    followedByEndObj = false
                } else {
                    let after = skipWsAndComments(b, i + kwEndstream.count)
                    followedByEndObj = matchesAt(b, after, kwEndobj) && (after + kwEndobj.count >= b.count || isSep(b[after + kwEndobj.count]))
                }
                if atStart || followedByEndObj {
                    var streamEnd = i
                    if streamEnd > streamStart && b[streamEnd - 1] == 0x0A { streamEnd -= 1 }
                    if streamEnd > streamStart && b[streamEnd - 1] == 0x0D { streamEnd -= 1 }
                    return (streamStart, streamEnd, i + kwEndstream.count)
                }
            }
            i += 1
        }
        return nil
    }

    private static func blank(_ b: inout [UInt8], _ start: Int, _ end: Int) {
        let from = max(0, min(start, b.count))
        let to = max(from, min(end, b.count))
        guard to > from else { return }
        for i in from..<to { b[i] = space }
    }

    private static func collectDictMetadata(
        _ b: [UInt8],
        _ dictStart: Int,
        _ dictEnd: Int,
        metadataObjNums: inout Set<Int>,
        blankRanges: inout [(Int, Int)],
        infoRefs: inout [InfoRef]?,
        inlineInfoDicts: inout [(Int, Int)]?
    ) {
        for entry in parseDictEntries(b, dictStart, dictEnd) {
            if entry.key == "/Metadata" {
                if let ref = readRef(b, entry.valStart), ref.end == entry.valEnd {
                    metadataObjNums.insert(ref.objNum)
                    blankRanges.append((entry.keyStart, entry.valEnd))
                } else if matchesAt(b, entry.valStart, kwDictOpen) {
                    blankRanges.append((entry.keyStart, entry.valEnd))
                }
            } else if entry.key == "/Info", infoRefs != nil, inlineInfoDicts != nil {
                if let ref = readRef(b, entry.valStart), ref.end == entry.valEnd {
                    infoRefs?.append(InfoRef(objNum: ref.objNum, entryStart: entry.keyStart, entryEnd: entry.valEnd))
                } else if matchesAt(b, entry.valStart, kwDictOpen) {
                    inlineInfoDicts?.append((entry.valStart, entry.valEnd))
                }
            } else if matchesAt(b, entry.valStart, kwDictOpen) {
                var noInfo: [InfoRef]? = nil
                var noInline: [(Int, Int)]? = nil
                collectDictMetadata(b, entry.valStart, entry.valEnd, metadataObjNums: &metadataObjNums, blankRanges: &blankRanges, infoRefs: &noInfo, inlineInfoDicts: &noInline)
            }
        }
    }

    private static func scrubInPlace(_ b: inout [UInt8], keepTitle: Bool) {
        var dictRangesByObj: [Int: [(Int, Int)]] = [:]
        var stringRangesByObj: [Int: [(Int, Int)]] = [:]
        var streamsByObj: [Int: [(Int, Int)]] = [:]
        var metadataObjNums: Set<Int> = []
        var blankRanges: [(Int, Int)] = []
        var infoRefs: [InfoRef]? = []
        var inlineInfoDicts: [(Int, Int)]? = []

        var pos = 0
        while pos < b.count {
            let c = b[pos]
            if c == 0x25 {
                pos += 1
                while pos < b.count {
                    let e = b[pos]; pos += 1
                    if e == 0x0A || e == 0x0D { break }
                }
                continue
            }
            if isDigit(c) && (pos == 0 || isSep(b[pos - 1])) {
                if let header = matchObjHeader(b, pos) {
                    let (objNum, afterObj) = header
                    let body = skipWsAndComments(b, afterObj)
                    if matchesAt(b, body, kwDictOpen) {
                        let dictEnd = findDictEnd(b, body)
                        if dictEnd > body {
                            dictRangesByObj[objNum, default: []].append((body, dictEnd))
                            let entries = parseDictEntries(b, body, dictEnd)
                            let isMetadata = entries.contains { $0.key == "/Type" && ascii(b, $0.valStart, $0.valEnd) == "/Metadata" }
                            let isXRef = entries.contains { $0.key == "/Type" && ascii(b, $0.valStart, $0.valEnd) == "/XRef" }
                            if isMetadata { metadataObjNums.insert(objNum) }
                            if isXRef {
                                collectDictMetadata(b, body, dictEnd, metadataObjNums: &metadataObjNums, blankRanges: &blankRanges, infoRefs: &infoRefs, inlineInfoDicts: &inlineInfoDicts)
                            } else {
                                var noInfo: [InfoRef]? = nil
                                var noInline: [(Int, Int)]? = nil
                                collectDictMetadata(b, body, dictEnd, metadataObjNums: &metadataObjNums, blankRanges: &blankRanges, infoRefs: &noInfo, inlineInfoDicts: &noInline)
                            }
                            let directLength = entries.first { $0.key == "/Length" }.flatMap { e -> Int? in
                                guard let parsed = parseUint(b, e.valStart), parsed.1 == e.valEnd else { return nil }
                                return parsed.0
                            }
                            let afterDict = skipWsAndComments(b, dictEnd)
                            if let stream = findStreamBounds(b, afterDict, directLength) {
                                streamsByObj[objNum, default: []].append((stream.0, stream.1))
                                pos = stream.2
                            } else {
                                pos = dictEnd
                            }
                            continue
                        }
                    } else if body < b.count && b[body] == 0x28 {
                        let end = skipLiteralString(b, body)
                        if end > body + 1 {
                            stringRangesByObj[objNum, default: []].append((body + 1, end - 1))
                            pos = end
                            continue
                        }
                    } else if body < b.count && b[body] == 0x3C && !matchesAt(b, body, kwDictOpen) {
                        let end = skipHexString(b, body)
                        if end > body + 1 {
                            stringRangesByObj[objNum, default: []].append((body + 1, end - 1))
                            pos = end
                            continue
                        }
                    }
                    pos = afterObj
                    continue
                }
                while pos < b.count && isDigit(b[pos]) { pos += 1 }
                continue
            }
            if c == 0x74 && (pos == 0 || isSep(b[pos - 1])) && matchesAt(b, pos, kwTrailer) &&
                (pos + kwTrailer.count >= b.count || isSep(b[pos + kwTrailer.count]))
            {
                let dictStart = skipWsAndComments(b, pos + kwTrailer.count)
                if matchesAt(b, dictStart, kwDictOpen) {
                    let dictEnd = findDictEnd(b, dictStart)
                    if dictEnd > dictStart {
                        collectDictMetadata(b, dictStart, dictEnd, metadataObjNums: &metadataObjNums, blankRanges: &blankRanges, infoRefs: &infoRefs, inlineInfoDicts: &inlineInfoDicts)
                        pos = dictEnd
                        continue
                    }
                }
                pos += kwTrailer.count
                continue
            }
            pos += 1
        }

        var infoStringObjs: Set<Int> = []
        func scrubInfoDict(_ data: inout [UInt8], _ dictStart: Int, _ dictEnd: Int, _ stringObjs: inout Set<Int>) {
            for entry in parseDictEntries(data, dictStart, dictEnd) {
                if keepTitle && entry.key == "/Title" { continue }
                if let ref = readRef(data, entry.valStart), ref.end == entry.valEnd {
                    stringObjs.insert(ref.objNum)
                }
                blank(&data, entry.keyStart, entry.valEnd)
            }
        }

        for (start, end) in blankRanges { blank(&b, start, end) }
        for objNum in metadataObjNums {
            for (start, end) in streamsByObj[objNum] ?? [] { blank(&b, start, end) }
        }
        for (start, end) in inlineInfoDicts ?? [] { scrubInfoDict(&b, start, end, &infoStringObjs) }
        for ref in infoRefs ?? [] {
            if let dicts = dictRangesByObj[ref.objNum], !dicts.isEmpty {
                for (start, end) in dicts { scrubInfoDict(&b, start, end, &infoStringObjs) }
            } else if !keepTitle {
                blank(&b, ref.entryStart, ref.entryEnd)
            }
        }
        for objNum in infoStringObjs {
            for (start, end) in stringRangesByObj[objNum] ?? [] { blank(&b, start, end) }
        }
    }
}
