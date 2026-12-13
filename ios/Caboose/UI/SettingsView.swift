import SwiftUI

struct SettingsView: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var signOut = false
    @State private var power: PowerSheet?

    var body: some View {
        @Bindable var app = app
        NavigationStack {
            Form {
                Group {
                    Section {
                        HStack(spacing: 12) {
                            Lamp(color: state.0, pulse: app.link == .checking, size: 10)
                            VStack(alignment: .leading, spacing: 2) { if let name = app.service?.name ?? app.list?.program?.label { Text(name).voice(.body) } else { Text(Address.host(app.settings.url)).voice(.mono) }; Text(state.1).voice(.small, Ink.faint) }
                        }
                        .accessibilityElement(children: .combine)
                        Button(app.service == .openRouter ? "Sign in again" : app.service != nil ? "Change the key" : "Change address or key") { power = PowerSheet(start: .again(app.settings.url)) }.voice(.body)
                        Button("Use another server") { power = PowerSheet(start: .choose) }.voice(.body).sheet(item: $power) { $0 }
                        Button("Sign out") { signOut = true }.voice(.body, Ink.redText)
                            .confirmationDialog("Sign out?", isPresented: $signOut, titleVisibility: .visible) { Button("Sign out", role: .destructive) { dismiss(); app.signOut() } } message: { Text("The key is deleted from this iPhone. Chats, memory and connections stay.") }
                    } header: { head("Server") } footer: { if let t = app.tight { foot(HomeWords.room(t)).textSelection(.enabled) } }

                    Section {
                        ForEach(Job.allCases.filter(shown)) { job in
                            NavigationLink { ModelPicker(job: job) } label: { valueRow(job.label, app.model(job)) }
                        }
                        if app.caps.speak, app.allVoices.count > 1 {
                            Picker(selection: $app.settings.voice) { ForEach(app.allVoices, id: \.self) { Text($0).tag($0) } } label: { Text("Voice").voice(.body) }.onAppear { if !app.allVoices.contains(app.settings.voice) { app.settings.voice = app.voice } }
                        }
                    } header: { head("Models") } footer: { foot("Every chat uses the chat model, also chats that are open.") }

                    if app.caps.tools {
                        Section {
                            Toggle(isOn: $app.settings.autoMode) { Text("Auto mode").voice(.body) }.tint(Ink.green)
                            if app.settings.levels["web_search"] != .off { NavigationLink { SearchView() } label: { valueRow("Web search", app.settings.search.label) } }
                            NavigationLink { ConnectionsView() } label: { valueRow("Connections", app.connections.all.isEmpty ? "None" : "\(app.connections.all.count(where: \.on)) on") }
                            NavigationLink { ToolsView() } label: { Text("What Caboose may do").voice(.body) }
                        } header: { head("Tools") } footer: { foot("Auto mode grants every approval until you turn it off.") }
                    }

                    Section { TextField("How should Caboose answer?", text: $app.settings.instructions, axis: .vertical).voice(.body).lineLimit(3...8) } header: { head("Instructions") } footer: { foot("Used in chats you start from now on.") }

                    Section {
                        Picker(selection: $app.settings.look) { Text("System").tag(Settings.Look.system); Text("Light").tag(Settings.Look.light); Text("Dark").tag(Settings.Look.dark) } label: { Text("Appearance").voice(.body) }
                    } header: { head("Look") }

                    Section {
                        valueRow("Version", Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "")
                        if let l = app.last {
                            valueRow("Last answer", l.model)
                            valueRow("Read by the server", "\(l.usage.prompt) tokens" + (l.usage.prompt > 0 ? ", \(l.usage.cached * 100 / l.usage.prompt)% from its cache" : ""))
                        }
                    } header: { head("About") }
                }
                .listRowBackground(Ink.surface)
            }
            .tint(Ink.soft)
            .scrollContentBackground(.hidden).background(Ink.ground)
            .toolbarTitleDisplayMode(.inline).navigationTitle("Settings")
            .toolbar {
                ToolbarItem(placement: .principal) { Text("SETTINGS").voice(.display(24)).accessibilityLabel("Settings") }
                ToolbarItem(placement: .confirmationAction) { Button("Done", systemImage: "checkmark") { dismiss() }.tint(Ink.red) }
            }
        }
        .task { await app.refresh() }
    }

    private var state: (Color, String) {
        switch app.link {
        case .ok: (Ink.green, app.list.map { $0.models.isEmpty ? "Connected, no model list" : $0.models.count == 1 ? "Connected, 1 model" : "Connected, \($0.models.count) models" } ?? "Connected")
        case .checking: (Ink.amber, "Checking")
        case .down: (Ink.red, "Not answering")
        case .refused: (Ink.red, "Refused its key")
        case .unknown: (Ink.faint, "Not checked")
        }
    }
    private func shown(_ job: Job) -> Bool { switch job { case .chat: true; case .images: app.caps.images; case .hear: app.caps.hear; case .speak: app.caps.speak } }
}

