import Foundation
import Testing
@testable import Caboose

/// The automatic replies of `auto-reply.json`, which the Android app reads too.
@MainActor struct AutoReplyTests {
    let doc: JSON, zone: TimeZone
    init() throws {
        let doc = try vectors("auto-reply")
        let zone = try #require(TimeZone(identifier: doc["zone"]?.text ?? ""))
        self.doc = doc; self.zone = zone
    }
    func s(_ j: JSON, _ k: String) -> String { j[k]?.text ?? "" }
    func list(_ j: JSON, _ k: String) -> [JSON] { j[k]?.items ?? [] }
    func words(_ j: JSON, _ k: String) -> [String] { list(j, k).compactMap(\.text) }
    func pairs(_ j: JSON, _ k: String) -> [[String]] { list(j, k).map { $0.items?.compactMap(\.text) ?? [] } }
    func date(_ t: String) -> Date {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = zone; f.dateFormat = "yyyy-MM-dd'T'HH:mm:ssXXXXX"
        return f.date(from: t) ?? .distantPast
    }
    func held(_ e: FolderEntry) -> String { e.value.isEmpty ? e.words : e.value }

    func row(_ id: Int, _ m: JSON) -> FolderMail {
        var r = FolderMail(id: id, box: 1, uid: id, messageId: s(m, "messageId"), sender: s(m, "from"), name: s(m, "name"), subject: s(m, "subject"), at: date(s(m, "date")), text: s(m, "text"))
        r.auto = m["auto"]?.flag == true; r.place = .inside; r.read = true; r.readAt = Date(timeIntervalSince1970: 1)
        return r
    }
    /// What a model that returns the entries of `m` answered for its one mail.
    func answer(_ m: JSON) -> String {
        JSON.obj(("entries", .array(list(m, "entries").map { e in JSON.object((e.fields ?? []) + [.init("mail", .string("1"))]) }))).encoded
    }
    func entries(_ m: JSON, _ id: Int = 1) throws -> [FolderEntry] {
        try #require(FolderRead.parsed(answer(m), [.init(mail: row(id, m), text: s(m, "text"))], zone: zone))
    }
    /// The visit read, then each of `more` mails read in turn and settled as the folder does it.
    func page(_ more: [(JSON, Int)]) throws -> FolderState {
        var mails = [row(1, doc["visit"] ?? .null)], n = 0
        var kept: [FolderEntry] = []
        for var e in try entries(doc["visit"] ?? .null) { n += 1; e.id = n; kept.append(e) }
        kept = FolderState.settle(kept, mails, zone: zone)
        for (m, id) in more {
            mails.append(row(id, m))
            for var e in try entries(m, id) { n += 1; e.id = n; kept.append(e) }
            kept = FolderState.settle(kept, mails, zone: zone)
        }
        return FolderState(mails, kept, zone: zone)
    }

    @Test func anAutomaticReplyAddsNoStepAndTheVisitStaysThePersonsTurn() throws {
        for r in list(doc, "replies") {
            let about = s(r, "about")
            // Only the absence and the stand-in are kept of it: no step, no promise.
            let kept = try entries(r, 2).map { [$0.kind.rawValue, held($0)] }
            #expect(pairs(r, "kept") == kept, Comment(rawValue: about))
            let state = try page([(r, 2)])
            #expect(state.next?.words == s(r, "next") && state.next?.yours == true, Comment(rawValue: about))
            #expect(state.openSteps.map(\.words) == words(r, "open"), Comment(rawValue: about))
            let timeline = state.timeline.map(\.words)
            for w in words(r, "has") { #expect(timeline.contains(w), "\(about): \(w)") }
            #expect(state.people.contains { $0.value == "standby@quillon.example" }, "the stand-in is a person of the folder")
            #expect(pairs(r, "away") == state.away.map { [$0.words, $0.until?.iso ?? ""] }, Comment(rawValue: about))
            #expect(state.own().hasPrefix("Your turn: "), Comment(rawValue: about))
        }
    }

    @Test func aFolderThatAlreadyHoldsSuchAStepIsPutRightWhenSettledAgain() throws {
        let o = try #require(doc["old"])
        let mails = [row(1, doc["visit"] ?? .null), row(2, list(doc, "replies")[0])]
        let entries = list(o, "entries").map { x in FolderEntry(id: x["id"]?.count ?? 0, kind: .step, label: s(x, "label"), words: s(x, "words"), value: s(x, "value"), yours: s(x, "who") == "person",
            due: s(x, "due"), quote: s(x, "quote"), mail: x["sourceId"]?.count ?? 0, at: date(s(x, "at")), replaced: x["replacedBy"]?.count) }
        let settled = FolderState.settle(entries, mails, zone: zone)
        #expect(settled.first { $0.id == 1 }?.replaced == nil, "the visit is no longer replaced by the automatic reply")
        let state = FolderState(mails, settled, zone: zone)
        #expect(state.next?.words == s(o, "next") && state.next?.yours == true)
        #expect(state.openSteps.map(\.words) == words(o, "open"))
        #expect(!state.stepCards.contains { $0.id == 2 }, "the step of the automatic reply is no card")
    }

    @Test func aRealAnswerFromTheSamePersonStillMovesTheTurn() throws {
        // The automatic reply first, then the real answer of the same sender: only the real one gives a step.
        let real = try #require(doc["real"])
        let mails = [row(1, doc["visit"] ?? .null), row(2, list(doc, "replies")[0]), row(3, real)]
        var kept: [FolderEntry] = [], n = 0
        kept = try entries(doc["visit"] ?? .null)
        for (i, m) in [list(doc, "replies")[0], real].enumerated() {
            for var e in try entries(m, i + 2) { n += 1; e.id = n; kept.append(e) }
            kept = FolderState.settle(kept, Array(mails.prefix(i + 2)), zone: zone)
        }
        let state = FolderState(mails, kept, zone: zone)
        #expect(state.next?.words == s(real, "next") && state.next?.yours == true)
        #expect(state.openSteps.map(\.words) == words(real, "open"))
    }

    @Test func aStepHasAProperWordInTheCard() throws {
        for c in list(doc, "card") {
            let entries = list(c, "entries").map { e in FolderEntry(kind: FolderEntry.Kind(rawValue: s(e, "kind"))!, label: s(e, "label"), words: s(e, "words"), value: s(e, "value"), quote: s(e, "quote"), mail: 1, at: .now) }
            #expect(pairs(c, "rows") == MailCard.of(entries).rows.map { [$0.label, $0.value] }, Comment(rawValue: s(c, "about")))
        }
    }

    @Test func theReaderIsToldWhenAMailIsAnAutomaticReply() {
        let auto = row(2, list(doc, "replies")[0])
        #expect(FolderRead.input("New job", [.init(mail: auto, text: auto.text)], zone: zone).contains("auto=\"true\""))
        #expect(!FolderRead.input("New job", [.init(mail: row(1, doc["visit"] ?? .null), text: s(doc["visit"] ?? .null, "text"))], zone: zone).contains("auto="))
        #expect(FolderRead.entries("English").contains("automatic reply"))
    }
}
