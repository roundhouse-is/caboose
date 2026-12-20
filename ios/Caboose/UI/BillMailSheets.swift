import SwiftUI

/// UI state for checking a shared bank statement once in memory.
enum StatementUi: Equatable, Identifiable {
    case reading
    case ready([BillStatement.Match])
    case serverError

    var id: String {
        switch self {
        case .reading: "reading"
        case .ready(let m): "ready-\(m.count)"
        case .serverError: "error"
        }
    }
}

/// Review sheet for matches read from a shared bank statement.
/// The statement is read once in memory and never kept. Nothing is marked paid until the person confirms.
struct BillStatementSheet: View {
    let state: StatementUi
    let onConfirm: ([BillStatement.Match]) -> Void
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    @ScaledMetric(relativeTo: .body) private var boxSize: CGFloat = 22
    @ScaledMetric(relativeTo: .body) private var lampSize: CGFloat = 9
    @State private var picked = Set<Int>()

    private var matches: [BillStatement.Match] {
        if case .ready(let m) = state { return m }
        return []
    }

    var body: some View {
        let today = Day(.now, .current)
        SheetPage(title: "From your statement") {
            switch state {
            case .reading:
                HStack(alignment: .firstTextBaseline, spacing: 10) {
                    Lamp(color: Ink.amber, pulse: true, size: min(lampSize, 16)).firstLine(of: .strong)
                    Text("Reading your statement").voice(.strong).fixedSize(horizontal: false, vertical: true)
                }
                Text("It is read once and is not kept.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            case .serverError:
                Text("Your server did not answer, so this statement could not be read.").voice(.body).fixedSize(horizontal: false, vertical: true)
                Text("The statement was not kept.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                Button("Close") { dismiss() }.buttonStyle(MainButton())
            case .ready(let list):
                Text("This statement was read once and was not kept.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                if list.isEmpty {
                    Text("No open bills matched this statement.").voice(.body).fixedSize(horizontal: false, vertical: true)
                    Button("Close") { dismiss() }.buttonStyle(MainButton())
                } else {
                    VStack(alignment: .leading, spacing: 0) {
                        ForEach(Array(list.enumerated()), id: \.element.caseId) { i, m in
                            if i > 0 { Rule() }
                            let on = picked.contains(m.caseId)
                            let dayText = FolderCheck.date(m.day).map { FolderBill.day($0, today) } ?? m.day
                            Button {
                                if on { picked.remove(m.caseId) } else { picked.insert(m.caseId) }
                            } label: {
                                HStack(alignment: .top, spacing: 14) {
                                    let side = min(boxSize, 32)
                                    let mark = side * 0.55
                                    ZStack {
                                        RoundedRectangle(cornerRadius: 5).fill(on ? Ink.text : Color.clear)
                                        RoundedRectangle(cornerRadius: 5).strokeBorder(on ? Ink.text : Ink.soft, lineWidth: 2)
                                        if on { Image(systemName: "checkmark").resizable().scaledToFit().frame(width: mark, height: mark).fontWeight(.bold).foregroundStyle(Ink.ground) }
                                    }
                                    .frame(width: side, height: side)
                                    .padding(.top, 4)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(m.caseName).voice(.strong).fixedSize(horizontal: false, vertical: true)
                                        Text([m.amount, dayText].filter { !$0.isEmpty }.joined(separator: ", ")).voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true)
                                        if !m.reference.isEmpty { Text("Reference \(m.reference)").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                                    }
                                    .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                                }
                                .padding(.horizontal, 14).padding(.vertical, 12).frame(maxWidth: .infinity, minHeight: 56, alignment: .leading).contentShape(.rect)
                            }
                            .buttonStyle(.plain)
                            .accessibilityElement(children: .combine)
                            .accessibilityAddTraits(on ? [.isButton, .isSelected] : .isButton)
                        }
                    }
                    .card()
                    let chosen = list.filter { picked.contains($0.caseId) }
                    let label = chosen.count == 1 ? "Mark 1 bill paid" : "Mark \(chosen.count) bills paid"
                    if type.isAccessibilitySize {
                        VStack(spacing: 8) {
                            Button(label) { onConfirm(chosen) }.buttonStyle(MainButton(wrap: true)).disabled(chosen.isEmpty)
                            Button("Cancel") { dismiss() }.buttonStyle(OutlineButton(wrap: true))
                        }
                    } else {
                        Pair {
                            Button("Cancel") { dismiss() }.buttonStyle(OutlineButton())
                            Button(label) { onConfirm(chosen) }.buttonStyle(MainButton()).disabled(chosen.isEmpty)
                        }
                    }
                }
            }
        }
        .onAppear { picked = Set(matches.map(\.caseId)) }
        .onChange(of: state) { _, next in
            if case .ready(let list) = next { picked = Set(list.map(\.caseId)) }
        }
    }
}

/// Editable mail sheet for "I paid, write to them". Sends only through email.send after the person approves
/// (ADR 0003). Falls back to Save as draft, Open in mail app, or Copy when sending is off or no mailbox exists.
struct BillPaidMailSheet: View {
    let folder: Folder
    let caseName: String
    let initial: BillMail.PaidDraft
    let boxId: Int
    let onDone: (String) -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    @ScaledMetric(relativeTo: .body) private var lampSize: CGFloat = 9

