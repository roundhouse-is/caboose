import Foundation
import Testing
@testable import Caboose

/// What comes after the first reading: new mails, and the word of the person against them.
extension FolderTests {
    var all: [JSON] { ten + later + follow }
    func number(_ id: String) -> Int { (all.firstIndex { s($0, "id") == id } ?? -1) + 1 }
    func held(_ e: FolderEntry) -> String { e.value.isEmpty ? e.words : e.value }
    func words(_ c: JSON, _ k: String) -> [String] { list(c, k).compactMap(\.text) }
    /// The claim as it was read at `at`.
    private func read(_ at: Date) throws -> (mails: [FolderMail], entries: [FolderEntry]) {
        let mails = inside.map { row(number(s($0, "id")), $0) { $0.place = .inside; $0.read = true; $0.readAt = at } }
        var n = 0
        let l = try inside.flatMap { try entries(number(s($0, "id")), $0) }.map { e in n += 1; var e = e; e.id = n; return e }
        return (mails, FolderState.settle(l, mails, zone: zone))
    }

    @Test func whatThePersonSaidHoldsAgainstLaterMails() throws {
        for c in list(try #require(doc["decisions"]), "cases") {
            let about = Comment(rawValue: s(c, "about"))
            var clock = Date(timeIntervalSince1970: 1_000), (mails, l) = try read(clock)
            for x in list(c, "steps") {
                clock += 1
                func change(_ to: (inout FolderEntry) -> Void) throws { let i = try #require(l.lastIndex { $0.kind.rawValue == s(x, "kind") && held($0) == s(x, "value") }, about); to(&l[i]) }
                switch s(x, "do") {
                case "write": try change { e in let was = held(e); if e.value.isEmpty { e.words = s(x, "to") } else { e.value = s(x, "to") }; e.fix = .mine; e.fixed = clock; e.was = was }
                case "out": try change { $0.fix = .gone; $0.fixed = clock }
                case "yes": try change { $0.confirmed = true }
                case "mail out": for i in mails.indices where mails[i].id == number(s(x, "mail")) { mails[i].place = .out; mails[i].byPerson = true }
                case "read":
                    for id in words(x, "mails") {
                        mails.append(row(number(id), try named(id)) { $0.place = .inside; $0.read = true; $0.readAt = clock })
                        for var e in try entries(number(id), named(id)) { e.id = (l.map(\.id).max() ?? 0) + 1; l.append(e) }
                    }
                default: Issue.record(about)
                }
                l = FolderState.settle(l, mails, zone: zone).sorted { $0.id < $1.id }
            }
            let state = FolderState(mails, l, zone: zone), shown = (state.timeline + state.numbers).filter { $0.kind.rawValue == s(c, "kind") }
            #expect(shown.filter(\.current).map(held).sorted() == words(c, "current"), about)
            #expect(state.asks.map(held) == words(c, "asks"), about)
            #expect(shown.filter(\.gone).isEmpty, about)
            if s(c, "kind") == "step" { #expect(words(c, "current").contains(state.next?.words ?? ""), about) }
        }
    }
    @Test func theSameMatterIsKnownByItsNumberAndElseByItsMails() throws {
        for c in list(doc, "twins") {
            func rows(_ k: String) throws -> [FolderMail] { try words(c, k).map { row(number($0), try named($0)) { $0.place = .inside } } }
            #expect(FolderFit.twin(try rows("found"), try rows("folder")) == c["same"]?.flag, Comment(rawValue: s(c, "about")))
        }
    }
    @Test func aThreadThatWasTakenOutStaysOut() {
        let mails = [row(1, ten[0]) { $0.place = .inside }, row(2, ten[2]) { $0.place = .out; $0.byPerson = true }], key = FolderKey(mails)
        var reply = row(3, ten[0]) { $0.messageId = "<x@mail.example>"; $0.refs = [mails[1].messageId] }
        #expect(FolderFit.place(reply, key).place == .out)
        reply.refs.append(mails[0].messageId)
        #expect(FolderFit.place(reply, key).place == .inside)
    }
    @Test func onlyWhatCameAfterTheLastLookIsNew() throws {
        let then = Date(timeIntervalSince1970: 10), now = Date(timeIntervalSince1970: 20), late = number("late")
        var (mails, l) = try read(then)
        for i in mails.indices where mails[i].id == late { mails[i].readAt = now }
        mails += [row(40, ten[2]) { $0.place = .waits; $0.found = now }, row(41, later[1]) { $0.place = .inside; $0.read = true; $0.readAt = now }]
        l = FolderState.settle(l, mails, zone: zone)
        let state = FolderState(mails, l, zone: zone), news = state.news(then)
        #expect(Set(news.entries.map(\.mail)) == [late] && news.waiting == 1 && news.mails.isEmpty, "the mail of the person is no news")
        #expect(try state.before(#require(news.entries.first { $0.kind == .deadline }))?.value == "2027-01-04")
        #expect(state.news(now).none && state.news(nil).none && FolderState.fresh(mails, then).count == 2)
        let f = Folder(name: "x", at: then)
        f.mails = mails; #expect(f.fresh == 0, "the first visit")
        f.saw(then); #expect(f.fresh == 2)
        f.saw(now); #expect(f.fresh == 0)
        f.saw(then); #expect(f.seen == now)
    }

    // MARK: A folder that was kept and read

    /// `box` is a mailbox that more can come into, and `time` is the clock.
    final class Following {
        let store: Store, box: Box, second: Box, model: Model, tests: FolderTests
        var time: Date, two = false
        private(set) var work: FolderWork!
        init(_ t: FolderTests) async throws {
            tests = t; store = try Store.temporary(); time = t.date("2027-01-01T12:00:00+01:00"); model = t.model(Array(repeating: "The repair goes on.", count: 20), t.ten + t.later + t.follow)
            let box = Box(t.ten.enumerated().map { t.mail($0.offset + 1, $0.element) }, own: t.own), second = Box([], own: t.own), model = model
            self.box = box; self.second = second
            var one = Mailbox(t.own, Provider(name: "Other", imap: "i", smtp: "s")), other = Mailbox("two@post.example", Provider(name: "Other", imap: "i", smtp: "s"))
            one.id = 1; other.id = 2
            let boxes = [one, other]
            let desk = MailDesk(boxes: { [unowned self] in two ? boxes : [one] }, works: { _ in true }, found: FoundAddresses(), open: { $0.id == 1 ? box : second })
            work = FolderWork(store: store, mail: desk, model: { FolderModel(room: 5_000) { model.ask($0, $1) } }, now: { [unowned self] in time }, zone: t.zone, language: "English")
        }
        func add(_ ids: String...) throws { for i in ids { box.items.append(tests.mail(box.items.count + 1, try tests.named(i))) } }
    }
    func following() async throws -> (f: Following, folder: Folder) {
        let f = try await Following(self), folder = try #require(try await f.work.find("Laptop repair", ["laptop", "repair"]))
        f.work.keep(folder, insiders(folder)); try await f.work.read(folder.id)
        f.model.asked = []; f.box.criteria = []
        return (f, folder)
    }
    func state(_ f: Folder) -> FolderState { FolderState(f.mails, f.entries, zone: zone) }

    @Test func aLookBringsInWhatFitsAndLetsTheRestWait() async throws {
        let (f, folder) = try await following(), id = folder.id
        #expect(!f.work.due(folder) && f.work.due(folder, asked: true), "a moment ago, and asked for")
        f.time += FolderWork.pause
        #expect(f.work.due(folder))
        try f.add("answer", "pictures", "offers", "moved")
        #expect(try await f.work.look(id).isEmpty)
        try await f.work.read(id)
        #expect(!f.box.criteria.isEmpty && f.box.criteria.allSatisfy { $0.contains("SINCE 30-Dec-2026") } && folder.checked == f.time, "only since the last look")
        let came = folder.mails.filter { $0.found == f.time }
        #expect(state(folder).promised?.value == "2027-01-14" && state(folder).next?.yours == false)
        #expect(came.count { $0.place == .inside } == 2 && came.filter { $0.place == .waits }.map(\.why) == [.unsure] && came.count == 3)
        #expect(f.model.asked.count == 4, "one question about the one in doubt, one to read each new mail, one for the sentences")
        f.model.asked = []; f.time += FolderWork.pause
        _ = try await f.work.look(id); try await f.work.read(id)
        #expect(f.model.asked.isEmpty && folder.mails.count { $0.found != nil } == came.count, "a look that finds nothing new asks the model nothing")
    }
    @Test func whatTheModelRuledOutIsNotAskedAboutAgain() async throws {
        let (f, folder) = try await following(), pictures = try named("pictures"), no = with(pictures, ("sort", .obj(("fits", .string("no")))))
        let m = model([], ten + [no])
        f.box.items.append(mail(11, pictures))
        let w = FolderWork(store: f.store, mail: f.work.mail, model: { FolderModel(room: 5_000) { m.ask($0, $1) } }, now: { f.time }, zone: zone, language: "English")
        for _ in 0..<2 { f.time += FolderWork.pause; _ = try await w.look(folder.id); try await w.read(folder.id) }
        let one = try #require(folder.mails.first { $0.found != nil })
        #expect(m.asked == [FolderRead.sort] && one.place == .out && (one.text + one.subject + one.sender).isEmpty, "none of its words are kept")
    }
    @Test func aMailboxThatCannotBeReachedChangesNothing() async throws {
        let (f, folder) = try await following(), at = folder.checked, before = folder.entries
        f.time += FolderWork.pause; f.box.down = true
        await #expect(throws: MailFault.self) { try await f.work.look(folder.id) }
        #expect(folder.checked == at && folder.entries == before && f.work.due(folder))
        f.box.down = false; f.second.down = true; f.two = true
        try f.add("moved")
        #expect(try await f.work.look(folder.id) == ["two@post.example could not be reached."])
        #expect(folder.checked == at, "not all of the mail was checked")
        try await f.work.read(folder.id)
        #expect(state(folder).promised?.value == "2027-01-14", "what the other mailbox had is in")
    }
    @Test func aClosedFolderLooksForNothing() async throws {
        let (f, folder) = try await following()
        folder.state = .closed; try f.add("moved"); f.time += 10 * FolderWork.pause
        let missed = try await f.work.look(folder.id)
        #expect(!f.work.due(folder, asked: true) && missed.isEmpty)
        try await f.work.read(folder.id)
        #expect(f.box.criteria.isEmpty && f.model.asked.isEmpty && f.store.folders.isEmpty && f.store.shelf == [folder])
        folder.state = .kept
        _ = try await f.work.look(folder.id); try await f.work.read(folder.id)
        #expect(state(folder).promised?.value == "2027-01-14")
    }
    @Test func noMailboxNeverChecksOrWarns() async throws {
        let store = try Store.temporary()
        let desk = MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") })
        let now = Date(milliseconds: 1_798_801_200_000)
        let work = FolderWork(store: store, mail: desk, model: { FolderModel(room: 5_000) { _, _ in "" } }, now: { now }, zone: zone, language: "English")
        let folder = work.empty("Dresden trip")
        #expect(folder.checked.milliseconds == 0)
        #expect(!work.due(folder, asked: true))
        let missed = try await work.look(folder.id)
        #expect(missed.isEmpty)
        #expect(folder.checked.milliseconds == 0)
    }
    @Test func aMailTakenOutTakesItsEntriesAndComesBackWithUndo() async throws {
        let (f, folder) = try await following(), late = try #require(folder.mails.first { $0.messageId == "<late@mail.example>" }), was = Set(folder.entries)
        let old = f.work.decide(folder, late.id, belongs: false)
        #expect(old == [late] && state(folder).promised?.value == "2027-01-04" && folder.said.isEmpty, "only this one of the thread")
        f.time += FolderWork.pause
        _ = try await f.work.look(folder.id); try await f.work.read(folder.id)
        #expect(state(folder).promised?.value == "2027-01-04", "a look does not bring it back")
        f.work.undo(folder, mails: old)
        #expect(Set(folder.entries) == was)
    }
    @Test func aCorrectionHoldsAndCanBeUndone() async throws {
        let (f, folder) = try await following(), ready = try #require(state(folder).promised)
        var new = ready
        new.value = "2027-01-12"
        let old = f.work.correct(folder, new)
        #expect(state(folder).promised?.value == "2027-01-12" && state(folder).promised?.mine == true)
        try f.add("moved"); f.time += FolderWork.pause
        _ = try await f.work.look(folder.id); try await f.work.read(folder.id)
        let ask = try #require(state(folder).asks.first)
        #expect(state(folder).promised?.value == "2027-01-12" && state(folder).against(ask)?.value == "2027-01-12" && state(folder).asks.count == 1)
        f.work.takeOut(folder, ask.id)
        #expect(state(folder).asks.isEmpty && state(folder).promised?.value == "2027-01-12")
        f.work.undo(folder, entries: old)
        #expect(state(folder).promised?.value == "2027-01-11" && folder.entries.first { $0.id == ready.id } == ready)
    }
    /// `day` of January is the date of the letter.
    private func letter(_ f: Folder, _ day: Int, _ words: String, due: String, label: String = "send") -> FolderEntry {
        FolderEntry(kind: .step, label: label, words: words, yours: true, due: due, quote: words + ".", mail: -f.numbered(), letter: UUID(), at: date("2027-01-\(String(format: "%02d", day))T12:00:00+01:00"))
    }
    @Test func aLetterIsHeldLikeAMail() async throws {
        let f = try await Following(self), folder = Folder(name: "Income", at: f.time)
        folder.state = .kept; f.store.context.insert(folder)
        f.time = date("2027-01-03T12:00:00+01:00")
        f.work.add(folder, [letter(folder, 2, "Send proof of income", due: "2027-01-20")])
        var new = try #require(state(folder).next?.entry)
        #expect(new.posted && !new.said && new.sure)
        new.due = "2027-01-25"
        f.work.correct(folder, new)
        #expect(folder.entries.first?.letter == new.letter && folder.entries.first?.mine == true)
        f.work.add(folder, [letter(folder, 5, "Send the form", due: "2027-01-22", label: "form")])
        let ask = try #require(state(folder).asks.first)
        #expect(state(folder).next?.words == "Send proof of income" && state(folder).against(ask)?.due == "2027-01-25")
        f.work.confirm(folder, ask.id)
        #expect(state(folder).asks.isEmpty && state(folder).next?.words == "Send the form")
        #expect(FolderAsk.page(FolderWhole(folder, zone: zone), room: 16_000).contains("[letter on paper, "))
    }
    /// The card of a letter says so on Android.
    @Test func whatTheCardOfALetterEndedIsNoNextStep() async throws {
        let f = try await Following(self), folder = Folder(name: "Income", at: f.time)
        folder.state = .kept; f.store.context.insert(folder)
        let step = letter(folder, 2, "Send proof of income", due: "2027-01-20")
        var done = step
        done.kind = .event; done.label = FolderEntry.done; done.words = FolderState.did(step.words); done.due = ""; done.at = date("2027-01-04T12:00:00+01:00")
        f.work.add(folder, [step]); #expect(state(folder).next?.yours == true)
        f.work.add(folder, [done]); #expect(state(folder).next?.yours == false)
        f.work.add(folder, [letter(folder, 5, "Send the form", due: "")]); #expect(state(folder).next?.words == "Send the form", "a later one is another")
    }
    @Test func whatWasHistoryBeforeAnAnswerStaysHistory() async throws {
        let (f, folder) = try await following()
        try f.add("moved"); f.time += FolderWork.pause
        _ = try await f.work.look(folder.id); try await f.work.read(folder.id)
        var new = try #require(state(folder).promised)
        new.value = "2027-01-12"
        f.work.correct(folder, new)
        try f.add("again"); f.time += 1
        _ = try await f.work.look(folder.id); try await f.work.read(folder.id)
        f.work.takeOut(folder, try #require(state(folder).asks.first).id)
        let now = state(folder), old = try #require(now.timeline.first { $0.kind == .deadline && $0.value == "2027-01-11" })
        #expect(now.promised?.value == "2027-01-12" && now.changed(old)?.value == "2027-01-12")
        #expect(!now.news(.distantPast).mails.contains { $0.messageId == "<again@mail.example>" })
    }
    @Test func theSameMatterLeadsToTheFolderThatIsThere() async throws {
        let (f, folder) = try await following()
        #expect(try await f.work.find("My notebook", ["laptop"]) == folder && f.store.everyFolder.count == 1)
        folder.state = .closed
        #expect(try await f.work.find("Laptop repair", ["repair"]) == folder, "also a closed one")
        #expect(f.work.named("laptop Repair") == folder && f.work.named("Bicycle") == nil)
        f.store.context.delete(folder)
        let one = try #require(try await f.work.find("Laptop repair", ["laptop"])).id, two = try #require(try await f.work.find("Laptop repair", ["laptop"])).id
        #expect(one != two && f.store.everyFolder.map(\.id) == [two], "a card that nobody answered makes way")
    }
    /// A folder of the version before, whose data has none of the newer fields.
    @Test func anOlderFolderIsStillRead() throws {
        let mail = #"[{"id":1,"box":1,"uid":7,"messageId":"<a>","refs":[],"sender":"a@b.example","name":"","subject":"S","at":10,"text":"Hello","hosts":[],"own":false,"newsletter":false,"failed":false,"number":"","place":"in","byPerson":true,"read":true}]"#
        let entry = #"[{"id":2,"kind":"event","label":"","words":"Sent","value":"","yours":false,"due":"","quote":"Hello","mail":1,"at":10,"confirmed":false}]"#
        let store = try Store.temporary(), f = Folder(name: "Old", at: .now)
        f.state = .kept; f.mailData = Data(mail.utf8); f.entryData = Data(entry.utf8)
        store.context.insert(f); store.sweepFolders()
        #expect(f.mails.first?.read == true && f.mails.first?.news == nil && f.entries.first?.sure == true && f.entries.first?.said == false && f.code >= 1_000)
    }
}
