import SwiftUI

/// The reply to a step that asks the person to write back. Choose the words, read the draft that the server wrote, then send it through the
/// gate of every mail, save it as a draft, copy it or open it in the mail app. Nothing leaves the iPhone before Send is confirmed.
struct FolderReplySheet: View {
    let folder: Folder, entry: FolderEntry
    let done: (String) -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var chosen: String?
    @State private var showBox: Bool
    @State private var words = ""
    @State private var phase = "choose"
    @State private var draft: FolderReplyDraft?
    @State private var to = ""
    @State private var subject = ""
    @State private var mailText = ""
    @State private var line = ""
    @State private var fault = ""
    @State private var question: Question?
    @State private var over = false
    private struct Question { let tool: String, call: Arguments, words: String, sends: Bool }

    init(folder: Folder, entry: FolderEntry, done: @escaping (String) -> Void) {
        self.folder = folder; self.entry = entry; self.done = done
        _showBox = State(initialValue: FolderReply.options(entry).isEmpty)
    }

    private var state: FolderState { FolderState(folder.mails, folder.entries, zone: .current) }
    private var sourceMail: FolderMail? { FolderReply.source(state, entry) }
    private var options: [ReplyOption] { FolderReply.options(entry) }
    private var box: Mailbox? { sourceMail.flatMap { app.mail[$0.box] } }
    private func may(_ tool: String) -> Bool { Tools.named(tool).map { app.settings.level($0) != .off } ?? false }
    private var ready: Bool { box.map(app.mail.works) == true }
    private var canSend: Bool { ready && box?.send == true && may(MailTools.send) }
    private var canSave: Bool { ready && box?.read == true && may(MailTools.draft) }
    private var sendOff: Bool { ready && box?.send != true }
    private var hasMailApp: Bool { UIApplication.shared.canOpenURL(URL(string: "mailto:")!) }

    var body: some View {
        SheetPage(title: "Reply") {
            if !line.isEmpty { HStack(alignment: .firstTextBaseline, spacing: 8) { Lamp(color: Ink.amber, pulse: true); Text(line).voice(.small, Ink.soft) }.accessibilityElement(children: .combine) }
            if !fault.isEmpty { Text(fault).voice(.body, Ink.redText) }
            if let q = question { asks(q) }
            else if sourceMail == nil { Text("That step can no longer be answered by mail.").voice(.body) }
            else if phase == "choose" { choose }
            else if draft != nil { fields }
            else if !fault.isEmpty { Button("Try again") { write() }.buttonStyle(MainButton()) }
        }
        .interactiveDismissDisabled(line == "Sending")
    }

