import CoreGraphics
import CoreImage
import CoreImage.CIFilterBuiltins
import CoreML
import Foundation
import ImageIO
import PDFKit
import UIKit
import UniformTypeIdentifiers
import Vision

/// On-device barcode detection, lossless cropping and blurry-code redraw for travel tickets and boarding passes.
/// Uses Vision `VNDetectBarcodesRequest` revision 2 on the CPU compute device (`[.qr, .aztec, .pdf417]`),
/// running the same single production path on real devices and the iOS simulator.
nonisolated enum TravelCodeScanner {
    struct Box: Equatable, Sendable {
        let left: Int
        let top: Int
        let right: Int
        let bottom: Int
        var width: Int { right - left }
        var height: Int { bottom - top }
    }

    struct ScannedCode: Equatable, Sendable {
        let format: String
        let value: String
        let box: Box
        let blurry: Bool
        let raw: Data
    }

    /// Converts normalized Vision points (bottom-left origin) to clamped top-left pixel bounds with quiet-zone padding.
    static func boxFromVision(points: [(Double, Double)], width: Int, height: Int, format: String) -> Box? {
        guard !points.isEmpty, width > 0, height > 0 else { return nil }
        let xs = points.map { $0.0 * Double(width) }
        let ys = points.map { (1.0 - $0.1) * Double(height) }
        guard let minX = xs.min(), let maxX = xs.max(), let minY = ys.min(), let maxY = ys.max() else { return nil }
        return paddedBox(minX: minX, minY: minY, maxX: maxX, maxY: maxY, width: width, height: height, format: format)
    }

    private static func paddedBox(minX: Double, minY: Double, maxX: Double, maxY: Double, width: Int, height: Int, format: String) -> Box? {
        let bw = max(1.0, maxX - minX)
        let bh = max(1.0, maxY - minY)
        let padX: Double
        let padY: Double
        if format == TravelCodeFormat.pdf417 {
            padX = max(12.0, bw * 0.08)
            padY = max(12.0, bh * 0.16)
        } else {
            let pad = max(12.0, max(bw, bh) * 0.12)
            padX = pad
            padY = pad
        }
        let left = max(0, min(width, Int(floor(minX - padX))))
        let top = max(0, min(height, Int(floor(minY - padY))))
        let right = max(0, min(width, Int(ceil(maxX + padX))))
        let bottom = max(0, min(height, Int(ceil(maxY + padY))))
        guard right > left, bottom > top else { return nil }
        return Box(left: left, top: top, right: right, bottom: bottom)
    }

    static func crop(image: CGImage, box: Box) -> CGImage? {
        let rect = CGRect(x: box.left, y: box.top, width: box.width, height: box.height)
            .intersection(CGRect(x: 0, y: 0, width: image.width, height: image.height))
        guard rect.width >= 1, rect.height >= 1 else { return nil }
        return image.cropping(to: rect)
    }

    static func greyscale(_ image: CGImage) -> [UInt8]? {
        let w = image.width
        let h = image.height
        guard w > 0, h > 0 else { return nil }
        var buf = [UInt8](repeating: 255, count: w * h)
        let ok = buf.withUnsafeMutableBytes { raw -> Bool in
            guard let ptr = raw.baseAddress,
                  let ctx = CGContext(
                      data: ptr,
                      width: w,
                      height: h,
                      bitsPerComponent: 8,
                      bytesPerRow: w,
                      space: CGColorSpaceCreateDeviceGray(),
                      bitmapInfo: CGImageAlphaInfo.none.rawValue
                  ) else { return false }
            ctx.setFillColor(gray: 1, alpha: 1)
            ctx.fill(CGRect(x: 0, y: 0, width: w, height: h))
            ctx.draw(image, in: CGRect(x: 0, y: 0, width: w, height: h))
            return true
        }
        return ok ? buf : nil
    }

    /// Scans `image` for QR, Aztec and PDF417 travel codes, returning deduplicated hits with crop bounds and sharpness. With `all` for the bar codes
    /// of parcels too: a ticket is not searched for them, since a line of a picture is easily taken for a bar code.
    static func scan(image: CGImage, all: Bool = false) -> [ScannedCode] {
        let whole = detectVision(in: image, offsetX: 0, offsetY: 0, fullWidth: image.width, fullHeight: image.height, all: all)
        if !whole.isEmpty { return dedupe(whole) }
        var hits: [ScannedCode] = []
        let cw = max(1, image.width * 3 / 5)
        let ch = max(1, image.height * 3 / 5)
        for oy in [0, max(0, image.height - ch)] {
            for ox in [0, max(0, image.width - cw)] {
                guard let part = image.cropping(to: CGRect(x: ox, y: oy, width: cw, height: ch)) else { continue }
                hits.append(contentsOf: detectVision(in: part, offsetX: ox, offsetY: oy, fullWidth: image.width, fullHeight: image.height, all: all))
            }
        }
        return dedupe(hits)
    }

    static func dedupe(_ hits: [ScannedCode]) -> [ScannedCode] {
        var out: [ScannedCode] = []
        for h in hits {
            let sameValue = !h.value.isEmpty && out.contains { $0.format == h.format && $0.value == h.value }
            let sameRaw = !h.raw.isEmpty && out.contains { $0.format == h.format && $0.raw == h.raw }
            if sameValue || sameRaw {
                continue
            }
            if out.contains(where: { overlaps($0.box, h.box) }) { continue }
            out.append(h)
        }
        return out
    }

    private static func overlaps(_ a: Box, _ b: Box) -> Bool {
        let ix0 = max(a.left, b.left), iy0 = max(a.top, b.top)
        let ix1 = min(a.right, b.right), iy1 = min(a.bottom, b.bottom)
        if ix1 <= ix0 || iy1 <= iy0 { return false }
        let inter = Double((ix1 - ix0) * (iy1 - iy0))
        let minArea = Double(min(a.width * a.height, b.width * b.height))
        return minArea > 0 && inter / minArea > 0.5
    }

    private static func detectVision(in image: CGImage, offsetX: Int, offsetY: Int, fullWidth: Int, fullHeight: Int, all: Bool) -> [ScannedCode] {
        let request = VNDetectBarcodesRequest()
        // Revision 2 with an explicit CPU compute device runs identically on device and simulator;
        // revisions 3 and 4 fail with Code=9 on simulator GPU and return empty on simulator CPU.
        if VNDetectBarcodesRequest.supportedRevisions.contains(2) {
            request.revision = 2
        }
        if let devices = try? request.supportedComputeStageDevices,
           let main = devices[.main],
           let cpu = main.first(where: { if case .cpu = $0 { return true }; return false }) {
            request.setComputeDevice(cpu, for: .main)
        }
        request.symbologies = [.qr, .aztec, .pdf417] + (all ? [.code128, .dataMatrix, .itf14, .i2of5, .code39] : [])
        let handler = VNImageRequestHandler(cgImage: image, options: [:])
        guard (try? handler.perform([request])) != nil else { return [] }
        let w = Double(image.width)
        let h = Double(image.height)
        return (request.results ?? []).compactMap { obs -> ScannedCode? in
            let format: String
            switch obs.symbology {
            case .qr: format = TravelCodeFormat.qr
            case .aztec: format = TravelCodeFormat.aztec
            case .pdf417: format = TravelCodeFormat.pdf417
            case .code128: format = TravelCodeFormat.code128
            case .dataMatrix: format = "DATA_MATRIX"
            case .itf14, .i2of5: format = "ITF"
            case .code39: format = "CODE_39"
            default: return nil
            }
            let xs = [obs.topLeft, obs.topRight, obs.bottomRight, obs.bottomLeft].map { Double(offsetX) + Double($0.x) * w }
            let ys = [obs.topLeft, obs.topRight, obs.bottomRight, obs.bottomLeft].map { Double(offsetY) + (1.0 - Double($0.y)) * h }
            guard let minX = xs.min(), let maxX = xs.max(), let minY = ys.min(), let maxY = ys.max(),
                  let box = paddedBox(minX: minX, minY: minY, maxX: maxX, maxY: maxY, width: fullWidth, height: fullHeight, format: format) else { return nil }
            let localBox = Box(left: max(0, box.left - offsetX), top: max(0, box.top - offsetY), right: min(image.width, box.right - offsetX), bottom: min(image.height, box.bottom - offsetY))
            let cropped = crop(image: image, box: localBox)
            let blurry = cropped.flatMap(greyscale).map { TravelCodeSharpness.isBlurry(grey: $0, width: cropped!.width, height: cropped!.height, format: format) } ?? true
            return ScannedCode(format: format, value: obs.payloadStringValue ?? "", box: box, blurry: blurry, raw: rawPayload(obs))
        }
    }

    /// The barcode's raw payload bytes from Vision's descriptor, never its decoded text.
    private static func rawPayload(_ obs: VNBarcodeObservation) -> Data {
        switch obs.barcodeDescriptor {
        case let d as CIQRCodeDescriptor:
            return qrPayload(d)
        case let d as CIAztecCodeDescriptor:
            return aztecPayload(d)
        default:
            return Data()
        }
    }

    private struct BitReader {
        let bytes: [UInt8]
        let count: Int
        var pos = 0
        init(_ data: Data, bits: Int? = nil) {
            bytes = [UInt8](data)
            count = min(bits ?? (bytes.count * 8), bytes.count * 8)
        }
        mutating func read(_ n: Int) -> Int? {
            guard n >= 0, pos + n <= count else { return nil }
            var v = 0
            for _ in 0..<n {
                let b = (bytes[pos / 8] >> (7 - pos % 8)) & 1
                v = (v << 1) | Int(b)
                pos += 1
            }
            return v
        }
    }

    private static func qrPayload(_ d: CIQRCodeDescriptor) -> Data {
        qrPayload(d.errorCorrectedPayload, version: Int(d.symbolVersion))
    }

    static func qrPayload(_ raw: Data, version: Int) -> Data {
        guard !raw.isEmpty else { return Data() }
        var bits = BitReader(raw)
        let countBits: [Int] = version <= 9 ? [10, 9, 8, 8] : (version <= 26 ? [12, 11, 16, 10] : [14, 13, 16, 12])
        let alnum = Array("0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:".utf8)
        var out: [UInt8] = []
        while let mode = bits.read(4) {
            switch mode {
            case 0:
                return Data(out)
            case 1:
                guard var count = bits.read(countBits[0]) else { return Data() }
                while count >= 3 {
                    guard let v = bits.read(10), v < 1000 else { return Data() }
                    out.append(UInt8(48 + v / 100))
                    out.append(UInt8(48 + (v / 10) % 10))
                    out.append(UInt8(48 + v % 10))
                    count -= 3
                }
                if count == 2 {
                    guard let v = bits.read(7), v < 100 else { return Data() }
                    out.append(UInt8(48 + v / 10))
                    out.append(UInt8(48 + v % 10))
                } else if count == 1 {
                    guard let v = bits.read(4), v < 10 else { return Data() }
                    out.append(UInt8(48 + v))
                }
            case 2:
                guard var count = bits.read(countBits[1]) else { return Data() }
                while count > 1 {
                    guard let v = bits.read(11), v < 45 * 45 else { return Data() }
                    out.append(alnum[v / 45])
                    out.append(alnum[v % 45])
                    count -= 2
                }
                if count == 1 {
                    guard let v = bits.read(6), v < 45 else { return Data() }
                    out.append(alnum[v])
                }
            case 3, 5, 7, 8, 9:
                return Data()
            case 4:
                guard let count = bits.read(countBits[2]), bits.pos + 8 * count <= bits.count else { return Data() }
                for _ in 0..<count {
                    guard let b = bits.read(8) else { return Data() }
                    out.append(UInt8(b))
                }
            default:
                return Data()
            }
        }
        return Data(out)
    }

    private static let azUpper: [String] = [
        "CTRL_PS", " ", "A", "B", "C", "D", "E", "F", "G", "H", "I", "J", "K", "L", "M", "N", "O", "P",
        "Q", "R", "S", "T", "U", "V", "W", "X", "Y", "Z", "CTRL_LL", "CTRL_ML", "CTRL_DL", "CTRL_BS",
    ]
    private static let azLower: [String] = [
        "CTRL_PS", " ", "a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k", "l", "m", "n", "o", "p",
        "q", "r", "s", "t", "u", "v", "w", "x", "y", "z", "CTRL_US", "CTRL_ML", "CTRL_DL", "CTRL_BS",
    ]
    private static let azMixed: [String] = [
        "CTRL_PS", " ", "\u{01}", "\u{02}", "\u{03}", "\u{04}", "\u{05}", "\u{06}", "\u{07}", "\u{08}", "\u{09}", "\n",
        "\u{0B}", "\u{0C}", "\r", "\u{1B}", "\u{1C}", "\u{1D}", "\u{1E}", "\u{1F}", "@", "\\", "^", "_",
        "`", "|", "~", "\u{7F}", "CTRL_LL", "CTRL_UL", "CTRL_PL", "CTRL_BS",
    ]
    private static let azPunct: [String] = [
        "FLG(n)", "\r", "\r\n", ". ", ", ", ": ", "!", "\"", "#", "$", "%", "&", "'", "(", ")",
        "*", "+", ",", "-", ".", "/", ":", ";", "<", "=", ">", "?", "[", "]", "{", "}", "CTRL_UL",
    ]
    private static let azDigit: [String] = [
        "CTRL_PS", " ", "0", "1", "2", "3", "4", "5", "6", "7", "8", "9", ",", ".", "CTRL_UL", "CTRL_US",
    ]

    private static func aztecPayload(_ d: CIAztecCodeDescriptor) -> Data {
        let bytes = [UInt8](d.errorCorrectedPayload)
        let words = d.dataCodewordCount
        let layers = d.layerCount
        let wordSize = layers <= 2 ? 6 : (layers <= 8 ? 8 : (layers <= 22 ? 10 : 12))
        let mask = (1 << wordSize) - 1
        var pos = 0
        func bit(_ i: Int) -> Bool { ((bytes[i / 8] >> (7 - i % 8)) & 1) != 0 }
        var bits: [Bool] = []
        for _ in 0..<words {
            guard pos + wordSize <= bytes.count * 8 else { return Data() }
            var word = 0
            for _ in 0..<wordSize {
                word = (word << 1) | (bit(pos) ? 1 : 0)
                pos += 1
            }
            if word == 1 {
                bits.append(contentsOf: repeatElement(false, count: wordSize - 1))
            } else if word == mask - 1 {
                bits.append(contentsOf: repeatElement(true, count: wordSize - 1))
            } else {
                for i in stride(from: wordSize - 1, through: 0, by: -1) {
                    bits.append((word & (1 << i)) != 0)
                }
            }
        }
        let end = bits.count
        return aztecPayload(bits: bits, end: end)
    }

    static func aztecPayload(bits: [Bool], end: Int) -> Data {
        func readCode(_ start: Int, _ length: Int) -> Int {
            var res = 0
            for i in start..<(start + length) {
                res = (res << 1) | (bits[i] ? 1 : 0)
            }
            return res
        }
        if end >= 10, readCode(0, 5) == 29, readCode(5, 5) == 29 { return Data() }
        var out = Data()
        var latch: Character = "U"
        var shift: Character = "U"
        var index = 0
        while index < end {
            if shift == "B" {
                guard end - index >= 5 else { break }
                var length = readCode(index, 5); index += 5
                if length == 0 {
                    guard end - index >= 11 else { break }
                    length = readCode(index, 11) + 31; index += 11
                }
                var short = false
                for _ in 0..<length {
                    if end - index < 8 { index = end; short = true; break }
                    out.append(UInt8(readCode(index, 8))); index += 8
                }
                if short { break }
                shift = latch
            } else {
                let size = shift == "D" ? 4 : 5
                guard end - index >= size else { break }
                let code = readCode(index, size); index += size
                let table: [String] = shift == "U" ? azUpper : (shift == "L" ? azLower : (shift == "M" ? azMixed : (shift == "P" ? azPunct : azDigit)))
                guard code < table.count else { return Data() }
                let str = table[code]
                if str == "FLG(n)" { return Data() }
                if str.hasPrefix("CTRL_") {
                    let chars = Array(str)
                    latch = shift
                    shift = chars[5]
                    if chars[6] == "L" { latch = shift }
                } else {
                    out.append(contentsOf: str.utf8)
                    shift = latch
                }
            }
        }
        return out
    }

    /// Generates a sharp black-on-white barcode image from raw bytes when the original crop is blurry.
    static func redraw(raw: Data, format: String) -> UIImage? {
        guard !raw.isEmpty else { return nil }
        let image: CIImage?
        switch format {
        case TravelCodeFormat.qr:
            let f = CIFilter.qrCodeGenerator()
            f.message = raw
            f.correctionLevel = "M"
            image = f.outputImage
        case TravelCodeFormat.aztec:
            let f = CIFilter.aztecCodeGenerator()
            f.message = raw
            image = f.outputImage
        default:
            image = nil
        }
        guard let image, let cg = CIContext().createCGImage(image, from: image.extent) else { return nil }
        guard let check = preparedForScan(cg) else { return nil }
        let hits = scan(image: check)
        guard hits.count == 1, hits[0].format == format, hits[0].raw == raw else { return nil }
        return UIImage(cgImage: check)
    }

    private static func preparedForScan(_ image: CGImage) -> CGImage? {
        let w0 = image.width
        let h0 = image.height
        guard w0 > 0, h0 > 0 else { return nil }
        let scale = max(1.0, 600.0 / Double(max(w0, h0)))
        let w = max(1, Int((Double(w0) * scale).rounded()))
        let h = max(1, Int((Double(h0) * scale).rounded()))
        let margin = max(24, max(w, h) / 12)
        let cw = w + 2 * margin
        let ch = h + 2 * margin
        guard let ctx = CGContext(
            data: nil, width: cw, height: ch, bitsPerComponent: 8, bytesPerRow: 0,
            space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue
        ) else { return nil }
        ctx.setFillColor(CGColor(gray: 1, alpha: 1))
        ctx.fill(CGRect(x: 0, y: 0, width: cw, height: ch))
        ctx.interpolationQuality = .none
        ctx.draw(image, in: CGRect(x: margin, y: margin, width: w, height: h))
        return ctx.makeImage()
    }
}

