import Foundation
import Testing
import UserNotifications
@testable import Caboose

/// What a folder says by itself, and the mail that asks for news: the reminders and the follow-up of folders.json.
extension FolderTests {
    private var cases: JSON { doc["reminders"] ?? .null }
    private var good: String { s(list(doc["followup"] ?? .null, "cases")[0], "text") }
    private func at(_ t: String) throws -> Moment { try #require(Moment(t)) }
    private func day(_ f: Following, _ t: String) throws { f.time = try at(t).date(zone) }

    /// The folder as the case `c` has it.
    private func state(_ c: JSON) throws -> FolderState {
        let every = all + list(cases, "mails"), came = words(c, "came"), waits = words(c, "waits"), kept = date("2027-01-01T12:00:00+01:00")
        let mails = every.enumerated().compactMap { i, m -> FolderMail? in
            let late = date(s(m, "date")) + 600
            if came.contains(s(m, "id")) { return row(i + 1, m) { $0.place = waits.contains(s(m, "id")) ? .waits : .inside; $0.found = late; $0.read = true; $0.readAt = late } }
            return i < ten.count && s(m, "place") == "in" ? row(i + 1, m) { $0.place = .inside; $0.read = true; $0.readAt = kept } : nil
        }
        var l: [FolderEntry] = [], n = 0
        for m in mails.filter({ $0.place == .inside }).sorted(by: { $0.at < $1.at }) { l = FolderState.settle(l + (try entries(m.id, every[m.id - 1]).map { e in n += 1; var e = e; e.id = n; return e }), mails, zone: zone) { a, b in c["same"] == nil ? nil : a.words == b.words } }
        return FolderState(mails, FolderState.settle(FolderTests.claimDone(mails, l), mails, zone: zone) { a, b in c["same"] == nil ? nil : a.words == b.words }, zone: zone)
    }
    private func seen(_ c: JSON) throws -> Date { try at(s(c, "seen").isEmpty ? "2027-01-01T12:00" : s(c, "seen")).date(zone) }

    @Test func eachReminderComesInItsTimeAndWords() throws {
        for c in list(cases, "cases") {
            let about = Comment(rawValue: s(c, "about")), s = try state(c), now = try at(self.s(c, "at")), seen = try seen(c)
            // The case names what it is about, and the app knows it by the entry or the days.
            let plain = FolderRemind(s, .init(), seen: seen, now: now).all
            func days(_ k: String) throws -> [String: String] {
                try (c[k]?.fields ?? []).reduce(into: [:]) { out, f in
                    let w = f.key.split(separator: " "), it = try #require(plain.first { $0.about.hasPrefix(w[0]) }, about).about
                    out[([it] + w.dropFirst().map(String.init)).joined(separator: ":")] = f.value.text
                }
            }
            var told = FolderTold()
            told.off = c["off"]?.flag == true; told.said = try days("said"); told.moved = try days("moved")
            let r = FolderRemind(s, told, seen: seen, now: now)
            #expect(r.lines(r.notice) == words(c, "lines"), about)
            #expect(r.waiting().map(r.words).grouped { $0 }.map(\.key) == words(c, "stands"), about)
            #expect(r.next?.iso ?? "" == self.s(c, "next"), about)
            // The two notices about what is booked, the title first.
            func says(_ n: Ahead.Say?) -> [String] { n.map { [$0.title] + $0.text.split(separator: "\n").map(String.init) } ?? [] }
            if c["evening"] != nil { #expect(says(Ahead.eveningOf(r.moments, now.day.plus(days: 1), zone)) == words(c, "evening"), about) }
            if c["go"] != nil { #expect(says(Ahead.go(r.moments, now.date(zone), zone)) == words(c, "go"), about) }
        }
    }
    @Test func whatIsAheadIsPlannedInItsOwnWords() throws {
        for c in list(cases, "ahead") {
            let r = FolderRemind(try state(c), .init(), seen: try seen(c), now: try at(s(c, "at"))), got = r.ahead(9), want = list(c, "notices"), about = Comment(rawValue: s(c, "about"))
            #expect(got.map(\.at.iso) == want.map { s($0, "at") }, about)
            #expect(got.map(\.lines) == want.map { words($0, "lines") }, about)
            #expect(r.ahead(1).count == min(1, want.count), about)
        }
    }
    /// Only the card of a letter says a day that it reminds of.
    @Test func aDayOfACardIsNotSaidAgain() throws {
        let c = try #require(list(cases, "cases").first), s = try state(c), now = try at(self.s(c, "at"))
        func turns(_ cards: Set<String>) -> Int { FolderRemind(s, .init(), seen: nil, now: now, cards: cards).notice.count { $0.kind == .turn } }
        #expect(turns([]) == 1 && turns(["step:2027-01-06", "appointment:2027-01-05"]) == 1 && turns(["step:2027-01-05"]) == 0)
    }
    @Test func whatIsToldIsReadByTheOtherPhone() throws {
        var t = FolderTold(#"{"day":"2027-01-04","said":{"turn:7:2027-01-05:before":"2027-01-04"},"moved":{"silence:2027-01-01::":"2027-01-09"},"out":["x"],"draft":{"about":"a","facts":-3,"mail":2,"to":"t","subject":"s","body":"b"},"more":""}"#)
        #expect(t.day == "2027-01-04" && t.draft?.facts == -3 && !t.off && FolderTold(t.text) == t && FolderTold("").text == "" && FolderTold("no").text == "")
        let there = t.renumbered([7: 70], [2: 20])
        #expect(there.said == ["turn:70:2027-01-05:before": "2027-01-04"] && there.moved == t.moved && there.draft?.mail == 20)
        #expect(t.renumbered([:], [:]).said.isEmpty && t.renumbered([:], [:]).draft == nil)
        for n in 1...50 { t.say(["k\(n)"], Day("2027-02-01")!.plus(days: n)) }
        #expect(t.said.count == 40 && t.said["k50"] != nil && t.said["k5"] == nil)
    }

    // MARK: A folder over time

    private func lines(_ f: Following, _ folder: Folder) -> [String]? { f.work.notice(folder)?.lines }
    private func brings(_ f: Following, _ folder: Folder, _ ids: String...) async throws {
        for i in ids { try f.add(i) }
        f.time += FolderWork.pause
        _ = try await f.work.look(folder.id); try await f.work.read(folder.id)
    }

    @Test func thereIsOneNoticeADay() async throws {
        let (f, folder) = try await following()
        try day(f, "2027-01-04T08:00"); #expect(lines(f, folder) == nil)
        try day(f, "2027-01-04T09:00"); #expect(lines(f, folder)?.count == 1 && lines(f, folder) == nil)
        try await brings(f, folder, "moved")
        #expect(lines(f, folder) == nil, "the rest waits")
        #expect(f.work.remind(folder).next?.iso == "2027-01-05T07:00")
        try day(f, "2027-01-05T07:00")
        #expect(lines(f, folder) == ["Say yes or no to the repair of the hinge today", "New date: Thursday 14 January 2027, Repair ready"])
    }
    @Test func aNoticeIsNotLostAtNightOrWhenTheFolderIsClosed() async throws {
        let (f, folder) = try await following()
        try day(f, "2027-01-04T23:00"); #expect(lines(f, folder) == nil && folder.told.day.isEmpty && folder.told.said.isEmpty)
        try day(f, "2027-01-05T10:00"); folder.state = .closed; #expect(lines(f, folder) == nil)
        folder.state = .kept; #expect(lines(f, folder) != nil)
    }
    @Test func aChangeCallsNobody() async throws {
        let (f, folder) = try await following()
        try await brings(f, folder, "answer")
        try day(f, "2027-01-06T10:00"); folder.saw(f.time); f.work.seen(folder)
        f.time += 60; try await brings(f, folder, "moved")
        let n = try #require(f.work.notice(folder))
        #expect(n.quiet && n.lines == ["New date: Thursday 14 January 2027, Repair ready"] && n.moves)
    }
    @Test func whatIosHasShownWasSaid() async throws {
        let (f, folder) = try await following(), p = try #require(f.work.remind(folder).ahead(5).first)
        folder.bells = [.init(id: "x", at: p.at.date(zone), keys: p.nudges.map(\.key))]
        try day(f, "2027-01-04T08:59"); f.work.caughtUp(folder); #expect(folder.bells.count == 1 && folder.told.day.isEmpty)
        try day(f, "2027-01-04T12:00"); #expect(lines(f, folder) == nil && folder.bells.isEmpty && folder.told.day == "2027-01-04")
        #expect(f.work.remind(folder).ahead(5).map(\.at.iso) == ["2027-01-05T09:00"])
    }
    @Test func doneTurnsTheStepAndCanBeTakenBack() async throws {
        let (f, folder) = try await following()
        try day(f, "2027-01-04T10:00")
        let step = try #require(state(folder).next?.entry?.id)
        #expect(f.work.done(folder, step: step + 1) == nil, "another step than the one on the notice")
        let e = try #require(f.work.done(folder, step: step)), mine = try #require(folder.entries.first { $0.id == e })
        #expect(state(folder).next?.yours == false && f.work.done(folder) == nil && mine.said && mine.words == "Done: Say yes or no to the repair of the hinge")
        try day(f, "2027-01-05T09:00"); #expect(lines(f, folder) == nil)
        f.work.untell(folder, [e]); #expect(state(folder).next?.yours == true && lines(f, folder) != nil)
    }
    @Test func laterComesBackTomorrowBeforeTheLastDay() async throws {
        let (f, folder) = try await following()
        try day(f, "2027-01-04T09:00")
        let n = try #require(f.work.notice(folder)), was = f.work.later(folder, n.nudges.map(\.about))
        #expect(n.moves && was.isEmpty && f.work.remind(folder).next?.iso == "2027-01-05T09:00" && f.work.remind(folder).open(.turn) == nil)
        f.work.moved(folder, was); #expect(f.work.remind(folder).open(.turn) != nil)
        f.work.later(folder, n.nudges.map(\.about))
        try day(f, "2027-01-05T09:00"); #expect(lines(f, folder) == ["Say yes or no to the repair of the hinge today"])
    }
    /// What ends today comes back at 18:00 of the same day, beside the notice of the morning, and tomorrow only when the person says so then.
    @Test func laterOnTheLastDayComesTheSameEvening() async throws {
        let (f, folder) = try await following()
        try day(f, "2027-01-05T09:00")
        let n = try #require(f.work.notice(folder)), was = f.work.later(folder, n.nudges.map(\.about))
        #expect(was.isEmpty && f.work.remind(folder).next?.iso == "2027-01-05T18:00" && f.work.remind(folder).open(.turn) == nil)
        #expect(f.work.remind(folder).ahead(1).map(\.at.iso) == ["2027-01-05T18:00"])
        try day(f, "2027-01-05T17:59"); #expect(lines(f, folder) == nil)
        f.work.moved(folder, was); #expect(f.work.remind(folder).open(.turn) != nil)
        try day(f, "2027-01-05T09:00"); f.work.later(folder, n.nudges.map(\.about))
        try day(f, "2027-01-05T18:00"); #expect(f.work.remind(folder).open(.turn) != nil)
        #expect(lines(f, folder) == ["Say yes or no to the repair of the hinge today"] && lines(f, folder) == nil, "once")
        f.work.later(folder, n.nudges.map(\.about))
        try day(f, "2027-01-06T09:00"); #expect(lines(f, folder) == ["Say yes or no to the repair of the hinge, was due yesterday"])
        try day(f, "2027-01-07T09:00"); #expect(lines(f, folder) == nil)
    }
    @Test func theSwitchEndsThem() async throws {
        let (f, folder) = try await following()
        f.work.turn(folder, reminders: false)
        try day(f, "2027-01-04T09:00"); #expect(lines(f, folder) == nil && f.work.remind(folder).ahead(5).isEmpty)
        f.work.turn(folder, reminders: true); #expect(lines(f, folder) != nil)
    }

    // MARK: The mail that asks for news

    /// The claim with the answer of the person, on the day after the promised one.
    private func silent(_ says: String...) async throws -> (f: Following, folder: Folder) {
        let (f, folder) = try await following()
        try await brings(f, folder, "answer")
        try day(f, "2027-01-12T09:00")
        f.model.says = says; f.model.asked = []; f.box.criteria = []
        return (f, folder)
    }
    /// A wait for an answer costs nothing when it waits, so it stands on the page, counts to what can wait, and calls nobody.
    @Test func aWaitForAnAnswerNeverRings() async throws {
        let (f, folder) = try await silent(good), n = try #require(f.work.remind(folder).open(.silence))
        #expect(!f.work.looked(folder, n))
        f.work.seen(folder); #expect(folder.told.said.isEmpty, "the page does not show it before a look")
        _ = try await f.work.look(folder.id)
        #expect(f.work.looked(folder, n) && lines(f, folder) == nil && f.work.remind(folder).waiting().map(f.work.remind(folder).words) == ["No news since 30 December."])
        #expect(!f.work.remind(folder).ahead(5).contains { $0.nudges.contains { $0.kind == .silence } })
        #expect(f.work.remind(folder).waiting(try at("2027-01-20T09:00")).contains { $0.about == n.about })
        try day(f, "2027-01-11T20:00")
        #expect(f.work.remind(folder).waiting(try at("2027-01-12T09:00")).isEmpty, "an answer can still come")
    }
    @Test func aStepInTheMorningNoticeSaysWhatToDoWhereAndUntilWhen() async throws {
        let (f, folder) = try await following()
        let l = f.work.remind(folder).ahead(5, folder: "Laptop repair").flatMap(\.things)
        #expect(l.prefix(2).map(\.label) == ["Say yes or no to the repair of the hinge by tomorrow", "Say yes or no to the repair of the hinge today"])
        #expect(l.prefix(2).allSatisfy { $0.place == "Laptop repair" && $0.day?.iso == "2027-01-05" && $0.id.hasPrefix("turn:") })
    }
    @Test func nothingIsSaidWhenTheAnswerCame() async throws {
        let (f, folder) = try await silent("Fine."), n = try #require(f.work.remind(folder).open(.silence))
        try f.add("moved"); _ = try await f.work.look(folder.id)
        #expect(!f.work.looked(folder, n) && lines(f, folder) == nil, "it is not read yet")
        try await f.work.read(folder.id)
        #expect(f.work.remind(folder).open(.silence) == nil && lines(f, folder) == ["New date: Thursday 14 January 2027, Repair ready"])
    }
    @Test func aFollowUpSaysOnlyWhatTheFolderHas() async throws {
        let follow = try #require(doc["followup"]), number = s(follow, "number")
        for c in list(follow, "cases") {
            let about = Comment(rawValue: s(c, "about")), (f, folder) = try await silent(s(c, "text"), "no")
            guard c["taken"]?.flag == true else {
                await #expect(throws: ToolFault.self, about) { try await f.work.draft(folder.id) }
                #expect(f.model.asked.count == 2 && folder.told.draft == nil, "asked once more")
                continue
            }
            let d = try #require(try await f.work.draft(folder.id), about)
            #expect(d.body.components(separatedBy: number).count == 2 && d.to == s(follow, "to") && d.subject == s(follow, "subject"), about)
            #expect(folder.mails.first { $0.id == d.mail }?.messageId == s(follow, "answers"))
            #expect(try await f.work.draft(folder.id) == d && f.model.asked.count == 1, "it is written once")
            #expect(f.work.remind(folder).open(.silence).map(f.work.remind(folder).ready) == true)
        }
    }
    @Test func theFollowUpNamesTheOtherSideOfTheFolder() async throws {
        let (f, folder) = try await silent(good); defer { withExtendedLifetime(f) {} }
        let s = FolderState(folder.mails, folder.entries, zone: zone)
        #expect(s.other == "Kestrel Laptops" && FolderState([], [], zone: zone).other == nil && FolderState([], [], zone: zone).they == "an answer")
        #expect(FolderRemind.askTitle(s.other) == "Ask Kestrel Laptops for news" && FolderRemind.askTitle(nil) == "Ask for news")
    }

    @Test func aMailThatWaitsOrWasForgedIsNeverAnswered() async throws {
        let (f, folder) = try await silent(good); defer { withExtendedLifetime(f) {} }
        let l = folder.mails, to = s(try #require(doc["followup"]), "to")
        func with(_ f: (inout FolderMail) -> Void) -> [FolderMail] { l.map { var m = $0; f(&m); return m } }
        #expect(FolderFollow.answered(l)?.sender == to && FolderFollow.answered(with { $0.failed = !$0.own }) == nil && FolderFollow.answered(with { $0.place = .waits }) == nil)
        var other = try #require(l.first { !$0.own && $0.place == .inside })
        other.id = 999; other.sender = "someone@elsewhere.example"; other.at = .distantFuture; other.byPerson = false; other.messageId = "<new@mail.example>"
        #expect(FolderFollow.answered(l + [other])?.sender == to, "one that came in by a rule is not written to")
    }
    @Test func aSentFollowUpStartsTheWaitAnew() async throws {
        let (f, folder) = try await silent(good), d = try #require(try await f.work.draft(folder.id)), call = try await f.work.call(folder, d), old = try #require(folder.mails.first { $0.id == d.mail })
        #expect(call.text("to") == d.to && call.text("account") == own && call.text("reply_to_id") == "1-a\(old.uid)")
        for _ in 0..<2 { f.work.sent(folder, d, "<f@mail.example>") }
        let mine = folder.mails.filter { $0.messageId == "<f@mail.example>" }
        #expect(mine.count == 1 && mine[0].own && mine[0].place == .inside && mine[0].refs == [old.messageId] && folder.told.draft == nil)
        #expect(f.work.remind(folder).open(.silence) == nil && f.work.remind(folder).all.filter { $0.kind == .silence }.map(\.at.iso).min() == "2027-01-19T09:00", "a week later")
    }
    @Test func aFollowUpSavedAsADraftIsNeverSent() async throws {
        let (f, folder) = try await silent(good), d = try #require(try await f.work.draft(folder.id)), drafts = Drafts(f.box)
        var one = Mailbox(own, Provider(name: "Other", imap: "i", smtp: "s"))
        one.id = 1
        let desk = MailDesk(boxes: { [one] }, works: { _ in true }, found: FoundAddresses(), open: { _ in drafts })
        let call = try await f.work.call(folder, d).with("mode", "drafts")
        #expect(throws: ToolFault.self, "the server may not send from this mailbox") { try desk.settled(call, sends: true) }
        _ = try await desk.draft(try desk.settled(call, sends: false).arguments)
        #expect(drafts.saved.count == 1 && drafts.sent.isEmpty)
    }
    @Test func aDraftInTheMailboxWaitsAWeek() async throws {
        let (f, folder) = try await silent(good), n = try #require(f.work.remind(folder).open(.silence))
        f.work.later(folder, [n.about], days: 7)
        #expect(f.work.remind(folder).open(.silence) == nil)
        try day(f, "2027-01-19T09:00"); #expect(f.work.remind(folder).open(.silence) != nil)
    }

    // MARK: Notices of iOS

    @Test func theNearestNoticesGetTheRoom() {
        let now = Date.now, all = (0..<100).map { (id: "n\($0)", at: now + Double($0 * 60)) }.shuffled()
        #expect(PlannedNotices.nearest(all, taken: 0) == Set((0..<64).map { "n\($0)" }) && PlannedNotices.nearest(all, taken: 5).count == 59 && PlannedNotices.nearest(all, taken: 70).isEmpty)
        #expect(PlannedNotices.nearest([], taken: 0).isEmpty)
    }
    /// It leads with what to do. A locked iPhone shows "Reminder" in its place, and one that the person set to show all shows it.
    @Test func aNoticeLeadsWithWhatToDo() async throws {
        let (f, folder) = try await following(); defer { withExtendedLifetime(f) {} }
        let p = try #require(FolderRemind(state(folder), .init(), seen: nil, now: try at("2027-01-02T12:00")).ahead(1).first)
        for named in [true, false] {
            let c = FolderBell.content(folder.name, p.nudges, p.lines, named: named, moves: p.moves)
            #expect(c.title == "Say yes or no to the repair of the hinge by tomorrow" && c.body == "Laptop repair")
        }
        let content = FolderBell.content(folder.name, p.nudges, p.lines, named: true, moves: p.moves)
        let read = FolderBell.read(content.userInfo), kind = try #require(FolderBell.categories.first { $0.identifier == content.categoryIdentifier })
        #expect(read.about == p.nudges.map(\.about) && read.step == state(folder).next?.entry?.id && kind.actions.map(\.title) == ["Done", "Later"] && kind.actions.allSatisfy { $0.options == .authenticationRequired })
        #expect(kind.hiddenPreviewsBodyPlaceholder == "Reminder")
        let two = FolderBell.content(folder.name, p.nudges, p.lines + ["Send the form today"], named: true, moves: true)
        #expect(FolderBell.categories.first { $0.identifier == two.categoryIdentifier }?.actions.map(\.title) == ["Later"] && two.body == "Laptop repair\n• Send the form today")
        #expect(FolderBell.folder(FolderBell.name(folder.id, p.at.day)) == folder.id && FolderBell.folder("letter:x") == nil && FolderSpot(folder: folder.id, about: "silence:x").part == .quiet)
    }
}

/// The mailbox of `FolderTests.Box`, which keeps what is saved as a draft and what is sent.
nonisolated private final class Drafts: MailBackend, @unchecked Sendable {
    let box: FolderTests.Box
    var saved: [Data] = [], sent: [Data] = []
    init(_ box: FolderTests.Box) { self.box = box }
    func list(all: Bool, _ c: String, _ limit: Int) async throws -> [Mail] { try await box.list(all: all, c, limit) }
    func get(all: Bool, _ uid: Int) async throws -> Mail? { try await box.get(all: all, uid) }
    func file(all: Bool, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data? { nil }
    func saveDraft(_ raw: Data) async throws { saved.append(raw) }
    func send(_ to: [String], _ raw: Data) async throws { sent.append(raw) }
}
