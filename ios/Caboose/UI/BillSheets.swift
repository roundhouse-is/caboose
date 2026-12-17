import CryptoKit
import Photos
import SwiftUI

/// A file on its way to another app. It lies in a folder that iOS clears.
enum BillFile {
    static func write(_ d: Data, _ name: String) -> URL? {
        let folder = URL.temporaryDirectory.appending(path: "bills"), u = folder.appending(path: name)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return (try? d.write(to: u, options: .completeFileProtection)) == nil ? nil : u
    }
    static let off = "Photos is off for Caboose. Turn it on in the Settings app, or copy the details."
    nonisolated static let unsure = ToolFault("I could not confirm it was saved. Photos did not answer in time. Saving again looks first and does not save it twice.")
    private static let saves = Unsure<String>(unsure)
    /// Nil when it is in Photos, else what to tell. A new try after one that Photos did not confirm does not save the same picture twice.
    static func photo(_ d: Data) async -> String? {
        guard [.authorized, .limited].contains(await PHPhotoLibrary.requestAuthorization(for: .addOnly)) else { return off }
        let key = SHA256.hash(data: d).map { String(format: "%02x", $0) }.joined()
        do { _ = try await saves.save([key], there: there) { keys in [keys[0]: try await add(d)] } } catch { return error.told(off) }
        return nil
    }
    /// The local identifier of the new picture.
    @concurrent private nonisolated static func add(_ d: Data) async throws -> String {
        let made = Made()
        do {
            try await PHPhotoLibrary.shared().performChanges {
                let r = PHAssetCreationRequest.forAsset()
                r.addResource(with: .photo, data: d, options: nil)
                made.id = r.placeholderForCreatedAsset?.localIdentifier ?? ""
            }
        } catch { throw ToolFault("Photos did not take the picture. Try again, or copy the details.") }
        return made.id
    }
    /// Access that can only add cannot look, and what Photos took then is trusted.
    nonisolated private static func there(_ ids: [String]) async -> Set<String>? {
        guard [.authorized, .limited].contains(PHPhotoLibrary.authorizationStatus(for: .readWrite)) else { return Set(ids) }
        var found = Set<String>()
        PHAsset.fetchAssets(withLocalIdentifiers: ids, options: nil).enumerateObjects { a, _, _ in found.insert(a.localIdentifier) }
        return found
    }
    private nonisolated final class Made: @unchecked Sendable { var id = "" }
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
        SheetPage(title: "Copy details") {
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
        SheetPage(title: "Payment code") {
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
        SheetPage(title: "Details of the bill") {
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
