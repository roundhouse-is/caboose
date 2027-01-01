import SwiftUI

/// A bill to pay, drawn by the app from what was read and checked on the phone. Caboose never pays: the last step is always in the bank app.
struct BillCard: View {
    let entry: Entry, bill: Bill, chat: ChatModel
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.dynamicTypeSize) private var type
    @State private var sheet: BillSheet?
    @State private var explains = false
    @State private var otherWays = false
    @State private var fault: String?
    @State private var making = false
    @State private var asksReminder = false
    @State private var bellOff = false
    @Environment(\.scenePhase) private var phase
    @State private var copied = false
    @State private var pages: CardPages.Paper?
    @State private var more = false
    @State private var whoPays = false

    private var open: Bool { bill.kind == .pay && !live.closed && !bill.ready && (bill.amber || !bill.keepsOnly) }
    private var edge: Color {
        if !bill.differs.isEmpty { return Ink.red }
        if let ins = activeInsurer {
            if ins.isRefundWaiting { return Ink.blue }
            if ins.unstatedShare || ins.shareCurrencyMismatch { return Ink.amber }
            if ins.insurerPaysAll { return Ink.edge }
        }
        return open ? Ink.amber : Ink.edge
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            head
            VStack(alignment: .leading, spacing: 14) {
                Rows(of: entry) { content }
                if let fault { Text(fault).voice(.small, Ink.redText) }
            }
            .padding([.horizontal, .bottom], 14).padding(.top, 12).frame(maxWidth: .infinity, alignment: .leading)
        }
        .background(Ink.surface).clipShape(.rect(cornerRadius: 14)).overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(edge, lineWidth: 2) }
        .accessibilityElement(children: .contain)
        .sheetUnderLock(item: $sheet, onDismiss: closed, covered: { if case .share(let u) = $0 { app.store.privates.asks(u) || u.lastPathComponent == BillFile.original && app.asks(bill, in: chat.store) } else { false } }, paper: true, when: .closes, content: shown)
        .viewerUnderLock(item: $pages, covered: { app.store.privates.asks($0.url, medical: $0.medical) }) { CardPages(paper: $0) }
        .choices($explains, "Pick your bank app in the next list.", note: "If it is missing, tap Save Image and open the picture in your bank app.", explained)
        .choices($otherWays, "Try another way", ways)
        .choices($more, "More for this bill", mores)
        .sheetUnderLock(isPresented: $whoPays) {
            if let ins = activeInsurer {
                let liveCase = live.bill ?? live.there.bill
                let liveMedical = app.medical(bill, in: chat.store)
                let locked = app.hides(app.asks(bill, in: chat.store, medical: liveMedical) || (bill.original == nil && (liveMedical == true || liveCase?.medical == true)))
                WhoPaysSheet(
                    name: bill.payee.value ?? "Bill",
                    insurer: ins,
                    sourceMail: nil,
                    today: Day(.now, .current),
                    locked: locked,
                    canEdit: false,
                    onOpenMail: nil,
                    onChangeAnswer: nil
                )
            }
        }
    }
    private var activeInsurer: Bill.Insurer? {
        if let c = live.bill ?? live.there.bill {
            if c.info.insurerInvolved || c.info.shareStated || c.info.isRefundFlow {
                return Bill.Insurer(from: c.info, senderAsksRest: c.senderAsksRest, reminderFeeFlag: c.reminderFeeFlag)
            }
            return nil
        }
        return bill.insurer
    }
    private var head: some View {
        let dotColor: Color = {
            if !bill.differs.isEmpty { return Ink.red }
            if let ins = activeInsurer {
                if ins.isRefundWaiting { return Ink.blue }
                if ins.insurerPaysAll { return Ink.soft }
                if ins.unstatedShare || ins.shareCurrencyMismatch { return Ink.amber }
            }
            return open || bill.left != nil ? Ink.amber : Ink.green
        }()
        return CardHead(kind: "Bill", word: word, color: dotColor)
            .padding(.horizontal, 14).padding(.vertical, 10).frame(maxWidth: .infinity, alignment: .leading).background(open && bill.differs.isEmpty && activeInsurer?.isRefundWaiting != true && activeInsurer?.insurerPaysAll != true ? Ink.amberFill : .clear)
            .accessibilityElement(children: .ignore).accessibilityLabel("Bill. \(word)").accessibilityAddTraits(.isHeader)
    }
    private var word: String {
        switch bill.kind {
        case .several: return "Pick one"
        case .collected, .credit, .nothing: return "Nothing to do"
        case .pay:
            if none { return BillWords.nothingWord(live.there.gone?.why) }
            if let ins = activeInsurer {
                if ins.isRefundWaiting { return "Refund expected" }
                if ins.isRefundReceived { return "Refund received" }
                if ins.insurerPaysAll { return "Insurer pays" }
                if ins.unstatedShare || ins.shareCurrencyMismatch { return "Check who pays" }
            }
            return live.closed ? "Noted as paid" : bill.left != nil ? "Did you pay it?" : !bill.differs.isEmpty ? "Does not match" : bill.ready ? "Ready" : bill.amber && (bill.whole || bill.keepsOnly) ? "Compare" : bill.keepsOnly ? "To pay" : "Not complete"
        }
    }

    @ViewBuilder private var content: some View {
        switch bill.kind {
        case .several: several
        case .collected: noNeed("This bill says the money is collected by itself. You may not need to pay.")
        case .credit: noNeed("This bill says that you get money back. You may not need to pay.")
        case .pay where none: nothing
        case .pay, .nothing:
            let medical = app.medical(bill, in: chat.store)
            BillFields(bill: bill, store: chat.store, covered: app.asks(bill, in: chat.store, medical: medical), known: medical != nil, closed: live.closed)
            if let ins = activeInsurer {
                insurerSection(ins)
            }
            // A bill that went into Your bills by itself has its payee kept there, so it does not ask again.
            if bill.kind == .pay, BillsKeep.line(bill, temporary: chat.temporary, yours: app.folders.bills != nil) != .kept { keepQuestion }
            Rows(of: entry) { next }
            yours
        }
    }
    @ViewBuilder private func insurerSection(_ ins: Bill.Insurer) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .firstTextBaseline, spacing: 10) {
                WhoPaysPill(label: ins.refundFlow ? "Refund" : "Who pays") { whoPays = true }
                Spacer(minLength: 0)
            }
            if ins.isSplitShare {
                let owner = BillTotals.shown(ins.ownerShare, ins.ownerCurrency)
                let whole = BillTotals.shown(ins.wholeBill, ins.ownerCurrency)
                Text(BillWords.glue("Your part \(owner) of \(whole), the insurer pays the rest.")).voice(.body).fixedSize(horizontal: false, vertical: true)
                if let shareCents = BillTotals.cents(ins.ownerShare), let restCents = BillTotals.cents(ins.insurerRest) {
                    InsurerSplitBar(
                        leadCents: shareCents,
                        restCents: restCents,
                        leadLabel: "You: \(owner)",
                        restLabel: "Insurer: \(BillTotals.shown(ins.insurerRest, ins.ownerCurrency)) (not your debt)"
                    )
                }
            } else if ins.insurerPaysAll {
                let cur = ins.ownerCurrency
                Text(BillWords.glue("0.00\(cur.isEmpty ? "" : " \(cur)") yours · Insurer pays \(BillTotals.shown(ins.wholeBill, cur)).")).voice(.body).fixedSize(horizontal: false, vertical: true)
            } else if ins.unstatedShare || ins.shareCurrencyMismatch {
                LampLine(text: "Check who pays", lamp: .amber)
            } else if ins.isRefundWaiting {
                let cashCur = ins.cashPaidCurrency.isEmpty ? ins.ownerCurrency : ins.cashPaidCurrency
                let waitCur = ins.refundCurrency.isEmpty ? cashCur : ins.refundCurrency
                let hasWait = ins.refundState == FolderBill.refundExpected && !ins.refundExpected.isEmpty
                LampLine(text: "Paid full - Refund expected", lamp: .blue)
                Text(hasWait
                    ? "Cash paid \(BillWords.glue(BillTotals.shown(ins.cashPaid, cashCur))) · Waiting \(BillWords.glue(BillTotals.shown(ins.refundExpected, waitCur)))"
                    : "Cash paid \(BillWords.glue(BillTotals.shown(ins.cashPaid, cashCur))) · Refund expected · sum not stated yet")
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            } else if ins.isRefundReceived {
                let cashCur = ins.cashPaidCurrency.isEmpty ? ins.ownerCurrency : ins.cashPaidCurrency
                LampLine(text: "Paid full · Refund received", lamp: .green)
                Text("Cash paid \(BillWords.glue(BillTotals.shown(ins.cashPaid, cashCur)))")
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if !ins.senderAsksRest.isEmpty {
                Text("Sender asks for the rest: \(BillWords.glue(ins.senderAsksRest)).").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
            if !ins.reminderFeeFlag.isEmpty {
                LampLine(text: ins.reminderFeeFlag, lamp: .amber)
            }
        }
    }
    /// The person said that there is nothing to pay on it.
    private var none: Bool { bill.kind == .pay && live.there.say == .nothing }
    /// Nothing of a payment stands on it, and the way back is that of the page of the bill.
    @ViewBuilder private var nothing: some View {
        if let n = bill.payee.value { Text(n).voice(.title) }
        if let m = bill.money { Text(m).voice(.display(40)) }
        Text(BillWords.nothing(live.there.gone?.why)).voice(.body).fixedSize(horizontal: false, vertical: true)
        Button("Undo") { Task { await chat.billAgain(entry) } }.buttonStyle(OutlineButton()).accessibilityLabel("Undo, it is a bill to pay")
        shows
    }
    /// Where the bill went by itself, with the way back, or the offer to start Your bills.
    @ViewBuilder private var yours: some View {
        switch BillsKeep.line(bill, temporary: chat.temporary, yours: app.folders.bills != nil) {
        case .kept:
            // The links of the card, each on its line as the others are.
            Text("Kept in your bills.").voice(.body).fixedSize(horizontal: false, vertical: true)
            Pair {
                Button("Undo") { chat.keptOut(entry) }.buttonStyle(OutlineButton()).accessibilityLabel("Undo, take it out of Your bills")
                Button("Not a bill") { chat.notBill(entry) }.buttonStyle(OutlineButton()).accessibilityLabel("Not a bill, nothing to pay")
            }
        case .start:
            Text("Your bills keeps this bill and the next ones in one place.").voice(.body).fixedSize(horizontal: false, vertical: true)
            Button("Start Your bills") { chat.startBills(entry) }.buttonStyle(OutlineButton())
        case .none: EmptyView()
        }
    }
    @ViewBuilder private var keepQuestion: some View {
        if !chat.temporary, bill.keep == .ask, bill.differs.isEmpty, let payee = bill.payee.value, let account = bill.keptAccount,
           !BillBook(store: app.store).keeps(payee: payee, account: account, excluding: entry.id) {
            Text(BillWords.keep(payee)).voice(.body)
            Pair {
                Button("Not now") { chat.notNowPayee(entry) }.buttonStyle(OutlineButton())
                Button("Keep") { chat.keepPayee(entry) }.buttonStyle(MainButton())
            }
        }
    }
    private func noNeed(_ words: String) -> some View {
        Group {
            if let n = bill.payee.value { Text(n).voice(.title) }
            Text(words).voice(.body)
            if bill.account.value != nil { Button("Pay it all the same") { chat.change(entry) { $0.kind = .pay } }.buttonStyle(OutlineButton()) }
        }
    }
    private var several: some View {
        Group {
            Text("This page has \(bill.payments.count == 2 ? "two" : "\(bill.payments.count)") payments. Which one?").voice(.strong)
            ForEach(Array(bill.payments.enumerated()), id: \.offset) { _, p in
                Button { chat.pick(entry, p) } label: { pickable([p.payee, Bill.money(p.amount, p.currency), p.reference]) }.buttonStyle(OutlineButton())
            }
        }
    }
    private func pickable(_ parts: [String?]) -> some View { Text(parts.compactMap(\.self).joined(separator: "\n")) }

    // MARK: The next step

    @ViewBuilder private var next: some View {
        let live = self.live
        if let ins = activeInsurer, ins.unstatedShare || ins.shareCurrencyMismatch {
            VStack(alignment: .leading, spacing: 8) {
                Text("Do you pay all of this bill? Answer in Your bills before paying.").voice(.body).fixedSize(horizontal: false, vertical: true)
                if let fid = bill.keptIn ?? live.there.folder, let step = live.bill?.id ?? live.there.bill?.id ?? (live.there.step == 0 ? nil : live.there.step) {
                    Button("Check who pays") { router.path.append(.bill(BillPlace(folder: fid, step: step))) }.buttonStyle(MainButton())
                }
                Button("Pay") {}.buttonStyle(OutlineButton()).disabled(true)
            }
        }
        else if let ins = activeInsurer, ins.insurerPaysAll || ins.refundFlow { EmptyView() }
        else if live.closed { BillDone(bill: bill, there: live.there, insurer: activeInsurer, temporary: chat.temporary) { chat.unpaid(entry) }; shows }
        else if let d = bill.differs.first { differ(d) }
        else if bill.accounts.count > 1 { accounts }
        else if bill.asksSum { sums }
        else if bill.asksCoin { coins }
        else if bill.unread { unread }
        else if !bill.whole, !bill.keepsOnly { incomplete }
        else if bill.amber { compare }
        else if !live.known { EmptyView() }
        // The page of the bill asks which of two accounts is right.
        else if live.held != nil { waits }
        else if let c = live.bill, let now = changed(c), !now.left { left(c, now) }
        else if bill.left != nil { after }
        else if asksReminder { reminds }
        else if let c = live.bill, let now = changed(c) { left(c, now) }
        else if bill.keepsOnly { keeps(live.bill) }
        else { pay(live.bill) }
    }
    private func changed(_ c: BillCase?) -> BillsPage.Changed? { BillsPage.changed(c, bill.amount.value, left: bill.rest == true) }
    /// A part was paid since, or taken back, so another sum is to pay than that of this card. After a part was taken back who says that they paid
    /// it would close the card while the part is open.
    private func left(_ c: BillCase, _ now: BillsPage.Changed) -> some View {
        Group {
            known(c)
            Text(BillWords.glue(now.line)).voice(.strong).fixedSize(horizontal: false, vertical: true)
            Button(now.button) { chat.change(entry) { $0 = $0.left(BillsPage.details(c.info), rest: now.left) } }.buttonStyle(MainButton())
            if now.left { Button("I paid it") { asksReminder = false; chat.paid(entry) }.buttonStyle(OutlineButton()) }
        }
    }
    /// The bill of this card as Your bills has it now.
    private var live: (bill: BillCase?, held: BillLink.Held?, known: Bool, there: BillPaid.Answer, closed: Bool) { app.live(bill, in: chat.store) }
    /// What the bill says of its account when its papers name two.
    private func newer(_ live: BillCase?) -> String? {
        func plain(_ a: String) -> String { a.filter { !$0.isWhitespace }.uppercased() }
        return live.flatMap { c in c.newAccount.isEmpty || plain(c.info.account) != plain(bill.account.value ?? "") ? nil : c.newAccount }
    }
    private var waits: some View {
        Group {
            warning(BillsPage.waits)
            Button("Look at it") { if let h = live.held, let id = h.folder { router.path.append(.bill(BillPlace(folder: id, step: h.step))) } }.buttonStyle(MainButton()).accessibilityLabel("Look at the bill in Your bills")
            Button("I paid it") { asksReminder = false; chat.paid(entry) }.buttonStyle(OutlineButton())
        }
    }
    private var after: some View {
        Group {
            Text("Did you pay it?").voice(.strong)
            Pair {
                Button("Not yet") { asksReminder = !chat.temporary && bill.reminder == nil; chat.notYet(entry) }.buttonStyle(OutlineButton())
                Button("Paid") { asksReminder = false; chat.paid(entry) }.buttonStyle(MainButton())
            }
            // The person picks the app in the list of iOS each time, so Caboose cannot put another way first for the next bill and promises none.
            Button("It did not work") { otherWays = true }.buttonStyle(BillWord(color: Ink.text, wide: type.isAccessibilitySize))
        }
    }
    private var reminds: some View {
        Group {
            Text("Remind you on \(BillWords.day(BillCheck.day(BillBell.day(bill.due.value))) ?? "")?").voice(.strong)
            Pair {
                Button("No") { asksReminder = false }.buttonStyle(OutlineButton())
                Button("Remind me", action: remind).buttonStyle(MainButton())
            }
        }
    }
    private func remind() {
        bellOff = false
        Task { if await chat.remind(entry) { asksReminder = false } else { bellOff = true } }
    }
    @ViewBuilder private var bell: some View {
        if let at = bill.reminder, at > .now {
            Wrap(gap: 12) {
                Text("Caboose reminds you on \(BillWords.day(BillCheck.day(at)) ?? "").").voice(.small).frame(minHeight: 48)
                Button("Do not remind me") { chat.forgetReminder(entry) }.buttonStyle(OutlineButton())
            }
            // It can have been noted while iOS was silent, or iOS was told no since: then nothing rings.
            .task(id: phase) { if phase == .active { bellOff = await Bell.refused() } }
        }
        if bellOff { Text("Notifications are off for Caboose.").voice(.small, Ink.redText); OpenSettings().buttonStyle(OutlineButton()) }
    }
    /// What the bills before this one say about it.
    @ViewBuilder private func known(_ live: BillCase?) -> some View {
        let book = BillBook(store: app.store)
        if let d = book.paid(bill, entry.id) { warning("You marked this bill as paid on \(BillWords.day(BillCheck.day(d)) ?? "").") }
        if let a = book.other(than: bill, entry.id).map(BillWords.changed) ?? newer(live) { warning(a) }
    }
    private func warning(_ words: String) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 10) { Lamp(color: Ink.amber); Text(words).voice(.strong).frame(maxWidth: .infinity, alignment: .leading) }
            .padding(12).background(Ink.amberFill, in: .rect(cornerRadius: 10)).accessibilityElement(children: .combine)
    }
    @ViewBuilder private var shows: some View { if bill.original != nil { Button("Show the bill", action: look).buttonStyle(OutlineButton()) } }
    private func look() {
        guard let file = bill.original else { return }
        let p = CardPages.Paper(name: "Bill", file: file, store: chat.store, medical: app.medical(bill, in: chat.store) ?? true)
        if FileManager.default.fileExists(atPath: p.url.path) { app.unlocked(app.asks(bill, in: chat.store)) { pages = p } }
    }
    private func differ(_ d: Bill.Differ) -> some View {
        Group {
            Text("The code and the print do not match. \(BillWords.differ(d, bill.currency))").voice(.strong, Ink.redText)
            Button("The code is right") { chat.settle(entry, d, print: false) }.buttonStyle(OutlineButton())
            Button("The print is right") { chat.settle(entry, d, print: true) }.buttonStyle(OutlineButton())
        }
    }
    private var accounts: some View {
        Group {
            Text("This bill has \(bill.accounts.count) accounts. Which one gets the money?").voice(.strong)
            ForEach(bill.accounts, id: \.self) { a in Button { chat.pick(entry, account: a) } label: { Text(PaymentPicture.spaced(a)) }.buttonStyle(OutlineButton()) }
        }
    }
    private var sums: some View {
        Group {
            Text(BillWords.whichSum).voice(.strong)
            ForEach(bill.sums ?? [], id: \.self) { s in Button(Bill.money(s, bill.currency) ?? s) { chat.pick(entry, sum: s) }.buttonStyle(OutlineButton()) }
            Button("Type the details") { sheet = .form }.buttonStyle(OutlineButton())
        }
    }
    private var coins: some View {
        Group {
            Text(BillWords.whichCoin).voice(.strong)
            ForEach(bill.coins ?? [], id: \.self) { c in Button(BillWords.coin(c)) { chat.pick(entry, coin: c) }.buttonStyle(OutlineButton()) }
            Button(BillWords.otherCoin) { chat.pick(entry, coin: "") }.buttonStyle(OutlineButton())
        }
    }
    private var unread: some View {
        Group {
            Text(app.ready ? BillWords.noServer : BillWords.notSetUp).voice(.body)
            Button("Type the details") { sheet = .form }.buttonStyle(MainButton())
            if bill.original != nil, app.ready { Button("Try again") { chat.again(entry) }.buttonStyle(OutlineButton()).disabled(chat.scanning != nil) }
        }
    }
    private var incomplete: some View {
        Group {
            Text(bill.wrong.isEmpty ? "Some details are missing. Type them from the bill." : "The account number was not read correctly. Type it from the bill.").voice(.body)
            Button("Type the details") { sheet = .form }.buttonStyle(MainButton())
        }
    }
    private var compare: some View {
        Group {
            Text("Compare the amber lines with your bill.").voice(.body)
            Button("They match") { chat.change(entry) { $0.matched = true } }.buttonStyle(MainButton())
            Button("Change details") { sheet = .form }.buttonStyle(OutlineButton())
        }
    }
    /// Nothing is handed over, and the card still reminds of the bill and is closed when it is paid.
    private func keeps(_ live: BillCase?) -> some View {
        Group {
            known(live)
            Text(BillWords.noAccount).voice(.body)
            Button("I paid it") { asksReminder = false; chat.paid(entry) }.buttonStyle(MainButton())
            bell
            if !chat.temporary, bill.reminder == nil { Button("Remind me") { asksReminder = true }.buttonStyle(OutlineButton()) }
            Button("More") { more = true }.buttonStyle(OutlineButton()).accessibilityLabel("More for this bill")
        }
    }
    private func pay(_ live: BillCase?) -> some View {
        Group {
            known(live)
            if let a = bill.abroad { Text(BillWords.abroad(a)).voice(.small) }
            if drawable {
                Button("Open in my bank app", action: hand).buttonStyle(MainButton()).disabled(making)
                // Without a link nothing is filled in: the picture of the code is read in the bank app.
                if PaymentPicture.link(bill) == nil {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(BillWords.opensEmpty).voice(.body).fixedSize(horizontal: false, vertical: true)
                        ForEach(Array(BillWords.scanSteps.enumerated()), id: \.offset) { i, s in Text("\(i + 1). \(s)").voice(.body).fixedSize(horizontal: false, vertical: true) }
                    }
                    .accessibilityElement(children: .combine)
                }
                Text(BillWords.leaving).voice(.small, Ink.soft)
            } else {
                Text("Copy the details into your bank app, in the order it asks for them.").voice(.small)
                Button("Copy details", action: copyAll).buttonStyle(MainButton())
            }
            bell
            tools
        }
    }
    private var drawable: Bool { PaymentPicture.code(bill) != nil }
    /// At most two more buttons beside the main one; the rest are in More, in the same order as on Android.
    @ViewBuilder private var tools: some View {
        if drawable {
            Pair {
                Button("Show the code") { sheet = .code }.buttonStyle(OutlineButton())
                Button("Copy details", action: copyAll).buttonStyle(OutlineButton())
            }
        }
        if !mores().isEmpty { Button("More") { more = true }.buttonStyle(OutlineButton()).accessibilityLabel("More for this bill") }
    }
    private func mores() -> [Choice] {
        // The actions both phones have come first, in the order of Android; then what only this phone has.
        var all: [Choice] = []
        let paidTitle = activeInsurer?.isSplitShare == true ? bill.money.map { "I paid \($0)" } ?? "I paid it" : "I paid it"
        if !bill.keepsOnly, !chat.temporary, bill.reminder == nil { all.append(Choice(label: "Remind me", icon: "bell") { asksReminder = true }) }
        if !bill.keepsOnly { all.append(Choice(label: paidTitle, icon: "checkmark.circle") { asksReminder = false; chat.paid(entry) }) }
        // A notice of a fine or a fee has more days than the one to pay by.
        if bill.original != nil, chat.scanning == nil { all.append(Choice(label: "What else does it say?", icon: "text.magnifyingglass") { chat.letter(of: entry) }) }
        if bill.due.value == nil { all.append(Choice(label: "Add the date to pay by", icon: "calendar") { sheet = .form }) }
        all.append(Choice(label: "Change details", icon: "pencil") { sheet = .form })
        if bill.original != nil { all.append(Choice(label: "Show the bill", icon: "doc") { look() }) }
        if drawable { all.append(Choice(label: "Other ways", icon: "ellipsis.circle") { otherWays = true }) }
        return all
    }

    // MARK: Handing over

    private func hand() {
        // A link finds the bank app by itself, so there is no list to explain.
        if app.settings.bankTold || PaymentPicture.link(bill) != nil { go() } else { explains = true }
    }
    private func explained() -> [Choice] { [Choice(label: "Go on", icon: "square.and.arrow.up") { app.settings.bankTold = true; go() }] }
    private func go() {
        fault = nil; making = true
        Task {
            defer { making = false }
            if let u = PaymentPicture.link(bill), await UIApplication.shared.open(u, options: [.universalLinksOnly: true]) { return handed() }
            await share { await PaymentPicture.draw(bill) }
        }
    }
    private func share(_ make: () async -> Data?) async {
        guard let d = await make(), let u = BillFile.write(d, "Payment.png", temporary: chat.store.temporary ? chat.store.media : nil) else { fault = "The payment picture could not be made. Copy the details instead."; return }
        chat.residue.request(.share, isTemporary: chat.store.temporary) { sheet = .share(u) }
    }
    private func handed() { sheet = nil; chat.handed(entry) }
    /// Copy all details in order and show the sheet for one field at a time.
    private func copyAll() {
        chat.residue.request(.copy, isTemporary: chat.store.temporary) {
            UIPasteboard.general.string = BillCopy.all(bill)
            copied = true
            sheet = .copy
        }
    }
    /// After copying, the person was in the bank app too.
    private func closed() { if copied { copied = false; chat.handed(entry) } }
    private func ways() -> [Choice] {
        var all = [Choice(label: "Save picture", detail: "Open it in your bank app from Photos", icon: "square.and.arrow.down", act: save), Choice(label: "Copy details", icon: "doc.on.doc", act: copyAll)]
        if let f = bill.original, let d = chat.store.data(f) {
            all.insert(Choice(label: "Send the original bill", icon: "doc") {
                app.unlocked(app.asks(bill, in: chat.store)) {
                    if let u = BillFile.write(d, BillFile.original, temporary: chat.store.temporary ? chat.store.media : nil) {
                        chat.residue.request(.share, isTemporary: chat.store.temporary) { sheet = .share(u) }
                    }
                }
            }, at: 0)
        }
        return all
    }
    private func save() {
        fault = nil
        Task {
            guard let d = await PaymentPicture.draw(bill) else { fault = "The payment picture could not be made. Copy the details instead."; return }
            chat.residue.request(.savePhoto, isTemporary: chat.store.temporary) {
                Task {
                    fault = await BillFile.photo(d)
                    if fault == nil { AccessibilityNotification.Announcement("Saved to Photos").post(); handed() }
                }
            }
        }
    }

    @ViewBuilder private func shown(_ s: BillSheet) -> some View {
        switch s {
        case .form: BillForm(bill: bill) { chat.typed(entry, $0) }
        case .copy: BillCopy(bill: bill) { copied = true }
        case .code: BillCodeView(bill: bill)
        case .share(let u): SystemShare(items: [u], taken: handed).ignoresSafeArea()
        }
    }
}

