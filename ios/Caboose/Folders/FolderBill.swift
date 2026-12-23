import Foundation

/// A paper of a folder that reads as a bill, by the rules of the bill card and without a model. Its pay-by day becomes a step of the person, so it
/// has its reminder and its row in Your turn, and a folder of papers only is drawn as a bill: named after the payee, with a sentence the app draws
/// from the bill. See docs/design/bills-folder.md, slice 1. The cases are under `folders` in `bills.json`, as on Android.
nonisolated enum FolderBill {
    /// What the bill said, kept on its step as JSON in `plan`. `counted` when the day was counted from the date of the bill. `section` is the
    /// section of Your bills and `how` says how it came, see `BillSections`; both are blank until one is chosen. `check` when the amount did not
    /// agree with the paper, so that no total counts it.
    struct Info: Codable, Equatable, Sendable {
        var payee = "", amount = "", currency = "", due = "", counted = false, account = "", reference = "", section = "", how = "", check = false, creditor = "", doctor = "", treated = ""
        /// What the model said the paper is, see `BillJoin`: `kind` reminder, final or collector, blank for a bill; its own `word`; the invoice `number` and the number it `names` as the earlier one; the `collector`'s name; the `lines` that add to the total.
        var kind = "", word = "", number = "", names = "", collector = "", lines: [BillJoin.Line] = []
        /// Whether the paper joins an earlier bill, see `BillJoin`: blank until decided; `into` is the step of the case it joined, `ask` the one it may belong to, `rule` the row of the matching table that decided, 0 for the person.
        var join = "", into = 0, ask = 0, rule = 0
        /// The subscription contract read from the paper, see `BillSubs`.
        var sub = BillSubs.Data()
        /// What the model said the paper is, see `BillPaper`: `BillPaper.pay` for a bill to pay, a debit, a paid invoice, a receipt or other,
        /// blank when it said nothing; its own `word`.
        var paper = "", paperWord = ""
        /// The day the money is taken (a debit) or was paid (a receipt), ISO. Blank when the paper gives none.
        var paid = ""
        init(payee: String = "", amount: String = "", currency: String = "", due: String = "", counted: Bool = false, account: String = "", reference: String = "",
             section: String = "", how: String = "", check: Bool = false, creditor: String = "", doctor: String = "", treated: String = "",
             kind: String = "", word: String = "", number: String = "", names: String = "", collector: String = "", lines: [BillJoin.Line] = [],
             join: String = "", into: Int = 0, ask: Int = 0, rule: Int = 0, sub: BillSubs.Data = BillSubs.Data(), paper: String = "", paperWord: String = "", paid: String = "") {
            self.payee = payee; self.amount = amount; self.currency = currency; self.due = due; self.counted = counted; self.account = account
            self.reference = reference; self.section = section; self.how = how; self.check = check
            self.creditor = creditor; self.doctor = doctor; self.treated = treated
            self.kind = kind; self.word = word; self.number = number; self.names = names; self.collector = collector; self.lines = lines
            self.join = join; self.into = into; self.ask = ask; self.rule = rule; self.sub = sub
            self.paper = paper; self.paperWord = paperWord; self.paid = paid
        }
        /// A step kept before a field was there has none of it.
        init(from d: Decoder) throws {
            let c = try d.container(keyedBy: Keys.self)
            func text(_ k: Keys) throws -> String { try c.decodeIfPresent(String.self, forKey: k) ?? "" }
            self.init(payee: try text(.payee), amount: try text(.amount), currency: try text(.currency), due: try text(.due), counted: try c.decodeIfPresent(Bool.self, forKey: .counted) ?? false,
                      account: try text(.account), reference: try text(.reference), section: try text(.section), how: try text(.how), check: try c.decodeIfPresent(Bool.self, forKey: .check) ?? false,
                      creditor: try text(.creditor), doctor: try text(.doctor), treated: try text(.treated),
                      kind: try text(.kind), word: try text(.word), number: try text(.number), names: try text(.names), collector: try text(.collector),
                      lines: try c.decodeIfPresent([BillJoin.Line].self, forKey: .lines) ?? [], join: try text(.join), into: try c.decodeIfPresent(Int.self, forKey: .into) ?? 0,
                      ask: try c.decodeIfPresent(Int.self, forKey: .ask) ?? 0, rule: try c.decodeIfPresent(Int.self, forKey: .rule) ?? 0, sub: try c.decodeIfPresent(BillSubs.Data.self, forKey: .sub) ?? BillSubs.Data(),
                      paper: try text(.paper), paperWord: try text(.paperWord), paid: try text(.paid))
        }
        private enum Keys: String, CodingKey { case payee, amount, currency, due, counted, account, reference, section, how, check, creditor, doctor, treated, kind, word, number, names, collector, lines, join, into, ask, rule, sub, paper, paperWord, paid }
    }
    static let defaultName = "New folder"
    /// The name of the folder of all bills, see `FolderWork.startBills`.
    static let yours = "Your bills"
    static let pay = "pay"

    /// The bill on `text`, or nil when the model said it is no bill. A paper is a bill when the model said so (`said`, see `BillPaper`) and
    /// the code checked what it gave against the page. An account is needed only for a bill the person has to pay: a direct debit, a paid
    /// invoice and a receipt have none. Without a model's word, only a bill to pay with an account and an amount counts, as before.
    static func read(_ text: String, today: Day, said: BillPaper.Read? = nil) -> Bill? {
        let rule = BillRead.read([text.components(separatedBy: "\n")], codes: [], today: today.iso)
        if said?.kind == BillPaper.other { return nil }
        // Without a kind from the model, the bill's own rule still decides: a bill to pay only, with account and amount.
        guard let said, BillPaper.kinds.contains(said.kind) else { return rule.kind == .pay && rule.account.value != nil && rule.amount.value != nil ? rule : nil }
        let kind = said.kind
        let (modelAmount, modelCurrency) = BillMail.splitMoney(said.amount.value)
        let cur = said.currency.value.trimmingCharacters(in: .whitespacesAndNewlines)
        let currencyModel = cur.isEmpty ? modelCurrency : cur
        if kind != BillPaper.pay {
            // A direct debit, a paid invoice and a receipt take their fields from the model's checked reading alone: no account to pay into.
            var bill = Bill()
            bill.kind = .pay
            bill.currency = currencyModel
            if !said.payee.value.isEmpty { bill.payee.value = said.payee.value }
            if !modelAmount.isEmpty { bill.amount.value = modelAmount }
            if !said.reference.value.isEmpty { bill.reference.value = said.reference.value }
            if !said.due.value.isEmpty { bill.due.value = said.due.value }
            return bill
        }
        var bill = rule
        bill.kind = .pay
        if !said.payee.value.isEmpty { bill.payee.value = said.payee.value }
        if !modelAmount.isEmpty { bill.amount.value = modelAmount }
        let currency = [currencyModel, rule.currency].first { !$0.isEmpty }
        if let currency { bill.currency = currency }
        // Two readings that differ are for the person to compare, and what the rules said of their own value does not hold for another.
        if let read = BillTotals.cents(modelAmount), let ruled = rule.amount.value.flatMap(BillTotals.cents),
           // A sign such as € or a short form such as Fr. is not a code, so it is no other currency.
           read != ruled || bill.currency.count == 3 && bill.currency.allSatisfy(\.isLetter) && !rule.currency.isEmpty && bill.currency.uppercased() != rule.currency { bill.amount.mark = .compare }
        if !said.due.value.isEmpty, said.due.value != rule.due.value { bill.due.mark = .printed }
        let account = said.account.value.filter { $0.isLetter || $0.isNumber }.uppercased()
        if !account.isEmpty { bill.account.value = account }
        if !said.reference.value.isEmpty { bill.reference.value = said.reference.value }
        if !said.due.value.isEmpty { bill.due.value = said.due.value }
        // A bill to pay needs an account and an amount, from the model's checked reading or from the bill rules.
        return bill.account.value == nil || bill.amount.value == nil ? nil : bill
    }

    /// `i` as it is kept on its step.
    static func write(_ i: Info) -> String { (try? encoder.encode(i)).flatMap { String(data: $0, encoding: .utf8) } ?? "" }

    /// The bill of a step that this reading made, or nil for any other entry. A paper the model said is no bill has no case.
    static func of(_ e: FolderEntry) -> Info? {
        guard e.kind == .step, e.label == pay, let p = e.plan, !p.isEmpty, let d = p.data(using: .utf8) else { return nil }
        return (try? JSONDecoder().decode(Info.self, from: d)).flatMap { $0.paper == BillPaper.other ? nil : $0 }
    }

    /// What the folder keeps of `paper`: the bill's own step and account take the place of what the model read for them, since they were checked
    /// by rule. Everything else the model read stays.
    static func merge(_ paper: FolderMail, _ model: [FolderEntry], _ bill: Bill?, _ saidPaper: BillPaper.Read? = nil) -> [FolderEntry] {
        guard let bill else { return model.filter { $0.kind != .bill } }
        let lines = paper.text.components(separatedBy: "\n").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        let visit = BillVisit.of(model, paper: paper.id), said = BillJoin.read(model, paper: paper.id), subs = BillSubs.read(model, paper: paper.id, sender: paper.sender)
        let info = Info(payee: bill.payee.value ?? "", amount: bill.amount.value ?? "", currency: bill.currency, due: bill.due.value ?? "",
                        counted: bill.due.mark == .counted, account: bill.account.value ?? "", reference: bill.reference.value ?? "", check: bill.amount.mark == .compare,
                        doctor: visit?.doctor ?? "", treated: visit?.day ?? "",
                        kind: said.kind, word: said.word, number: said.number, names: said.names, collector: said.collector, lines: said.lines, sub: subs,
                        paper: saidPaper?.kind ?? "", paperWord: saidPaper?.word ?? "", paid: saidPaper.flatMap { BillPaper.settled.contains($0.kind) ? $0.day : nil } ?? "")
        func entry(_ kind: FolderEntry.Kind, _ label: String, _ words: String, _ quote: String) -> FolderEntry {
            FolderEntry(kind: kind, label: label, words: words, quote: quote, mail: paper.id, at: paper.at)
        }
        var step = entry(.step, pay, words(info), quote(lines, due: info.due, amount: info.amount))
        step.yours = true; step.due = info.due
        step.plan = (try? encoder.encode(info)).flatMap { String(data: $0, encoding: .utf8) }
        // What the model said of the paper is kept in the step, not as entries of their own.
        var out = model.filter { $0.kind != .bill && $0.kind != .subscription && !($0.mail == paper.id && ($0.kind == .step && $0.label == pay || $0.kind == .number && $0.label == "account")) }
        out.append(step)
        if let a = bill.account.value, let line = lines.first(where: { BillCheck.bare($0).contains(a) }) {
            // In groups of four, as banks print it, so that it breaks between groups at a large text size.
            var n = entry(.number, "account", "Account", line); n.value = stride(from: 0, to: a.count, by: 4).map { i in String(Array(a)[i..<min(i + 4, a.count)]) }.joined(separator: " ")
            out.append(n)
        }
        return out
    }

    /// The words of the step: who and how much. The day stands beside them wherever a step is shown. A direct debit or a receipt says
    /// what happened, not what to do. The same as Android's `FolderBill.pay`.
    static func words(_ i: Info) -> String {
        let who = i.payee.isEmpty ? [] : ["\(i.payee),"], money = money(i).map { [$0] } ?? []
        switch i.paper {
        case BillPaper.debit: return (["Collected"] + who + money).joined(separator: " ")
        case BillPaper.receipt, BillPaper.paid: return (["Paid"] + who + money).joined(separator: " ")
        default: return (["Pay"] + who + (money.isEmpty ? ["the bill"] : money)).joined(separator: " ")
        }
    }

    private static func money(_ i: Info) -> String? { i.amount.isEmpty ? nil : [i.amount, i.currency].filter { !$0.isEmpty }.joined(separator: " ") }

    /// The line that names the pay-by day, else the one that says how many days, else the one with the amount.
    private static func quote(_ lines: [String], due: String, amount: String) -> String {
        let dated = due.isEmpty ? [] : lines.filter { BillCheck.days($0).contains(due) }
        if let l = dated.first(where: { paying.hit($0) }) ?? dated.last { return l }
        if let l = lines.first(where: { daysWord.hit($0) }) { return l }
        if let c = BillCheck.cents(amount), let l = lines.first(where: { BillCheck.amounts($0).contains(c) }) { return l }
        return lines.first ?? ""
    }

    /// True when the folder reads a mailbox: one is turned on for it, or a mail is in it. A folder of papers only has no mail to look for.
    static func readsMail(_ f: Folder) -> Bool { readsMail(boxes: f.boxIds, f.mails) }
    static func readsMail(boxes: Set<Int>, _ mails: [FolderMail]) -> Bool { !boxes.isEmpty || mails.contains { !$0.isPaper } }

    /// The payee as the folder's name, when the folder holds papers only, has the app's first name, and the person gave none.
    static func name(name: String, given: String, boxes: Set<Int>, _ mails: [FolderMail], _ entries: [FolderEntry]) -> String? {
        guard given.trimmingCharacters(in: .whitespaces).isEmpty, name == defaultName, !readsMail(boxes: boxes, mails) else { return nil }
        let payee = entries.filter { !$0.gone }.sorted { ($0.at, $0.id) < ($1.at, $1.id) }.compactMap(of).last?.payee ?? ""
        return payee.isEmpty ? nil : payee
    }

    /// The sentence on top of a folder that holds a bill, drawn from the bill alone: always in a folder of papers only, see `drawn`, and in one
    /// that reads mail while no model wrote a sentence. A model's sentence could say what a bill cannot hold, such as an answer to wait for. It
    /// names no step: Your turn under it does. Nil when the folder holds no bill, or a model's sentence stands.
    static func line(boxes: Set<Int>, said: String, _ state: FolderState, today: Day) -> String? {
        guard !readsMail(boxes: boxes, state.mails) || said.isBlank, let (e, i) = state.bills.last else { return nil }
        let head = (i.payee.isEmpty ? "A bill" : "A bill from \(i.payee)") + (money(i).map { ", \($0)" } ?? "")
        let paid = Day(i.paid)
        if i.paper == BillPaper.debit {
            return "\(head), " + (paid.map { $0 < today ? "collected \(BillCases.short($0, today)), not checked." : "collected on \(BillCases.short($0, today))." } ?? "collected.")
        }
        if i.paper == BillPaper.receipt || i.paper == BillPaper.paid {
            return "\(head), " + (paid.map { "paid \(BillCases.short($0, today)), by mail." } ?? "paid, by mail.")
        }
        guard state.stepCards.contains(where: { $0.id == e.id }) else { return "\(head), paid, you said." }
        guard let d = Day(i.due) else { return "\(head). It names no day." }
        if d < today { return "\(head). The pay-by day was \(day(d, today))." }
        return "\(head), to pay by \(day(d, today))" + (i.counted ? ", counted from the date of the bill." : ".")
    }

    /// The sentence on top of the folder page. While the bill's step is open it says nothing the Your turn card under it says: only that the
    /// day was counted, when it was. Nil where a model's sentence stands, as for `line`. The same as Android's `FolderBill.page`.
    static func page(boxes: Set<Int>, said: String, _ state: FolderState, today: Day) -> String? {
        guard let line = line(boxes: boxes, said: said, state, today: today) else { return nil }
        guard let (e, i) = state.bills.last, state.stepCards.contains(where: { $0.id == e.id }) else { return line }
        return i.counted && !i.due.isEmpty ? "The pay-by day is counted from the date of the bill." : ""
    }

    /// True when the app draws the sentence from the bill and asks no model: a folder of papers only that holds a bill.
    static func drawn(boxes: Set<Int>, _ state: FolderState) -> Bool { !readsMail(boxes: boxes, state.mails) && state.bills.last != nil }

    /// "Wed 30 Dec", with the year when it is not this year's.
    static func day(_ d: Day, _ today: Day) -> String {
        let s = "\(["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"][d.weekday - 1]) \(d.day) \(["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"][d.month - 1])"
        return d.year == today.year ? s : "\(s) \(d.year)"
    }

    private static let paying = Finder(#"(?i)zahl|überweis|begleich|fällig|\bpay|\bdue\b|\bsettle"#)
    private static let daysWord = Finder(#"(?i)\b\d{1,3}\s+(tagen?|wochen?|days?|weeks?)\b"#)
    private static var encoder: JSONEncoder { let e = JSONEncoder(); e.outputFormatting = .sortedKeys; return e }
}
