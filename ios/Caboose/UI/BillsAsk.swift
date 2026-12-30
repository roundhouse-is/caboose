import SwiftUI

/// "Are these bills?": one card for each sender whose mails may be bills. An answer stays on the page with its Undo.
struct MaybePage: View {
    let folder: Folder, view: BillsView, state: FolderState
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @State private var asked: [BillsPage.Maybe] = []
    @State private var answers: [String: Answer] = [:]
    @Environment(\.scenePhase) private var phase
    private struct Answer { let yes: Bool, undo: FolderWork.Answered }
    private var today: Day { Day(.now, .current) }

    var body: some View {
        let open = asked.filter { a in answers[a.sender] != nil || view.maybes.contains { $0.sender == a.sender } }
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                if open.contains(where: { answers[$0.sender] == nil }) { Text("Tap a mail to read it first.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                if open.isEmpty { Text("Nothing to ask any more.").voice(.body).fixedSize(horizontal: false, vertical: true) }
                ForEach(open) { m in if let a = answers[m.sender] { said(m, a) } else { question(m) } }
            }
            .padding(20).frame(maxWidth: .infinity, alignment: .leading)
        }
        .groundedFlush().navigationTitle("Are these bills?").toolbarTitleDisplayMode(.inline)
        .onChange(of: view.maybes, initial: true) { for m in view.maybes where !asked.contains(where: { $0.sender == m.sender }) { asked.append(m) } }
    }

