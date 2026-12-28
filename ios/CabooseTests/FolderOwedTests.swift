import Foundation
import Testing
@testable import Caboose

/// Whether the others still owe something, and Not needed, see folder-owed.json, which Android reads too.
@MainActor struct FolderOwedTests {
    private final class Here {}
    private struct Doc: Decodable {
        struct Yes: Decodable { let odds: [String: Double]?, yes: Bool? }
        struct Handed: Decodable { let about: String, own: Bool, asks: Bool?, yours: Bool }
        struct Mail: Decodable { let id: Int, at: String, text: String, own: Bool }
        struct Entry: Decodable { let kind: String, who: String?, label: String?, words: String, quote: String, mail: Int?, at: String?, said: Bool?, due: String? }
        struct Told: Decodable { let mail: Int, yes: Bool?, from: String?, since: String? }
        struct Silence: Decodable { let about: String, now: String, mails: [Mail], entries: [Entry], owed: Told?, unneeded: String?, asks: Bool, quiet: String? }
        struct Turn: Decodable { let about: String, now: String, mails: [Mail], entries: [Entry], owed: Told?, next: String?, own: String? }
        struct Free: Decodable { let today: String, taken: [String], day: String }
        struct Said: Decodable { let about: String, odds: [String: Double]?, mails: [String: Double], yes: Bool?, adverts: [Int] }
        struct Number: Decodable { let about: String, entries: [[String]], mine: Bool?, subject: String?; let `case`: String? }
        struct Shape: Decodable {
            struct Want: Decodable { struct One: Decodable { let number: Int, from: String, day: String, subject: String, text: String }; let matter: String, today: String, mails: [One], told: [Words]
                struct Words: Decodable { let day: String, words: String }
                enum CodingKeys: String, CodingKey { case matter, today, mails, told = "the person said" }
            }
            let matter: String, today: String, day: String, want: Want
        }
        let yes: [Yes], handed: [Handed], silence: [Silence], turn: [Turn], free: [Free], said: [Said], numbers: [Number], state: Shape
    }
    private let zone = TimeZone(identifier: "Europe/Zurich")!
    private let doc: Doc
    init() throws {
        let at = try #require(Bundle(for: Here.self).url(forResource: "folder-owed", withExtension: "json"))
        doc = try JSONDecoder().decode(Doc.self, from: Data(contentsOf: at))
    }
    private func at(_ s: String) -> Date {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = zone; f.dateFormat = "yyyy-MM-dd'T'HH:mm"
        return f.date(from: s)!
    }
    private func mail(_ id: Int, _ at: Date, _ text: String, own: Bool = false, subject: String = "Rental") -> FolderMail {
        var m = FolderMail(id: id, box: 1, uid: id, messageId: "<\(id)@cars.example>", sender: own ? "me@post.example" : "desk@cars.example", name: own ? "" : "Quill Cars", subject: subject, at: at, text: text)
        m.place = .inside; m.own = own; m.read = true; m.readAt = at
        return m
    }

