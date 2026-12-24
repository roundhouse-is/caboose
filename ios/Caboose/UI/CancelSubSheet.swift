import SwiftUI
import UIKit

/// The words of the browser panel when Write to cancel opened the provider's cancel page. As on Android.
nonisolated enum CancelSubWords {
    static let errand = Errand(what: "Do what the page asks, then go back to the bill.", back: "Back to the bill")
}

/// Opens the provider's cancel page in Caboose's browser, with the way back to the bill.
func openCancelPage(_ url: String) {
    Browser.shared.openForUser(url, errand: CancelSubWords.errand)
}

/// The cancellation mail written from the contract. The sheet shows the whole mail before anything is sent, and Send goes through email.send
/// with the same account and ask as every mail. With no mailbox that can send it offers Save as draft, Open in mail app or Copy.
struct CancelSubSheet: View {
    let folder: Folder
    let stepId: Int
    let done: (String) -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var to: String
    @State private var subject: String
    @State private var mailText: String
    @State private var line = ""
    @State private var fault = ""
    @State private var over = false

    init(folder: Folder, stepId: Int, done: @escaping (String) -> Void) {
        self.folder = folder; self.stepId = stepId; self.done = done
        let state = FolderState(folder.mails, folder.entries), today = Day(.now, state.zone)
        let c = BillCases.of(state, zone: state.zone, today: today).first { $0.id == stepId }
        let sub = c.map { BillSubs.sub($0, today) }, draft = sub.map(BillSubs.cancelDraft)
        let mail = folder.entries.first { $0.id == stepId }.flatMap { e in folder.mails.first { $0.id == e.mail } }
        _subject = State(initialValue: draft?.subject ?? "")
        _mailText = State(initialValue: draft?.body ?? "")
        _to = State(initialValue: MailBuilder.shown(mail?.sender.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""))
    }

    private var state: FolderState { FolderState(folder.mails, folder.entries) }
    private var today: Day { Day(.now, state.zone) }
    private var sub: BillSubs.Sub? {
        BillCases.of(state, zone: state.zone, today: today).first { $0.id == stepId }.map { BillSubs.sub($0, today) }
    }
    private var mail: FolderMail? { folder.entries.first { $0.id == stepId }.flatMap { e in folder.mails.first { $0.id == e.mail } } }
    private var box: Mailbox? { app.mail.all.first(where: { app.mail.works($0) }) ?? app.mail.all.first }
    private func may(_ tool: String) -> Bool { Tools.named(tool).map { app.settings.level($0) != .off } ?? false }
    private var ready: Bool { box.map(app.mail.works) == true }
    private var canSend: Bool { ready && box?.send == true && may(MailTools.send) }
    private var canSave: Bool { ready && box?.read == true && may(MailTools.draft) }
    private var sendOff: Bool { ready && box?.send != true }
    private var hasMailApp: Bool { UIApplication.shared.canOpenURL(URL(string: "mailto:")!) }
    var body: some View {
        SheetPage(title: sub.map { "Cancel \($0.name)" } ?? "Cancel subscription") {
            if !line.isEmpty { HStack(alignment: .firstTextBaseline, spacing: 8) { Lamp(color: Ink.amber, pulse: true); Text(line).voice(.small, Ink.soft) }.accessibilityElement(children: .combine) }
            if !fault.isEmpty { Text(fault).voice(.body, Ink.redText) }
            if let sub, !over {
                Text("Written from the contract. Check it before you send it." + (sendOff ? " Sending is off for this mailbox. Turn it on in Connections." : ""))
                    .voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                value("From", box?.address ?? "")
                field("To", Binding(get: { to }, set: { to = $0.replacingOccurrences(of: "\n", with: "") })).keyboardType(.emailAddress).textInputAutocapitalization(.never).autocorrectionDisabled()
                field("Subject", Binding(get: { subject }, set: { subject = $0.replacingOccurrences(of: "\n", with: " ") }))
                field("Mail", Binding(get: { mailText }, set: { mailText = $0 }), 4...30)
                if canSend {
                    Button("Send it") { act(nil, sending: true, "Sending", "Sent") }.buttonStyle(MainButton()).disabled(!whole)
                    Button { app.settings.levels[MailTools.send] = .auto; act(nil, sending: true, "Sending", "Sent") } label: {
                        Text("Always for this tool").underline().voice(.smallStrong, whole ? Ink.text : Ink.faint)
                            .multilineTextAlignment(.center).frame(maxWidth: .infinity, minHeight: 44).contentShape(.rect)
                    }
                    .buttonStyle(.plain).disabled(!whole)
                    if canSave { Button("Save as draft") { act("drafts", sending: false, "Saving", "Draft saved") }.buttonStyle(OutlineButton()).disabled(!whole) }
                    Button("Copy") { copy() }.buttonStyle(OutlineButton()).disabled(!line.isEmpty)
                } else {
                    if canSave { Button("Save as draft") { act("drafts", sending: false, "Saving", "Draft saved") }.buttonStyle(MainButton()).disabled(!whole) }
                    if hasMailApp && may(MailTools.draft) && (canSave || !ready) { Button("Open in mail app") { act("app", sending: false, "Opening your mail app", "Opened in your mail app") }.buttonStyle(OutlineButton()).disabled(!line.isEmpty) }
                    Button("Copy") { copy() }.buttonStyle(MainButton()).disabled(!line.isEmpty)
                }
            } else if sub == nil {
                Text("That subscription is no longer in this folder.").voice(.body)
            }
        }
        .interactiveDismissDisabled(line == "Sending")
    }
    private var whole: Bool { line.isEmpty && !to.trimmingCharacters(in: .whitespaces).isEmpty && !mailText.trimmingCharacters(in: .whitespaces).isEmpty }

