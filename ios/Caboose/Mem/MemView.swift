import SwiftUI

extension Mem {
    /// How it stands, as a lamp and in words.
    var shown: (color: Color, line: String, pulse: Bool) {
        if status == .checking { return (Ink.amber, "Checking", true) }
        guard active else { return (Ink.faint, "Off. Caboose uses its own memory.", false) }
        return switch status {
        case .connected: (Ink.green, "Connected", false)
        case .refused: (Ink.red, "Mem refused the key.", false)
        case .unreachable: (Ink.red, shut ? KeyShut.words("key") : why.isEmpty ? "Cannot reach Mem." : why, false)
        case .unknown, .checking: (Ink.faint, "Not checked", false)
        }
    }
}

/// The row among the services.
struct MemSection: View {
    @Environment(AppModel.self) private var app
    var body: some View {
        let s = app.mem.shown, set = !app.settings.mem.url.isEmpty
        Section {
            NavigationLink { MemView() } label: {
                HStack(spacing: 12) {
                    if set { Lamp(color: s.color, pulse: s.pulse, size: 10) }
                    VStack(alignment: .leading, spacing: 2) { Text(MemTools.name).voice(.body); Text(set ? s.line : "Not set up").voice(.small, Ink.soft) }
                }
                .accessibilityElement(children: .combine)
            }
        } header: { head("Memory") } footer: { if !set { foot("Use the memory that you already keep in Nowledge Mem.") } }
        .listRowBackground(Ink.surface)
    }
}

/// Nowledge Mem: where it is, what it is used for, and what goes there.
struct MemView: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    @State private var url = ""
    @State private var key = ""
    @State private var space = ""
    @State private var fault: String?
    @State private var removing = false
    @FocusState private var typing: Bool

    private var mem: Mem { app.mem }
    private var settings: MemSettings { app.settings.mem }
    private var set: Bool { !settings.url.isEmpty }

    var body: some View {
        Form {
            Group {
                if set { use }
                login
                if settings.active { place; card; chats; approvals }
                if set { forget }
            }
            .listRowBackground(Ink.surface)
        }
        .settingsPage(MemTools.name)
        .onAppear { if url.isEmpty { url = settings.url } }
        .task { await mem.look() }
    }

    private func toggle(_ title: String, _ line: String, _ on: Bool, _ turn: @escaping (Bool) -> Void) -> some View {
        Toggle(isOn: Binding { on } set: { turn($0) }) { VStack(alignment: .leading, spacing: 2) { Text(title).voice(.body); Text(line).voice(.small, Ink.soft) } }.tint(Ink.green)
    }
    private var use: some View {
        Section { toggle("Use Nowledge Mem", "Memory and context come from your Mem. When off, Caboose uses its own memory.", settings.on) { mem.turn($0) } }
    }

    private var login: some View {
        Section {
            TextField("Address", text: $url, prompt: prompt("https://mem.example.org", "Address", type))
                .voice(.mono).keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled().focused($typing).accessibilityLabel("Address")
            let saved = !mem.key(for: settings.url).isEmpty && (Address.clean(url)?.url ?? "") == settings.url
            SecureField("Key", text: $key, prompt: prompt(saved ? "Key saved. Paste a new one to replace." : "Key, if it needs one", saved ? "Key saved" : "Key", type)).voice(.body).focused($typing).accessibilityLabel("Key")
            let ready = !url.isBlank && mem.status != .checking
            Button(mem.status == .checking ? "Checking" : "Save and check", action: check).voice(.strong, ready ? Ink.redText : Ink.faint).disabled(!ready)
            let s = mem.shown
            HStack(spacing: 10) { Lamp(color: fault == nil ? s.color : Ink.red, pulse: s.pulse); Text(fault ?? (set ? s.line : "Not set up")).voice(.small, Ink.soft) }.accessibilityElement(children: .combine)
        } header: { head("Your Mem") } footer: {
            foot("Works in your own network or with an Access Anywhere address. Chats you save go to your own Mem. The key stays in the Keychain of this iPhone.")
        }
    }
    private func check() {
        typing = false; fault = nil
        Task {
            fault = await mem.connect(url, key: key)
            if fault == nil { key = ""; url = settings.url }
            AccessibilityNotification.Announcement(fault ?? mem.shown.line).post()
        }
    }

    @ViewBuilder private var place: some View {
        let choice = settings.choice(mem.spaces)
        if choice != .hidden || !settings.gone.isEmpty {
            Section {
                switch choice {
                case .names(let all):
                    ChoiceRow("Space", all.map { ($0.id, $0.name) }, settings.space) { id in mem.choose(settings.choosing(id, all.first { $0.id == id }?.name ?? "")) }
                case .type:
                    TextField("Space", text: $space, prompt: prompt(MemSettings.usual, MemSettings.usual, type)).voice(.body).autocorrectionDisabled().submitLabel(.done).onSubmit { mem.choose(settings.typed(space)) }
                        .accessibilityLabel("Space").onAppear { space = settings.space.isEmpty ? "" : settings.place }
                case .hidden: EmptyView()
                }
                if !settings.gone.isEmpty { HStack(spacing: 10) { Lamp(color: Ink.amber); Text("\(settings.gone) is no longer in your Mem. Using the default space.").voice(.small, Ink.soft) }.accessibilityElement(children: .combine) }
            } footer: { foot("Chats that are already in your Mem stay where they are.") }
        }
    }
    private var card: some View {
        Section { toggle("Working Memory in new chats", "Shows what your Mem says is going on now.", settings.card) { on in app.settings.mem.card = on; app.settings.mem.hidden = "" } }
    }
    private var chats: some View {
        Section {
            toggle("Sync chats after they go quiet", "Sends the words of a chat to your Mem after 10 quiet minutes. Older chats are sent only if you continue them. Temporary chats are never sent.", settings.sync) { mem.sync.turn($0) }
            if settings.sync { Text(MemSync.words(mem.sync.state)).voice(.small, Ink.soft) }
        } footer: { if settings.sync { foot("To keep one chat out, press More beside it in Chats.") } }
    }
    private var approvals: some View {
        Section { ForEach(MemTools.all) { LevelRow(tool: $0) } } header: { head("Approvals") }
    }
    private var forget: some View {
        Section {
            Button("Remove Nowledge Mem") { removing = true }.voice(.body, Ink.redText)
                .choices($removing, "Remove Nowledge Mem from this iPhone?", note: "The address and the key are deleted here. Nothing in your Mem is touched.") { [Choice(label: "Remove", red: true) { mem.remove(); url = ""; key = ""; fault = nil }] }
        }
    }
}