    private var choose: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(entry.words).voice(.strong).fixedSize(horizontal: false, vertical: true)
            Text("\"\(entry.quote)\"").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            ForEach(options, id: \.words) { opt in
                VStack(alignment: .leading, spacing: 2) {
                    if chosen == opt.words {
                        Button(opt.words) { chosen = nil }.buttonStyle(MainButton()).accessibilityAddTraits(.isSelected)
                    } else {
                        Button(opt.words) { chosen = opt.words }.buttonStyle(OutlineButton())
                    }
                    Text("\"\(opt.quote)\"").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                }
            }
            if !options.isEmpty { Button("Something else") { showBox = true }.buttonStyle(OutlineButton()) }
            if showBox {
                Text("Your words").voice(.smallStrong)
                TextField("", text: $words, prompt: Text(options.isEmpty ? "Write your answer" : "Something else, in your own words").foregroundStyle(Ink.faint), axis: .vertical)
                    .voice(.body).lineLimit(3...10).padding(.horizontal, 12).padding(.vertical, 10).frame(minHeight: 48).card(Ink.edge).accessibilityLabel("Your words")
            }
            Button("Write") { write() }
                .buttonStyle(MainButton())
                .disabled(line == "Your server is writing the answer" || (chosen == nil && !(showBox && !words.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)))
        }
    }

    private var fields: some View {
        VStack(alignment: .leading, spacing: 12) {
            field("To", Binding(get: { to }, set: { to = $0.replacingOccurrences(of: "\n", with: "") })).keyboardType(.emailAddress).textInputAutocapitalization(.never).autocorrectionDisabled()
            field("Subject", Binding(get: { subject }, set: { subject = $0.replacingOccurrences(of: "\n", with: " ") }))
            field("Mail", Binding(get: { mailText }, set: { mailText = $0 }), 4...30)
            if let m = sourceMail {
                Text("Your server wrote this from the mail and your choice. It answers \(FolderWords.from(m))'s mail of \(FolderWords.day(m.at)).").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
            if sendOff { Text("Sending is off for this mailbox. Turn it on in Connections.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            if !over {
                if canSend {
                    Button("Send") { asking("send") }.buttonStyle(MainButton()).disabled(!whole)
                    if canSave { Button("Save as draft") { asking("drafts") }.buttonStyle(OutlineButton()).disabled(!whole) }
                    Button("Copy") { copy() }.buttonStyle(OutlineButton()).disabled(!line.isEmpty)
                    Text("Opening in the mail app cannot set the sender or the thread.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                } else {
                    if canSave { Button("Save as draft") { asking("drafts") }.buttonStyle(MainButton()).disabled(!whole) }
                    if hasMailApp && may(MailTools.draft) && (canSave || !ready) { Button("Open in mail app") { asking("open") }.buttonStyle(OutlineButton()).disabled(!line.isEmpty) }
                    if canSave || hasMailApp { Button("Copy") { copy() }.buttonStyle(OutlineButton()).disabled(!line.isEmpty) }
                    else { Button("Copy") { copy() }.buttonStyle(MainButton()).disabled(!line.isEmpty) }
                }
            }
            Button("Change the choice") { phase = "choose"; fault = "" }.buttonStyle(WordButton(color: Ink.soft))
        }
    }
    private var whole: Bool { line.isEmpty && !to.trimmingCharacters(in: .whitespaces).isEmpty && !mailText.trimmingCharacters(in: .whitespaces).isEmpty }
    private func field(_ name: String, _ words: Binding<String>, _ lines: ClosedRange<Int> = 1...3) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(name).voice(.smallStrong)
            TextField(name, text: words, axis: .vertical).voice(.body).lineLimit(lines).padding(.horizontal, 12).padding(.vertical, 10).frame(minHeight: 48).card(Ink.edge).accessibilityLabel(name)
        }
    }
    private func asks(_ q: Question) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            VStack(alignment: .leading, spacing: 4) {
                let l = q.words.split(separator: "\n", maxSplits: 1).map(String.init)
                Text(l.first ?? "").voice(.strong)
                if l.count > 1 { Text(l[1]).voice(.small, Ink.soft) }
                ForEach(Array(q.words.split(separator: "\n").dropFirst(1).dropFirst().map(String.init).enumerated()), id: \.offset) { _, t in Text(t).voice(.small) }
                if !q.sends { Text(mailText).voice(.body).padding(.top, 8) }
            }
            .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber, fill: Ink.amberFill)
            .accessibilityElement(children: .combine).accessibilityLabel("Permission request. \(q.words)")
            Pair {
                Button("Not now") { question = nil }.buttonStyle(OutlineButton())
                Button(q.sends ? "Send it" : "Save it") { go(q) }.buttonStyle(MainButton())
            }
            if q.sends { Button("Always for this tool") { app.settings.levels[MailTools.send] = .auto; go(q) }.buttonStyle(WordButton(color: Ink.text)) }
        }
    }

    private func why(_ e: any Error) -> String { app.told(e, "That did not work.") }
    private func write() {
        guard let option = options.first(where: { $0.words == chosen }) else {
            askingWrite(nil); return
        }
        askingWrite(option)
    }
    private func askingWrite(_ option: ReplyOption?) {
        line = "Your server is writing the answer"; fault = ""
        Task {
            do {
                let d = try await app.folders.work.replyDraft(folder.id, step: entry.id, option: option, words: showBox ? words : "")
                draft = d; to = d.to; subject = d.subject; mailText = d.body; phase = "read"
            } catch {
                if !Task.isCancelled {
                    let said = why(error); fault = said
                    if said.contains("Your server wrote nothing") { mailText = ""; words = ""; showBox = true; phase = "choose" }
                }
            }
            line = ""
        }
    }
    private func copy() {
        UIPasteboard.general.string = ["To: \(to)", "Subject: \(subject)", "", mailText].joined(separator: "\n")
        AccessibilityNotification.Announcement("Copied").post()
        dismiss(); done("Copied")
    }
    private func asking(_ tool: String) {
        guard let d = draft else { return }
        doing("Looking up the mail that it answers") {
            var call = try await app.folders.work.replyCall(folder.id, d)
            if tool != "send" { call = call.with("mode", tool == "open" ? "app" : "drafts") }
            let toolName = tool == "send" ? MailTools.send : MailTools.draft
            let s = try app.mail.desk.settled(call, sends: tool == "send")
            let level = Tools.named(toolName).map { app.settings.level($0) } ?? .ask
            if tool == "send", !s.asks, app.settings.autoMode || level == .auto { go(Question(tool: tool, call: s.arguments, words: s.question, sends: true)) }
            else { question = Question(tool: tool, call: s.arguments, words: s.question, sends: tool == "send") }
        }
    }
    private func go(_ q: Question) {
        question = nil
        doing(q.tool == "send" ? "Sending" : q.tool == "open" ? "Opening your mail app" : "Saving") {
            let desk = app.mail.desk
            if q.tool == "send" {
                let id = JSON.parse(try await desk.send(q.call))?["message_id"]?.text ?? ""
                if let d = draft { app.folders.word(folder) { $0.replySent(folder, d, id) } }
                dismiss(); done("Sent")
            } else {
                _ = try await desk.draft(q.call)
                dismiss(); done(q.tool == "open" ? "Opened in your mail app" : "Draft saved")
            }
        }
    }
    private func doing(_ what: String, _ act: @escaping () async throws -> Void) {
        line = what; fault = ""
        Task {
            do { try await act() } catch { over = (error as? MailFault)?.kind == .unsure; fault = over ? MailFault.unsure.told("") : why(error) }
            line = ""
        }
    }
}
