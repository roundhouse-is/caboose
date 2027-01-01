import PDFKit
import SwiftData
import UIKit

extension Entry {
    var bill: Bill? {
        get { kind == .bill ? Bill(text) : nil }
        set { if let newValue { text = newValue.text } }
    }
}

nonisolated extension Bill {
    /// As its card keeps it.
    init?(_ text: String) {
        let d = JSONDecoder()
        d.dateDecodingStrategy = .millisecondsSince1970
        guard let b = try? d.decode(Bill.self, from: Data(text.utf8)) else { return nil }
        self = b
    }
    var text: String {
        let e = JSONEncoder()
        e.dateEncodingStrategy = .millisecondsSince1970; e.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
        return (try? e.encode(self)).map { String(decoding: $0, as: UTF8.self) } ?? ""
    }
    /// What it keeps in the media folder.
    var files: [String] { ([original] + [payee, account, amount, reference, due].map(\.cut)).compactMap(\.self) }
    /// After a backup that came without some of them.
    mutating func keep(_ there: Set<String>) {
        func put(_ f: inout String?) { if let n = f, !there.contains(n) { f = nil } }
        put(&original); put(&payee.cut); put(&account.cut); put(&amount.cut); put(&reference.cut); put(&due.cut)
    }
    /// Without the payee, because the model sees the titles of other chats when it searches them.
    static func title(_ now: Date = .now) -> String { "Bill of \(now.formatted(BillWords.dayMonth))" }

    /// The lines that a person has to compare.
    var amber: Bool { !matched && [payee, account, amount, reference, due, particulars, codeField, biller].contains { $0.mark == .compare } }
    /// Nothing is open any more and it can go to the bank app. A code may leave the amount to the person.
    var ready: Bool { kind == .pay && differs.isEmpty && !amber && whole && !asksCoin && !asksSum }
    /// The paper leaves the currency of its sum open.
    var asksCoin: Bool { coins?.isEmpty == false && amount.value != nil }
    /// A gap in the sum can part two numbers.
    var asksSum: Bool { sums?.isEmpty == false && amount.value != nil }
    /// It says where the money goes.
    var reaches: Bool { scheme == "au" ? biller.value != nil && reference.value != nil : account.value != nil }
    var whole: Bool { payee.value != nil && reaches && (amount.value != nil || code != nil) }
    /// Nobody can be paid from here, and all the rest is known: the card keeps it, reminds of it and is closed when it is paid.
    var keepsOnly: Bool { kind == .pay && scheme == nil && !reaches && wrong.isEmpty && payee.value != nil && amount.value != nil && !asksSum && !asksCoin }
    /// The account a payee is kept by, or the BPAY biller code.
    var keptAccount: String? { account.value ?? biller.value.map { "BPAY \($0)" } }
    /// The amount the person confirmed for the letter is the amount of this bill. Where the paper reads another one, or the source card was not matched, the amount is marked to compare.
    /// With several payments on the paper it waits for the one that is picked.
    func confirming(_ text: String, compare: Bool = false) -> Bill {
        if kind == .several { var out = self; out.confirmed = text; return out }
        guard kind == .pay, let cents = BillCheck.one(text), cents > 0 else { return self }
        let currency = LetterSay.unit(text.uppercased()), paper = amount.value.flatMap { BillCheck.cents($0) }
        let differs = paper != nil && (paper != cents || (currency != nil && currency != self.currency))
        var out = self
        out.setAmount(BillCheck.amount(cents: cents), currency: currency, mark: differs || compare ? .compare : amount.mark)
        return out
    }
}

/// Reads a paper and keeps the card of a bill in the chat. A model has no way to make or to change one. The card of a letter is in `LetterDesk`.
extension ChatModel {
    static let today = { BillCheck.day(.now) }
    static let noBill = "I found no payment details. Take the photo again, or share the PDF."