/// What stands on a bill that the person said is paid.
private struct BillDone: View {
    let bill: Bill, there: BillPaid.Answer, insurer: Bill.Insurer?, temporary: Bool, undo: () -> Void
    var body: some View {
        Group {
            VStack(alignment: .leading, spacing: 4) {
                HStack(alignment: .firstTextBaseline, spacing: 10) {
                    Lamp(color: Ink.green)
                    if let insurer, insurer.isSplitShare {
                        Text(bill.paid.flatMap { Day(BillCheck.day($0)) }.map { "Paid \(BillCases.short($0, Day(.now, .current))) · nothing left open." } ?? (there.bill?.state.isEmpty == false ? there.bill!.state : "Paid · nothing left open."))
                            .voice(.body)
                    } else {
                        Text(bill.paid == nil ? BillWords.paidThere(there.bill?.state ?? "") : "Noted as paid on \(bill.paid.flatMap { BillWords.day(BillCheck.day($0)) } ?? ""). " + (temporary ? "This chat is temporary, so it is not kept." : "The bill is filed in this chat.")).voice(.body)
                    }
                }
                if let insurer, insurer.isSplitShare, !insurer.insurerRest.isEmpty {
                    Text("Insurer rest: \(BillWords.glue(BillTotals.shown(insurer.insurerRest, insurer.ownerCurrency))) (not your debt)")
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            .accessibilityElement(children: .combine)
            Button("Not paid after all", action: undo).buttonStyle(OutlineButton())
        }
    }
}

enum BillSheet: Identifiable {
    case form, copy, code, share(URL)
    var id: String { switch self { case .form: "form"; case .copy: "copy"; case .code: "code"; case .share(let u): u.path } }
}

/// What a card says about what does not fit.
enum BillWords {
    static let noServer = "Some details were not found, and your server does not answer. Try again later, or type them from the bill."
    /// The `state` of the bill in Your bills on a card that did not hear of it itself.
    static func paidThere(_ state: String) -> String { "\(state). Noted in Your bills." }
    /// What a card says that has nothing to pay, by `why`.
    static func nothing(_ why: BillPaid.Why?) -> String {
        switch why {
        case .sent: "You sent this invoice, so there is nothing to pay."
        case .nothing: "Nothing to pay, as you said."
        case .out: "You took it out of Your bills, so nothing is to pay here."
        default: "Not a bill, as you said."
        }
    }
    static func nothingWord(_ why: BillPaid.Why?) -> String { switch why { case .sent: "You sent it"; case .nothing, .out: "Nothing to pay"; default: "Not a bill" } }
    /// There is no server that could answer later.
    static let notSetUp = "Some details were not found. Type them from the bill."
    /// The bill names no account that Caboose knows, so nothing is handed over.
    static let noAccount = "No account for a bank transfer was found. Pay it the way the bill says, or type the account."
    static let whichSum = "The numbers on the bill can be read in two ways. How much is it?"
    static let whichCoin = "The bill does not say clearly which currency this is. Which one is it?"
    static let otherCoin = "Another currency"
    static func coin(_ code: String) -> String {
        switch code {
        case "EUR": "Euro (€)"
        case "CHF": "Swiss francs (CHF)"
        case "GBP": "Pounds (£)"
        case "USD": "US dollars ($)"
        default: "\(Locale(identifier: "en").localizedString(forCurrencyCode: code) ?? code) (\(code))"
        }
    }
    /// For a bank app that gets the picture of the code and no link: what to do there.
    static let opensEmpty = "Your bank app opens empty."
    static let fromCode = "Read from the QR code"
    static let scanSteps = ["Start a transfer in your bank app.", "Tap its scan icon.", "Pick the code from your photos."]
    static let leaving = "Your bank app shows the transfer. Check it there. Only you can send it. Your bank checks the name. Stop if it warns you."
    static func keep(_ payee: String) -> String { "Keep \(payee) and this account for next time?" }
    nonisolated static func changed(_ before: String) -> String { "New account. Last time it ended in \(before.suffix(3)). Call them on a number you already have." }
    nonisolated static func another(_ account: String) -> String { "Another paper of this bill names another account. It ends in \(account.suffix(3)). Call them on a number you already have." }
    static func end(_ account: String) -> String { "...\(account.suffix(3))" }
    static func differ(_ d: Bill.Differ, _ currency: String) -> String {
        d.field == "account" ? "The code says account \(end(d.code)), the bill says \(end(d.print))." : "The code says \(Bill.money(d.code, d.currency ?? currency) ?? d.code), the bill says \(Bill.money(d.print, currency) ?? d.print)."
    }
    static func country(_ code: String) -> String { Locale(identifier: "en").localizedString(forRegionCode: code) ?? code }
    static func abroad(_ a: Bill.Abroad) -> String { "This account is in \(country(a.account)), the sender is in \(country(a.sender)). That can be right." }
    static func day(_ day: String?) -> String? {
        BillCheck.date(day).map { d in d.formatted(Calendar.current.isDate(d, equalTo: .now, toGranularity: .year) || abs(d.timeIntervalSinceNow) < 180 * 86_400 ? dayMonth : dayMonth.year()) }
    }
    /// "20 December" in every region, as the rest of the app writes a day, and not "20. December".
    nonisolated static var dayMonth: Date.FormatStyle { Date.FormatStyle(locale: Locale(identifier: "en_GB")).day().month(.wide) }
    /// The name of the paper of a bill kept in a folder.
    nonisolated static func paper(_ payee: String) -> String { "A bill from \(payee)" }
    static func due(_ b: Bill, today: String = BillCheck.day(.now)) -> String? {
        guard let v = b.due.value, let d = day(v) else { return nil }
        let from = b.due.mark == .printed ? " From the bill." : ""
        return v < today ? "This was due on \(d)." + from : b.due.mark == .printed ? "Due \(d)." + from : "Due \(d)" + (b.due.mark == .counted ? ", counted from the date of the bill" : "")
    }
    static func mark(_ m: Bill.Mark, scheme: String? = nil, field: String = "") -> String? {
        switch m {
        case .code: fromCode
        case .sum: "Number checks out"
        case .adds: "Adds up"
        case .compare: scheme == "au" && field == "reference" ? "Compare with the bill" : "Compare"
        case .typed: "Typed by you"
        case .printed, .counted, .missing: nil
        }
    }
}

/// A quiet action under the card, as high as a thumb needs it.
struct BillWord: ButtonStyle {
    var color = Ink.redText
    var wide = false
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.voice(.smallStrong, color).multilineTextAlignment(.leading).padding(.vertical, 8)
            .frame(minWidth: 48, maxWidth: wide ? .infinity : nil, minHeight: 48, alignment: .leading)
            .contentShape(.rect).opacity(configuration.isPressed ? 0.6 : 1)
    }
}

/// Copies one field and says so on that row for two seconds.
struct BillCopyButton: View {
    let title: String, value: String
    /// Beside the buttons of a page, as they are; on the card, a small pill in its row.
    var outline = false
    var temporary = false
    @State private var copied = false
    @State private var taps = 0
    @State private var ownResidue = TemporaryResidueState()
    private var noun: String { title == "CRN" ? "CRN" : title.lowercased() }
    var body: some View {
        Group {
            if outline {
                Button(copied ? "Copied" : "Copy", action: copy).buttonStyle(OutlineButton(inline: true))
            } else {
                Button(action: copy) {
                    Text(copied ? "Copied" : "Copy").voice(.smallStrong, Ink.redText)
                        .padding(.horizontal, 12).padding(.vertical, 6)
                        .frame(minWidth: 44, minHeight: 44)
                        .overlay { RoundedRectangle(cornerRadius: 22, style: .circular).strokeBorder(Ink.edge, lineWidth: 2) }
                        .contentShape(.rect(cornerRadius: 22, style: .circular))
                }
                .buttonStyle(.plain)
            }
        }
        .accessibilityLabel(copied ? "Copied \(noun)" : "Copy \(noun)")
        .task(id: taps) {
            guard taps > 0 else { return }
            if (try? await Task.sleep(for: .seconds(2))) != nil, !Task.isCancelled { copied = false }
        }
        .background { if temporary { Color.clear.temporaryResidueAlert(ownResidue) } }
    }
    private func copy() {
        ownResidue.request(.copy, isTemporary: temporary) {
            UIPasteboard.general.string = value
            copied = true
            taps += 1
            AccessibilityNotification.Announcement("\(title) copied").post()
        }
    }
}

/// Who gets how much, and how sure each line is.
struct BillFields: View {
    let bill: Bill, store: Store
    /// The bill and so its cut-outs are under the lock.
    let covered: Bool
    /// False while Your bills is looked through for it.
    let known: Bool
    /// It is paid, as the card or Your bills says.
    let closed: Bool
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        let copyOnly = bill.scheme == "nz" || bill.scheme == "au"
        VStack(alignment: .leading, spacing: 10) {
            line(bill.payee, "Payee", bill.payee.value.map { !closed ? "Pay \($0)" : $0 } ?? "Payee not found", .title, key: "payee")
            line(bill.amount, "Amount", bill.money ?? (bill.code == nil ? "Amount not found" : "The code leaves the amount to you"), bill.money == nil ? .body : .display(40), key: "amount",
                 copy: copyOnly ? bill.amount.value.map { ("Amount", $0) } : nil)
            if bill.scheme == "au" {
                if let b = bill.biller.value { line(bill.biller, "Biller code", b, .body, name: true, key: "biller", copy: copyOnly ? ("Biller code", b) : nil) }
                if let r = bill.reference.value { line(bill.reference, "Reference (CRN)", r, .body, name: true, key: "reference", copy: copyOnly ? ("CRN", r) : nil) }
            } else {
                if let a = bill.account.value { line(bill.account, bill.scheme == "upi" ? "UPI ID" : "Account", PaymentPicture.spaced(a), .body, name: true, key: "account",
                                                     copy: bill.scheme == "nz" ? ("Account", a) : nil) }
                if bill.scheme == "nz" {
                    if let p = bill.particulars.value { line(bill.particulars, "Particulars", p, .body, name: true, key: "particulars", copy: ("Particulars", p)) }
                    if let c = bill.codeField.value { line(bill.codeField, "Code", c, .body, name: true, key: "code", copy: ("Code", c)) }
                }
                if let r = bill.reference.value { line(bill.reference, "Reference", r, .body, name: true, key: "reference", copy: bill.scheme == "nz" ? ("Reference", r) : nil) }
            }
            if let d = BillWords.due(bill) { Text(d).voice(.strong) }
            if cuts, known { Covered(covered: covered) { EmptyView() } shut: { Panel { UnlockRow(title: "Unlock to see the paper") } } }
        }
    }
    private var cuts: Bool { !bill.matched && [bill.payee, bill.amount, bill.account, bill.reference].contains { $0.mark == .compare && $0.cut != nil } }
    private func line(_ f: Bill.Field, _ title: String, _ words: String, _ voice: Voice, name: Bool = false, key: String = "", copy: (title: String, value: String)? = nil) -> some View {
        let look = f.mark == .compare && !bill.matched
        let layout = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(alignment: .center, spacing: 10))
        return layout {
            VStack(alignment: .leading, spacing: 4) {
                let shown = f.mark == .compare && bill.matched ? (bill.scheme == "au" && key == "reference" ? "Compare with the bill" : "You compared it") : BillWords.mark(f.mark, scheme: bill.scheme, field: key)
                // What was read from the code is said once above the fields.
                let said = shown.flatMap { m in m == BillWords.fromCode || f.mark == .compare && !look && !bill.matched ? nil : m }
                // How a line was read stands in brackets after its name, as "Account (read from the QR code)"; what to compare stays on its own.
                let inName = name && !look && said != nil
                if name { Text(inName ? "\(title) (\(said!.prefix(1).lowercased() + said!.dropFirst()))" : title).voice(.small, Ink.soft) }
                Text(words).voice(voice).textSelection(.enabled)
                if look, let c = f.cut { Covered(covered: covered) { PictureView(store: store, file: c, label: "This place on the bill").accessibilityHidden(true) } shut: { EmptyView() } }
                if let m = said, !inName { Text(m).voice(look ? .smallStrong : .small, look ? Ink.amberText : Ink.soft) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .combine)
            if let copy { BillCopyButton(title: copy.title, value: copy.value, temporary: store.temporary) }
        }
        .padding(look ? 10 : 0)
        .background(look ? Ink.amberFill : .clear, in: .rect(cornerRadius: 10))
    }
}
