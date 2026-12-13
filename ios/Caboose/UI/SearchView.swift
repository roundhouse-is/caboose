import SwiftUI

/// Who answers web searches. The built-in search takes effect at once, a service once one search through it has worked.
struct SearchView: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    @State private var kind = SearchKind.builtIn
    @State private var key = ""
    @State private var url = ""
    @State private var busy = false
    @State private var said: (ok: Bool, words: String)?
    @FocusState private var typing: Bool

    private var saved: (url: String, key: String) { app.searchLogin(kind) }
    private var inUse: Bool { app.settings.search == kind }

    var body: some View {
        Form {
            Group {
                Section {
                    ForEach(SearchKind.allCases) { k in
                        Button { pick(k) } label: {
                            HStack(spacing: 12) {
                                Text(k.label).voice(.body).frame(maxWidth: .infinity, alignment: .leading)
                                if app.settings.search == k { Text("In use").voice(.small, Ink.faint) }
                                Image(systemName: "checkmark").font(.body.bold()).foregroundStyle(Ink.redText).opacity(k == kind ? 1 : 0)
                            }
                            .contentShape(.rect)
                        }
                        .buttonStyle(.plain).accessibilityAddTraits(k == kind ? .isSelected : [])
                    }
                } footer: { foot(kind.about) }

                if kind != .builtIn {
                    Section {
                        SecureField(kind.needsKey ? "Key" : "Key, if it needs one", text: $key, prompt: prompt(saved.key.isEmpty ? (kind.needsKey ? "Key" : "Key, if it needs one") : "Key saved. Paste a new one to replace.", saved.key.isEmpty ? "Key" : "Key saved", type))
                            .voice(.body).focused($typing).accessibilityLabel("Key")
                        TextField("Address", text: $url, prompt: prompt(kind.base.isEmpty ? "https://search.example.org" : kind.base, "Address", type))
                            .voice(.mono).keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled().focused($typing).accessibilityLabel("Address")
                        Button(busy ? "Checking" : "Save and check", action: check).voice(.strong, ready ? Ink.redText : Ink.faint).disabled(!ready)
                        HStack(spacing: 10) { Lamp(color: lamp, pulse: busy); Text(line).voice(.small, Ink.soft) }.accessibilityElement(children: .combine)
                    } header: { head(kind.label) } footer: {
                        foot("\(kind.base.isEmpty ? "" : "The address is the usual one when it is empty. ")The check is one search.\(kind.billed ? " \(kind.label) bills it." : "") If \(kind.label) fails later, the built-in search answers and says so. The key stays in the Keychain of this iPhone.")
                    }
                    if !saved.key.isEmpty || !saved.url.isEmpty {
                        Section { Button("Remove \(kind.label)", role: .destructive) { app.removeSearch(kind); pick(.builtIn) }.voice(.body, Ink.redText) }
                    }
                }
            }
            .listRowBackground(Ink.surface)
        }
        .settingsPage("Web search")
        .onAppear { if key.isEmpty, said == nil { show(app.settings.search) } }
        .onChange(of: key) { if !key.isEmpty { said = nil } }
        .onChange(of: url) { if url != saved.url { said = nil } }
    }

    private var ready: Bool { !busy && kind.ready(url: url, hasKey: !key.trimmingCharacters(in: .whitespaces).isEmpty || !saved.key.isEmpty) }
    private var lamp: Color { busy ? Ink.amber : said.map { $0.ok ? Ink.green : Ink.red } ?? (inUse ? Ink.green : Ink.faint) }
    private var line: String { busy ? "Checking" : said?.words ?? (inUse ? "In use" : "Not in use") }

    private func show(_ k: SearchKind) { kind = k; url = app.searchLogin(k).url; key = ""; said = nil }
    private func pick(_ k: SearchKind) {
        guard !busy else { return }
        show(k)
        if k == .builtIn { app.settings.searchBy = "" }
    }
    private func check() {
        let k = kind, provider = SearchProvider(k, url: url, key: key.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? saved.key : key)
        typing = false; busy = true
        Task {
            do {
                let n = try await provider.hits("railway turntable").count
                // Kept only when it works, so a typing mistake never replaces a search that does.
                try app.useSearch(provider)
                key = ""; url = provider.url
                said = (true, n == 0 ? "It answers, with no results for the test" : "In use, it answers")
            } catch {
                let why = error.told("it gave an error")
                said = (false, why.prefix(1).uppercased() + why.dropFirst() + (inUse ? ". Nothing was changed." : ". Not in use."))
            }
            busy = false
            AccessibilityNotification.Announcement(line).post()
        }
    }
}
