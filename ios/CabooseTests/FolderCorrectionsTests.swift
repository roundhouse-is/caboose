import Foundation
import Testing
@testable import Caboose

/// A thread of three mails about a bicycle frame, read one after the other, with the person's corrections in between. The model takes the
/// complaint for the case and the case for the complaint, and names both again in each mail. Android has the same test.
@MainActor struct FolderCorrectionsTests {
    let zone = TimeZone(identifier: "Europe/Berlin")!, own = "me@post.example", shop = "claims@veloworks.example"
    func date(_ t: String) -> Date { When.date(t) ?? .distantPast }

    struct Letter { let uid: Int, at: String, subject: String, text: String, files: [String], answer: [JSON] }
    static func e(_ kind: String, _ quote: String, _ words: String, value: String = "", label: String = "", who: String = "", due: String = "") -> JSON {
        var f: [JSON.Field] = [.init("kind", .string(kind)), .init("quote", .string(quote)), .init("words", .string(words))]
        if !value.isEmpty { f.append(.init("value", .string(value))) }
        if !label.isEmpty { f.append(.init("label", .string(label))) }
        if !who.isEmpty { f.append(.init("who", .string(who))) }
        if !due.isEmpty { f.append(.init("last_day", .string(due))) }
        return .object(f)
    }
    let thread = [
        Letter(uid: 1, at: "2026-11-30T10:00:00+01:00", subject: "Complaint C-30117 - case 77810452",
               text: "We registered your complaint C-30117.\nYour case number is 77810452.\nVelo Works, claims desk\nPlease back up the bike computer before you bring it.", files: [],
               answer: [e("number", "We registered your complaint C-30117.", "Case number", value: "C-30117", label: "case"), e("number", "Your case number is 77810452.", "Complaint ID", value: "77810452", label: "other"),
                        e("person", "Velo Works, claims desk", "The bike shop", value: "Velo Works"), e("todo", "Please back up the bike computer before you bring it.", "Back up the bike computer", who: "owner")]),
        Letter(uid: 2, at: "2026-12-02T09:00:00+01:00", subject: "Re: Complaint C-30117 - case 77810452",
               text: "Thank you, we have the bike.\nYour case 77810452 is with our workshop.\nPlease back up the bike computer before you bring it.\nWe will call you about the frame.", files: ["frame-0412.jpg"],
               answer: [
                   // The subject is not in the text, so this one cannot be held against its sentence.
                   e("number", "Re: Complaint C-30117 - case 77810452", "Case number", value: "C-30117", label: "case"),
                   // A number called an account is new to the folder by the rules, until it is known.
                   e("number", "Your case 77810452 is with our workshop.", "Customer account", value: "77810452", label: "account"),
                   e("todo", "Please back up the bike computer before you bring it.", "Back up the bike computer", who: "owner"),
                   e("todo", "Please see the attached picture.", "Send the attachment frame-0412.jpg", who: "owner")]),
        Letter(uid: 3, at: "2026-12-04T15:00:00+01:00", subject: "Re: Complaint C-30117 - case 77810452",
               text: "Your complaint C-30117 is accepted.\nVelo Works, claims desk\nThe new frame comes on 11 December 2026.", files: [],
               answer: [e("number", "Your complaint C-30117 is accepted.", "Case number", value: "C-30117", label: "case"), e("person", "Velo Works, claims desk", "Claims desk", value: "Velo Works"),
                        e("promise", "The new frame comes on 11 December 2026.", "New frame", value: "2026-12-11")]),
    ]

    func mail(_ l: Letter) -> Mail {
        var p = Parsed(text: l.text, links: [])
        p.headers["references"] = l.uid > 1 ? "<m1@veloworks.example>" : ""
        p.attachments = l.files.map { .init(name: $0, size: 400_000) }
        return Mail(uid: l.uid, from: shop, name: "Velo Works", to: own, subject: l.subject, date: date(l.at), id: "<m\(l.uid)@veloworks.example>", unread: false, parsed: p)
    }

