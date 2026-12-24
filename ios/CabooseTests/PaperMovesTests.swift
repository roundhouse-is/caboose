import Foundation
import Testing
import UIKit
@testable import Caboose

/// The cases of paper-moves.json, which the Android app runs too: the words, the facts and the marks of a paper follow its file, whatever way
/// its rows go.
@MainActor struct PaperMovesTests {
    private final class NoBox: MailBackend, @unchecked Sendable {
        func list(all: Bool, _ c: String, _ limit: Int) async throws -> [Mail] { [] }
        func get(all: Bool, _ uid: Int) async throws -> Mail? { nil }
        func file(all: Bool, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data? { nil }
        func saveDraft(_ raw: Data) async throws {}
        func send(_ to: [String], _ raw: Data) async throws {}
    }

    @MainActor private final class Case {
        let doc: JSON, c: JSON, store: Store, here: Folder, other: Folder
        var asked = 0, clock = 5_000.0
        var whileAsked: (() async throws -> Void)?, whileLooked: (() async throws -> Void)?
        var old: [FolderMail] = [], mails: [Int: Int] = [:], papers: [Int: Int] = [:], file: PaperFile?, moved: FolderMoveReceipt?
        let zone = TimeZone(identifier: "UTC")!

        /// A file that is no picture is not looked at.
        private static let picture = UIGraphicsImageRenderer(size: CGSize(width: 200, height: 280)).image { UIColor.white.setFill(); $0.fill(CGRect(x: 0, y: 0, width: 200, height: 280)) }.jpegData(compressionQuality: 0.9)!