    /// Pages from the camera, which a person may call a bill or a letter.
    func scan(pages: Int, _ photo: @escaping (Int) -> UIImage) {
        reads("Reading the paper") { [self] in
            var all: [Data] = []
            for i in 0..<pages { if let d = photo(i).jpegData(compressionQuality: 0.9) { all.append(d) }; await Task.yield() }
            try await scan(photos: all)
        }
    }
    func scan(_ photos: [Data]) { reads("Reading the paper") { [self] in try await scan(photos: photos) } }
    func scan(_ pdf: Data) { reads("Reading the paper") { [self] in try await take(pdf) } }
    private func scan(photos: [Data]) async throws {
        guard let pdf = await BillEye.pages(photos) else { hint = "The photos could not be read. Try again."; return }
        try await take(pdf)
    }
    /// What waits beside the text box as one paper, so that nobody has to ask for the card in words.
    func readDraft() {
        guard scanning == nil, !busy else { return }
        let photos = shared ?? photos, files = files.take()
        shared = nil; self.photos = []; self.turned = nil
        reads("Reading the paper") { [self] in
            let pdf = await BillEye.joined((photos.isEmpty ? [] : [BillEye.pages(photos)]) + files.map(\.pdf))
            if let pdf, !temporary { store.privates.copied(photos + files.compactMap(\.pdf), pdf) }
            let rest = files.filter { $0.pdf == nil }
            try await take(pdf, and: Paper(pages: rest.flatMap(\.text.parts).map { $0.components(separatedBy: .newlines) }, codes: rest.flatMap(\.codes)))
        }
    }
    func reads(_ line: String, _ work: @escaping () async throws -> Void) {
        guard scanning == nil else { return }
        hint = nil; scanning = line
        scan = Task {
            do { try await work() } catch is CancellationError {} catch { hint = (error as? ToolFault)?.errorDescription ?? LetterSay.nothing }
            scanning = nil
        }
    }
    func look(_ pdf: Data?) async throws -> Paper {
        guard let pdf else { return Paper() }
        let line = scanning ?? "Reading the paper", paper = try await BillEye.read(pdf, eye: app.pageEye()) { page, of in if of > 1 { await MainActor.run { self.scanning = "\(line), page \(page) of \(of)" } } }
        try Task.checkCancellation()
        return paper
    }
    /// A paper that nobody named. The rules decide where they can: with a payment code, or with everything that a transfer needs in words, it is
    /// a bill, and nothing is sent. Anything else is read as a letter, and when money is all that one wants the bill takes over.
    private func take(_ pdf: Data?, and more: Paper = Paper()) async throws {
        let paper = try await look(pdf) + more, b = paper.bill(today: Self.today())
        func bill() async { keepInYours(put(await finish(b, paper.lines, pdf)), pdf, paper.lines) }
        if b.kind == .several || b.kind != .nothing && !paper.codes.isEmpty || b.kind == .pay && b.hasDestination && [b.payee, b.amount, b.reference].allSatisfy({ $0.value != nil }) { return await bill() }
        switch try await letter(paper, pdf, here: false) {
        case .note(let n) where n.letter.onlyPay && b.kind == .pay && b.hasDestination && !n.letter.asked.isEmpty && n.letter.asked.allSatisfy({ $0.sure && !$0.value.isEmpty }) && n.letter.todo.allSatisfy({ $0.label != "pay" || $0.doubt != .missing }): store.removeMedia(n.media); await bill()
        case .note(let n): put(n)
        case .no(let why): if b.kind == .nothing { hint = [LetterSay.noServer, LetterSay.notSetUp].contains(why) ? "\(LetterSay.noBill) \(why)" : why } else { await bill() }
        }
    }
    /// The card of the bill that a letter holds.
    func pay(_ e: Entry) {
        guard let n = e.letter else { return }
        if n.letter.asked.contains(where: { !$0.sure }) { hint = "Confirm the amount first."; return }
        let confirmed = n.letter.confirmed
        // Two sums are asked for and one bill pays one of them, so the person looks at the one that the card has.
        let open = confirmed == nil && n.letter.asked.count > 1
        let pdf = n.files.first.flatMap(store.data)
        reads("Reading the bill") { [self] in
            // Codes that came without a file were read before, and those of a file are read again.
            let paper = try await pdf == nil ? Paper(pages: words(of: n)?.parts.map { $0.components(separatedBy: .newlines) } ?? [], codes: n.codes) : look(pdf)
            var b = paper.bill(today: Self.today())
            if let confirmed { b = b.confirming(confirmed) } else if open, b.kind == .pay, b.amount.value != nil { b.setAmount(b.amount.value, mark: .compare) }
            if b.kind == .nothing { hint = paper.poor ? LetterSay.poor : Self.noBill } else { b = await finish(b, paper.lines, pdf); b.medical = n.medical; _ = put(b) }
        }
    }
    /// The card of a bill of Your bills, read again from its paper as a scan reads it, for Pay on its case. It is in the folder already.
    /// `said` is what the person said on its page, and `medical` is for one whose paper asks there.
    func payFrom(_ file: Data?, kind: String, words: String, said: BillsPage.Said = .init(), medical: Bool = false) {
        reads("Reading the bill") { [self] in
            var pdf = file
            if let file, kind != PaperFile.pdf {
                pdf = await BillEye.pages([file])
                if let pdf, !temporary { store.privates.copied([file], pdf) }
            }
            let paper = try await pdf == nil ? Paper(pages: [words.components(separatedBy: .newlines)]) : look(pdf)
            var b = paper.bill(today: Self.today())
            if b.kind != .nothing || said.typed?.account.value != nil { b = b.with(said) }
            guard b.kind != .nothing else { hint = paper.poor ? LetterSay.poor : Self.noBill; return }
            var made = await finish(b, paper.lines, pdf)
            made.keepDone = true; made.keptIn = said.folder; made.keptPaper = said.paper; made.medical = medical
            _ = put(made)
        }
    }
    /// A bill to pay goes into Your bills by itself once there is one, and its card says so. See `BillsKeep`.
    private func keepInYours(_ e: Entry, _ pdf: Data?, _ lines: [String]) {
        guard let f = app.folders.bills, let b = e.bill, BillsKeep.keeps(b, temporary: temporary, yours: true) else { return }
        keepIn(e, f, pdf, lines)
    }
    private func keepIn(_ e: Entry, _ f: Folder, _ pdf: Data?, _ lines: [String]) {
        guard let b = e.bill else { return }
        do {
            let paper = try app.folders.keepBill(f, pdf, text: lines.joined(separator: "\n"), name: b.payee.value.map(BillWords.paper) ?? "")
            change(e) { $0.keptIn = f.id; $0.keptPaper = paper }
        } catch { hint = app.told(error, "The bill could not be kept in Your bills.") }
    }
    /// **Not a bill** on the card: it has nothing to pay, and neither has its bill in Your bills.
    func notBill(_ e: Entry) {
        guard let b = e.bill else { return }
        let next = app.folders.work.noBill(b)
        change(e) { $0 = next }
        settled(next)
    }
    /// Undo of that, and of what was said on the page of the bill. A paper that is gone from Your bills meanwhile goes in again.
    func billAgain(_ e: Entry) async {
        guard let b = e.bill else { return }
        let next = await app.folders.work.billBack(b)
        change(e) { $0 = next }
        if b.none == true { keepInYours(e, next.original.flatMap(store.data), []) }
        settled(next)
    }
    private func settled(_ b: Bill) {
        app.folders.settleCards(); PlannedNotices.soon()
        if let f = b.keptIn.flatMap(app.store.folder) { app.folders.word(f) { _ in } }
    }
    /// Undo: the paper leaves Your bills again, and the card stays out of it. It is still a bill to pay.
    func keptOut(_ e: Entry) {
        guard let b = e.bill else { return }
        let there = app.folders.work.billShelf().of(b)
        if let id = b.keptIn, let paper = b.keptPaper, let f = app.store.folder(id) { app.folders.word(f) { $0.decide(f, paper, belongs: false) } }
        // Once its bill is gone from there, the card alone knows that it is paid.
        change(e) { $0 = BillsKeep.out($0); if there.say == .paid, $0.paid == nil { $0.paid = there.bill?.paid.map { Moment($0, 720).date(.current) } ?? .now } }
    }
    /// Starts Your bills from a card, with this bill in it.
    func startBills(_ e: Entry) {
        let f = app.folders.work.startBills()
        keepIn(e, f, e.bill?.original.flatMap(store.data), [])
    }
    /// Asks for what the rules left open, and cuts out the places that a person has to compare.
    private func finish(_ bill: Bill, _ lines: [String], _ pdf: Data?) async -> Bill {
        var b = bill
        b.medical = false
        await ask(&b, lines)
        guard let pdf else { return b }
        b.original = try? store.keep(PdfMetadata.strip(pdf, keepTitle: false), as: "pdf")
        await cut(&b, pdf)
        return b
    }
    private func cut(_ b: inout Bill, _ pdf: Data) async {
        let fields: [(String, WritableKeyPath<Bill, Bill.Field>)] = [("payee", \.payee), ("account", \.account), ("amount", \.amount), ("reference", \.reference)]
        let want = fields.compactMap { n, at in b[keyPath: at].mark == .compare ? b[keyPath: at].value.map { (n, $0) } : nil }
        let cuts = await BillEye.cuts(pdf, Dictionary(uniqueKeysWithValues: want))
        for (n, at) in fields { if let d = cuts[n] {
            if !temporary { store.privates.copied(PrivatePapers.key(pdf), PrivatePapers.key(d)) }
            b[keyPath: at].cut = try? store.keep(d, as: "jpg")
        } }
    }
    private func ask(_ b: inout Bill, _ lines: [String]) async {
        let open = BillAsk.open(b, lines, today: Self.today())
        guard b.kind == .pay, !open.isEmpty else { return }
        guard app.ready else { b.unread = BillAsk.needs(b); return }
        scanning = "Asking your server about the bill"
        let model = app.list?.helper ?? app.model(.chat)
        let said = model.isEmpty ? nil : await app.server.ask(model, BillAsk.system(open), BillAsk.words(lines), session: "bill", seconds: 60)
        let coded = b.code != nil, blank = b.amount.value == nil
        b.add(BillRead.kept(BillAsk.answer(said ?? ""), lines, today: Self.today()).filter { !coded || $0.key == "due" })
        if blank, let v = b.amount.value, let either = BillRead.either(lines, v) { b.setAmount(either[0], mark: .compare); b.sums = either }
        b.unread = said?.isEmpty != false && BillAsk.needs(b)
    }
    /// What `bill_read` does: reads a file or photo of this chat, or this chat's newest letter or bill card, and shows its card after the answer.
    func bill(in name: String) async -> String {
        defer { scanning = nil }
        var b: Bill?, poor = false
        func says(_ b: Bill) -> String { "The card of the bill is shown below your answer. Say so in one short sentence, without its details. Only the user can pay, in their bank app." }
        func none() -> String { (poor ? "The phone could not read the picture well, so no words were used. " : "No payment details were found. ") + "Tell the user to photograph the bill again, or to attach the PDF." }
        if !name.isBlank, let f = (chat?.files ?? []).last(where: { $0.name.localizedCaseInsensitiveContains(name) }) {
            let lines = (f.text?.parts ?? []).flatMap { $0.components(separatedBy: .newlines) }
            b = await finish(BillRead.read([lines], codes: f.codes, today: Self.today()), lines, nil)
        } else {
            let typed: (String) -> Bool = { let a = BillRead.accounts($0); return !a.good.isEmpty || !a.bad.isEmpty }
            for source in paperSources(typed: typed) {
                do {
                    let (paper, pdf) = try await source.load()
                    var read = paper.bill(today: Self.today())
                    poor = poor || paper.poor
                    if let confirmed = source.confirmed { read = read.confirming(confirmed, compare: source.compare) }
                    else if source.compare || source.letter, read.kind == .pay, read.amount.value != nil { read.setAmount(read.amount.value, mark: .compare) }
                    guard read.kind != .nothing else { continue }
                    b = await finish(read, paper.lines, pdf)
                    b?.medical = source.medical
                    break
                } catch { continue }
            }
        }
        guard let b, b.kind != .nothing else { return none() }
        readBills.append(b)
        talking?.rich.billReady(b, stepId: steps.last(where: { $0.tool == "bill_read" })?.id, turn: richTurn)
        return says(b)
    }
    /// Looks for a payment code in what was shared. One makes the card at once, in the place of the draft, and nothing is sent.
    func look(for shared: [Data], pdfs: [(name: String, data: Data)]) {
        guard scan == nil || scanning == nil else { return }
        scan = Task {
            let photos = shared.isEmpty ? nil : await BillEye.pages(shared)
            for (name, pdf) in [photos.map { ("", $0) }].compactMap(\.self) + pdfs.map({ ($0.name, $0.data) }) {
                guard !(await BillEye.codes(of: pdf)).isEmpty, !Task.isCancelled else { continue }
                if name.isEmpty { self.photos.removeAll(where: shared.contains); hint = nil } else { files.leave([name]) }
                scanning = "Reading the paper"
                self.shared = nil
                try? await take(pdf)
                scanning = nil
                // One card. Whatever else was shared stays in the draft.
                return
            }
        }
    }
    /// Asks the server again, when it could not be reached.
    func again(_ e: Entry) {
        guard let file = e.bill?.original, let pdf = store.data(file) else { return }
        reads("Reading the bill") { [self] in
            let old = e.bill
            let got = try await look(pdf)
            var b = got.bill(today: Self.today())
            if let old, let a = old.amount.value {
                b = b.confirming(old.currency.isEmpty ? a : "\(a) \(old.currency)", compare: !old.matched && old.amount.mark == .compare)
            }
            await ask(&b, got.lines)
            await cut(&b, pdf)
            let oldFiles = (old?.files ?? []).filter { $0 != file }
            b.original = file; b.medical = old?.medical
            change(e) { $0 = b }
            store.removeMedia(oldFiles)
        }
    }

