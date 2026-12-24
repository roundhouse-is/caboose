import Network
import SwiftUI

/// A message that waits for the server, under the thread.
struct WaitingRow: View {
    let w: Waiting, chat: ChatModel
    @State private var edits = false
    private var state: String {
        if w.old { return "Old. Send anyway?" }
        // Somebody answers meanwhile, so it has to say why this one waits.
        if let by = chat.app.spare?.uses, !chat.app.reads(w, by) { return Spare.blind(by.model) }
        return "Waiting"
    }
    var body: some View {
        VStack(alignment: .trailing, spacing: 2) {
            ForEach(w.photos, id: \.self) { f in PictureView(store: chat.store, file: f, label: "Attached photo", most: 800).frame(maxWidth: 220) }
            ForEach(w.files) { f in Covered(covered: chat.app.store.privates.asks(f)) { FileChip(name: f.name, line: f.status) } shut: { FileChip(name: f.name, line: "", locked: true) } }
            if !w.text.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    if !w.part.isEmpty { PartQuote(part: w.part, lines: 3) }
                    Text(w.text).voice(.body)
                }
                .padding(.horizontal, 16).padding(.vertical, 11)
                    .overlay { UnevenRoundedRectangle(topLeadingRadius: 18, bottomLeadingRadius: 18, bottomTrailingRadius: 3, topTrailingRadius: 18).strokeBorder(Ink.text, style: StrokeStyle(lineWidth: 2, dash: [6, 5])) }
            }
            HStack(spacing: 8) { Lamp(color: Ink.amber); Text(state).voice(.small) }.padding(.top, 6).accessibilityElement(children: .combine)
            HStack(spacing: 18) {
                if w.old { Button("Send") { chat.sendAnyway(w); chat.sendNext() }.buttonStyle(WordButton()) }
                Button("Edit") { chat.editing = w; edits = true }.buttonStyle(WordButton(color: Ink.text))
                Button("Cancel") { withAnimation { chat.cancel(w) } }.buttonStyle(WordButton(color: Ink.text)).accessibilityLabel("Cancel this message")
            }
        }
        .padding(.leading, 48).frame(maxWidth: .infinity, alignment: .trailing)
        .sheetUnderLock(isPresented: $edits, onDismiss: { if chat.editing === w { chat.editing = nil } }) { EditWaiting(text: w.text, canBeEmpty: !w.photos.isEmpty || !w.files.isEmpty) { chat.change(w, to: $0) } }
    }
}

private struct EditWaiting: View {
    @State var text: String
    let canBeEmpty: Bool
    let save: (String) -> Void
    @Environment(\.dismiss) private var dismiss
    @FocusState private var on: Bool
    var body: some View {
        NavigationStack {
            ScrollView {
                TextField("Message", text: $text, axis: .vertical).voice(.body).lineLimit(3...).focused($on).padding(14).card(Ink.text).padding(20).accessibilityLabel("Message that waits")
            }
            .grounded().navigationTitle("Edit message").toolbarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) }
                ToolbarItem(placement: .confirmationAction) { Button("Save", systemImage: "checkmark") { save(text); dismiss() }.tint(Ink.button).disabled(!canBeEmpty && text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty) }
            }
        }
        .onAppear { on = true }
    }
}

/// Asked once, under a message that waits. Waiting goes on until there is a yes.
struct SpareCard: View {
    let who: Spare.Who, pays: Bool
    let answer: (Bool) -> Void
    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            VStack(alignment: .leading, spacing: 6) {
                Text(Spare.title(who.name)).voice(.strong)
                Text(Spare.line(who, pays: pays)).voice(.small, Ink.soft)
            }
            .accessibilityElement(children: .combine)
            Pair {
                Button(Spare.wait) { answer(false) }.buttonStyle(OutlineButton())
                Button("Ask \(who.name)") { answer(true) }.buttonStyle(MainButton())
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber)
    }
}

/// Sends what waits while the chat is on the screen, and looks again for a server that is away.
struct WaitingRunner: ViewModifier {
    let chat: ChatModel
    @Environment(AppModel.self) private var app
    @Environment(\.scenePhase) private var phase
    /// While the server is away it is looked for again at this pace: nothing tells the app that it is back.
    private static let again = Duration.seconds(15)
    private struct Now: Equatable { var link: AppModel.Link, busy: Bool, active: Bool, edits: Bool, count: Int, by: Spare.Who? }
    func body(content: Content) -> some View {
        let away = app.missing && phase == .active
        content
            .onChange(of: now, initial: true, goOn)
            .onChange(of: app.link, initial: true) { if app.link == .down, phase == .active { app.lookForSpare() } }
            .onChange(of: chat.queue.count, counted)
            .task(id: away) { while away, (try? await Task.sleep(for: Self.again)) != nil { await app.lookAgain() } }
            .onAppear { if app.missing { Task { await app.lookAgain() } } }
    }
    private var now: Now { Now(link: app.link, busy: chat.busy, active: phase == .active, edits: chat.editing != nil, count: chat.queue.count, by: app.spare?.uses) }
    private func goOn() { if phase == .active { chat.sendNext() } }
    private func counted(_ was: Int, _ now: Int) {
        guard now > was else { return }
        if app.spare?.uses == nil { AccessibilityNotification.Announcement("\(app.network ? "Your server is not answering." : ChatRetry.noInternet) Your message waits.").post() }
        // It may be back by now.
        if app.link == .down { Task { await app.refresh(quiet: true) } }
    }
}

/// Looks again when the phone comes into another network or out of one.
struct NetworkWatch: ViewModifier {
    @Environment(AppModel.self) private var app
    func body(content: Content) -> some View {
        content.task {
            var first = true
            for await path in NWPathMonitor() {
                app.network = path.status == .satisfied
                // The first one says how things are, and the app looks for itself when it starts.
                if !first, app.link != .unknown { await app.refresh(quiet: true) }
                if !first, app.network { await app.folders.networkBack(); app.shop.waiting.kick() }
                first = false
            }
        }
    }
}
