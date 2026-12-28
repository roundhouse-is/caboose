import SwiftUI
import Testing
@testable import Caboose

/// One bill that is in Your bills and on a card in a chat: paid in one place, it is paid in every place. The cases are in bills-paid.json, which
/// Android is held to too. Invented data.
@MainActor @Suite(.serialized) struct BillPaidTests {
    private let utc = TimeZone(identifier: "UTC")!
    /// The bell of a bill looks its model up without holding it.
    private static var phones: [AppModel] = []

    // MARK: The question

    private func info(_ o: JSON) -> FolderBill.Info {
        func s(_ k: String) -> String { o[k]?.text ?? "" }
        let coin = s("currency")
        var i = FolderBill.Info(payee: s("payee"), amount: s("amount"), currency: coin.isEmpty ? "EUR" : coin == "none" ? "" : coin, due: s("due"), account: s("account"), reference: s("reference"), section: s("section").isEmpty ? "one_off" : s("section"), how: "model", number: s("number"))
        i.kind = s("kind"); return i
    }
    private func noon(_ day: String) throws -> Date { Moment(try #require(Day(day)), 720).date(utc) }
    private func book(_ id: UUID, open: Bool, _ rows: [JSON], _ today: Day) throws -> BillPaid.Book {
        var mails: [FolderMail] = [], entries: [FolderEntry] = []
        for b in rows where b["gone"] == nil {
            let id = try #require(b["id"]?.count), mail = try #require(b["mail"]?.count), at = try noon(b["came"]?.text ?? "2026-12-10")
            var m = FolderMail(); m.id = mail; m.subject = b["payee"]?.text ?? ""; m.at = at; m.text = "Bill of \(m.subject)"; m.place = b["out"] == nil ? .inside : .out; m.byPerson = b["out"] != nil; m.read = true; m.readAt = at; m.paper = .camera
            mails.append(m)
            if b["unread"] != nil { continue }
            var i = info(b); i.owed = b["owed"] != nil
            if let into = b["into"]?.count { i.join = BillJoin.same; i.into = into }
            if let part = b["part"]?.text { i.parts = [.init(amount: part, day: "2026-12-20", at: Int(try noon("2026-12-20").timeIntervalSince1970 * 1000))] }
            var e = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(i), quote: "Bill", mail: mail, at: at); e.id = id; e.yours = true; e.due = i.due; e.plan = FolderBill.write(i)
            let none = BillVendor.told(e, BillVendor.noBill)
            if b["noBill"] != nil { entries += b["undone"] == nil ? [none] : BillVendor.back([none], id) } else { entries.append(b["sent"] != nil ? BillSide.sent(e, i, by: true) : b["none"] != nil ? BillVendor.told(e, BillVendor.nothing) : e) }
            if let day = b["told"]?.text {
                let on = try noon(day)
                entries.append(FolderEntry(id: id + 1_000, kind: .event, label: FolderEntry.done, words: FolderState.did(e.words), quote: "Done", mail: 0, message: UUID(), at: on, fix: b["back"] == nil ? .mine : .gone, fixed: on, plan: BillMail.writePaid(.init(day: day, step: id))))
            }
        }
        return BillPaid.Book(id, open: open, mails: mails, entries: entries, cases: BillCases.of(FolderState(mails, entries, zone: utc), zone: utc, today: today))
    }

    @Test func aCardIsPaidWhenYourBillsSaysSo() throws {
        let data = try vectors("bills-paid"), today = try #require(Day(data["today"]?.text ?? "")), all = try #require(data["cases"]?.items); #expect(all.count > 20)
        for c in all {
            let o = try #require(c["card"]), id = UUID(), name = c["name"]?.text ?? "", own = c["own"] != nil
            let shelf = BillPaid.Shelf([try c["bills"]?.items.map { try book(id, open: true, $0, today) }, try c["closed"]?.items.map { try book(UUID(), open: false, $0, today) }].compactMap(\.self))
            let a = shelf.of(BillLink.Card(info: info(o), paper: o["paper"]?.count, from: o["from"]?.flag == true, folder: o["paper"] == nil ? nil : id, owed: o["owed"]?.flag == true, none: o["none"]?.flag == true))
            #expect(a.gone?.why.rawValue == c["why"]?.text, "\(name): \(a.gone?.why.rawValue ?? "none")")
            #expect(a.say.rawValue == c["say"]?.text && a.bill?.id == c["bill"]?.count, "\(name): \(a.say), \(a.bill?.id ?? 0)")
            #expect(a.paid(own) == c["paid"]?.flag, "\(name): paid"); #expect((own && a.untold && a.kept) == (c["tells"]?.flag == true), "\(name): tells")
        }
    }

    // MARK: Every place

    private func phone() throws -> AppModel {
        let a = AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: "paid-\(UUID().uuidString)")!, secrets: Secrets(saved: false))
        Self.phones.append(a); return a
    }
    private var today: Day { Day(.now, .current) }
    private func bill(_ a: AppModel, _ amount: String = "84.00", number: String = "QB 77", paper: String = "") throws -> Folder {
        let f = a.folders.work.startBills(), i = FolderBill.Info(payee: "Quill Books", amount: amount, currency: "EUR", due: today.iso, reference: number, section: "one_off", how: "model", number: number, paper: paper), at = Date.now.addingTimeInterval(-86_400)
        var m = FolderMail(); m.id = f.numbered(); m.subject = "Quill Books"; m.at = at; m.text = "Bill of Quill Books"; m.place = .inside; m.read = true; m.readAt = at; m.paper = .camera
        var e = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(i), quote: "Bill", mail: m.id, at: at); e.id = f.numbered(); e.yours = true; e.due = i.due; e.plan = FolderBill.write(i)
        f.mails = [m]; f.entries = [e]; try a.store.context.save()
        return f
    }
    private func card(_ a: AppModel, _ amount: String = "84.00", number: String? = "QB 77", paid: Date? = nil, reminder: Date? = nil) throws -> Entry {
        let c = Chat(title: "Bill", system: ""); a.store.context.insert(c)
        var b = Bill(payee: .init("Quill Books", .printed), amount: .init(amount, .printed), due: .init(today.iso, .printed)); b.currency = "EUR"; b.reference = .init(number, .printed); b.paid = paid; b.reminder = reminder
        let e = Entry(order: 1, role: .assistant, kind: .bill, text: b.text); e.chat = c; a.store.context.insert(e); try a.store.context.save()
        return e
    }
    private func rows(_ a: AppModel) -> [ActionRow] { a.folders.settleCards(); return ActionsDesk().board(store: a.store, folders: a.folders, timetable: nil, chats: []).rows }
    private func open(_ f: Folder) throws -> BillCase { try #require(BillCases.of(FolderState(f.mails, f.entries), zone: .current, today: today).first) }
    private func closed(_ a: AppModel, _ e: Entry) throws -> Bool { let b = try #require(e.bill); return a.folders.work.billShelf().of(b).closed(b.paid != nil) }

    @Test func paidInYourBillsIsPaidOnTheCardAndInTheTimetable() async throws {
        let a = try phone(), f = try bill(a), e = try card(a, reminder: .now.addingTimeInterval(86_400))
        #expect(rows(a).map(\.kind) == [.folderStep], "one bill, one row"); #expect(a.folders.work.quietBills().isEmpty)
        let done = try #require(a.folders.work.done(f, step: try open(f).id))
        #expect(rows(a).isEmpty); #expect(try closed(a, e)); #expect(a.folders.work.quietBills() == [e.id], "its reminder says nothing")
        _ = await a.cardBills.sure(a.ask(try #require(e.bill), a.store)); #expect(a.live(try #require(e.bill), in: a.store).closed)
        a.folders.work.untell(f, [done]); #expect(rows(a).count == 1); #expect(try !closed(a, e)); #expect(a.folders.work.quietBills().isEmpty, "and is back")
    }
    @Test func paidOnTheCardIsPaidInYourBills() async throws {
        let a = try phone(), f = try bill(a), e = try card(a), undo = try #require(a.folders.paid(e))
        #expect(try !open(f).open); #expect(rows(a).isEmpty); #expect(try closed(a, e))
        undo(); #expect(try open(f).open); #expect(e.bill?.paid == nil); #expect(rows(a).count == 1)
        a.folders.paid(e); let was = try #require(e.bill); var b = was; b.paid = nil; e.bill = b; await a.folders.work.untellPaid(was)
        #expect(try open(f).open); #expect(rows(a).count == 1); #expect(try open(f).open, "it is not told again")
    }
    @Test func notPaidAfterAllInYourBillsOpensTheCard() async throws {
        let a = try phone(), f = try bill(a), e = try card(a); a.folders.paid(e); #expect(try closed(a, e))
        let c = try open(f); _ = await a.folders.work.unpaid(f, c, try #require(BillCases.word(c, FolderState(f.mails, f.entries))))
        #expect(e.bill?.paid != nil); #expect(try !closed(a, e)); #expect(rows(a).count == 1)
    }
    /// Not a bill, Undo, paid, Not a bill and Undo: the card follows each, whichever paper it was made of.
    @Test(arguments: [true, false]) func notABillClosesTheCardAndUndoOpensIt(noted: Bool) async throws {
        let a = try phone(), f = try bill(a), e = try card(a), w = a.folders.work, step = try open(f).id
        if noted { var b = try #require(e.bill); b.keptIn = f.id; b.keptPaper = f.mails[0].id; e.bill = b }
        #expect(try !closed(a, e))
        let old = w.notBill(f, step: step)
        #expect(try closed(a, e)); #expect(rows(a).isEmpty); #expect(e.bill?.paid == nil)
        await w.undo(f, entries: old); #expect(try !closed(a, e)); #expect(rows(a).count == 1)
        let done = try #require(w.done(f, step: step)); #expect(try closed(a, e))
        let paid = w.notBill(f, step: step); #expect(try closed(a, e))
        await w.undo(f, entries: paid); #expect(try !open(f).open)
        w.untell(f, [done]); #expect(try !closed(a, e)); #expect(rows(a).count == 1)
    }
    /// The words on the card itself: whichever place says it, the card has the way back.
    @Test(arguments: [true, false]) func theCardSaysNotABillAndTakesItBack(noted: Bool) async throws {
        let a = try phone(), f = try bill(a), e = try card(a), w = a.folders.work, step = try open(f).id
        if noted { var b = try #require(e.bill); b.keptIn = f.id; b.keptPaper = f.mails[0].id; e.bill = b }
        e.bill = w.noBill(try #require(e.bill)); #expect(f.entries.allSatisfy { $0.gone }, "in Your bills"); #expect(try closed(a, e)); #expect(rows(a).isEmpty)
        e.bill = await w.billBack(try #require(e.bill)); #expect(try open(f).open); #expect(try !closed(a, e)); #expect(rows(a).count == 1)
        await w.sentBill(f, step, sent: true); #expect(w.billShelf().of(try #require(e.bill)).gone?.why == .sent); #expect(rows(a).isEmpty)
        e.bill = await w.billBack(try #require(e.bill)); #expect(try open(f).open); #expect(try !closed(a, e)); #expect(rows(a).count == 1)
        w.decide(f, f.mails[0].id, belongs: false); #expect(try closed(a, e)); e.bill = await w.billBack(try #require(e.bill)); #expect(try !closed(a, e)); #expect(rows(a).count == 1)
        for _ in 0..<2 { e.bill = w.noBill(try #require(e.bill)) }
        #expect(f.mails[0].place == .inside, "a second tap says nothing more"); if e.bill?.keptPaper != nil { w.decide(f, f.mails[0].id, belongs: false) }
        e.bill = await w.billBack(try #require(e.bill)); #expect(try open(f).open, "one Undo is enough"); #expect(try !closed(a, e)); #expect(rows(a).count == 1)
    }
    /// Its paper is not read yet, or its folder is closed: the card alone can say it.
    @Test func notABillBeforeItsPaperIsReadAndInAClosedFolder() async throws {
        let a = try phone(), f = try bill(a), e = try card(a), w = a.folders.work, had = f.entries
        var b = try #require(e.bill); b.keptIn = f.id; b.keptPaper = f.mails[0].id; e.bill = b; f.entries = []; f.mails[0].readAt = nil
        #expect(rows(a).map(\.kind) == [.bill], "one row, that of the card")
        e.bill = w.noBill(b); #expect(f.mails[0].place == .out); #expect(try closed(a, e)); #expect(rows(a).isEmpty)
        e.bill = await w.billBack(try #require(e.bill)); #expect(f.mails[0].place == .inside); #expect(try !closed(a, e)); #expect(e.bill?.keptPaper == f.mails[0].id)
        e.bill = w.noBill(try #require(e.bill)); let mails = f.mails; f.mails = []; #expect(try closed(a, e), "the page was left"); let back = await w.billBack(try #require(e.bill)); #expect(back.keptPaper == nil && back.none == nil)
        f.mails = mails; w.decide(f, mails[0].id, belongs: true); f.entries = had; e.bill = b; _ = w.notBill(f, step: had[0].id); f.state = .closed; try a.store.context.save(); #expect(try closed(a, e))
        e.bill = await w.billBack(b); #expect(try !closed(a, e), "a closed folder takes nothing back"); #expect(rows(a).map(\.kind) == [.bill])
    }
    /// A mail brought the file that the person shares too.
    @Test(arguments: ["84.00", "35.00"]) func oneFileIsOneBill(amount: String) throws {
        let a = try phone(), f = try bill(a, number: ""), e = try card(a, amount, number: nil), d = Data("%PDF Quill Books 84.00".utf8)
        f.mails[0].file = try FolderFiles.put(a.store, d, PaperFile.pdf, complete: false); var b = try #require(e.bill); b.original = try a.store.keep(d, as: "pdf"); e.bill = b; try a.store.context.save()
        guard amount == "84.00" else { #expect(rows(a).count == 2, "another payment on the same page"); #expect(e.bill?.keptPaper == nil); return }
        #expect(rows(a).map(\.kind) == [.folderStep]); #expect(e.bill?.keptPaper == f.mails[0].id)
        a.folders.work.done(f, step: try open(f).id); #expect(try closed(a, e))
    }
    @Test func aPartIsNotPaid() async throws {
        let a = try phone(), f = try bill(a, "134.00"), e = try card(a, "84.00"); var b = try #require(e.bill); b.keptIn = f.id; b.keptPaper = f.mails[0].id; e.bill = b
        a.folders.paid(e); #expect(try open(f).open); #expect(try open(f).info.amount == "50.00"); #expect(rows(a).count == 1)
        await a.folders.work.untellPaid(try #require(e.bill)); #expect(try open(f).rest == nil)
    }
    @Test func paidOnTheCardBeforeTheBillCame() throws {
        let a = try phone(), day = today.plus(days: -3); _ = try card(a, paid: Moment(day, 600).date(.current)); let f = try bill(a)
        #expect(rows(a).isEmpty); #expect(try open(f).paid == day); let n = f.entries.count; a.folders.settleCards(); #expect(f.entries.count == n, "once")
    }
    @Test func anotherBillStaysAndNotABillGoes() throws {
        let a = try phone(), f = try bill(a), e = try card(a, "85.00"); #expect(rows(a).count == 2)
        a.folders.work.done(f, step: try open(f).id); #expect(rows(a).map(\.kind) == [.bill])
        var b = try #require(e.bill); b.amount = .init("84.00", .printed); e.bill = b; #expect(rows(a).isEmpty)
        a.folders.work.untell(f, f.entries.filter(\.said).map(\.id)); a.folders.work.decide(f, f.mails[0].id, belongs: false); #expect(rows(a).isEmpty, "the person said that it is none")
    }

    @Test func anotherContractWithoutANumberStays() throws {
        let a = try phone(), f = try bill(a, number: ""), e = try card(a, number: nil); #expect(rows(a).count == 2)
        a.folders.work.done(f, step: try open(f).id); #expect(rows(a).map(\.kind) == [.bill]); #expect(try !closed(a, e))
        let b = try phone(); _ = try card(b, number: nil, paid: .now); let g = try bill(b, number: ""); #expect(rows(b).map(\.kind) == [.folderStep]); #expect(try open(g).open, "a paid card pays no other contract")
    }
    /// A receipt can be matched to the wrong bill, and a closed Your bills takes nothing back.
    @Test(arguments: [true, false]) func theCardHasTheLastWord(receipt: Bool) async throws {
        let a = try phone(), f = try bill(a, paper: receipt ? BillJoin.receipt : ""), e = try card(a); var b = try #require(e.bill); b.keptIn = f.id; b.keptPaper = f.mails[0].id; e.bill = b
        if !receipt { a.folders.work.done(f, step: try open(f).id); f.state = .closed; try a.store.context.save() }
        #expect(try closed(a, e)); #expect(rows(a).isEmpty)
        await a.folders.unpaid(e)?.value; #expect(try !closed(a, e)); #expect(rows(a).map(\.kind) == [.bill])
        a.folders.paid(e); #expect(try closed(a, e)); #expect(rows(a).isEmpty)
    }
    /// The steps of two folders can have one number.
    @Test func aRowOfAnotherFolderDoesNotCoverTheCard() throws {
        let a = try phone(), old = try bill(a); old.state = .closed; try a.store.context.save()
        let new = try bill(a, "12.00", number: "QB 78"), e = try card(a); #expect(try open(old).id == open(new).id); #expect(try !closed(a, e))
        #expect(Set(rows(a).map(\.kind)) == [.folderStep, .bill])
    }
    /// The reminder stays on a paid card, and neither a new start nor a backup makes it speak.
    @Test func theReminderOfAPaidCardIsNotPlanned() async throws {
        let a = try phone(), f = try bill(a), e = try card(a, reminder: .now.addingTimeInterval(86_400)); a.folders.work.done(f, step: try open(f).id)
        #expect(a.folders.work.quietBills() == [e.id]); a.folders.settleCards(); #expect(e.bill?.reminder != nil)
        var b = try #require(e.bill); b.owed = true; e.bill = Bill(b.text); #expect(e.bill?.owed == true && e.bill?.reminder != nil, "what a backup holds"); #expect(a.folders.work.quietBills().isEmpty)
    }

    // MARK: The card on the screen

    /// The card of a chat follows Your bills while it is on the screen, and says no more to pay.
    @Test(arguments: [DynamicTypeSize.large, .accessibility5], ["", "none-"]) func theCardOnTheScreenFollowsYourBills(size: DynamicTypeSize, said: String) async throws {
        let a = try phone(), f = try bill(a), e = try card(a), router = Router(a), chat = ChatModel(a, chat: e.chat)
        if said.isEmpty { a.folders.work.done(f, step: try open(f).id) } else { e.bill = a.folders.work.noBill(try #require(e.bill)) }
        // The answer is there before the card is drawn, so its first drawing has it.
        let b = try #require(e.bill); _ = await a.cardBills.sure(a.ask(b, a.store)); #expect(a.live(b, in: a.store).closed)
        for look in [ColorScheme.light, .dark] {
            let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first), w = UIWindow(windowScene: scene)
            w.overrideUserInterfaceStyle = look == .dark ? .dark : .light
            w.rootViewController = UIHostingController(rootView: ScrollView { BillCard(entry: e, bill: b, chat: chat).padding(16) }.background(Ink.ground).dynamicTypeSize(size).environment(a).environment(router).modelContainer(a.store.container))
            w.makeKeyAndVisible(); defer { w.isHidden = true; w.rootViewController = nil }
            w.layoutIfNeeded()
            let picture = UIGraphicsImageRenderer(bounds: w.bounds).pngData { _ in w.drawHierarchy(in: w.bounds, afterScreenUpdates: true) }
            if let home = ProcessInfo.processInfo.environment["SIMULATOR_HOST_HOME"] {
                let dir = URL(filePath: "\(home)/caboose-paid-everywhere-shots", directoryHint: .isDirectory); try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
                try? picture.write(to: dir.appending(path: "ios-\(said)\(look == .dark ? "dark" : "light")-\(size == .large ? "normal" : "largest").png"))
            }
        }
    }
}
