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

    /// Scans `image` for QR, Aztec and PDF417 travel codes, returning deduplicated hits with crop bounds and sharpness.
    static func scan(image: CGImage) -> [ScannedCode] {
        let whole = detectVision(in: image, offsetX: 0, offsetY: 0, fullWidth: image.width, fullHeight: image.height)
        if !whole.isEmpty { return dedupe(whole) }
        var hits: [ScannedCode] = []
        let cw = max(1, image.width * 3 / 5)
        let ch = max(1, image.height * 3 / 5)
        for oy in [0, max(0, image.height - ch)] {
            for ox in [0, max(0, image.width - cw)] {
                guard let part = image.cropping(to: CGRect(x: ox, y: oy, width: cw, height: ch)) else { continue }
                hits.append(contentsOf: detectVision(in: part, offsetX: ox, offsetY: oy, fullWidth: image.width, fullHeight: image.height))
            }
        }
        return dedupe(hits)
    }

    static func dedupe(_ hits: [ScannedCode]) -> [ScannedCode] {
        var out: [ScannedCode] = []
        for h in hits {
            if !h.value.isEmpty && out.contains(where: { $0.format == h.format && $0.value == h.value }) {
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

    private static func detectVision(in image: CGImage, offsetX: Int, offsetY: Int, fullWidth: Int, fullHeight: Int) -> [ScannedCode] {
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
        request.symbologies = [.qr, .aztec, .pdf417]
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
            default: return nil
            }
            let xs = [obs.topLeft, obs.topRight, obs.bottomRight, obs.bottomLeft].map { Double(offsetX) + Double($0.x) * w }
            let ys = [obs.topLeft, obs.topRight, obs.bottomRight, obs.bottomLeft].map { Double(offsetY) + (1.0 - Double($0.y)) * h }
            guard let minX = xs.min(), let maxX = xs.max(), let minY = ys.min(), let maxY = ys.max(),
                  let box = paddedBox(minX: minX, minY: minY, maxX: maxX, maxY: maxY, width: fullWidth, height: fullHeight, format: format) else { return nil }
            let localBox = Box(left: max(0, box.left - offsetX), top: max(0, box.top - offsetY), right: min(image.width, box.right - offsetX), bottom: min(image.height, box.bottom - offsetY))
            let cropped = crop(image: image, box: localBox)
            let blurry = cropped.flatMap(greyscale).map { TravelCodeSharpness.isBlurry(grey: $0, width: cropped!.width, height: cropped!.height, format: format) } ?? true
            return ScannedCode(format: format, value: obs.payloadStringValue ?? "", box: box, blurry: blurry)
        }
    }

    /// Generates a sharp black-on-white barcode image for a decoded value when the original crop is blurry.
    static func redraw(value: String, format: String) -> UIImage? {
        guard !value.isEmpty else { return nil }
        let bytes = Data(value.utf8)
        let image: CIImage?
        switch format {
        case TravelCodeFormat.qr:
            let f = CIFilter.qrCodeGenerator()
            f.message = bytes
            f.correctionLevel = "M"
            image = f.outputImage
        case TravelCodeFormat.aztec:
            let f = CIFilter.aztecCodeGenerator()
            f.message = bytes
            image = f.outputImage
        case TravelCodeFormat.pdf417:
            let f = CIFilter.pdf417BarcodeGenerator()
            f.message = bytes
            image = f.outputImage
        case TravelCodeFormat.code128:
            let f = CIFilter.code128BarcodeGenerator()
            f.message = value.data(using: .isoLatin1) ?? bytes
            f.quietSpace = 8
            image = f.outputImage
        default:
            image = nil
        }
        guard let image, let cg = CIContext().createCGImage(image, from: image.extent) else { return nil }
        return UIImage(cgImage: cg)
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
                        results.append(DetectedCode(page: p, format: hit.format, value: hit.value, cropPath: out.path, blurry: hit.blurry))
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
                    results.append(DetectedCode(page: 0, format: hit.format, value: hit.value, cropPath: out.path, blurry: hit.blurry))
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
