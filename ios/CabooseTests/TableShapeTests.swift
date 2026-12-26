import Foundation
import Testing
@testable import Caboose

/// The rules of `tables.json`, which the Android app runs too.
@MainActor struct TableShapeTests {
    private let all: JSON
    init() throws { all = try vectors("tables") }
    private func cases(_ k: String) throws -> [JSON] { try #require(all[k]?.items) }
    private func table(_ md: JSON?) throws -> (cols: [String], rows: [[String]]) {
        guard case .table(let cols, let rows, _)? = Markdown.blocks(md?.text ?? "").first else { throw CocoaError(.coderInvalidValue) }
        return (cols, rows)
    }
    private func cell(_ s: String) -> TableShape.Cell { TableShape.cell(TableShape.plain(s)) { CGFloat($1 - $0) } }
    private func fit(_ cols: [String], _ rows: [[String]]) -> TableShape.Fit { TableShape.Fit(cols.map(cell), rows.map { $0.map(cell) }, numbers: TableShape.numeric(rows), digit: 1, gap: 2) }

    @Test func aNumberMayCarryItsSign() throws {
        for n in try cases("numbers") { #expect(TableShape.numeric([[n.text ?? ""]]) == [0], "\(n.text ?? "")") }
        for w in try cases("words") { #expect(TableShape.numeric([[w.text ?? ""]]).isEmpty, "\(w.text ?? "")") }
    }
    @Test func theWidthDecides() throws {
        for c in try cases("shapes") {
            let t = try table(c["table"]), f = fit(t.cols, t.rows)
            for w in try #require(c["want"]?.fields) {
                let big = w.key.hasSuffix("+"), at = try #require(Double(big ? String(w.key.dropLast()) : w.key))
                #expect(f.shape(at, big: big).rawValue == w.value.text, "\(c["name"]?.text ?? ""), \(w.key)")
            }
        }
    }
    @Test func aTableThatIsWrittenBecomesAListOnceAndStaysOne() throws {
        for c in try cases("shapes") {
            let t = try table(c["table"]), steps = (0...t.rows.count).map { fit(t.cols, Array(t.rows.prefix($0))) }
            for width in 10...90 { for big in [false, true] {
                let seen = steps.map { $0.shape(CGFloat(width), big: big) }
                #expect(seen == seen.sorted(), "\(c["name"]?.text ?? ""), \(width)")
            } }
        }
    }
    @Test func theColumnsFillTheWidthAndNoCellTakesThreeLines() throws {
        for c in try cases("shapes") {
            let t = try table(c["table"]), f = fit(t.cols, t.rows)
            for width in 10...90 where t.cols.count > 1 && f.shape(CGFloat(width), big: false) == .table {
                let w = f.widths(CGFloat(width))
                #expect(w.reduce(0, +) + 2 * CGFloat(w.count - 1) <= CGFloat(width) + 0.01, "\(c["name"]?.text ?? ""), \(width)")
                #expect(([t.cols] + t.rows).allSatisfy { r in r.indices.allSatisfy { cell(r[$0]).need <= w[$0] + 0.01 } }, "\(c["name"]?.text ?? ""), \(width)")
            }
        }
    }
    @Test func onlyLongTextWraps() throws {
        for c in try cases("widths") {
            let t = try table(c["table"]), w = fit(t.cols, t.rows).widths(CGFloat(c["width"]?.count ?? 0))
            #expect(w == c["want"]?.items?.map { CGFloat($0.count ?? 0) }, "\(c["name"]?.text ?? "")")
        }
    }
    @Test func aListHasATitleAPriceAndTheRest() throws {
        for c in try cases("lists") {
            let t = try table(c["table"]), roles = TableShape.Roles(t.cols, t.rows), name = Comment(rawValue: c["name"]?.text ?? "")
            #expect(roles.title == c["title"]?.count ?? 0, name)
            #expect(roles.above == c["above"]?.items?.map(\.text) ?? t.rows.map { _ in nil }, name)
            #expect(roles.lead == c["lead"]?.count, name)
            #expect(t.rows.map { roles.rest($0) } == c["rest"]?.items?.map { $0.items?.compactMap(\.count) ?? [] }, name)
            #expect(roles.marked == Set(c["marked"]?.items?.compactMap(\.count) ?? []), name)
            #expect(t.rows.map(TableShape.link) == c["links"]?.items?.map(\.text), name)
            #expect(t.rows.indices.map { TableShape.said(t.cols.map(TableShape.plain), t.rows[$0].map(TableShape.plain), title: roles.title, above: roles.above[$0]) } == c["said"]?.items?.map { $0.text ?? "" }, name)
        }
    }
    @Test func aRowIsShownOnceItIsWhole() throws { for c in try cases("live") { #expect(TableShape.settled(c["text"]?.text ?? "", ended: c["ended"]?.flag ?? false) == c["shown"]?.text) } }
    /// Each word of an answer draws its tables again, so a long one is measured once.
    @Test func aLongTableIsMeasuredOnce() {
        let rows = (0..<2_100).map { [[Span(text: "Row \($0)")], [Span(text: "Value \($0)")]] }
        _ = TableRuler.fit([[Span(text: "Name")], [Span(text: "Value")]], rows, [], 15)
        #expect(TableRuler.known.count >= 4_202)
    }
    /// The letters that are measured are those that are drawn.
    @Test func theRulerKnowsBoldAndCode() {
        func whole(_ s: String, strong: Bool = false) -> CGFloat { TableRuler.cell(Markdown.spans(s), 15, strong).whole }
        #expect(whole("**Harbour**") > whole("Harbour"))
        #expect(whole("Harbour", strong: true) == whole("**Harbour**"))
        // All letters of code are as wide as each other.
        #expect(whole("`illi`") == whole("`MMMM`") && whole("illi") < whole("MMMM"))
    }
}
