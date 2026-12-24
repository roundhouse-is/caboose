import SwiftUI
import UniformTypeIdentifiers

/// Trip expenses section: mail receipt offers with one-tap Not this/Not these/Pick/Add,
/// per-currency and per-day totals, Compare items requiring resolution, and Share for an expense claim.
struct FolderExpensesView: View {
    let folder: Folder
    let state: FolderState
    let open: Bool
    let onAddExpense: () -> Void
    let onSame: (FolderExpenses.Twin, Bool) -> Void
    let onFix: (FolderEntry) -> Void

    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    @State private var picking = false
    @State private var sharing = false

    private var offers: [ReceiptOffer] {
        guard open else { return [] }
        guard let trip = state.trip else { return folder.told.receipts }
        let zone = TimeZone.current, all = items
        return folder.told.receipts.filter { !FolderExpenses.covered($0, items: all, trip: trip, zone: zone) }
    }
    private var items: [FolderExpenses.ExpenseItem] { FolderExpenses.items(state: state, same: folder.told.movedSame) }
    /// The PDF of a claim holds the receipts.
    private var asks: Bool { items.contains { i in i.file.map { app.store.privates.asks(FolderFiles.url(app.store, $0)) } == true } }

    var body: some View {
        if !offers.isEmpty || !items.isEmpty {
            VStack(alignment: .leading, spacing: 14) {
                if !offers.isEmpty { offersCard }
                if !items.isEmpty { expensesContent }
            }
            .padding(.top, 16).padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
            .sheet(isPresented: $picking) { ReceiptOffersPickSheet(folder: folder, offers: offers, mails: state.mails, zone: receiptZone(state)) }
            .sheetUnderLock(isPresented: $sharing, covered: asks, paper: true, when: .closes) { ExpenseClaimShareSheet(folder: folder, items: items) }
        }
    }

