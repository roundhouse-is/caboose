import Foundation
import PDFKit
import UIKit

/// Generates a clean one-page reference PDF for `Save filled copy`.
/// Locked fields and signature boxes are strictly excluded. Never writes on the photo or fills a PDF form.
nonisolated enum FormPdf {
    static let a4 = CGSize(width: 595, height: 842)
    static let exportDir = URL.temporaryDirectory.appending(path: "forms-export")

    static func clearExports() {
        try? FileManager.default.removeItem(at: exportDir)
    }

    /// Renders a one-page PDF holding title, date, and each answered non-sensitive field's
    /// crop, label, answer and source. `cropData` resolves stored filenames from `store.media`.
    static func render(_ card: FormCard, now: Date = .now, cropData: (String) -> Data?) -> Data {
        let fields = card.pdfFields
        let fileTitle = card.filledCopyFileName(now: now)
        let format = UIGraphicsPDFRendererFormat()
        format.documentInfo = [:]
        let bounds = CGRect(origin: .zero, size: a4)
        let margin: CGFloat = 34
        let contentW = a4.width - margin * 2

        let titleFont = UIFont.systemFont(ofSize: 18, weight: .bold)
        let subFont = UIFont.systemFont(ofSize: 10, weight: .regular)
        let labelFont = UIFont.systemFont(ofSize: 10, weight: .semibold)
        let valueFont = UIFont.systemFont(ofSize: 11, weight: .bold)
        let metaFont = UIFont.systemFont(ofSize: 8.5, weight: .regular)
        let inkDark = UIColor(red: 20 / 255, green: 20 / 255, blue: 18 / 255, alpha: 1)
        let inkMuted = UIColor(red: 87 / 255, green: 87 / 255, blue: 78 / 255, alpha: 1)
        let lineCol = UIColor(red: 210 / 255, green: 206 / 255, blue: 192 / 255, alpha: 1)
        let cardFill = UIColor(red: 248 / 255, green: 245 / 255, blue: 238 / 255, alpha: 1)

        let raw = UIGraphicsPDFRenderer(bounds: bounds, format: format).pdfData { ctx in
            ctx.beginPage()
            let cg = ctx.cgContext
            UIColor.white.setFill()
            cg.fill(bounds)

            var y: CGFloat = margin
            let titleAttr: [NSAttributedString.Key: Any] = [.font: titleFont, .foregroundColor: inkDark]
            let subAttr: [NSAttributedString.Key: Any] = [.font: subFont, .foregroundColor: inkMuted]
            let labelAttr: [NSAttributedString.Key: Any] = [.font: labelFont, .foregroundColor: inkDark]
            let valueAttr: [NSAttributedString.Key: Any] = [.font: valueFont, .foregroundColor: inkDark]
            let metaAttr: [NSAttributedString.Key: Any] = [.font: metaFont, .foregroundColor: inkMuted]

            (card.title as NSString).draw(in: CGRect(x: margin, y: y, width: contentW, height: 26), withAttributes: titleAttr)
            y += 26
            let subtitleLine = [fileTitle, card.subtitle.isEmpty ? nil : card.subtitle, FormWords.filledCopyNote].compactMap(\.self).joined(separator: " · ")
            (subtitleLine as NSString).draw(in: CGRect(x: margin, y: y, width: contentW, height: 18), withAttributes: subAttr)
            y += 22

            cg.setStrokeColor(inkDark.cgColor)
            cg.setLineWidth(1.5)
            cg.move(to: CGPoint(x: margin, y: y))
            cg.addLine(to: CGPoint(x: a4.width - margin, y: y))
            cg.strokePath()
            y += 12

            // Scale rows cleanly so up to ~24 fields fit on one page without overlapping the footer;
            // paginate beyond that so rows stay legible.
            let footerReserve: CGFloat = 28
            let pageBottom = a4.height - margin - footerReserve
            let availableH = max(120, pageBottom - y)
            let gap: CGFloat = fields.count > 14 ? 4 : 6
            let rowCount = max(1, fields.count)
            let rawRowH = (availableH - gap * CGFloat(rowCount - 1)) / CGFloat(rowCount)
            let paginates = rawRowH < 24
            let rowH: CGFloat = paginates ? 40 : min(74, max(24, rawRowH))
            let compact = rowH < 52
            let pad: CGFloat = rowH < 36 ? 3 : 6
            let cropW: CGFloat = rowH >= 52 ? 120 : (rowH >= 36 ? 96 : 64)
            let footer = "Caboose · \(FormWords.filledCopyNote)"
            let compactLabelFont = UIFont.systemFont(ofSize: rowH < 32 ? 7.5 : 8.5, weight: .semibold)
            let compactValueFont = UIFont.systemFont(ofSize: rowH < 32 ? 8 : 9.5, weight: .bold)
            let compactMetaFont = UIFont.systemFont(ofSize: rowH < 32 ? 6.5 : 7.5, weight: .regular)

            if fields.isEmpty {
                ("No answered fields yet." as NSString).draw(in: CGRect(x: margin, y: y, width: contentW, height: 20), withAttributes: subAttr)
            }

            for field in fields {
                // Hard safety check: locked and signature fields are never drawn.
                guard field.state != .locked, field.state != .signByHand, field.lockedKind == nil else { continue }
                guard let answer = field.pdfValue, !answer.isEmpty else { continue }

                if paginates && y + rowH > pageBottom {
                    (footer as NSString).draw(in: CGRect(x: margin, y: a4.height - margin - 14, width: contentW, height: 14), withAttributes: metaAttr)
                    ctx.beginPage()
                    UIColor.white.setFill()
                    cg.fill(bounds)
                    y = margin
                }

                let rowRect = CGRect(x: margin, y: y, width: contentW, height: rowH)
                let path = UIBezierPath(roundedRect: rowRect, cornerRadius: 6)
                cardFill.setFill()
                path.fill()
                lineCol.setStroke()
                path.lineWidth = 1
                path.stroke()

                var textX = margin + 10
                if let cropName = field.crop, let data = cropData(cropName), let img = UIImage(data: data) {
                    let imgRect = CGRect(x: margin + 6, y: y + pad, width: cropW, height: max(8, rowH - pad * 2))
                    cg.saveGState()
                    UIBezierPath(roundedRect: imgRect, cornerRadius: 4).addClip()
                    img.draw(in: aspectFit(img.size, inside: imgRect))
                    cg.restoreGState()
                    textX = imgRect.maxX + 10
                }

                let textW = rowRect.maxX - textX - 10
                let heading = field.hasTranslation
                    ? "\(field.label) (\(field.originalLabel))"
                    : field.originalLabel
                let sourceText = field.source?.displayLine ?? field.state.word

                if compact {
                    let combined = NSMutableAttributedString(
                        string: "\(heading): ",
                        attributes: [.font: compactLabelFont, .foregroundColor: inkDark]
                    )
                    combined.append(NSAttributedString(
                        string: answer,
                        attributes: [.font: compactValueFont, .foregroundColor: inkDark]
                    ))
                    let topH = max(10, (rowH - pad * 2) * 0.56)
                    let metaH = max(8, (rowH - pad * 2) * 0.42)
                    combined.draw(in: CGRect(x: textX, y: y + pad, width: textW, height: topH))
                    (sourceText as NSString).draw(
                        in: CGRect(x: textX, y: y + pad + topH, width: textW, height: metaH),
                        withAttributes: [.font: compactMetaFont, .foregroundColor: inkMuted]
                    )
                } else {
                    var ty = y + 6
                    (heading as NSString).draw(in: CGRect(x: textX, y: ty, width: textW, height: 14), withAttributes: labelAttr)
                    ty += 15
                    (answer as NSString).draw(in: CGRect(x: textX, y: ty, width: textW, height: 16), withAttributes: valueAttr)
                    ty += 16
                    (sourceText as NSString).draw(in: CGRect(x: textX, y: ty, width: textW, height: 13), withAttributes: metaAttr)
                }

                y += rowH + gap
            }

            (footer as NSString).draw(in: CGRect(x: margin, y: a4.height - margin - 14, width: contentW, height: 14), withAttributes: metaAttr)
        }
        return DocPaper.stripMetadata(raw, keepTitle: false)
    }

    private static func aspectFit(_ size: CGSize, inside rect: CGRect) -> CGRect {
        guard size.width > 0, size.height > 0 else { return rect }
        let scale = min(rect.width / size.width, rect.height / size.height)
        let w = size.width * scale
        let h = size.height * scale
        return CGRect(x: rect.midX - w / 2, y: rect.midY - h / 2, width: w, height: h)
    }
}