/// Working Memory at a glance, on an empty chat. It is read once and stays away when Mem has nothing to say.
struct MemCardView: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    @State private var card: Mem.Card?
    @State private var open = false
    private var today: String { When.stamp(.now, time: false) }
    var body: some View {
        let s = app.settings.mem, on = s.active && s.card && s.hidden != today
        // A stack and not a group, which has no task while it is empty.
        VStack(spacing: 0) {
            if on, let card {
                VStack(alignment: .leading, spacing: 0) {
                    let l = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0)) : AnyLayout(HStackLayout(spacing: 8))
                    l {
                        Stencil("Working memory", Ink.soft).frame(maxWidth: .infinity, alignment: .leading)
                        Button("Hide today") { app.settings.mem.hidden = today }.buttonStyle(WordButton())
                    }
                    Button { open = true } label: {
                        VStack(alignment: .leading, spacing: 6) { ForEach(card.lines, id: \.self) { Text($0).voice(.body).multilineTextAlignment(.leading) } }
                            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(.rect)
                    }
                    .buttonStyle(.plain).accessibilityHint("Opens all of it")
                }
                .padding(.horizontal, 14).padding(.top, type.isAccessibilitySize ? 12 : 4).padding(.bottom, 12).card()
                .sheet(isPresented: $open) { whole(card.text) }
            }
        }
        .task(id: "\(on) \(s.url) \(s.space)") { card = on ? await app.mem.card() : nil }
    }
    private func whole(_ text: String) -> some View {
        NavigationStack {
            ScrollView { VStack(alignment: .leading, spacing: 16) { Display("Working memory", 30); MarkdownView(text: text) }.padding(20).frame(maxWidth: .infinity, alignment: .leading) }
                .grounded().navigationTitle("").toolbarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { open = false }.tint(Ink.text) } }
        }
    }
}

