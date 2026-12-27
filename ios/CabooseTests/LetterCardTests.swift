import Foundation
import SwiftData
import Testing
import UIKit
import UserNotifications
@testable import Caboose

/// The card of a letter in a chat, from the pages to what a person taps on it.
@MainActor struct LetterCardTests {
    private static let today = Day(.now, .current), last = today.plus(days: 26)
    private static func printed(_ d: Day) -> String { String(format: "%02d.%02d.%d", d.day, d.month, d.year) }
    private static let ask = "Bitte senden Sie uns Ihren Einkommensnachweis bis zum \(printed(last))."
    private static let office = ["Amt Beispielstadt", "Beispielweg 4, 12345 Beispielstadt", printed(today.plus(days: -3)), "Aktenzeichen 35502-0012345", ask, "Sie erreichen uns unter 030 555 0142."]
    private static func quoted(_ s: String) -> String { String(decoding: try! JSONEncoder().encode(s), as: UTF8.self) }
    private static let said = #"{"sender":"Amt Beispielstadt","date":"\#(today.plus(days: -3).iso)","date_quote":\#(quoted(office[2])),"country":"DE","country_quote":\#(quoted(office[1])),"about":"The office needs proof of your income.","items":[{"kind":"do","label":"send","words":"Send proof of income","last_day":"\#(last.iso)","quote":\#(quoted(ask))},{"kind":"contact","label":"phone","value":"030 555 0142","quote":\#(quoted(office[5]))}]}"#
    private static let text = office.joined(separator: "\n")
    private nonisolated static let withDecider = StandIn.models.replacingOccurrences(
        of: #""data":["#,
        with: #""data":[{"id":"decision","owned_by":"roundhouse-alias","modality":"decision","roundhouse":{"caps":{"decision":true}}},"#
    )
    final class TapFlag: @unchecked Sendable { var done = false }

