import CoreGraphics
import Foundation
import PDFKit
import UIKit
import Vision

/// On-phone reader and cropper for paper and PDF forms. Reuses `PageEye.draw`, `PageTurn`,
/// `Pictures.small`, and `PhotoPages` without redrawing blurry crops.
nonisolated enum FormEye {
    static let fine: CGFloat = 2_600
    static let maxPages = FormCard.maxPages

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
            var upright = drawn

            if FileText.readable(embedded) {
                pageLines = embedded.components(separatedBy: .newlines).map(BillRead.tidy).filter { !$0.isEmpty }
                if let upright {
                    boxes = await recognizeLines(in: upright)
                }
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
                page: FormPaperPage(number: number, lines: pageLines, lineBoxes: boxes, language: lang, failed: false, poor: poor),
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
        return boxes.sorted { a, b in
            if abs(a.box.y - b.box.y) < 0.015 { return a.box.x < b.box.x }
            return a.box.y < b.box.y
        }
    }
}
