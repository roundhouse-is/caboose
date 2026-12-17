import SwiftUI

/// Adds a read-only Proton calendar from a share link.
struct ProtonLinkForm: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var name = "Proton calendar"
    @State private var link = ""
    @State private var fault = ""
    @State private var busy = false

    var body: some View {
        SetupPage(title: "Proton calendar") {
            Text("Paste the link that Proton Calendar made when you chose Share with anyone. It is read only and kept sealed in the Keychain of this iPhone.").voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true)
            VStack(alignment: .leading, spacing: 6) {
                Stencil("Calendar name", Ink.soft).accessibilityHidden(true)
                TextField("", text: $name).voice(.body).padding(12).card().accessibilityLabel("Calendar name")
            }
            VStack(alignment: .leading, spacing: 6) {
                Stencil("Calendar link", Ink.soft).accessibilityHidden(true)
                TextField("", text: $link, prompt: Text(verbatim: "https://calendar.proton.me/...").foregroundStyle(Ink.faint), axis: .vertical).lineLimit(1...6).keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled().voice(.mono).padding(12).card().accessibilityLabel("Calendar link")
            }
            if !fault.isEmpty { NoteCard(color: Ink.red, title: fault) }
        } foot: {
            Button(busy ? "Checking the link" : "Add calendar") {
                let url = link.trimmingCharacters(in: .whitespacesAndNewlines)
                let title = name.trimmingCharacters(in: .whitespacesAndNewlines)
                guard url.hasPrefix("http"), !busy else { return }
                busy = true; fault = ""
                Task {
                    do {
                        let ics = try await CalDavClient.shared.fetchIcs(url: url)
                        guard ics.contains("BEGIN:VCALENDAR") else { throw CalDavFault("That link is not a calendar.") }
                        _ = try app.proton.add(name: title, url: url)
                        busy = false
                        dismiss()
                    } catch let e as CalDavFault {
                        busy = false
                        fault = e.refused ? "Proton no longer shares this calendar, or the link is not for a calendar." : e.message
                    } catch {
                        busy = false
                        fault = error.told("That link is not a calendar.")
                    }
                }
            }.buttonStyle(MainButton()).disabled(busy || !link.trimmingCharacters(in: .whitespacesAndNewlines).hasPrefix("http"))
        }
    }
}
