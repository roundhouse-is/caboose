import Foundation
import PDFKit
import UIKit

/// Generates a clean one-page reference PDF for `Save filled copy`.
/// Locked fields and signature boxes are strictly excluded. Never writes on the photo or fills a PDF form.
nonisolated enum FormPdf {
    static let a4 = CGSize(width: 595, height: 842)

    /// Renders a one-page PDF holding title, date, and each answered non-sensitive field's
    /// crop, label, answer and source. `cropData` resolves stored filenames from `store.media`.
    static func render(_ card: FormCard, now: Date = .now, cropData: (String) -> Data?) -> Data {
        let fields = card.pdfFields
        let fileTitle = card.filledCopyFileName(now: now)
        let format = UIGraphicsPDFRendererFormat()
        format.documentInfo = [kCGPDFContextTitle as String: fileTitle]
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

        return UIGraphicsPDFRenderer(bounds: bounds, format: format).pdfData { ctx in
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

            // Scale rows cleanly so all answered fields stay on one page.
            let footerReserve: CGFloat = 28
            let availableH = max(120, a4.height - margin - footerReserve - y)
            let gap: CGFloat = 6
            let rowCount = max(1, fields.count)
            let rowH = min(74, max(40, (availableH - gap * CGFloat(rowCount - 1)) / CGFloat(rowCount)))
            let cropW: CGFloat = rowH >= 52 ? 120 : 96

            if fields.isEmpty {
                ("No answered fields yet." as NSString).draw(in: CGRect(x: margin, y: y, width: contentW, height: 20), withAttributes: subAttr)
            }

            for field in fields {
                // Hard safety check: locked and signature fields are never drawn.
                guard field.state != .locked, field.state != .signByHand, field.lockedKind == nil else { continue }
                guard let answer = field.pdfValue, !answer.isEmpty else { continue }

                let rowRect = CGRect(x: margin, y: y, width: contentW, height: rowH)
                let path = UIBezierPath(roundedRect: rowRect, cornerRadius: 6)
                cardFill.setFill()
                path.fill()
                lineCol.setStroke()
                path.lineWidth = 1
                path.stroke()

                var textX = margin + 10
                if let cropName = field.crop, let data = cropData(cropName), let img = UIImage(data: data) {
                    let imgRect = CGRect(x: margin + 6, y: y + 6, width: cropW, height: rowH - 12)
                    cg.saveGState()
                    UIBezierPath(roundedRect: imgRect, cornerRadius: 4).addClip()
                    img.draw(in: aspectFit(img.size, inside: imgRect))
                    cg.restoreGState()
                    textX = imgRect.maxX + 10
                }

                let textW = rowRect.maxX - textX - 10
                var ty = y + 6
                let heading = field.hasTranslation
                    ? "\(field.label) (\(field.originalLabel))"
                    : field.originalLabel
                (heading as NSString).draw(in: CGRect(x: textX, y: ty, width: textW, height: 14), withAttributes: labelAttr)
                ty += 15
                (answer as NSString).draw(in: CGRect(x: textX, y: ty, width: textW, height: 16), withAttributes: valueAttr)
                ty += 16
                let sourceText = field.source?.displayLine ?? field.state.word
                (sourceText as NSString).draw(in: CGRect(x: textX, y: ty, width: textW, height: 13), withAttributes: metaAttr)

                y += rowH + gap
            }

            let footer = "Caboose · \(FormWords.filledCopyNote)"
            (footer as NSString).draw(in: CGRect(x: margin, y: a4.height - margin - 14, width: contentW, height: 14), withAttributes: metaAttr)
        }
    }

    private static func aspectFit(_ size: CGSize, inside rect: CGRect) -> CGRect {
        guard size.width > 0, size.height > 0 else { return rect }
        let scale = min(rect.width / size.width, rect.height / size.height)
        let w = size.width * scale
        let h = size.height * scale
        return CGRect(x: rect.midX - w / 2, y: rect.midY - h / 2, width: w, height: h)
    }
}