    func change(_ e: Entry, _ f: (inout Bill) -> Void) {
        guard e.modelContext != nil, !e.isDeleted, var b = e.bill else { return }
        f(&b); e.bill = b
        try? store.context.save()
    }
    /// What the person typed from the bill. From here on the code is one of the app.
    func typed(_ e: Entry, _ new: BillTyped) {
        change(e) { b in
            func put(_ f: inout Bill.Field, _ v: String?) { if v != f.value { f = .init(v, .typed) } else if f.mark == .compare { f.mark = .typed } }
            put(&b.payee, new.payee); if !new.account.isEmpty { put(&b.account, new.account) } else if b.scheme == nil { b.account = .init() }
            if new.amount != b.amount.value { b.setAmount(new.amount, mark: new.amount == nil ? .missing : .typed) } else if b.amount.mark == .compare { b.setAmount(new.amount, mark: .typed) }
            put(&b.reference, new.reference); put(&b.due, new.due)
            put(&b.particulars, new.particulars); put(&b.codeField, new.code); put(&b.biller, new.biller)
            if b.account.mark == .typed { b.abroad = nil }
            b.accounts = []; b.wrong = []; b.differs = []; b.unread = false; b.kind = .pay
            // They typed the currency that the card shows.
            if b.code != nil, PaymentPicture.kept(b) == nil { b.code = nil }
            b.codeBefore = nil
        }
    }
    /// Which of two that do not agree is right, and that is what the bill pays. A sum confirmed on a letter may stand on the card instead of the sum of the code.
    func settle(_ e: Entry, _ d: Bill.Differ, print: Bool) { change(e) { $0.settle(d, print: print) } }
    // MARK: After the bank

