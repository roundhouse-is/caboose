import SwiftUI

struct SettingsView: View {
    /// Apple asks for the policy inside the app as well as on the page in the store.
    static let privacy = URL(string: "https://caboose.roundhouse.is/privacy/")!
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
                            .choices($signOut, "Sign out?", note: "The key is deleted from this iPhone. Chats, memory and connections stay.") { [Choice(label: "Sign out", red: true) { dismiss(); app.signOut() }] }
                    } header: { head("Server") } footer: { if let t = app.tight { foot(HomeWords.room(t)).textSelection(.enabled) } }

                    Section {
                        ForEach(Job.allCases.filter(shown)) { job in
                            NavigationLink { ModelPicker(job: job) } label: { valueRow(job.label, app.model(job).isEmpty ? job == .second ? ModelPicker.notSet : "Not chosen" : app.model(job)) }
                        }
                    } header: { head("Models") } footer: { foot((app.unlisted ? "Your server has no list of its models. Give the name of one to use it for pictures or speech. " : "") + "Every chat uses the chat model, also chats that are open.") }

                    ListenSection()
                    VoiceSection()

                    if app.caps.tools {
                        Section {
                            Toggle(isOn: $app.settings.autoMode) { Text("Auto mode").voice(.body) }.tint(Ink.green)
                            if app.settings.levels["web_search"] != .off { NavigationLink { SearchView() } label: { valueRow("Web search", app.settings.search.label) } }
                            NavigationLink { ConnectionsView() } label: { valueRow("Services", app.connections.all.isEmpty && app.mail.all.isEmpty ? "None" : "\(app.connections.all.count(where: \.on) + app.mail.all.count) on") }
                            if app.skilled() { NavigationLink { SkillsView() } label: { valueRow("Skills", { let n = app.skills.ready.count; return n == 0 ? "None" : "\(n) on" }()) } }
                            NavigationLink { ToolsView() } label: { Text("What Caboose may do").voice(.body) }
                        } header: { head("Tools") } footer: { foot("Auto mode grants every approval until you turn it off.") }
                    }

                    Section { TextField("How should Caboose answer?", text: $app.settings.instructions, prompt: Text("How should Caboose answer?").foregroundStyle(Ink.faint), axis: .vertical).voice(.body).lineLimit(3...8) } header: { head("Instructions") } footer: { foot("Used in chats you start from now on.") }

                    Section {
                        ChoiceRow("Appearance", [(Settings.Look.system, "System"), (.light, "Light"), (.dark, "Dark")], app.settings.look) { app.settings.look = $0 }
                    } header: { head("Look") }

                    Section { NavigationLink { BackupView() } label: { let s = app.backups.short; if s.isEmpty { Text("Back up or restore").voice(.body) } else { valueRow("Back up or restore", s) } } } header: { head("Backup") } footer: { foot(app.backups.state.last == nil ? "Your chats are on this iPhone only. No iCloud backup has them." : "No iCloud backup has your chats.") }

                    Section {
                        valueRow("Version", Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "")
                        if let l = app.last {
                            valueRow("Last answer", l.model)
                            valueRow("Read by the server", "\(l.usage.prompt) tokens" + (l.usage.prompt > 0 ? ", \(l.usage.cached * 100 / l.usage.prompt)% from its cache" : ""))
                        }
                        if app.ear.can != .no { NavigationLink { EarCredits() } label: { Text("Credits").voice(.body) } }
                        Link("Privacy policy", destination: Self.privacy).voice(.body, Ink.redText)
                    } header: { head("About") }
                }
                .listRowBackground(Ink.surface)
            }
            .tint(Ink.soft)
            .scrollContentBackground(.hidden).grounded()
            .toolbarTitleDisplayMode(.inline).navigationTitle("Settings")
            .toolbar {
                ToolbarItem(placement: .principal) { Text("SETTINGS").voice(.display(24)).accessibilityLabel("Settings") }
                ToolbarItem(placement: .confirmationAction) { Button("Done", systemImage: "checkmark") { dismiss() }.tint(Ink.button) }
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
    private func shown(_ job: Job) -> Bool { app.unlisted || { switch job { case .chat: true; case .second: !app.model(.second).isEmpty || app.seconds.contains { $0.id != app.model(.chat) }; case .images: app.caps.images; case .hear: app.caps.hear; case .speak: app.caps.speak } }() }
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
        tint(Ink.soft).scrollContentBackground(.hidden).grounded().navigationTitle(title).toolbarTitleDisplayMode(.inline)
    }
}