    private var offersCard: some View {
        let count = offers.count
        let addLabel = count == 1 ? "Add" : count == 2 ? "Add both" : "Add all"
        let dismissLabel = count == 1 ? "Not this" : "Not these"
        return VStack(alignment: .leading, spacing: 8) {
            Text(count == 1 ? "Receipt found from your trip days" : "\(count) receipts found from your trip days").voice(.strong)
            ForEach(offers.prefix(4)) { o in
                let line = [ReceiptPicker.title(o), MailText.header(o.amount).trimmingCharacters(in: .whitespaces)].filter { !$0.isEmpty }.joined(separator: ", ")
                Text(line).voice(.body)
            }
            if count > 4 { Text("And \(count - 4) more").voice(.small, Ink.soft) }
            let addButton = Button(addLabel) {
                Task {
                    try? await app.folders.work.acceptReceipts(folder, offers)
                    app.folders.word(folder) { _ in }
                }
            }
            .buttonStyle(WordButton(color: Ink.redText))
            let pickButton = Button("Pick") { picking = true }.buttonStyle(WordButton(color: Ink.text))
            let dismissButton = Button(dismissLabel) { app.folders.work.dismissReceipts(folder, offers) }.buttonStyle(WordButton(color: Ink.soft))
            if type.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 2) {
                    addButton
                    if count > 1 { pickButton }
                    dismissButton
                }
            } else {
                HStack(spacing: 12) {
                    dismissButton
                    if count > 1 { pickButton }
                    addButton
                }
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber, fill: Ink.amberFill)
    }

    /// One question at a time, as about two papers of one bill. Both count until it is answered.
    private func samePayment(_ t: FolderExpenses.Twin) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Is this the same payment?").voice(.strong).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
            side(t.typed.sourceLabel, t.typed)
            side(t.read.isMail ? "From a mail" : "From a receipt", t.read)
            ActionPair {
                Button("Not the same") { onSame(t, false) }.buttonStyle(OutlineButton()).accessibilityLabel("These two are not the same payment")
            } main: {
                Button("Same payment") { onSame(t, true) }.buttonStyle(MainButton()).accessibilityLabel("These two are the same payment")
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber, fill: Ink.amberFill)
    }
    private func side(_ label: String, _ item: FolderExpenses.ExpenseItem) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(label).voice(.small, Ink.soft)
            Text(BillCasePage.keep(item.line)).voice(.body).fixedSize(horizontal: false, vertical: true)
        }
        .accessibilityElement(children: .combine)
    }

    @ViewBuilder private var expensesContent: some View {
        let items = items
        let totals = FolderExpenses.totals(items)
        let byDay = FolderExpenses.byDay(items)
        let uncounted = items.count { $0.needsCompare }
        HStack {
            Stencil("Expenses").accessibilityAddTraits(.isHeader)
            Spacer()
            if open { Button("Add") { onAddExpense() }.buttonStyle(WordButton(color: Ink.text)).accessibilityLabel("Add an expense") }
        }
        .padding(.top, 8)
        VStack(alignment: .leading, spacing: 4) {
            Text("Total").voice(.small, Ink.soft)
            if totals.isEmpty { Text("0.00").voice(.lead).fontWeight(.bold) }
            else { ForEach(totals) { t in Text(t.shown).voice(.lead).fontWeight(.bold) } }
            if uncounted > 0 {
                Text(uncounted == 1 ? "1 expense marked Compare is not counted until you check the amount." : "\(uncounted) expenses marked Compare are not counted until you check them.")
                    .voice(.small, Ink.amberText)
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()

        if open, let t = FolderExpenses.twins(items, folder.told.movedSame).first { samePayment(t) }
        ForEach(byDay) { dayGroup in
            let dayTotal = dayGroup.totals.map(\.shown).joined(separator: ", ")
            VStack(alignment: .leading, spacing: 6) {
                if type.isAccessibilitySize {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(FolderTrip.on(dayGroup.day)).voice(.strong).accessibilityAddTraits(.isHeader)
                        if !dayTotal.isEmpty { Text(dayTotal).voice(.small, Ink.soft) }
                    }
                } else {
                    HStack {
                        Text(FolderTrip.on(dayGroup.day)).voice(.strong).accessibilityAddTraits(.isHeader)
                        Spacer()
                        if !dayTotal.isEmpty { Text(dayTotal).voice(.small, Ink.soft) }
                    }
                }
                VStack(alignment: .leading, spacing: 0) {
                    ForEach(Array(dayGroup.items.enumerated()), id: \.element.id) { idx, item in
                        if idx > 0 { Rule() }
                        expenseRow(item)
                    }
                }
                .padding(.horizontal, 14).padding(.vertical, 6).card()
            }
        }
        Button("Share for an expense claim") { app.unlocked(asks) { sharing = true } }.buttonStyle(OutlineButton())
    }

    private func expenseRow(_ item: FolderExpenses.ExpenseItem) -> some View {
        Button { if open { onFix(item.entry) } } label: {
            VStack(alignment: .leading, spacing: 3) {
                let amountText = item.refund ? "Money back: \(item.shown)" : item.shown
                if type.isAccessibilitySize {
                    Text(item.merchant.isBlank ? "Expense" : item.merchant).voice(.strong)
                    Text(amountText).voice(.strong, item.needsCompare ? Ink.amberText : Ink.text)
                } else {
                    HStack(alignment: .firstTextBaseline) {
                        Text(item.merchant.isBlank ? "Expense" : item.merchant).voice(.strong).frame(maxWidth: .infinity, alignment: .leading)
                        Text(amountText).voice(.strong, item.needsCompare ? Ink.amberText : Ink.text)
                    }
                }
                let src = item.sourceLabel.caseInsensitiveCompare(item.merchant) == .orderedSame ? "" : item.sourceLabel
                let meta = [item.paidWith, src, item.duplicateNote].filter { !$0.isBlank }.joined(separator: " · ")
                if !meta.isEmpty { Text(meta).voice(.small, Ink.soft) }
                if item.needsCompare {
                    Text(item.otherAmount.isEmpty ? "Compare: check the receipt amount" : "Compare: server read \(item.shown), photo shows \(item.otherAmount)")
                        .voice(.smallStrong, Ink.amberText)
                    if open { Text("Check the amount").voice(.smallStrong, Ink.redText) }
                }
            }
            .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).padding(.vertical, 6).contentShape(.rect)
        }
        .buttonStyle(.plain).disabled(!open)
    }
}

private func receiptZone(_ state: FolderState) -> TimeZone {
    guard let trip = state.trip ?? state.dayTrip else { return .current }
    var counts: [String: Int] = [:]
    for s in trip.stops {
        for z in [s.leg.from.zone, s.leg.to.zone] {
            guard let tz = Zones.of(z) else { continue }
            counts[tz.identifier, default: 0] += 1
        }
    }
    guard let best = counts.max(by: { $0.value < $1.value })?.key, let zone = TimeZone(identifier: best) else { return .current }
    return zone
}

private struct ReceiptOffersPickSheet: View {
    let folder: Folder
    let offers: [ReceiptOffer]
    let mails: [FolderMail]
    let zone: TimeZone
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var selected: Set<String>
    @State private var infos: [String: ReceiptInfo] = [:]
    @State private var fetching: Set<String> = []
    @State private var detail: ReceiptOffer?

    init(folder: Folder, offers: [ReceiptOffer], mails: [FolderMail], zone: TimeZone) {
        self.folder = folder; self.offers = offers; self.mails = mails; self.zone = zone
        _selected = State(initialValue: ReceiptPicker.defaultIds(offers))
    }