    private func value(_ name: String, _ words: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Stencil(name, Ink.soft)
            Text(words.isEmpty ? "No mail account" : words).voice(.body).frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityLabel("\(name): \(words)")
        }
    }
    private func field(_ name: String, _ words: Binding<String>, _ lines: ClosedRange<Int> = 1...5) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Stencil(name, Ink.soft)
            TextField(name, text: words, axis: .vertical).voice(.body).lineLimit(lines).padding(.horizontal, 12).padding(.vertical, 10).frame(minHeight: 48).card(Ink.edge).accessibilityLabel(name)
        }
    }
    private func why(_ e: any Error) -> String { app.told(e, "That did not work.") }
    private func copy() {
        UIPasteboard.general.string = ["To: \(to.trimmingCharacters(in: .whitespaces))", "Subject: \(subject.trimmingCharacters(in: .whitespaces))", "", mailText.trimmingCharacters(in: .whitespaces)].joined(separator: "\n")
        AccessibilityNotification.Announcement("Copied").post()
        dismiss(); done("Copied")
    }
    private func act(_ mode: String?, sending: Bool, _ what: String, _ said: String) {
        doing(what) {
            guard var call = Arguments(JSON.obj(("to", .string(to.trimmingCharacters(in: .whitespaces))), ("subject", .string(subject.trimmingCharacters(in: .whitespaces))), ("body", .string(mailText.trimmingCharacters(in: .whitespaces)))).encoded) else { return }
            if let box { call = call.with("account", box.address) }
            if let mode { call = call.with("mode", mode) }
            let settled = try app.mail.desk.settled(call, sends: sending)
            if sending {
                _ = try await app.mail.desk.send(settled.arguments)
            } else {
                _ = try await app.mail.desk.draft(settled.arguments)
            }
            dismiss(); done(said)
        }
    }
    private func doing(_ what: String, _ act: @escaping () async throws -> Void) {
        line = what; fault = ""
        Task {
            do { try await act() } catch { over = (error as? MailFault)?.kind == .unsure; fault = over ? MailFault(.unsure, "").told("") : why(error) }
            line = ""
        }
    }
}
