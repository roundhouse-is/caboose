import SwiftUI
import UniformTypeIdentifiers

/// Trip expenses section: mail receipt offers with one-tap Add/Pick/Not these,
/// per-currency and per-day totals, Compare items requiring resolution, and Share for an expense claim.
struct FolderExpensesView: View {
    let folder: Folder
    let state: FolderState
    let open: Bool
    let onAddExpense: () -> Void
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
    private var items: [FolderExpenses.ExpenseItem] { FolderExpenses.items(state: state) }

    var body: some View {
        if !offers.isEmpty || !items.isEmpty {
            VStack(alignment: .leading, spacing: 14) {
                if !offers.isEmpty { offersCard }
                if !items.isEmpty { expensesContent }
            }
            .padding(.top, 16).padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
            .sheet(isPresented: $picking) { ReceiptOffersPickSheet(folder: folder, offers: offers) }
            .sheet(isPresented: $sharing) { ExpenseClaimShareSheet(folder: folder, items: items) }
        }
    }

    private var offersCard: some View {
        let count = offers.count
        let addLabel = count == 1 ? "Add" : count == 2 ? "Add both" : "Add all"
        return VStack(alignment: .leading, spacing: 8) {
            Text(count == 1 ? "Receipt found from your trip days" : "\(count) receipts found from your trip days").voice(.strong)
            ForEach(offers.prefix(4)) { o in
                let who = o.senderName.isBlank ? o.sender : o.senderName
                let line = [MailText.header(o.subject).isBlank ? who : MailText.header(o.subject), o.amount].filter { !$0.isEmpty }.joined(separator: " - ")
                Text(line).voice(.body)
            }
            if count > 4 { Text("And \(count - 4) more").voice(.small, Ink.soft) }
            let layout = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2)) : AnyLayout(HStackLayout(spacing: 12))
            layout {
                Button(addLabel) {
                    Task {
                        try? await app.folders.work.acceptReceipts(folder, offers)
                        app.folders.word(folder) { _ in }
                    }
                }
                .buttonStyle(WordButton(color: Ink.redText))
                if count > 1 { Button("Pick") { picking = true }.buttonStyle(WordButton(color: Ink.text)) }
                Button("Not these") { app.folders.work.dismissReceipts(folder, offers) }.buttonStyle(WordButton(color: Ink.soft))
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber, fill: Ink.amberFill)
    }

    @ViewBuilder private var expensesContent: some View {
        let totals = FolderExpenses.totals(items)
        let byDay = FolderExpenses.byDay(items)
        let uncounted = items.count { $0.needsCompare }
        HStack {
            Stencil("Expenses").accessibilityAddTraits(.isHeader)
            Spacer()
            if open { Button("Add") { onAddExpense() }.buttonStyle(WordButton(color: Ink.redText)).accessibilityLabel("Add an expense") }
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
        Button("Share for an expense claim") { sharing = true }.buttonStyle(OutlineButton())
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
                let meta = [item.paidWith, item.sourceLabel, item.duplicateNote].filter { !$0.isBlank }.joined(separator: " · ")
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

private struct ReceiptOffersPickSheet: View {
    let folder: Folder
    let offers: [ReceiptOffer]
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var selected: Set<String>

    init(folder: Folder, offers: [ReceiptOffer]) {
        self.folder = folder; self.offers = offers
        _selected = State(initialValue: Set(offers.map(\.id)))
    }

    var body: some View {
        SheetPage(title: "Trip receipts") {
            VStack(alignment: .leading, spacing: 0) {
                ForEach(Array(offers.enumerated()), id: \.element.id) { idx, o in
                    if idx > 0 { Rule() }
                    Toggle(isOn: Binding { selected.contains(o.id) } set: { if $0 { selected.insert(o.id) } else { selected.remove(o.id) } }) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(o.subject.isBlank ? "Receipt" : MailText.header(o.subject)).voice(.strong)
                            Text([o.senderName.isBlank ? o.sender : o.senderName, o.amount].filter { !$0.isEmpty }.joined(separator: " - ")).voice(.small, Ink.soft)
                        }
                    }
                    .tint(Ink.green).padding(.vertical, 6)
                }
            }
            .padding(.horizontal, 14).card()
            Button("Add selected") {
                let chosen = offers.filter { selected.contains($0.id) }
                dismiss()
                if !chosen.isEmpty {
                    Task {
                        try? await app.folders.work.acceptReceipts(folder, chosen)
                        app.folders.word(folder) { _ in }
                    }
                }
            }
            .buttonStyle(MainButton()).disabled(selected.isEmpty)
        }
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
