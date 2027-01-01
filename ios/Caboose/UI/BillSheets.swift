import CryptoKit
import Photos
import SwiftUI

/// A file on its way to another app. It lies in a folder that iOS clears.
enum BillFile {
    /// The bill itself, and not a picture of its payment.
    static let original = "Bill.pdf"
    static func write(_ d: Data, _ name: String, temporary: URL? = nil) -> URL? {
        if let temporary, !FileManager.default.fileExists(atPath: temporary.path) { return nil }
        let folder = (temporary ?? URL.temporaryDirectory).appending(path: "bills")
        let ext = (name as NSString).pathExtension.lowercased()
        let clean: Data
        let outName: String
        if Pictures.isPdf(d, fileExtension: ext) {
            clean = PdfMetadata.strip(d, keepTitle: false)
            outName = name
        } else if Pictures.isImage(d, fileExtension: ext) {
            guard let stripped = Pictures.stripMetadata(d, maxEdge: nil, quality: 0.9) else { return nil }
            clean = stripped
            outName = Pictures.renamedFileName(name, for: stripped)
        } else {
            clean = d
            outName = name
        }
        let u = folder.appending(path: outName)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return (try? clean.write(to: u, options: .completeFileProtection)) == nil ? nil : u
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
    /// Caboose only adds to Photos and never looks there, so what Photos took is trusted. Reading the library would need the person's photos, and the App Store asks why for any code that can.
    nonisolated private static func there(_ ids: [String]) async -> Set<String>? { Set(ids) }
    private nonisolated final class Made: @unchecked Sendable { var id = "" }
}

/// Each detail with a button of its own. The sheet stays, because a bank app asks for one after the other.
struct BillCopy: View {
    struct Row { let title: String, shown: String, copy: String }
    let bill: Bill
    /// What speaks against paying it, or blank.
    var warn = ""
    let took: () -> Void
    @State private var copied: String?
    @State private var taps = 0
    @Environment(\.dynamicTypeSize) private var size
    static func noun(_ title: String) -> String { title == "Reference (CRN)" ? "CRN" : title.lowercased() }
    /// The fields in the order the bank app asks for them.
    static func rows(_ bill: Bill) -> [Row] {
        func amountCopy(_ v: String) -> String {
            if bill.scheme == "nz" || bill.scheme == "au" { return v }
            return v.replacingOccurrences(of: ".", with: Locale.current.decimalSeparator ?? ".")
        }
        func row(_ title: String, _ value: String?, _ shown: String? = nil, copy: String? = nil) -> Row? {
            guard let value else { return nil }
            return Row(title: title, shown: shown ?? value, copy: copy ?? value)
        }
        let amount = bill.amount.value
        let amountShown = bill.money
        switch bill.scheme {
        case "au":
            return [row("Biller code", bill.biller.value), row("Reference (CRN)", bill.reference.value), row("Amount", amount, amountShown, copy: amount.map(amountCopy))].compactMap(\.self)
        case "nz":
            return [row("Payee", bill.payee.value), row("Account", bill.account.value, bill.account.value.map(PaymentPicture.spaced)), row("Amount", amount, amountShown, copy: amount.map(amountCopy)),
                    row("Particulars", bill.particulars.value), row("Code", bill.codeField.value), row("Reference", bill.reference.value)].compactMap(\.self)
        default:
            return [row("Payee", bill.payee.value), row(bill.scheme == "upi" ? "UPI ID" : "Account", bill.account.value, bill.account.value.map(PaymentPicture.spaced)),
                    row("Amount", amount, amountShown, copy: amount.map(amountCopy)), row("Reference", bill.reference.value)].compactMap(\.self)
        }
    }
    static func all(_ bill: Bill) -> String { rows(bill).map(\.copy).joined(separator: "\n") }
    private var rows: [Row] { Self.rows(bill) }
    var body: some View {
        SheetPage(title: "Copy details") {
            if !warn.isEmpty { Text(warn).voice(.strong).fixedSize(horizontal: false, vertical: true) }
            Text("Copy one at a time, or all in order.").voice(.small, Ink.soft)
            VStack(spacing: 0) { ForEach(Array(rows.enumerated()), id: \.offset) { i, r in if i > 0 { Rule() }; row(r) } }.card(Ink.edge)
            if let d = BillWords.due(bill) { Text(d).voice(.body) }
        }
        .task(id: taps) {
            guard taps > 0 else { return }
            if (try? await Task.sleep(for: .seconds(2))) != nil, !Task.isCancelled { copied = nil }
        }
    }
    private func row(_ r: Row) -> some View {
        Button { UIPasteboard.general.string = r.copy; copied = r.title; taps += 1; took(); AccessibilityNotification.Announcement("\(r.title) copied").post() } label: {
            // Side by side, large text leaves no room for a whole word.
            let across = size.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8)) : AnyLayout(HStackLayout(spacing: 12))
            across {
                VStack(alignment: .leading, spacing: 2) { Text(copied == r.title ? "\(r.title), copied" : r.title).voice(.small, copied == r.title ? Ink.text : Ink.soft); Text(r.shown).voice(.body) }.multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                HStack(spacing: 6) {
                    Image(systemName: copied == r.title ? "checkmark" : "doc.on.doc").foregroundStyle(Ink.redText).accessibilityHidden(true)
                    Text(copied == r.title ? "Copied" : "Copy").voice(.smallStrong, Ink.redText)
                }
            }
            .padding(.horizontal, 16).padding(.vertical, 12).frame(minHeight: 56).contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityLabel(copied == r.title ? "Copied \(Self.noun(r.title))" : "Copy \(Self.noun(r.title))")
    }
}

