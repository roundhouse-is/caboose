import Foundation
import Testing
@testable import Caboose

/// The automatic replies of `auto-reply.json`, which the Android app reads too.
@MainActor struct AutoReplyTests {
    let doc: JSON, zone: TimeZone, today: Day
    init() throws {
        let doc = try vectors("auto-reply")
        let zone = try #require(TimeZone(identifier: doc["zone"]?.text ?? ""))
        // The mails are of December 2026, so the absence until 4 January 2027 still stands; the real date never decides.
        self.doc = doc; self.zone = zone; self.today = try #require(Day("2026-12-21"))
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
    func with(_ m: JSON, _ key: String, _ value: String) -> JSON { .object((m.fields ?? []).map { $0.key == key ? .init(key, .string(value)) : $0 }) }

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
        return FolderState(mails, kept, zone: zone, today: today)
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
            // The whole line, not only its start: one date, and the event's own words, in whichever language the reply came.
            #expect(state.own() == s(r, "own"), Comment(rawValue: about))
        }
    }

    @Test func aFolderThatAlreadyHoldsSuchAStepIsPutRightWhenSettledAgain() throws {
        let o = try #require(doc["old"])
        let mails = [row(1, doc["visit"] ?? .null), row(2, list(doc, "replies")[0])]
        let entries = list(o, "entries").map { x in FolderEntry(id: x["id"]?.count ?? 0, kind: .step, label: s(x, "label"), words: s(x, "words"), value: s(x, "value"), yours: s(x, "who") == "person",
            due: s(x, "due"), quote: s(x, "quote"), mail: x["sourceId"]?.count ?? 0, at: date(s(x, "at")), replaced: x["replacedBy"]?.count) }
        let settled = FolderState.settle(entries, mails, zone: zone)
        #expect(settled.first { $0.id == 1 }?.replaced == nil, "the visit is no longer replaced by the automatic reply")
        let state = FolderState(mails, settled, zone: zone, today: today)
        #expect(state.next?.words == s(o, "next") && state.next?.yours == true)
        #expect(state.openSteps.map(\.words) == words(o, "open"))
        #expect(!state.stepCards.contains { $0.id == 2 }, "the step of the automatic reply is no card")
        // It stays in storage, hidden from the page, rather than being taken out.
        #expect(settled.contains { $0.id == 2 } && !state.timeline.contains { $0.id == 2 }, "the old step is kept but hidden")
        #expect(state.own() == s(o, "own"))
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
        let state = FolderState(mails, kept, zone: zone, today: today)
        #expect(state.next?.words == s(real, "next") && state.next?.yours == true)
        #expect(state.openSteps.map(\.words) == words(real, "open"))
    }

    @Test func theSamePageWhateverTheOrderOfTheEntries() throws {
        // The both-language reply gives two events of one absence, and the store gives the newest first: the page has to be the same either way.
        let r = try #require(list(doc, "replies").last)
        let mails = [row(1, doc["visit"] ?? .null), row(2, r)]
        var kept = try entries(doc["visit"] ?? .null)
        for e in kept.indices { kept[e].id = e + 1 }
        kept += try entries(r, 2).enumerated().map { i, e in var e = e; e.id = 20 + i; return e }
        // As the folder reads it back: settled, then given in the order of the query, newest first.
        let settled = FolderState.settle(kept, mails, zone: zone)
        let first = FolderState(mails, settled, zone: zone, today: today), backwards = FolderState(mails, settled.reversed(), zone: zone, today: today)
        #expect(first.away.map(\.words) == backwards.away.map(\.words), Comment(rawValue: s(r, "about")))
        #expect(first.own() == backwards.own(), Comment(rawValue: s(r, "about")))
        // The older event of the mail is the one shown, whatever the order it comes in.
        #expect(first.away.first?.words.hasPrefix("HR is away") == true, Comment(rawValue: s(r, "about")))
    }

    @Test func eachPersonAndDayIsItsOwnLineAndAnOldOneIsDropped() throws {
        // Two automatic replies, in English and in German, from two people away until the same day: two lines.
        let en = try #require(list(doc, "replies").first), de = with(with(list(doc, "replies")[1], "from", "it@quillon.example"), "name", "Quillon IT")
        var mails = [row(1, doc["visit"] ?? .null)], kept = FolderState.settle(try entries(doc["visit"] ?? .null), mails, zone: zone)
        for (m, id) in [(en, 2), (de, 3)] {
            mails.append(row(id, m))
            let from = (kept.map(\.id).max() ?? 0) + 1
            kept = FolderState.settle(kept + (try entries(m, id)).enumerated().map { i, e in var e = e; e.id = from + i; return e }, mails, zone: zone)
        }
        let both = FolderState(mails, kept, zone: zone, today: today)
        #expect(both.away.map(\.words) == ["Die Personalabteilung ist bis 4. Januar abwesend", "HR is away until 4 January"], Comment(rawValue: "two people, two lines"))
        // On the day after, an absence whose day has passed is no longer shown.
        #expect(FolderState(mails, kept, zone: zone, today: Day("2027-01-05")!).away.isEmpty, "nothing is away after the day")
        // A later real mail from one sender ends that one's absence, and only that one's.
        mails.append(row(4, try #require(doc["real"])))
        let now = FolderState(mails, kept, zone: zone, today: today).away.map(\.words)
        #expect(!now.contains("HR is away until 4 January"), "a real mail from HR ends its absence")
        #expect(now.contains("Die Personalabteilung ist bis 4. Januar abwesend"), "the other person is still away")
        // An automatic reply says nothing new about it.
        var later = row(3, en); later.at = date("2026-12-20T10:00:00+01:00")
        #expect(FolderState(mails.dropLast() + [later], kept, zone: zone, today: today).away.map(\.words) == both.away.map(\.words), "an automatic reply ends nothing")
    }

    @Test func aStepOfTheOtherSideReplacesOnlyTheSameTaskOrOneThatIsDone() {
        let mails = [row(1, doc["visit"] ?? .null), row(2, list(doc, "replies")[0])], at = mails[0].at
        func step(_ id: Int, _ yours: Bool, _ words: String) -> FolderEntry { FolderEntry(id: id, kind: .step, words: words, yours: yours, quote: words, mail: 1, message: nil, at: at.addingTimeInterval(Double(id))) }
        let older = step(1, true, "Send the photos"), newer = step(2, false, "We received the photos")
        // Without a word of the decision model a newer step of the other side says nothing about the older one.
        #expect(FolderState.settle([older, newer], mails, zone: zone).first { $0.id == 1 }?.replaced == nil)
        #expect(FolderState.settle([older, newer], mails, zone: zone, sameTask: { a, b in a.id == 1 && b.id == 2 }).first { $0.id == 1 }?.replaced == 2, "only when it is the same task")
        // The reverse holds too: the person's newer step takes the other side's only when it is the same task.
        var theirs = newer; theirs.id = 1; var mine = older; mine.id = 2
        #expect(FolderState.settle([theirs, mine], mails, zone: zone).first { $0.id == 1 }?.replaced == nil)
        // A newer step of the same side still takes the place of an older one.
        var same = older; same.id = 2; same.at = older.at.addingTimeInterval(1)
        #expect(FolderState.settle([older, same], mails, zone: zone).first { $0.id == 1 }?.replaced == 2)
    }

    @Test func anAutomaticReplyIsNoAnswerAndNoSourceForAReply() throws {
        let auto = row(2, try #require(list(doc, "replies").first))
        #expect(FolderFollow.answered([auto]) == nil, "no follow-up to an automatic reply")
        let step = FolderEntry(kind: .step, label: "answer", words: "Say yes", yours: true, quote: auto.text, mail: 2, message: nil, at: auto.at, reply: true)
        #expect(FolderReply.source(FolderState([auto], [step], zone: zone, today: today), step) == nil, "an automatic reply asks no reply")
        var real = row(3, try #require(doc["real"])); real.byPerson = true
        #expect(FolderFollow.answered([real])?.id == 3, "a real mail still does")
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
