import Foundation
import SwiftData
import Testing
import UIKit
@testable import Caboose

/// What the person makes private: the shared rule of lock.json, and the word on a file wherever that file is. Every name is invented.
@MainActor @Suite struct PrivatePapersTests {
    /// The reading of a paper goes on after the test that brought it, and needs its app.
    private static var phones: [AppModel] = []
    private func phone(_ lock: AppLock? = nil) throws -> AppModel {
        let a = AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: "private-\(UUID().uuidString)")!, secrets: Secrets(saved: false), lock: lock)
        Self.phones.append(a)
        // It starts empty, so there is nothing to read first, see `aPaperAsksUntilThePapersWereRead`.
        _ = a.store.privates
        return a
    }
    private func file(_ a: AppModel, _ text: String, _ kind: String = "pdf") throws -> URL { a.store.media.appending(path: try a.store.keep(Data(text.utf8), as: kind)) }
    private func photo(_ color: UIColor, _ size: CGSize = CGSize(width: 48, height: 36)) -> Data {
        let f = UIGraphicsImageRendererFormat(); f.scale = 1
        return UIGraphicsImageRenderer(size: size, format: f).jpegData(withCompressionQuality: 0.95) { c in
            color.setFill(); c.fill(CGRect(origin: .zero, size: size)); UIColor.blue.setFill(); c.fill(CGRect(x: 3, y: 5, width: 9, height: 4))
        }
    }
    @discardableResult private func make(_ a: AppModel, _ u: URL, _ on: Bool = true) throws -> () -> Void { a.store.privates.say([try #require(a.store.privates.key(u))], on) }
    private func folder(_ a: AppModel, _ name: String) -> Folder {
        let f = Folder(name: name, at: .now); f.state = .kept; f.said = Folder.none
        a.store.context.insert(f)
        return f
    }

    // MARK: The rule

    @Test func whatAsksFollowsTheSharedCases() throws {
        let doc = try #require(try vectors("lock")["private"]), asks = try #require(doc["asks"]?.items), mails = try #require(doc["mails"]?["cases"]?.items)
        #expect(!asks.isEmpty && !mails.isEmpty)
        for c in asks { #expect(PaperLock.asks(c["word"]?.flag, medical: c["medical"]?.flag == true) == c["asks"]?.flag, "\(c["name"]?.text ?? "")") }
        for c in mails { #expect(PaperLock.mailAsks((c["papers"]?.items ?? []).map(\.flag)) == c["asks"]?.flag, "\(c["name"]?.text ?? "")") }
    }
    @Test func whatARestoreLeavesFollowsTheSharedCases() throws {
        let all = try #require(try vectors("lock")["private"]?["restores"]?["cases"]?.items)
        #expect(!all.isEmpty)
        for c in all {
            func rows(_ k: String) -> [PrivateRow] { (c[k]?.items ?? []).map { r in let f = r["file"]?.text ?? ""; return PrivateRow(hash: f, size: 1, first: r["of"]?.text ?? f, word: r["word"]?.flag, at: 0) } }
            let left = PaperLock.merge(rows("here"), rows("came"), filed: Set((c["filed"]?.items ?? []).compactMap(\.text)))
            let by = Dictionary(uniqueKeysWithValues: left.map { ($0.hash, $0) }), want = c["words"]?.fields ?? []
            #expect(Set(by.keys) == Set(want.map(\.key)) && want.allSatisfy { w in by[w.key].flatMap { by[$0.first]?.word } == w.value.flag }, "\(c["name"]?.text ?? "")")
        }
    }
    @Test func theRowsOfYourBillsFollowTheSharedCases() throws {
        let zone = TimeZone(identifier: "UTC")!, today = try #require(Day("2026-12-19")), all = try #require(try vectors("lock")["private"]?["folders"]?["cases"]?.items)
        #expect(!all.isEmpty)
        for c in all {
            let mails = try (c["mails"]?.items ?? []).map { x in
                var m = FolderMail(); m.id = try #require(x["id"]?.count); m.subject = x["subject"]?.text ?? ""; m.at = Date(timeIntervalSince1970: Double(m.id)); m.text = "Bill"; m.place = .inside; m.read = true; m.readAt = m.at
                if let f = x["file"]?.text { m.part = x["part"]?.count; m.paper = m.part == nil ? .camera : .mail; m.file = PaperFile(name: "\(f).pdf", kind: PaperFile.pdf, size: f.count) } else { m.messageId = "<\(m.id)@x.example>"; m.refs = (x["refs"]?.text).map { [$0] } ?? [] }
                return m
            }
            let steps = try (c["bills"]?.items ?? []).map { x in
                let id = try #require(x["id"]?.count), mail = try #require(x["mail"]?.count)
                var info = FolderBill.Info(payee: "Payee \(id)", amount: "\(id).00", currency: "EUR", due: "2026-12-28", section: x["section"]?.text ?? "", how: "model")
                if let ask = x["ask"]?.count { info.join = BillJoin.ask; info.ask = ask; info.rule = 1 }
                var e = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(info), quote: "Bill", mail: mail, at: Date(timeIntervalSince1970: Double(mail))); e.id = id; e.yours = true; e.due = info.due
                e.plan = String(decoding: try JSONEncoder().encode(info), as: UTF8.self)
                return e
            }
            let paid = try (c["proofs"]?.fields ?? []).map { f in
                let step = try #require(steps.first { $0.id == Int(f.key) }), mail = try #require(f.value.count)
                var e = FolderEntry(kind: .event, label: FolderEntry.done, words: FolderState.did(step.words), quote: "Bill", mail: mail, at: Date(timeIntervalSince1970: 10)); e.id = step.id + 90
                e.plan = BillMail.writePaid(.init(how: BillMail.howMail, day: "2026-12-18", mail: mail, step: step.id))
                return e
            }
            let said = Dictionary(uniqueKeysWithValues: (c["said"]?.fields ?? []).compactMap { f in f.value.flag.map { (Int(f.key) ?? 0, $0) } }), state = FolderState(mails, steps + paid, zone: zone), cases = BillCases.of(state, zone: zone, today: today)
            let want = Dictionary(uniqueKeysWithValues: (c["under"]?.fields ?? []).map { (Int($0.key) ?? 0, $0.value.text ?? "") })
            func rows(_ said: [Int: Bool]) -> [Int: String] { PaperLock.rows(state, BillCases.medical(state, zone: zone, today: today, said: said), said) }
            let under = rows(said), papers = BillCases.papers(state, cases)
            #expect(under == want, "\(c["name"]?.text ?? "")")
            #expect(papers == Dictionary(uniqueKeysWithValues: (c["papers"]?.fields ?? []).map { (Int($0.key) ?? 0, Set(($0.value.items ?? []).compactMap(\.count))) }), "papers: \(c["name"]?.text ?? "")")
            #expect(cases.filter { BillCases.hidden($0, Set(under.keys)) }.map(\.id).sorted() == (c["hidden"]?.items ?? []).compactMap(\.count), "hidden: \(c["name"]?.text ?? "")")
            // One word on the page of a bill, and nothing of it asks by itself any more.
            for (id, l) in papers { #expect(l.isDisjoint(with: rows(said.merging(l.map { ($0, false) }) { _, b in b }).keys), "bill \(id): \(c["name"]?.text ?? "")") }
        }
    }

    @Test func thePageOfABillFollowsTheSharedCases() throws {
        let all = try #require(try vectors("lock")["private"]?["pages"]?["cases"]?.items)
        #expect(!all.isEmpty)
        for c in all {
            func ids(_ k: String) -> [Int] { (c[k]?.items ?? []).compactMap(\.count) }
            let page = PaperLock.page(ids("papers"), Set(ids("under")), shut: c["shut"]?.flag == true)
            #expect(page == PaperLock.Page(shut: Set(ids("hidden")), unlock: c["unlock"]?.flag == true, words: c["words"]?.flag == true), "\(c["name"]?.text ?? "")")
        }
    }

    @Test func theQuestionAboutTwoPapersFollowsTheSharedCases() throws {
        let all = try #require(try vectors("lock")["private"]?["questions"]?["cases"]?.items), iban = "DE89370400440532013000"
        func paper(_ id: Int, _ account: String) -> CasePaper { CasePaper(step: id, mail: id, label: "Invoice", day: nil, info: FolderBill.Info(payee: "Payee", amount: "84.00", currency: "EUR", account: account)) }
        #expect(!all.isEmpty)
        for c in all {
            let two = c["accounts"]?.flag == true
            let q = Compare(rule: try #require(c["rule"]?.count), why: c["why"]?.text ?? "", here: paper(2, two ? "FR1420041010050500013M02606" : iban), there: paper(1, iban), other: 1)
            #expect(q.accounts == two && BillCases.why(q, under: Set((c["under"]?.items ?? []).compactMap(\.count))) == c["says"]?.text, "\(c["name"]?.text ?? "")")
        }
    }

    @Test func theCardsOfAnOldVersionFollowTheSharedCases() throws {
        let zone = TimeZone(identifier: "UTC")!, today = try #require(Day("2026-12-19")), all = try #require(try vectors("lock")["private"]?["cards"]?["cases"]?.items)
        #expect(!all.isEmpty)
        for c in all {
            let o = try #require(c["card"]), name = c["name"]?.text ?? "", said = Dictionary(uniqueKeysWithValues: (c["said"]?.fields ?? []).compactMap { f in f.value.flag.map { (Int(f.key) ?? 0, $0) } })
            let found = BillLink.among(try [("bills", "same"), ("closed", "sameClosed")].compactMap { key, same in
                guard let bills = c[key]?.items else { return nil }
                let mails = try bills.map { b in
                    var m = FolderMail(); m.id = try #require(b["mail"]?.count); m.subject = b["payee"]?.text ?? ""; m.at = Date(timeIntervalSince1970: Double(m.id)); m.text = "Bill of \(m.subject)"; m.place = .inside; m.read = true; m.readAt = m.at; m.paper = .camera
                    return m
                }
                let steps = try bills.map { b in
                    var i = info(b); let mail = try #require(b["mail"]?.count)
                    if let ask = b["ask"]?.count { i.join = BillJoin.ask; i.ask = ask; i.rule = 1 }
                    let e = try step(i, mail, id: try #require(b["id"]?.count))
                    return b["sent"] == nil ? e : BillSide.sent(e, i, by: true)
                }
                let state = FolderState(mails, steps, zone: zone), cases = BillCases.of(state, zone: zone, today: today)
                let card = BillLink.Card(info: info(o), paper: (o["in"]?.text ?? "bills") == key ? o["paper"]?.count : nil, from: o["from"]?.flag == true)
                var f = BillLink.of(card, same: Set((o[same]?.items ?? []).compactMap(\.count)), cases, under: Set(BillCases.medical(state, zone: zone, today: today, cases: cases, said: said).keys), sent: BillCases.sent(state, today)); f.open = key == "bills"
                return f
            })
            let asks = BillLink.asks(o["mark"]?.flag, page: o["page"]?.flag == true, found)
            #expect(asks == c["asks"]?.flag && found.bill?.id == c["bill"]?.count, "\(name): \(asks), \(found.bill?.id ?? 0)")
            #expect((found.held != nil) == (c["held"]?.flag == true), "\(name): held")
        }
        func info(_ o: JSON) -> FolderBill.Info {
            func s(_ k: String) -> String { o[k]?.text ?? "" }
            return FolderBill.Info(payee: s("payee"), amount: s("amount"), currency: "EUR", due: s("due"), account: s("account"), reference: s("reference"), section: s("section"), how: "model", number: s("number"))
        }
    }
    private func step(_ i: FolderBill.Info, _ mail: Int, id: Int) throws -> FolderEntry {
        var e = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(i), quote: "Bill", mail: mail, at: Date(timeIntervalSince1970: Double(mail))); e.id = id; e.yours = true; e.due = i.due
        e.plan = String(decoding: try JSONEncoder().encode(i), as: UTF8.self)
        return e
    }

    /// What the card says once Your bills was looked through.
    private func asks(_ a: AppModel, _ b: Bill) async -> Bool {
        while a.medical(b, in: a.store) == nil { #expect(a.asks(b, in: a.store), "it shows while nobody knows"); await Task.yield() }
        return a.asks(b, in: a.store)
    }
    private func dentist(_ a: AppModel) throws -> Bill {
        Bill(payee: .init("Zahnarztpraxis Beispiel", .compare), account: .init("DE89370400440532013000", .sum), amount: .init("64.20", .printed), reference: .init("Z-1180", .printed), due: .init("2027-01-05", .printed))
    }
    private func paper(_ a: AppModel, _ f: Folder) throws -> FolderMail {
        var p = FolderPapers.added(.camera, "Bill", try FolderFiles.put(a.store, Data("%PDF the bill".utf8), PaperFile.pdf), now: .now, text: "Bill"); p.id = f.numbered(); p.read = true; p.readAt = .now
        return p
    }
    private func dental(_ s: String, _ p: FolderMail) throws -> FolderEntry {
        try step(FolderBill.Info(payee: "Zahnarztpraxis Beispiel", amount: "64.20", currency: "EUR", due: "2027-01-05", account: "DE89370400440532013000", section: s, how: "model", number: "Z-1180"), p.id, id: 900)
    }

    /// The notes as version 0.19.0 wrote them: they say nothing of a medical bill, which is not the same as no.
    @Test func anOldCardAsksForTheMedicalBillInYourBillsItIsOf() async throws {
        let a = try phone(), none = try file(a, "%PDF another"), same = try file(a, "%PDF the bill")
        var made = try dentist(a); made.keepDone = true; made.original = none.lastPathComponent
        let text = made.text; #expect(!text.contains("medical"))
        let old = try #require(Bill(text)), letter = try #require(LetterNote(#"{"letter":{"sender":"Zahnarztpraxis Beispiel"},"files":["\#(same.lastPathComponent)"]}"#))
        #expect(old.medical == nil && letter.medical == nil && !a.asks(old, in: a.store), "no Your bills")
        let f = a.folders.work.startBills(), p = try paper(a, f); f.mails = [p]
        f.entries = [try dental("one_off", p)]; #expect(await !asks(a, old)); #expect(await !a.medical(letter, in: a.store))
        f.entries = [try dental("medical", p)]; #expect(await asks(a, old), "by its words, and live"); #expect(await a.medical(letter, in: a.store), "a letter card, by its file")
        var new = old; new.medical = false; #expect(await !asks(a, new), "a new card says it itself"); #expect(Bill(new.text)?.medical == false)
        try make(a, same, false); #expect(await !asks(a, old), "taken back")
    }
    /// Closing Your bills, or starting it again, opens nothing.
    @Test func anOldCardAsksAlsoWhileYourBillsIsClosedOrStartedAgain() async throws {
        let a = try phone(), none = try file(a, "%PDF another"), same = try file(a, "%PDF the bill"); var old = try dentist(a); old.original = none.lastPathComponent
        let letter = try #require(LetterNote(#"{"letter":{"sender":"Zahnarztpraxis Beispiel"},"files":["\#(same.lastPathComponent)"]}"#))
        let f = a.folders.work.startBills(), p = try paper(a, f); f.mails = [p]; f.entries = [try dental("medical", p)]; f.state = .closed
        #expect(await asks(a, old), "closed"); #expect(await a.medical(letter, in: a.store), "closed, a letter card")
        let new = a.folders.work.startBills(); #expect(new !== f && a.folders.bills === new)
        #expect(await asks(a, old), "and a new one was started"); #expect(await a.medical(letter, in: a.store))
        // Its paper has the same number there as another bill in the new one.
        old.keptIn = UUID(); old.keptPaper = 1; f.state = .kept; new.state = .removed; try a.store.context.save()
        f.mails = [p, { var q = p; q.id = 1; q.file = nil; q.text = "Another"; return q }()]
        f.entries = [try dental("medical", p), try { var e = try step(FolderBill.Info(payee: "Stromwerk Beispiel", amount: "84.00", currency: "EUR", due: "2027-01-08", section: "one_off", how: "model", number: "S-77"), 1, id: 901); e.id = 901; return e }()]
        #expect(await asks(a, old), "its Your bills is gone")
    }
    /// The bill that a card notes holds the payment also in a closed Your bills. One that it only finds does so in an open one. The lock stays.
    @Test func aCardWaitsForTheQuestionAboutItsBill() async throws {
        let a = try phone(), same = try file(a, "%PDF the bill"); var old = try dentist(a); old.original = same.lastPathComponent
        let f = a.folders.work.startBills(), p = try paper(a, f); var q = p; q.id = f.numbered(); q.file = nil; f.mails = [q, p]
        var i = FolderBill.Info(payee: "Zahnarztpraxis Beispiel", amount: "64.20", currency: "EUR", due: "2027-01-05", account: "FR1420041010050500013M02606", section: "medical", how: "model", number: "Z-1180")
        let first = try step(i, q.id, id: 899); i.account = "DE89370400440532013000"; i.join = BillJoin.ask; i.ask = 899; i.rule = 1
        f.entries = [first, try step(i, p.id, id: 900)]; try a.store.context.save()
        var linked = old; linked.keptIn = f.id; linked.keptPaper = p.id; linked.medical = true
        for (b, name) in [(old, "old"), (linked, "of a scan")] {
            f.state = .kept; #expect(await asks(a, b)); #expect(try await held(a, b) == .init(folder: f.id, step: 900), "\(name), open")
            f.state = .closed; #expect(try await held(a, b) == (b.keptIn == nil ? nil : .init(folder: f.id, step: 900)), "\(name), closed"); #expect(await asks(a, b), "\(name), still locked")
        }
    }
    /// The page that the card waits for, once Your bills was looked through as it is now.
    private func held(_ a: AppModel, _ b: Bill) async throws -> BillLink.Held? {
        _ = await a.cardBills.sure(a.ask(b, a.store))
        return a.live(b, in: a.store).held
    }
    /// A card that the page of a bill made looks at that bill, wherever the person moved it, and so does one of a scan that went into Your bills.
    @Test func aCardFromThePageOfABillFollowsItsSection() async throws {
        let a = try phone(), f = a.folders.work.startBills(), p = try paper(a, f); f.mails = [p]
        var b = try dentist(a); b.original = try file(a, "%PDF another").lastPathComponent; b.medical = false; b.keptIn = f.id; b.keptPaper = p.id
        f.entries = [try dental("medical", p)]; #expect(await asks(a, b), "a scan that went into Your bills")
        b.keepDone = true; #expect(await asks(a, b), "moved to Medical")
        b.medical = true; f.entries = [try dental("one_off", p)]; #expect(await !asks(a, b), "and out of it")
        f.mails = []; f.entries = []; #expect(await asks(a, b), "gone, so what it said counts")
    }
    /// A card of a scan or a letter that notes no paper there is known by its file.
    @Test func aCardWhosePaperIsInYourBillsFollowsItsSection() async throws {
        let a = try phone(), f = a.folders.work.startBills(), p = try paper(a, f); f.mails = [p]; f.entries = [try dental("medical", p)]
        var b = try dentist(a), n = LetterNote(letter: Letter(sender: "Zahnarztpraxis Beispiel")); b.medical = false; n.medical = false
        let same = try file(a, "%PDF the bill").lastPathComponent; b.original = same; n.files = [same]
        #expect(await asks(a, b)); #expect(await a.medical(n, in: a.store))
        let other = try file(a, "%PDF another").lastPathComponent
        b.original = other; n.files = [other]; #expect(await !asks(a, b), "another file"); #expect(await !a.medical(n, in: a.store), "another letter")
    }
    /// A drawing of the card costs the screen nothing to speak of, also with many bills.
    @Test func aCardIsDrawnFastWithFiveHundredBills() async throws {
        let a = try phone(), f = a.folders.work.startBills(); var mails: [FolderMail] = [], steps: [FolderEntry] = []
        for n in 1...500 {
            var m = FolderMail(id: n, box: 1, uid: n, sender: "s@x\(n).example", subject: "Bill \(n)", at: Date(timeIntervalSince1970: Double(n)), text: String(repeating: "Total 10.00 EUR. ", count: 60), place: .inside); m.read = true; m.readAt = .now
            mails.append(m); steps.append(try step(FolderBill.Info(payee: "Payee \(n)", amount: "10.00", currency: "EUR", due: "2026-12-\(10 + n % 20)", section: n % 9 == 0 ? "medical" : "one_off", how: "model", number: "N-\(n)"), n, id: 1_000 + n))
        }
        f.mails = mails; f.entries = steps; try a.store.context.save()
        var b = try dentist(a); b.original = try file(a, "%PDF another").lastPathComponent; b.keepDone = true
        func draw() { _ = a.asks(b, in: a.store); _ = a.live(b, in: a.store) }
        let clock = ContinuousClock(), first = clock.measure(draw), began = clock.now
        _ = await asks(a, b); let known = clock.now - began, later = (0..<20).map { _ in clock.measure(draw) }.sorted()[10]
        print("CARD with 500 bills: first drawing \(first), known after \(known), later drawings \(later)")
        // Against the search on the same machine: a drawing that looks through all bills again takes about as long as `known`.
        #expect(later < .milliseconds(5) + known / 50, "\(later) after \(known)")
    }

    // MARK: The word hangs on the file

    @Test func theSameFileIsPrivateEverywhereAlsoLaterAndAnotherIsNot() throws {
        let a = try phone(), p = a.store.privates, f = try file(a, "Work contract, Nordlicht Werke")
        #expect(!p.asks(f)); try make(a, f)
        #expect(p.asks(f))
        let later = try file(a, "Work contract, Nordlicht Werke")
        #expect(later != f && p.asks(later), "the same bytes under another name")
        #expect(!p.asks(try file(a, "Work contract, Nordlicht Werkf")), "another file of the same size")
        try make(a, later, false)
        #expect(!p.asks(f), "taken back everywhere")
        // It is in the store, and not only in this run of the app.
        try make(a, f)
        #expect(PrivatePapers(a.store).asks(later))
    }
    @Test func undoBringsBackWhatWasSaidBefore() throws {
        let a = try phone(), f = try file(a, "Letter"), back = try make(a, f)
        #expect(a.store.privates.asks(f)); back(); #expect(a.store.privates.word(f) == nil)
        try make(a, f, false); try make(a, f)()
        #expect(a.store.privates.word(f) == false, "not private any more, as before")
    }
    @Test func aTurnedPhotoAndACopyOfItStayPrivateWithTheWordComingLater() async throws {
        let a = try phone(), p = a.store.privates, f = a.store.media.appending(path: try a.store.keep(photo(.red), as: "jpg"))
        try make(a, f)
        let was = try #require(p.key(f))
        #expect(await Pictures.turn(f) { p.copied(was, PrivatePapers.key($0)) })
        #expect(p.key(f) != was && p.asks(f), "turned")
        #expect(!p.asks(a.store.media.appending(path: try a.store.keep(photo(.green), as: "jpg"))), "another photo")
        let big = photo(.yellow), small = photo(.yellow, CGSize(width: 24, height: 18)), kept = a.store.media.appending(path: try a.store.keep(small, as: "jpg")), from = a.store.media.appending(path: try a.store.keep(big, as: "jpg"))
        p.copied([big], small); #expect(!p.asks(kept))
        try make(a, from); #expect(p.asks(kept), "a word that comes later counts for the copy")
        try make(a, kept, false); #expect(!p.asks(from), "and taken back for one it is for both")
    }
    @Test func aPhotoPutIntoAFolderIsPrivateThereToo() async throws {
        let a = try phone(), d = photo(.red, CGSize(width: 640, height: 480)), u = a.store.media.appending(path: try a.store.keep(d, as: "jpg")), f = folder(a, "New job")
        try make(a, u)
        try await a.folders.work.addPaper(f.id, .shared, [d], name: "Work contract")
        let paper = try #require(f.mails.first), copy = try #require(paper.file)
        #expect(a.store.privates.key(FolderFiles.url(a.store, copy)) != a.store.privates.key(u), "Caboose made its own copy")
        #expect(a.store.privates.covered(f) == [paper.id: "Work contract"])
    }
    @Test func aFileOfAChatIsPrivateByItsWordsAndInTheFolderItGoesTo() async throws {
        let a = try phone(), chat = Chat(title: "New job", system: ""), e = Entry(order: 0, role: .user, text: "What does it say?"), f = folder(a, "New job")
        let file = Attached(order: 0, name: "Contract.pdf", text: FileText(lines: "The trial period ends on 30 June 2027"))
        a.store.context.insert(chat); a.store.context.insert(e); e.chat = chat; a.store.context.insert(file); file.entry = e
        a.store.privates.say([try #require(a.store.privates.key(file))], true)
        #expect(a.store.privates.asks(file))
        #expect(await a.folders.bring(f, .file(file)) == nil)
        #expect(a.store.privates.covered(f).values.sorted() == ["Contract.pdf"])
        // Search finds it by its name, and by nothing that is in it.
        try a.store.context.save()
        #expect(a.store.files("Contract") == [.file(file)] && a.store.files("trial period").isEmpty)
        a.store.privates.say([try #require(a.store.privates.key(file))], false)
        #expect(a.store.files("trial period") == [.file(file)])
    }
    /// The chats part of a search: the words of a private file stand in no message, so they find no chat and show in no line of one.
    @Test func aSearchDoesNotFindAChatByTheWordsOfAPrivateFile() throws {
        let a = try phone(), chat = Chat(title: "New job", system: ""), e = Entry(order: 0, role: .user, text: "What does it say?"), file = Attached(order: 0, name: "Contract.pdf", text: FileText(lines: "Probezeit sechs Monate"))
        a.store.context.insert(chat); a.store.context.insert(e); e.chat = chat; a.store.context.insert(file); file.entry = e
        a.store.privates.say([try #require(a.store.privates.key(file))], true); try a.store.context.save()
        #expect(a.store.search("Probezeit").isEmpty && a.store.files("Probezeit").isEmpty)
        #expect(a.store.search("does it say").map(\.id) == [chat.id], "the chat is found by what the person wrote")
        // What Similar compares of a chat has the name of a file and none of its words, private or not.
        #expect(PastChats.texts(a.store.context).map(\.words) == ["New job\nWhat does it say?\n[attached: Contract.pdf]\n"])
    }

    // MARK: The words over what is locked

    /// Your health is locked over that folder and over what belongs to a medical bill, and private papers everywhere else, also in Your bills.
    @Test func onlyWhatIsOfYourHealthSaysSo() throws {
        let a = try phone(), p = a.store.privates, job = folder(a, "New job"), health = a.folders.work.startHealth(), bills = a.folders.work.startBills()
        func bill(_ section: String, _ name: String) throws -> FolderMail {
            var m = FolderPapers.added(.camera, name, try FolderFiles.put(a.store, Data("%PDF \(name)".utf8), PaperFile.pdf, complete: false), now: .now, text: "Bill"); m.id = bills.numbered(); m.place = .inside; m.read = true; m.readAt = .now
            let info = FolderBill.Info(payee: name, amount: "20.00", currency: "EUR", due: "2026-12-28", section: section, how: "model")
            var e = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(info), quote: "Bill", mail: m.id, at: m.at); e.id = bills.numbered(); e.yours = true; e.due = info.due
            e.plan = String(decoding: try JSONEncoder().encode(info), as: UTF8.self)
            bills.mails.append(m); bills.entries.append(e)
            return m
        }
        let power = try bill("home", "Stromwerk")
        p.say([try #require(p.key(power))], true)
        #expect(p.covered(bills).keys.sorted() == [power.id], "it is under the lock")
        #expect(!p.ofHealth(bills, power.id) && !p.ofHealth(bills), "and not of Your health")
        let doctor = try bill("medical", "Zahnarztpraxis")
        #expect(p.ofHealth(bills, doctor.id) && p.ofHealth(bills) && !p.ofHealth(bills, power.id))
        #expect(p.ofHealth(health) && p.ofHealth(health, 1) && !p.ofHealth(job) && !p.ofHealth(job, 1))
    }

    // MARK: The store of the last release

    /// 0.18.1 has the same models without `PrivatePaper` and what is kept of a mailbox for Your bills. The update keeps what is in its store, and a word can be said and is kept.
    @Test func aStoreOfTheLastReleaseOpensAndTakesAWord() throws {
        let at = URL.temporaryDirectory.appending(path: "private-migrate-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: at) }
        try withShippedSchema { schema in
            let old = Schema([
                Chat.self, Entry.self, Waiting.self, Memory.self, Document.self, DocVersion.self, Attached.self, Meaning.self, Skill.self, SkillVersion.self, Automation.self, AutomationRun.self, Folder.self, MailCursor.self, ShopPage.self, ShopWatch.self, ShopDeal.self, ShopAlert.self, ShopGift.self, ShopWaitItem.self, NotSuggested.self,
            ], version: Schema.Version(1, 18, 1))
            #expect(Set(schema.entities.map(\.name)).subtracting(old.entities.map(\.name)) == ["PrivatePaper", "PaperIndex", "MailBoxSpan", "MailHead", "MailSenderSaid", "PriceWatch", "StandingWatch", "WatchSource", "WatchEvent"])
            let long = String(repeating: "m", count: 2_000_000)
            do {
                let store = try shippedContainer(old, at: at), c = store.mainContext, chat = Chat(title: "New job", system: ""), e = Entry(order: 0, role: .user, text: "What does it say?"), f = Folder(name: "New job", at: .now)
                c.insert(chat); c.insert(e); e.chat = chat
                let file = Attached(order: 0, name: "Contract.pdf", text: FileText(lines: "Probezeit")); c.insert(file); file.entry = e
                var m = FolderMail(); m.id = 1; m.subject = "Work contract"; m.text = long; m.place = .inside; f.mails = [m]; c.insert(f)
                try c.save()
            }
            for round in 1...2 {
                let store = try shippedContainer(schema, at: at), c = store.mainContext
                let chat = try #require(try c.fetch(FetchDescriptor<Chat>()).first), f = try #require(try c.fetch(FetchDescriptor<Folder>()).first)
                #expect(chat.title == "New job" && chat.entries.first?.files.first?.name == "Contract.pdf" && f.mails.first?.text == long, "opened \(round) times")
                let said = try c.fetch(FetchDescriptor<PrivatePaper>())
                #expect(said.count == round - 1 && said.allSatisfy { $0.sha == "a1" && $0.word == true })
                if round == 1 { c.insert(PrivatePaper(PrivateRow(hash: "a1", size: 5, first: "a1", word: true, at: 1))); try c.save() }
            }
        }
    }
    @Test func twoScansWithoutWordsAreNotTheSamePaper() throws {
        let a = try phone(), blank = FileText(lines: "")
        func scan(_ s: String) throws -> Attached { let f = Attached(order: 0, name: "Scan.pdf", text: blank); f.original = try a.store.keep(Data(s.utf8), as: "pdf"); a.store.context.insert(f); a.store.privates.know(f); return f }
        let one = try scan("%PDF one"), two = try scan("%PDF two")
        a.store.privates.say([try #require(a.store.privates.key(one))], true)
        #expect(a.store.privates.asks(one) && !a.store.privates.asks(two))
    }

    // MARK: The lock

    @Test func oneUnlockOpensHealthAndEveryPrivatePaperUntilFiveMinutesAfterLeaving() async throws {
        final class Phone { var now = Date(timeIntervalSince1970: 1_000), asked = 0, says = false }
        let phone = Phone(), a = try self.phone(AppLock(now: { phone.now }, evaluate: { _ in phone.asked += 1; return phone.says }, canEvaluate: { true }))
        func open(_ covered: Bool) async -> Bool {
            var opened = false
            a.unlocked(covered) { opened = true }
            for _ in 0..<50 where !opened { await Task.yield() }
            return opened
        }
        #expect(a.hides(true) && !a.hides(false))
        #expect(await open(false) && phone.asked == 0, "what is not private opens at once")
        #expect(await !open(true) && a.hides(true) && phone.asked == 1, "cancelled, so it stays shut")
        phone.says = true
        #expect(await open(true)); #expect(await open(true) && phone.asked == 2 && !a.hides(true) && !a.lock.isShut)
        a.lock.noteBackground(); phone.now += 301
        #expect(a.lock.isShut && a.hides(true))
    }
    /// A row to unlock is no page under the lock, so nobody leaves one after it.
    @Test func theFiveMinutesAfterAnUnlockFollowTheSharedCases() async throws {
        let all = try #require(try vectors("lock")["opens"]?["cases"]?.items)
        #expect(!all.isEmpty)
        for c in all {
            final class Clock { var now = Date(timeIntervalSince1970: 1_000) }
            let clock = Clock(), lock = AppLock(now: { clock.now }, evaluate: { _ in true }, canEvaluate: { true })
            func after(_ k: String) -> Date? { c[k]?.count.map { Date(timeIntervalSince1970: 1_000 + Double($0) / 1_000) } }
            for _ in 0..<(c["screens"]?.count ?? 0) { lock.screenShowed(UUID()) }
            #expect(await lock.unlock())
            if let at = after("shows") { clock.now = at; lock.screenShowed(UUID()) }
            clock.now = try #require(after("after"))
            #expect(lock.isShut == c["shut"]?.flag, "\(c["name"]?.text ?? "")")
        }
    }
    /// The card that Pay on a medical bill made is in a chat, where nobody knows the bill: it says itself whose paper it has.
    @Test func theCardOfAMedicalBillAsksInItsChat() async throws {
        let a = try phone(), p = a.store.privates
        let page = UIGraphicsPDFRenderer(bounds: CGRect(x: 0, y: 0, width: 595, height: 842)).pdfData { c in
            c.beginPage()
            for (i, l) in ["Zahnarztpraxis Beispiel", "Rechnungsbetrag 84,30 EUR", "Verwendungszweck: RE-2026-0417", "IBAN DE89 3704 0044 0532 0130 00"].enumerated() { l.draw(at: CGPoint(x: 40, y: 60 + 40 * i), withAttributes: [.font: UIFont.systemFont(ofSize: 16)]) }
        }
        func card(_ medical: Bool) async throws -> (ChatModel, Bill) {
            let c = ChatModel(a); c.payFrom(page, kind: PaperFile.pdf, words: "", medical: medical); await c.scan?.value
            return (c, try #require(c.entries.last?.bill))
        }
        let (chat, bill) = try await card(true), (_, other) = try await card(false)
        #expect(a.asks(bill, in: chat.store) && !a.asks(other, in: chat.store), "nothing said")
        #expect(try JSONDecoder().decode(Bill.self, from: JSONEncoder().encode(bill)).medical == true)
        #expect(chat.cardSources().map(\.medical) == [true], "and what a chat makes of it")
        try make(a, a.store.media.appending(path: try #require(bill.original)), false)
        #expect(!a.asks(bill, in: chat.store), "taken back on its page"); #expect(!p.asks(chat.store.media.appending(path: try #require(bill.original)), medical: true))
        var n = LetterNote(letter: Letter(sender: "", items: [])); n.medical = true
        #expect(LetterNote(n.text)?.medical == true)
    }
    /// The pieces of a card from before nobody tied to the bill. They are pictures of it, so they go with it.
    @Test func theCutOutsOfAnOldBillCardGoWithTheBill() throws {
        let a = try phone(); var b = Bill(payee: .init("Amt Beispielstadt", .compare)), u = try file(a, "%PDF bill")
        b.original = u.lastPathComponent; u = try file(a, "a piece of it", "jpg"); b.payee.cut = u.lastPathComponent
        #expect(!a.asks(b, in: a.store))
        try make(a, a.store.media.appending(path: b.original!)); #expect(!a.store.privates.asks(u) && a.asks(b, in: a.store))
    }
    /// A document shows the pictures of its chat, and takes them along when it leaves the app.
    @Test func aDocumentWithAPrivatePictureAsksBeforeItIsShared() throws {
        let a = try phone(), p = a.store.privates, one = try file(a, "the contract", "jpg"), two = try file(a, "the house", "jpg")
        let text = "# Offer\n\n![the contract](picture:\(one.lastPathComponent))\n\n![the house](picture:\(two.lastPathComponent))"
        let d = Document(name: "Offer", about: "", kind: .markdown); a.store.context.insert(d); d.add(text, whole: true)
        #expect(!p.shows(text, in: a.store.media) && !a.asksToShare(.document(d))); try make(a, two)
        #expect(p.shows(text, in: a.store.media) && a.asksToShare(.document(d)), "one of two"); #expect(!a.asks(.document(d)), "reading it covers the picture alone")
        #expect(p.shows("<img src=\"picture:\(two.lastPathComponent)\">", in: a.store.media) && !p.shows("![the contract](picture:\(one.lastPathComponent))", in: a.store.media))
        try make(a, two, false); #expect(!a.asksToShare(.document(d)))
    }
    /// Only the screen asks: a chat answers from the words of a private paper and of Your health while the lock is shut.
    @Test func aChatAnswersFromAPrivatePaperAndYourHealthWhileLocked() async throws {
        let a = try phone(AppLock(evaluate: { _ in false }, canEvaluate: { true })), words = "The trial period ends on 30 June 2027"
        let job = folder(a, "New job"), health = a.folders.work.startHealth()
        func ask(_ f: Folder) async throws -> String {
            let d = Data("%PDF \(f.name)".utf8), file = try FolderFiles.put(a.store, d, PaperFile.pdf, complete: false)
            var m = FolderPapers.added(.shared, "Work contract", file, now: .now, text: words); m.id = f.numbered(); m.place = .inside; m.read = true; m.readAt = .now
            f.mails.append(m); a.store.privates.say([PrivatePapers.key(d)], true); try a.store.context.save()
            #expect(a.store.privates.asks(m))
            let call = try #require(Arguments(#"{"action":"read","name":"\#(f.name)","search":"trial"}"#))
            return try await FolderTool.run(call, .init(lines: [], keeps: true, room: 8_000, call: "c1", shown: { [] }, show: { _ in }, toolChanges: { a.lock.toolChanges($0, about: $1) }), a.folders)
        }
        #expect(a.lock.isShut)
        #expect(try await ask(job).contains(words))
        #expect(try await ask(health).contains(words))
    }

    // MARK: The backup

    @Test func aBackupBringsTheWordToANewPhoneAndAnOlderOneLeavesIt() async throws {
        let a = try phone(), b = try phone(), chat = Chat(title: "New job", system: ""), name = try a.store.keep(Data("a private photo".utf8), as: "jpg"), e = Entry(order: 0, role: .user, text: "", file: name)
        a.store.context.insert(chat); a.store.context.insert(e); e.chat = chat
        try make(a, a.store.media.appending(path: name)); try a.store.context.save()
        let dir = URL.temporaryDirectory.appending(path: "private-\(UUID().uuidString)"), file = dir.appending(path: "p.cbk")
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        _ = try await BackupMake.write(a, pass: "a good passphrase", pictures: true, to: file)
        _ = try await BackupRestore.run(b, file, pass: "a good passphrase")
        let there = try #require(try b.store.context.fetch(FetchDescriptor<Entry>()).first?.file)
        #expect(b.store.privates.asks(b.store.media.appending(path: there)), "private at once on the new phone")
        // One of an earlier version has no such rows, and takes none away.
        let saved = try await BackupFile.open(file, pass: "a good passphrase", to: dir.appending(path: "look")), header = try #require(try await BackupFile.look(file).header)
        var doc = try JSONDecoder().decode(BackupDoc.self, from: saved.doc); doc.privatePapers = nil
        try await BackupFile.write(JSONEncoder().encode(doc), header, [], pass: "a good passphrase", to: file)
        _ = try await BackupRestore.run(b, file, pass: "a good passphrase")
        #expect(b.store.privates.word(Data("a private photo".utf8)) == true)
    }
    private func paper(_ a: AppModel, _ f: Folder, _ text: String) throws -> URL {
        let file = try FolderFiles.put(a.store, Data(text.utf8), PaperFile.pdf, complete: false)
        var m = FolderPapers.added(.shared, "Work contract", file, now: .now, text: text); m.id = f.numbered(); m.place = .inside; m.read = true; m.readAt = .now
        f.mails.append(m); try a.store.context.save()
        return FolderFiles.url(a.store, file)
    }
    /// Without a passphrase the folders are not in the file and stay on the phone, and with one they are replaced.
    @Test(arguments: ["", "a good passphrase"]) func aRestoreOpensNoPaper(_ pass: String) async throws {
        let a = try phone(), p = a.store.privates, f = folder(a, "New job"), file = URL.temporaryDirectory.appending(path: "private-\(UUID().uuidString)/p.cbk")
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        // What the backup says of each, and what the person said since.
        let since = try paper(a, f, "made private since"), taken = try paper(a, f, "taken back since"), open = try paper(a, f, "open both times"), none = try paper(a, f, "nothing said on the phone"), new = try paper(a, f, "not said in the backup")
        try make(a, since, false); try make(a, taken); try make(a, open, false); let back = try make(a, none, false)
        _ = try await BackupMake.write(a, pass: pass, pictures: true, to: file)
        try make(a, since); try make(a, taken, false); back(); try make(a, new)
        _ = try await BackupRestore.run(a, file, pass: pass)
        #expect(a.store.everyFolder.first { $0.name == "New job" }?.mails.count == 5)
        func word(_ s: String) -> Bool? { p.word(Data(s.utf8)) }
        #expect(word("made private since") == true && word("taken back since") == true && word("not said in the backup") == true)
        #expect(word("open both times") == false)
        #expect(word("nothing said on the phone") == nil, "a medical bill may ask for this one")
        #expect(PrivatePapers(a.store).all == p.all && p.all.count == 5, "in the store too")
    }
    /// A picture that cannot be put in its place, as on a full phone, ends the restore in the middle.
    @Test func aRestoreThatFailsLeavesTheMarks() async throws {
        let a = try phone(), b = try phone(), chat = Chat(title: "New job", system: ""), e = Entry(order: 0, role: .user, text: "", file: try a.store.keep(Data("a photo".utf8), as: "jpg")), file = URL.temporaryDirectory.appending(path: "private-\(UUID().uuidString)/p.cbk")
        a.store.context.insert(chat); a.store.context.insert(e); e.chat = chat; try a.store.context.save()
        a.store.privates.say([PrivatePapers.key("another paper")], true)
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        _ = try await BackupMake.write(a, pass: "", pictures: true, to: file)
        let kept = try paper(b, folder(b, "New job"), "a private paper"); try make(b, kept); let was = b.store.privates.all
        try FileManager.default.setAttributes([.posixPermissions: 0o500], ofItemAtPath: b.store.media.path)
        defer { try? FileManager.default.setAttributes([.posixPermissions: 0o700], ofItemAtPath: b.store.media.path) }
        await #expect(throws: (any Error).self) { try await BackupRestore.run(b, file, pass: "") }
        #expect(b.store.privates.word(kept) == true && b.store.privates.all == was)
    }
    /// As the Android app writes it, with the words that nobody said left as null.
    @Test func theRowsOfAnAndroidPhoneAreRead() throws {
        let photo = PrivatePapers.key(Data("photo".utf8)), small = PrivatePapers.key(Data("small".utf8))
        let json = #"[{"hash":"\#(photo.hash)","size":5,"first":"\#(photo.hash)","word":true,"at":7},{"hash":"\#(small.hash)","size":5,"first":"\#(photo.hash)","word":null,"at":8}]"#
        let a = try phone(), rows = try JSONDecoder().decode([PrivateRow].self, from: Data(json.utf8))
        a.store.privates.replace(rows)
        #expect(a.store.privates.word(Data("small".utf8)) == true && a.store.privates.all == rows)
    }

    // MARK: Reading the papers beside the screen

    /// After a start nothing is known of the papers until they were read. One that nobody said anything about asks meanwhile, if anything is private.
    @Test func aPaperAsksUntilThePapersWereRead() async throws {
        let store = try tempStore(), c = store.context, f = Folder(name: "New job", at: .now), k = PrivatePapers.key("another paper")
        let a = Attached(order: 0, name: "Contract.pdf", text: FileText(lines: "Probezeit")); c.insert(a); f.state = .kept; c.insert(f)
        var m = FolderPapers.added(.shared, "Letter", nil, now: .now, text: "The rent"); m.id = 1; m.place = .inside; f.mails = [m]
        c.insert(PrivatePaper(PrivateRow(hash: k.hash, size: k.size, first: k.hash, word: true, at: 1))); try c.save()
        let p = PrivatePapers(store); #expect(p.asks(a) && p.asks(m) && p.covered(f) == [1: "Letter"])
        try await p.settled(); #expect(!p.asks(a) && !p.asks(m) && p.covered(f).isEmpty)
        // A temporary chat keeps its files in a store of its own, which is never read here.
        let other = try tempStore(), t = Attached(order: 0, name: "Notes.txt", text: FileText(lines: "Notes")), same = Attached(order: 0, name: "Same.txt", text: FileText(lines: "Probezeit")); other.context.insert(t); other.context.insert(same)
        #expect(!p.asks(t)); p.say([PrivatePapers.key(a.words)], true); #expect(p.asks(a) && p.asks(same) && !p.asks(t))
        p.replace([]); let none = PrivatePapers(store); #expect(!none.asks(a) && !none.asks(m), "nothing is private, so nothing asks")
        try await none.settled()
    }
    /// A file that is attached while the papers are read is known when that is done, also when the look did not see it.
    @Test func aFileThatCameMeanwhileIsKnown() async throws {
        let store = try tempStore(), c = store.context, old = Attached(order: 0, name: "Old.pdf", text: FileText(lines: "Old")), k = PrivatePapers.key("another paper")
        c.insert(old); c.insert(PrivatePaper(PrivateRow(hash: k.hash, size: k.size, first: k.hash, word: true, at: 1))); try c.save(); c.autosaveEnabled = false
        let p = PrivatePapers(store), new = Attached(order: 0, name: "New.pdf", text: FileText(lines: "New")); c.insert(new); p.know(new)
        #expect(!p.asks(new) && p.asks(old)); await p.looked(); #expect(!p.asks(new) && !p.asks(old))
    }
    private final class Looks { var n = 0, works = true }
    /// Nothing is read at a start or for a backup while nothing has a word. The first word begins it, and the other papers ask until it is done.
    @Test func theFirstWordBeginsTheLook() async throws {
        let store = try tempStore(), c = store.context, a = Attached(order: 0, name: "Lease.pdf", text: FileText(lines: "Lease")), looks = Looks()
        c.insert(a); try c.save()
        let again = PrivatePapers(store); again.read = { await MainActor.run { looks.n += 1 }; return await PaperParts.look(in: $0, media: $1, folders: $2, marks: $3) }
        store.sweepFolders(); again.settle(); try await again.settled(); await again.looked(); await store.privates.looked()
        #expect(looks.n == 0 && !again.asks(a)); #expect(try c.fetchCount(FetchDescriptor<PaperIndex>()) == 0)
        again.say([PrivatePapers.key("another paper")], true); #expect(again.asks(a)); await again.looked(); #expect(looks.n == 1 && !again.asks(a))
    }
    /// When the store cannot be read, the papers go on asking, no backup is written, and the next use tries again.
    @Test func aLookThatFailsIsTriedAgain() async throws {
        let a = try phone(), looks = Looks(), p = a.store.privates, out = URL.temporaryDirectory.appending(path: "\(UUID().uuidString).caboose"); defer { try? FileManager.default.removeItem(at: out) }
        looks.works = false
        p.read = { let works = await MainActor.run { looks.n += 1; return looks.works }; return works ? await PaperParts.look(in: $0, media: $1, folders: $2, marks: $3) : nil }
        let f = Attached(order: 0, name: "Lease.pdf", text: FileText(lines: "Lease")); a.store.context.insert(f); try a.store.context.save(); p.reread()
        p.say([PrivatePapers.key("another paper")], true); await p.looked(); #expect(looks.n == 1 && p.asks(f), "it is not known"); await p.looked()
        await #expect(throws: ToolFault.self) { _ = try await BackupMake.write(a, pass: "", pictures: false, to: out) }
        #expect(!FileManager.default.fileExists(atPath: out.path))
        looks.works = true; #expect(p.asks(f)); await p.looked(); #expect(!p.asks(f), "the next use did not try again")
        _ = try await BackupMake.write(a, pass: "", pictures: false, to: out); #expect(FileManager.default.fileExists(atPath: out.path))
    }
    /// A folder changes while a backup looks, and the page and the look both take away what was known of it. What else the page saves is kept.
    @Test func aFolderThatChangesDuringALookIsSaved() async throws {
        let store = try tempStore(), c = store.context, f = Folder(name: "New job", at: .now), p = store.privates; c.autosaveEnabled = false
        var m = FolderPapers.added(.shared, "Letter", nil, now: .now, text: "The rent"); m.id = 1; m.place = .inside; f.state = .kept; f.mails = [m]; c.insert(f); try c.save()
        p.say([PrivatePapers.key("another paper")], true); try await p.settled(); try c.save()
        #expect(try ModelContext(store.container).fetch(FetchDescriptor<PaperIndex>()).map(\.turn) == [f.turns])
        let text = "The new rent"
        let change: @MainActor @Sendable () -> Void = { var m = f.mails[0]; m.text = text; f.mails = [m]; try? c.save(); p.settle(); f.name = "Old job"; #expect(c.hasChanges, "the page took nothing away yet") }
        p.read = { box, media, folders, marks in
            await change()
            return await PaperParts.look(in: box, media: media, folders: folders, marks: marks)
        }
        try await p.settled(); try c.save()
        let new = ModelContext(store.container), rows = try new.fetch(FetchDescriptor<PaperIndex>())
        #expect(rows.count == 1 && rows.first?.turn == f.turns && rows.first.flatMap { try? JSONDecoder().decode(PaperParts.self, from: $0.data) }?.papers.first?.words == [PrivatePapers.key(text)])
        #expect(try new.fetch(FetchDescriptor<Folder>()).map(\.name) == ["Old job"]); c.insert(Chat(title: "Later", system: "")); try c.save()
    }
    /// A look reads only what is new or changed: a row made by hand stays as it is until its folder changes.
    @Test func aLookReadsOnlyWhatChanged() async throws {
        let store = try tempStore(), c = store.context, f = Folder(name: "New job", at: .now), a = Attached(order: 0, name: "Contract.pdf", text: FileText(lines: "Probezeit"))
        var m = FolderPapers.added(.shared, "Letter", nil, now: .now, text: "The rent"); m.id = 1; m.place = .inside; f.state = .kept; f.mails = [m]; c.insert(f); c.insert(a); try c.save()
        func look() async -> [UUID: PaperParts] { await PaperParts.look(in: store.container, media: store.media, folders: FolderFiles.folder(store), marks: [])?.all ?? [:] }
        #expect(await look()[f.id]?.papers.first?.words == [PrivatePapers.key("The rent")]); #expect(await look()[a.id]?.papers.first?.words == [PrivatePapers.key(a.words)])
        var mark = PaperParts([], turn: f.turns, in: store.media); mark.papers = [.init(words: [PrivatePapers.key("by hand")])]
        for r in try c.fetch(FetchDescriptor<PaperIndex>()) { r.data = try JSONEncoder().encode(r.owner == f.id ? mark : PaperParts([], turn: PaperParts.chat, in: store.media)) }
        try c.save()
        #expect(await look()[f.id]?.papers.first?.words == [PrivatePapers.key("by hand")]); #expect(await look()[a.id]?.papers.isEmpty == true)
        m.text = "The new rent"; f.mails = [m]; try c.save(); #expect(await look()[f.id]?.papers.first?.words == [PrivatePapers.key("The new rent")])
        c.delete(a); try c.save(); #expect(await look()[a.id] == nil); #expect(try ModelContext(store.container).fetchCount(FetchDescriptor<PaperIndex>()) == 1)
    }

    // MARK: The mark belongs to the paper, whatever part of it is there

    /// A paper with its file, that came with the mail `mail` or that the person put in.
    private func paper(_ a: AppModel, _ f: Folder, _ name: String, _ bytes: Data, _ text: String, mail: Int? = nil, read: Bool = true) throws {
        var m = FolderPapers.added(.shared, name, nil, now: .now, text: text); m.id = f.numbered(); m.place = .inside; m.read = true; m.readAt = .now; m.filed = read ? .now : nil
        if let mail { m.paper = .mail; m.part = mail }
        f.mails.append(m); try bring(a, name, bytes)
    }
    private func paper(_ a: AppModel, _ f: Folder, _ name: String, _ bytes: String, _ text: String, mail: Int? = nil) throws { try paper(a, f, name, Data(bytes.utf8), text, mail: mail) }
    private func mail(_ f: Folder) -> Int {
        var m = FolderMail(); m.id = f.numbered(); m.messageId = "<7@haus.example>"; m.uid = 7; m.sender = "post@haus.example"; m.subject = "Your letter"; m.text = "See the letter."; m.at = .now; m.place = .inside; m.read = true; m.readAt = .now; m.filed = .now
        f.mails.append(m)
        return m.id
    }
    private func change(_ a: AppModel, _ name: String, _ to: (inout FolderMail) -> Void) throws {
        let f = try #require(a.store.everyFolder.first { $0.mails.contains { $0.subject == name } })
        f.mails = f.mails.map { m in var m = m; if m.subject == name { to(&m) }; return m }
        try a.store.context.save()
    }
    /// What a fetch of the mail does for a paper that is known already.
    private func bring(_ a: AppModel, _ name: String, _ bytes: Data) throws { let file = try FolderFiles.put(a.store, bytes, PaperFile.pdf, complete: false); try change(a, name) { $0.file = file } }
    private func lose(_ a: AppModel, _ name: String) throws { FolderFiles.tidy(a.store); try change(a, name) { $0.file = nil }; FolderFiles.tidy(a.store) }
    private func row(_ a: AppModel, _ name: String) throws -> FolderMail { try #require(a.store.everyFolder.flatMap(\.mails).first { $0.subject == name }) }
    private func said(_ a: AppModel, _ name: String) throws -> Bool? { a.store.privates.word(try row(a, name)) }
    /// As the menu of the paper does it.
    @discardableResult private func say(_ a: AppModel, _ name: String, _ on: Bool) throws -> () -> Void { a.store.privates.say([try #require(a.store.privates.key(try row(a, name)))], on) }

    /// A chat with a PDF of which one page is still a picture, so the PDF, its words and the words in the message are all kept.
    private func chat(_ a: AppModel) throws -> Attached {
        let chat = Chat(title: "New job", system: ""), e = Entry(order: 0, role: .user, text: "What is the notice period?"), text = FileText(pages: ["Probezeit sechs Monate", ""]), file = Attached(order: 0, name: "Contract.pdf", text: text)
        a.store.context.insert(chat); a.store.context.insert(e); e.chat = chat; a.store.context.insert(file); file.entry = e
        file.original = try a.store.keep(Data("%PDF contract".utf8), as: "pdf"); file.sent = FileMessage.head(file.name, file.status) + FileMessage.wrap(file.name, text.unit, text.total, "[page 1]\nProbezeit sechs Monate"); a.store.privates.know(file); try a.store.context.save()
        return file
    }

    /// The way of a phone: with and without a passphrase, with and without pictures and files, on this phone and on a new one.
    @Test(arguments: ["", "a good passphrase"], [true, false]) func aPaperKeepsItsWordInARestoreThatDoesNotBringItsFile(_ pass: String, _ files: Bool) async throws {
        for new in [false, true] {
            let a = try phone(), b = new ? try phone() : a, f = folder(a, "New job"), m = mail(f), way = "new phone \(new)"
            try paper(a, f, "Letter.pdf", "%PDF letter", "The rent goes up in May", mail: m); try paper(a, f, "Contract", "%PDF contract, signed", "The trial period ends in June")
            try paper(a, f, "Plan.pdf", "%PDF plan", "The plan of the house", mail: m); try paper(a, f, "Trams.pdf", "%PDF trams", "The timetable", mail: m)
            try say(a, "Letter.pdf", true); try say(a, "Contract", true); try say(a, "Plan.pdf", true); try say(a, "Plan.pdf", false)
            let file = try chat(a), body = BackupWords.body(file.sent), out = URL.temporaryDirectory.appending(path: "private-\(UUID().uuidString)/p.cbk")
            #expect(body.contains("Probezeit")); a.store.privates.say([try #require(a.store.privates.key(file))], true)
            try FileManager.default.createDirectory(at: out.deletingLastPathComponent(), withIntermediateDirectories: true)
            _ = try await BackupMake.write(a, pass: pass, pictures: files, to: out)
            _ = try await BackupRestore.run(b, out, pass: pass)
            #expect(b.store.files("Probezeit").isEmpty, "\(way): a search finds no private file by its words")
            #expect(b.store.privates.word(Data(body.utf8)) == true, "\(way): what an Android phone knows the file by in the message")
            for x in try b.store.context.fetch(FetchDescriptor<Attached>()) where !x.gone { #expect(b.store.privates.asks(x), "\(way): the file of a chat") }
            if pass.isEmpty && new { #expect(b.store.everyFolder.isEmpty); continue }
            if !pass.isEmpty { #expect(try row(b, "Letter.pdf").file == nil, "\(way): the file of a mail is in no backup") }
            #expect(try !row(b, "Letter.pdf").text.isEmpty)
            #expect(try said(b, "Letter.pdf") == true, "\(way): a paper of a mail"); #expect(try said(b, "Contract") == true, "\(way): a paper that was put in")
            #expect(try said(b, "Plan.pdf") == false, "\(way): taken back"); #expect(try said(b, "Trams.pdf") == nil, "\(way): nothing said")
            // The mail is fetched again, and brings the same file.
            if !pass.isEmpty { try bring(b, "Letter.pdf", Data("%PDF letter".utf8)) }
            #expect(try said(b, "Letter.pdf") == true, "\(way): with its file again")
            let undo = try say(b, "Letter.pdf", false); #expect(try said(b, "Letter.pdf") == false, "\(way): taken back with its file")
            try lose(b, "Letter.pdf"); #expect(try said(b, "Letter.pdf") == false, "\(way): and without it")
            undo(); #expect(try said(b, "Letter.pdf") == true, "\(way): Undo"); #expect(try said(b, "Contract") == true, "\(way): the others stay")
        }
    }
    /// A word on what is left after a restore counts for the file that is fetched later, also when that has other bytes.
    @Test func aWordSaidWithoutTheFileHoldsWhenTheFileComes() throws {
        let a = try phone(), f = folder(a, "New job"), m = mail(f)
        for on in [true, false] { for bytes in ["%PDF letter \(on)", "%PDF letter \(on), sent once more"] {
            let n = "\(bytes).pdf"
            try paper(a, f, n, "%PDF letter \(on)", "The rent goes up in May, \(on)", mail: m); try lose(a, n); try say(a, n, on)
            try bring(a, n, Data(bytes.utf8)); if on { #expect(try said(a, n) == true, "at once") }
            FolderFiles.tidy(a.store); #expect(try said(a, n) == on)
            try say(a, n, !on); try lose(a, n); #expect(try said(a, n) == !on, "all parts of it"); try say(a, n, on); f.mails.removeAll { $0.subject == n }
        } }
    }
    /// The words come after the word, and are read again later.
    @Test func wordsThatComeLaterAreOfThePaper() async throws {
        let a = try phone(), p = a.store.privates, f = folder(a, "New job"), m = mail(f), work = a.folders.work
        func pdf(_ s: String) -> Data { UIGraphicsPDFRenderer(bounds: CGRect(x: 0, y: 0, width: 400, height: 300)).pdfData { $0.beginPage(); (s as NSString).draw(at: CGPoint(x: 30, y: 30), withAttributes: [.font: UIFont.systemFont(ofSize: 14)]) } }
        try paper(a, f, "Scan.pdf", pdf("The rent goes up in May"), "", mail: m, read: false); try say(a, "Scan.pdf", true)
        _ = await work.readOnePaper(f.id, paperId: try row(a, "Scan.pdf").id); #expect(try row(a, "Scan.pdf").text.contains("rent goes up"))
        try change(a, "Scan.pdf") { $0.file = nil }; #expect(try said(a, "Scan.pdf") == true)
        // Read twice before anybody said anything.
        try paper(a, f, "Plan.pdf", pdf("The plan of the house"), "The p1an of the house", mail: m)
        #expect(await work.again(f.id, try row(a, "Plan.pdf").id) == nil); #expect(try row(a, "Plan.pdf").text.contains("The plan")); #expect(try said(a, "Plan.pdf") == nil)
        try say(a, "Plan.pdf", true); #expect(p.word(Data("The p1an of the house".utf8)) == true, "the words of before, as a backup may have them")
        try say(a, "Plan.pdf", false); #expect(p.word(Data("The p1an of the house".utf8)) == false)
        try change(a, "Plan.pdf") { $0.file = nil }; #expect(try said(a, "Plan.pdf") == false)
    }
    /// What was said before the parts of a paper were tied: the row of the file alone. It is tied when the app starts, by a backup and by a restore.
    @Test func aMarkFromBeforeIsTiedOnce() async throws {
        let k = PrivatePapers.key("%PDF letter"), old = [PrivateRow(hash: k.hash, size: k.size, first: k.hash, word: true, at: 1)], out = URL.temporaryDirectory.appending(path: "private-\(UUID().uuidString)/p.cbk")
        try FileManager.default.createDirectory(at: out.deletingLastPathComponent(), withIntermediateDirectories: true)
        func with(_ rows: [PrivateRow]) throws -> AppModel { let a = try phone(), f = folder(a, "New job"); try paper(a, f, "Letter.pdf", "%PDF letter", "The rent goes up in May", mail: mail(f)); a.store.privates.replace(rows); return a }
        let a = try with(old); FolderFiles.tidy(a.store); try change(a, "Letter.pdf") { $0.file = nil }; #expect(try said(a, "Letter.pdf") == true, "tidy")
        let b = try with(old), c = try phone(); _ = try await BackupMake.write(b, pass: "a good passphrase", pictures: true, to: out)
        _ = try await BackupRestore.run(c, out, pass: "a good passphrase"); #expect(try said(c, "Letter.pdf") == true, "a backup")
        let d = try with([]); _ = try await BackupMake.write(d, pass: "a good passphrase", pictures: true, to: out); d.store.privates.replace(old)
        _ = try await BackupRestore.run(d, out, pass: "a good passphrase"); #expect(try said(d, "Letter.pdf") == true, "a restore")
    }
    /// The same for the file of a chat, whose words stand in the message too.
    @Test func aMarkFromBeforeOnTheFileOfAChatIsTiedOnce() throws {
        let a = try phone(), p = a.store.privates, file = try chat(a), k = PrivatePapers.key("%PDF contract")
        p.replace([PrivateRow(hash: k.hash, size: k.size, first: k.hash, word: true, at: 1)]); p.settle()
        #expect(p.word(Data(BackupWords.body(file.sent).utf8)) == true)
        try FileManager.default.removeItem(at: a.store.media.appending(path: file.original)); #expect(p.asks(file) && a.store.files("Probezeit").isEmpty)
    }
    /// The backup's not private for the words of a paper that is here with its file, and may be of a medical bill.
    @Test func notPrivateFromABackupDoesNotCountForTheWordsOfAPaperHere() throws {
        let a = try phone(), f = folder(a, "Your bills"), w = PrivatePapers.key("Zahnarztpraxis, 84.30 EUR")
        try paper(a, f, "Invoice.pdf", "%PDF invoice", "Zahnarztpraxis, 84.30 EUR", mail: mail(f))
        try a.store.privates.merge([PrivateRow(hash: w.hash, size: w.size, first: w.hash, word: false, at: 1)]); try lose(a, "Invoice.pdf"); #expect(try said(a, "Invoice.pdf") == nil)
    }
    /// What one paper is kept as, and what a word on one part does.
    @Test func thePartsOfAPaperFollowTheSharedCases() throws {
        let all = try #require(try vectors("lock")["private"]?["parts"]?["cases"]?.items)
        #expect(!all.isEmpty)
        for c in all {
            let name = c["name"]?.text ?? ""
            func key(_ s: String) -> PrivatePapers.Key { .init(hash: s, size: 1) }
            let rows = (c["rows"]?.items ?? []).map { r in let f = r["file"]?.text ?? ""; return PrivateRow(hash: f, size: 1, first: r["of"]?.text ?? f, word: r["word"]?.flag, at: 0) }
            let papers = (c["papers"]?.items ?? []).map { p in PaperLock.Parts(file: p["file"]?.text.map(key), words: (p["words"]?.items ?? []).compactMap(\.text).map(key)) }
            let want = Dictionary(uniqueKeysWithValues: (c["after"]?.fields ?? []).map { ($0.key, $0.value.flag) })
            func words(_ l: [PrivateRow]) -> [String: Bool?] { let by = Dictionary(uniqueKeysWithValues: l.map { ($0.hash, $0) }); return by.mapValues { by[$0.first]?.word } }
            guard let say = c["say"], let file = say["file"]?.text else { #expect(words(PaperLock.tie(rows, papers)) == want, "\(name)"); continue }
            let (after, before) = PaperLock.say(rows, papers, [key(file)], say["word"]?.flag == true), back = Dictionary(uniqueKeysWithValues: before.map { ($0.hash, $0) })
            #expect(words(after) == want, "\(name)")
            #expect(words(after.map { r in var r = r; if let b = back[r.hash] { r.word = b.word }; return r }) == words(PaperLock.tie(rows, papers)), "\(name), Undo")
        }
    }
    /// Two files with the same words, such as two copies of a form: the word on one is none on the other.
    @Test func twoFilesWithTheSameWordsKeepTheirOwnWord() throws {
        let a = try phone(), f = folder(a, "New job"), m = mail(f)
        try paper(a, f, "A.pdf", "%PDF a", "Form 7", mail: m); try paper(a, f, "B.pdf", "%PDF b", "Form 7", mail: m)
        try say(a, "A.pdf", true); try say(a, "B.pdf", false); FolderFiles.tidy(a.store); #expect(try said(a, "A.pdf") == true && said(a, "B.pdf") == false)
        try lose(a, "A.pdf"); #expect(try said(a, "A.pdf") == true && said(a, "B.pdf") == false, "the words alone are those of a private paper")
    }

    // MARK: Cleanup of orphaned rows without a word (#501)

    @Test func unneededFollowsTheSharedCases() throws {
        let all = try #require(try vectors("lock")["private"]?["unneeded"]?["cases"]?.items)
        #expect(!all.isEmpty)
        for c in all {
            let rows = (c["rows"]?.items ?? []).map { r in
                let f = r["file"]?.text ?? ""
                return PrivateRow(hash: f, size: 1, first: r["of"]?.text ?? f, word: r["word"]?.flag, at: r["at"]?.count ?? 10)
            }
            let live = Set((c["live"]?.items ?? []).compactMap(\.text))
            let candidates = c["candidates"]?.items.map { Set($0.compactMap(\.text)) }
            let before = c["before"]?.count
            let want = Set((c["drop"]?.items ?? []).compactMap(\.text))
            #expect(PaperLock.unneeded(rows, live: live, candidates: candidates, before: before) == want, "\(c["name"]?.text ?? "")")
        }
    }

    @Test func deletingAChatRemovesUnmarkedCopiesAndPaperIndexWhileKeepingLiveOrMarkedOnes() throws {
        let a = try phone(), store = a.store, c = store.context, p = store.privates
        let aSrc = photo(.red, CGSize(width: 48, height: 36)), aCopy = photo(.red, CGSize(width: 24, height: 18))
        let aSrcKey = PrivatePapers.key(aSrc), aCopyKey = PrivatePapers.key(aCopy)
        let aCopyName = try store.keep(aCopy, as: "jpg")
        p.copied(aSrcKey, aCopyKey)

        let aDocPdf = Data("%PDF alpha".utf8), aDoc = Attached(order: 0, name: "Alpha.pdf", text: FileText(lines: "Lease summary alpha"))
        let aPdfKey = PrivatePapers.key(aDocPdf), aWordsKey = PrivatePapers.key(aDoc.words)
        p.copied(aPdfKey, aWordsKey)
        c.insert(PaperIndex(aDoc.id, PaperParts([], turn: PaperParts.chat, in: store.media)))

        let sharedFrom = photo(.green, CGSize(width: 48, height: 36)), sharedTo = photo(.green, CGSize(width: 24, height: 18))
        let sharedFromKey = PrivatePapers.key(sharedFrom), sharedToKey = PrivatePapers.key(sharedTo)
        let sharedFromName = try store.keep(sharedFrom, as: "jpg"), sharedToName = try store.keep(sharedTo, as: "jpg")
        p.copied(sharedFromKey, sharedToKey)

        let privFrom = photo(.blue, CGSize(width: 48, height: 36)), privTo = photo(.blue, CGSize(width: 24, height: 18))
        let privFromKey = PrivatePapers.key(privFrom), privToKey = PrivatePapers.key(privTo)
        let privFromName = try store.keep(privFrom, as: "jpg")
        p.copied(privFromKey, privToKey); p.say([privFromKey], true)

        let openData = photo(.yellow, CGSize(width: 48, height: 36)), openKey = PrivatePapers.key(openData)
        let openName = try store.keep(openData, as: "jpg")
        p.say([openKey], false)

        let chatA = Chat(title: "Chat A", system: ""), chatB = Chat(title: "Chat B", system: "")
        let e1 = Entry(order: 0, role: .user, text: "", file: aCopyName)
        let e2 = Entry(order: 1, role: .user, text: "Alpha")
        let e3 = Entry(order: 2, role: .user, text: "", file: sharedFromName)
        let e4 = Entry(order: 3, role: .user, text: "", file: privFromName)
        let e5 = Entry(order: 4, role: .user, text: "", file: openName)
        let b1 = Entry(order: 0, role: .user, text: "", file: sharedToName)
        c.insert(chatA); c.insert(chatB)
        for e in [e1, e2, e3, e4, e5] { c.insert(e); e.chat = chatA }
        c.insert(aDoc); aDoc.entry = e2
        c.insert(b1); b1.chat = chatB
        try c.save()

        store.delete(chatA)
        var left = Set(p.all.map(\.hash))
        #expect(!left.contains(aSrcKey.hash) && !left.contains(aCopyKey.hash))
        #expect(!left.contains(aPdfKey.hash) && !left.contains(aWordsKey.hash))
        #expect(left.contains(sharedFromKey.hash) && left.contains(sharedToKey.hash), "shared tie stays while Chat B lives")
        #expect(left.contains(privFromKey.hash) && left.contains(privToKey.hash), "marked private group stays")
        #expect(left.contains(openKey.hash), "marked not-private row stays")
        #expect(try c.fetchCount(FetchDescriptor<PaperIndex>()) == 0)

        store.delete(chatB)
        left = Set(p.all.map(\.hash))
        #expect(!left.contains(sharedFromKey.hash) && !left.contains(sharedToKey.hash), "shared tie goes once Chat B is gone")
        #expect(left.contains(privFromKey.hash) && left.contains(privToKey.hash) && left.contains(openKey.hash))
    }

    @Test func deletingAnAttachedOrPictureRemovesUnmarkedRowsAndPaperIndex() throws {
        let a = try phone(), store = a.store, c = store.context, p = store.privates
        let chat = Chat(title: "Files", system: ""), ePic = Entry(order: 0, role: .user, text: ""), eDoc = Entry(order: 1, role: .user, text: "")
        let src = photo(.red, CGSize(width: 48, height: 36)), copy = photo(.red, CGSize(width: 24, height: 18))
        let srcKey = PrivatePapers.key(src), copyKey = PrivatePapers.key(copy)
        ePic.file = try store.keep(copy, as: "jpg")
        p.copied(srcKey, copyKey)

        let pdf = Data("%PDF doc".utf8), att = Attached(order: 0, name: "Doc.pdf", text: FileText(lines: "Unmarked text"))
        let pdfKey = PrivatePapers.key(pdf), wordsKey = PrivatePapers.key(att.words)
        p.copied(pdfKey, wordsKey)
        c.insert(chat); c.insert(ePic); ePic.chat = chat; c.insert(eDoc); eDoc.chat = chat; c.insert(att); att.entry = eDoc
        c.insert(PaperIndex(att.id, PaperParts([], turn: PaperParts.chat, in: store.media)))
        try c.save()

        store.delete(att)
        var left = Set(p.all.map(\.hash))
        #expect(!left.contains(pdfKey.hash) && !left.contains(wordsKey.hash))
        #expect(try c.fetchCount(FetchDescriptor<PaperIndex>()) == 0)
        #expect(left.contains(srcKey.hash) && left.contains(copyKey.hash))

        store.deletePicture(ePic)
        left = Set(p.all.map(\.hash))
        #expect(!left.contains(srcKey.hash) && !left.contains(copyKey.hash))
    }

    @Test func deletingAnEntryOrWaitingRemovesAttachedUnmarkedRowsBeforeSave() throws {
        let a = try phone(), store = a.store, c = store.context, p = store.privates
        let chat = Chat(title: "Direct deletes", system: "")
        let e = Entry(order: 0, role: .user, text: "")
        let eKeep = Entry(order: 1, role: .user, text: "")
        let w = Waiting(text: "", part: "", photos: [], search: false)

        let ePdf = Data("%PDF entry".utf8), attE = Attached(order: 0, name: "Entry.pdf", text: FileText(lines: "Entry unmarked text"))
        let ePdfKey = PrivatePapers.key(ePdf), eWordsKey = PrivatePapers.key(attE.words)
        p.copied(ePdfKey, eWordsKey)

        let wPdf = Data("%PDF waiting".utf8), attW = Attached(order: 0, name: "Waiting.pdf", text: FileText(lines: "Waiting unmarked text"))
        let wPdfKey = PrivatePapers.key(wPdf), wWordsKey = PrivatePapers.key(attW.words)
        p.copied(wPdfKey, wWordsKey)

        let kPdf = Data("%PDF keep".utf8), attK = Attached(order: 0, name: "Keep.pdf", text: FileText(lines: "Kept unmarked text"))
        let kPdfKey = PrivatePapers.key(kPdf), kWordsKey = PrivatePapers.key(attK.words)
        p.copied(kPdfKey, kWordsKey)

        c.insert(chat); c.insert(e); e.chat = chat; c.insert(eKeep); eKeep.chat = chat; c.insert(w); w.chat = chat
        c.insert(attE); attE.entry = e; c.insert(attK); attK.entry = eKeep; c.insert(attW); attW.waiting = w
        c.insert(PaperIndex(attE.id, PaperParts([], turn: PaperParts.chat, in: store.media)))
        c.insert(PaperIndex(attW.id, PaperParts([], turn: PaperParts.chat, in: store.media)))
        try c.save()

        store.delete([e])
        var left = Set(p.all.map(\.hash))
        #expect(!left.contains(ePdfKey.hash) && !left.contains(eWordsKey.hash))
        #expect(left.contains(wPdfKey.hash) && left.contains(wWordsKey.hash))
        #expect(left.contains(kPdfKey.hash) && left.contains(kWordsKey.hash))
        #expect(try c.fetchCount(FetchDescriptor<PaperIndex>()) == 1)

        store.delete(w)
        left = Set(p.all.map(\.hash))
        #expect(!left.contains(wPdfKey.hash) && !left.contains(wWordsKey.hash))
        #expect(left.contains(kPdfKey.hash) && left.contains(kWordsKey.hash))
        #expect(try c.fetchCount(FetchDescriptor<PaperIndex>()) == 0)

        try c.save()
        left = Set(p.all.map(\.hash))
        #expect(left == [kPdfKey.hash, kWordsKey.hash])
    }

    @Test func deletingAFolderAndRemovingAPaperPreserveUndoThenPrune() async throws {
        let a = try phone(), store = a.store, c = store.context, p = store.privates, f = folder(a, "Temp folder")
        let pData = photo(.red, CGSize(width: 64, height: 48)), qData = photo(.cyan, CGSize(width: 64, height: 48))
        let pSrcKey = PrivatePapers.key(pData), qSrcKey = PrivatePapers.key(qData)
        try await a.folders.work.addPaper(f.id, .shared, [pData], name: "Contract P")
        try await a.folders.work.addPaper(f.id, .shared, [qData], name: "Receipt Q")
        let pMail = try #require(f.mails.first { $0.subject == "Contract P" })
        let qMail = try #require(f.mails.first { $0.subject == "Receipt Q" })
        let pFile = try #require(pMail.file)
        let qFile = try #require(qMail.file)
        let pKeptKey = try #require(p.key(FolderFiles.url(store, pFile)))
        let qKeptKey = try #require(p.key(FolderFiles.url(store, qFile)))
        c.insert(PaperIndex(f.id, PaperParts(f.mails, turn: f.turns, in: FolderFiles.folder(store))))
        try c.save()

        // Undo window on a removed paper keeps rows until leftPapers runs.
        a.folders.work.decide(f, qMail.id, belongs: false)
        FolderFiles.tidy(store)
        var left = Set(p.all.map(\.hash))
        #expect(left.contains(qSrcKey.hash) && left.contains(qKeptKey.hash))
        a.folders.work.leftPapers(f)
        left = Set(p.all.map(\.hash))
        #expect(!left.contains(qSrcKey.hash) && !left.contains(qKeptKey.hash))
        #expect(left.contains(pSrcKey.hash) && left.contains(pKeptKey.hash))

        // Undo window on a removed folder keeps rows and PaperIndex until left runs.
        a.folders.remove(f)
        FolderFiles.tidy(store)
        left = Set(p.all.map(\.hash))
        #expect(left.contains(pSrcKey.hash) && left.contains(pKeptKey.hash))
        #expect(try c.fetchCount(FetchDescriptor<PaperIndex>()) == 1)

        a.folders.left(f.id)
        left = Set(p.all.map(\.hash))
        #expect(!left.contains(pSrcKey.hash) && !left.contains(pKeptKey.hash))
        #expect(try c.fetchCount(FetchDescriptor<PaperIndex>()) == 0)
    }

    @Test func clearingHistoryAndSweepingFoldersRespectGracePeriodAndKeepMarks() throws {
        let a = try phone(), store = a.store, c = store.context, p = store.privates
        let now = Date.now.milliseconds, dayMs = 86_400_000
        let freshA = PrivatePapers.key("fresh-a"), freshB = PrivatePapers.key("fresh-b")
        let oldA = PrivatePapers.key("old-a"), oldB = PrivatePapers.key("old-b")
        let privKey = PrivatePapers.key("marked-true"), openKey = PrivatePapers.key("marked-false")
        p.replace([
            PrivateRow(hash: freshA.hash, size: freshA.size, first: freshA.hash, word: nil, at: now),
            PrivateRow(hash: freshB.hash, size: freshB.size, first: freshA.hash, word: nil, at: now),
            PrivateRow(hash: oldA.hash, size: oldA.size, first: oldA.hash, word: nil, at: now - 2 * dayMs),
            PrivateRow(hash: oldB.hash, size: oldB.size, first: oldA.hash, word: nil, at: now - 2 * dayMs),
            PrivateRow(hash: privKey.hash, size: privKey.size, first: privKey.hash, word: true, at: now - 2 * dayMs),
            PrivateRow(hash: openKey.hash, size: openKey.size, first: openKey.hash, word: false, at: now - 2 * dayMs),
        ])
        let chat = Chat(title: "History", system: ""), m = Memory(text: "Invented preference", learned: false)
        let f = folder(a, "History folder"); f.state = .removed
        c.insert(chat); c.insert(m); try c.save()

        store.delete(chat); c.delete(m); try c.save()
        store.sweepFolders()
        var left = Set(p.all.map(\.hash))
        #expect(!left.contains(oldA.hash) && !left.contains(oldB.hash), "old unmarked rows are swept")
        #expect(left.contains(freshA.hash) && left.contains(freshB.hash), "fresh unmarked rows wait for grace period")
        #expect(left.contains(privKey.hash) && left.contains(openKey.hash), "explicit marks stay")

        p.prune()
        left = Set(p.all.map(\.hash))
        #expect(left == [privKey.hash, openKey.hash], "only explicit marks remain after full prune")
    }
}