    final class Thread {
        let store: Store, folder: Folder, box: FolderTests.Box, model: FolderTests.Model, letters: [Letter]
        var time: Date
        private(set) var work: FolderWork!
        var owned: [[String]] = []
        init(_ t: FolderCorrectionsTests, _ letters: [Letter]? = nil, owner: @escaping (String, String) async -> Bool? = { _, _ in nil }, same: @escaping (String, String) async -> Bool? = { _, _ in nil }) throws {
            store = try Store.temporary(); time = t.date("2026-11-30T12:00:00+01:00")
            folder = Folder(name: "Frame claim", at: time); folder.state = .kept; store.context.insert(folder)
            let box = FolderTests.Box([], own: t.own), zone = t.zone, thread = letters ?? t.thread
            self.letters = thread
            self.box = box
            model = FolderTests.Model([]) { system, user in
                guard system.hasPrefix("You read mails") else { return "" }
                let all = Finder(#"<email_data id="(\d+)"[^\n]*\n[^\n]*\nfrom: [^\n]*\nsubject: [^\n]*\ndate: \w+ (\d+)"#).groups(user).flatMap { g in
                    thread.first { Day(When.date($0.at) ?? .distantPast, zone).day == Int(g[2] ?? "") }?.answer.map { JSON.object(($0.fields ?? []) + [.init("mail", .string(g[1] ?? ""))]) } ?? []
                }
                return JSON.obj(("entries", .array(all))).encoded
            }
            var b = Mailbox(t.own, Provider(name: "Other", imap: "i", smtp: "s"))
            b.id = 1
            let model = model
            work = FolderWork(store: store, mail: MailDesk(boxes: { [b] }, works: { _ in true }, found: FoundAddresses(), open: { _ in box }), model: { FolderModel(room: 8_000) { model.ask($0, $1) } }, now: { [unowned self] in time }, zone: zone, language: "English")
            work.owner = { [unowned self] line, task in owned.append([line, task]); return await owner(line, task) }
            work.same = same
        }
    }

