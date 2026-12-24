import SwiftUI
import UserNotifications

/// What stands open on the page of a folder besides the next step: an appointment that is near, and a silence with the mail that ends it.
struct FolderOpen: View {
    let folder: Folder, remind: FolderRemind, quiet: Nudge?, later: (Nudge) -> Void, close: (MomentCard.Card) -> Void, write: () -> Void
    @Environment(AppModel.self) private var app

    var body: some View {
        // From the evening before. The button comes with the day.
        ForEach(Ahead.visits(remind.moments, .now, .current), id: \.entryId) { c in VisitCard(folder: folder, card: c, close: close) }
        if let quiet {
            let ready = remind.ready(quiet), to = FolderFollow.answered(folder.mails, folder.entries).flatMap { app.mail[$0.box] }.map(app.mail.works) == true
            VStack(alignment: .leading, spacing: 10) {
                Text(remind.ask).voice(.lead).fixedSize(horizontal: false, vertical: true)
                Text(remind.newsLine(folder.shown)).voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true)
                if to { Text(ready ? "A mail that asks for news is ready." : "Your server can write a mail that asks for news.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                Pair {
                    Button("Later") { later(quiet) }.buttonStyle(OutlineButton()).accessibilityLabel("Later, remind me tomorrow")
                    if to { Button(FolderRemind.mailButton(ready: ready), action: write).buttonStyle(MainButton()) }
                }
            }
            .folderPanel()
            .onAppear { AccessibilityNotification.Announcement("\(remind.ask). \(remind.newsLine(folder.shown))").post() }
        }
    }
}

