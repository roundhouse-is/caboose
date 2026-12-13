import Network
import SwiftUI

/// A message that waits for the server, under the thread.
struct WaitingRow: View {
    let w: Waiting, chat: ChatModel
    @State private var edits = false
    var body: some View {
        VStack(alignment: .trailing, spacing: 2) {
            ForEach(w.photos, id: \.self) { f in PictureView(store: chat.store, file: f, label: "Attached photo", most: 800).frame(maxWidth: 220) }
            ForEach(w.files) { FileChip(name: $0.name, line: $0.status) }
            if !w.text.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    if !w.part.isEmpty { PartQuote(part: w.part, lines: 3) }
                    Text(w.text).voice(.body)
                }
                .padding(.horizontal, 16).padding(.vertical, 11)
                    .overlay { UnevenRoundedRectangle(topLeadingRadius: 18, bottomLeadingRadius: 18, bottomTrailingRadius: 3, topTrailingRadius: 18).strokeBorder(Ink.text, style: StrokeStyle(lineWidth: 2, dash: [6, 5])) }
            }
            HStack(spacing: 8) { Lamp(color: Ink.amber); Text(w.old ? "Old. Send anyway?" : "Waiting").voice(.small) }.padding(.top, 6).accessibilityElement(children: .combine)
            HStack(spacing: 18) {
                if w.old { Button("Send") { chat.sendAnyway(w); chat.sendNext() }.buttonStyle(WordButton()) }
                Button("Edit") { chat.editing = w; edits = true }.buttonStyle(WordButton(color: Ink.text))
                Button("Cancel") { withAnimation { chat.cancel(w) } }.buttonStyle(WordButton(color: Ink.text)).accessibilityLabel("Cancel this message")
            }
        }
        .padding(.leading, 48).frame(maxWidth: .infinity, alignment: .trailing)
        .sheet(isPresented: $edits, onDismiss: { if chat.editing === w { chat.editing = nil } }) { EditWaiting(text: w.text, canBeEmpty: !w.photos.isEmpty || !w.files.isEmpty) { chat.change(w, to: $0) } }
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

/// Sends what waits while the chat is on the screen, and looks again for a server that is away.
struct WaitingRunner: ViewModifier {
    let chat: ChatModel
    @Environment(AppModel.self) private var app
    @Environment(\.scenePhase) private var phase
    private static let again = Duration.seconds(15)
    private struct Now: Equatable { var link: AppModel.Link, busy: Bool, active: Bool, edits: Bool, count: Int }
    func body(content: Content) -> some View {
        let away = app.link == .down && phase == .active
        content
            .onChange(of: Now(link: app.link, busy: chat.busy, active: phase == .active, edits: chat.editing != nil, count: chat.queue.count), initial: true) { if phase == .active { chat.sendNext() } }
            .onChange(of: chat.queue.count) { was, now in
                guard now > was else { return }
                AccessibilityNotification.Announcement("\(app.notAnswering) Your message waits.").post()
                // It may be back by now.
                if app.link == .down { Task { await app.refresh(quiet: true) } }
            }
            .task(id: away) { while away, (try? await Task.sleep(for: Self.again)) != nil { await app.refresh(quiet: true) } }
            .onAppear { if app.link == .down { Task { await app.refresh(quiet: true) } } }
    }
}

/// Looks again when the phone comes into another network or out of one.
struct NetworkWatch: ViewModifier {
    @Environment(AppModel.self) private var app
    func body(content: Content) -> some View {
        content.task {
            var first = true
            for await _ in NWPathMonitor() {
                // The first one says how things are, and the app looks for itself when it starts.
                if !first, app.link != .unknown { await app.refresh(quiet: true) }
                first = false
            }
        }
    }
}