func head(_ t: String) -> some View { Stencil(t, Ink.soft) }
func foot(_ t: String) -> some View { Text(t).voice(.small, Ink.faint) }
func valueRow(_ name: String, _ value: String) -> some View {
    ViewThatFits(in: .horizontal) {
        HStack { Text(name).voice(.body).lineLimit(1); Spacer(minLength: 12); Text(value).voice(.small, Ink.faint).lineLimit(1) }
        VStack(alignment: .leading, spacing: 2) { Text(name).voice(.body); Text(value).voice(.small, Ink.faint) }
    }
}
extension View {
    /// A page of Settings under the first one.
    func settingsPage(_ title: String) -> some View {
        tint(Ink.soft).scrollContentBackground(.hidden).background(Ink.ground).navigationTitle(title).toolbarTitleDisplayMode(.inline)
    }
}

private struct ModelPicker: View {
    let job: Job
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var words = ""
    @State private var typed = ""
    var body: some View {
        let all = app.list?.models(for: job) ?? []
        List {
            ForEach(all.filter { words.isEmpty || $0.id.localizedCaseInsensitiveContains(words) }) { m in
                Button { pick(m.id) } label: {
                    HStack(spacing: 12) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(m.id).voice(.mono)
                            if let d = detail(m) { Text(d).voice(.small, Ink.faint) }
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        if m.id == app.model(job) { Image(systemName: "checkmark").font(.body.bold()).foregroundStyle(Ink.redText) }
                    }
                    .contentShape(.rect)
                }
                .buttonStyle(.plain).accessibilityAddTraits(m.id == app.model(job) ? .isSelected : []).listRowBackground(Ink.surface)
            }
            if all.isEmpty {
                HStack { TextField("Model name", text: $typed).voice(.mono).textInputAutocapitalization(.never).autocorrectionDisabled(); Button("Use") { pick(typed) }.buttonStyle(WordButton()).disabled(typed.isEmpty) }.listRowBackground(Ink.surface).onAppear { typed = app.model(job) }
            }
        }
        .scrollContentBackground(.hidden).background(Ink.ground)
        .modifier(Searching(on: all.count > 8, words: $words)).navigationTitle(job.label).toolbarTitleDisplayMode(.inline)
    }
    private func pick(_ id: String) { app.settings.models[job.rawValue] = id; dismiss() }
    private func detail(_ m: ServerModel) -> String? {
        guard job == .chat else { return nil }
        let parts = [m.window > 0 ? "\(m.window / 1000)k tokens" : nil, m.vision == true ? "reads photos" : nil, m.tools == false ? "no tools" : nil, m.loaded == false ? "not loaded yet" : nil].compactMap(\.self)
        return parts.isEmpty ? nil : parts.joined(separator: ", ")
    }
}
private struct Searching: ViewModifier {
    let on: Bool
    @Binding var words: String
    func body(content: Content) -> some View { if on { content.searchable(text: $words, prompt: "Search models") } else { content } }
}