private struct VisitCard: View {
    let folder: Folder, card: MomentCard.Card, close: (MomentCard.Card) -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.openURL) private var open
    @State private var leaving = LeaveState()
    var body: some View {
        let today = card.day == Day(.now, .current), way = card.directions.isEmpty ? nil : MapLink.directions(card.directions, leaving.plan?.by.maps ?? "drive")
        VStack(alignment: .leading, spacing: 8) {
            Text(card.title + (today ? " today" : " tomorrow") + (card.time.map { " at \($0)" } ?? "")).voice(.strong).fixedSize(horizontal: false, vertical: true)
            if !leaving.isEmpty { LeaveLines(folder: folder, card: card, state: leaving) }
            Wrap(gap: 8) {
                if let way { Button("Directions") { Task { await app.leave.follow(folder, card); open(way) } }.buttonStyle(MainButton()).accessibilityLabel("Directions to \(card.placeLine)") }
                if today { Button(card.closing) { close(card) }.buttonStyle(OutlineButton(inline: way == nil)).accessibilityLabel("\(card.closing): \(card.title)") }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .folderPanel()
        .leaving(folder, card, $leaving)
    }
}

/// The one switch of a folder.
struct FolderSwitch: View {
    let folder: Folder, remind: FolderRemind, leave: UNAuthorizationStatus
    @Environment(AppModel.self) private var app
    private static let shows: Set<UNAuthorizationStatus> = [.authorized, .provisional, .ephemeral]

    var body: some View {
        let off = folder.told.off, shows = Self.shows.contains(leave), next = shows ? remind.next.map { "The next one can come on \($0.day.full) at \($0.iso.suffix(5)). " } ?? "" : ""
        // A booking and an appointment have the two notices of Ahead, which do not count as the one of the day.
        let two = remind.coming.isEmpty ? "" : "What is booked has two of its own: the evening before, and when it is time to go. "
        let rest = remind.booked ? "At most one a day for the rest, and one more when a booking changes on its last day." : two.isEmpty ? "At most one a day, and none at night." : "At most one a day for the rest."
        VStack(alignment: .leading, spacing: 4) {
            Toggle(isOn: Binding { !off } set: { app.folders.work.turn(folder, reminders: $0) }) {
                VStack(alignment: .leading, spacing: 4) {
                    Text("Reminders").voice(.strong).fixedSize(horizontal: false, vertical: true)
                    Text(off ? "Caboose says nothing about this folder by itself." : next + two + rest + (two.isEmpty && !remind.booked ? "" : " None rings at night, except when it is time to go to something that you were not told of.")).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                }
            }
            .tint(Ink.green).frame(minHeight: 48)
            if !off, !shows {
                if leave == .denied {
                    Text("Notices are off. Reminders only show here.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    OpenSettings().buttonStyle(WordButton(color: Ink.text))
                } else {
                    Text("Notices are off. Reminders only show here.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                }
            }
        }
        .folderPanel()
    }
}

private extension View {
    func folderPanel() -> some View { padding(14).frame(maxWidth: .infinity, alignment: .leading).card() }
}

/// The follow-up as the server wrote it, to change and to send. It goes the way of every mail, with the same question and the whole mail in
/// it before anything leaves the iPhone. No switch answers that question.
struct FolderMailSheet: View {
    let folder: Folder, about: Nudge, done: (String) -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var draft: FolderDraft?
    /// What is being done, and what went wrong.
    @State private var line = ""
    @State private var fault = ""
    @State private var tries = 0
    @State private var question: Question?
    /// Nobody knows whether it went out, so it is not sent once more from here.
    @State private var over = false
    @AccessibilityFocusState private var focus: Bool
    private struct Question { let sends: Bool, call: Arguments, words: String }

    private var work: FolderWork { app.folders.work }
    private var answers: FolderMail? { FolderFollow.answered(folder.mails, folder.entries) }
    private var box: Mailbox? { answers.flatMap { app.mail[$0.box] } }
    private var askTitle: String { FolderRemind.askTitle(FolderState(folder.mails, folder.entries, zone: .current).other) }
    private func may(_ tool: String) -> Bool { Tools.named(tool).map { app.settings.level($0) != .off } ?? false }
    private var canSend: Bool { box?.send == true && may(MailTools.send) }
    private var canSave: Bool { box?.read == true && may(MailTools.draft) }

    var body: some View {
        SheetPage(title: askTitle) {
            if !line.isEmpty { HStack(alignment: .firstTextBaseline, spacing: 8) { Lamp(color: Ink.amber, pulse: true); Text(line).voice(.small, Ink.soft) }.accessibilityElement(children: .combine) }
            if !fault.isEmpty { Text(fault).voice(.body, Ink.redText) }
            if let question { asks(question) } else if draft != nil { fields } else if !fault.isEmpty { Button("Try again") { tries += 1 }.buttonStyle(MainButton()) }
        }
        .task(id: tries) { await write() }
        .interactiveDismissDisabled(line == Self.sending)
    }
    private static let sending = "Sending"

    @ViewBuilder private var fields: some View {
        value("From", box?.address ?? "")
        field("To", text(\.to), 1...5).keyboardType(.emailAddress).textInputAutocapitalization(.never).autocorrectionDisabled()
        field("Subject", text(\.subject), 1...5)
        field("Mail", text(\.body), 4...30)
        if let answers { Text("Your server wrote this from what the folder holds. It answers the mail of \(FolderWords.day(answers.at))." + (canSend || !canSave ? "" : " Sending is switched off for this mailbox, so Caboose saves it as a draft and you send it from your mail app.")).voice(.small, Ink.soft) }
        if !over {
            if canSend {
                Button("Send it") { sendNow() }.buttonStyle(MainButton()).disabled(!whole)
                Button("Always for this tool") { app.settings.levels[MailTools.send] = .auto; sendNow() }
                    .buttonStyle(WordButton(color: Ink.text)).disabled(!whole)
                if canSave { Button("Save as draft") { ask(sends: false) }.buttonStyle(OutlineButton()).disabled(!whole) }
            } else if canSave {
                Button("Save as draft") { ask(sends: false) }.buttonStyle(MainButton()).disabled(!whole)
            }
        }
    }
    private var whole: Bool {
        line.isEmpty && (draft.map { !$0.to.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !$0.body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty } ?? false)
    }
    private func value(_ name: String, _ words: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(name).voice(.smallStrong)
            Text(words).voice(.body).padding(.horizontal, 12).padding(.vertical, 12).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).card(Ink.edge)
                .accessibilityLabel("\(name): \(words)")
        }
    }
    private func text(_ k: WritableKeyPath<FolderDraft, String>) -> Binding<String> { Binding { draft?[keyPath: k] ?? "" } set: { draft?[keyPath: k] = k == \.body ? $0 : $0.replacing("\n", with: " ") } }
    private func field(_ name: String, _ words: Binding<String>, _ lines: ClosedRange<Int>) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(name).voice(.smallStrong)
            TextField(name, text: words, axis: .vertical).voice(.body).lineLimit(lines).padding(.horizontal, 12).padding(.vertical, 10).frame(minHeight: 48).card(Ink.edge).accessibilityLabel(name)
        }
    }
    private func asks(_ q: Question) -> some View {
        let l = q.words.split(separator: "\n", maxSplits: 1).map(String.init)
        return VStack(alignment: .leading, spacing: 16) {
            VStack(alignment: .leading, spacing: 4) {
                Text(l.first ?? "").voice(.strong)
                if l.count > 1 { Text(l[1]).voice(.body) }
            }
            .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber, fill: Ink.amberFill)
            .accessibilityElement(children: .combine).accessibilityFocused($focus).onAppear { focus = true }
            Pair {
                Button("Not now") { question = nil }.buttonStyle(OutlineButton())
                Button(q.sends ? "Send it" : "Save it") { go(q) }.buttonStyle(MainButton())
            }
        }
    }

    private func why(_ e: any Error) -> String { app.told(e, "That did not work.") }
    private func write() async {
        guard draft == nil else { return }
        line = "Your server is writing the mail"; fault = ""
        do { if var d = try await work.draft(folder.id) { d.to = MailBuilder.shown(d.to); draft = d } else { dismiss() } } catch { if !Task.isCancelled { fault = why(error) } }
        line = ""
    }
    private func tidied() -> FolderDraft? { draft.map { var d = $0; d.to = d.to.trimmingCharacters(in: .whitespacesAndNewlines); d.subject = d.subject.trimmingCharacters(in: .whitespacesAndNewlines); d.body = d.body.trimmingCharacters(in: .whitespacesAndNewlines); return d } }
    private func ask(sends: Bool) {
        guard let d = tidied() else { return }
        doing("Looking up the mail that it answers") {
            _ = try MailBuilder.recipients(d.to)
            var call = try await work.call(folder, d)
            if !sends { call = call.with("mode", "drafts") }
            let s = try app.mail.desk.settled(call, sends: sends)
            question = Question(sends: sends, call: s.arguments, words: s.question + (sends ? "" : "\n\n" + MailText.clean(d.body)))
        }
    }
    /// The sheet itself is the ask for the mail the person read. Other uses of the mail tool keep their own gate.
    private func sendNow() {
        guard let d = tidied() else { return }
        doing(Self.sending) {
            _ = try MailBuilder.recipients(d.to)
            let call = try await work.call(folder, d)
            let s = try app.mail.desk.settled(call, sends: true)
            let id = JSON.parse(try await app.mail.desk.send(s.arguments))?["message_id"]?.text ?? ""
            app.folders.word(folder) { $0.sent(folder, d, id) }
            dismiss(); done("Sent")
        }
    }
    private func go(_ q: Question) {
        guard let d = tidied() else { return }
        question = nil
        doing(q.sends ? Self.sending : "Saving") {
            let desk = app.mail.desk
            if q.sends {
                let id = JSON.parse(try await desk.send(q.call))?["message_id"]?.text ?? ""
                app.folders.word(folder) { $0.sent(folder, d, id) }
            } else {
                _ = try await desk.draft(q.call)
                work.later(folder, [about.about], days: 7)
            }
            dismiss(); done(q.sends ? "Sent" : "Saved in your drafts")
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
