import Foundation
import Testing
@testable import Caboose

/// A folder that holds a bill, as the cases under `folders` in bills.json say. The same as `FolderBillTest` of the Android app.
@MainActor struct FolderBillTests {
    private func entry(_ o: JSON, paper: Int, at: Date) -> FolderEntry {
        var e = FolderEntry(kind: FolderEntry.Kind(rawValue: o["kind"]?.text ?? "") ?? .event, label: o["label"]?.text ?? "", words: o["words"]?.text ?? "", quote: o["quote"]?.text ?? "", mail: paper, at: at)
        e.value = o["value"]?.text ?? ""; e.due = o["due"]?.text ?? ""; e.yours = o["who"]?.text == "person"
        return e
    }
    private func made(_ change: (inout FolderMail) -> Void) -> FolderMail { var m = FolderMail(); change(&m); return m }
    private func shown(_ e: FolderEntry) -> [String] { [e.kind.rawValue, e.label, e.yours ? "person" : "", e.words, e.value, e.due, e.quote] }

    @Test func aFolderThatHoldsABillIsDrawnForABill() throws {
        let cases = try #require(try vectors("bills")["folders"]?.items)
        #expect(!cases.isEmpty)
        let at = Date(milliseconds: 1_000)
        for c in cases {
            let id = c["id"]?.text ?? "", x = try #require(c["expect"]), today = try #require(Day(c["today"]?.text ?? ""))
            let boxes: Set<Int> = c["boxes"]?.flag == true ? [1] : []
            let sheets: [JSON] = c["papers"]?.items ?? []
            let papers = sheets.enumerated().map { i, p in
                made { $0.id = i + 1; $0.subject = "Scan"; $0.at = at; $0.text = (p["lines"]?.items ?? []).compactMap(\.text).joined(separator: "\n"); $0.place = .inside; $0.read = true; $0.paper = p["added"]?.flag == true ? .camera : .mail; $0.part = p["added"]?.flag == true ? nil : 9 }
            }
            let mails = (0..<Int(c["mails"]?.double ?? 0)).map { i in made { $0.id = 50 + i; $0.box = 1; $0.uid = i + 1; $0.sender = "office@example.org"; $0.subject = "Repair"; $0.at = Date(milliseconds: 500); $0.text = "Hello"; $0.place = .inside; $0.read = true } }
            let model = (c["model"]?.items ?? []).map { entry($0, paper: 1, at: at) }
            let kept = FolderBill.merge(papers[0], model, FolderBill.read(papers[0].text, today: today)).enumerated().map { i, e in var e = e; e.id = 200 + i; return e }
            let state = FolderState(papers + mails, kept)
            let folder = try #require(c["folder"])
            #expect(kept.map(shown) == (x["entries"]?.items ?? []).map { shown(entry($0, paper: 1, at: at)) }, "\(id): entries")
            #expect(FolderBill.name(name: folder["name"]?.text ?? "", given: folder["given"]?.text ?? "", boxes: boxes, papers + mails, kept) == x["name"]?.text, "\(id): name")
            #expect(FolderBill.line(boxes: boxes, said: folder["said"]?.text ?? "", state, today: today) == x["line"]?.text, "\(id): line")
            #expect(FolderBill.page(boxes: boxes, said: folder["said"]?.text ?? "", state, today: today) == x["page"]?.text, "\(id): page")
            #expect(FolderBill.readsMail(boxes: boxes, papers + mails) == x["mailLine"]?.flag, "\(id): mail line")
            #expect(ManyWords.key(state.numbers).map(\.value) == (x["key"]?.items ?? []).compactMap(\.text), "\(id): key")
        }
    }
}