    @Test func theOddsSayWhetherSomethingIsOwed() { for c in doc.yes { #expect(FolderOwed.yes(c.odds) == c.yes) } }

    @Test func whatThePersonAsksOfTheOthersIsNoStepOfThePerson() async {
        for c in doc.handed {
            var e = FolderEntry(id: 1, kind: .step, label: "", words: "Send the quote", value: "", quote: "Could you send me a quote?", mail: 1, at: at("2026-12-01T10:00")); e.yours = true
            let got = await FolderOwed.handed([e], [mail(1, e.at, "", own: c.own)]) { _ in c.asks }
            #expect(got.map(\.yours) == [c.yours], "\(c.about)")
        }
    }

    private func owed(_ t: Doc.Told?) -> Owed? { t.map { Owed(mail: $0.mail, yes: $0.yes, from: $0.from, since: $0.since.map(at)) } }
    private func state(_ mails: [Doc.Mail], _ entries: [Doc.Entry], _ now: String, _ owed: Owed? = nil) -> FolderState {
        let mails = mails.map { mail($0.id, at($0.at), $0.text, own: $0.own) }
        let all = entries.enumerated().map { i, e in
            let from = e.mail.flatMap { id in mails.first { $0.id == id } }
            var x = FolderEntry(id: i + 1, kind: .init(rawValue: e.kind)!, label: e.label ?? "", words: e.words, value: "", quote: e.quote, mail: from?.id ?? 0, at: from?.at ?? at(e.at!))
            x.yours = e.who == "person"; x.due = e.due ?? ""
            if e.said == true { x.message = UUID() }
            return x
        }
        return FolderState(mails, all, zone: zone, today: Day(at(now), zone), owed: owed)
    }

    @Test func newsAreAskedForOnlyWhileSomethingIsOwed() {
        for c in doc.silence {
            var told = FolderTold()
            told.owed = owed(c.owed); told.unneeded = c.unneeded.map(at)
            let r = FolderRemind(state(c.mails, c.entries, c.now), told, seen: nil, now: Moment(at(c.now), zone))
            #expect((r.open(.silence) != nil) == c.asks, "\(c.about)")
            if let quiet = c.quiet { #expect(r.quiet == quiet, "\(c.about)") }
        }
    }

    @Test func thePageWaitsForNobodyWhoOwesNothing() {
        for c in doc.turn {
            let s = state(c.mails, c.entries, c.now, owed(c.owed))
            #expect(s.next?.words == c.next, "\(c.about)")
            if let own = c.own { #expect(s.own(at(c.now)) == own, "\(c.about)") }
        }
    }

    @Test func anAnswerNamesTheAdvertsAndOldFoldersAskOneADay() {
        for c in doc.said { #expect(FolderOwed.said(odds: c.odds) { c.mails[$0] } == c.yes.map { FolderOwed.Said(yes: $0, adverts: Set(c.adverts)) }, "\(c.about)") }
        for c in doc.free { #expect(FolderOwed.free(Day(c.today)!, Set(c.taken)).iso == c.day) }
    }

    @Test func aMailNamesOnlyWhatLooksLikeANumber() {
        for c in doc.numbers {
            let l = c.entries.enumerated().map { i, e in var x = FolderEntry(id: i + 1, kind: .number, label: e[0], words: "Number", value: e[1], quote: e[1], mail: 1, at: at("2026-12-01T10:00")); if c.mine == true { x.fix = .mine }; return x }
            #expect(FolderFollow.number(FolderState([mail(1, at("2026-12-01T10:00"), "", subject: c.subject ?? "")], l, zone: zone)) == c.case, "\(c.about)")
        }
    }

    @Test func theQuestionHoldsTheMailsAndTheDay() {
        let c = doc.state, day = at("\(c.day)T10:00")
        let l = [mail(1, day, "We will release your deposit of 300 EUR.", subject: "Thank you"), mail(2, day.addingTimeInterval(1), "Thanks. When?", own: true, subject: "Re: Thank you")]
        let want: JSON = .obj(("matter", .string(c.want.matter)), ("today", .string(c.want.today)),
                              ("mails", .array(c.want.mails.map { .obj(("number", .int($0.number)), ("from", .string($0.from)), ("day", .string($0.day)), ("subject", .string($0.subject)), ("text", .string($0.text))) })),
                              ("the person said", .array(c.want.told.map { .obj(("day", .string($0.day)), ("words", .string($0.words))) })))
        let did = FolderEntry(id: 1, kind: .event, label: "", words: "Done: Bring the car back", value: "", quote: "", mail: 0, at: day)
        #expect(FolderOwed.state(c.matter, Day(c.today)!, l, [did]) { Day($0, zone) } == want)
    }

    // MARK: With a folder

    private final class Model { var time = Date.distantPast, says: Bool? = false, adverts: Set<Int> = [], asked: [JSON] = [] }
    private final class NothingBox: MailBackend, @unchecked Sendable {
        func list(all: Bool, _ c: String, _ limit: Int) async throws -> [Mail] { [] }
        func get(all: Bool, _ uid: Int) async throws -> Mail? { nil }
        func file(all: Bool, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data? { nil }
        func saveDraft(_ raw: Data) async throws {}
        func send(_ to: [String], _ raw: Data) async throws {}
    }
    private func work(_ store: Store, _ model: Model) -> FolderWork {
        let desk = MailDesk(boxes: { [] }, works: { _ in true }, found: FoundAddresses(), open: { _ in NothingBox() })
        var w = FolderWork(store: store, mail: desk, model: { FolderModel(room: 8_000) { _, _ in "{\"entries\":[]}" } }, now: { model.time }, zone: zone, language: "English")
        w.owes = { model.asked.append($0); return model.says.map { FolderOwed.Said(yes: $0, adverts: model.adverts) } }
        return w
    }
    private func folder(_ store: Store) -> Folder {
        let f = Folder(name: "Rental car", at: Date(milliseconds: 1)); f.state = .kept; f.said = Folder.none
        store.context.insert(f); store.number(f)
        while f.numbered() < 100 {}
        try? store.context.save()
        return f
    }
    private func came(_ f: Folder, _ id: Int, _ at: String, _ text: String, read: Bool = false) { var m = mail(id, self.at(at), text); m.read = read; if !read { m.readAt = nil }; f.mails += [m] }
    private func asks(_ w: FolderWork, _ f: Folder) -> Bool { w.remind(f).open(.silence) != nil }

    @Test func eachNewestMailIsAskedAboutOnce() async throws {
        let store = try Store.temporary(), model = Model(), w = work(store, model), f = folder(store)
        model.time = at("2026-12-20T12:00"); model.says = true
        came(f, 2, "2026-12-19T10:00", "We will release your deposit."); model.says = nil
        try await w.read(f.id); #expect(model.asked.count == 1); model.says = true
        try await w.read(f.id); #expect(model.asked.count == 2, "without an answer it waits")
        try await w.read(f.id); #expect(model.asked.count == 2)
        model.time = at("2026-12-28T10:00"); #expect(asks(w, f))
    }

    @Test func notNeededHoldsUntilTheyOweSomethingNewAndUndoBringsItBack() async throws {
        let store = try Store.temporary(), model = Model(), w = work(store, model), f = folder(store)
        model.time = at("2026-12-20T12:00"); model.says = true
        came(f, 1, "2026-12-19T10:00", "We will release your deposit.")
        try await w.read(f.id); model.time = at("2026-12-28T10:00"); #expect(asks(w, f))
        let undo = w.notNeeded(f); #expect(!asks(w, f)); undo(); #expect(asks(w, f)); _ = w.notNeeded(f)
        #expect(FolderTold(f.told.text) == f.told, "it is kept")
        came(f, 2, "2026-12-28T09:00", "Six new cars. Book now."); model.says = false
        try await w.read(f.id)
        if case .array(let l)? = model.asked.last?["mails"] { #expect(l.count == 1, "only what came since is looked at") } else { Issue.record("no mails") }
        model.time = at("2027-01-08T10:00"); #expect(!asks(w, f))
        came(f, 3, "2027-01-08T09:00", "We found a scratch and will let you know."); model.says = true
        try await w.read(f.id); model.time = at("2027-01-16T10:00"); #expect(asks(w, f))
    }

    @Test func foldersOfBeforeThatWaitAskOneADayAndOneSilentForOverAYearNever() async throws {
        let store = try Store.temporary(), model = Model(), w = work(store, model)
        model.time = at("2026-12-20T12:00"); model.says = true
        var l: [Folder] = []
        for (i, day) in ["2026-10-01T10:00", "2026-10-02T10:00", "2026-10-03T10:00", "2025-10-01T10:00"].enumerated() {
            let f = folder(store); came(f, 10 + i, day, "We will let you know.", read: true); try await w.read(f.id); l.append(f)
        }
        func on(_ day: String) -> [Bool] { model.time = at("\(day)T10:00"); return l.map { asks(w, $0) } }
        #expect(model.asked.count == 3)
        #expect(on("2026-12-20") == [true, false, false, false]); #expect(on("2026-12-21") == [true, true, false, false]); #expect(on("2026-12-22") == [true, true, true, false])
        for f in l { try await w.read(f.id) }
        #expect(model.asked.count == 3, "once")
    }

    @Test func whatThePersonDidIsAskedAboutOnceMoreAndAnAdvertKeepsTheWait() async throws {
        let store = try Store.temporary(), model = Model(), w = work(store, model), f = folder(store)
        model.time = at("2026-12-20T12:00"); model.says = false
        came(f, 1, "2026-12-10T10:00", "Send us photos. Then we decide."); try await w.read(f.id)
        f.entries += [FolderEntry(id: f.numbered(), kind: .event, label: FolderEntry.done, words: "Done: Send the photos", quote: "Done", mail: 0, message: UUID(), at: at("2026-12-11T10:00"), fix: .mine)]
        model.says = true; try await w.read(f.id); try await w.read(f.id)
        #expect(model.asked.count == 2); #expect(model.asked.last?["the person said"]?.items?.count == 1)
        came(f, 2, "2026-12-19T10:00", "Six new cars. Book now."); model.adverts = [2]; try await w.read(f.id)
        #expect(f.told.owed?.since == at("2026-12-10T10:00")); #expect(asks(w, f))
        #expect(FolderTold(f.told.text) == f.told, "it is kept")
    }
}