    private var localInfos: [String: ReceiptInfo] {
        var out: [String: ReceiptInfo] = [:]
        for o in offers {
            if let m = receiptMail(o) { out[o.id] = ReceiptPicker.read(m.text) }
        }
        return out
    }

    private func receiptMail(_ o: ReceiptOffer) -> FolderMail? {
        if !o.messageId.isEmpty, let m = mails.first(where: { $0.messageId == o.messageId }) { return m }
        return mails.first(where: { $0.box == o.box && $0.uid == o.uid })
    }

    private var allInfos: [String: ReceiptInfo] { localInfos.merging(infos) { _, loaded in loaded } }

    private func info(_ o: ReceiptOffer) -> ReceiptInfo { infos[o.id] ?? localInfos[o.id] ?? ReceiptInfo() }

    private func loadMissing() async {
        let have = Set(localInfos.keys).union(infos.keys)
        let missing = offers.filter { !have.contains($0.id) }
        guard !missing.isEmpty else { return }
        fetching.formUnion(missing.map(\.id))
        let desk = app.folders.work.mail
        for o in missing {
            if let m = try? await desk.whole(o.box, o.uid) {
                infos[o.id] = ReceiptPicker.read(m.parsed.text)
            }
            fetching.remove(o.id)
        }
    }

    var body: some View {
        SheetPage(title: "Trip receipts") {
            let currentInfos = allInfos
            let ordered = ReceiptPicker.sorted(offers, zone: zone, infos: currentInfos)
            let ticked = ordered.filter { selected.contains($0.id) }
            VStack(alignment: .leading, spacing: 10) {
                Text(ReceiptPicker.instruction).voice(.body).fixedSize(horizontal: false, vertical: true)
                VStack(alignment: .leading, spacing: 0) {
                    ForEach(Array(ordered.enumerated()), id: \.element.id) { idx, o in
                        if idx > 0 { Rule() }
                        row(o, info: currentInfos[o.id] ?? ReceiptInfo())
                    }
                }
                .padding(.horizontal, 14).padding(.vertical, 4).card()
                Text(ReceiptPicker.total(ticked)).voice(.strong).fixedSize(horizontal: false, vertical: true)
            }
            Button("Add selected") {
                dismiss()
                if !ticked.isEmpty {
                    Task {
                        try? await app.folders.work.acceptReceipts(folder, ticked)
                        app.folders.word(folder) { _ in }
                    }
                }
            }
            .buttonStyle(MainButton()).disabled(selected.isEmpty)
        }
        .task(id: offers.map(\.id).joined(separator: ",")) { await loadMissing() }
        .sheet(item: $detail) { o in
            ReceiptDetailSheet(
                offer: o, zone: zone, initial: info(o), loading: fetching.contains(o.id),
                counted: Binding(
                    get: { selected.contains(o.id) },
                    set: { on in if on { selected.insert(o.id) } else { selected.remove(o.id) } }
                )
            )
        }
    }

