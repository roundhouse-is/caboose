import SwiftUI

/// The draft card in a chat. Copy and open puts the words on the clipboard and opens WhatsApp or SMS; the person sends there.
struct MessageDraftCard: View {
    let entry: Entry
    @State var note: MessageDraftNote
    @Environment(\.openURL) private var open
    @State private var copied = false

    init(entry: Entry, note: MessageDraftNote) { self.entry = entry; _note = State(initialValue: note) }

    private var opener: URL? {
        let text = note.draft.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? ""
        return note.app == .sms ? URL(string: "sms:&body=\(text)") : URL(string: "whatsapp://send?text=\(text)")
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                Lamp(color: Ink.amber)
                Stencil("Draft to \(note.name)\(note.group ? ", the whole group" : "")", Ink.soft)
            }
            Text(note.draft).voice(.body).fixedSize(horizontal: false, vertical: true)
            if !note.status.isEmpty {
                Text(note.status).voice(.small, Ink.soft)
            } else {
                Wrap(gap: 16) {
                    Button(note.app == .sms ? "Copy and open SMS" : "Copy and open WhatsApp") {
                        UIPasteboard.general.string = note.draft
                        note.status = "Copied. Open \(note.app.name) and paste it."
                        save()
                        if let opener { open(opener) }
                    }
                    .buttonStyle(MainButton())
                    Button(copied ? "Copied" : "Copy") { UIPasteboard.general.string = note.draft; copied = true }.buttonStyle(WordButton())
                    Button("Dismiss") {
                        RequestedDraftStore.shared.remove(note.draftId)
                        note.status = "Dismissed."
                        save()
                    }
                    .buttonStyle(WordButton(color: Ink.soft))
                }
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading)
        .background(Ink.surface, in: .rect(cornerRadius: 12))
        .overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(Ink.amber, lineWidth: 2) }
        .accessibilityElement(children: .contain)
    }

    private func save() {
        entry.text = note.encode()
        try? entry.modelContext?.save()
    }
}
