import Photos
import SwiftUI

/// A file on its way to another app. It lies in a folder that iOS clears.
enum BillFile {
    static func write(_ d: Data, _ name: String) -> URL? {
        let folder = URL.temporaryDirectory.appending(path: "bills"), u = folder.appending(path: name)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return (try? d.write(to: u, options: .completeFileProtection)) == nil ? nil : u
    }
    /// False when iOS does not let Caboose add to Photos.
    static func photo(_ d: Data) async -> Bool {
        guard [.authorized, .limited].contains(await PHPhotoLibrary.requestAuthorization(for: .addOnly)) else { return false }
        return await add(d)
    }
    @concurrent private nonisolated static func add(_ d: Data) async -> Bool {
        (try? await PHPhotoLibrary.shared().performChanges { PHAssetCreationRequest.forAsset().addResource(with: .photo, data: d, options: nil) }) != nil
    }
}

/// The frame of the sheets of a bill.
private struct BillPage<Content: View>: View {
    let title: String
    @ViewBuilder let content: Content
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        NavigationStack {
            ScrollView { VStack(alignment: .leading, spacing: 16) { content }.padding(20).frame(maxWidth: .infinity, alignment: .leading) }
                .scrollDismissesKeyboard(.interactively).grounded().navigationTitle(title).toolbarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) } }
        }
    }
}

/// Each detail with a button of its own. The sheet stays, because a bank app asks for one after the other.
struct BillCopy: View {
    let bill: Bill, took: () -> Void
    @State private var copied: String?
    private var rows: [(name: String, shown: String, copy: String)] {
        let all: [(String, String?, String?)] = [
            ("Payee", bill.payee.value, bill.payee.value), ("Account", bill.account.value.map(PaymentPicture.spaced), bill.account.value),
            ("Amount", bill.money, bill.amount.value.map { $0.replacingOccurrences(of: ".", with: Locale.current.decimalSeparator ?? ".") }), ("Reference", bill.reference.value, bill.reference.value),
        ]
        return all.compactMap { n, s, c in if let s, let c { (n, s, c) } else { nil } }
    }
    var body: some View {
        BillPage(title: "Copy details") {
            Text("Copy one, paste it in your bank app, and come back for the next.").voice(.small, Ink.soft)
            VStack(spacing: 0) { ForEach(rows, id: \.name) { r in if r.name != rows[0].name { Rule() }; row(r.name, r.shown, r.copy) } }.card(Ink.edge)
            if let d = BillWords.due(bill) { Text(d).voice(.body) }
        }
    }
    private func row(_ name: String, _ shown: String, _ copy: String) -> some View {
        Button { UIPasteboard.general.string = copy; copied = name; took(); AccessibilityNotification.Announcement("\(name) copied").post() } label: {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) { Text(copied == name ? "\(name), copied" : name).voice(.small, copied == name ? Ink.text : Ink.soft); Text(shown).voice(.body) }.multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: copied == name ? "checkmark" : "doc.on.doc").foregroundStyle(Ink.redText).accessibilityHidden(true)
            }
            .padding(.horizontal, 16).padding(.vertical, 12).frame(minHeight: 56).contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityLabel("Copy \(name.lowercased()), \(shown)")
    }
}

/// The code for the camera of another phone.
struct BillCodeView: View {
    let bill: Bill
    var body: some View {
        BillPage(title: "Payment code") {
            if let i = PaymentPicture.code(bill).flatMap({ PaymentPicture.square($0, side: 1_200) }) {
                Image(uiImage: i).resizable().interpolation(.none).scaledToFit().clipShape(.rect(cornerRadius: 14)).accessibilityLabel("Payment code")
            }
            Text("Scan it with the bank app on another phone.").voice(.body)
            Text([bill.payee.value, bill.money].compactMap(\.self).joined(separator: ", ")).voice(.small, Ink.soft)
        }
    }
}

/// The details as a person types them. Nothing is taken that does not pass its rule.
struct BillForm: View {
    let bill: Bill, done: (BillTyped) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var payee = ""
    @State private var account = ""
    @State private var amount = ""
    @State private var reference = ""
    @State private var hasDue = false
    @State private var due = Date.now
    @State private var fault: String?

    var body: some View {
        BillPage(title: "Details of the bill") {
            field("Payee", "The name beside the account", $payee)
            field("Account (IBAN)", "Letters and numbers as on the bill", $account).textInputAutocapitalization(.characters).autocorrectionDisabled()
            field("Amount in \(bill.currency)", "Like 84,30", $amount).keyboardType(.decimalPad)
            field("Reference", "What the bill asks you to state", $reference).autocorrectionDisabled()
            Toggle(isOn: $hasDue) { Text("It has a due date").voice(.body) }.tint(Ink.button).frame(minHeight: 48)
            if hasDue { DatePicker(selection: $due, displayedComponents: .date) { Text("Due date").voice(.body) }.tint(Ink.redText).frame(minHeight: 48) }
            if let fault { Text(fault).voice(.body, Ink.redText) }
            Button("Done", action: check).buttonStyle(MainButton())
        }
        .onAppear(perform: fill)
    }
    private func field(_ name: String, _ hint: String, _ words: Binding<String>) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(name).voice(.smallStrong)
            TextField(name, text: words, prompt: Text(hint).foregroundStyle(Ink.faint), axis: .vertical).voice(.body).lineLimit(1...3).padding(.horizontal, 12).padding(.vertical, 10).frame(minHeight: 48).card(Ink.edge).accessibilityLabel(name)
        }
    }
    private func fill() {
        payee = bill.payee.value ?? ""; reference = bill.reference.value ?? ""
        account = (bill.account.value ?? bill.wrong.first).map(PaymentPicture.spaced) ?? ""
        amount = bill.amount.value?.replacingOccurrences(of: ".", with: Locale.current.decimalSeparator ?? ".") ?? ""
        if let d = BillCheck.date(bill.due.value) { hasDue = true; due = d }
    }
    private func check() {
        func tidy(_ s: String) -> String { BillRead.tidy(s) }
        guard !tidy(payee).isEmpty, tidy(payee).count <= 70 else { return say("Type the name of the payee.") }
        guard let a = BillCheck.account(account) else { return say("This account number has a mistake in it. Compare it with the bill.") }
        // A code can leave the amount to the person, and then so can this.
        let sum = BillCheck.one(tidy(amount))
        guard sum != nil || amount.isBlank && bill.code != nil && bill.amount.value == nil else { return say("Type the amount, like 84,30.") }
        done(BillTyped(payee: tidy(payee), account: a, amount: sum.map { BillCheck.amount(cents: $0) }, reference: reference.isBlank ? nil : tidy(reference), due: hasDue ? BillCheck.day(due) : nil))
        dismiss()
    }
    private func say(_ words: String) { fault = words; AccessibilityNotification.Announcement(words).post() }
}
