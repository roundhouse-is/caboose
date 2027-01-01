#if DEBUG
import SwiftData
import SwiftUI

/// Your bills as its design shows it, with invented companies and sums, for the pictures of its page: `CABOOSE_SEED_BILL` with `page`,
/// `page-started`, `page-halfway`, `page-done`, `page-nothing`, `page-no-mail`, `page-asked`, `page-same`, `page-account`, `page-closed`, `page-sum`, `page-day`, `page-card`, `page-medical`, `page-paid`, `page-paid-card`, `page-waits`, `page-back`, `page-part`, `page-part-card`, `page-part-back`, `page-part-dollars`, `page-sent`, `page-answers`, `page-names`, `page-checks` or `page-insurer`. The same as `BillsPageSeed` of the Android app.
extension Debug {
    private static var pageSeed: String? { billSeed.flatMap { $0 == "page" || $0.hasPrefix("page-") ? $0 : nil } }
    static var seedsBillsPage: Bool { pageSeed != nil }

    @MainActor private static var seededBoxes: [Mailbox] = []

    /// What reading a mail that the person called a bill leaves: a bill without a day.
    @MainActor static func billRead(_ app: AppModel, _ f: Folder, _ m: FolderMail) {
        guard seedsBillsPage, m.name == "Willow Vet" else { return }
        add(f, FolderBill.Info(payee: "Willow Vet", amount: "58.00", currency: "EUR", section: "one_off", how: "model", paper: BillPaper.pay), mail: m.id, day: Day("2026-12-16")!)
        app.folders.word(f) { _ in }
        try? app.store.context.save()
    }

    private static func at(_ d: Day, _ minutes: Int = 540) -> Date { Moment(d, minutes).date(.current) }
    @discardableResult private static func add(_ f: Folder, _ i: FolderBill.Info, mail: Int, day: Day) -> FolderEntry {
        var e = FolderEntry(id: f.numbered(), kind: .step, label: FolderBill.pay, words: FolderBill.words(i), quote: "", mail: mail, at: at(day))
        e.yours = true; e.due = i.due; e.plan = FolderBill.write(i)
        f.entries.append(e)
        return e
    }