struct ModelPicker: View {
    static let notSet = "Not set"
    let job: Job
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var words = ""
    var body: some View {
        // The chat model has already answered when another one is asked.
        let all = job == .second ? app.seconds.filter { $0.id != app.model(.chat) } : app.list?.models(for: job) ?? []
        List {
            if job == .second {
                Section { Text("Asked when you tap Ask another model. Without one you pick from a list each time.").voice(.small, Ink.soft) }
                    .listRowBackground(Color.clear).listRowInsets(.init(top: 8, leading: 4, bottom: 8, trailing: 4)).listRowSeparator(.hidden)
                if !all.isEmpty, words.isEmpty { ModelChoice(name: Self.notSet, plain: true, on: app.model(.second).isEmpty) { pick("") } }
            }
            ForEach(all.filter { $0.fits(words) }) { m in ModelChoice(name: m.id, detail: job == .chat || job == .second ? m.can : nil, on: m.id == app.model(job)) { pick(m.id) } }
            if all.isEmpty { ModelName(word: "Use", name: app.model(job), none: job != .chat, act: pick) }
        }
        .listSectionSpacing(8).scrollContentBackground(.hidden).grounded()
        .modifier(Searching(on: all.count > 8, words: $words)).navigationTitle(job.label).toolbarTitleDisplayMode(.inline)
    }
    private func pick(_ id: String) { app.choose(job, id); dismiss() }
}

extension ServerModel {
    func fits(_ words: String) -> Bool { words.isEmpty || id.localizedCaseInsensitiveContains(words) }
    /// The line under a name: only what the server says about it.
    var can: String? {
        let parts = [vision == true ? "reads photos" : nil, tools == false ? "cannot use tools" : nil, loaded == false ? "not loaded yet" : nil].compactMap(\.self)
        return parts.isEmpty ? nil : parts.joined(separator: ", ")
    }
}
/// A model in a list to choose from.
struct ModelChoice: View {
    let name: String
    var detail: String?
    var plain = false, on = false
    let act: () -> Void
    var body: some View {
        Button(action: act) {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(name).voice(plain ? .body : .mono)
                    if let detail { Text(detail).voice(.small, Ink.faint) }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                if on { Image(systemName: "checkmark").font(.body.bold()).foregroundStyle(Ink.redText) }
            }
            .contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : []).listRowBackground(Ink.surface)
    }
}
/// A name that only a person knows, for a server without a list.
struct ModelName: View {
    let word: String, name: String, none: Bool
    let act: (String) -> Void
    @State private var typed = ""
    var body: some View {
        HStack {
            TextField("Model name", text: $typed, prompt: Text("Model name").foregroundStyle(Ink.faint)).voice(.mono).textInputAutocapitalization(.never).autocorrectionDisabled()
            Button(word) { act(typed.trimmingCharacters(in: .whitespaces)) }.buttonStyle(WordButton()).disabled(typed.isEmpty && !none)
        }
        .listRowBackground(Ink.surface).onAppear { typed = name }
    }
}
struct Searching: ViewModifier {
    let on: Bool
    @Binding var words: String
    func body(content: Content) -> some View {
        if on { content.scrollDismissesKeyboard(.interactively).safeAreaInset(edge: .bottom, spacing: 0) { SearchBox(label: "Search models", words: $words).padding(.horizontal, 16).padding(.vertical, 8).background(Ink.ground) } } else { content }
    }
}
