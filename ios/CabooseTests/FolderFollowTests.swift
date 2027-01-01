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
        return (mails, FolderState.settle(l, mails, zone: zone, sameTask: { a, _ in a.kind == .deadline ? true : nil }))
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
                l = FolderState.settle(l, mails, zone: zone, sameTask: { a, _ in a.kind == .deadline ? true : nil }).sorted { $0.id < $1.id }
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
        l = FolderState.settle(l, mails, zone: zone, sameTask: { a, _ in a.kind == .deadline ? true : nil })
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
        var work: FolderWork!
        init(_ t: FolderTests) async throws {
            tests = t; store = try Store.temporary(); time = t.date("2027-01-01T12:00:00+01:00"); model = t.model(Array(repeating: "The repair goes on.", count: 20), t.ten + t.later + t.follow)
            let box = Box(t.ten.enumerated().map { t.mail($0.offset + 1, $0.element) }, own: t.own), second = Box([], own: t.own), model = model
            self.box = box; self.second = second
            var one = Mailbox(t.own, Provider(name: "Other", imap: "i", smtp: "s")), other = Mailbox("two@post.example", Provider(name: "Other", imap: "i", smtp: "s"))
            one.id = 1; other.id = 2
            let boxes = [one, other]
            let desk = MailDesk(boxes: { [unowned self] in two ? boxes : [one] }, works: { _ in true }, found: FoundAddresses(), open: { $0.id == 1 ? box : second })
            work = FolderWork(store: store, mail: desk, model: { FolderModel(room: 5_000) { model.ask($0, $1) } }, now: { [unowned self] in time }, zone: t.zone, language: "English")
            work.same = { a, b in a == "Repair ready" && b == "Repair ready" ? true : nil }
            work.moved = { a, b in a.words == "Repair ready" && b.words == "Repair ready" ? true : nil }
            work.answered = { e, m in e.words == "Say yes or no to the repair of the hinge" && m.messageId == "<answer@mail.example>" }
        }
        func add(_ ids: String...) throws { for i in ids { box.items.append(tests.mail(box.items.count + 1, try tests.named(i))) } }
    }
    func following() async throws -> (f: Following, folder: Folder) {
        let f = try await Following(self), folder = try #require(try await f.work.find("Laptop repair", ["laptop", "repair"]))
        f.work.keep(folder, insiders(folder)); try await f.work.read(folder.id)
        if let i = folder.entries.firstIndex(where: { $0.kind == .step && $0.yours && $0.words == "Hand the laptop to Swiftbox" }) { folder.entries[i].fix = .gone; folder.entries[i].fixed = f.time }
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
        var w = FolderWork(store: f.store, mail: f.work.mail, model: { FolderModel(room: 5_000) { m.ask($0, $1) } }, now: { f.time }, zone: zone, language: "English")
        w.could = { _, _ in false }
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
        await f.work.undo(folder, mails: old)
        #expect(Set(folder.entries) == was)
    }
    @Test func aCorrectionHoldsAndCanBeUndone() async throws {
        let (f, folder) = try await following(), ready = try #require(state(folder).promised)
        var new = ready
        new.value = "2027-01-12"
        let old = await f.work.correct(folder, new)
        #expect(state(folder).promised?.value == "2027-01-12" && state(folder).promised?.mine == true)
        try f.add("moved"); f.time += FolderWork.pause
        _ = try await f.work.look(folder.id); try await f.work.read(folder.id)
        let ask = try #require(state(folder).asks.first)
        #expect(state(folder).promised?.value == "2027-01-12" && state(folder).against(ask)?.value == "2027-01-12" && state(folder).asks.count == 1)
        await f.work.takeOut(folder, ask.id)
        #expect(state(folder).asks.isEmpty && state(folder).promised?.value == "2027-01-12")
        await f.work.undo(folder, entries: old)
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
        await f.work.add(folder, [letter(folder, 2, "Send proof of income", due: "2027-01-20")])
        var new = try #require(state(folder).next?.entry)
        #expect(new.posted && !new.said && new.sure)
        new.due = "2027-01-25"
        await f.work.correct(folder, new)
        #expect(folder.entries.first?.letter == new.letter && folder.entries.first?.mine == true)
        await f.work.add(folder, [letter(folder, 5, "Send the form", due: "2027-01-22", label: "form")])
        let ask = try #require(state(folder).asks.first)
        #expect(state(folder).next?.words == "Send proof of income" && state(folder).against(ask)?.due == "2027-01-25")
        await f.work.confirm(folder, ask.id)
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
        await f.work.add(folder, [step]); #expect(state(folder).next?.yours == true)
        await f.work.add(folder, [done]); #expect(state(folder).next?.yours == false)
        await f.work.add(folder, [letter(folder, 5, "Send the form", due: "")]); #expect(state(folder).next?.words == "Send the form", "a later one is another")
    }
    @Test func whatWasHistoryBeforeAnAnswerStaysHistory() async throws {
        let (f, folder) = try await following()
        try f.add("moved"); f.time += FolderWork.pause
        _ = try await f.work.look(folder.id); try await f.work.read(folder.id)
        var new = try #require(state(folder).promised)
        new.value = "2027-01-12"
        await f.work.correct(folder, new)
        try f.add("again"); f.time += 1
        _ = try await f.work.look(folder.id); try await f.work.read(folder.id)
        await f.work.takeOut(folder, try #require(state(folder).asks.first).id)
        let now = state(folder), old = try #require(now.timeline.first { $0.kind == .deadline && $0.value == "2027-01-11" })
        #expect(now.promised?.value == "2027-01-12")
        #expect(now.changed(old) == nil && old.current, "the corrected entry drops the link that rested on its kept answer")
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
    @Test func appointmentsAndDeadlinesStayUnlessTheSameMoved() throws {
        let dates = try #require(doc["turns"]?["dates"])
        for c in list(dates, "cases") {
            let about = Comment(rawValue: s(c, "about")), decide = c["same"]?.flag
            let mails = list(c, "mails").enumerated().map { i, m in row(i + 1, m) { $0.place = .inside; $0.read = true; $0.readAt = date("2026-12-18T12:00:00+01:00") } }
            var n = 0
            let entries = try list(c, "mails").enumerated().flatMap { i, m in try entries(i + 1, m) }.map { e in n += 1; var e = e; e.id = n; return e }
            let l = FolderState.settle(entries, mails, zone: zone, sameTask: { _, _ in decide })
            let state = FolderState(mails, l, zone: zone)
            let current = state.timeline.filter { ($0.kind == .appointment || $0.kind == .deadline) && $0.current }.map { [$0.kind.rawValue, $0.value] }.sorted { $0.joined() < $1.joined() }
            let want = list(c, "current").map { $0.items?.compactMap(\.text) ?? [] }.sorted { $0.joined() < $1.joined() }
            #expect(current == want, about)
            let replaced = l.filter { $0.replaced != nil && ($0.kind == .appointment || $0.kind == .deadline) }.sorted { $0.id < $1.id }.map { [$0.kind.rawValue, $0.value, state.changed($0)?.value ?? ""] }
            let wantReplaced = list(c, "replaced").map { $0.items?.compactMap(\.text) ?? [] }
            #expect(replaced == wantReplaced, about)
            for r in wantReplaced {
                let moved = try #require(l.first { $0.kind.rawValue == r[0] && $0.value == r[2] }, about)
                #expect(state.before(moved)?.value == r[1], about)
                #expect(FolderWords.struck(state.before(moved), moved) != nil, about)
            }
        }
    }

    @Test func theFolderReadWorkAsksBeforeAnAppointmentOrDeadlineTakesThePlaceOfAnother() async throws {
        let dates = try #require(doc["turns"]?["dates"])
        for c in list(dates, "cases") {
            let about = Comment(rawValue: s(c, "about")), decide = c["same"]?.flag
            let caseMails = list(c, "mails"), store = try Store.temporary(), time = date("2026-12-18T12:00:00+01:00")
            let folder = Folder(name: "Appointments", at: time)
            folder.state = .kept; store.context.insert(folder)
            let box = Box(caseMails.enumerated().map { i, m in mail(i + 1, m) }, own: own)
            var b = Mailbox(own, Provider(name: "Other", imap: "i", smtp: "s"))
            b.id = 1
            let m = model(["The matter goes on."], caseMails)
            var w = FolderWork(store: store, mail: MailDesk(boxes: { [b] }, works: { _ in true }, found: FoundAddresses(), open: { _ in box }), model: { FolderModel(room: 5_000) { m.ask($0, $1) } }, now: { time }, zone: zone, language: "English")
            var asked: [[String]] = []
            w.moved = { a, b in asked.append([a.words, b.words]); return decide }
            folder.mails = caseMails.enumerated().map { i, m in row(i + 1, m) { $0.place = .inside; $0.read = false; $0.readAt = nil } }
            try await w.read(folder.id)
            let state = FolderState(folder.mails, folder.entries, zone: zone)
            let current = state.timeline.filter { ($0.kind == .appointment || $0.kind == .deadline) && $0.current }.map { [$0.kind.rawValue, $0.value] }.sorted { $0.joined() < $1.joined() }
            let want = list(c, "current").map { $0.items?.compactMap(\.text) ?? [] }.sorted { $0.joined() < $1.joined() }
            #expect(current == want, about)
            #expect(!asked.isEmpty, about)
        }
    }

    final class MovedTick: @unchecked Sendable { var at: Date; init(_ at: Date) { self.at = at } }
    final class MovedAsked: @unchecked Sendable { var pairs: [(FolderEntry, FolderEntry)] = [] }
    func movedMail(_ id: String, _ at: String, _ subject: String, _ text: String, kind: String = "appointment", _ words: String, _ value: String,
                   from: String = "support@kestrel-laptops.example", name: String = "Kestrel Laptops") -> JSON {
        JSON.object([
            .init("id", .string(id)), .init("date", .string(at)), .init("from", .string(from)), .init("name", .string(name)),
            .init("subject", .string(subject)), .init("messageId", .string("<\(id)@mail.example>")), .init("references", .string("")), .init("auth", .string("pass")),
            .init("newsletter", .bool(false)), .init("links", .array([])), .init("text", .string(text)),
            .init("sort", .obj(("fits", .string("yes")), ("number", .string("KL-4471902")))), .init("place", .string("in")), .init("why", .string("")),
            .init("entries", .array([.object([.init("kind", .string(kind)), .init("quote", .string(text)), .init("words", .string(words)), .init("value", .string(value))])])),
        ])
    }
    func movedFixture(_ all: [JSON], _ says: [String] = [], _ moved: @escaping (FolderEntry, FolderEntry) async -> Bool?, name: String = "Fitting") async throws -> (work: FolderWork, folder: Folder, tick: MovedTick, model: FolderTests.Model) {
        let store = try Store.temporary(), at = date("2026-12-18T12:00:00+01:00"), tick = MovedTick(at)
        let folder = Folder(name: name, at: at)
        folder.state = .kept; store.context.insert(folder); try store.context.save()
        var box = Mailbox(own, Provider(name: "Other", imap: "i", smtp: "s")); box.id = 1
        let b = Box(all.enumerated().map { mail($0.offset + 1, $0.element) }, own: own)
        let m = model(says.isEmpty ? Array(repeating: "The fitting goes on.", count: 20) : says, all)
        var w = FolderWork(store: store, mail: MailDesk(boxes: { [box] }, works: { _ in true }, found: FoundAddresses(), open: { _ in b }), model: { FolderModel(room: 5_000) { m.ask($0, $1) } }, now: { tick.at }, zone: zone, language: "English")
        w.moved = moved
        return (w, folder, tick, m)
    }
    func putMails(_ f: Folder, _ all: [JSON], _ ids: [Int]) {
        f.mails = ids.map { id in row(id, all[id - 1]) { $0.place = .inside; $0.read = false; $0.readAt = nil } }
    }
    func currentAppointments(_ folder: Folder) -> [String] { state(folder).timeline.filter { $0.kind == .appointment && $0.current }.map(\.value).sorted() }

    @Test func movedAppointmentsAndDeadlinesUseKeptAnswersOnEveryPath() async throws {
        let a = movedMail("fit-a", "2026-12-14T09:00:00+01:00", "Repair fitting", "The fitting is on Tuesday 12 January 2027.", "Fitting", "2027-01-12")
        let b = movedMail("fit-b", "2026-12-15T09:00:00+01:00", "Repair fitting", "The fitting moved to Wednesday 20 January 2027.", "Fitting", "2027-01-20")
        let c = movedMail("fit-c", "2026-12-16T09:00:00+01:00", "Repair fitting", "The fitting moved again to Wednesday 27 January 2027.", "Fitting", "2027-01-27")
        let plain = movedMail("call", "2026-12-17T09:00:00+01:00", "Repair call", "They called about the fitting.", kind: "event", "Called them", "")
        // 1. Same words on two days: the question carries the day and the sentence, and answers apply per pair.
        for decide in [false, true] {
            let asked = MovedAsked()
            let f = try await movedFixture([a, b], [], { x, y in asked.pairs.append((x, y)); return decide })
            putMails(f.folder, [a, b], [1, 2])
            try await f.work.read(f.folder.id)
            #expect(asked.pairs.count == 1)
            let (x, y) = try #require(asked.pairs.first), q = FolderRead.moved(x, y).encoded
            #expect(q.contains("2027-01-12") && q.contains("2027-01-20") && q.contains(x.quote) && q.contains(y.quote) && q.contains("Fitting"))
            for k in ["kind", "label", "day", "time", "sentence"] { #expect(q.contains("\"\(k)\"")) }
            let s = state(f.folder)
            #expect(currentAppointments(f.folder) == (decide ? ["2027-01-20"] : ["2027-01-12", "2027-01-20"]))
            if decide {
                let old = try #require(f.folder.entries.first { $0.value == "2027-01-12" }), newer = try #require(f.folder.entries.first { $0.value == "2027-01-20" })
                #expect(s.changed(old)?.value == "2027-01-20" && s.before(newer)?.value == "2027-01-12")
            }
        }
        // 2. Take theirs after the person corrected the old day.
        do {
            let asked = MovedAsked()
            let f = try await movedFixture([a, b], [], { x, y in asked.pairs.append((x, y)); return true })
            putMails(f.folder, [a], [1])
            try await f.work.read(f.folder.id)
            var fit = try #require(f.folder.entries.first { $0.kind == .appointment })
            fit.value = "2027-01-13"
            f.tick.at += 1; await f.work.correct(f.folder, fit)
            f.tick.at += 1; f.folder.mails = f.folder.mails + [row(2, b) { $0.place = .inside; $0.read = false; $0.readAt = nil }]
            try await f.work.read(f.folder.id)
            let ask = try #require(state(f.folder).asks.first)
            await f.work.confirm(f.folder, ask.id)
            #expect(currentAppointments(f.folder) == ["2027-01-20"])
            let newer = try #require(f.folder.entries.first { $0.value == "2027-01-20" })
            #expect(state(f.folder).before(newer)?.value == "2027-01-13")
            #expect(!asked.pairs.isEmpty)
        }
        // A later unrelated appointment stands beside one the person corrected, and the question asks about the pair.
        do {
            let handover = movedMail("handover", "2026-12-15T09:00:00+01:00", "Handover", "The handover is on Wednesday 20 January 2027.", "Handover", "2027-01-20")
            let asked = MovedAsked()
            let f = try await movedFixture([a, handover], [], { x, y in asked.pairs.append((x, y)); return false })
            putMails(f.folder, [a], [1])
            try await f.work.read(f.folder.id)
            var fit = try #require(f.folder.entries.first { $0.kind == .appointment })
            fit.value = "2027-01-13"
            f.tick.at += 1; await f.work.correct(f.folder, fit)
            f.tick.at += 1; f.folder.mails = f.folder.mails + [row(2, handover) { $0.place = .inside; $0.read = false; $0.readAt = nil }]
            try await f.work.read(f.folder.id)
            let s = state(f.folder)
            #expect(s.timeline.filter { $0.kind == .appointment && $0.current }.map(\.value).sorted() == ["2027-01-13", "2027-01-20"])
            #expect(s.asks.isEmpty && !asked.pairs.isEmpty)
        }
        // 3. Take out and Undo use the kept answer.
        do {
            let f = try await movedFixture([a, b], [], { _, _ in true })
            putMails(f.folder, [a, b], [1, 2])
            try await f.work.read(f.folder.id)
            let newer = try #require(f.folder.entries.first { $0.value == "2027-01-20" })
            let old = await f.work.takeOut(f.folder, newer.id)
            #expect(currentAppointments(f.folder) == ["2027-01-12"])
            await f.work.undo(f.folder, entries: old)
            let restored = try #require(f.folder.entries.first { $0.value == "2027-01-20" })
            #expect(currentAppointments(f.folder) == ["2027-01-20"] && state(f.folder).before(restored)?.value == "2027-01-12")
        }
        // 4. A double move, with the last mail taken out, goes back to the day before.
        do {
            let f = try await movedFixture([a, b, c], [], { _, _ in true })
            putMails(f.folder, [a, b, c], [1, 2, 3])
            try await f.work.read(f.folder.id)
            #expect(currentAppointments(f.folder) == ["2027-01-27"])
            let last = try #require(f.folder.mails.first { $0.messageId == "<fit-c@mail.example>" })
            f.work.decide(f.folder, last.id, belongs: false)
            #expect(currentAppointments(f.folder) == ["2027-01-20"])
        }
        // 5. A move told in chat asks and replaces the old day.
        do {
            let asked = MovedAsked()
            let f = try await movedFixture([a], [], { x, y in asked.pairs.append((x, y)); return true })
            putMails(f.folder, [a], [1])
            try await f.work.read(f.folder.id)
            let said = "The fitting moved to Wednesday 20 January 2027."
            let chat = JSON.object([.init("entries", .array([.object([.init("mail", .string("1")), .init("kind", .string("appointment")), .init("quote", .string(said)), .init("words", .string("Fitting")), .init("value", .string("2027-01-20"))])]))])
            f.model.heard = answer([chat])
            _ = try await f.work.tell(f.folder.id, ChatLine(id: UUID(), at: f.tick.at + 1, text: said, mine: true))
            #expect(!asked.pairs.isEmpty && currentAppointments(f.folder) == ["2027-01-20"])
        }
        // 6. A second batch does not ask about an old pair again.
        do {
            let asked = MovedAsked()
            let f = try await movedFixture([a, b, plain], [], { x, y in asked.pairs.append((x, y)); return true })
            putMails(f.folder, [a, b], [1, 2])
            try await f.work.read(f.folder.id)
            let first = asked.pairs.count
            #expect(first == 1)
            f.folder.mails = f.folder.mails + [row(3, plain) { $0.place = .inside; $0.read = false; $0.readAt = nil }]
            try await f.work.read(f.folder.id)
            #expect(asked.pairs.count == first)
        }
        // 7. A move added as a letter or paper asks and replaces the old day.
        do {
            let asked = MovedAsked()
            let f = try await movedFixture([a], [], { x, y in asked.pairs.append((x, y)); return true })
            putMails(f.folder, [a], [1])
            try await f.work.read(f.folder.id)
            let added = FolderEntry(kind: .appointment, words: "Fitting", value: "2027-01-20", quote: "The fitting moved to Wednesday 20 January 2027.", mail: -1, letter: UUID(), at: f.tick.at + 1)
            await f.work.add(f.folder, [added])
            #expect(!asked.pairs.isEmpty && currentAppointments(f.folder) == ["2027-01-20"])
        }
        // 8. Two current promised days: the first missed is late and its silence reminder comes on the next day.
        do {
            let p1 = movedMail("parts", "2026-12-14T09:00:00+01:00", "Parts", "The parts are promised by Sunday 10 January 2027.", kind: "deadline", "Parts arrive", "2027-01-10")
            let p2 = movedMail("invoice", "2026-12-15T09:00:00+01:00", "Invoice", "The invoice is promised by Wednesday 20 January 2027.", kind: "deadline", "Invoice arrives", "2027-01-20")
            let f = try await movedFixture([p1, p2], [], { _, _ in false })
            putMails(f.folder, [p1, p2], [1, 2])
            try await f.work.read(f.folder.id)
            let s = state(f.folder)
            #expect(Set(s.timeline.filter { $0.kind == .deadline && $0.current }.map(\.value)) == ["2027-01-10", "2027-01-20"])
            let remind = FolderRemind(s, FolderTold(), seen: date("2027-01-01T00:00:00+01:00"), now: Moment(date("2027-01-11T12:00:00+01:00"), zone))
            #expect(remind.late)
            #expect(remind.waiting().contains { $0.kind == .silence && $0.at.day.iso == "2027-01-11" })
        }
    }

    final class DoneFlag: @unchecked Sendable { var value = false }

    @Test func aRepeatedMailOfTheSameAppointmentStaysOnce() async throws {
        let text = "The fitting is on Tuesday 12 January 2027 at 09:00."
        let a = movedMail("fit-a", "2026-12-14T09:00:00+01:00", "Repair fitting", text, "Fitting", "2027-01-12T09:00")
        let b = movedMail("fit-b", "2026-12-15T09:00:00+01:00", "Repair fitting again", text, "Fitting", "2027-01-12T09:00")
        let asked = MovedAsked()
        let f = try await movedFixture([a, b], [], { x, y in asked.pairs.append((x, y)); return nil })
        putMails(f.folder, [a, b], [1, 2])
        try await f.work.read(f.folder.id)
        #expect(asked.pairs.isEmpty, "equal appointments are settled in code and not asked")
        #expect(currentAppointments(f.folder) == ["2027-01-12T09:00"])
    }

    @Test func aMoveOfTimeOnTheSameDayIsAskedAsMovedOrToldAgain() async throws {
        #expect(FolderRead.moved.words.contains("told again") && FolderRead.moved.words.contains("time"))
        let a = movedMail("fit-a", "2026-12-14T09:00:00+01:00", "Repair fitting", "The fitting is on Tuesday 12 January 2027 at 10:00.", "Fitting", "2027-01-12T10:00")
        let b = movedMail("fit-b", "2026-12-15T09:00:00+01:00", "Repair fitting moved", "The fitting moved to Tuesday 12 January 2027 at 11:00.", "Fitting", "2027-01-12T11:00")
        let asked = MovedAsked()
        let f = try await movedFixture([a, b], [], { x, y in asked.pairs.append((x, y)); return true })
        putMails(f.folder, [a, b], [1, 2])
        try await f.work.read(f.folder.id)
        #expect(asked.pairs.count == 1 && currentAppointments(f.folder) == ["2027-01-12T11:00"])
    }

    @Test func aCorrectionDropsItsKeptAnswerAndLink() async throws {
        let a = movedMail("fit-a", "2026-12-14T09:00:00+01:00", "Repair fitting", "The fitting is on Tuesday 12 January 2027.", "Fitting", "2027-01-12")
        let b = movedMail("fit-b", "2026-12-15T09:00:00+01:00", "Repair fitting moved", "The fitting moved to Wednesday 20 January 2027.", "Fitting", "2027-01-20")
        let f = try await movedFixture([a, b], [], { _, _ in true })
        putMails(f.folder, [a, b], [1, 2])
        try await f.work.read(f.folder.id)
        #expect(currentAppointments(f.folder) == ["2027-01-20"])
        var newer = try #require(f.folder.entries.first { $0.value == "2027-01-20" })
        newer.words = "Handover"
        f.tick.at += 1; await f.work.correct(f.folder, newer)
        #expect(currentAppointments(f.folder) == ["2027-01-12", "2027-01-20"])
        #expect(f.folder.told.movedSame.isEmpty, "the kept answer of the changed entry is gone")
    }

    @Test func aNewEntryIsHeldAgainstEveryCorrectedEntry() async throws {
        let a = movedMail("fit-a", "2026-12-14T09:00:00+01:00", "Repair fitting", "The fitting is on Tuesday 12 January 2027.", "Fitting", "2027-01-12")
        let h = movedMail("handover", "2026-12-15T09:00:00+01:00", "Repair handover", "The handover is on Wednesday 20 January 2027.", "Handover", "2027-01-20")
        let c = movedMail("fit-c", "2026-12-16T09:00:00+01:00", "Repair fitting moved", "The fitting moved to Monday 25 January 2027.", "Fitting", "2027-01-25")
        let f = try await movedFixture([a, h, c], [], { x, y in Set([x.value, y.value]) == Set(["2027-01-13", "2027-01-25"]) })
        putMails(f.folder, [a], [1])
        try await f.work.read(f.folder.id)
        var fit = try #require(f.folder.entries.first { $0.kind == .appointment })
        fit.value = "2027-01-13"; f.tick.at += 1; await f.work.correct(f.folder, fit)
        f.tick.at += 1; f.folder.mails.append(row(2, h) { $0.place = .inside; $0.read = false; $0.readAt = nil })
        try await f.work.read(f.folder.id)
        var handover = try #require(f.folder.entries.first { $0.value == "2027-01-20" })
        handover.value = "2027-01-21"; f.tick.at += 1; await f.work.correct(f.folder, handover)
        f.tick.at += 1; f.folder.mails.append(row(3, c) { $0.place = .inside; $0.read = false; $0.readAt = nil })
        try await f.work.read(f.folder.id)
        let s = state(f.folder)
        #expect(s.asks.contains { $0.value == "2027-01-25" }, "the move is held against the corrected fitting")
        #expect(currentAppointments(f.folder) == ["2027-01-13", "2027-01-21"])
    }

    @Test func aCorrectedDayStillAsksWithoutADecisionModel() async throws {
        let a = movedMail("clean-a", "2026-12-14T09:00:00+01:00", "Cleaning", "The cleaning is on Tuesday 9 February 2027.", "Cleaning", "2027-02-09", from: "desk@canal-dental.example", name: "Canal Dental")
        let b = movedMail("clean-b", "2026-12-15T09:00:00+01:00", "Cleaning moved", "The cleaning moved to Thursday 18 February 2027.", "Cleaning", "2027-02-18", from: "desk@canal-dental.example", name: "Canal Dental")
        let f = try await movedFixture([a, b], [], { _, _ in nil }, name: "Canal Dental")
        putMails(f.folder, [a], [1])
        try await f.work.read(f.folder.id)
        var cleaning = try #require(f.folder.entries.first { $0.kind == .appointment })
        cleaning.value = "2027-02-10"
        f.tick.at += 1; await f.work.correct(f.folder, cleaning)
        f.tick.at += 1; f.folder.mails = f.folder.mails + [row(2, b) { $0.place = .inside; $0.read = false; $0.readAt = nil }]
        try await f.work.read(f.folder.id)
        let s = state(f.folder)
        #expect(s.asks.contains { $0.kind == .appointment && $0.value == "2027-02-18" })
        #expect(currentAppointments(f.folder) == ["2027-02-10"])

        let da = movedMail("results-a", "2026-12-14T09:00:00+01:00", "Results", "The results arrive on Tuesday 9 February 2027.", kind: "deadline", "Results arrive", "2027-02-09", from: "desk@canal-dental.example", name: "Canal Dental")
        let db = movedMail("results-b", "2026-12-15T09:00:00+01:00", "Results moved", "The results moved to Thursday 18 February 2027.", kind: "deadline", "Results arrive", "2027-02-18", from: "desk@canal-dental.example", name: "Canal Dental")
        let d = try await movedFixture([da, db], [], { _, _ in nil }, name: "Canal Dental")
        putMails(d.folder, [da], [1])
        try await d.work.read(d.folder.id)
        var results = try #require(d.folder.entries.first { $0.kind == .deadline })
        results.value = "2027-02-10"
        d.tick.at += 1; await d.work.correct(d.folder, results)
        d.tick.at += 1; d.folder.mails = d.folder.mails + [row(2, db) { $0.place = .inside; $0.read = false; $0.readAt = nil }]
        try await d.work.read(d.folder.id)
        let ds = state(d.folder)
        #expect(ds.asks.contains { $0.kind == .deadline && $0.value == "2027-02-18" })
        #expect(ds.promised?.value == "2027-02-10")
    }

    @Test func takingTheirsReplacesACorrectedDay() async throws {
        let a = movedMail("clean-a", "2026-12-14T09:00:00+01:00", "Cleaning", "The cleaning is on Tuesday 9 February 2027.", "Cleaning", "2027-02-09", from: "desk@canal-dental.example", name: "Canal Dental")
        let b = movedMail("clean-b", "2026-12-15T09:00:00+01:00", "Cleaning moved", "The cleaning moved to Thursday 18 February 2027.", "Cleaning", "2027-02-18", from: "desk@canal-dental.example", name: "Canal Dental")
        let f = try await movedFixture([a, b], [], { _, _ in nil }, name: "Canal Dental")
        putMails(f.folder, [a], [1])
        try await f.work.read(f.folder.id)
        var cleaning = try #require(f.folder.entries.first { $0.kind == .appointment })
        cleaning.value = "2027-02-10"
        f.tick.at += 1; await f.work.correct(f.folder, cleaning)
        f.tick.at += 1; f.folder.mails = f.folder.mails + [row(2, b) { $0.place = .inside; $0.read = false; $0.readAt = nil }]
        try await f.work.read(f.folder.id)
        let ask = try #require(state(f.folder).asks.first { $0.value == "2027-02-18" })
        await f.work.confirm(f.folder, ask.id)
        let s = state(f.folder)
        #expect(s.asks.isEmpty && currentAppointments(f.folder) == ["2027-02-18"])
        let old = try #require(f.folder.entries.first { $0.value == "2027-02-10" })
        #expect(s.changed(old)?.value == "2027-02-18")
    }

    /// Two days of the person in one folder, on a server without a decision model: the later mail is about the one it names.
    @Test func theirsReplacesTheCorrectedDayWithTheSameNameAndNotTheNewestOne() async throws {
        func one(_ n: Int, _ words: String, _ value: String) -> JSON {
            movedMail("two-\(n)", "2026-12-\(13 + n)T09:00:00+01:00", "Mail \(n)", "\(words): \(FolderCheck.date(value)!.full).", words, value, from: "desk@canal-dental.example", name: "Canal Dental")
        }
        let all = [one(1, "Cleaning", "2027-02-09"), one(2, "Eye test", "2027-03-02"), one(3, "Cleaning", "2027-02-18")]
        let f = try await movedFixture(all, [], { _, _ in nil }, name: "Canal Dental")
        for (n, fix) in [(1, "2027-02-10"), (2, "2027-03-03"), (3, "")] {
            f.tick.at += 1; f.folder.mails = f.folder.mails + [row(n, all[n - 1]) { $0.place = .inside; $0.read = false; $0.readAt = nil }]
            try await f.work.read(f.folder.id)
            guard !fix.isEmpty else { continue }
            var e = try #require(f.folder.entries.first { $0.kind == .appointment && $0.mail == n }); e.value = fix
            f.tick.at += 1; await f.work.correct(f.folder, e)
        }
        let ask = try #require(state(f.folder).asks.first)
        #expect(state(f.folder).asks.count == 1 && state(f.folder).against(ask)?.value == "2027-02-10", "the question names the day that would go")
        await f.work.confirm(f.folder, ask.id)
        #expect(currentAppointments(f.folder) == ["2027-02-18", "2027-03-03"])
    }

    @Test func anUnrelatedEntryStaysUnaskedWhenNotTheSame() async throws {
        let a = movedMail("clean-a", "2026-12-14T09:00:00+01:00", "Cleaning", "The cleaning is on Tuesday 9 February 2027.", "Cleaning", "2027-02-09", from: "desk@canal-dental.example", name: "Canal Dental")
        let b = movedMail("check-b", "2026-12-15T09:00:00+01:00", "Dental check-up", "The check-up is on Thursday 18 February 2027.", "Check-up", "2027-02-18", from: "desk@canal-dental.example", name: "Canal Dental")
        let f = try await movedFixture([a, b], [], { _, _ in false }, name: "Canal Dental")
        putMails(f.folder, [a], [1])
        try await f.work.read(f.folder.id)
        var cleaning = try #require(f.folder.entries.first { $0.kind == .appointment })
        cleaning.value = "2027-02-10"
        f.tick.at += 1; await f.work.correct(f.folder, cleaning)
        f.tick.at += 1; f.folder.mails = f.folder.mails + [row(2, b) { $0.place = .inside; $0.read = false; $0.readAt = nil }]
        try await f.work.read(f.folder.id)
        let s = state(f.folder)
        #expect(s.asks.isEmpty)
        #expect(currentAppointments(f.folder) == ["2027-02-10", "2027-02-18"])
    }

    @Test func aChainShowsTheDayThatHoldsOnTheOldRow() async throws {
        let a = movedMail("fit-a", "2026-12-14T09:00:00+01:00", "Repair fitting", "The fitting is on Tuesday 12 January 2027.", "Fitting", "2027-01-12")
        let b = movedMail("fit-b", "2026-12-15T09:00:00+01:00", "Repair fitting moved", "The fitting moved to Wednesday 20 January 2027.", "Fitting", "2027-01-20")
        let c = movedMail("fit-c", "2026-12-16T09:00:00+01:00", "Repair fitting moved again", "The fitting moved again to Wednesday 27 January 2027.", "Fitting", "2027-01-27")
        let f = try await movedFixture([a, b, c], [], { _, _ in true })
        putMails(f.folder, [a, b, c], [1, 2, 3])
        try await f.work.read(f.folder.id)
        let s = state(f.folder), old = try #require(f.folder.entries.first { $0.value == "2027-01-12" })
        #expect(s.changed(old)?.value == "2027-01-27")
        #expect(FolderWords.now(s.changed(old), old) == "Wed 27 Jan")
    }

    @Test func silenceFollowsEveryPromiseWhenThereIsANextStep() throws {
        var other = FolderMail(id: 1, box: 1, uid: 1, messageId: "<m1@mail.example>", sender: "help@shop.example", name: "Shop", subject: "Contract", at: date("2027-01-01T10:00:00+01:00"), text: "The contract is settled.")
        other.place = .inside; other.read = true; other.readAt = other.at
        var answer = FolderMail(id: 2, box: 1, uid: 2, messageId: "<m2@mail.example>", sender: own, name: "You", subject: "Re: Contract", at: date("2027-01-02T10:00:00+01:00"), text: "I answered about the contract.")
        answer.place = .inside; answer.own = true; answer.read = true; answer.readAt = answer.at
        let entries = [
            FolderEntry(id: 1, kind: .step, label: "answer", words: "Answer about the contract", value: "", yours: true, due: "2027-01-05", quote: "The contract is settled.", mail: 1, at: other.at),
            FolderEntry(id: 2, kind: .deadline, words: "Parts arrive", value: "2027-01-10", quote: "The parts are promised by 10 January.", mail: 1, at: other.at),
            FolderEntry(id: 3, kind: .deadline, words: "Invoice arrives", value: "2027-01-20", quote: "The invoice is promised by 20 January.", mail: 1, at: other.at),
            FolderEntry(id: 4, kind: .event, label: FolderEntry.done, words: FolderState.did("Answer about the contract"), quote: FolderEntry.answered, mail: 2, at: answer.at),
        ]
        let s = FolderState([other, answer], entries, zone: zone)
        #expect(s.next?.words == "You answered. Wait for Shop" && s.next?.by?.iso == "2027-01-20")
        let remind = FolderRemind(s, .init(), seen: other.at, now: try #require(Moment("2027-01-11T12:00:00+01:00")))
        #expect(remind.waiting().contains { $0.kind == .silence && $0.at.day.iso == "2027-01-11" })
    }

    @Test func aPersonsEditIsImmediateWhenTheDecisionModelDoesNotAnswer() async throws {
        let f = try await Following(self)
        let a = movedMail("fit-a", "2026-12-14T09:00:00+01:00", "Repair fitting", "The fitting is on Tuesday 12 January 2027.", "Fitting", "2027-01-12")
        let b = movedMail("fit-b", "2026-12-15T09:00:00+01:00", "Repair fitting moved", "The fitting moved to Wednesday 20 January 2027.", "Fitting", "2027-01-27")
        let folder = Folder(name: "Fitting", at: f.time)
        folder.state = .kept
        folder.mails = [row(1, a) { $0.place = .inside; $0.read = true; $0.readAt = $0.at }, row(2, b) { $0.place = .inside; $0.read = true; $0.readAt = $0.at }]
        folder.entries = [
            FolderEntry(id: 1, kind: .appointment, words: "Fitting", value: "2027-01-12", quote: "The fitting is on Tuesday 12 January 2027.", mail: 1, at: date("2026-12-14T09:00:00+01:00")),
            FolderEntry(id: 2, kind: .appointment, words: "Fitting", value: "2027-01-20", quote: "The fitting moved to Wednesday 20 January 2027.", mail: 2, at: date("2026-12-15T09:00:00+01:00")),
        ]
        f.store.context.insert(folder); try? f.store.context.save()
        let asked = intBox()
        f.work.moved = { _, _ in asked.value += 1; try? await Task.sleep(for: .seconds(30)); return nil }
        let edited = folder.entries[0]
        try await done("correct") { _ = await f.work.correct(folder, { var e = edited; e.value = "2027-01-13"; return e }()) }
        try await done("take out") { _ = await f.work.takeOut(folder, 2) }
        try await done("undo") { await f.work.undo(folder, entries: [folder.entries[0]]) }
        try await done("confirm") { await f.work.confirm(folder, 1) }
        #expect(asked.value == 0 && folder.entries.contains { $0.value == "2027-01-13" })
    }
    private func intBox() -> IntBox { IntBox() }
    final class IntBox: @unchecked Sendable { var value = 0 }

    @Test func aFolderClosedDuringTheCallsLeavesTheMailToBeRead() async throws {
        let store = try Store.temporary(), at = date("2026-12-18T12:00:00+01:00"), a = movedMail("fit-a", "2026-12-14T09:00:00+01:00", "Repair fitting", "The fitting is on Tuesday 12 January 2027.", "Fitting", "2027-01-12")
        let folder = Folder(name: "Fitting", at: at)
        folder.state = .kept; folder.mails = [row(1, a) { $0.place = .inside; $0.read = false; $0.readAt = nil }]
        folder.entries = [FolderEntry(id: 1, kind: .appointment, words: "Fitting", value: "2027-01-05", quote: "The fitting is on 5 January.", mail: 0, at: at.addingTimeInterval(-86_400))]
        store.context.insert(folder); try store.context.save()
        var b = Mailbox(own, Provider(name: "Other", imap: "i", smtp: "s")); b.id = 1
        let box = Box([mail(1, a)], own: own), base = model(["The fitting goes on."], [a])
        var close = true
        var desk = FolderWork(store: store, mail: MailDesk(boxes: { [b] }, works: { _ in true }, found: FoundAddresses(), open: { _ in box }),
            model: { FolderModel(room: 5_000) { system, user in base.ask(system, user) } }, now: { at }, zone: zone, language: "English")
        desk.moved = { _, _ in
            if close { close = false; folder.state = .closed; try? store.context.save() }
            return nil
        }
        try? await desk.read(folder.id)
        #expect(folder.mails.first?.why == nil, "no mark stays on the mail")
        #expect(!folder.entries.contains { $0.value == "2027-01-12" })
        folder.state = .kept; try? store.context.save()
        try await desk.read(folder.id)
        #expect(currentAppointments(folder).contains("2027-01-12"))
    }

    @Test func aRestoredAppointmentIsFoundByTheChatTools() throws {
        let store = try Store.temporary(), at = date("2026-12-18T12:00:00+01:00"), folder = Folder(name: "Fitting", at: at)
        var old = FolderEntry(id: 3, kind: .appointment, words: "Fitting", value: "2027-01-12", quote: "The fitting is on 12 January.", mail: 0, at: at)
        old.replaced = 5
        let newer = FolderEntry(id: 5, kind: .appointment, words: "Fitting", value: "2027-01-20", quote: "The fitting moved to 20 January.", mail: 0, at: at.addingTimeInterval(1_000))
        folder.state = .kept; folder.entries = [old, newer]
        store.context.insert(folder); try store.context.save()
        var b = Mailbox(own, Provider(name: "Other", imap: "i", smtp: "s")); b.id = 1
        let box = Box([], own: own)
        let w = FolderWork(store: store, mail: MailDesk(boxes: { [b] }, works: { _ in true }, found: FoundAddresses(), open: { _ in box }),
            model: { FolderModel(room: 5_000) { _, _ in "{}" } }, now: { at }, zone: zone, language: "English")
        let live = w.liveEntries(folder.id).filter { $0.replaced == nil }
        #expect(live.filter { $0.kind == .appointment }.map(\.value).sorted() == ["2027-01-12", "2027-01-20"])
        let (picked, reply) = FolderTool.pickEntry("2027-01-12", fallback: "", live: live)
        #expect(reply == "" && picked?.value == "2027-01-12")
    }

    @Test func aCancelledReadLeavesTheMailToBeRead() async throws {
        let store = try Store.temporary(), at = date("2026-12-18T12:00:00+01:00"), a = movedMail("fit-a", "2026-12-14T09:00:00+01:00", "Repair fitting", "The fitting is on Tuesday 12 January 2027.", "Fitting", "2027-01-12")
        let folder = Folder(name: "Fitting", at: at)
        folder.state = .kept; folder.mails = [row(1, a) { $0.place = .inside; $0.read = false; $0.readAt = nil }]; folder.next = 2
        store.context.insert(folder); try store.context.save()
        var b = Mailbox(own, Provider(name: "Other", imap: "i", smtp: "s")); b.id = 1
        let box = Box([mail(1, a)], own: own), base = model(Array(repeating: "The fitting goes on.", count: 5), [a])
        var cancels = true
        let w = FolderWork(store: store, mail: MailDesk(boxes: { [b] }, works: { _ in true }, found: FoundAddresses(), open: { _ in box }),
                           model: { FolderModel(room: 5_000) { system, user in
                               if system == FolderRead.entries("English"), cancels { cancels = false; throw CancellationError() }
                               return base.ask(system, user)
                           } }, now: { at }, zone: zone, language: "English")
        do { try await w.read(folder.id); Issue.record("the read was cancelled") } catch is CancellationError {}
        #expect(folder.mails.first?.why == nil && folder.mails.first?.read == false)
        try await w.read(folder.id)
        #expect(folder.mails.first?.why == nil && folder.mails.first?.read == true)
        #expect(currentAppointments(folder) == ["2027-01-12"])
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