    private func settled(_ c: ChatModel) async { while c.scanning != nil { await c.scan?.value; await Task.yield() } }
    private func shown(_ c: ChatModel) throws -> (Entry, LetterNote) { let e = try #require(c.entries.last); return (e, try #require(e.letter)) }
    private func media(_ c: ChatModel) throws -> [String] { try FileManager.default.contentsOfDirectory(atPath: c.store.media.path()) }
    /// A card without a paper, with a step and an appointment.
    private func card(_ c: ChatModel) throws -> Entry {
        let items = [LetterItem(kind: .todo, words: "Send proof of income", value: Self.last.iso, quote: Self.ask, label: "send"), LetterItem(kind: .appointment, words: "Talk at the office", value: Self.last.plus(days: 6).iso + "T10:30", quote: "Termin", place: "Zimmer 12")]
        c.put(LetterNote(letter: Letter(sender: "Amt Beispielstadt", date: Self.today.iso, country: "DE", countryBy: Letter.paper, items: items)))
        return try #require(c.entries.last)
    }
    private func pdf(_ lines: [String]) -> Data {
        UIGraphicsPDFRenderer(bounds: CGRect(x: 0, y: 0, width: 595, height: 842)).pdfData { p in
            p.beginPage()
            for (i, l) in lines.enumerated() { (l as NSString).draw(at: CGPoint(x: 60, y: 80 + i * 24), withAttributes: [.font: UIFont.systemFont(ofSize: 12)]) }
        }
    }
    private func file(_ name: String, _ d: Data) throws -> URL {
        let f = URL.temporaryDirectory.appending(path: "\(UUID().uuidString)/\(name)")
        try FileManager.default.createDirectory(at: f.deletingLastPathComponent(), withIntermediateDirectories: true); try d.write(to: f)
        return f
    }

    // MARK: Ways in

    @Test func aPhotoOfALetterGetsItsCard() async throws {
        // The server is asked to read the picture first and has nothing to say, so the phone reads it.
        let s = try StandIn(.words(""), .words(Self.said)), (_, c) = try saved(s)
        c.scan([try BillEyeTests.photo(Self.office)])
        await settled(c)
        let (e, n) = try shown(c)
        #expect(n.letter.main(Self.today)?.value == Self.last.iso && n.letter.main(Self.today)?.sure == true && n.letter.country == "DE")
        #expect(s.chats.count == 2 && s.chats[1].body.contains("35502-0012345") && !s.chats[1].body.contains("data:image"), "the server gets the words and not the picture")
        #expect(c.title == "Letter, by \(LetterSay.date(Self.last, Self.today))" && e.turn == nil && c.place == e.id)
        #expect(try n.files.count == 1 && Set(media(c)) == Set(n.media) && c.words(of: n)?.parts.first?.contains("35502-0012345") == true)
        c.store.delete(try #require(c.chat))
        #expect(try media(c).isEmpty, "the paper goes with its chat")
    }
    @Test func aLetterThatIsSharedWaitsForOneTap() async throws {
        let s = try StandIn(.words(Self.said)), (a, _) = try saved(s), r = Router(a), inbox = Inbox(folder: .temporaryDirectory.appending(path: UUID().uuidString))
        try inbox.put("", files: [file("Letter.pdf", pdf(Self.office))])
        r.receive(inbox)
        let c = try #require(r.now)
        await c.scan?.value
        while c.files.reading != nil || c.files.isEmpty { await Task.yield() }
        #expect(c.shared == [] && c.empty && s.chats.isEmpty, "nothing is sent before somebody taps")
        c.readDraft(); await settled(c)
        #expect(try shown(c).1.letter.sender == "Amt Beispielstadt" && c.files.isEmpty && c.shared == nil && s.chats.count == 1)
        // With words beside it, it is a message like any other.
        r.new(); try inbox.put("Look at this", files: [file("Letter.pdf", pdf(Self.office))]); r.receive(inbox)
        #expect(r.now?.shared == nil)
    }
    @Test func aChatCanAskForTheCard() async throws {
        let s = try StandIn(.call("letter_read", "{}"), .words(Self.said), .words("It is about your income.")), (_, c) = try saved(s)
        c.attach([try file("Letter.pdf", pdf(Self.office))], mine: true)
        try await until { !c.files.all.isEmpty }
        c.draft = "What do they want?"; c.send(); await c.wait()
        let (_, n) = try shown(c)
        #expect(n.here && n.files.isEmpty && !n.words.isEmpty && c.scanning == nil && c.entries.contains { $0.text == "It is about your income." })
        #expect(s.chats.count == 3 && s.chats[2].body.contains("shows a card under your answer") && !s.chats[1].body.contains("\"tools\""))
    }
    @Test func typedWordsCanBeALetter() async throws {
        let long = Self.text + String(repeating: "\nMit freundlichen Grüßen", count: 8), s = try StandIn(.call("letter_read", "{}"), .words(Self.said), .words("Done.")), (_, c) = try saved(s)
        c.submit(long); await c.wait()
        #expect(try shown(c).1.letter.steps(Self.today).count == 1)
    }
    @Test func withoutALetterTheModelHearsWhy() async throws {
        let s = try StandIn(.call("letter_read", #"{"attachment":"Bill.pdf"}"#), .call("letter_read", "{}"), .words("There is none.")), (_, c) = try saved(s)
        c.submit("What does my letter want?"); await c.wait()
        #expect(c.entries.allSatisfy { $0.kind != .letter } && s.chats.count == 3 && s.chats[1].body.contains("Open it with email_read first.") && s.chats[2].body.contains("pick Scan a bill or letter in the plus menu"))
    }
    @Test func theAttachmentOfAMailIsReadAsItCame() async throws {
        let s = try StandIn(.call("letter_read", #"{"attachment":"letter.PDF"}"#), .words(Self.said), .words("Done.")), (a, c) = try saved(s)
        a.mail.opened.keep(try MailId("1-i7"), "2", FileText(pages: ["other"]), "Letter.pdf", pdf(Self.office))
        c.submit("What does the attachment want?"); await c.wait()
        let (_, n) = try shown(c)
        #expect(!n.here && n.files.count == 1 && n.letter.sender == "Amt Beispielstadt")
        // A temporary chat has no mail.
        let t = ChatModel(a, store: try .temporary())
        #expect(await (try? t.letter(named: "Letter.pdf")) == nil)
    }
    @Test func theServerThatIsAwayIsSaid() async throws {
        let s = try StandIn(.json(500, "{}"), .json(500, "{}"), .json(500, "{}")), (_, c) = try saved(s)
        c.scan(pdf(Self.office)); await settled(c)
        #expect(try c.hint == "\(LetterSay.noBill) \(LetterSay.noServer)" && c.entries.isEmpty && media(c).isEmpty)
    }
    @Test func aPhoneWithoutAServerSaysSo() async throws {
        let c = ChatModel(AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!))
        c.scan(pdf(Self.office)); await settled(c)
        #expect(c.hint == "\(LetterSay.noBill) \(LetterSay.notSetUp)" && c.entries.isEmpty)
        c.scan(pdf(["Example Works", "Total 499,00 kr", "Due date: 8 January 2027"])); await settled(c)
        let e = try #require(c.entries.last), b = try #require(e.bill)
        #expect(b.asksCoin && b.money == Decimal(499).formatted(.number.precision(.fractionLength(2))) && b.unread && !b.ready)
        c.pick(e, coin: "NOK")
        #expect(e.bill?.currency == "NOK" && e.bill?.asksCoin == false && e.bill?.amount.value == "499.00")
    }
    @Test func aTemporaryChatKeepsNothing() async throws {
        let s = try StandIn(.words(Self.said)), (a, _) = try saved(s), c = ChatModel(a, store: try .temporary())
        c.scan(pdf(Self.office)); await settled(c)
        let (e, _) = try shown(c)
        #expect(try LetterBook(store: a.store).known.isEmpty && a.store.context.fetchCount(FetchDescriptor<Entry>()) == 0)
        #expect(await !c.remindLetter(e) && e.letter?.reminders.isEmpty == true)
        c.store.discard()
        #expect(!FileManager.default.fileExists(atPath: c.store.media.path()))
    }
    @Test func aBillSaysWhatElseItWantsAndALetterPays() async throws {
        let bill = Self.office + ["Betrag 58,50 EUR", "Empfänger: Amt Beispielstadt", "IBAN DE89 3704 0044 0532 0130 00"]
        let s = try StandIn(.words(Self.said)), (_, c) = try saved(s)
        var b = Paper(pages: [bill]).bill(today: ChatModel.today())
        b.original = try c.store.keep(pdf(bill), as: "pdf")
        let e = c.put(b)
        c.letter(of: e); await settled(c)
        let (l, n) = try shown(c)
        #expect(n.pays && n.files.first != b.original, "each card has a paper of its own")
        s.add(.words("{}"))
        c.pay(l); await settled(c)
        #expect(c.entries.last?.bill?.account.value == "DE89370400440532013000" && c.entries.count == 3)
    }

    // MARK: From the card

    @Test func noticesFollowTheCard() throws {
        let s = try StandIn(), (_, c) = try saved(s), e = try card(c), book = LetterBook(store: c.store)
        book.change(e) { var n = $0; n.since = Moment(.now, .current).iso; return n }
        let n = try #require(e.letter)
        #expect(n.reminders.map(\.id) == [1, 2, 3] && n.ahead(Moment(.now, .current)).count == 3)
        #expect(c.fix(e) { $0.right($0.letter.items[0], Self.last.plus(days: 1).iso) } == "The reminders follow the change.")
        #expect(e.letter?.reminders.map(\.id) == [4, 5, 3] && c.title == "Letter, by \(LetterSay.date(Self.last.plus(days: 1), Self.today))")
        // Done on the notice of the last day ends that step and not the other.
        book.done(LetterBell.name(e.id, 5))
        #expect(e.letter?.letter.items.map(\.open) == [false, true] && e.letter?.doneOn == nil && e.letter?.reminders.map(\.id) == [3])
        c.undone(e, try #require(e.letter?.letter.items[0]))
        #expect(e.letter?.reminders.count == 3)
        c.done(e)
        #expect(e.letter?.doneOn == Self.today.iso && e.letter?.reminders.isEmpty == true)
        c.undone(e)
        #expect(e.letter?.doneOn == nil && e.letter?.reminders.count == 3)
    }
    @Test func aNoticeNamesNobodyAndHasAButton() throws {
        let l = Letter(sender: "Amt Beispielstadt", items: [LetterItem(kind: .todo, words: "Send proof of income", value: "2027-01-09", quote: "q")])
        let c = LetterBell.content(l, LetterTime(id: 1, at: "2027-01-09T09:00", items: [0]), Moment("2027-01-09T09:00")!)
        #expect(c.title == "Letter" && c.body == "Last day today: something in a letter." && c.categoryIdentifier == LetterBell.category.identifier)
        #expect(LetterBell.category.actions.map(\.title) == ["Done"] && LetterBell.category.actions[0].options.contains(.authenticationRequired))
        let id = UUID()
        #expect(LetterBell.parts(LetterBell.name(id, 7))?.card == id && LetterBell.parts(LetterBell.name(id, 7))?.id == 7 && LetterBell.parts("bill:\(id.uuidString)") == nil)
    }
    @Test func theAnswerIsADraftInTheChat() async throws {
        let s = try StandIn(.words("Sehr geehrte Damen und Herren\n\n[Ihr Name]")), (_, c) = try saved(s), e = try card(c)
        var n = try #require(e.letter)
        n.words = try c.store.keep(FileText(pages: [Self.text]).data, as: "txt"); e.letter = n
        #expect(c.answer(n)); await c.wait()
        let q = try #require(c.entries.first { $0.role == .user })
        #expect(q.text.hasPrefix("Write my answer to this letter, in the language of the letter.") && !q.text.contains("Amt") && q.files.map(\.name) == ["letter"])
        #expect(LetterSay.answer(above: true, Day("2026-12-27")!) == "Write my answer to the letter above, in the language of the letter. Date it 27 December 2026. "
            + "Use the full name or the office of the sender and do not guess Mr or Ms. The letter is in this chat, so look for no attachment. "
            + "What the letter asks for and I did not tell you is named in square brackets, for me to fill in; never make it up. There are no brackets for my name or address: when you do not know them, look for them nowhere, and the letter ends with its closing words and has nothing below them. Only write it, do not send it.")
        #expect(s.chats.count == 1 && s.chats[0].body.contains("35502-0012345") && s.chats[0].body.contains("do not send it") && c.entries.last?.text == "Sehr geehrte Damen und Herren")
    }
    @Test func aLineThatIsOnlyAGapIsLeftOut() {
        let asked = LetterSay.answer(above: false, Day("2026-12-27")!)
        for (text, out) in [
            ("Dear Sir,\n\nMy reading is [reading].\n\nYours faithfully,\n\n[Your Name]\n[Your Address]", "Dear Sir,\n\nMy reading is [reading].\n\nYours faithfully,"),
            ("[Your Name], [Your Address]\n\nDear Sir,\nI live alone.\n\n**[Name]**  \n\nEnclosed: a copy", "\nDear Sir,\nI live alone.\n\nEnclosed: a copy"),
            ("**Reading:**\n[reading]\n\n[Name]", "**Reading:**\n[reading]"),
            ("- [ ] one\n[1]: x\n[The office](https://a.example)", "- [ ] one\n[1]: x\n[The office](https://a.example)"),
        ] { #expect(LetterSay.whole(asked, text) == out && LetterSay.whole("Write me a form with [Name]", text) == text) }
    }
    @Test func autoModeSavesTheDaysAtOnceUnlessADayIsInDoubt() async throws {
        let s = try StandIn(), (a, c) = try saved(s); _ = try card(c)
        a.settings.autoMode = true
        // The question comes before the calendar, so a tool that only answers stands in for it.
        let calm = Tool(name: "calm", label: "Calm", icon: "leaf", description: "d", usual: .ask, parameters: []) { _, _ in "Added." }
        #expect(c.run(calm, .object([])))
        try await until { !c.busy || c.approval != nil }
        #expect(c.approval == nil && c.entries.last?.steps.first?.decision == .auto && c.entries.last?.steps.first?.state == .done)
        if c.approval != nil { c.resolve(.no) }
        await c.wait()
        #expect(c.run(try #require(Tools.named(EventPlan.name)), try #require(JSON.parse(#"{"title":"Talk","start":"2027-01-20T10:00","weekday":"Friday"}"#))))
        try await until { c.approval != nil }
        c.resolve(.no); await c.wait()
    }
    @Test func theCalendarIsAskedAboutWithoutAutoMode() async throws {
        let s = try StandIn(), (a, c) = try saved(s), n = try #require(try card(c).letter)
        a.settings.levels[EventPlan.name] = .auto
        #expect(c.calendar(n))
        try await until { c.approval != nil }
        #expect(c.approval?.plan?.events.map(\.title) == ["Last day: Send proof of income (Amt Beispielstadt)", "Talk at the office (Amt Beispielstadt)"] && !c.calendar(n) && !c.answer(n))
        c.resolve(.no); await c.wait()
        #expect(c.entries.count == 1 && c.steps.isEmpty && !c.busy)
    }
    @Test func theReceiptOfACardIsNoAnswer() throws {
        let s = try StandIn(), (_, c) = try saved(s), e = Entry(order: 0, role: .system, text: "")
        e.steps = [Step(id: "1", tool: EventPlan.name, arguments: "{}", state: .done)]
        #expect(e.beside && e.turn == nil && c.entries.isEmpty)
    }
    @Test func aLetterGoesIntoTheFolderWithItsNumber() async throws {
        let s = try StandIn(.words(Self.said)), (a, c) = try saved(s), f = Folder(name: "Income", at: .now)
        f.state = .kept; f.entries = [FolderEntry(kind: .number, label: "case", value: "35502-0012345", quote: "q", mail: 1, at: .now)]
        a.store.context.insert(f); try a.store.context.save()
        c.scan(pdf(Self.office)); await settled(c)
        let (e, n) = try shown(c)
        #expect(n.home == f.id && !n.kept)
        await c.file(e); await c.file(e)
        #expect(e.letter?.kept == true && f.entries.count { $0.letter == e.id && $0.mail < 0 } == 2 && FolderState(f.mails, f.entries).next?.by == Self.last)
        // What is done on the card is done there, and open again when that is taken back.
        func yours() -> Bool? { FolderState(f.mails, f.entries).next?.yours }
        c.done(e, e.letter?.letter.items.first)
        #expect(yours() == false && f.entries.count { $0.label == FolderEntry.done && $0.letter == e.id && $0.posted } == 1 && f.said.isEmpty)
        c.undone(e)
        #expect(yours() == true && !f.entries.contains { $0.label == FolderEntry.done })
        c.done(e)
        #expect(yours() == false, "all of it")
        c.undone(e)
        #expect(yours() == true)
    }
    @Test func twoTapsOnKeepInPutTheLetterInOnce() async throws {
        let s = try StandIn(.words(Self.said))
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(Self.withDecider.utf8), url: s.url), chatModel: "auto")
        let c = ChatModel(a), f = Folder(name: "Income", at: .now)
        f.state = .kept
        f.entries = [
            FolderEntry(id: 2, kind: .number, label: "case", value: "35502-0012345", quote: "q", mail: 1, at: .now),
            FolderEntry(id: 1, kind: .appointment, words: "Talk at the office", value: Self.last.plus(days: -6).iso + "T10:30", quote: "Termin", mail: 2, at: .now.addingTimeInterval(-3_600)),
        ]
        a.store.context.insert(f); try a.store.context.save()
        let e = try card(c), expected = LetterSteps.entries(try #require(e.letter).letter, mail: -999, now: .now).count
        LetterBook(store: a.store).change(e) { var n = $0; n.home = f.id; return n }
        s.hold("/v1/systemone")
        let first = Task { await c.file(e) }
        try await until { s.waiting("/v1/systemone") == 1 }
        let flag = TapFlag(), second = Task { await c.file(e); flag.done = true }
        for _ in 0..<100 where !flag.done && s.waiting("/v1/systemone") < 2 { await Task.yield() }
        s.release("/v1/systemone")
        await first.value; await second.value
        #expect(f.entries.count { $0.letter == e.id && $0.mail < 0 } == expected)
        #expect(s.requests.filter { $0.path == "/v1/systemone" }.count == 1)
    }
    @Test func whatWasDoneBeforeItWasKeptIsDoneInTheFolder() async throws {
        let s = try StandIn(), (a, c) = try saved(s), f = Folder(name: "Income", at: .now), e = try card(c)
        f.state = .kept; a.store.context.insert(f)
        LetterBook(store: a.store).change(e) { var n = $0; n.home = f.id; return n }
        c.done(e, e.letter?.letter.items.first)
        #expect(f.entries.isEmpty, "it is not kept there yet")
        await c.file(e)
        #expect(f.entries.contains { $0.label == FolderEntry.done } && FolderState(f.mails, f.entries).next?.yours == false)
    }
    @Test func aNewAnswerLeavesTheCardOfAPerson() async throws {
        let s = try StandIn(.words("One."), .words("Two.")), (_, c) = try saved(s)
        c.submit("Hello"); await c.wait()
        let e = try card(c)
        c.regenerate(); await c.wait()
        #expect(c.entries.contains(e) && c.entries.map(\.text).contains("Two.") && !c.entries.map(\.text).contains("One."))
    }

    // MARK: Backup

    @Test func aBackupKeepsTheCardAndItsNotices() async throws {
        let s = try StandIn(), (a, c) = try saved(s), e = try card(c), first = try #require(e.letter)
        var n = first
        n.files = [try c.store.keep(Data("pdf".utf8), as: "pdf")]; n.words = try c.store.keep(Data("txt".utf8), as: "txt"); n.since = Moment(.now, .current).iso; n.home = UUID()
        n.reminders = [LetterTime(id: 1, at: Self.last.plus(days: -7).iso + "T09:00", items: [0], off: true), LetterTime(id: 2, at: Self.last.iso + "T09:00", items: [0])]
        e.letter = n
        let file = URL.temporaryDirectory.appending(path: "\(UUID().uuidString)/b.caboose")
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        _ = try await BackupMake.write(a, pass: "correct horse", pictures: true, to: file)
        let (other, _) = try saved(s)
        _ = try await BackupRestore.run(other, file, pass: "correct horse")
        let back = try #require(try other.store.context.fetch(FetchDescriptor<Entry>()).first?.letter)
        n.home = nil
        #expect(back == n && other.store.data(n.words) == Data("txt".utf8))
    }
    /// `letter-backups.json` holds a card as each app writes it, and the Android app opens the same.
    @Test func theCardOfAnAndroidPhoneOpens() throws {
        let all = try vectors("letter-backups")
        for app in ["android", "iphone"] {
            let o = try #require(all[app]), note = try #require(LetterNote(o["note"]?.encoded ?? "")), rows = (o["reminders"]?.items ?? []).compactMap { $0["id"]?.double.map { Int($0) } }
            #expect(note.letter.items.map(\.doubt) == [.none, .compare] && note.letter.main(Self.today)?.value == "2099-01-09" && note.media.count == 2)
            #expect(note.reminders.filter { $0.off != true && rows.contains($0.id) }.count == 1)
        }
    }
    @Test func aNoticeThatWasDeletedOnAndroidStaysAway() async throws {
        let o = try #require(try vectors("letter-backups")["android"]), s = try StandIn(), (a, _) = try saved(s)
        var make = BackupMake(a), doc = make.doc(keys: false)
        doc.conversations = [.init(id: UUID().uuidString.lowercased(), title: "Letter", createdAt: 1, updatedAt: 1, pinned: false, summary: nil, summaryUpTo: nil)]
        doc.messages = [.init(id: 1, conversationId: doc.conversations[0].id, role: "system", content: o["note"]?.encoded ?? "", createdAt: 1, kind: "letter", mediaPath: o["path"]?.text)]
        doc.reminders = [.init(id: 9, text: "", at: 4_070_937_600_000, shownAt: 0)]; doc.app = nil
        let file = URL.temporaryDirectory.appending(path: "\(UUID().uuidString)/b.caboose")
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        try await BackupFile.write(JSONEncoder().encode(doc), doc.header, [], pass: "", to: file) { _ in }
        _ = try await BackupRestore.run(a, file, pass: "")
        let e = try #require(try a.store.context.fetch(FetchDescriptor<Entry>()).first), n = try #require(e.letter)
        #expect(n.reminders.map(\.off) == [nil, true] && n.folder == 0 && n.media.isEmpty)
        LetterBook(store: a.store).change(e) { $0.right($0.letter.items[1]) }
        #expect(e.letter?.ahead(Moment(.now, .current)).map(\.id) == [9], "it does not come back")
    }
}