/// The code for the camera of another phone.
struct BillCodeView: View {
    let bill: Bill
    /// What speaks against paying it, or blank.
    var warn = ""
    var body: some View {
        SheetPage(title: "Payment code") {
            if !warn.isEmpty { Text(warn).voice(.strong).fixedSize(horizontal: false, vertical: true) }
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
    @State private var particulars = ""
    @State private var code = ""
    @State private var biller = ""
    @State private var hasDue = false
    @State private var due = Date.now
    @State private var fault: String?

    var body: some View {
        SheetPage(title: "Details of the bill") {
            field("Payee", "The name beside the account", $payee)
            if bill.scheme != "au" {
                if bill.scheme == "upi" {
                    field("UPI ID", "name@bank", $account).textInputAutocapitalization(.never).autocorrectionDisabled()
                } else {
                    field(bill.scheme == "nz" ? "Account" : "Account (IBAN)", bill.scheme == "nz" ? "01-0902-0068389-00" : "Leave it empty if the bill has none", $account).textInputAutocapitalization(.characters).autocorrectionDisabled()
                }
            }
            if bill.scheme == "au" {
                field("Biller code", "Digits from the BPAY box", $biller).keyboardType(.numberPad)
            }
            field(bill.currency.isEmpty ? "Amount" : "Amount in \(bill.currency)", "Like 84,30", $amount).keyboardType(.decimalPad)
            if bill.scheme == "nz" {
                field("Particulars", "At most 12 characters", $particulars).autocorrectionDisabled()
                field("Code", "At most 12 characters", $code).autocorrectionDisabled()
            }
            field("Reference", bill.scheme == "au" ? "The BPAY reference (CRN)" : "What the bill asks you to state", $reference).autocorrectionDisabled()
            Toggle(isOn: $hasDue) { Text("It has a due date").voice(.body) }.tint(Ink.button).frame(minHeight: 48)
            if hasDue { DatePicker(selection: $due, displayedComponents: .date) { Text("Due date").voice(.body) }.datePickerStyle(.row).tint(Ink.redText).frame(minHeight: 48) }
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
        // With two ways to read the sum the person types it, and does not confirm the first by saving another field.
        amount = bill.asksSum ? "" : bill.amount.value?.replacingOccurrences(of: ".", with: Locale.current.decimalSeparator ?? ".") ?? ""
        particulars = bill.particulars.value ?? ""; code = bill.codeField.value ?? ""; biller = bill.biller.value ?? ""
        if let d = BillCheck.date(bill.due.value) { hasDue = true; due = d }
    }
    private func check() {
        func tidy(_ s: String) -> String { BillRead.tidy(s) }
        guard !tidy(payee).isEmpty, tidy(payee).count <= 70 else { return say("Type the name of the payee.") }
        var accountNumber = ""
        if bill.scheme != "au" {
            guard let a = account.isBlank && bill.scheme == nil ? "" : BillTyped.account(account, scheme: bill.scheme) else { return say(bill.scheme == "upi" ? "This UPI ID has a mistake in it. Compare it with the bill." : "This account number has a mistake in it. Compare it with the bill, or leave it empty if it is no IBAN.") }
            accountNumber = a
        }
        var billerCode: String?
        if bill.scheme == "au" {
            let d = biller.filter { !$0.isWhitespace }
            guard (2...12).contains(d.count), d.allSatisfy(\.isNumber) else { return say("The BPAY biller code is digits only.") }
            billerCode = d
        }
        if tidy(particulars).count > 12 || tidy(code).count > 12 { return say("Particulars and code have at most 12 characters.") }
        // A code can leave the amount to the person, and then so can this.
        let sum = BillCheck.one(tidy(amount))
        guard sum != nil || amount.isBlank && bill.code != nil && bill.amount.value == nil else { return say("Type the amount, like 84,30.") }
        done(BillTyped(payee: tidy(payee), account: accountNumber, amount: sum.map { BillCheck.amount(cents: $0) }, reference: reference.isBlank ? nil : tidy(reference), due: hasDue ? BillCheck.day(due) : nil,
                       particulars: bill.scheme == "nz" && !tidy(particulars).isEmpty ? tidy(particulars) : nil, code: bill.scheme == "nz" && !tidy(code).isEmpty ? tidy(code) : nil, biller: billerCode))
        dismiss()
    }
    private func say(_ words: String) { fault = words; AccessibilityNotification.Announcement(words).post() }
}
