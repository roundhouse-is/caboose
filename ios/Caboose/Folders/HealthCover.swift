import CoreGraphics
import Foundation
import ImageIO
import PDFKit
import UniformTypeIdentifiers
import Vision

/// Covers Data Matrix codes on health paper pages with solid black boxes before they go to the server.
/// The original file kept on the phone is never modified.
nonisolated enum HealthCover {
    private static let maxPasses = 10
    private static let pdfLongEdge: CGFloat = 2400

    struct Box: Equatable, Sendable {
        let left: Int
        let top: Int
        let right: Int
        let bottom: Int
    }

    /// Expands the bounding box of `points` (top-left pixel coordinates) by 5% of box width/height per side,
    /// clamped to `[0, width]` and `[0, height]`. Returns `nil` when `points` is empty.
    static func box(points: [(Double, Double)], width: Int, height: Int) -> Box? {
        guard !points.isEmpty, width > 0, height > 0 else { return nil }
        let minX = points.map(\.0).min()!
        let maxX = points.map(\.0).max()!
        let minY = points.map(\.1).min()!
        let maxY = points.map(\.1).max()!
        let padX = (maxX - minX) * 0.05
        let padY = (maxY - minY) * 0.05
        let left = max(0, min(width, Int(floor(minX - padX))))
        let top = max(0, min(height, Int(floor(minY - padY))))
        let right = max(0, min(width, Int(ceil(maxX + padX))))
        let bottom = max(0, min(height, Int(ceil(maxY + padY))))
        guard right > left, bottom > top else { return nil }
        return Box(left: left, top: top, right: right, bottom: bottom)
    }

    static func cgImage(from data: Data) -> CGImage? {
        guard let src = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        return CGImageSourceCreateImageAtIndex(src, 0, nil)
    }

    /// Finds bounding boxes (in top-left pixel coordinates) for all detectable Data Matrix codes in `image`.
    static func findBoxes(in image: CGImage) -> [Box] {
        #if !targetEnvironment(simulator)
        let visionBoxes = findVisionBoxes(in: image)
        if !visionBoxes.isEmpty { return visionBoxes }
        #endif
        return findFinderBoxes(in: image)
    }

    #if !targetEnvironment(simulator)
    private static func findVisionBoxes(in image: CGImage) -> [Box] {
        let whole = detectVision(in: image, offsetX: 0, offsetY: 0, fullWidth: image.width, fullHeight: image.height)
        if !whole.isEmpty { return whole }
        var found: [Box] = []
        let cw = max(1, image.width * 3 / 5)
        let ch = max(1, image.height * 3 / 5)
        for oy in [0, max(0, image.height - ch)] {
            for ox in [0, max(0, image.width - cw)] {
                guard let crop = image.cropping(to: CGRect(x: ox, y: oy, width: cw, height: ch)) else { continue }
                for b in detectVision(in: crop, offsetX: ox, offsetY: oy, fullWidth: image.width, fullHeight: image.height) where !found.contains(b) {
                    found.append(b)
                }
            }
        }
        return found
    }

    private static func detectVision(in image: CGImage, offsetX: Int, offsetY: Int, fullWidth: Int, fullHeight: Int) -> [Box] {
        let request = VNDetectBarcodesRequest()
        request.symbologies = [.dataMatrix]
        let handler = VNImageRequestHandler(cgImage: image, options: [:])
        guard (try? handler.perform([request])) != nil else { return [] }
        let w = Double(image.width)
        let h = Double(image.height)
        return (request.results ?? []).compactMap { obs in
            let pts: [(Double, Double)] = [obs.topLeft, obs.topRight, obs.bottomRight, obs.bottomLeft].map {
                (Double(offsetX) + Double($0.x) * w, Double(offsetY) + (1.0 - Double($0.y)) * h)
            }
            return box(points: pts, width: fullWidth, height: fullHeight)
        }
    }
    #endif

    private struct HorizBar {
        var x0: Int
        var x1: Int
        var yTop: Int
        var yBot: Int
    }

    /// Geometric fallback detecting Data Matrix L-finder patterns and alternating clock tracks.
    /// Used on the iOS simulator where Vision has no barcode model, and as fallback on device.
    static func findFinderBoxes(in image: CGImage) -> [Box] {
        let w = image.width
        let h = image.height
        let minSide = 32
        let maxSide = min(w, h) * 8 / 10
        guard w >= minSide, h >= minSide, maxSide >= minSide else { return [] }
        var buf = [UInt8](repeating: 255, count: w * h)
        let drawn = buf.withUnsafeMutableBytes { raw -> Bool in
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
        guard drawn else { return [] }

        // Group adjacent horizontal dark runs into solid bars.
        var active: [HorizBar] = []
        var bars: [HorizBar] = []
        for y in 0..<h {
            var rowRuns: [(Int, Int)] = []
            var x = 0
            while x < w {
                if buf[y * w + x] < 128 {
                    let start = x
                    while x < w && buf[y * w + x] < 128 { x += 1 }
                    let len = x - start
                    if len >= minSide && len <= maxSide {
                        rowRuns.append((start, x - 1))
                    }
                } else {
                    x += 1
                }
            }
            var nextActive: [HorizBar] = []
            var used = [Bool](repeating: false, count: rowRuns.count)
            for var b in active {
                var matched = false
                for i in 0..<rowRuns.count where !used[i] {
                    let (rx0, rx1) = rowRuns[i]
                    if abs(rx0 - b.x0) <= 2 && abs(rx1 - b.x1) <= 2 {
                        b.x0 = min(b.x0, rx0)
                        b.x1 = max(b.x1, rx1)
                        b.yBot = y
                        used[i] = true
                        matched = true
                        nextActive.append(b)
                        break
                    }
                }
                if !matched {
                    bars.append(b)
                }
            }
            for i in 0..<rowRuns.count where !used[i] {
                nextActive.append(HorizBar(x0: rowRuns[i].0, x1: rowRuns[i].1, yTop: y, yBot: y))
            }
            active = nextActive
        }
        bars.append(contentsOf: active)

        func edgeRatioHoriz(x0: Int, x1: Int, y: Int) -> Double {
            let count = x1 - x0 + 1
            guard count > 0, y >= 0, y < h else { return 0 }
            var dark = 0
            let row = y * w
            for x in x0...x1 where buf[row + x] < 128 { dark += 1 }
            return Double(dark) / Double(count)
        }

        func edgeRatioVert(x: Int, y0: Int, y1: Int) -> Double {
            let count = y1 - y0 + 1
            guard count > 0, x >= 0, x < w else { return 0 }
            var dark = 0
            for y in y0...y1 where buf[y * w + x] < 128 { dark += 1 }
            return Double(dark) / Double(count)
        }

        func transitionsHoriz(x0: Int, x1: Int, y: Int) -> Int {
            guard x1 > x0, y >= 0, y < h else { return 0 }
            let row = y * w
            var prev = buf[row + x0] < 128
            var t = 0
            for x in (x0 + 1)...x1 {
                let cur = buf[row + x] < 128
                if cur != prev { t += 1; prev = cur }
            }
            return t
        }

        func transitionsVert(x: Int, y0: Int, y1: Int) -> Int {
            guard y1 > y0, x >= 0, x < w else { return 0 }
            var prev = buf[y0 * w + x] < 128
            var t = 0
            for y in (y0 + 1)...y1 {
                let cur = buf[y * w + x] < 128
                if cur != prev { t += 1; prev = cur }
            }
            return t
        }

        func interiorDarkRatio(x0: Int, y0: Int, x1: Int, y1: Int) -> Double {
            let total = (x1 - x0 + 1) * (y1 - y0 + 1)
            guard total > 0 else { return 0 }
            var dark = 0
            for y in y0...y1 {
                let row = y * w
                for x in x0...x1 where buf[row + x] < 128 { dark += 1 }
            }
            return Double(dark) / Double(total)
        }

        var found: [Box] = []
        for bar in bars {
            let s = bar.x1 - bar.x0 + 1
            let t = bar.yBot - bar.yTop + 1
            guard s >= minSide, s <= maxSide, t >= 1, t <= max(2, s / 8) else { continue }
            let hMid = (bar.yTop + bar.yBot) / 2
            guard edgeRatioHoriz(x0: bar.x0, x1: bar.x1, y: hMid) >= 0.92 else { continue }

            let orientations: [(isBottom: Bool, isLeft: Bool)] = [
                (true, true), (true, false), (false, true), (false, false),
            ]
            for (isBottom, isLeft) in orientations {
                let yT = isBottom ? (bar.yBot - s + 1) : bar.yTop
                let yB = isBottom ? bar.yBot : (bar.yTop + s - 1)
                guard yT >= 0, yB < h else { continue }

                // Find solid vertical edge near x0 (left) or x1 (right).
                let probeRange = isLeft
                    ? bar.x0...min(bar.x1, bar.x0 + max(1, t - 1))
                    : max(bar.x0, bar.x1 - max(1, t - 1))...bar.x1
                var bestV = 0.0
                for vx in probeRange {
                    bestV = max(bestV, edgeRatioVert(x: vx, y0: yT, y1: yB))
                }
                guard bestV >= 0.92 else { continue }

                // Verify interior fill rejects empty frames and already-covered solid black boxes.
                let fill = interiorDarkRatio(x0: bar.x0, y0: yT, x1: bar.x1, y1: yB)
                guard fill >= 0.25 && fill <= 0.78 else { continue }

                // Verify opposite two edges behave like alternating clock tracks.
                let sampleSpan = max(1, min(t, 4))
                let oppHStart = isBottom ? yT : max(yT, yB - sampleSpan + 1)
                let oppHEnd = isBottom ? min(yB, yT + sampleSpan - 1) : yB
                var maxHT = 0
                for oy in oppHStart...oppHEnd {
                    maxHT = max(maxHT, transitionsHoriz(x0: bar.x0, x1: bar.x1, y: oy))
                }
                guard maxHT >= 6 else { continue }

                let oppVStart = isLeft ? max(bar.x0, bar.x1 - sampleSpan + 1) : bar.x0
                let oppVEnd = isLeft ? bar.x1 : min(bar.x1, bar.x0 + sampleSpan - 1)
                var maxVT = 0
                for ox in oppVStart...oppVEnd {
                    maxVT = max(maxVT, transitionsVert(x: ox, y0: yT, y1: yB))
                }
                guard maxVT >= 6 else { continue }

                let pts: [(Double, Double)] = [
                    (Double(bar.x0), Double(yT)),
                    (Double(bar.x1), Double(yT)),
                    (Double(bar.x1), Double(yB)),
                    (Double(bar.x0), Double(yB)),
                ]
                guard let candidate = box(points: pts, width: w, height: h) else { continue }
                let duplicate = found.contains { existing in
                    let ix0 = max(existing.left, candidate.left)
                    let iy0 = max(existing.top, candidate.top)
                    let ix1 = min(existing.right, candidate.right)
                    let iy1 = min(existing.bottom, candidate.bottom)
                    if ix1 <= ix0 || iy1 <= iy0 { return false }
                    let inter = Double((ix1 - ix0) * (iy1 - iy0))
                    let ea = Double((existing.right - existing.left) * (existing.bottom - existing.top))
                    let ca = Double((candidate.right - candidate.left) * (candidate.bottom - candidate.top))
                    return inter / min(ea, ca) > 0.5
                }
                if !duplicate {
                    found.append(candidate)
                }
                break
            }
        }
        return found
    }

    /// Covers every detected Data Matrix code in `image` with solid black rectangles.
    /// Returns the resulting image and whether any code was covered.
    static func cover(image: CGImage) -> (CGImage, Bool) {
        let w = image.width
        let h = image.height
        guard w > 0, h > 0 else { return (image, false) }
        var current = image
        var changed = false
        for _ in 0..<maxPasses {
            let boxes = findBoxes(in: current)
            guard !boxes.isEmpty else { break }
            guard let ctx = CGContext(
                data: nil,
                width: w,
                height: h,
                bitsPerComponent: 8,
                bytesPerRow: 0,
                space: CGColorSpaceCreateDeviceRGB(),
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
            ) else { break }
            ctx.draw(current, in: CGRect(x: 0, y: 0, width: w, height: h))
            ctx.setFillColor(CGColor(red: 0, green: 0, blue: 0, alpha: 1))
            for b in boxes {
                let rect = CGRect(x: b.left, y: h - b.bottom, width: b.right - b.left, height: b.bottom - b.top)
                ctx.fill(rect)
            }
            guard let next = ctx.makeImage() else { break }
            current = next
            changed = true
        }
        return (current, changed)
    }

    /// Decodes `data`, covers any Data Matrix codes, and re-encodes as JPEG only when changed.
    static func coverJpeg(_ data: Data) -> (Data, Bool) {
        guard let cg = cgImage(from: data) else { return (data, false) }
        let (covered, changed) = cover(image: cg)
        guard changed else { return (data, false) }
        let out = NSMutableData()
        guard let dest = CGImageDestinationCreateWithData(out, UTType.jpeg.identifier as CFString, 1, nil) else {
            return (data, false)
        }
        CGImageDestinationAddImage(dest, covered, [kCGImageDestinationLossyCompressionQuality: 0.85] as CFDictionary)
        guard CGImageDestinationFinalize(dest) else { return (data, false) }
        return (out as Data, true)
    }

    /// Renders every page of `src` and writes a covered PDF to `out` if any page has a Data Matrix code.
    /// Returns true when `out` was written with covered pages, false when no codes were found.
    static func coverPdf(src: URL, out: URL) -> Bool {
        guard let doc = PDFDocument(url: src), !doc.isLocked, doc.pageCount > 0 else { return false }
        var rendered: [(CGImage, CGRect)] = []
        var anyCovered = false
        for i in 0..<doc.pageCount {
            guard let page = doc.page(at: i) else { continue }
            let bounds = page.bounds(for: .mediaBox)
            let longSide = max(bounds.width, bounds.height)
            guard longSide > 0 else { continue }
            let scale = min(2.0, max(1.0, pdfLongEdge / longSide))
            let pw = max(1, Int(ceil(bounds.width * scale)))
            let ph = max(1, Int(ceil(bounds.height * scale)))
            guard let ctx = CGContext(
                data: nil,
                width: pw,
                height: ph,
                bitsPerComponent: 8,
                bytesPerRow: 0,
                space: CGColorSpaceCreateDeviceRGB(),
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
            ) else { return false }
            ctx.setFillColor(CGColor(red: 1, green: 1, blue: 1, alpha: 1))
            ctx.fill(CGRect(x: 0, y: 0, width: pw, height: ph))
            ctx.scaleBy(x: scale, y: scale)
            ctx.translateBy(x: -bounds.origin.x, y: -bounds.origin.y)
            page.draw(with: .mediaBox, to: ctx)
            guard let img = ctx.makeImage() else { return false }
            let (covered, changed) = cover(image: img)
            if changed { anyCovered = true }
            rendered.append((covered, CGRect(origin: .zero, size: bounds.size)))
        }
        guard anyCovered else { return false }
        try? FileManager.default.createDirectory(at: out.deletingLastPathComponent(), withIntermediateDirectories: true)
        var mediaBox = rendered[0].1
        guard let consumer = CGDataConsumer(url: out as CFURL),
              let pdfCtx = CGContext(consumer: consumer, mediaBox: &mediaBox, nil) else { return false }
        for (img, rect) in rendered {
            var box = rect
            pdfCtx.beginPage(mediaBox: &box)
            pdfCtx.draw(img, in: rect)
            pdfCtx.endPage()
        }
        pdfCtx.closePDF()
        return true
    }
}
