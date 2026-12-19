import CoreGraphics
import Foundation
import PDFKit

/// One box of text on a PDF page. `top` is smaller for lines higher on the page, as on a screen.
nonisolated struct PdfRowBox: Sendable { let left: CGFloat, top: CGFloat, right: CGFloat, bottom: CGFloat }
nonisolated struct PdfTextRun: Sendable { let text: String, boxes: [PdfRowBox] }

/// Rebuilds the reading order of the text runs on a PDF page from where they stand on it. Runs on one baseline become one line,
/// ordered from left to right, so the cells of a table row stay together.
nonisolated enum PdfRows {
    private struct Piece { let text: String, box: PdfRowBox?, order: Int }
    private struct Row { var top: CGFloat, bottom: CGFloat; var pieces: [Piece] }

    private static func union(_ boxes: [PdfRowBox]) -> PdfRowBox {
        PdfRowBox(left: boxes.map(\.left).min()!, top: boxes.map(\.top).min()!, right: boxes.map(\.right).max()!, bottom: boxes.map(\.bottom).max()!)
    }

    static func text(_ runs: [PdfTextRun]) -> String {
        var pieces: [Piece] = [], order = 0
        for run in runs {
            let lines = run.text.components(separatedBy: "\n")
            if run.boxes.count == lines.count {
                for (i, raw) in lines.enumerated() {
                    let text = raw.trimmingCharacters(in: .whitespaces)
                    if !text.isEmpty { pieces.append(Piece(text: text, box: run.boxes[i], order: order)); order += 1 }
                }
                continue
            }
            let box = run.boxes.isEmpty ? nil : union(run.boxes)
            if lines.count == 1 {
                let text = run.text.trimmingCharacters(in: .whitespaces)
                if !text.isEmpty { pieces.append(Piece(text: text, box: box, order: order)); order += 1 }
            } else if let box {
                // One box for text with several lines: share its height between them.
                let step = (box.bottom - box.top) / CGFloat(lines.count)
                for (i, raw) in lines.enumerated() {
                    let text = raw.trimmingCharacters(in: .whitespaces)
                    if !text.isEmpty {
                        pieces.append(Piece(text: text, box: PdfRowBox(left: box.left, top: box.top + CGFloat(i) * step, right: box.right, bottom: box.top + CGFloat(i + 1) * step), order: order))
                        order += 1
                    }
                }
            } else {
                for raw in lines {
                    let text = raw.trimmingCharacters(in: .whitespaces)
                    if !text.isEmpty { pieces.append(Piece(text: text, box: nil, order: order)); order += 1 }
                }
            }
        }
        if pieces.isEmpty { return "" }
        if pieces.allSatisfy({ $0.box == nil }) { return pieces.map(\.text).joined(separator: "\n") }
        var bottom = pieces.compactMap { $0.box?.bottom }.max() ?? 0
        let placed = pieces.map { p -> Piece in
            guard p.box == nil else { return p }
            bottom += 12
            return Piece(text: p.text, box: PdfRowBox(left: 0, top: bottom - 10, right: 0, bottom: bottom), order: p.order)
        }
        var rows: [Row] = []
        for p in placed.sorted(by: { a, b in
            let x = a.box!, y = b.box!
            if x.top != y.top { return x.top < y.top }
            if x.left != y.left { return x.left < y.left }
            return a.order < b.order
        }) {
            let b = p.box!, height = max(b.bottom - b.top, 1), center = (b.top + b.bottom) / 2
            var best: (Int, CGFloat)?
            for (i, r) in rows.enumerated() {
                let overlap = min(r.bottom, b.bottom) - max(r.top, b.top)
                let rowHeight = max(r.bottom - r.top, 1)
                let same = overlap >= 0.4 * min(rowHeight, height) || abs((r.top + r.bottom) / 2 - center) <= 0.3 * min(rowHeight, height)
                let distance = abs((r.top + r.bottom) / 2 - center)
                if same, best == nil || distance < best!.1 { best = (i, distance) }
            }
            if let (i, _) = best {
                rows[i].pieces.append(p)
                rows[i].top = min(rows[i].top, b.top)
                rows[i].bottom = max(rows[i].bottom, b.bottom)
            } else {
                rows.append(Row(top: b.top, bottom: b.bottom, pieces: [p]))
            }
        }
        return rows.sorted { a, b in
            if a.top != b.top { return a.top < b.top }
            return a.pieces.map { $0.box!.left }.min()! < b.pieces.map { $0.box!.left }.min()!
        }.map { row in
            row.pieces.sorted { a, b in
                if a.box!.left != b.box!.left { return a.box!.left < b.box!.left }
                return a.order < b.order
            }.map(\.text).joined(separator: " ")
        }.joined(separator: "\n")
    }
}

/// The words of a PDF page in reading order, with the cells of a table row on one line.
nonisolated enum PdfText {
    static func words(_ page: PDFPage) -> String {
        let raw = page.string ?? ""
        guard !raw.isEmpty else { return "" }
        guard let full = page.selection(for: page.bounds(for: .cropBox)) else { return raw }
        let runs = full.selectionsByLine().compactMap { selection -> PdfTextRun? in
            let text = (selection.string ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let b = selection.bounds(for: page)
            guard !text.isEmpty, !b.isNull, !b.isEmpty, b.width.isFinite, b.height.isFinite else { return nil }
            // PDFKit measures from the foot of the page; turn it round so the first line has the smallest top.
            return PdfTextRun(text: text, boxes: [PdfRowBox(left: b.minX, top: -b.maxY, right: b.maxX, bottom: -b.minY)])
        }
        let text = PdfRows.text(runs)
        return text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? raw : text
    }
}