    /// It went to the bank app, Photos or another phone. What came of it only the person knows, so "Not yet" takes the account back too.
    func handed(_ e: Entry) { change(e) { $0.left = .now; $0.used = true } }
    func paid(_ e: Entry) {
        if !temporary { app.folders.paid(e); return }
        BillBell.drop(e.id); change(e) { $0.paid = .now; $0.left = nil; $0.reminder = nil; $0.used = true }
    }
    /// Saves the payee and this account for next time.
    func keepPayee(_ e: Entry) { change(e) { $0.keep = .kept; $0.forgotten = false } }
    /// Keeps nothing and does not ask again on this card.
    func notNowPayee(_ e: Entry) { change(e) { $0.keep = .skipped } }
    func unpaid(_ e: Entry) { if temporary { notYet(e) } else { app.folders.unpaid(e) } }
    /// It went to the bank app and was not paid there.
    func notYet(_ e: Entry) { change(e) { $0.paid = nil; $0.left = nil; $0.used = false } }
    /// False when iOS does not let Caboose tell anybody.
    func remind(_ e: Entry) async -> Bool {
        guard let b = e.bill, !temporary else { return false }
        let at = BillBell.day(b.due.value)
        await Bell.ask()
        guard await Bell.may() else { return false }
        change(e) { $0.reminder = at }
        // It comes with the other notices, within the room that iOS has.
        PlannedNotices.soon()
        return true
    }
    func forgetReminder(_ e: Entry) { BillBell.drop(e.id); change(e) { $0.reminder = nil } }

