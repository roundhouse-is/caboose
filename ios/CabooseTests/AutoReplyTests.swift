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
        r.auto = m["auto"]?.flag == true; r.refs = [s(m, "references")].filter { !$0.isEmpty }; r.place = .inside; r.read = true; r.readAt = Date(timeIntervalSince1970: 1)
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

    @Test func aNoticeThatAProgramSentKeepsItsStepsAndDays() throws {
        for m in list(doc, "notices") {
            let about = Comment(rawValue: s(m, "about"))
            #expect(pairs(m, "kept") == (try entries(m, 2)).map { [$0.kind.rawValue, held($0)] }, about)
            let state = try page([(m, 2)])
            #expect(state.openSteps.map(\.words) == words(m, "open"), about)
            #expect(state.openSteps.first { $0.mail == 2 }?.due ?? "" == s(m, "due"), about)
            #expect(state.promisedAll.map(\.value) == pairs(m, "kept").filter { $0[0] == "deadline" }.map { $0[1] }, about)
            #expect(state.away.map { [$0.words, $0.until?.iso ?? ""] } == pairs(m, "away"), about)
        }
    }

    @Test func aStepThatThePersonCorrectedOrConfirmedIsShown() {
        let mails = [row(1, doc["visit"] ?? .null), row(2, list(doc, "replies")[0])]
        let step = FolderEntry(id: 5, kind: .step, words: "Wait for the stand-in", quote: "please contact standby@quillon.example", mail: 2, at: mails[1].at)
        // The reading said that the reply is about an absence.
        let away = FolderEntry(id: 9, kind: .event, label: FolderEntry.away, words: "HR is away", quote: "I am out of office until 4 January.", mail: 2, at: mails[1].at)
        func cards(_ e: FolderEntry) -> [Int] { FolderState(mails, FolderState.settle([e, away], mails, zone: zone), zone: zone, today: today).stepCards.map(\.id) }
        #expect(cards(step) == [], "as the reply gave it")
        var mine = step; mine.fix = .mine; mine.fixed = step.at; mine.was = "Contact the stand-in"
        #expect(cards(mine) == [5], "corrected")
        var sure = step; sure.confirmed = true; sure.doubt = .compare
        #expect(cards(sure) == [5], "confirmed")
    }

    @Test func aHiddenStepTakesNoPlaceOnThePageBeforeTheFolderIsSettled() {
        let mails = [row(1, doc["visit"] ?? .null), row(2, list(doc, "replies")[0])]
        let theirs = FolderEntry(id: 2, kind: .step, words: "Contact the stand-in", quote: "please contact standby@quillon.example", mail: 2, at: mails[1].at)
        let yours = FolderEntry(id: 1, kind: .step, words: "Come to the office", yours: true, quote: "Come to the office", mail: 1, at: mails[0].at, replaced: 2)
        // The reading said that the reply is about an absence.
        let away = FolderEntry(id: 9, kind: .event, label: FolderEntry.away, words: "HR is away", quote: "I am out of office until 4 January.", mail: 2, at: mails[1].at)
        let state = FolderState(mails, [yours, theirs, away], zone: zone, today: today)
        #expect(state.stepCards.map(\.id) == [1], "the page has its step at once")
        #expect(state.changed(yours) == nil, "the hidden step holds in place of nothing")
    }

    @Test func aStoredFolderWithNoNewMailIsPutRightOnceWhenItIsRead() async throws {
        let store = try Store.temporary(), o = try #require(doc["old"])
        let f = try folder(store, [row(1, doc["visit"] ?? .null), row(2, list(doc, "replies")[0])])
        f.entries = stored(o); f.said = "The others are next."
        try store.context.save()
        let w = work(store, [])
        try await w.read(f.id)
        #expect(f.entries.first { $0.id == 1 }?.replaced == nil, "the visit is open again in the store")
        #expect(f.said != "The others are next.", "the old sentence is taken back")
        #expect(FolderState(f.mails, f.entries, zone: zone, today: today).stepCards.map(\.id) == [1, 2])
        // Nothing differs any more: no new sentence, no question to the model, and nothing is written.
        let kept = f.entries, said = f.said, before = asks.count, turns = f.turns
        try await w.read(f.id)
        #expect(asks.count == before && f.entries == kept && f.said == said && f.turns == turns)
    }

    @Test func aLinkToAHiddenStepGoesWithoutANewSentence() async throws {
        let store = try Store.temporary(), o = try #require(doc["old"])
        let f = try folder(store, [row(1, doc["visit"] ?? .null), row(2, list(doc, "replies")[0])])
        f.entries = stored(o) + [FolderEntry(id: 9, kind: .event, label: FolderEntry.away, words: "HR is away", quote: "I am out of office until 4 January.", mail: 2, at: f.mails[0].at)]
        f.said = "Your first day is on 11 January."
        try store.context.save()
        #expect(FolderState(f.mails, f.entries, zone: zone, today: today).stepCards.map(\.id) == [1], "the page has its step before that")
        try await work(store, []).read(f.id)
        #expect(f.entries.first { $0.id == 1 }?.replaced == nil)
        #expect(f.said == "Your first day is on 11 January." && asks.count == 0, "nothing that the person sees changed")
    }

    @Test func aTicketWithoutADayIsRemindedOfAndAnAbsenceIsNot() async throws {
        let c = try #require(doc["support"]), asked = try #require(c["asked"])
        for r in list(c, "replies") {
            let about = Comment(rawValue: s(r, "about")), store = try Store.temporary()
            var mine = unread(row(1, asked)), answer = unread(row(2, r)); mine.own = true; mine.byPerson = true; answer.byPerson = true
            let f = try folder(store, [mine, answer])
            try await work(store, [asked, r]).read(f.id)
            let state = FolderState(f.mails, f.entries, zone: zone, today: today)
            #expect(state.stepCards.map(\.words) == words(r, "open"), about)
            let remind = FolderRemind(state, FolderTold(), seen: nil, now: Moment(date(s(c, "now")), zone))
            #expect((remind.open(.silence) != nil) == (r["silence"]?.flag == true), about)
            #expect(FolderFollow.answered(f.mails, f.entries)?.id == (r["asks"]?.flag == true ? 2 : nil), about)
        }
    }

    @Test func anInvoiceThatAProgramSentStaysABillToPay() async throws {
        let store = try Store.temporary(), m = try #require(doc["invoice"]), w = work(store, [m]), f = w.startBills(boxes: [1])
        f.mails = [unread(row(f.numbered(), m))]
        try await w.read(f.id)
        let cases = BillCases.of(FolderState(f.mails, f.entries, zone: zone, today: today), zone: zone, today: today)
        #expect(cases.map(\.open) == [true], "nobody paid it")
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
        #expect(state.own() == s(o, "own"))
    }

    final class Asks { var count = 0 }
    let asks = Asks()
    func stored(_ o: JSON) -> [FolderEntry] {
        list(o, "entries").map { x in FolderEntry(id: x["id"]?.count ?? 0, kind: .step, label: s(x, "label"), words: s(x, "words"), yours: s(x, "who") == "person",
            due: s(x, "due"), quote: s(x, "quote"), mail: x["sourceId"]?.count ?? 0, at: date(s(x, "at")), replaced: x["replacedBy"]?.count) }
    }
    /// The model answers a mail with the entries that the shared case gives for it.
    func work(_ store: Store, _ mails: [JSON]) -> FolderWork {
        FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }), model: {
            FolderModel(room: 4_000) { [self] _, user in
                asks.count += 1
                let asked = mails.filter { m in s(m, "text").split(separator: "\n").first { !["Hello,", "Hallo,"].contains($0) }.map { user.contains($0) } == true }
                let all = asked.enumerated().flatMap { i, m in list(m, "entries").map { JSON.object(($0.fields ?? []) + [.init("mail", .string("\(i + 1)"))]) } }
                return JSON.obj(("entries", .array(all))).encoded
            }
        }, now: { [self] in date("2026-12-21T09:00:00+01:00") }, zone: zone, language: "English")
    }
    func folder(_ store: Store, _ mails: [FolderMail]) throws -> Folder {
        let f = Folder(name: "First day", at: date("2026-12-18T09:00:00+01:00"))
        f.state = .kept; store.context.insert(f); f.mails = mails; f.next = 100
        try store.context.save()
        return f
    }
    func unread(_ m: FolderMail) -> FolderMail { var m = m; m.read = false; m.readAt = nil; return m }

    @Test func anAutomaticReplyThatIsReadLeavesTheTurnWithThePerson() async throws {
        let store = try Store.temporary(), visit = try #require(doc["visit"]), reply = try #require(list(doc, "replies").first)
        let f = try folder(store, [unread(row(1, visit)), unread(row(2, reply))])
        try await work(store, [visit, reply]).read(f.id)
        let state = FolderState(f.mails, f.entries, zone: zone, today: today)
        #expect(state.stepCards.map(\.words) == words(reply, "open"))
        #expect(state.own() == s(reply, "own"))
    }

    @Test func aStoredFolderWithAStepOfAnAutomaticReplyIsPutRightWhenALaterMailIsRead() async throws {
        let store = try Store.temporary(), o = try #require(doc["old"]), later = try #require(o["later"])
        let f = try folder(store, [row(1, doc["visit"] ?? .null), row(2, list(doc, "replies")[0]), unread(row(3, later))])
        f.entries = stored(o)
        try store.context.save()
        try await work(store, [later]).read(f.id)
        #expect(f.entries.first { $0.id == 1 }?.replaced == nil, "the visit is no longer replaced by the automatic reply")
        #expect(f.entries.contains { $0.id == 2 }, "the old step stays stored")
        let state = FolderState(f.mails, f.entries, zone: zone, today: today)
        #expect(state.stepCards.map(\.id) == [1, 2], "the person's first, the old one of the others below")
        #expect(state.next?.words == s(o, "next") && state.next?.yours == true)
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
        // The person kept the mail themselves, so only its being automatic decides.
        var auto = row(2, try #require(list(doc, "replies").first)); auto.byPerson = true
        let step = FolderEntry(id: 9, kind: .step, label: "answer", words: "Say yes", yours: true, quote: auto.text, mail: 2, message: nil, at: auto.at, reply: true)
        let read = try entries(list(doc, "replies")[0], 2).enumerated().map { i, e in var e = e; e.id = i + 1; return e }
        #expect(FolderFollow.answered([auto], read) == nil, "no follow-up to somebody who is away")
        #expect(FolderReply.source(FolderState([auto], read + [step], zone: zone, today: today), step) == nil, "an automatic reply asks no reply")
        var ticket = row(4, list(doc, "notices")[1]); ticket.byPerson = true
        var question = try #require(try entries(list(doc, "notices")[1], 4).first { $0.kind == .step }); question.id = 9; question.reply = true
        #expect(FolderReply.source(FolderState([ticket], [question], zone: zone, today: today), question)?.id == 4, "a question of a ticket system can be answered")
        #expect(FolderFollow.answered([ticket], [question])?.id == 4, "and be asked for news")
        var notice = row(5, list(doc, "notices")[0]); notice.byPerson = true
        #expect(FolderFollow.answered([notice])?.id == 5, "a notice that answers nothing can be asked for news")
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
