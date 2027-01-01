import CoreGraphics
import Foundation
import PDFKit
import UIKit
import Vision

/// On-phone reader and cropper for paper and PDF forms. Reuses `PageEye.draw`, `PageTurn`,
/// `Pictures.small`, and `PhotoPages` without redrawing blurry crops.
/// Honest limits: handwriting or blurry scans where OCR detects no text or line boxes cannot
/// be masked automatically before an image leaves the phone.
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

    private static let lockedLabelWords: Set<String> = [
        "number", "num", "nr", "no", "id", "code", "insurance", "account", "card",
        "details", "info", "information", "name", "type", "provider", "fund",
        "policy", "nummer", "identifikationsnummer", "versichertennummer", "optional", "freiwillig",
    ]

    private static let lockedValueNeedles: [String] = [
        "password", "passwort", "passcode", "kennwort", "geheimzahl", "zugangscode", "login code", "pin number", "pin code", "pin",
        "passport number", "passport no", "passnummer", "pass nr", "passport", "reisepass",
        "social security", "ssn", "sozialversicherungsnummer", "sozialversicherung",
        "rentenversicherungsnummer", "national insurance", "ahv nr", "ahv nummer", "versicherung nummer",
        "tax number", "tax id", "tax no", "tin", "steuernummer", "steuer id",
        "steueridentifikationsnummer", "identifikationsnummer", "ust id", "vat number", "vat id",
        "bank account", "iban", "bic", "swift", "kontonummer", "bankverbindung",
        "routing number", "sort code", "account number", "blz", "bankleitzahl", "kreditkarte", "credit card", "card number",
        "krankenversicherung", "krankenkasse", "versichertennummer", "health", "diagnosis", "diagnose",
        "krankheit", "medikation", "medication", "allergy", "allergie", "allergien",
        "blutgruppe", "blood type", "behinderung", "disability", "medical", "gesundheit",
        "befund", "impfung", "vaccination", "physician", "hausarzt",
        "id number", "id document", "id card", "identity card", "identity number", "national id",
        "ausweisnummer", "personalausweis", "ausweis nr", "dokumentennummer", "id nr", "id no",
        "ausweis", "fahrerlaubnis", "driver s license", "drivers license", "licence number",
    ]

    private static func isPlaceholderTail(_ text: String) -> Bool {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return true }
        if trimmed.allSatisfy({ "_.- \t/".contains($0) }) { return true }
        let low = FormRules.normalized(trimmed)
        if low.isEmpty { return true }
        let parts = low.split(separator: " ").map(String.init)
        return parts.allSatisfy { lockedLabelWords.contains($0) }
    }

    /// Index in `tokens` where the inline value starts after a locked field label without a colon, or nil if label-only.
    private static func inlineLockedValueStart(in tokens: [String]) -> Int? {
        guard tokens.count >= 2 else { return nil }
        let normTokens = tokens.map { FormRules.normalized($0) }
        var bestStart = Int.max
        var matchedEnd = 0
        for needle in lockedValueNeedles {
            let parts = needle.split(separator: " ").map(String.init)
            guard parts.count <= normTokens.count else { continue }
            for start in 0...(normTokens.count - parts.count) {
                if normTokens[start..<(start + parts.count)].elementsEqual(parts) {
                    let end = start + parts.count
                    if start < bestStart || (start == bestStart && end > matchedEnd) {
                        bestStart = start
                        matchedEnd = end
                    }
                    break
                }
            }
        }
        if matchedEnd > 0 {
            var idx = matchedEnd
            while idx < tokens.count {
                let norm = normTokens[idx]
                if norm.isEmpty || lockedLabelWords.contains(norm) { idx += 1 } else { break }
            }
            if idx < tokens.count {
                let tail = tokens[idx...].joined(separator: " ")
                let trimmed = tail.trimmingCharacters(in: .whitespacesAndNewlines)
                if !trimmed.hasPrefix("("), !isPlaceholderTail(trimmed) { return idx }
            }
            return nil
        }
        return (1..<tokens.count).first { tokens[$0].contains { $0.isNumber } }
    }

    private static func hasInlineLockedValue(_ text: String) -> Bool {
        if let colon = text.firstIndex(of: ":") {
            let tail = text[text.index(after: colon)...].trimmingCharacters(in: .whitespacesAndNewlines)
            return !tail.isEmpty && !tail.allSatisfy { "_.- \t".contains($0) }
        }
        let tokens = text.split(whereSeparator: \.isWhitespace).map(String.init)
        return inlineLockedValueStart(in: tokens) != nil
    }

    static func maskLockedLineText(_ text: String) -> String {
        guard FormRules.lockedKind(label: text) != nil else { return text }
        if let colon = text.firstIndex(of: ":") {
            let head = text[...colon]
            let tail = text[text.index(after: colon)...].trimmingCharacters(in: .whitespacesAndNewlines)
            return (tail.isEmpty || tail.allSatisfy { "_.- \t".contains($0) }) ? text : "\(head) [locked]"
        }
        let tokens = text.split(whereSeparator: \.isWhitespace).map(String.init)
        guard let valueAt = inlineLockedValueStart(in: tokens) else { return text }
        return tokens.prefix(valueAt).joined(separator: " ") + " [locked]"
    }

    private static func hasValidBox(_ box: FormRect?) -> Bool {
        guard let box else { return false }
        return box.width > 0 && box.height > 0
    }

    private static func isLockedValueContinuation(prevText: String, prevBox: FormRect?, prevCol: Int?, currText: String, currBox: FormRect?, currCol: Int?) -> Bool {
        guard FormRules.lockedKind(label: prevText) != nil, !hasInlineLockedValue(prevText) else { return false }
        guard FormRules.lockedKind(label: currText) == nil, !FormRules.isSignature(label: currText) else { return false }
        guard !currText.contains(":"), FormRules.fieldKind(label: currText) == .text else { return false }
        let trimmed = currText.trimmingCharacters(in: .whitespacesAndNewlines)
        let hasDigits = trimmed.contains(where: \.isNumber)
        if !hasDigits {
            let prevTrimmed = prevText.trimmingCharacters(in: .whitespacesAndNewlines)
            let low = trimmed.lowercased()
            let looksLikeValue = !trimmed.isEmpty
                && trimmed.count <= 40
                && !trimmed.hasPrefix("(")
                && !low.hasPrefix("please ")
                && !low.hasPrefix("bitte ")
                && !low.hasPrefix("optional")
                && !isPlaceholderTail(trimmed)
            guard prevTrimmed.hasSuffix(":"), looksLikeValue else { return false }
        }
        if let pc = prevCol, let cc = currCol, pc > 0, cc > 0, pc != cc { return false }
        if let pb = prevBox, let cb = currBox, hasValidBox(pb), hasValidBox(cb) {
            let prevH = max(pb.height, 0.01)
            let prevRight = pb.x + pb.width, currRight = cb.x + cb.width
            let prevBottom = pb.y + pb.height
            let horizOverlap = min(prevRight, currRight) > max(pb.x, cb.x)
            let sameCol = (prevCol ?? 0) > 0 && prevCol == currCol
            if !horizOverlap && !sameCol { return false }
            if cb.y < pb.y || (cb.y - prevBottom) > max(prevH * 2.2, 0.04) { return false }
        }
        return true
    }

    private static func lockedIndices(in lines: [(text: String, box: FormRect?, column: Int?)]) -> Set<Int> {
        var out: Set<Int> = []
        for i in lines.indices {
            if FormRules.lockedKind(label: lines[i].text) != nil {
                out.insert(i)
            } else if i > 0, isLockedValueContinuation(
                prevText: lines[i - 1].text, prevBox: lines[i - 1].box, prevCol: lines[i - 1].column,
                currText: lines[i].text, currBox: lines[i].box, currCol: lines[i].column
            ) {
                out.insert(i)
            }
        }
        return out
    }

    /// Returns a copy of `page` with locked-field values (same-line or immediate digit continuation)
    /// replaced by `[locked]`, preserving line count and `lineBoxes` alignment.
    static func maskLockedText(in page: FormPaperPage) -> FormPaperPage {
        let aligned = page.lineBoxes.count == page.lines.count && zip(page.lines, page.lineBoxes).allSatisfy { $0 == $1.text }
        let entries = page.lines.enumerated().map { idx, text in
            let lb = aligned ? page.lineBoxes[idx] : nil
            return (text: text, box: lb?.box, column: lb?.column)
        }
        let locked = lockedIndices(in: entries)
        var copy = page
        copy.lines = page.lines.enumerated().map { idx, text in
            guard locked.contains(idx) else { return text }
            return FormRules.lockedKind(label: text) != nil ? maskLockedLineText(text) : "[locked]"
        }
        return copy
    }

    /// Computes normalized upper-left mask rectangles covering locked OCR lines without overlapping unlocked neighbors or columns.
    static func lockedMaskRects(in lines: [FormLineBox]) -> [FormRect] {
        let entries = lines.map { (text: $0.text, box: Optional($0.box), column: $0.column) }
        let locked = lockedIndices(in: entries)
        var out: [FormRect] = []
        for i in locked.sorted() {
            let line = lines[i]
            let b = line.box
            guard b.width > 0, b.height > 0 else { continue }
            let lineH = max(b.height, 0.01)
            let padX = 0.01
            let padY = max(lineH * 0.2, 0.005)
            let bRight = b.x + b.width
            let bBottom = b.y + b.height
            let left = min(max(b.x - padX, 0), 1)
            var top = min(max(b.y - padY, 0), 1)
            var right = min(max(bRight + padX, 0), 1)
            var bottom = min(max(bBottom + padY, 0), 1)

            var maxRight = 0.98
            for j in lines.indices where !locked.contains(j) {
                let ob = lines[j].box
                guard ob.width > 0, ob.height > 0 else { continue }
                let obBottom = ob.y + ob.height
                let sameRow = obBottom > b.y - lineH * 0.5 && ob.y < bBottom + lineH * 0.5
                let nextCol = (lines[j].column ?? 0) > 0 && (line.column ?? 0) > 0 && (lines[j].column ?? 0) > (line.column ?? 0)
                if ob.x > bRight - 0.01 && (sameRow || nextCol) {
                    maxRight = min(maxRight, ob.x - 0.008)
                }
            }
            if FormRules.lockedKind(label: line.text) != nil && !hasInlineLockedValue(line.text) {
                right = max(bRight, min(maxRight, bRight + 0.40))
            } else {
                right = min(right, max(maxRight, bRight))
            }
            for j in lines.indices where !locked.contains(j) {
                let ob = lines[j].box
                guard ob.width > 0, ob.height > 0 else { continue }
                let obRight = ob.x + ob.width
                let obBottom = ob.y + ob.height
                guard min(right, obRight) > max(left, ob.x) else { continue }
                if obBottom <= b.y && obBottom + 0.004 > top {
                    top = min(b.y, obBottom + 0.004)
                }
                if ob.y >= bBottom && ob.y - 0.004 < bottom {
                    bottom = max(bBottom, ob.y - 0.004)
                }
            }
            if right > left && bottom > top {
                out.append(FormRect(x: left, y: top, width: right - left, height: bottom - top).clamped())
            }
        }
        return out
    }

    /// Encodes a page image from pixels (dropping metadata), capped at `maxEdge` px, with locked OCR boxes masked.
    static func cappedJpeg(_ image: CGImage, maxEdge: CGFloat = maxSendEdge, quality: CGFloat = 0.82, lines: [FormLineBox] = []) -> Data? {
        let w = CGFloat(image.width), h = CGFloat(image.height)
        guard w > 0, h > 0 else { return nil }
        let masks = lockedMaskRects(in: lines)
        let longest = max(w, h)
        let needsResize = longest > maxEdge
        guard needsResize || !masks.isEmpty else {
            return UIImage(cgImage: image).jpegData(compressionQuality: quality)
        }
        let scale = needsResize ? maxEdge / longest : 1
        let size = CGSize(width: max(1, (w * scale).rounded()), height: max(1, (h * scale).rounded()))
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let rendered = UIGraphicsImageRenderer(size: size, format: format).image { ctx in
            UIImage(cgImage: image).draw(in: CGRect(origin: .zero, size: size))
            let cg = ctx.cgContext
            for r in masks {
                let rect = CGRect(x: r.x * size.width, y: r.y * size.height, width: r.width * size.width, height: r.height * size.height)
                cg.setFillColor(UIColor(red: 0.16, green: 0.16, blue: 0.14, alpha: 1).cgColor)
                cg.fill(rect)
                let barH = max(4, rect.height * 0.28)
                cg.setFillColor(UIColor(red: 0.48, green: 0.48, blue: 0.44, alpha: 1).cgColor)
                cg.fill(CGRect(x: rect.minX + rect.width * 0.08, y: rect.midY - barH / 2, width: rect.width * 0.84, height: barH))
            }
        }
        return rendered.jpegData(compressionQuality: quality)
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