        init(_ doc: JSON, _ c: JSON) throws {
            self.doc = doc; self.c = c
            store = try Store.temporary()
            here = Folder(name: "Repair", at: .now); other = Folder(name: "Other", at: .now)
            for f in [here, other] { f.state = .kept; f.said = Folder.none; store.context.insert(f); store.number(f) }
            let first = mail(1), kept = try FolderFiles.put(store, Self.picture, "image/jpeg", complete: false)
            file = kept
            var row = FolderPapers.of(first, "claim.jpg", kept, nil, now: Date(timeIntervalSince1970: 0))
            row.id = here.numbered(); here.mails += [row]; papers[1] = row.id
            if c["late"]?.flag != true { copy(kept) }
        }
        func lines(_ key: String) -> String { (doc[key]?.items ?? []).compactMap(\.text).joined(separator: "\n") }
        private func tick() -> Date { clock += 1; return Date(timeIntervalSince1970: clock) }
        private func mail(_ n: Int) -> FolderMail {
            var m = FolderMail()
            m.id = here.numbered(); m.box = 1; m.uid = n; m.messageId = "<claim-\(n)@example>"; m.sender = "office\(n)@example.test"; m.name = "Office \(n)"
            m.subject = "Mail \(n)"; m.at = Date(timeIntervalSince1970: Double(n)); m.text = "The paper is attached."; m.place = .inside
            m.read = true; m.readAt = m.at; m.filed = m.at
            here.mails += [m]; mails[n] = m.id
            return m
        }
        private func copy(_ file: PaperFile) {
            var row = FolderPapers.twin(mail(2), "claim.jpg", file, now: tick())
            row.id = here.numbered(); here.mails += [row]; papers[2] = row.id
        }
        private func answer(_ input: String) async throws -> String {
            guard input.contains("KL-4471902") else { return "{}" }
            asked += 1
            var said: [JSON] = []
            for e in doc["entries"]?.items ?? [] {
                guard let kind = e["kind"], let words = e["words"], let quote = e["quote"], input.contains(quote.text ?? "-") else { continue }
                said.append(.obj(("mail", .string("1")), ("kind", kind), ("words", words), ("quote", quote)))
            }
            if let run = whileAsked { whileAsked = nil; try await run() }
            return JSON.obj(("entries", .array(said))).encoded
        }
        private var work: FolderWork {
            FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in NoBox() }),
                       model: { FolderModel(room: 5_000) { _, user in try await self.answer(user) } }, now: { self.tick() }, zone: zone, language: "English")
        }
        private func words() async throws {
            let id = here.id
            while let p = here.mails.first(where: { $0.isPaper && $0.place == .inside && $0.filed == nil }) {
                var w = work
                let lines = lines("words").components(separatedBy: "\n")
                w.look = { { _ in
                    await self.looked()
                    return .stated(PhotoLook.Look(kind: PhotoLook.paper, sentence: "", lines: lines))
                } }
                guard await w.readOnePaper(id, paperId: p.id) || here.mails.first(where: { $0.id == p.id })?.filed != nil else { Issue.record("\(c["name"]?.text ?? ""): the words were not read"); return }
            }
        }
        private func looked() async { if let run = whileLooked { whileLooked = nil; do { try await run() } catch { Issue.record(error) } } }
        private func fact(_ i: Int) throws -> FolderEntry { let w = doc["entries"]?.items?[i]["words"]?.text; return try #require(here.entries.first { $0.words == w }) }

        func step(_ s: String) async throws {
            let n = s.last?.wholeNumberValue ?? 0
            func after(_ p: String) -> String { String(s.dropFirst(p.count)) }
            switch s {
            case _ where s.hasPrefix("facts while "): whileAsked = { try await self.step(after("facts while ")) }; try await work.read(here.id)
            case _ where s.hasPrefix("words while "): whileLooked = { try await self.step(after("words while ")) }; try await words()
            case "words": try await words()
            case "new words":
                let m = FolderPapers.speaker(try #require(here.mails.first { $0.id == papers[1] }), here.mails), at = tick()
                here.mails = here.mails.map { o in
                    guard o.id == m.id else { return o }
                    var o = o; o.text = lines("newWords"); o.filed = at; o.lookedAt = at; o.read = false; o.readAt = nil; o.termsAt = .distantPast
                    return o
                }
            case "facts": try await work.read(here.id)
            case "facts elsewhere": try await work.read(other.id)
            case "correct": var e = try fact(0); e.words = doc["corrected"]?.text ?? ""; await work.correct(here, e)
            case "remove": await work.takeOut(here, try fact(1).id)
            case _ where s.hasPrefix("again"): work.readAgain(here.id, try #require(papers[n]))
            case _ where s.hasPrefix("paper out"): old = work.decide(here, try #require(papers[n]), belongs: false)
            case _ where s.hasPrefix("out"): old = work.decide(here, try #require(mails[n]), belongs: false)
            case _ where s.hasPrefix("keep"): work.decide(here, try #require(mails[n]), belongs: true)
            case _ where s.hasPrefix("move"): moved = try #require(work.move(from: here, mails: [try #require(mails[n])], to: other))
            case "undo move": work.undoMove(try #require(moved))
            case "delete elsewhere": store.context.delete(other); try store.context.save(); FolderFiles.tidy(store)
            case "undo": await work.undo(here, mails: old)
            case "leave": work.leftPapers(here)
            case "copy": copy(try #require(file))
            default: Issue.record("no step \(s)")
            }
        }

        func check() {
            let name = c["name"]?.text ?? ""
            func want(_ key: String) -> [String] { (c[key]?.items ?? []).compactMap(\.text).sorted() }
            func shown(_ f: Folder) -> [String] { FolderState(f.mails, f.entries, zone: zone).given.filter { !$0.gone }.map(\.words).sorted() }
            let deleted = c["do"]?.items?.contains { $0.text == "delete elsewhere" } == true
            #expect(shown(here) == want("facts"), "\(name)"); #expect(deleted || shown(other) == want("elsewhere"), "\(name): elsewhere")
            #expect(asked == c["asked"]?.count, "\(name): read for facts")
            if let n = c["files"]?.count {
                FolderFiles.tidy(store)
                #expect((try? FileManager.default.contentsOfDirectory(atPath: FolderFiles.folder(store).path))?.count == n, "\(name): files on the phone")
            }
            for f in deleted ? [here] : [here, other] {
                #expect(!FolderState(f.mails, f.entries, zone: zone).given.contains { $0.doubt == .compare }, "\(name): every sentence is in the paper")
                let inside = FolderState(f.mails, [], zone: zone).papers
                #expect(inside.allSatisfy { FolderPapers.words($0, f.mails).hasPrefix("Dear customer") }, "\(name): the paper has its words")
                #expect(inside.allSatisfy { p in p.file.map { FileManager.default.fileExists(atPath: FolderFiles.url(store, $0).path) } == true }, "\(name): the paper can be opened")
                #expect(inside.count { !$0.text.isBlank } <= 1, "\(name): one row has them")
                #expect(!f.mails.contains { $0.place == .inside && !$0.read }, "\(name): nothing is left to read")
            }
        }
    }

    @Test func thePaperKeepsItsWordsAndFactsWhateverWayItsRowsGo() async throws {
        let doc = try vectors("paper-moves")
        for c in try #require(doc["cases"]?.items) {
            let one = try Case(doc, c)
            for s in c["do"]?.items ?? [] { try await one.step(s.text ?? "") }
            one.check()
        }
    }

    /// What an earlier version left: the first mail is out with the words and the facts, and the copy that stayed has none.
    @Test func aFolderOfAnEarlierVersionGetsItsFactsBack() async throws {
        let doc = try vectors("paper-moves"), one = try Case(doc, try #require(doc["cases"]?.items?.first))
        try await one.step("words"); try await one.step("facts")
        one.here.mails = one.here.mails.map { m in var m = m; if m.id == one.mails[1] || m.id == one.papers[1] { m.place = .out; m.byPerson = true }; return m }
        try await one.step("facts")
        let copy = try #require(one.here.mails.first { $0.id == one.papers[2] })
        #expect(copy.text.hasPrefix("Dear customer"), "the words are on the copy")
        #expect(one.here.entries.count { $0.mail == copy.id } == 2, "and the facts")
        #expect(one.asked == 1, "without reading them again")
    }
}
