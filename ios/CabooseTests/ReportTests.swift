import Foundation
import Testing
@testable import Caboose

struct ReportTests {
    private struct Doc: Decodable {
        struct Page: Decodable { let id, name: String; let only: String? }
        struct Shelf: Decodable { let kind, shop, page: String }
        struct Title: Decodable { let title, page: String }
        struct Visit: Decodable { let before: [String], now: String, after: [String] }
        struct Model: Decodable { let given, goes: String }
        struct Secret: Decodable { let id, words, text: String, back, taken: [String] }
        struct Server: Decodable { let kind, model, line: String }
        struct Case: Decodable {
            struct In: Decodable {
                let wish: Bool, words, app, page, server: String
                let onlyWords, picture: Bool?, back: [String]?, answer: String?, attached, most, mostWords: Int?
            }
            let id: String, `in`: In, rows: [[String]], ready: Bool, long: Bool?, subject, mail: String
        }
        let pages: [Page], folders: [Shelf], titles: [Title], visits: [Visit], models: [Model], secrets: [Secret], servers: [Server], reports: [Case]
    }
    private func doc() throws -> Doc {
        final class Here {}
        return try JSONDecoder().decode(Doc.self, from: Data(contentsOf: #require(Bundle(for: Here.self).url(forResource: "reports", withExtension: "json"))))
    }

    @Test func aPageIsOneOfTheFixedNames() throws {
        let d = try doc()
        #expect(ReportPlace.allCases.map { "\($0.id): \($0.rawValue)" } == d.pages.filter { $0.only != "android" }.map { "\($0.id): \($0.name)" })
        for f in d.folders { #expect(ReportPlace(kind: f.kind, shop: f.shop).id == f.page, "\(f)") }
        for t in d.titles { #expect((ReportPlace(rawValue: t.title)?.id ?? "") == t.page, "\(t)") }
    }
    @Test func theLastPagesAreKeptOnceEach() throws {
        for v in try doc().visits {
            let now = try #require(ReportPlace(id: v.now))
            #expect(LastPages.visited(v.before.compactMap(ReportPlace.init(id:)), now).map(\.id) == v.after, "\(v)")
        }
    }
    @Test func theServerIsItsKindAndTheNameOfTheModel() throws {
        for m in try doc().models { #expect(Report.model(m.given) == m.goes) }
        for s in try doc().servers { #expect(Report.server(s.kind, s.model) == s.line) }
    }
    @Test func keysAndPasswordsAreTakenOutUntilPutBack() throws {
        for s in try doc().secrets {
            let got = Report.clean(s.words, back: Set(s.back))
            #expect(got.text == s.text, "\(s.id)")
            #expect(got.taken == s.taken, "\(s.id)")
            #expect(Report.clean(s.words, back: Set(s.back + got.taken)).text == s.words, "\(s.id)")
        }
    }
    @Test func theMailHoldsWhatThePageShowed() throws {
        for c in try doc().reports {
            let i = c.in
            var d = Report(wish: i.wish, words: i.words, onlyWords: i.onlyWords ?? false, back: Set(i.back ?? []), app: i.app, place: ReportPlace(id: i.page), server: i.server,
                           answer: i.answer.map { .init(words: $0, picture: i.picture ?? false, attached: i.attached ?? 0) })
            if let m = i.most { d.most = m }
            if let m = i.mostWords { d.mostWords = m }
            #expect(d.rows.map { [$0.label, $0.value] } == c.rows, "\(c.id)")
            #expect(d.ready == c.ready, "\(c.id)")
            #expect(d.long == (c.long ?? false), "\(c.id)")
            #expect(d.subject == c.subject, "\(c.id)")
            #expect(d.mail == c.mail, "\(c.id)")
        }
    }
    @Test func theMailKeepsEverySign() throws {
        let said = "1 + 1 = 2 & 50%? Größe\nnext #1", d = Report(words: said, onlyWords: true), u = try #require(d.url), c = try #require(URLComponents(url: u, resolvingAgainstBaseURL: false))
        #expect(c.scheme == "mailto" && c.path == "hello@caboose.roundhouse.is")
        #expect(c.queryItems?.map(\.value) == [d.subject, said] && !u.absoluteString.contains("+"))
    }
    @Test func draftsPersistPerTargetUntilSentOrDiscarded() throws {
        let dir = FileManager.default.temporaryDirectory.appending(path: "report-drafts-\(UUID().uuidString)")
        let file = dir.appending(path: "report-drafts.json")
        defer { try? FileManager.default.removeItem(at: dir) }

        let k1 = ReportDrafts.key(entryId: nil)
        let k2 = ReportDrafts.key(entryId: UUID())
        let k3 = ReportDrafts.key(entryId: UUID())
        #expect(k1 == ReportDrafts.general && k1 != k2 && k2 != k3)

        let first = ReportDrafts(file: file)
        #expect(first.load(k1) == nil)
        let general = ReportDraft(wish: true, words: "The Save button does nothing.", onlyWords: true, back: ["Lantern77"], placeId: "bills")
        let answer = ReportDraft(wish: false, words: "Wrong figure.", onlyWords: false, back: [], placeId: "chat")
        first.save(k1, general)
        first.save(k2, answer)
        #expect(FileManager.default.fileExists(atPath: file.path))

        let restarted = ReportDrafts(file: file)
        #expect(restarted.load(k1) == general)
        #expect(restarted.load(k2) == answer)
        #expect(restarted.load(k3) == nil)

        restarted.clear(k1)
        let afterClear = ReportDrafts(file: file)
        #expect(afterClear.load(k1) == nil)
        #expect(afterClear.load(k2) == answer)

        afterClear.save(k2, ReportDraft(placeId: "chat"))
        #expect(!FileManager.default.fileExists(atPath: file.path))
        #expect(ReportDrafts(file: file).load(k2) == nil)

        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        try Data("{not json".utf8).write(to: file)
        let recovered = ReportDrafts(file: file)
        #expect(recovered.load(k1) == nil)
        recovered.save(k1, answer)
        #expect(ReportDrafts(file: file).load(k1) == answer)
    }
}