    /// A bill and a paper that may be about it, one mode for each way in which the two differ.
    private static let same: Set = ["page-same", "page-account", "page-closed", "page-sum", "page-day", "page-card", "page-medical", "page-part", "page-part-card", "page-part-back", "page-part-dollars"]
    /// A bill with two more papers of its number, of which one names another account.
    private static let three: Set = ["page-paid", "page-paid-card", "page-waits", "page-back"]
    @MainActor static func seedBillsPage(_ app: AppModel, router: Router) {
        guard let mode = pageSeed else { return }
        app.settings.servers = [ModelServer(url: "http://127.0.0.1:1", name: "Roundhouse")]; app.settings.out = false; app.greeting = false
        if let look = env["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) { app.settings.look = l }
        for b in app.mail.all { app.mail.remove(b) }
        for (address, name) in [("lena@harbour.example", "Harbour Mail"), ("lena.h@oakpost.example", "Oakpost")] {
            var b = Mailbox(address, Provider(name: name, imap: "imap.example.com", smtp: "smtp.example.com"), user: address)
            b.read = true; b.send = true
            _ = try? app.mail.keep(b, "invented")
        }
        seededBoxes = app.mail.all
        let ctx = app.store.context, today = Day(.now, .current)
        for old in app.store.everyFolder where old.isBills { ctx.delete(old) }
        FolderReadStatus.shared.clear()
        let boxes = seededBoxes.map(\.id), harbour = boxes.first ?? 0, oakpost = boxes.last ?? 0
        let f = app.folders.work.startBills(boxes: mode == "page-no-mail" ? [] : Set(boxes))
        router.path = [.folder(f.id)]
        guard mode != "page-no-mail" else { try? ctx.save(); return }
        f.checked = at(today, 14 * 60 + 6)
        var told = f.told; told.billsAgain = true; told.kinds = FolderWork.kinds; told.billsDone = mode != "page-done"; f.told = told
        // The heads of 3,180 mails in two mailboxes, and how many of them are judged.
        let judged = mode == "page-started" ? 80 : mode == "page-halfway" ? 1_240 : 3_180
        for i in 0..<3_180 {
            let h = MailHead(f.id, i % 318 < 241 ? harbour : oakpost, 10_000 + i, sender: "hello@club\(i % 60).example", name: "Club \(i % 60)", subject: "News of the week", at: at(today).addingTimeInterval(-Double(i) * 365 * 86_400 / 3_180))
            if i < judged { h.close() }
            ctx.insert(h)
        }
        for b in [harbour, oakpost] { let s = MailBoxSpan(f.id, b); s.uidValidity = 1; s.doneAt = judged == 3_180 ? .now : nil; s.open = judged < 3_180; ctx.insert(s) }
        if mode == "page" || mode == "page-design" || mode == "page-done" || mode == "page-halfway" || mode == "page-asked" || mode == "page-sent" || mode == "page-answers" || mode == "page-names" || mode == "page-checks" || mode == "page-insurer" || same.contains(mode) || three.contains(mode) { bills(app, f, mode, harbour, oakpost, today) }
        // The card of the first bill in a chat, as Pay on its page leaves it, or that of the last one beside a paid bill.
        let owing = f.entries.filter { FolderBill.of($0) != nil }
        if let e = mode == "page-card" || mode == "page-part-card" || mode == "page-part-back" ? owing.first : mode == "page-paid-card" ? owing.last : nil, let i = FolderBill.of(e) {
            var b = BillsPage.details(i)
            // It was made for what was left, and that part was taken back since.
            if mode == "page-part-back" { var i = i; i.amount = "28.50"; b = b.left(BillsPage.details(i), rest: true) }
            b.due = .init(i.due, .printed); b.keep = .skipped; b.keepDone = true; b.keptIn = f.id; b.keptPaper = e.mail
            let chat = ChatModel(app)
            router.open(chat); _ = chat.put(b)
        }
        f.settle(.current)
        f.said = Folder.none
        if mode == "page-closed" { f.state = .closed }
        try? ctx.save()
    }

    @MainActor private static func bills(_ app: AppModel, _ f: Folder, _ mode: String, _ harbour: Int, _ oakpost: Int, _ today: Day) {
        let iban = "DE89370400440532013000", power = BillSections.subscriptions, old = mode == "page-done"
        func day(_ s: String) -> Day { Day(s)! }
        func mail(_ name: String, _ domain: String, _ subject: String, _ d: Day, _ text: String, place: FolderMail.Place = .inside, box: Int? = nil, listed: Bool = false, found: Day? = nil) -> Int {
            var m = FolderMail()
            m.id = f.numbered(); m.box = box ?? harbour; m.uid = m.id; m.messageId = "<\(m.id)@\(domain)>"; m.sender = "service@\(domain)"; m.name = name; m.subject = subject
            m.at = at(d); m.text = text; m.newsletter = listed; m.place = place; m.read = true; m.readAt = at(found ?? d, 600); m.filed = at(found ?? d); m.found = at(found ?? d)
            if place == .waits { m.fits = .unsure }
            f.mails.append(m)
            return m.id
        }
        /// One bill that came by mail on a day, with a page as its paper unless `paper` is nil.
        @discardableResult func bill(_ name: String, _ d: Day, _ info: FolderBill.Info, paper: [(String, String)]? = [], paid: Day? = nil, how: String = BillMail.howYou, found: Day? = nil, box: Int? = nil, codes: [String]? = nil) -> Int {
            let domain = String(name.lowercased().filter(\.isLetter).prefix(12)) + ".example"
            var source = mail(name, domain, "Your bill", d, "Your bill is attached.", box: box, found: found)
            if let paper {
                let lines = paper.isEmpty ? [("Total, \(info.currency)", info.amount)] : paper
                var p = FolderMail(id: f.numbered(), box: 0, uid: 0, subject: "Bill of \(name)", at: at(d), text: ([name] + lines.map { "\($0.0) \($0.1)" }).joined(separator: "\n"), place: .inside, read: true, readAt: at(found ?? d, 600), paper: .mail,
                                   file: try? FolderFiles.put(app.store, page(name, lines), PaperFile.pdf), filed: at(found ?? d))
                p.sender = "service@\(domain)"; p.name = name; p.part = source; p.codes = codes; p.found = at(found ?? d)
                f.mails.append(p)
                source = p.id
            }
            var i = info; i.payee = name; if i.how.isEmpty { i.how = "model" }
            let e = add(f, i, mail: source, day: d)
            if let paid {
                var done = FolderEntry(id: f.numbered(), kind: .event, label: FolderEntry.done, words: FolderState.did(e.words), quote: "Done", mail: 0, message: UUID(), at: at(paid), fix: .mine, fixed: at(paid))
                done.plan = BillMail.writePaid(.init(how: how, who: name, day: paid.iso))
                f.entries.append(done)
            }
            return e.id
        }
        func pay(_ amount: String, _ currency: String, _ due: String, _ section: String, what: String = "") -> FolderBill.Info {
            FolderBill.Info(amount: amount, currency: currency, due: due, section: section, sub: BillSubs.Data(what: what), paper: BillPaper.pay)
        }
        func with(_ i: FolderBill.Info, _ change: (inout FolderBill.Info) -> Void) -> FolderBill.Info { var i = i; change(&i); return i }

        // Insurer-shared bills, unstated share, insurer pays all, full-sum reminder with unexpected fee, and paid-full refund expected (all invented).
        if mode == "page-insurer" {
            let paidDay = today.day > 1 ? today.plus(days: -1) : today
            let dueSoon = today.plus(days: 11).iso
            let dueLater = today.plus(days: 16).iso
            let coverQuote = "Your deductible for this matter is 150.00 EUR. ClearGuard Legal pays the remaining sum directly."
            let coverId = mail("ClearGuard Legal", "clearguard.example", "Claim 408-B coverage note", paidDay, "Hello,\n\n\(coverQuote)")
            bill("Lantern Law", paidDay, with(pay("1840.00", "EUR", dueSoon, "one_off")) {
                $0.account = iban; $0.number = "LL-408"; $0.join = BillJoin.new; $0.looked = true
                $0.totalAmount = "1840.00"; $0.ownerShare = "150.00"; $0.ownerShareCurrency = "EUR"
                $0.insurerInvolved = true; $0.shareStated = true; $0.insurerName = "ClearGuard Legal"
                $0.shareQuote = coverQuote; $0.shareSourceMail = coverId
            }, paper: [("Invoice LL-408", ""), ("Total, EUR", "1840.00")])
            let bramwellQuote = "Your deductible is 150.00 EUR. ClearGuard Legal settles the remaining 1,690.00 EUR."
            let bramwellCover = mail("ClearGuard Legal", "clearguard.example", "Claim 302 coverage note", paidDay, bramwellQuote)
            let bramwellFirst = bill("Bramwell Legal", paidDay, with(pay("1840.00", "EUR", paidDay.iso, "one_off")) {
                $0.account = iban; $0.number = "BL-302"; $0.join = BillJoin.new; $0.looked = true
                $0.totalAmount = "1840.00"; $0.ownerShare = "150.00"; $0.ownerShareCurrency = "EUR"
                $0.insurerInvolved = true; $0.shareStated = true; $0.insurerName = "ClearGuard Legal"
                $0.shareQuote = bramwellQuote; $0.shareSourceMail = bramwellCover
            }, paper: [("Invoice BL-302", ""), ("Total, EUR", "1840.00")], paid: paidDay, how: BillMail.howYou)
            bill("Bramwell Legal", today, with(pay("1865.00", "EUR", dueLater, "one_off")) {
                $0.account = iban; $0.number = "BL-302"; $0.kind = BillJoin.reminder; $0.join = BillJoin.same; $0.into = bramwellFirst; $0.rule = 1; $0.looked = true
                $0.lines = [BillJoin.Line(label: "claim", amount: "1840.00 EUR"), BillJoin.Line(label: "fee", amount: "25.00 EUR")]
            }, paper: [("Reminder 1 BL-302", ""), ("Claim", "1840.00"), ("Reminder fee", "25.00"), ("Total, EUR", "1865.00")])
            bill("Roadway Cover", today, with(pay("1840.00", "EUR", dueLater, "one_off")) {
                $0.account = iban; $0.number = "RC-112"; $0.join = BillJoin.new; $0.looked = true
                $0.totalAmount = "1840.00"; $0.insurerInvolved = true; $0.shareStated = false; $0.insurerName = "ClearGuard Legal"
            }, paper: [("Invoice RC-112", ""), ("Total, EUR", "1840.00")])
            let medQuote = "Patient co-pay for physiotherapy session (code PT-44) is 40.00 EUR."
            let medCover = mail("MediSafe Health", "medisafe.example", "Coverage note HC-208", today, medQuote)
            bill("Harbour Clinic", today, with(pay("420.00", "EUR", dueLater, "medical")) {
                $0.how = BillSections.model; $0.account = iban; $0.number = "HC-208"; $0.join = BillJoin.new; $0.looked = true
                $0.totalAmount = "420.00"; $0.ownerShare = "40.00"; $0.ownerShareCurrency = "EUR"
                $0.insurerInvolved = true; $0.shareStated = true; $0.insurerName = "MediSafe Health"
                $0.shareQuote = medQuote; $0.shareSourceMail = medCover
            }, paper: [("Invoice HC-208", ""), ("Total, EUR", "420.00")])
            let excessQuote = "Ihre Selbstbeteiligung beträgt 300,00 EUR."
            let excessCover = mail("AutoShield", "autoshield.example", "Claim RG-55", today, excessQuote)
            bill("Riverbend Garage", today, with(pay("2350.00", "EUR", today.plus(days: 20).iso, "one_off")) {
                $0.account = iban; $0.number = "RG-55"; $0.join = BillJoin.new; $0.looked = true
                $0.totalAmount = "2350.00"; $0.ownerShare = "300.00"; $0.ownerShareCurrency = "EUR"
                $0.insurerInvolved = true; $0.shareStated = true; $0.insurerName = "AutoShield"
                $0.shareQuote = excessQuote; $0.shareSourceMail = excessCover
            }, paper: [("Invoice RG-55", ""), ("Total, EUR", "2350.00")])
            let glassQuote = "Your excess is 0.00 EUR. AutoShield settles 980.00 EUR directly."
            let glassCover = mail("AutoShield", "autoshield.example", "Claim NG-91", today, glassQuote)
            bill("Northgate Glass", today, with(pay("980.00", "EUR", "", "one_off")) {
                $0.account = iban; $0.number = "NG-91"; $0.join = BillJoin.new; $0.looked = true
                $0.totalAmount = "980.00"; $0.ownerShare = "0.00"; $0.ownerShareCurrency = "EUR"
                $0.insurerInvolved = true; $0.shareStated = true; $0.insurerName = "AutoShield"
                $0.shareQuote = glassQuote; $0.shareSourceMail = glassCover
            }, paper: [("Invoice NG-91", ""), ("Total, EUR", "980.00")])
            let refundQuote = "Paid 420.00 EUR in full for knee rehabilitation session. MediSafe Health refunds 336.00 EUR."
            let refundCover = mail("MediSafe Health", "medisafe.example", "Refund CP-2026-42", paidDay, refundQuote)
            bill("Cedar Physio", paidDay, with(pay("420.00", "EUR", "", "medical")) {
                $0.how = BillSections.model; $0.paper = BillPaper.paid; $0.paid = paidDay.iso; $0.number = "CP-2026-42"; $0.join = BillJoin.new; $0.looked = true
                $0.paidFull = true; $0.cashPaid = "420.00"; $0.cashPaidCurrency = "EUR"
                $0.refundExpected = "336.00"; $0.refundCurrency = "EUR"; $0.refundInsurer = "MediSafe Health"
                $0.refundQuote = refundQuote; $0.refundSourceMail = refundCover; $0.refundState = FolderBill.refundExpected
            }, paper: [("Paid invoice CP-2026-42", ""), ("Total paid, EUR", "420.00")])
            return
        }
        // Approved design seed: calm home, Nordtel/Kite/Vanta/Nameyard recurring series, Looma AI duplicate compare,
        // plain category shelves, locked medical, uncategorised Korsak Systems, and folded Taxes & fines (all invented).
        if mode == "page-design" {
            func sub(_ amount: String, _ cur: String, _ due: String, _ paid: String, _ kind: String, paper: String = BillPaper.receipt, num: String = "", ref: String = "", billing: String = BillSubs.month, method: String = "") -> FolderBill.Info {
                var i = FolderBill.Info(amount: amount, currency: cur, due: due, reference: ref, section: power, how: BillSections.model, number: num, sub: BillSubs.Data(billing: billing, kind: kind), paper: paper, paid: paid)
                i.paymentMethod = method
                return i
            }
            bill("Stadtwerk Auenfeld", day("2026-12-20"), sub("84.00", "EUR", "2027-01-02", "", "power", paper: BillPaper.pay, num: "SA-102"))
            bill("Hofmann Hausverw.", day("2026-12-01"), sub("1240.00", "EUR", "", "2026-12-01", "rent", paper: BillPaper.debit, method: "SEPA debit"))
            bill("Nordtel GmbH", day("2026-12-27"), with(sub("69.95", "EUR", "", "2026-12-27", "internet", paper: BillPaper.debit, num: "NT-904", ref: "K-481", method: "SEPA debit")) {
                $0.lines = [BillJoin.Line(label: "Mobilfunk", amount: "39.95 EUR"), BillJoin.Line(label: "DSL", amount: "30.00 EUR")]
            })
            bill("Nordtel GmbH", day("2026-12-25"), sub("69.90", "EUR", "", "", "internet", paper: BillPaper.pay, num: "NT-872", ref: "K-119"), paid: day("2026-12-25"), how: BillMail.howYou)
            bill("Nordtel GmbH", day("2026-11-27"), sub("69.90", "EUR", "", "", "internet", paper: BillPaper.pay, num: "NT-741", ref: "K-481"), paid: day("2026-11-27"), how: BillMail.howMail)
            bill("Nordtel GmbH", day("2026-11-25"), sub("69.90", "EUR", "", "", "internet", paper: BillPaper.pay, num: "NT-718", ref: "K-119"), paid: day("2026-11-25"), how: BillMail.howStatement)
            for m in ["2026-12-27", "2026-11-27", "2026-10-27"] {
                bill("Kite Mobile", day(m), sub("1768.82", "INR", "", "", "phone", paper: BillPaper.pay), paid: day(m), how: BillMail.howYou)
            }
            bill("Vanta Telecom Limited", day("2026-12-18"), sub("2036.69", "INR", "", "2026-12-18", "phone", paper: BillPaper.debit))
            bill("Vanta Telecom Ltd.", day("2026-11-18"), sub("2036.69", "INR", "", "2026-11-18", "phone", paper: BillPaper.debit))
            bill("Nameyard", day("2026-12-12"), sub("14.90", "EUR", "", "2026-12-12", "domain", billing: BillSubs.year))
            bill("Nameyard", day("2025-12-12"), sub("14.90", "EUR", "", "2025-12-12", "domain", billing: BillSubs.year))
            // Ambiguous same-day same-sum pair without matching hash/number -> Have a look compare.
            bill("Looma AI Ltd", day("2026-12-28"), sub("170.00", "EUR", "", "2026-12-28", "software", method: "Card ··4417"), paper: nil)
            bill("Looma AI Limited", day("2026-12-28"), sub("170.00", "EUR", "", "2026-12-28", "software", num: "LA-55091"))
            bill("Praxis Dr. Muster", day("2026-12-09"), with(pay("124.50", "EUR", "", "medical")) { $0.paper = BillPaper.receipt; $0.paid = "2026-12-09" })
            bill("Korsak Systems", day("2026-12-04"), with(pay("29.00", "EUR", "", "one_off")) { $0.paper = BillPaper.receipt; $0.paid = "2026-12-04"; $0.how = BillSections.unsure })
            bill("Finanzamt Auenfeld", day("2026-12-01"), with(pay("95.00", "EUR", "", "taxes")) { $0.paper = BillPaper.receipt; $0.paid = "2026-12-01" })
            return
        }
        // Bills of one company each that ask the same: no day to pay by, taken by itself, and a credit note.
        if mode == "page-answers" {
            func one(_ amount: String, _ due: String, _ number: String, _ why: String = "", _ money: String = "") -> FolderBill.Info { with(pay(amount, "EUR", due, "one_off")) { $0.looked = true; $0.join = BillJoin.new; $0.number = number; $0.check = !why.isEmpty; $0.why = why; $0.noPay = why; $0.money = money; $0.paperWord = money == "back" ? "Credit note" : "" } }
            for (n, sum) in ["84.00", "91.20", "79.50"].enumerated() { bill("Riverside Energy", day("2026-12-0\(7 + n)"), one(sum, "", "RE-\(20261 + n)"), paper: [("Invoice RE-\(20261 + n)", ""), ("Total, EUR", sum)]) }
            for (n, due) in ["2027-01-04", "2027-02-04"].enumerated() { bill("Moor Gym", day("2026-12-\(10 + n)"), one("39.00", due, "MG-\(4401 + n)", Bill.Kind.collected.rawValue, "will_be_taken"), paper: [("Membership", "39.00"), ("Total, EUR", "39.00")]) }
            for n in 0...1 { bill("Dune Books", day("2026-12-\(12 + n)"), one("18.90", "2027-01-1\(n)", "DB-\(701 + n)", Bill.Kind.credit.rawValue, "back"), paper: [("Returned book", "18.90"), ("Total, EUR", "18.90")]) }
            return
        }
        // A bill found long after its day, a paid one that names neither its sender nor its currency, one that was paid once and came from a company written in two ways, and a bill to pay.
        if mode == "page-names" {
            func one(_ amount: String, _ currency: String, _ due: String, _ change: (inout FolderBill.Info) -> Void = { _ in }) -> FolderBill.Info { with(pay(amount, currency, due, "one_off")) { $0.looked = true; $0.join = BillJoin.new; change(&$0) } }
            bill("Nordlicht Strom", day("2026-10-01"), one("84.20", "EUR", "2026-10-18") { $0.account = iban }, found: day("2026-12-20"))
            bill("Fennel Dental", day("2026-12-10"), one("48.50", "EUR", "2027-01-08") { $0.account = iban })
            bill("", day("2026-12-04"), one("48250.00", "", ""), paper: [("Total", "48250.00")], paid: day("2026-12-11"))
            bill("Harbour Print Ltd.", day("2026-12-14"), one("96.00", "EUR", "") { $0.paper = BillPaper.paid; $0.paid = "2026-12-15" })
            bill("Harbour Print Limited", day("2026-12-14"), one("96.00", "EUR", "2026-12-22"), paid: day("2026-12-15"))
            return
        }
        // An invoice that the person may have sent, an earlier one that they did send, a large bill, and one that names nobody.
        if mode == "page-sent" {
            func looked(_ amount: String, _ due: String, _ change: (inout FolderBill.Info) -> Void) -> FolderBill.Info { with(pay(amount, "EUR", due, "one_off")) { $0.looked = true; $0.join = BillJoin.new; change(&$0) } }
            func own(_ n: Int, _ due: String) -> FolderBill.Info { looked("23575.00", due) { $0.billedTo = "Muster GmbH"; $0.number = "BS-2026-\(n)"; $0.account = "EE382200221020145685" } }
            func lines(_ n: Int) -> [(String, String)] { [("Invoice BS-2026-\(n)", ""), ("Sent by", "Beispiel Studio OU"), ("Sent to", "Muster GmbH"), ("20 days of work", "23575.00"), ("Total, EUR", "23575.00")] }
            bill("Gable Roofing", day("2026-12-09"), looked("12450.00", "2026-12-30") { $0.account = iban; $0.sub.what = "New roof" })
            bill("Harbour Print", day("2026-12-10"), looked("96.00", "2027-01-08") { $0.account = iban; $0.check = true; $0.why = FolderBill.paid; $0.noPay = FolderBill.paid }, paper: [("Invoice 5531", ""), ("Flyers", "96.00"), ("Total, EUR", "96.00")])
            bill("", day("2026-12-11"), looked("64.00", "2027-01-05") { $0.account = iban })
            let first = bill("Beispiel Studio OU", day("2026-11-14"), own(13, "2026-12-14"), paper: lines(13))
            bill("Beispiel Studio OU", day("2026-12-14"), BillSide.asked(own(14, "2027-01-14")), paper: lines(14))
            if let n = f.entries.firstIndex(where: { $0.id == first }), let i = FolderBill.of(f.entries[n]) { f.entries[n] = BillSide.sent(f.entries[n], i, by: false) }
            return
        }
        // A mail over 150.00 that the person said is paid, with a bill of 84.00 and one of 66.00 as its papers, and a bill to pay.
        if mode == "page-asked" {
            bill("Town of Ammerfeld", day("2026-12-01"), with(pay("25.00", "EUR", "2026-12-30", "one_off", what: "Library fee")) { $0.account = iban })
            let both = [("84.00", "Electricity, November"), ("66.00", "Gas, November")].map { sum, what in bill("Riverside Energy", day("2026-12-10"), with(pay(sum, "EUR", "2026-12-29", power, what: what)) { $0.account = iban }) }
            var done = FolderEntry(id: f.numbered(), kind: .event, label: FolderEntry.done, words: "Paid Riverside Energy, 150.00 EUR", quote: "Done", mail: 0, message: UUID(), at: at(day("2026-12-12")), fix: .mine, fixed: at(day("2026-12-12")))
            var word = BillMail.PaidProof(step: BillMail.gone); word.of = .init(amount: "150.00", currency: "EUR"); word.asks = both
            done.plan = BillMail.writePaid(word); f.entries.append(done)
            return
        }
        // A bill, and its receipt, which names no number, or a bill with the same number and another account, sum or day. The page asks about them.
        if mode == "page-medical" {
            // A letter about the same treatment day that names another account and is no medical bill by its section.
            let i = with(pay("187.40", "EUR", "2026-12-30", "medical")) { $0.account = iban; $0.number = "2026-118"; $0.treated = "2026-10-14"; $0.join = BillJoin.new }
            let sent = bill("Alder Dental", day("2026-12-09"), with(i) { $0.billedTo = "Ann Muster"; $0.number = "2026-90"; $0.account = "EE382200221020145685" })
            if let n = f.entries.firstIndex(where: { $0.id == sent }) { f.entries[n] = BillSide.sent(f.entries[n], FolderBill.of(f.entries[n]) ?? i, by: true, lock: true) }
            let first = bill("Alder Dental", day("2026-12-10"), i)
            bill("Alder Dental", day("2026-12-14"), with(i) { $0.section = "one_off"; $0.number = ""; $0.account = "FR1420041010050500013M02606"; $0.join = BillJoin.ask; $0.ask = first; $0.rule = 3 }, paper: [("Total, EUR", "187.40"), ("Second letter", "")])
            return
        }
        if same.contains(mode) {
            let i = with(pay("48.50", "EUR", "2026-12-30", "one_off")) { $0.account = iban; $0.number = "R-7"; $0.join = BillJoin.new }
            let first = bill("Fennel Dental", day("2026-12-10"), i)
            if mode == "page-part-back" { return }
            bill("Fennel Dental", day("2026-12-14"), with(i) {
                $0.join = BillJoin.ask; $0.ask = first; $0.rule = mode == "page-same" ? BillJoin.settles : 1
                switch mode {
                case "page-account", "page-closed", "page-card": $0.account = "FR1420041010050500013M02606"
                case "page-sum": $0.amount = "52.00"
                case "page-part", "page-part-card", "page-part-dollars":
                    $0.amount = "20.00"; $0.account = ""; $0.due = ""; $0.paid = "2026-12-12"; $0.paper = BillPaper.receipt; $0.kind = BillPaper.receipt
                    if mode == "page-part-dollars" { $0.currency = "USD" }
                    if mode != "page-part" { $0.join = BillJoin.new; $0.ask = 0; $0.rule = 0; $0.part = first }
                case "page-day": $0.due = "2027-01-12"
                default: $0.number = ""; $0.account = ""; $0.due = ""; $0.paid = "2026-12-14"; $0.paper = BillPaper.receipt; $0.kind = BillPaper.receipt
                }
            })
            return
        }
        if three.contains(mode) {
            let i = with(pay("48.50", "EUR", "2026-12-30", "one_off")) { $0.account = iban; $0.number = "R-7"; $0.join = BillJoin.new }, other = "FR1420041010050500013M02606"
            let first = bill("Fennel Dental", day("2026-12-10"), i)
            func asks(_ i: inout FolderBill.Info) { i.join = BillJoin.ask; i.ask = first; i.rule = 1 }
            func joined(_ i: inout FolderBill.Info) { i.join = BillJoin.same; i.into = first; i.rule = 1 }
            bill("Fennel Dental", day("2026-12-12"), with(i) {
                switch mode {
                case "page-waits": asks(&$0); $0.amount = "52.00"
                case "page-back": joined(&$0); $0.account = other
                default: joined(&$0); $0.account = ""; $0.due = ""; $0.paid = "2026-12-12"; $0.paper = BillPaper.receipt; $0.kind = BillPaper.receipt
                }
            })
            bill("Fennel Dental", day("2026-12-14"), with(i) { if mode == "page-back" { joined(&$0); $0.kind = BillJoin.reminder; $0.due = "2027-01-12" } else { asks(&$0); $0.account = other } })
            return
        }
        // Bills as version 0.18.1 kept them, each with a check that gave no reason: one plain bill, and one for each reason to look. The app looks at them again.
        if mode == "page-checks" {
            func code(_ amount: String, _ account: String = "DE89370400440532013000") -> String { "BCD\n002\n1\nSCT\n\nBill\n\(account)\n\(amount)\n\n\nR-7" }
            func kept(_ name: String, _ amount: String, _ paper: [(String, String)], _ currency: String = "EUR", codes: [String]? = nil, why: String = "") {
                bill(name, day("2026-12-10"), with(pay(amount, currency, "2026-12-30", "one_off")) { $0.account = iban; $0.join = BillJoin.new; $0.check = true; $0.why = why }, paper: paper + [("IBAN", iban)], codes: codes)
            }
            let one = [("Total, EUR", "84.00")]
            kept("Fennel Dental", "48.50", [("Total, EUR", "48.50")])
            kept("Marsh Energy", "48.00", one); kept("Cliff Telecom", "84.00", one, "CHF"); kept("Stone Builders", "66.00", one + [("Total, EUR", "66.00")], why: FolderBill.totals)
            kept("Oak Kennels", "84.00", one + [("Already paid", "84.00")])
            kept("Vale Water", "84.00", one, codes: [code("EUR84"), code("EUR66")]); kept("Reed Insurance", "84.00", one, codes: [code("EUR84", "FR1420041010050500013M02606")])
            kept("Dune Books", "84.00", [("Credit note", "")] + one); kept("Moor Gym", "84.00", one + [("It will be collected by direct debit.", "")])
            app.folders.work.recheckSums()
            return
        }
        bill("Town of Ammerfeld", day("2026-12-01"), with(pay("25.00", "EUR", "2026-12-22", "fines")) { $0.paperWord = "parking fine"; $0.account = iban; $0.reference = "AZ 77-120" })
        bill("Riverside Energy", day("2026-12-10"), with(pay("84.00", "EUR", "2026-12-27", power, what: "Electricity, November")) { $0.account = iban; $0.reference = "KD 40021" })
        let dental = with(pay("187.40", "EUR", "2026-11-28", "medical")) { $0.account = iban; $0.reference = "2026-118"; $0.number = "2026-118"; $0.treated = "2026-10-14" }
        let first = bill("Alder Dental", day("2026-11-03"), dental)
        bill("Alder Dental", day("2026-12-15"), with(dental) {
            $0.amount = "189.90"; $0.due = "2026-12-28"; $0.kind = BillJoin.reminder; $0.join = BillJoin.same; $0.into = first; $0.rule = 1
            $0.lines = [BillJoin.Line(label: "claim", amount: "187.40 EUR"), BillJoin.Line(label: "fee", amount: "2.50 EUR")]
        })
        bill("Bluebird Mobile", day("2026-12-16"), with(pay("799.00", "INR", "2026-12-30", power, what: "Phone bill for December")) { $0.codes = ["upi://pay?pa=bluebird@bank&pn=Bluebird%20Mobile&am=799.00&cu=INR"]; $0.link = "https://bluebird.example/pay" })
        bill("Lakeside Storage", day("2026-12-15"), with(pay("48.00", "USD", "2026-12-31", power, what: "Storage unit 14, January")) { $0.reference = "LS-2048"; $0.link = "https://lakeside.example/pay" }, paper: nil)

        func taken(_ name: String, _ d: String, _ amount: String, _ what: String, _ paid: String, _ change: (inout BillSubs.Data) -> Void = { _ in }) {
            var s = BillSubs.Data(provider: name, what: what, billing: BillSubs.month); change(&s)
            bill(name, day(d), FolderBill.Info(amount: amount, currency: "EUR", section: power, sub: s, paper: BillPaper.debit, paid: paid))
        }
        for k in 1...12 {
            let here = "2026-\(k < 10 ? "0" : "")\(k)-04", next = k == 12 ? "2027-01-04" : "2026-\(k < 9 ? "0" : "")\(k + 1)-04"
            taken("Tidewater Internet", here, "34.95", "Internet at home", next) { $0.term = .init(value: "none", quote: "Can be cancelled any time."); $0.notice = .init(value: "1 month", quote: "One month ahead, in writing.") }
        }
        taken("StreamBox", "2026-12-20", "12.99", "Films", "2027-01-03")
        if mode == "page-halfway" { return }
        taken("Harbour Gym", "2026-12-01", "29.90", "Gym", "2026-12-03") { $0.term = .init(value: "12 months", quote: "Runs for 12 months."); $0.cancelBy = .init(value: "2026-12-31", quote: "Cancel by 31 December.") }
        taken("Lantern Cloud", "2026-12-05", "9.90", "Storage", "2026-12-05")
        taken("Northline Insurance", "2026-12-07", "41.00", "Household", "2026-12-07")
        bill("Fern Street Garage", day("2026-12-09"), pay("", "EUR", "2027-01-08", "one_off", what: "Visit on 9 Dec"), paper: [("Labour, 2 hours", "140.00"), ("Parts", "62.50"), ("Total with tax, EUR", "?40.98"), ("Please pay by 8 January 2027.", "")])
        // Name, came, day, paid, sum, section, what for.
        let paid: [(String, String, String, String, String, String, String)] = [
            ("Millrace Lab", "2026-11-06", "2026-11-28", "2026-11-20", "31.00", "medical", "Blood test, 6 Nov"), ("Dr. Linde", "2026-08-12", "2026-09-05", "2026-09-02", "64.20", "medical", "Check-up"),
            ("Dr. Linde", "2026-02-20", "2026-03-15", "2026-03-12", "42.10", "medical", "Check-up"), ("Millrace Lab", "2026-01-12", "2026-02-10", "2026-02-03", "18.50", "medical", "Blood test"),
            ("Riverside Energy", "2026-11-10", "2026-11-27", "2026-11-26", "84.10", power, "Electricity, October"), ("Riverside Energy", "2026-10-10", "2026-10-27", "2026-10-25", "84.20", power, "Electricity, September"),
            ("Riverside Energy", "2026-09-10", "2026-09-27", "2026-09-24", "84.30", power, "Electricity, August"), ("Lakeside Storage", "2026-06-10", "2026-06-30", "2026-06-24", "47.00", power, "Storage unit 14, July"),
            ("Riverside Energy", "2025-12-27", "2026-01-20", "2026-01-15", "81.00", power, "Electricity, December"), ("Gable Roofing", "2026-09-28", "2026-10-12", "2026-10-09", "412.00", "one_off", "Gutter repair"),
            ("Quill Books", "2026-07-28", "2026-08-12", "2026-08-04", "23.50", "one_off", "Books"), ("Copper Kettle", "2026-12-02", "2026-12-14", "2026-12-09", "110.34", "one_off", "Repair"),
            ("Orchard Press", "2026-05-02", "2026-05-20", "2026-05-12", "19.80", "one_off", "Print"), ("Meadow Bikes", "2026-04-02", "2026-04-20", "2026-04-11", "76.00", "one_off", "Service"),
            ("Lamp and Wire", "2026-03-02", "2026-03-20", "2026-03-09", "54.00", "one_off", "Lamp"), ("Birch Joinery", "2026-01-08", "2026-01-28", "2026-01-22", "140.00", "one_off", "Shelf"),
            ("Town of Ammerfeld", "2026-05-28", "2026-06-15", "2026-06-11", "15.00", "fines", "Fee"), ("Ammerfeld tax office", "2026-07-20", "2026-08-15", "2026-08-14", "118.00", "taxes", "Property tax"),
            ("Ammerfeld tax office", "2026-04-20", "2026-05-15", "2026-05-14", "118.10", "taxes", "Property tax"),
        ]
        for (n, l) in paid.enumerated() {
            let unpaid = old && ["42.10", "18.50", "81.00", "19.80", "76.00", "54.00", "140.00", "15.00"].contains(l.4)
            bill(l.0, day(l.1), pay(l.4, l.0.hasPrefix("Lakeside") ? "USD" : "EUR", l.2, l.5, what: l.6), paper: nil, paid: unpaid ? nil : day(l.3), how: n == 4 ? BillMail.howMail : BillMail.howYou, found: old ? today : nil, box: n < 4 ? oakpost : harbour)
        }
        _ = mail("Willow Vet", "willowvet.example", "Thank you for your visit", day("2026-12-16"), "Check-up on Wednesday\nTotal 58.00 EUR\nThank you for your visit.", place: .waits)
        for d in ["19", "12", "05", "02"] { _ = mail("Harbour Choir", "choir.example", "Money for the trip", day("2026-12-\(d)"), "Please bring 40.00 EUR for the bus.", place: .waits) }
        _ = mail("Cedar Music School", "cedar.example", "Spring term, please confirm", day("2026-12-14"), "Spring term from 01.03.2027\nFee 96.00 EUR", place: .waits, listed: true)
        for k in 1...41 { _ = mail("Pine Street Shop \(k)", "pine\(k).example", "Your order is on its way", day("2026-11-30").plus(days: -k), "It comes on Friday.", box: k % 4 == 0 ? oakpost : harbour) }
    }

    /// One white page with lines, as a PDF. A sum that begins with "?" has a spot on it.
    private static func page(_ name: String, _ lines: [(String, String)]) -> Data {
        let box = CGRect(x: 0, y: 0, width: 420, height: 594)
        return UIGraphicsPDFRenderer(bounds: box).pdfData { c in
            c.beginPage()
            func ink(_ bold: Bool) -> [NSAttributedString.Key: Any] { [.font: UIFont.systemFont(ofSize: 16, weight: bold ? .bold : .regular), .foregroundColor: UIColor.black] }
            (name as NSString).draw(at: CGPoint(x: 24, y: 20), withAttributes: ink(true))
            for (i, (a, b)) in lines.enumerated() {
                let y = CGFloat(50 + i * 26), style = ink(a.hasPrefix("Total")), wide = (b as NSString).size(withAttributes: style).width
                (a as NSString).draw(at: CGPoint(x: 24, y: y), withAttributes: style); (b as NSString).draw(at: CGPoint(x: 396 - wide, y: y), withAttributes: style)
                if b.hasPrefix("?") { UIColor(red: 0.59, green: 0.43, blue: 0.31, alpha: 1).setFill(); c.cgContext.fillEllipse(in: CGRect(x: 300, y: y - 4, width: 104, height: 28)) }
            }
        }
    }
}
#endif