    /// The person said which of the two sums it is.
    func pick(_ e: Entry, sum: String) { change(e) { $0.setAmount(sum, mark: .printed) } }
    /// The person said which currency the bill is in, blank for one that is not in the list.
    func pick(_ e: Entry, coin: String) { change(e) { $0.setAmount($0.amount.value, currency: coin, mark: $0.amount.mark) } }
    func pick(_ e: Entry, account: String) { change(e) { $0.account = .init(account, .sum); $0.accounts = [] } }
    /// One of several codes.
    func pick(_ e: Entry, _ p: Payment) { change(e) { $0.pick(p) } }
}

/// What the form holds when everything in it passes the rules.
struct BillTyped: Equatable { var payee = "", account = "", amount: String?, reference: String?, due: String?; var particulars: String? = nil, code: String? = nil, biller: String? = nil
    /// The number that gets the money, or nil when it breaks its rule. A UPI ID is a name and a bank with one @ between them.
    static func account(_ s: String, scheme: String?) -> String? {
        guard scheme == "upi" else { return BillCheck.account(s) ?? BillCheck.nzAccount(s) }
        let id = s.trimmingCharacters(in: .whitespacesAndNewlines), parts = id.split(separator: "@", omittingEmptySubsequences: false)
        return parts.count == 2 && parts.allSatisfy { !$0.isEmpty } && !id.contains(where: \.isWhitespace) ? id : nil
    }
}