/// Keeps an answer as a decision in Nowledge Mem, after the user has seen what goes there.
struct DecisionView: View {
    let answer: String
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var title = ""
    @State private var words = ""
    @State private var busy = false
    @State private var saved: String?
    @State private var fault = ""

    var body: some View {
        NavigationStack {
            Form {
                Group {
                    if saved != nil { done } else { form }
                }
                .listRowBackground(Ink.surface)
            }
            .settingsPage("Save as decision")
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) } }
        }
        .onAppear { if words.isEmpty { words = PastChats.plain(answer).trimmingCharacters(in: .whitespacesAndNewlines); title = MemParse.title(words) } }
    }
    @ViewBuilder private var form: some View {
        Section { TextField("Title", text: $title, axis: .vertical).voice(.body).accessibilityLabel("Title") } header: { head("Title") }
        Section { TextField("What was decided", text: $words, axis: .vertical).voice(.body).lineLimit(3...12).accessibilityLabel("What was decided") } header: { head("Decision") } footer: { foot("This sends the text to your Mem at \(Address.host(app.settings.mem.url)).") }
        let ready = !busy && !words.isBlank && !title.isBlank
        Section {
            Button(busy ? "Saving" : fault.isEmpty ? "Save to Mem" : "Try again", action: save).voice(.strong, ready ? Ink.redText : Ink.faint).disabled(!ready)
            if !fault.isEmpty { Text("Not saved. \(fault)").voice(.small, Ink.redText) }
        }
    }
    private var done: some View {
        Section {
            HStack(spacing: 10) { Lamp(color: Ink.green, size: 10); Text("Saved to Mem as a decision.").voice(.body) }.accessibilityElement(children: .combine)
            if saved?.isEmpty == false { Button(busy ? "Taking it back" : "Undo", action: undo).voice(.strong, Ink.redText).disabled(busy) }
            if !fault.isEmpty { Text("Not taken back. \(fault)").voice(.small, Ink.redText) }
        }
    }
    private func save() {
        let t = title.trimmingCharacters(in: .whitespacesAndNewlines), w = words.trimmingCharacters(in: .whitespacesAndNewlines)
        run { saved = try await app.mem.call { try await $0.decide(t, w) } } then: { "Saved to Mem as a decision." }
    }
    private func undo() {
        let id = saved ?? ""
        run { try await app.mem.call { try await $0.delete(id) }; saved = nil } then: { "Taken back." }
    }
    private func run(_ work: @escaping () async throws -> Void, then words: @escaping () -> String) {
        busy = true; fault = ""
        Task {
            do { try await work(); AccessibilityNotification.Announcement(words()).post() } catch { fault = (error as? MemFault)?.kind == .refused ? "Mem refused the key." : "Mem did not answer." }
            busy = false
        }
    }
}

/// A skill of Nowledge Mem. It is read here and changed there.
struct MemSkillView: View {
    let skill: MemSkill
    @Environment(AppModel.self) private var app
    @State private var text: SkillText?
    @State private var line = "Opening"
    @State private var copied: Skill?
    @State private var fault = ""
    var body: some View {
        Form {
            Group {
                Section { Text(skill.about).voice(.body).textSelection(.enabled) } header: { head("When to use it") } footer: { foot("From Nowledge Mem. Read only.") }
                if let text {
                    Section { MarkdownView(text: text.body).padding(.vertical, 4) } header: { head("Steps") }
                    Section {
                        if copied == nil { Button("Copy to my skills") { copy(text) }.voice(.strong, Ink.redText) } else { Text("Copied. It is off until you have read it under Skills.").voice(.body) }
                    } footer: { if fault.isEmpty { foot("A copy stays on this iPhone and can be changed.") } else { Text(fault).voice(.small, Ink.redText) } }
                } else { Section { Text(line).voice(.body, Ink.soft) } }
            }
            .listRowBackground(Ink.surface)
        }
        .settingsPage(skill.name)
        .task { text = await app.mem.read(skill); line = "This skill could not be opened. Mem did not answer." }
    }
    private func copy(_ t: SkillText) { do { copied = try app.skills.add(t, .copy) } catch { fault = error.told("It could not be saved.") } }
}