    func came(_ t: Thread, _ n: Int, at: String) async throws {
        t.time = date(at)
        let l = t.letters[n - 1], m = mail(l)
        t.box.items.append(m)
        var r = FolderMail(id: t.folder.numbered(), box: 1, uid: l.uid, messageId: m.id, refs: [], sender: shop, name: "Velo Works", subject: l.subject, at: date(l.at), text: l.text)
        r.place = .inside; r.fits = .yes; r.found = t.time
        t.folder.mails = t.folder.mails + [r]
        try await t.work.read(t.folder.id)
    }
    func state(_ t: Thread) -> FolderState { FolderState(t.folder.mails, t.folder.entries, zone: zone) }
    func entry(_ t: Thread, _ value: String) throws -> FolderEntry { try #require(t.folder.entries.first { $0.value == value }) }

    @Test func whatThePersonPutRightStaysRightAcrossTheThread() async throws {
        let t = try Thread(self)
        try await came(t, 1, at: "2026-11-30T12:00:00+01:00")
        var complaint = try entry(t, "C-30117"), case_ = try entry(t, "77810452")
        t.time = date("2026-12-01T08:00:00+01:00")
        complaint.label = "other"; complaint.words = "Complaint ID"; t.work.correct(t.folder, complaint)
        case_.label = "case"; case_.words = "Case number"; t.work.correct(t.folder, case_)
        t.work.takeOut(t.folder, try #require(t.folder.entries.first { $0.kind == .person }).id)
        #expect(t.work.done(t.folder) != nil, "the step was the person's")
        let seen = t.time
        try await came(t, 2, at: "2026-12-02T12:00:00+01:00"); try await came(t, 3, at: "2026-12-04T18:00:00+01:00")

        let s = state(t)
        #expect(s.numbers.map { [$0.value, FolderWords.label($0)] } == [["C-30117", "Complaint ID"], ["77810452", "Case number"]], "each number once, as the person named it")
        #expect(s.numbers.allSatisfy { $0.mine && $0.sure }, "the person's word stands")
        #expect(!s.numbers.contains { $0.kind == .person }, "a name taken out stays out")
        #expect(!s.news(seen).entries.contains { $0.kind == .number || $0.kind == .person }, "no number is news again")
        #expect(s.next?.yours != true, "done is done, also when a later mail asks again")
        #expect(s.promised?.value == "2026-12-11")
    }

    @Test func theModelIsToldTheFilesOfAMailAndWhatTheFolderKnows() async throws {
        let t = try Thread(self)
        try await came(t, 1, at: "2026-11-30T12:00:00+01:00")
        var complaint = try entry(t, "C-30117")
        t.time = date("2026-12-01T08:00:00+01:00")
        complaint.label = "other"; complaint.words = "Complaint ID"; t.work.correct(t.folder, complaint); t.work.done(t.folder)
        try await came(t, 2, at: "2026-12-02T12:00:00+01:00")
        let reads = zip(t.model.asked, t.model.inputs).filter { $0.0.hasPrefix("You read mails") }
        try #require(reads.count == 2)
        let (first, second) = (reads[0], reads[1])
        #expect(first.0 == second.0, "the system prompt never changes")
        #expect(!first.1.contains("\nfiles: "), "no file came with the first")
        let fence = second.1.components(separatedBy: "subject: Re: Complaint C-30117")[1].components(separatedBy: "</email_data>")[0]
        #expect(fence.contains("\nfiles: frame-0412.jpg\n"), Comment(rawValue: fence))
        let known = try #require(second.1.components(separatedBy: "<email_data id=\"folder\"").last)
        #expect(second.1.trimmingCharacters(in: .whitespacesAndNewlines).hasSuffix("</email_data>") && !known.contains("id=\"1\""), "it comes last")
        #expect(known.contains(#"{"kind":"number","label":"other","words":"Complaint ID","value":"C-30117","owner":"set"}"#), Comment(rawValue: known))
        #expect(known.contains(#"{"kind":"todo","words":"Back up the bike computer","owner":"done"}"#), Comment(rawValue: known))
        #expect(known.contains(#""value":"77810452"}"#), "a number that the person did not touch is known too")
        #expect(!t.folder.entries.contains { $0.words.contains("frame-0412") }, "a step without its sentence is not kept")
        let l = t.folder.entries
        #expect(FolderRead.known(l) == FolderRead.known(l.reversed()), "the same folder tells the same")
    }

    @Test func aFileOfAMailIsToldAsOneThatCame() {
        let m = FolderMail(id: 5, box: 1, uid: 2, messageId: "<m2@veloworks.example>", refs: [], sender: shop, name: "Velo Works", subject: "Re: Complaint", at: date(thread[1].at), text: thread[1].text)
        var paper = FolderPapers.of(m, "frame-0412.jpg", nil, nil, now: .now)
        paper.id = 6; paper.text = "Frame, left side"
        let input = FolderRead.input("Frame claim", [.init(mail: paper, text: paper.text)], zone: zone)
        #expect(input.contains("file=\"attached\"") && input.contains("from: Velo Works <\(shop)>") && input.contains("subject: frame-0412.jpg\n"), Comment(rawValue: input))
        paper.own = true
        #expect(FolderRead.input("Frame claim", [.init(mail: paper, text: paper.text)], zone: zone).contains("by=\"person\" file=\"attached\""), "one the person sent")
    }

    @Test func aStepIsHeldBackOnlyWhenItsSentenceIsNotThere() throws {
        let m = FolderMail(id: 1, box: 1, uid: 2, messageId: "<m2@veloworks.example>", refs: [], sender: shop, name: "Velo Works", subject: "Re: Complaint", at: date(thread[1].at), text: thread[1].text)
        func step(_ quote: String, _ last: String = "") throws -> [FolderEntry] {
            let o = JSON.object((Self.e("todo", quote, "Bring the receipt", who: "owner").fields ?? []) + [.init("mail", .string("1")), .init("last_day", .string(last))])
            return try #require(FolderRead.parsed(JSON.obj(("entries", .array([o]))).encoded, [.init(mail: m, text: m.text)], zone: zone))
        }
        #expect(try step("Please bring the receipt.").isEmpty, "not in the mail")
        #expect(try step("We will call you about the frame.", "2026-12-09").map(\.doubt) == [.compare], "there, with a day it does not name")
        #expect(try step("We will call you about the frame.").map(\.doubt) == [nil], "there")
    }

    /// The thread, with the step of the second mail in other words.
    var reworded: [Letter] {
        thread.enumerated().map { i, l in
            i != 1 ? l : Letter(uid: l.uid, at: l.at, subject: l.subject, text: l.text, files: l.files, answer: l.answer.map {
                $0["words"]?.text == "Back up the bike computer" ? Self.e("todo", $0["quote"]?.text ?? "", "Save the data of your bike computer first", who: "owner") : $0
            })
        }
    }
    func step(_ words: String, _ due: String = "", at: Int = 1) -> FolderEntry {
        FolderEntry(kind: .step, words: words, yours: true, due: due, quote: "", mail: at, at: Date(timeIntervalSince1970: Double(at)))
    }
    func steps(_ t: Thread) -> [FolderEntry] { state(t).timeline.filter { $0.kind == .step }.sorted { $0.at < $1.at } }

    @Test func aStepAskedAgainInTheSameWordsStrikesNothing() async throws {
        let t = try Thread(self)
        try await came(t, 1, at: "2026-11-30T12:00:00+01:00"); try await came(t, 2, at: "2026-12-02T12:00:00+01:00")
        let s = state(t), l = steps(t)
        try #require(l.count == 2)
        #expect(s.before(l[1])?.id == l[0].id, "the second takes the place of the first")
        #expect(FolderWords.struck(s.before(l[1]), l[1]) == nil, "no struck line that is its own title")
        #expect(FolderWords.now(s.changed(l[0]), l[0]) == nil, "no Now: line that is its own title")
    }

    @Test func aStruckLineSaysOnlyWhatIsNew() {
        let now = step("Back up the bike computer", "2026-12-09", at: 2)
        #expect(FolderWords.struck(step("  back up the Bike-Computer. ", "2026-12-09"), now) == nil, "case, spaces and marks")
        #expect(FolderWords.struck(step("Bring the receipt"), now) == "Bring the receipt", "other words")
        #expect(FolderWords.struck(step("Back up the bike computer", "2026-12-07"), now) == "By Monday 7 December 2026", "the same words with another last day")
        #expect(FolderWords.struck(step("Back up the bike computer"), now) == nil, "the same words, no day before")
        #expect(FolderWords.now(now, step("Back up the bike computer", "2026-12-07")) == "By Wednesday 9 December 2026", "Now: the new last day")
        let frame = FolderEntry(kind: .deadline, words: "New frame", value: "2026-12-11", quote: "", mail: 2, at: Date(timeIntervalSince1970: 2))
        var other = frame; other.value = "2026-12-10"
        #expect(FolderWords.struck(other, frame) == "Thursday 10 December 2026", "a day")
        let paid = FolderEntry(kind: .money, words: "Repair", value: "89.00 EUR", quote: "", mail: 2, at: Date(timeIntervalSince1970: 2))
        var same = paid; same.value = "89,00 EUR"
        #expect(FolderWords.struck(same, paid) == nil, "an amount that reads the same")
        #expect(FolderWords.struck(nil, frame) == nil)
    }

    @Test func theDecisionModelSaysWhenAStepIsTheSameInOtherWords() async throws {
        final class Asked { var l: [[String]] = [] }
        let asked = Asked()
        let t = try Thread(self, reworded, same: { a, b in asked.l.append([a, b]); return true })
        try await came(t, 1, at: "2026-11-30T12:00:00+01:00"); try await came(t, 2, at: "2026-12-02T12:00:00+01:00")
        #expect(asked.l == [["Back up the bike computer", "Save the data of your bike computer first"]], "asked once, for the two steps")
        let new = try #require(steps(t).last)
        #expect(new.words == "Back up the bike computer", "the words the page showed")
        #expect(FolderWords.struck(state(t).before(new), new) == nil)
        for said in [false, nil] as [Bool?] {
            let t = try Thread(self, reworded, same: { _, _ in said })
            try await came(t, 1, at: "2026-11-30T12:00:00+01:00"); try await came(t, 2, at: "2026-12-02T12:00:00+01:00")
            let new = try #require(steps(t).last)
            #expect(new.words == "Save the data of your bike computer first", "\(String(describing: said)): its own words")
            #expect(FolderWords.struck(state(t).before(new), new) == nil, "\(String(describing: said)): without a yes both steps stay open")
            #expect(state(t).openSteps.count == 2)
        }
    }

    @Test func theDecisionModelTurnsAQuestionToThePerson() async throws {
        let question = "Can you let us know by Saturday 19 December whether you are joining us in Hamburg for the onboarding session or whether we should send your hardware package to your address in Munich? Please tell us so we can send it in time."
        let asking = [Letter(uid: 1, at: "2026-12-18T09:00:00+01:00", subject: "Onboarding in Hamburg or hardware in Munich", text: question, files: [],
            answer: [Self.e("todo", "Can you let us know by Saturday 19 December whether you are joining us in Hamburg for the onboarding session or whether we should send your hardware package to your address in Munich?",
                "Let them know about onboarding or hardware", label: "answer", who: "others", due: "2026-12-19")])]
        for owner in [true, false] {
            let t = try Thread(self, asking, owner: { _, _ in owner })
            try await came(t, 1, at: "2026-12-18T12:00:00+01:00")
            let step = try #require(t.folder.entries.first { $0.kind == .step })
            #expect(step.yours == owner)
            #expect(state(t).next?.yours == owner)
            #expect(t.owned == [["Can you let us know by Saturday 19 December whether you are joining us in Hamburg for the onboarding session or whether we should send your hardware package to your address in Munich?", "Let them know about onboarding or hardware"]], "the decision model gets the sentence and the task")
        }
    }

    @Test func onlyTheStepThatANewOneWouldReplaceIsAskedAbout() {
        var old = step("Back up the bike computer"); old.id = 1
        #expect(FolderState.again([step("Save the data first", at: 2)], [old]).count == 1)
        #expect(FolderState.again([step("back up the bike computer!", at: 2)], [old]).isEmpty, "the same words need no model")
        #expect(FolderState.again([step("Save the data first", at: 2), step("Bring the receipt", at: 2)], [old]).isEmpty, "two steps of one side in a mail")
        var theirs = step("Save the data first", at: 2); theirs.yours = false
        #expect(FolderState.again([theirs], [old]).isEmpty, "theirs and yours")
        var mine = old; mine.fix = .mine
        #expect(FolderState.again([step("Save the data first", at: 2)], [mine]).isEmpty, "what the person wrote")
        var replaced = old; replaced.replaced = 7
        #expect(FolderState.again([step("Save the data first", at: 2)], [replaced]).isEmpty, "one that is replaced")
    }
}