    @State private var to: String
    @State private var subject: String
    @State private var bodyText: String
    @State private var line = ""
    @State private var fault = ""
    @State private var confirmSend: Bool? = nil

    init(folder: Folder, caseName: String, initial: BillMail.PaidDraft, boxId: Int, onDone: @escaping (String) -> Void) {
        self.folder = folder; self.caseName = caseName; self.initial = initial; self.boxId = boxId; self.onDone = onDone
        _to = State(initialValue: initial.to)
        _subject = State(initialValue: initial.subject)
        _bodyText = State(initialValue: initial.body)
    }

    private var box: Mailbox? {
        app.mail.all.first { $0.id == boxId } ?? app.mail.all.first { app.mail.works($0) }
    }
    private var ready: Bool { box.map { app.mail.works($0) } ?? false }
    private var canSend: Bool { ready && box?.send == true && (Tools.named(MailTools.send).map { app.settings.level($0) != .off } ?? false) }
    private var canSave: Bool { ready && box?.read == true && (Tools.named(MailTools.draft).map { app.settings.level($0) != .off } ?? false) }
    private var sendOff: Bool { ready && box?.send != true }

    var body: some View {
        NavigationStack {
            ScrollViewReader { proxy in
                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        if !line.isEmpty {
                            HStack(alignment: .firstTextBaseline, spacing: 10) {
                                Lamp(color: Ink.amber, pulse: true, size: min(lampSize, 16)).firstLine(of: .strong)
                                Text(line).voice(.strong).fixedSize(horizontal: false, vertical: true)
                            }
                        }
                        if !fault.isEmpty { NoteCard(color: Ink.amber, title: fault) }
                        if let sending = confirmSend {
                            VStack(alignment: .leading, spacing: 6) {
                                Text(sending ? "Send this mail?" : "Save this draft?").voice(.strong)
                                if let box { Text("From: \(WrapWords.email(box.address))").voice(.body).fixedSize(horizontal: false, vertical: true) }
                                Text("To: \(WrapWords.email(to.trimmingCharacters(in: .whitespacesAndNewlines)))").voice(.body).fixedSize(horizontal: false, vertical: true)
                                Text("Subject: \(subject.trimmingCharacters(in: .whitespacesAndNewlines))").voice(.body).fixedSize(horizontal: false, vertical: true)
                                Text(bodyText.trimmingCharacters(in: .whitespacesAndNewlines)).voice(.body).fixedSize(horizontal: false, vertical: true)
                            }
                            .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber)
                            if type.isAccessibilitySize {
                                VStack(spacing: 8) {
                                    Button(sending ? "Send it" : "Save draft") { execute(send: sending) }.buttonStyle(MainButton(wrap: true)).disabled(!line.isEmpty)
                                    Button("Back") { confirmSend = nil }.buttonStyle(OutlineButton(wrap: true)).disabled(!line.isEmpty)
                                }
                            } else {
                                Pair {
                                    Button("Back") { confirmSend = nil }.buttonStyle(OutlineButton()).disabled(!line.isEmpty)
                                    Button(sending ? "Send it" : "Save draft") { execute(send: sending) }.buttonStyle(MainButton()).disabled(!line.isEmpty)
                                }
                            }
                        } else {
                            VStack(alignment: .leading, spacing: 8) {
                                if let box {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Stencil("From")
                                        Text(WrapWords.email(box.address)).voice(.body).fixedSize(horizontal: false, vertical: true)
                                    }
                                }
                                field("To", "Address", $to)
                                field("Subject", "Subject", $subject)
                                field("Mail", "Message", $bodyText, lines: 3...8)
                                if sendOff { Text("Sending is off for this mailbox. Turn it on in Connections.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                                if canSend {
                                    Button("Send mail") { confirmSend = true }
                                        .buttonStyle(MainButton(wrap: true))
                                        .disabled(!line.isEmpty || to.isBlank || bodyText.isBlank)
                                }
                                if canSave {
                                    Button("Save as draft") { confirmSend = false }
                                        .buttonStyle(OutlineButton(wrap: true))
                                        .disabled(!line.isEmpty || to.isBlank)
                                }
                                Button("Open in mail app") { openMailApp() }.buttonStyle(OutlineButton(wrap: true)).disabled(!line.isEmpty)
                                Button("Copy") {
                                    UIPasteboard.general.string = "Subject: \(subject.trimmingCharacters(in: .whitespacesAndNewlines))\n\n\(bodyText.trimmingCharacters(in: .whitespacesAndNewlines))"
                                    dismiss()
                                    onDone("Copied")
                                }
                                .buttonStyle(OutlineButton(wrap: true))
                                Button("Cancel") { dismiss() }.buttonStyle(OutlineButton(wrap: true))
                            }
                        }
                    }
                    .id("top")
                    .padding(20)
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .scrollDismissesKeyboard(.interactively).scrollIndicators(.visible).grounded()
                .navigationTitle("Write to \(caseName)").toolbarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) } }
                .onChange(of: confirmSend) { _, _ in proxy.scrollTo("top", anchor: .top) }
            }
        }
    }

    private func field(_ name: String, _ hint: String, _ binding: Binding<String>, lines: ClosedRange<Int> = 1...3) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Stencil(name)
            TextField(name, text: binding, prompt: Text(hint).foregroundStyle(Ink.faint), axis: .vertical)
                .voice(.body).lineLimit(lines).padding(.horizontal, type.isAccessibilitySize ? 8 : 12).padding(.vertical, 8).frame(minHeight: 44).card(Ink.edge)
                .accessibilityLabel(name)
        }
    }

    private func execute(send: Bool) {
        guard let box else { return }
        confirmSend = nil
        line = send ? "Sending" : "Saving"
        fault = ""
        let trimmedTo = to.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedSubject = subject.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedBody = bodyText.trimmingCharacters(in: .whitespacesAndNewlines)
        Task {
            defer { line = "" }
            do {
                let payload = JSON.obj(
                    ("to", .string(trimmedTo)),
                    ("subject", .string(trimmedSubject)),
                    ("body", .string(trimmedBody)),
                    ("account", .string(box.address)),
                    ("mode", .string(send ? "" : "drafts"))
                )
                guard let rawArgs = payload.text, let args = Arguments(rawArgs) else { return }
                if send {
                    let raw = try await app.mail.desk.send(args)
                    let msgId = JSON.parse(raw)?["message_id"]?.text ?? ""
                    var sent = FolderMail()
                    sent.id = folder.numbered(); sent.box = box.id; sent.messageId = msgId
                    sent.sender = box.address; sent.subject = trimmedSubject; sent.at = .now
                    sent.text = trimmedBody; sent.own = true; sent.place = .inside; sent.byPerson = true; sent.found = .now
                    folder.mails.append(sent)
                    try? app.store.context.save()
                    dismiss()
                    onDone("Sent")
                } else {
                    _ = try await app.mail.desk.draft(args)
                    dismiss()
                    onDone("Draft saved")
                }
            } catch {
                fault = app.folders.told(error)
            }
        }
    }

    private func openMailApp() {
        var comps = URLComponents()
        comps.scheme = "mailto"
        comps.path = to.trimmingCharacters(in: .whitespacesAndNewlines)
        comps.queryItems = [
            URLQueryItem(name: "subject", value: subject.trimmingCharacters(in: .whitespacesAndNewlines)),
            URLQueryItem(name: "body", value: bodyText.trimmingCharacters(in: .whitespacesAndNewlines)),
        ]
        if let url = comps.url { UIApplication.shared.open(url) }
        dismiss()
        onDone("Opened in your mail app")
    }
}