    private func row(_ o: ReceiptOffer, info got: ReceiptInfo) -> some View {
        let on = selected.contains(o.id)
        return HStack(alignment: .center, spacing: 8) {
            Button { detail = o } label: {
                VStack(alignment: .leading, spacing: 2) {
                    Text(ReceiptPicker.title(o)).voice(.strong).multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
                    Text(ReceiptPicker.line(o, zone: zone, info: got)).voice(.small, Ink.soft).multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
                }
                .frame(maxWidth: .infinity, minHeight: 56, alignment: .leading)
                .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(ReceiptPicker.spoken(o, zone: zone, info: got))
            .accessibilityHint("Opens the receipt")
            .accessibilityAction(named: "Open") { detail = o }
            Button {
                if on { selected.remove(o.id) } else { selected.insert(o.id) }
            } label: {
                Image(systemName: on ? "checkmark.circle.fill" : "circle")
                    .font(.title2)
                    .foregroundStyle(on ? Ink.text : Ink.soft)
                    .frame(width: 44, height: 44)
                    .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(ReceiptPicker.choice)
            .accessibilityValue(on ? "ticked" : "not ticked")
            .accessibilityAddTraits(.isToggle)
        }
        .frame(minHeight: 56)
    }
}

private struct ReceiptDetailSheet: View {
    let offer: ReceiptOffer
    let zone: TimeZone
    let initial: ReceiptInfo
    let loading: Bool
    @Binding var counted: Bool
    @Environment(AppModel.self) private var app
    @State private var info: ReceiptInfo
    @State private var showMail = false
    @State private var busy = false

    init(offer: ReceiptOffer, zone: TimeZone, initial: ReceiptInfo, loading: Bool, counted: Binding<Bool>) {
        self.offer = offer; self.zone = zone; self.initial = initial; self.loading = loading
        _counted = counted; _info = State(initialValue: initial)
    }

    var body: some View {
        let d = ReceiptPicker.details(offer, zone: zone, info: info)
        SheetPage(title: showMail ? "Mail" : "Receipt") {
            if showMail {
                VStack(alignment: .leading, spacing: 12) {
                    Text(d.subject).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
                    Text([d.sender, d.whenText].filter { !$0.isEmpty }.joined(separator: ", ")).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    Rule()
                    Text(d.text.isEmpty ? "This mail has no text." : d.text).voice(.body).fixedSize(horizontal: false, vertical: true)
                    Button("Back to the receipt") { showMail = false }.buttonStyle(OutlineButton())
                }
            } else {
                VStack(alignment: .leading, spacing: 14) {
                    VStack(alignment: .leading, spacing: 0) {
                        if !d.merchant.isEmpty { detailLine("Merchant", d.merchant); Rule() }
                        detailLine("Date and time", d.whenText); Rule()
                        detailLine("Amount", d.amount)
                        if !d.place.isEmpty { Rule(); detailLine("Place", d.place) }
                        Rule(); detailLine("Mail subject", d.subject)
                        Rule(); detailLine("Sender", d.sender)
                    }
                    .padding(.horizontal, 14).padding(.vertical, 6).card()
                    if d.text.isEmpty {
                        if busy || loading {
                            Text("Loading the mail").voice(.small, Ink.soft)
                        } else {
                            Text("The mail's text is not available.").voice(.small, Ink.soft)
                        }
                    }
                    Button(ReceiptPicker.openMail) { showMail = true }.buttonStyle(OutlineButton())
                    Toggle(isOn: $counted) {
                        Text(ReceiptPicker.choice).voice(.body).fixedSize(horizontal: false, vertical: true)
                    }
                    .tint(Ink.green).frame(minHeight: 48)
                    .accessibilityValue(counted ? "ticked" : "not ticked")
                }
            }
        }
        .task(id: offer.id) {
            guard info.text.isEmpty, let m = try? await app.folders.work.mail.whole(offer.box, offer.uid) else { return }
            info = ReceiptPicker.read(m.parsed.text)
        }
    }

    private func detailLine(_ label: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(label).voice(.small, Ink.soft)
            Text(value).voice(.body).fixedSize(horizontal: false, vertical: true)
        }
        .padding(.vertical, 8)
    }
}

private struct ExpenseClaimShareSheet: View {
    let folder: Folder
    let items: [FolderExpenses.ExpenseItem]
    @Environment(AppModel.self) private var app
    @State private var pdfUrl: URL?
    @State private var csvUrl: URL?
    @State private var busy = false
    @State private var fault = ""

    var body: some View {
        SheetPage(title: "Share for an expense claim") {
            Text("Includes totals by currency, every day's expenses, and numbered receipt attachments.").voice(.small, Ink.soft)
            if !fault.isEmpty { NoteCard(color: Ink.amber, title: fault) }
            if busy { Text("Preparing files").voice(.small, Ink.soft) }
            if let pdfUrl {
                ShareLink(item: pdfUrl) { Text("Share PDF with receipts") }.buttonStyle(MainButton())
            } else {
                Button("Prepare PDF with receipts") { makePdf() }.buttonStyle(MainButton()).disabled(busy)
            }
            if let csvUrl {
                ShareLink(item: csvUrl) { Text("Share CSV") }.buttonStyle(OutlineButton())
            } else {
                Button("Prepare CSV") { makeCsv() }.buttonStyle(OutlineButton()).disabled(busy)
            }
        }
    }

    private func makePdf() {
        busy = true; fault = ""
        Task {
            defer { busy = false }
            do {
                let (data, _) = try await FolderExpenses.makeClaimPdf(folderName: folder.shown, items: items, store: app.store)
                let dir = URL.temporaryDirectory.appending(path: "expense-claim"), url = dir.appending(path: DocExport.fileName("\(folder.shown)-expenses") + ".pdf")
                try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
                try data.write(to: url, options: .completeFileProtection)
                pdfUrl = url
            } catch { fault = "Could not make the PDF." }
        }
    }

    private func makeCsv() {
        do {
            let text = FolderExpenses.csv(items)
            let dir = URL.temporaryDirectory.appending(path: "expense-claim"), url = dir.appending(path: DocExport.fileName("\(folder.shown)-expenses") + ".csv")
            try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            try Data(text.utf8).write(to: url, options: .completeFileProtection)
            csvUrl = url
        } catch { fault = "Could not make the CSV." }
    }
}
