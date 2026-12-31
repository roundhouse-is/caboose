import CoreGraphics
import Foundation
import PDFKit
import UIKit
import Vision

/// On-phone reader and cropper for paper and PDF forms. Reuses `PageEye.draw`, `PageTurn`,
/// `Pictures.small`, and `PhotoPages` without redrawing blurry crops.
nonisolated enum FormEye {
    static let fine: CGFloat = 2_600
    /// Ceiling edge for photos or scanned PDF pages sent to a seeing model (matches Android).
    static let maxSendEdge: CGFloat = 1_600
    static let maxPages = FormCard.maxPages

    /// One line box paired with its detected 1-based column (0 for spanning header/footer bands) and row.
    struct ClusteredLine: Equatable, Sendable {
        var column: Int
        var row: Int
        var box: FormLineBox
    }

    struct PageRead: Sendable {
        var page: FormPaperPage
        var image: CGImage?
        var rawData: Data? = nil
    }

    /// Reads up to 8 images into upright `FormPaperPage` entries with OCR line boxes.
    /// A failure on one page leaves all other pages ready.
    @concurrent static func readPhotos(_ photos: [Data], startPage: Int = 1) async -> [PageRead] {
        var results: [PageRead] = []
        for (offset, data) in photos.prefix(maxPages).enumerated() {
            let number = startPage + offset
            guard let uiImage = Pictures.small(data, fine), let raw = uiImage.cgImage else {
                results.append(PageRead(
                    page: FormPaperPage(number: number, failed: true, failureReason: FormWords.photosUnreadable),
                    image: nil,
                    rawData: data
                ))
                continue
            }
            let (turn, quality) = await PageTurn.of(raw)
            let upright = PageTurn.rotated(raw, turn) ?? raw
            let lines = await recognizeLines(in: upright)
            let meanConf = lines.isEmpty ? quality.mean : lines.map(\.confidence).reduce(0, +) / Double(lines.count)
            let sureShare = lines.isEmpty ? quality.sure : Double(lines.filter { $0.confidence >= ReadQuality.lineSure }.count) / Double(lines.count)
            let poor = lines.isEmpty ? quality.poor : (meanConf < ReadQuality.meanMin || sureShare < ReadQuality.sureMin)
            let lang = FormRules.guessLanguage(lines.map(\.text).joined(separator: " "))
            results.append(PageRead(
                page: FormPaperPage(
                    number: number,
                    lines: lines.map(\.text),
                    lineBoxes: lines,
                    language: lang,
                    failed: false,
                    poor: poor
                ),
                image: upright
            ))
        }
        return results
    }

    /// Reads a PDF page by page (up to 8 pages). Extracts embedded text or OCR, plus read-only
    /// PDF form annotation names when a digital PDF form is provided. Never fills the PDF.
    @concurrent static func readPdf(_ pdf: Data, startPage: Int = 1) async -> [PageRead] {
        guard let doc = PDFDocument(data: pdf), !doc.isLocked else {
            return [PageRead(page: FormPaperPage(number: startPage, failed: true, failureReason: FormWords.pdfUnreadable), image: nil)]
        }
        var results: [PageRead] = []
        let count = min(doc.pageCount, maxPages)
        for i in 0..<count {
            let number = startPage + i
            guard let page = doc.page(at: i) else {
                results.append(PageRead(page: FormPaperPage(number: number, failed: true, failureReason: FormWords.pdfUnreadable), image: nil))
                continue
            }
            let drawn = autoreleasepool { PageEye.draw(page, fine) }
            let embedded = autoreleasepool { page.string ?? "" }
            let widgetLabels: [String] = autoreleasepool {
                page.annotations.compactMap { a in
                    let name = a.fieldName?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                    return name.isEmpty ? nil : "\(name):"
                }
            }
            var pageLines: [String] = []
            var boxes: [FormLineBox] = []
            var poor = false
            var hasEmbeddedText = false
            var upright = drawn

            if FileText.readable(embedded) {
                hasEmbeddedText = true
                let embeddedLines = embedded.components(separatedBy: .newlines).map(BillRead.tidy).filter { !$0.isEmpty }
                if let upright {
                    boxes = await recognizeLines(in: upright)
                }
                let embeddedCount = embeddedLines.joined().filter { $0.isLetter || $0.isNumber }.count
                let boxCount = boxes.map(\.text).joined().filter { $0.isLetter || $0.isNumber }.count
                pageLines = (!boxes.isEmpty && boxCount * 2 >= embeddedCount) ? boxes.map(\.text) : embeddedLines
            } else if let drawn {
                let (turn, quality) = await PageTurn.of(drawn)
                let rotated = PageTurn.rotated(drawn, turn) ?? drawn
                upright = rotated
                boxes = await recognizeLines(in: rotated)
                pageLines = boxes.map(\.text)
                poor = boxes.isEmpty ? quality.poor : (boxes.filter(\.blurry).count * 2 > boxes.count)
            } else {
                results.append(PageRead(page: FormPaperPage(number: number, failed: true, failureReason: FormWords.pdfUnreadable), image: nil))
                continue
            }

            // Append any PDF form field labels not already visible in text.
            for wl in widgetLabels where !pageLines.contains(where: { FormRules.normalized($0).contains(FormRules.normalized(wl)) }) {
                pageLines.append(wl)
            }

            let lang = FormRules.guessLanguage(pageLines.joined(separator: " "))
            results.append(PageRead(
                page: FormPaperPage(
                    number: number,
                    lines: pageLines,
                    lineBoxes: boxes,
                    language: lang,
                    failed: false,
                    poor: poor,
                    hasEmbeddedText: hasEmbeddedText
                ),
                image: upright
            ))
        }
        return results
    }

    /// Crops a field region from its page image. Never redraws or sharpens a blurry crop.
    /// For locked fields, paints a solid opaque mask over the crop so sensitive pixels are never exposed.
    @concurrent static func crop(from image: CGImage, box: FormRect, masked: Bool) async -> Data? {
        let w = CGFloat(image.width)
        let h = CGFloat(image.height)
        let rect = box.clamped()
        let pxRect = CGRect(
            x: rect.x * w,
            y: rect.y * h,
            width: max(rect.width * w, 40),
            height: max(rect.height * h, 24)
        ).intersection(CGRect(x: 0, y: 0, width: w, height: h)).integral
        guard pxRect.width >= 4, pxRect.height >= 4, let cut = image.cropping(to: pxRect) else { return nil }
        if !masked {
            return UIImage(cgImage: cut).jpegData(compressionQuality: 0.85)
        }
        return maskImage(cut)
    }

    /// Produces an opaque masked crop for locked fields so raw document digits never leak.
    static func maskImage(_ cut: CGImage) -> Data? {
        let size = CGSize(width: cut.width, height: cut.height)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let masked = UIGraphicsImageRenderer(size: size, format: format).image { ctx in
            let cg = ctx.cgContext
            cg.setFillColor(UIColor(red: 0.16, green: 0.16, blue: 0.14, alpha: 1).cgColor)
            cg.fill(CGRect(origin: .zero, size: size))
            let barH = max(8, size.height * 0.28)
            cg.setFillColor(UIColor(red: 0.48, green: 0.48, blue: 0.44, alpha: 1).cgColor)
            cg.fill(CGRect(x: size.width * 0.08, y: (size.height - barH) / 2, width: size.width * 0.84, height: barH))
        }
        return masked.jpegData(compressionQuality: 0.85)
    }

    static func jpegData(_ image: CGImage) -> Data? {
        UIImage(cgImage: image).jpegData(compressionQuality: 0.85)
    }

    /// Encodes a page image capped at `maxEdge` px for vision calls on scanned pages.
    static func cappedJpeg(_ image: CGImage, maxEdge: CGFloat = maxSendEdge, quality: CGFloat = 0.82) -> Data? {
        let w = CGFloat(image.width), h = CGFloat(image.height)
        let longest = max(w, h)
        guard longest > maxEdge, w > 0, h > 0 else {
            return UIImage(cgImage: image).jpegData(compressionQuality: quality)
        }
        let scale = maxEdge / longest
        let size = CGSize(width: max(1, (w * scale).rounded()), height: max(1, (h * scale).rounded()))
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let resized = UIGraphicsImageRenderer(size: size, format: format).image { _ in
            UIImage(cgImage: image).draw(in: CGRect(origin: .zero, size: size))
        }
        return resized.jpegData(compressionQuality: quality)
    }

    /// Clusters Vision OCR boxes into left-to-right columns before sorting top-to-bottom within each column.
    /// Wide spanning boxes (headers, section banners, footers) split vertical bands without fusing adjacent columns.
    static func clusterColumnsWithIndex(
        _ boxes: [FormLineBox],
        gapThreshold: Double = 0.06,
        spanningWidth: Double = 0.55
    ) -> [ClusteredLine] {
        guard !boxes.isEmpty else { return [] }
        let narrow = boxes.filter { $0.box.width <= spanningWidth }
        if narrow.count < 2 {
            let sorted = sortByY(boxes)
            return sorted.enumerated().map { idx, box in
                var copy = box
                copy.column = 1
                return ClusteredLine(column: 1, row: idx + 1, box: copy)
            }
        }

        // Only wide boxes that do not vertically overlap narrow boxes act as section dividers.
        var dividers: [FormLineBox] = []
        var nonDividerWide: [FormLineBox] = []
        for wide in sortByY(boxes.filter { $0.box.width > spanningWidth }) {
            let wTop = wide.box.y
            let wBottom = wide.box.y + wide.box.height
            let overlapsNarrow = narrow.contains { n in
                let nMid = n.box.y + n.box.height / 2
                return nMid >= wTop && nMid <= wBottom
            }
            if overlapsNarrow { nonDividerWide.append(wide) } else { dividers.append(wide) }
        }

        let allClusterable = narrow + nonDividerWide
        var output: [ClusteredLine] = []
        var lastBottom = -Double.infinity

        func emitBand(_ band: [FormLineBox]) {
            guard !band.isEmpty else { return }
            let byX = band.sorted { ($0.box.x, $0.box.y) < ($1.box.x, $1.box.y) }
            var columns: [[FormLineBox]] = []
            var maxRight: Double = -.infinity
            for item in byX {
                if columns.isEmpty || (item.box.x - maxRight) >= gapThreshold {
                    columns.append([item])
                    maxRight = item.box.x + item.box.width
                } else {
                    columns[columns.count - 1].append(item)
                    maxRight = max(maxRight, item.box.x + item.box.width)
                }
            }
            for (colOffset, cluster) in columns.enumerated() {
                let colNumber = colOffset + 1
                for (rowOffset, item) in sortByY(cluster).enumerated() {
                    var copy = item
                    copy.column = colNumber
                    output.append(ClusteredLine(column: colNumber, row: rowOffset + 1, box: copy))
                }
            }
        }

        var dividerRow = 0
        for divider in dividers {
            let dTop = divider.box.y
            let band = allClusterable.filter { b in
                let mid = b.box.y + b.box.height / 2
                return mid >= lastBottom && mid < dTop
            }
            emitBand(band)
            dividerRow += 1
            var copy = divider
            copy.column = 0
            output.append(ClusteredLine(column: 0, row: dividerRow, box: copy))
            lastBottom = divider.box.y + divider.box.height
        }

        let tail = allClusterable.filter { ($0.box.y + $0.box.height / 2) >= lastBottom }
        emitBand(tail)
        return output
    }

    static func clusterColumns(_ boxes: [FormLineBox], gapThreshold: Double = 0.06) -> [FormLineBox] {
        clusterColumnsWithIndex(boxes, gapThreshold: gapThreshold).map(\.box)
    }

    private static func sortByY(_ boxes: [FormLineBox]) -> [FormLineBox] {
        boxes.sorted { a, b in
            if abs(a.box.y - b.box.y) < 0.015 { return a.box.x < b.box.x }
            return a.box.y < b.box.y
        }
    }

    private static func recognizeLines(in image: CGImage) async -> [FormLineBox] {
        var ask = RecognizeTextRequest()
        ask.automaticallyDetectsLanguage = true
        ask.usesLanguageCorrection = false
        let request = ask
        let seen = await first(within: PageTurn.patience) { () -> [RecognizedTextObservation] in
            (try? await request.perform(on: image)) ?? []
        }
        let observed = seen ?? []
        let boxes: [FormLineBox] = observed.compactMap { l in
            guard let text = l.topCandidates(1).first?.string.trimmingCharacters(in: .whitespacesAndNewlines), !text.isEmpty else { return nil }
            let bb = l.boundingBox.cgRect
            // Vision origin is lower-left; convert to upper-left normalized coordinates.
            let rect = FormRect(x: bb.minX, y: 1.0 - bb.maxY, width: bb.width, height: bb.height).clamped()
            let conf = Double(l.confidence)
            return FormLineBox(text: text, box: rect, confidence: conf, blurry: conf < ReadQuality.lineSure)
        }
        return clusterColumns(boxes)
    }
}
