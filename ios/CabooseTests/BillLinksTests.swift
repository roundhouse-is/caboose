import Foundation
import Testing
@testable import Caboose

/// What the person said of the bill of a mail with several papers, and the links between bills in a backup and when two folders become one
/// (bills-ways.json, which both apps are held to). The same as `BillLinksTest` of the Android app.
@MainActor struct BillLinksTests {
    private let zone = TimeZone(identifier: "UTC")!, now = When.date("2026-12-22T12:00:00Z")!, today = Day("2026-12-22")!
    private func list(_ k: String) throws -> [JSON] { try #require(vectors("bills-ways")[k]?.items) }
    private func num(_ o: JSON?) throws -> Int { try #require(Int(o?.encoded ?? "")) }
    private func work(_ store: Store, same: @escaping (String, String) async -> Bool? = { _, _ in nil }, _ answer: String = #"{"entries":[]}"#) -> FolderWork {
        let desk = MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox here") })
        var w = FolderWork(store: store, mail: desk, model: { FolderModel(room: 8_000) { _, _ in answer } }, now: { now }, zone: zone, language: "English")
        w.same = same
        return w
    }
    private func cases(_ f: Folder) -> [BillCase] { BillCases.of(FolderState(f.mails, f.entries, zone: zone), zone: zone, today: today) }

    @Test func whatThePersonSaidOfTheBillOfAMailGoesToItsPaperOnlyWhenThatIsTheOneBillOfTheMail() async throws {
        let texts = try #require(vectors("bills-ways")["papers"])
        for c in try list("parts") {
            let name = c["name"]?.text ?? "", store = try Store.temporary(), w = work(store), f = w.startBills(boxes: [1])
            var rows: [Int: String] = [:]
            func put(_ key: String, _ part: Int? = nil) -> Int {
                let id = f.numbered(); rows[id] = key
                var m = FolderMail(id: id, box: part == nil ? 1 : 0, uid: part == nil ? id : 0, messageId: part == nil ? "<m@energy.example>" : "", sender: "billing@energy.example", name: "Riverside Energy", subject: part == nil ? "Two bills" : "\(key).pdf", at: now.addingTimeInterval(Double(id) - 200), text: texts[key]?.text ?? "", place: .inside)
                if let part { m.paper = .mail; m.part = part; m.filed = now }
                f.mails.append(m)
                return id
            }
            let mail = put(c["mail"]?.text ?? "mail"), statement = c["how"]?.text == BillMail.howStatement
            try await w.read(f.id)
            let step = try #require(cases(f).first).id
            if c["typed"]?.flag == true { _ = w.fillBill(f, step: step, amount: "152.00", currency: "EUR") }
            if statement { #expect(w.applyStatementMatches(f.id, matches: [.init(caseId: step, caseName: "Riverside Energy", amount: "84.00", day: "2026-12-20", reference: "", quote: "Riverside Energy 84.00")]).count == 1) }
            else if c["paid"]?.flag == true { #expect(w.done(f, step: step) != nil, "\(name)") }
            for (n, batch) in (c["batches"]?.items ?? []).enumerated() {
                for k in batch.items ?? [] { _ = put(k.text ?? "", mail) }
                try await w.read(f.id)
                let got = cases(f).map { x in [rows[x.papers[0].mail] ?? "", x.info.amount, "\(x.info.typed)", "\(x.open)", "\(x.info.check)", "\(x.papers.count)", "\(x.asked != nil)"] }.sorted { $0[0] < $1[0] }
                let want = (c["want"]?.items?[n].items ?? []).map { x in [x["paper"]?.text ?? "", x["amount"]?.text ?? "", "\((x["typed"]?.items ?? []).compactMap(\.text))", "\(x["open"]?.flag == true)", "false", "1", "\(x["asked"]?.flag == true)"] }
                #expect(got == want, "\(name), \(n)")
                if statement { for x in cases(f) { #expect(BillsPage.line(x) == (x.open ? "Your statement says the bill of this mail is paid" : "Paid 20 Dec, in your statement"), "\(name)") } }
                if n == 0, let sum = c["first"]?.text { let id = try #require(cases(f).first).id; _ = w.fillBill(f, step: id, amount: sum, currency: "EUR"); _ = w.done(f, step: id) }
            }
        }
    }

    private func info(_ o: JSON?) throws -> FolderBill.Info { try JSONDecoder().decode(FolderBill.Info.self, from: Data(try #require(o).encoded.utf8)) }
    @Test func theBillOfAMailIsFoundAmongThoseOfItsPapers() throws {
        for c in try list("ones") {
            let of = try JSONDecoder().decode(FolderBill.Of.self, from: Data(try #require(c["of"]).encoded.utf8)), bills = try (c["bills"]?.items ?? []).map { try info($0) }
            #expect(FolderBill.one(of, bills, paid: c["paid"]?.flag == true) == Int(c["at"]?.encoded ?? ""), "\(c["name"]?.text ?? "")")
        }
        for c in try list("twins") {
            let a = try info(c["a"]), b = try info(c["b"]), same = c["same"]?.flag == true
            #expect(FolderBill.twins(a, b) == same && FolderBill.twins(b, a) == same, "\(c["name"]?.text ?? "")")
        }
        let a = FolderBill.Info(payee: "A", amount: "1.00", due: "2026-12-30")
        var doubtful = a, slip = a, whole = a
        doubtful.check = true; slip.due = ""; slip.account = "DE1"; slip.codes = ["c"]; whole.account = "DE1"; whole.codes = ["c"]
        #expect(FolderBill.filled(doubtful, slip) == whole)
    }

    private func put(_ f: Folder, _ key: String, _ text: String, _ part: Int?) -> Int {
        let id = f.numbered()
        var m = FolderMail(id: id, box: part == nil ? 1 : 0, uid: part == nil ? id : 0, messageId: part == nil ? "<m@energy.example>" : "", sender: "billing@energy.example", name: "Riverside Energy", subject: part == nil ? "Two bills" : "\(key).pdf", at: now.addingTimeInterval(Double(id) - 200), text: text, place: .inside)
        if let part { m.paper = .mail; m.part = part; m.filed = now }
        f.mails.append(m)
        return id
    }
    /// Your bills with a mail of 150.00 that the person said is paid, and its papers of 84.00 and 66.00.
    private func asked(_ store: Store, medical: Bool = false) async throws -> (w: FolderWork, f: Folder, mail: Int) {
        let texts = try #require(vectors("bills-ways")["papers"]), w = work(store), f = w.startBills(boxes: [1]), mail = put(f, "mail", texts["mail"]?.text ?? "", nil)
        try await w.read(f.id)
        let step = try #require(cases(f).first).id
        if medical { w.moveBill(f, step: step, to: "medical") }
        let done = w.done(f, step: step)
        #expect(done != nil)
        for k in ["a", "b"] { _ = put(f, k, texts[k]?.text ?? "", mail) }
        try await w.read(f.id)
        return (w, f, mail)
    }
    private func by(_ sum: String, _ f: Folder) throws -> BillCase { try #require(cases(f).first { $0.info.amount == sum }) }

    @Test func aPaymentOfAMailWithTwoBillsIsAskedAboutCountsInNoSumAndEachAnswerAndItsUndoHold() async throws {
        let store = try Store.temporary(), (w, f, _) = try await asked(store), l = cases(f), m = BillTotals.month(l, today: today)
        #expect(BillsPage.needs(l).count == 2 && BillsPage.next(l).isEmpty && BillsPage.old(l).isEmpty && !l.contains(where: BillsPage.asks))
        #expect(BillsPage.look(try by("84.00", f)) == "84.00 EUR. You said you paid the bill of this mail" && BillsPage.notCounted(l) == "2 bills that need a look are not counted.")
        #expect(m.due.isEmpty && m.settled.isEmpty && m.waiting.count == 2 && m.unknown.isEmpty && FolderState(f.mails, f.entries, zone: zone).openSteps.isEmpty)
        let a = try by("84.00", f).id, b = try by("66.00", f).id, done = w.oldPaid(f, [a])
        #expect(try by("84.00", f).state == "Paid 22 Dec, you said" && !by("84.00", f).open && by("66.00", f).asked != nil)
        #expect(BillTotals.month(cases(f), today: today).settled.map(\.cents) == [8_400])
        w.untell(f, done)
        #expect(try by("84.00", f).asked != nil)
        let old = try #require(w.notPaidYet(f, step: b))
        #expect(try by("66.00", f).asked == nil && BillsPage.next(cases(f)).map(\.id) == [b] && by("84.00", f).asked != nil)
        await w.undo(f, entries: [old])
        #expect(try by("66.00", f).asked != nil)
        // The first word itself is taken back, so there is nothing to ask.
        w.untell(f, f.entries.filter { BillMail.paidOf($0) != nil }.map(\.id))
        #expect(cases(f).allSatisfy { $0.open && $0.asked == nil })
    }

    @Test func anAnswerHoldsWhenOneMorePaperOfTheMailIsReadWhichIsAskedAboutItself() async throws {
        let store = try Store.temporary(), (w, f, mail) = try await asked(store)
        _ = w.oldPaid(f, [try by("84.00", f).id]); w.notPaidYet(f, step: try by("66.00", f).id)
        _ = put(f, "c", try #require(vectors("bills-ways")["papers"]?["c"]?.text), mail)
        try await w.read(f.id)
        let x = try ["84.00", "66.00", "152.00"].map { try by($0, f) }
        #expect(x.map(\.open) == [false, true, true] && x.map { $0.asked != nil } == [false, false, true])
    }

    @Test func theQuestionComesAlongInABackupAndWhenTwoFoldersBecomeOneAndItsBillsStayUnderTheLock() async throws {
        let store = try Store.temporary(), (_, f, mail) = try await asked(store, medical: true), l = cases(f)
        let under = BillCases.medical(FolderState(f.mails, f.entries, zone: zone), zone: zone, today: today)
        #expect(l.count == 2 && l.allSatisfy { $0.section == "medical" && under[$0.papers[0].mail] != nil } && under[mail] != nil)
        let copy = try JSONDecoder().decode(FolderCopy.self, from: JSONEncoder().encode(FolderCopy.of([f], [:]).copy))
        #expect(cases(try #require(copy.all([:]).first)).count { $0.asked != nil } == 2)
        let keep = folder("Mine", store, [self.mail(20, "gym")], [step(20, 20, gym)])
        #expect(await work(store).join(keep: keep, other: f) != nil)
        #expect(cases(keep).count == 3 && Set(cases(keep).filter { $0.asked != nil }.map(\.info.amount)) == ["84.00", "66.00"])
    }

    @Test func aBillInQuestionIsAskedAboutUntilTheAnswerAndNeverCalledUnpaid() throws {
        for c in try list("questions") {
            let name = c["name"]?.text ?? "", bills = c["bills"]?.items ?? []
            func at(_ d: String, _ hour: String = "09") -> Date { When.date("\(d)T\(hour):00:00Z")! }
            var mails: [FolderMail] = [], entries: [FolderEntry] = [], asks: [Int] = []
            for (n, b) in bills.enumerated() {
                var m = mail(n + 1, "m\(n)"); m.at = at(b["at"]?.text ?? ""); m.found = at("2026-12-21"); m.readAt = at("2026-12-21"); mails.append(m)
                var e = step(n + 1, n + 1, try info(b["info"])); e.at = m.at; entries.append(e)
                if b["asks"]?.flag == true { asks.append(n + 1) }
            }
            func done(_ id: Int, _ d: String, _ p: BillMail.PaidProof) { entries.append(FolderEntry(id: id, kind: .event, label: FolderEntry.done, words: "Paid", quote: "Done", mail: 0, message: UUID(), at: at(d, "12"), fix: .mine, fixed: at(d, "12"), plan: BillMail.writePaid(p))) }
            if let d = c["word"]?.text { var p = BillMail.PaidProof(step: BillMail.gone); p.of = .init(amount: "150.00", currency: "EUR"); p.asks = asks; done(90, d, p) }
            if let l = c["paid"]?.items { done(91, l[1].text ?? "", .init(step: try num(l[0]))) }
            let s = FolderState(mails, entries, zone: zone), x = try #require(BillCases.of(s, zone: zone, today: today).min { $0.id < $1.id })
            #expect((x.asked != nil) == (c["asked"]?.flag == true) && x.again == c["again"]?.text, "\(name): \(x.again)")
            if let state = c["state"]?.text { #expect(x.state == state, "\(name)") }
            #expect(!(x.unknown && !x.again.isEmpty) && x.again.isEmpty == (x.earlier == nil), "\(name)")
            func said(_ seen: Date, _ d: String) throws -> String {
                let r = FolderRemind(s, FolderTold(), seen: seen, now: try #require(Moment("\(d)T09:00"))), l = r.due.filter { $0.kind != .silence }
                #expect(l.allSatisfy { $0.question == (x.asked != nil) && ($0.step == nil) == $0.question }, "\(name)")
                if let n = l.first(where: { $0.entry?.id == x.id }), n.question {
                    let c = FolderBell.content("Your bills", l, r.lines(l), named: true, moves: true), about = FolderBell.read(c.userInfo)
                    #expect(FolderSpot(folder: UUID(), about: about.about.first ?? "").part == .bill(l[0].entry?.id ?? 0) && about.step == nil && about.about.contains(n.about) && FolderBell.categories.first { $0.identifier == c.categoryIdentifier }?.actions.map(\.title).contains("Done") == false, "\(name)")
                }
                return r.lines(l).joined(separator: "\n")
            }
            if let came = c["came"]?.text { let got = try said(.distantPast, "2026-12-22"); #expect(got == came, "\(name)") }
            for d in c["days"]?.items ?? [] { let day = d.items?[0].text ?? "", got = try said(.distantFuture, day); #expect(got == d.items?[1].text, "\(name), \(day)") }
            #expect(x.asked == nil || s.openSteps.isEmpty, "\(name)")
        }
    }

    @Test func theNoticeOfAQuestionOpensThePageOfItsBill() throws {
        let store = try Store.temporary(), app = AppModel(store: store, defaults: UserDefaults(suiteName: "bill-\(UUID().uuidString)")!), router = Router(app), f = folder("Your bills", store, [], [])
        for _ in 0..<2 { #expect(router.open(folder: f.id, at: "\(FolderSpot.bill)7") && router.path.suffix(2) == [.folder(f.id), .bill(BillPlace(folder: f.id, step: 7))] && router.path.count == 2 && router.spot == nil) }
    }

    @Test func notPaidAfterAllOfAReminderEndsTheQuestionForItsBillAloneAndUndoBringsItBack() async throws {
        let store = try Store.temporary(), (w, f, _) = try await asked(store)
        func of(_ sum: String) throws -> BillCase { try #require(cases(f).first { $0.papers.contains { $0.info.amount == sum } }) }
        let a = try of("84.00"), id = f.numbered()
        var m = mail(id, "again"); m.at = now.addingTimeInterval(1); f.mails.append(m)
        var i = a.info; i.amount = "89.00"; i.kind = BillJoin.reminder; i.join = BillJoin.same; i.into = a.id; i.rule = 2; i.typed = []; i.held = nil
        var e = step(id, id, i); e.at = m.at; f.entries.append(e)
        func check(_ open: Bool, _ line: Int = #line) throws { let c = try of("84.00"), other = try of("66.00"); #expect(c.open && !c.unknown && c.again.isEmpty == open && other.asked != nil, "line \(line)") }
        try check(false)
        var c = try of("84.00"), old = await w.unpaid(f, c, try #require(c.earlier))
        try check(true); await w.undo(f, entries: old); try check(false)
        // The same when the person answered before the reminder: both words are out of the way for this bill.
        f.entries.append(FolderEntry(id: f.numbered(), kind: .event, label: FolderEntry.done, words: "Paid", quote: "Done", mail: 0, message: UUID(), at: now, fix: .mine, fixed: now, plan: BillMail.writePaid(.init(step: a.id))))
        try check(false); c = try of("84.00"); old = await w.unpaid(f, c, try #require(c.earlier))
        try check(true); await w.undo(f, entries: old); try check(false)
    }

    @Test func aBillThatIsNotPaidYetStaysSoWhenOneMorePaperOfTheMailComes() async throws {
        let store = try Store.temporary(), (w, f, mail) = try await asked(store)
        #expect(w.notPaidYet(f, step: try by("84.00", f).id) != nil)
        _ = put(f, "c", try #require(vectors("bills-ways")["papers"]?["c"]?.text), mail)
        try await w.read(f.id)
        let x = try ["84.00", "66.00", "152.00"].map { try by($0, f) }
        #expect(x.allSatisfy(\.open) && x.map { $0.asked != nil } == [false, true, true])
    }

    @Test func wordsThatSayThereMayBeNothingToPayAreTheSameOnBothPhones() throws {
        for c in try list("noPay") { #expect((BillRead.noPay(c["text"]?.text ?? "")?.rawValue ?? "") == c["kind"]?.text, "\(c["text"]?.text ?? "")") }
        func i(_ kind: String) -> FolderBill.Info { .init(payee: "A", amount: "1.00", check: true, paper: BillPaper.pay, noPay: kind) }
        #expect(BillsPage.checkWhy(i("credit")) == "This may be a credit note." && BillsPage.checkWhy(i("collected")) == "This may be taken from your account by itself.")
        #expect(BillsPage.checkWhy(i("")) == "Caboose read two different totals, so look at the paper." && BillsPage.noPay(i("")).isEmpty)
    }

    @Test func thePaperThatMayBeACreditNoteSaysSoAlsoAfterTheSumWasTyped() async throws {
        let store = try Store.temporary()
        let w = work(store, #"{"entries":[{"mail":"1","kind":"bill","label":"invoice","value":"Credit note","quote":"Credit note"},{"mail":"1","kind":"bill","label":"payee","value":"Riverside Energy","quote":"Riverside Energy"},{"mail":"1","kind":"bill","label":"amount","value":"20.00 EUR","quote":"Total 20.00 EUR"}]}"#)
        let f = w.startBills(boxes: [1]), id = f.numbered()
        f.mails = [FolderMail(id: id, box: 1, uid: 1, messageId: "<c@energy.example>", sender: "billing@energy.example", name: "Riverside Energy", subject: "Bill", at: now.addingTimeInterval(-1), text: "Riverside Energy\nCredit note\nTotal 20.00 EUR\nDue 2026-12-30\nIBAN: DE89 3704 0044 0532 0130 00", place: .inside)]
        try await w.read(f.id)
        let c = try #require(cases(f).first)
        #expect(c.info.check && BillsPage.checkWhy(c.info) == "This may be a credit note.")
        _ = w.fillBill(f, step: c.id, amount: "21.00", currency: "EUR")
        let after = try #require(cases(f).first).info
        #expect(!after.check && BillsPage.noPay(after) == "This may be a credit note.")
    }

    @Test func aRestoredBackupKeepsTheLinksBetweenBillsAndOneFromBeforeDropsThoseThatAreWrong() throws {
        for c in try list("backups") {
            let copy = try JSONDecoder().decode(FolderCopy.self, from: Data(try #require(c["copy"]).encoded.utf8)), f = try #require(copy.all([:]).first), name = c["name"]?.text ?? ""
            for l in c["links"]?.items ?? [] {
                let id = try num(l["id"]), into = try num(l["into"]), ask = try num(l["ask"]), i = try #require(f.entries.first { $0.id == id }.flatMap(FolderBill.of))
                #expect(i.join == l["join"]?.text && i.into == into && i.ask == ask, "\(name) \(id)")
            }
            for m in c["mails"]?.fields ?? [] {
                let want = try num(m.value)
                #expect(f.entries.first { "\($0.id)" == m.key }.flatMap(BillMail.paidOf)?.mail == want, "\(name) \(m.key)")
            }
        }
    }

    private func step(_ id: Int, _ mail: Int, _ i: FolderBill.Info) -> FolderEntry {
        var e = FolderEntry(id: id, kind: .step, label: FolderBill.pay, words: FolderBill.words(i), quote: "Bill", mail: mail, at: now.addingTimeInterval(Double(id) - 1_000))
        e.yours = true; e.due = i.due; e.plan = FolderBill.write(i)
        return e
    }
    private func mail(_ id: Int, _ key: String) -> FolderMail {
        var m = FolderMail(id: id, box: 1, uid: id, messageId: "<\(key)@energy.example>", sender: "billing@energy.example", name: "Riverside Energy", subject: "Bill", at: now.addingTimeInterval(Double(id) - 1_000), text: "Bill", place: .inside)
        m.fits = .yes; m.read = true; m.readAt = now; m.byPerson = true
        return m
    }
    private func folder(_ name: String, _ store: Store, _ mails: [FolderMail], _ entries: [FolderEntry]) -> Folder {
        let f = Folder(name: name, at: Date(timeIntervalSince1970: 1_000)); f.state = .kept; f.said = Folder.none
        store.context.insert(f); store.number(f); f.mails = mails; f.entries = entries; f.next = 900; try? store.context.save()
        return f
    }
    private let energy = FolderBill.Info(payee: "Riverside Energy", amount: "84.00", currency: "EUR", due: "2026-12-30", number: "R-1")
    private let gym = FolderBill.Info(payee: "Harbour Gym", amount: "29.00", currency: "EUR", due: "2026-12-28")
    /// A bill, its reminder, one that is asked about, one whose bill is not there any more, and a payment that the mail of the reminder says.
    private func linked() -> (mails: [FolderMail], entries: [FolderEntry]) {
        var a = energy, b = energy, c = energy
        a.kind = BillJoin.reminder; a.due = "2027-01-05"; a.join = BillJoin.same; a.into = 50; a.rule = 2
        b.kind = BillJoin.reminder; b.amount = "90.00"; b.number = ""; b.join = BillJoin.ask; b.ask = 50; b.rule = 4
        c.kind = BillJoin.reminder; c.amount = "91.00"; c.number = ""; c.join = BillJoin.same; c.into = 777; c.rule = 2
        var paid = FolderEntry(id: 60, kind: .event, label: FolderEntry.done, words: "Paid", quote: "Bill", mail: 31, at: now)
        paid.plan = BillMail.writePaid(.init(how: BillMail.howMail, who: "Riverside Energy", mail: 31, step: 50))
        return ([mail(30, "bill"), mail(31, "reminder"), mail(32, "maybe")], [step(50, 30, energy), step(51, 31, a), step(52, 32, b), step(53, 32, c), paid])
    }
    private func check(_ f: Folder) throws {
        let mails = Dictionary(f.mails.map { ($0.messageId, $0.id) }) { a, _ in a }
        func of(_ key: String, _ sum: String) throws -> FolderEntry { try #require(f.entries.first { $0.mail == mails["<\(key)@energy.example>"] && FolderBill.of($0)?.amount == sum }) }
        let bill = try of("bill", "84.00").id, reminder = try #require(FolderBill.of(of("reminder", "84.00"))), maybe = try #require(FolderBill.of(of("maybe", "90.00"))), lost = try #require(FolderBill.of(of("maybe", "91.00")))
        #expect(bill != 50 && reminder.into == bill && maybe.ask == bill)
        #expect(lost.join.isEmpty && lost.into == 0 && lost.ask == 0 && lost.rule == 0)
        let paid = try #require(f.entries.first { $0.label == FolderEntry.done }.flatMap(BillMail.paidOf))
        #expect(paid.step == bill && paid.mail == mails["<reminder@energy.example>"])
        #expect(cases(f).first { $0.papers.contains { $0.step == bill } }?.papers.count == 2)
        #expect(cases(f).first { $0.info.payee == "Harbour Gym" }?.open != false, "another bill is not paid by it")
    }

    @Test func theLinksBetweenBillsAndTheMailOfAPaymentComeAlongWhenTwoFoldersBecomeOne() async throws {
        let store = try Store.temporary(), l = linked()
        let keep = folder("Mine", store, [mail(20, "gym")], [step(20, 20, gym)]), other = folder("Other", store, l.mails, l.entries)
        #expect(await work(store).join(keep: keep, other: other) != nil)
        try check(keep)
        #expect(cases(keep).contains { $0.info.payee == "Harbour Gym" })
    }

    @Test func theLinksBetweenBillsAndTheMailOfAPaymentComeAlongInABackup() throws {
        let store = try Store.temporary(), l = linked()
        let first = folder("Mine", store, [mail(20, "gym")], [step(20, 20, gym)]), f = folder("Your bills", store, l.mails, l.entries)
        let data = try JSONEncoder().encode(FolderCopy.of([first, f], [:]).copy), copy = try JSONDecoder().decode(FolderCopy.self, from: data)
        #expect(copy.links == true, "Android and iPhone trust its links")
        try check(try #require(copy.all([:]).first { $0.name == "Your bills" }))
    }

    @Test func aWordThatABillIsPaidGoesToTheOneThatStaysWhenItsTwinTakesItsPlace() async throws {
        let store = try Store.temporary()
        var late = energy; late.kind = BillJoin.reminder; late.amount = "85.00"; late.join = BillJoin.same; late.into = 50; late.rule = 2
        let paid = FolderEntry(id: 60, kind: .event, label: FolderEntry.done, words: FolderState.did(FolderBill.words(energy)), quote: "Done", mail: 0, message: UUID(), at: now, fix: .mine, fixed: now, plan: BillMail.writePaid(.init(step: 50)))
        let keep = folder("Mine", store, [mail(20, "bill")], [step(20, 20, energy)]), other = folder("Other", store, [mail(30, "again"), mail(31, "reminder")], [step(50, 30, energy), step(51, 31, late), paid])
        #expect(await work(store, same: { $0 == $1 }).join(keep: keep, other: other) != nil)
        let gone = try #require(keep.entries.first { $0.replaced != nil && FolderBill.of($0) != nil }), stays = try #require(gone.replaced)
        #expect(keep.entries.first { $0.label == FolderEntry.done }.flatMap(BillMail.paidOf)?.step == stays)
        #expect(keep.entries.compactMap(FolderBill.of).first { $0.kind == BillJoin.reminder }?.into == stays)
    }
}