    private func question(_ m: BillsPage.Maybe) -> some View {
        // A mail of a medical bill shows no subject while the lock is shut.
        let mail = m.mails[0], medical = view.medical, hidden = !medical.isEmpty && app.lock.hides(medical, away: phase == .background)[mail.id] != nil
        return VStack(alignment: .leading, spacing: 8) {
            Button { router.path.append(.mail(FolderPlace(folder: folder.id, mail: mail.id, locked: medical[mail.id] != nil))) } label: {
                VStack(alignment: .leading, spacing: 3) {
                    Text(m.name).voice(.strong).fixedSize(horizontal: false, vertical: true)
                    if !hidden { Text(mail.subject.isBlank ? "No subject" : MailText.header(mail.subject)).voice(.body).lineLimit(3) }
                    Text(BillWords.days(BillsPage.came(m, state.zone, today))).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    Text(BillWords.glue(BillsPage.names(mail))).voice(.body).fixedSize(horizontal: false, vertical: true)
                }
                .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading).contentShape(.rect)
            }
            .buttonStyle(.plain).accessibilityElement(children: .combine).accessibilityHint("Opens the mail")
            ActionPair { Button("Not a bill") { answer(m, false) }.buttonStyle(OutlineButton()).accessibilityLabel("Not a bill: \(m.name)") } main: {
                Button("It is a bill") { answer(m, true) }.buttonStyle(OutlineButton()).accessibilityLabel("It is a bill: \(m.name)")
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
    }
    private func said(_ m: BillsPage.Maybe, _ a: Answer) -> some View {
        let w = a.yes ? BillsPage.saidYes(m) : BillsPage.saidNo(m), ids = Set(m.mails.map(\.id))
        // The bill is there once the server read the mail. What it could not find is asked right here.
        let bill = view.cases.first { c in BillsPage.asks(c) && c.papers.contains { p in ids.contains(p.mail) || state.mails.first { $0.id == p.mail }?.part.map(ids.contains) == true } }
        return VStack(alignment: .leading, spacing: 4) {
            Text(w.title).voice(.strong).fixedSize(horizontal: false, vertical: true)
            Text(BillWords.glue(w.line)).voice(.body).fixedSize(horizontal: false, vertical: true)
            Wrap {
                Button("Undo") { undo(m) }.buttonStyle(WordButton(color: Ink.text)).accessibilityLabel("Undo: \(w.title)").padding(.trailing, 12)
                if a.yes, let bill {
                    Button(add(bill.info)) { router.path.append(.bill(BillPlace(folder: folder.id, step: bill.id))) }.buttonStyle(WordButton(color: Ink.text))
                }
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(fill: Ink.raised)
    }
    private func add(_ i: FolderBill.Info) -> String { switch BillsPage.ask(i) { case .sum: "Add the amount"; case .day: "Add the day"; case .sent, .pay, .account: "Have a look" } }
    private func answer(_ m: BillsPage.Maybe, _ yes: Bool) {
        let undo = app.folders.word(folder) { $0.answerBills(folder, Set(m.mails.map(\.id)), bill: yes) }
        answers[m.sender] = Answer(yes: yes, undo: undo)
        AccessibilityNotification.Announcement(yes ? BillsPage.saidYes(m).title : BillsPage.saidNo(m).title).post()
        #if DEBUG
        if yes, Debug.seedsBillsPage { return Debug.billRead(app, folder, m.mails[0]) }
        #endif
        if yes { app.folders.look(folder.id, asked: true) }
    }
    private func undo(_ m: BillsPage.Maybe) {
        guard let a = answers.removeValue(forKey: m.sender) else { return }
        Task { await app.folders.act(folder) { await $0.undoAnswer(folder, a.undo) } }
    }
}

/// The box for a sum of money, `said` is what it asks for. `after` stands behind it: the currency.
struct SumField<After: View>: View {
    @Binding var sum: String
    let said: String
    var typing: FocusState<Bool>.Binding
    @ViewBuilder let after: After
    var body: some View {
        HStack(spacing: 8) {
            TextField("", text: $sum).voice(.title).keyboardType(.decimalPad).focused(typing).accessibilityLabel(said)
                .onChange(of: sum) { sum = String(sum.filter { $0.isNumber || $0 == "." || $0 == "," }.prefix(12)) }
            after
        }
        .padding(14).frame(minHeight: 56).card(Ink.text)
    }
}

/// The one thing of a bill that could not be read or is in doubt, beside its paper: whether the person sent it, whether it has to be paid, the account, the total, or the day to pay by.
struct MissingPart: View {
    let folder: Folder, bill: BillCase, cases: [BillCase], state: FolderState, today: Day
    /// The rows under the lock, see `PrivatePapers`.
    let covered: Set<Int>
    let paper: (FolderMail) -> Void, mail: (FolderMail) -> Void
    /// Tells what was kept, with the way back.
    let say: (String, @escaping () -> Void) -> Void
    /// Closes the page of a bill that is none any more, and tells what was kept where the person lands.
    let leave: ([FolderEntry], String) -> Void
    /// Scrolls the page to its part of that name.
    let show: (String) -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    @State private var total = ""
    @State private var currency = ""
    @State private var picking = false
    @State private var day = Date.now
    @FocusState private var typing: Bool

    private static let field = "total", actions = "actions"
    private var ok: Bool { BillMail.typedAmount(total).flatMap(BillTotals.cents).map { $0 > 0 } == true && currency.count == 3 }

    var body: some View {
        let m = bill.current.flatMap { p in state.mails.first { $0.id == p.mail } }
        if let m {
            Covered(covered: PaperLock.page([m.id], covered, shut: true).unlock) {
                VStack(alignment: .leading, spacing: 8) {
                    Button { if m.isPaper { paper(m) } else { mail(m) } } label: { MissingPaper(mail: m) }
                        .buttonStyle(.plain).accessibilityElement(children: .ignore).accessibilityLabel(m.isPaper ? "The paper of \(bill.name)" : "The mail of \(bill.name)").accessibilityAddTraits(.isButton)
                    Text(m.isPaper ? "Tap the paper to see it large." : "Tap the mail to read it.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                }
            } shut: { Panel { UnlockRow(title: "Unlock to see the paper") } }
        }
        let ask = BillsPage.ask(bill.info)
        if ask == .sent {
            // Who is billed by a medical paper is under the lock with it.
            let shut = app.hides(BillCases.hidden(bill, covered)), told = { var i = bill.info; if shut { i.billedTo = "" }; return i }()
            VStack(alignment: .leading, spacing: 8) {
                Text(BillsPage.question(bill.info)).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
                Text(BillWords.glue(BillSide.line(told))).voice(.body).fixedSize(horizontal: false, vertical: true)
            }
            // Nobody knows which one is likely, so none stands out.
            ActionPair { Button("No, I have to pay it") { sent(false) }.buttonStyle(OutlineButton()) } main: { Button("Yes, I sent it") { sent(true) }.buttonStyle(OutlineButton()) }
        } else if ask == .pay || ask == .account {
            VStack(alignment: .leading, spacing: 8) {
                Text(BillsPage.question(bill.info)).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
                Text(BillsPage.checkWhy(bill.info)).voice(.body).fixedSize(horizontal: false, vertical: true)
            }
            if ask == .account {
                let both = FolderBill.accounts(m?.text ?? "", m.map(FolderBill.codes) ?? []), print = both?.print ?? bill.info.account
                Panel {
                    GoRow(title: PaymentPicture.spaced(print), line: "In print") { right(print) }.inPanel()
                    if let code = both?.code { Rule(); GoRow(title: PaymentPicture.spaced(code), line: "In the code") { right(code) }.inPanel() }
                }
                Button("Later") { dismiss() }.buttonStyle(OutlineButton())
            } else {
                ActionPair {
                    if bill.info.why == Bill.Kind.collected.rawValue { Button("It is taken by itself") { fill("Taken by itself", counts: true) { $0.fillBill(folder, step: bill.id, taken: true) } }.buttonStyle(OutlineButton()) }
                    else if bill.info.why == FolderBill.paid { Button("It is paid", action: paid).buttonStyle(OutlineButton()) }
                    else { Button("Nothing to pay") { fill("Nothing to pay", counts: true) { $0.fillBill(folder, step: bill.id, nothing: true) } }.buttonStyle(OutlineButton()) }
                } main: { Button("I have to pay it") { fill("It is a bill to pay") { $0.fillBill(folder, step: bill.id, owed: true) } }.buttonStyle(MainButton()) }
            }
        } else if ask == .sum {
            VStack(alignment: .leading, spacing: 8) {
                Text(BillsPage.question(bill.info)).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
                if bill.info.check { Text(BillsPage.checkWhy(bill.info)).voice(.body).fixedSize(horizontal: false, vertical: true) }
                SumField(sum: $total, said: "The total", typing: $typing) {
                    if bill.info.currency.isEmpty || bill.info.why == FolderBill.currency {
                        TextField("", text: $currency).voice(.title).textInputAutocapitalization(.characters).autocorrectionDisabled().frame(width: type.isAccessibilitySize ? 110 : 64).accessibilityLabel("The currency, three letters")
                            .onChange(of: currency) { currency = String(currency.filter(\.isLetter).prefix(3)).uppercased() }
                    } else { Text(currency).voice(.title).fixedSize() }
                }
                .padding(.bottom, 4).id(Self.field)
                if let d = bill.due { Text(BillWords.days("\(bill.info.typed.contains(FolderBill.day) ? "You typed the day" : "Read from the paper"): pay by \(FolderBill.day(d, today)).")).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            }
            .onAppear {
                // The money of most bills, when the paper names none.
                let most = Dictionary(grouping: cases.map(\.info.currency).filter { !$0.isEmpty }, by: \.self).max { ($0.value.count, $1.key) < ($1.value.count, $0.key) }?.key
                total = bill.current?.info.amount ?? bill.info.amount; currency = bill.info.currency.isEmpty ? most ?? Locale.current.currency?.identifier ?? "EUR" : bill.info.currency
            }
            // Once the page stands: the button on the keys is only there when the page has it before the keys come.
            .task { typing = true }
            // iOS brings the line that is typed over the keys, and what is under it stays behind them: the buttons, and at the largest text the rest of the field.
            .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardDidShowNotification)) { _ in if typing { withAnimation { show(type.isAccessibilitySize ? Self.field : Self.actions) } } }
            ActionPair { Button("Later") { dismiss() }.buttonStyle(OutlineButton()) } main: {
                Button("Save", action: save).buttonStyle(MainButton()).disabled(!ok)
            }
            .padding(.bottom, 8).id(Self.actions)
            // At the largest text the button is under the keys, so one stands on them.
            .toolbar { if type.isAccessibilitySize { ToolbarItemGroup(placement: .keyboard) { Spacer(); Button("Save", action: save).font(.title2.weight(.semibold)).disabled(!ok) } } }
        } else {
            VStack(alignment: .leading, spacing: 8) {
                Text(BillsPage.question(bill.info)).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
                Text(m?.isPaper == false ? "The mail names no day." : "The paper names no day.").voice(.body).fixedSize(horizontal: false, vertical: true)
            }
            ActionPair { Button("There is no day") { fill("No day to pay by", counts: true) { $0.fillBill(folder, step: bill.id, noDay: true) } }.buttonStyle(OutlineButton()) } main: { Button("Pick a day") { picking = true }.buttonStyle(MainButton()) }
            Text("Without a day it stands last under To pay next, and nothing reminds you.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                .sheetUnderLock(isPresented: $picking) {
                    SheetPage(title: "Pay by") {
                        DatePicker("Pay by", selection: $day, displayedComponents: .date).datePickerStyle(.graphical).tint(Ink.button).labelsHidden()
                        Button("Save") { picking = false; let d = Day(day, .current); fill("Pay by \(FolderBill.day(d, today))") { $0.fillBill(folder, step: bill.id, day: d) } }.buttonStyle(MainButton())
                    }
                }
        }
    }
    private func paid() {
        let ids = app.folders.word(folder) { $0.oldPaid(folder, [bill.id]) }
        if !ids.isEmpty { say(BillsPage.didPay([bill.name])) { app.folders.word(folder) { $0.untell(folder, ids) } } }
    }
    /// After a no the page stays and asks what else is in doubt.
    private func sent(_ yes: Bool) {
        Task {
            let old = await app.folders.act(folder) { await $0.sentBill(folder, bill.id, sent: yes) }
            guard !old.isEmpty else { return }
            if yes { return leave(old, BillsPage.did(bill.name, receipt("Kept under Invoices you sent"))) }
            say(BillsPage.did(bill.name, "It is a bill to pay")) { Task { await app.folders.act(folder) { await $0.undo(folder, entries: old) } } }
        }
    }
    private func right(_ account: String) { fill("Account saved") { $0.fillBill(folder, step: bill.id, account: account) } }
    private func save() { typing = false; fill("\(BillTotals.shown(BillMail.typedAmount(total) ?? total, currency)) saved") { $0.fillBill(folder, step: bill.id, amount: total, currency: currency) } }
    /// The receipt of an answer that may count for the other bills of the company too.
    private func receipt(_ said: String) -> String { BillVendor.receipt(said, app.folders.work.others(folder, bill.id), FolderBill.who(bill.info.payee)) }
    private func fill(_ said: String, counts: Bool = false, _ word: (FolderWork) -> FolderEntry?) {
        guard let old = app.folders.word(folder, word) else { return }
        say(BillsPage.did(bill.name, counts ? receipt(said) : said)) { Task { await app.folders.act(folder) { await $0.undo(folder, entries: [old]) } } }
    }
}

/// The invoices that the person sent: nothing on them is to pay. Each one opens its paper, and can go back to the bills.
struct SentRows: View {
    let folder: Folder, sent: [BillsPage.Sent]
    /// The rows under the lock, see `PrivatePapers`.
    let covered: Set<Int>
    let open: (Int) -> Void
    let say: (String, @escaping () -> Void) -> Void
    @Environment(AppModel.self) private var app
    @State private var shown = BillsPage.more
    var body: some View {
        Text(sent.isEmpty ? "Nothing here any more." : "Others pay these to you, so there is nothing to pay.").voice(.body).fixedSize(horizontal: false, vertical: true).padding(.vertical, 8).plainRow().listRowSeparator(.hidden)
        ForEach(sent.prefix(shown)) { one in
            let s = app.hides(one.hidden(covered)) ? one.shut : one, named = s.name != BillSide.nameless
            VStack(alignment: .leading, spacing: 8) {
                MoneyRow(name: s.name, amount: s.amount, line: s.line, lamp: .off, spoken: [named ? "Invoice to \(s.name)" : s.name, s.amount, s.line].filter { !$0.isEmpty }.joined(separator: ". ") + ".") { open(s.mail) }
                if folder.state == .kept {
                    Button("This is a bill I have to pay") { back(s) }.buttonStyle(OutlineButton()).accessibilityLabel("\(named ? "The invoice to \(s.name)" : "This invoice") is a bill I have to pay")
                }
            }
            .padding(.vertical, 8).plainRow().listRowSeparator(.visible)
        }
        if sent.count > shown { GoRow(title: "\(sent.count - shown) more") { shown += BillsPage.more }.plainRow() }
    }
    private func back(_ s: BillsPage.Sent) {
        Task {
            let old = await app.folders.act(folder) { await $0.sentBill(folder, s.id, sent: false) }
            if !old.isEmpty { say(BillsPage.did(s.name, "It is a bill to pay")) { Task { await app.folders.act(folder) { await $0.undo(folder, entries: old) } } } }
        }
    }
}

/// The top of a paper, wide enough to be recognised, or the first words of a mail.
private struct MissingPaper: View {
    let mail: FolderMail
    @Environment(AppModel.self) private var app
    @Environment(\.displayScale) private var scale
    @Environment(\.dynamicTypeSize) private var type
    @State private var picture: UIImage?
    var body: some View {
        // So high that the question and its two buttons stand above the keys.
        let high: CGFloat = type.isAccessibilitySize ? 130 : 140
        Group {
            if let file = mail.file {
                ZStack(alignment: .top) {
                    Color.white
                    if let picture { Image(uiImage: picture).resizable().aspectRatio(contentMode: .fill) } else { Image(systemName: "doc.text").font(.title).foregroundStyle(.gray).frame(height: high) }
                }
                .frame(maxWidth: .infinity).frame(height: high, alignment: .top).clipShape(.rect(cornerRadius: 14)).overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(Ink.edge, lineWidth: 2) }
                .task(id: file.name) { picture = await PaperMarks.picture(FolderFiles.url(app.store, file), file, CGSize(width: 353, height: high), scale: scale)?.image }
            } else {
                VStack(alignment: .leading, spacing: 4) {
                    Text(mail.subject.isBlank ? "No subject" : MailText.header(mail.subject)).voice(.strong).fixedSize(horizontal: false, vertical: true)
                    Text(mail.text.split(separator: "\n").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }.prefix(5).joined(separator: "\n")).voice(.body).lineLimit(6)
                }
                .multilineTextAlignment(.leading).padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
            }
        }
        .contentShape(.rect)
    }
}

/// The mails and papers that were read and gave no bill, as far as they are kept: nothing is kept of a mail that was left out.
struct NoBillPage: View {
    let folder: Folder, view: BillsView, state: FolderState
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.scenePhase) private var phase
    @State private var back: Back?
    @State private var about: FolderMail?
    @State private var ticket: FolderMail?
    private struct Back: Identifiable { let id = UUID(), said: String, undo: (() -> Void)? }
    private var today: Day { Day(.now, .current) }

    var body: some View {
        let none = BillsPage.noBill(state), said = BillVendor.nothing(state.mails, state.given), medical = view.medical, locked = medical.isEmpty ? [:] : app.lock.hides(medical, away: phase == .background)
        VStack(spacing: 0) {
            List {
                    if !none.isEmpty {
                        Listed(all: none, most: BillsPage.more) { m in
                            let name = locked[m.id]
                            row(name ?? who(m), name == nil ? m.subject : "Unlock to read it", day(m.at) + (name == nil ? said[m.id].flatMap(FolderBill.of).map { ". " + BillVendor.none($0) } ?? "" : "")) {
                                if name != nil { Task { _ = await app.lock.unlock() } } else if m.isPaper { ticket = m } else { router.path.append(.mail(FolderPlace(folder: folder.id, mail: m.id, locked: medical[m.id] != nil))) }
                            }
                            .swipeActions { if folder.state == .kept { Button("More") { about = m }.tint(Ink.button) } }
                            .contextMenu { if folder.state == .kept { ForEach(choices(m)) { c in Button(c.label, action: c.act) } } }
                            .accessibilityAction(named: "More") { about = m }
                        }
                    }
                    else { Text("Nothing here any more.").voice(.body).plainRow().listRowSeparator(.hidden) }
            }
            .listStyle(.plain).scrollContentBackground(.hidden).grounded()
            .passing { if let back { UndoBar(said: back.said, undo: back.undo.map { undo in { undo(); self.back = nil } }, gone: { self.back = nil }) } }
        }
        .task(id: back?.id) { if back != nil, (try? await Task.sleep(for: .seconds(FolderRenameSheet.undoSeconds))) != nil { back = nil } }
        .background { Color.clear.choices(Binding { about != nil } set: { if !$0 { about = nil } }, about.map { locked[$0.id] ?? MailText.header($0.subject) } ?? "") { about.map(choices) ?? [] } }
        .paperOpen($ticket, covered: { view.medical[$0.id] != nil }) { router.path.append(.mail(FolderPlace(folder: folder.id, mail: $0.id, locked: view.medical[$0.id] != nil))) }
        .background(Ink.ground).navigationTitle("Read, but no bill").toolbarTitleDisplayMode(.inline)
    }
    private func day(_ at: Date) -> String { FolderBill.day(Day(at, .current), today) }
    private func who(_ m: FolderMail) -> String { let w = BillMail.cleanWho(m.name, fallback: ""); return w.isEmpty ? "A paper" : w }
    private func row(_ who: String, _ subject: String, _ line: String, _ tap: @escaping () -> Void) -> some View {
        Button(action: tap) {
            VStack(alignment: .leading, spacing: 2) {
                Text(who).voice(.strong).fixedSize(horizontal: false, vertical: true)
                Text(subject.isBlank ? "No subject" : MailText.header(subject)).voice(.body).fixedSize(horizontal: false, vertical: true)
                Text(BillWords.days(line)).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
            .multilineTextAlignment(.leading).padding(.vertical, 6).frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityElement(children: .combine)
    }
    private func choices(_ m: FolderMail) -> [Choice] {
        let said = BillVendor.nothing(state.mails, state.given)[m.id]
        return (said.map { e in [Choice(label: BillVendor.takeBack, detail: FolderBill.of(e).map(BillVendor.returns) ?? "", icon: "arrow.uturn.backward") {
            let old = app.folders.word(folder) { $0.takeBack(folder, e.id) }
            if !old.isEmpty { back = Back(said: BillsPage.did(app.lock.hides(view.medical, away: phase == .background)[m.id] ?? who(m), BillVendor.tookBack)) { Task { await app.folders.act(folder) { await $0.undo(folder, entries: old) } } } }
        }] } ?? []) + [Choice(label: "Read it again", detail: "Your server looks for a bill once more", icon: "arrow.clockwise") {
            let p = m.isPaper ? FolderPapers.speaker(m, folder.mails) : m
            app.folders.work.readAgain(folder.id, p.id)
            app.folders.look(folder.id, asked: true, rests: p.file.map { .file($0.name) } ?? .none)
        }, Choice(label: "Take it out", detail: "It goes from this folder", icon: "minus.circle") {
            let old = app.folders.word(folder) { $0.decide(folder, [m.id], belongs: false) }
            back = Back(said: "Taken out of this folder") { Task { await app.folders.act(folder) { await $0.undo(folder, mails: old) } } }
        }]
    }
}

/// What came of the mails that the person put in, until it is closed.
struct AddedCard: View {
    let folder: Folder, added: BillsPage.Added, locked: [Int: String], say: (String, @escaping () -> Void) -> Void
    @Environment(AppModel.self) private var app
    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(added.title).voice(.strong).accessibilityAddTraits(.isHeader)
            if added.reading > 0 { Text("You can leave this page.").voice(.body) }
            ForEach(added.none) { m in
                let name = locked[m.id] ?? { let s = MailText.header(m.subject); return s.isBlank ? "No subject" : s }()
                Text(added.all > 1 ? "No bill found in \"\(name)\"." : name).voice(.body)
                ActionPair {
                    Button("Take it out") {
                        let old = app.folders.word(folder) { $0.decide(folder, [m.id], belongs: false) }
                        say("Taken out of this folder") { Task { await app.folders.act(folder) { await $0.undo(folder, mails: old) } } }
                    }
                    .buttonStyle(OutlineButton()).accessibilityLabel("Take it out: \(name)")
                } main: {
                    Button("It is a bill") {
                        let was = app.folders.word(folder) { $0.answerBills(folder, [m.id], bill: true) }
                        app.folders.look(folder.id, asked: true)
                        say(BillsPage.did(name, "Read as a bill")) { Task { await app.folders.act(folder) { await $0.undoAnswer(folder, was) } } }
                    }
                    .buttonStyle(OutlineButton()).accessibilityLabel("It is a bill: \(name)")
                }
            }
            if added.reading == 0 { Button("Close") { folder.told.added = []; try? app.store.context.save() }.buttonStyle(WordButton(color: Ink.text)).accessibilityLabel("Close what came of the mails") }
        }
        .fixedSize(horizontal: false, vertical: true).padding(14).frame(maxWidth: .infinity, alignment: .leading).card(added.reading > 0 ? Ink.amber : Ink.line)
        .onChange(of: added.title) { AccessibilityNotification.Announcement(added.title).post() }
    }
}

/// Where to look, for Your bills: each mailbox with what was looked at and found, and the way to a mail that was missed.
struct BillsWhere: View {
    let folder: Folder, view: BillsView, state: FolderState, noBill: () -> Void, missing: () -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        @Bindable var app = app
        let today = Day(.now, .current), since = Day(folder.told.billsSince) ?? BillMail.sinceDate(today: Day(folder.created, .current)), of = BillsPage.boxes(view.cases, state.mails), none = BillsPage.noBill(state).count, mail = view.mail
        SheetPage(title: "Where to look") {
            if mail.boxes.isEmpty { Text("Caboose can look in your mail once a mailbox is connected.").voice(.body).fixedSize(horizontal: false, vertical: true) }
            else {
                MailboxRows(boxes: mail.boxes, on: mail.on, onChange: { id, on in BillsMail.turn(app, folder, id, on) }, showAddress: false,
                            note: { b in !mail.on.contains(b.id) ? "Off" : mail.reach.first { $0.boxId == b.id }.map { BillsPage.box($0, of[b.id] ?? 0, since: since) } ?? "On" }).card()
            }
            Panel {
                VStack(alignment: .leading, spacing: 6) {
                    if type.isAccessibilitySize {
                        VStack(alignment: .leading, spacing: 8) {
                            Text("Resolve new merchants automatically").voice(.body)
                            Toggle("Resolve new merchants automatically", isOn: $app.settings.resolveMerchantsAutomatically).labelsHidden().tint(Ink.green)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .accessibilityElement(children: .combine)
                    } else {
                        Toggle(isOn: $app.settings.resolveMerchantsAutomatically) {
                            Text("Resolve new merchants automatically").voice(.body)
                        }
                        .tint(Ink.green)
                    }
                    Text("Checks your phone first. If a non-delicate bill merchant is still unknown, sends only the bare merchant name and country code to web search once and caches the result. Medical and delicate bills never leave this phone.")
                        .voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .inPanel()
            }
            Panel {
                if none > 0 { GoRow(title: "Read, but no bill", line: BillsPage.mails(none)) { dismiss(); noBill() }.inPanel(); Rule() }
                GoRow(title: BillWords.missing, line: BillWords.missingNote) { dismiss(); missing() }.inPanel()
            }
            if !mail.on.isEmpty { Text("Checked \(BillsPage.checked(folder.checked, .current, today)).").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            Text(FolderWhereToLook.bills).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
        }
    }
}