/// Manages cached lossless barcode crops and manifests in `Caches/boarding-codes/`.
nonisolated enum TravelCodeStore {
    private static let maxPages = 8
    private static let pdfLongEdge: CGFloat = 2400
    private static let manifestSuffix = ".json"

    static var cacheDir: URL { URL.cachesDirectory.appending(path: "boarding-codes") }

    private static func safeKey(_ fileName: String) -> String {
        fileName.replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: ":", with: "_")
    }

    private static func manifestURL(_ fileName: String) -> URL {
        cacheDir.appending(path: "\(safeKey(fileName))\(manifestSuffix)")
    }

    private static func cropURL(_ fileName: String, page: Int, index: Int) -> URL {
        cacheDir.appending(path: "\(safeKey(fileName))_p\(page)_\(index).png")
    }

    private static func writePng(_ image: CGImage, to url: URL) -> Bool {
        let data = NSMutableData()
        guard let dest = CGImageDestinationCreateWithData(data, UTType.png.identifier as CFString, 1, nil) else { return false }
        CGImageDestinationAddImage(dest, image, nil)
        guard CGImageDestinationFinalize(dest) else { return false }
        do {
            try data.write(to: url, options: [.atomic])
            return true
        } catch {
            return false
        }
    }

    /// Loads cached results for `file`, or scans it on device and writes lossless PNG crops plus a JSON manifest.
    @concurrent static func scan(url: URL, file: PaperFile) async -> [DetectedCode] {
        let fm = FileManager.default
        let manifest = manifestURL(file.name)
        if let raw = try? Data(contentsOf: manifest),
           let cached = try? JSONDecoder().decode([DetectedCode].self, from: raw) {
            let intact = cached.allSatisfy { $0.cropPath.isEmpty || fm.fileExists(atPath: $0.cropPath) }
            if intact { return cached }
        }
        guard fm.fileExists(atPath: url.path) else { return [] }
        try? fm.createDirectory(at: cacheDir, withIntermediateDirectories: true)

        var results: [DetectedCode] = []
        if file.kind == PaperFile.pass {
            if let data = try? Data(contentsOf: url), let pass = Pass.of(data), !pass.message.isEmpty {
                let fmt: String
                switch pass.format {
                case "PKBarcodeFormatQR": fmt = TravelCodeFormat.qr
                case "PKBarcodeFormatAztec": fmt = TravelCodeFormat.aztec
                case "PKBarcodeFormatPDF417": fmt = TravelCodeFormat.pdf417
                case "PKBarcodeFormatCode128": fmt = TravelCodeFormat.code128
                default: fmt = ""
                }
                if !fmt.isEmpty {
                    results.append(DetectedCode(
                        page: 0,
                        format: fmt,
                        value: pass.message,
                        cropPath: "",
                        blurry: false,
                        isPass: true,
                        pkpassBoarding: pass.style == "boardingPass",
                        alt: pass.alt
                    ))
                }
            }
        } else if file.kind == PaperFile.pdf {
            if let doc = PDFDocument(url: url), !doc.isLocked {
                let count = min(doc.pageCount, maxPages)
                for p in 0..<count {
                    guard !Task.isCancelled, let page = doc.page(at: p),
                          let img = autoreleasepool(invoking: { PageEye.draw(page, pdfLongEdge) }) else { continue }
                    let hits = TravelCodeScanner.scan(image: img)
                    for (i, hit) in hits.enumerated() {
                        guard let cropped = TravelCodeScanner.crop(image: img, box: hit.box) else { continue }
                        let out = cropURL(file.name, page: p, index: i)
                        guard writePng(cropped, to: out) else { continue }
                        results.append(DetectedCode(page: p, format: hit.format, value: hit.value, cropPath: out.path, blurry: hit.blurry, raw: hit.raw))
                    }
                }
            }
        } else if file.kind.hasPrefix("image/") {
            if let uiImg = await Pictures.load(url, most: pdfLongEdge), let cg = uiImg.cgImage {
                let hits = TravelCodeScanner.scan(image: cg)
                for (i, hit) in hits.enumerated() {
                    guard let cropped = TravelCodeScanner.crop(image: cg, box: hit.box) else { continue }
                    let out = cropURL(file.name, page: 0, index: i)
                    guard writePng(cropped, to: out) else { continue }
                    results.append(DetectedCode(page: 0, format: hit.format, value: hit.value, cropPath: out.path, blurry: hit.blurry, raw: hit.raw))
                }
            }
        }

        if let encoded = try? JSONEncoder().encode(results) {
            try? encoded.write(to: manifest, options: [.atomic])
        }
        return results
    }

    /// Scans all `papers` (those with files on disk) and returns detected codes keyed by paper row id.
    @concurrent static func forPapers(storeFolder: URL, papers: [FolderMail]) async -> [Int: [DetectedCode]] {
        var out: [Int: [DetectedCode]] = [:]
        for p in papers where p.place == .inside {
            guard let file = p.file else { continue }
            let url = storeFolder.appending(path: file.name)
            let codes = await scan(url: url, file: file)
            if !codes.isEmpty { out[p.id] = codes }
        }
        return out
    }

    /// Removes cached manifests and crop PNGs for files no longer held by any folder.
    static func tidy(_ heldNames: Set<String>) {
        let fm = FileManager.default
        let safeHeld = Set(heldNames.map(safeKey))
        guard let entries = try? fm.contentsOfDirectory(atPath: cacheDir.path) else { return }
        for entry in entries {
            let keep = safeHeld.contains { entry == "\($0)\(manifestSuffix)" || entry.hasPrefix("\($0)_p") }
            if !keep {
                try? fm.removeItem(at: cacheDir.appending(path: entry))
            }
        }
    }
}
