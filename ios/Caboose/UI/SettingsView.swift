import SwiftUI

struct SettingsView: View {
    /// Apple asks for the policy inside the app as well as on the page in the store.
    static let privacy = URL(string: "https://caboose.roundhouse.is/privacy/")!
    var focus: ConnectionsFocus? = nil
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    @State private var signOut = false
    @State private var power: PowerSheet?
    @State private var pushSearch = false
    private enum ConnectionsSheet: Identifiable {
        case mail, service
        var id: Self { self }
    }
    @State private var connSheet: ConnectionsSheet?
    @State private var works = false

    var body: some View {
        @Bindable var app = app
        NavigationStack {
            ScrollViewReader { proxy in
                Form {
                    Group {
                        servers

                        Section {
                            ForEach(Job.allCases.filter(shown)) { job in
                                NavigationLink { ModelPicker(job: job) } label: { row(job) }
                                if job == .chat { ModelCheckRow(); spares }
                            }
                            if let lacking = app.lacking { missingRow(lacking) }
                        } header: { head("Models") } footer: { foot((app.unlisted ? "Your server has no list of its models. Give the name of one to use it for pictures or speech. " : "") + "Every chat uses the chat model, also chats that are open.") }.id("models")

                        ConnectionsSection(onAddMail: { connSheet = .mail }, onAddService: { connSheet = .service })

                        ListenSection()
                        VoiceSection()

                        if app.caps.tools {
                            Section {
                                Toggle(isOn: $app.settings.autoMode) { Text("Auto mode").voice(.body) }.tint(Ink.green)
                                if app.skilled() { NavigationLink { SkillsView() } label: { valueRow("Skills", SettingsQuiet.state({ let n = app.skills.ready.count; return n == 0 ? "None" : "\(n) on" }())) } }
                                NavigationLink { ToolsView() } label: { Text("What Caboose may do").voice(.body) }
                            } header: { head("Tools") } footer: { foot("Auto mode grants every approval until you turn it off.") }
                        }

                    if app.caps.tools {
                        BrowserSettingsSection()
                    }

                    Section {
                        NavigationLink { LanguagePicker() } label: { valueRow("Language", app.settings.language.isEmpty ? "As the iPhone" : app.settings.spoken) }
                        TextField("How should Caboose answer?", text: $app.settings.instructions, prompt: Text("How should Caboose answer?").foregroundStyle(Ink.faint), axis: .vertical).voice(.body).lineLimit(3...8)
                    } header: { head("Instructions") } footer: { foot("Used in chats you start from now on.") }

                    LockSettingsSection()

                    Section {
                        if type.isAccessibilitySize {
                            VStack(alignment: .leading, spacing: 8) {
                                Text("Suggestions").voice(.body)
                                Toggle("Suggestions", isOn: $app.settings.suggestionsOn)
                                    .labelsHidden()
                                    .tint(Ink.green)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .accessibilityElement(children: .combine)
                            .id("suggestions")
                        } else {
                            Toggle(isOn: $app.settings.suggestionsOn) {
                                Text("Suggestions").voice(.body)
                            }
                            .tint(Ink.green)
                            .id("suggestions")
                        }
                    } header: { head("Suggestions") } footer: { foot("Show one quiet card under an answer when a missing ability would have helped. Off turns every suggestion card off.") }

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
                .navigationDestination(isPresented: $pushSearch) { SearchView() }
                .sheet(item: $connSheet) { sheet in
                    switch sheet {
                    case .mail:
                        #if DEBUG
                        AddMailView(seed: Debug.mailAddSeed)
                        #else
                        AddMailView()
                        #endif
                    case .service:
                        AddServerView { _ in }
                    }
                }
                .sheet(isPresented: $works) { ReadySheet { works = false } }
                .onAppear {
                    #if DEBUG
                    if let seed = Debug.probeSeed, focus == nil {
                        let doneLarge = seed == "done" && type.isAccessibilitySize
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
                            if doneLarge { proxy.scrollTo("probe-row", anchor: .bottom) }
                            else { proxy.scrollTo("models", anchor: .top) }
                        }
                    }
                    #endif
                    guard let focus else { return }
                    switch focus {
                    case .connections:
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.08) {
                            proxy.scrollTo("connections", anchor: UnitPoint(x: 0.5, y: 0.15))
                        }
                    case .search:
                        pushSearch = true
                    case .mailAdd:
                        connSheet = .mail
                    case .suggestions:
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.08) {
                            proxy.scrollTo("suggestions", anchor: .center)
                        }
                    case .browser:
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.12) {
                            proxy.scrollTo("browser", anchor: .top)
                        }
                    }
                }
            }
        }
        .task {
            #if DEBUG
            if Debug.mailAddSeed != nil || Debug.calendarSeed != nil || Debug.probeSeed != nil { return }
            #endif
            await app.refresh()
        }
    }

    @ViewBuilder private var servers: some View {
        if app.settings.servers.count > 1 { Section {
            ForEach(app.settings.servers) { s in NavigationLink { ServerView(id: s.id) } label: { ServerLine(server: s) } }
            add
        } header: { head("Servers") } footer: { room } } else { Section {
            HStack(alignment: .firstTextBaseline, spacing: 12) {
                let name = app.ownName(app.settings.of(.chat)) ?? app.service?.name ?? app.list?.program?.label
                Lamp(color: state.0, pulse: app.link == .checking, size: 10).firstLine(of: name != nil ? .body : .mono)
                VStack(alignment: .leading, spacing: 2) { if let name { Text(name).voice(.body) } else { Text(Address.host(app.settings.url)).voice(.mono) }; Text(state.1).voice(.small, Ink.faint) }
            }
            .accessibilityElement(children: .combine)
            let plan = ChatGpt.owns(app.settings.main.url)
            if plan { ChatGptLogin(server: app.settings.main, out: false) } else { Button(PowerSheet.renews(app.settings.main)) { power = .again(app.settings.main) }.voice(.body) }
            add
            Button("What works") { works = true }.voice(.body)
            Button("Sign out") { signOut = true }.voice(.body, Ink.redText)
                .choices($signOut, "Sign out?", note: plan ? ChatGptLogin.signOut : "The key is deleted from this iPhone. Chats, memory and connections stay.") { [Choice(label: "Sign out", red: true) { dismiss(); app.signOut() }] }
        } header: { head("Server") } footer: { room } }
    }
    static func modelValue(for job: Job, model: String, title: String) -> String {
        if !model.isEmpty { return title }
        if job == .second { return ModelPicker.notSet }
        return SettingsQuiet.state(job == .research ? "Same as chat" : "Not chosen")
    }
    private func row(_ job: Job) -> some View {
        let m = app.model(job), s = app.settings.of(job)
        return valueRow(job.label, Self.modelValue(for: job, model: m, title: app.title(m, on: s)), under: s.id == app.settings.of(.chat).id ? "" : app.settings.label(s), note: app.gone(job))
    }
    private var spares: some View {
        ForEach(app.sparesAsked, id: \.server.id) { s in
            Toggle(isOn: Binding(get: { s.yes }, set: { app.setSpare(s.server, $0) })) {
                VStack(alignment: .leading, spacing: 2) { Text(Spare.row(s.server.name)).voice(.body); Text(Spare.note).voice(.small, Ink.faint) }
            }
            .tint(Ink.green)
        }
    }
    /// Said once when chats run on a plan that can do nothing else, and nobody else does it. It is a suggestion in the ledger and can be declined.
    @ViewBuilder private func missingRow(_ words: String) -> some View {
        let nowMs = Int64(Date.now.timeIntervalSince1970 * 1_000)
        let ctx = SuggestionContext(suggestionsEnabled: app.settings.suggestionsOn, relevant: true, alreadySetUp: false, canWork: true, isNewestAnswer: true, hasCompletedFirstAnswer: true, temporary: false, surface: .chat)
        let shown = SuggestionRules.evaluate(ledger: app.settings.suggestionLedger, kind: .voice, context: ctx, nowMs: nowMs).shown
        if shown {
            SuggestionCardView(line: words, button: words.hasPrefix("Voice") ? "Add voice" : words.contains("voice") ? "Add pictures and voice" : "Add pictures", onAccept: {
                app.settings.suggestionLedger = app.settings.suggestionLedger.accept(kind: SuggestionKind.voice.rawValue, nowMs: nowMs)
                power = .add()
            }, onDecline: {
                app.settings.suggestionLedger = app.settings.suggestionLedger.decline(kind: SuggestionKind.voice.rawValue, nowMs: nowMs)
            })
            .listRowBackground(Ink.surface)
            .task(id: app.settings.suggestionLedger.records.count) {
                if SuggestionRules.evaluate(ledger: app.settings.suggestionLedger, kind: .voice, context: ctx, nowMs: nowMs).countsAsNewOffer {
                    app.settings.suggestionLedger = app.settings.suggestionLedger.recordShown(kind: SuggestionKind.voice.rawValue, offeredAt: nowMs, chatId: "", messageId: "")
                }
            }
        }
    }
    private var add: some View { Button("Add a server") { power = .add() }.voice(.body).sheet(item: $power) { $0 } }
    @ViewBuilder private var room: some View { if let t = app.tight { foot(HomeWords.room(t)).textSelection(.enabled) } }
    private var state: (Color, String) {
        switch app.link {
        case .ok: (Ink.green, app.list.map { $0.models.isEmpty ? "Connected, no model list" : $0.models.count == 1 ? "Connected, 1 model" : "Connected, \($0.models.count) models" } ?? "Connected")
        case .checking: (Ink.amber, "Checking")
        case .down: (Ink.red, "Not answering")
        case .refused: (Ink.red, ChatGpt.owns(app.settings.url) ? app.settings.main.needsKey ? "Signed out." : "ChatGPT said no." : "Refused its key")
        case .unknown: (Ink.faint, "Not checked")
        }
    }
    private func shown(_ job: Job) -> Bool {
        if job == .research {
            return app.showsResearchModel
        }
        // Where there are several, a job that only one of them can do has to be found to be given away.
        if app.settings.servers.count > 1, job != .second { return job == .chat || app.settings.servers.contains { app.can(job, $0) } }
        return app.unlisted || { switch job { case .chat: true; case .second: !app.model(.second).isEmpty || app.settings.servers.contains { s in app.options(.second, s).contains { $0.id != app.model(.chat) || s.id != app.settings.of(.chat).id } }; case .research: false; case .images: app.caps.images; case .hear: app.caps.hear; case .speak: app.caps.speak } }()
    }
}

func head(_ t: String) -> some View { Stencil(t, Ink.soft) }
func foot(_ t: String) -> some View { Text(t).voice(.small, Ink.faint) }
/// `under` is a second line below the value, and `note` one below both.
func valueRow(_ name: String, _ value: String, under: String = "", note: String? = nil) -> some View {
    VStack(alignment: .leading, spacing: 2) {
        ViewThatFits(in: .horizontal) {
            HStack {
                Text(name).voice(.body).lineLimit(1).fixedSize(horizontal: true, vertical: false)
                Spacer(minLength: 12)
                VStack(alignment: .trailing, spacing: 2) {
                    if !value.isEmpty { Text(value).voice(.small, Ink.faint) }
                    if !under.isEmpty { Text(under).voice(.small, Ink.faint) }
                }
                .lineLimit(1).fixedSize(horizontal: true, vertical: false)
            }
            VStack(alignment: .leading, spacing: 2) {
                Text(name).voice(.body)
                if !value.isEmpty { Text(value).voice(.small, Ink.faint) }
                if !under.isEmpty { Text(under).voice(.small, Ink.faint) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        if let note { Text(note).voice(.small, Ink.soft) }
    }
}
extension View {
    /// A page of Settings under the first one.
    func settingsPage(_ title: String) -> some View {
        tint(Ink.soft).scrollContentBackground(.hidden).grounded().navigationTitle(title).toolbarTitleDisplayMode(.inline)
    }
}

/// The one switch for the health folder lock, between Instructions and Suggestions.
private struct LockSettingsSection: View {
    @Environment(AppModel.self) private var app
    @Environment(\.scenePhase) private var phase

    var body: some View {
        let canLock = app.lock.canUseDeviceLock
        let state = AppLock.settingsState(canLock: canLock, on: app.settings.lockOn)
        Section {
            Text(state).voice(.small, Ink.soft).accessibilityLabel("\(HealthWords.lockSettingsTitle): \(state)")
            if AppLock.showsSwitch(canLock: canLock) {
                Toggle(isOn: Binding(get: { app.settings.lockOn }, set: { new in Task { await app.setLockOn(new) } })) {
                    Text(HealthWords.lockSwitch).voice(.body).fixedSize(horizontal: false, vertical: true)
                }
                .tint(Ink.green)
                .accessibilityValue(state)
            } else {
                Text(HealthWords.noScreenLock).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                OpenSettings(title: HealthWords.openSettings).buttonStyle(OutlineButton())
            }
        } header: { head(HealthWords.lockSettingsTitle) } footer: {
            if canLock { foot(HealthWords.lockUnder) }
        }
        .id("lock")
        .listRowBackground(Ink.surface)
    }
}

/// The language Caboose writes in for the person, whatever language a mail or paper is in. Those of the iPhone come first.
private struct LanguagePicker: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    private let codes = PersonLanguage.choices()
    var body: some View {
        List {
            Section {
                ModelChoice(name: "As the iPhone (\(PersonLanguage.name("")))", plain: true, on: app.settings.language.isEmpty) { pick("") }
                ForEach(codes, id: \.self) { c in ModelChoice(name: PersonLanguage.of(c) ?? c, plain: true, on: app.settings.language == c) { pick(c) } }
            } footer: { foot("Caboose writes to you in it, also about mail in other languages. Replies to others stay in their language.") }
        }
        .settingsPage("Language")
    }
    private func pick(_ c: String) { app.settings.language = c; dismiss() }
}

struct ModelPicker: View {
    static let notSet = "Off"
    let job: Job
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    @State private var words = ""
    /// The server whose models are shown, when a person has to pick one there before the job moves.
    @State private var looks: String?
    @State private var power: PowerSheet?
    private var several: Bool { app.settings.servers.count > 1 }
    private var now: ModelServer { app.settings.of(job) }
    private var place: ModelServer { looks.flatMap(app.settings.server(_:)) ?? now }

    var body: some View {
        let place = place, chats = app.settings.of(.chat).id, list = app.states[place.url].list
        // The chat model has already answered when another one is asked.
        let all = app.options(job, place).filter { job != .second || $0.id != app.model(.chat) || place.id != chats }
        List {
            if job == .second {
                Section { Text("Asked when you tap Ask another model. Without one you pick from a list each time.").voice(.small, Ink.soft) }
                    .listRowBackground(Color.clear).listRowInsets(.init(top: 8, leading: 4, bottom: 8, trailing: 4)).listRowSeparator(.hidden)
            }
            if job == .research {
                Section { Text("Used for research runs. Same as chat uses your current chat model.").voice(.small, Ink.soft) }
                    .listRowBackground(Color.clear).listRowInsets(.init(top: 8, leading: 4, bottom: 8, trailing: 4)).listRowSeparator(.hidden)
            }
            if several, words.isEmpty { servers }
            Section {
                if let g = app.gone(job), looks == nil { Text(g).voice(.small, Ink.soft).listRowBackground(Ink.surface) }
                if (job == .second || job == .research), !all.isEmpty, words.isEmpty { ModelChoice(name: job == .research ? "Same as chat" : Self.notSet, plain: true, on: app.model(job).isEmpty) { pick("") } }
                ForEach(all.filter { $0.fits(words) }) { m in ModelChoice(name: m.shown, detail: job == .research ? m.researchDetail : (job == .chat || job == .second ? m.can : nil), on: place.id == now.id && m.id == app.model(job)) { pick(m.id) } }
                if all.isEmpty { if several, list == nil { Text("The list of models has not come yet.").voice(.small, Ink.soft).listRowBackground(Ink.surface) } else if !several || list?.models.isEmpty == true { ModelName(word: "Use", name: place.id == now.id ? app.model(job) : "", none: job != .chat, act: pick) } }
            } header: { if several { head("Model") } }
        }
        .listSectionSpacing(8).scrollContentBackground(.hidden).grounded()
        .modifier(Searching(on: all.count > 8, words: $words)).navigationTitle(job.label).toolbarTitleDisplayMode(.inline)
        // One without a job is not asked by itself, so it is when somebody wants to give it one.
        .task(id: place.id) { if several, list == nil { await app.refresh(place) } }
        .sheet(item: $power) { $0 }
    }
    private var servers: some View {
        Section {
            ForEach(app.settings.servers) { s in
                let can = app.can(job, s) && !s.needsKey, first = s.id == app.settings.main.id
                ModelChoice(name: first ? "Same server" : s.name, detail: [first ? s.name : "", s.needsKey ? s.lacks.prefix(1).uppercased() + s.lacks.dropFirst() + "." : can ? "" : ServerWords.none].filter { !$0.isEmpty }.joined(separator: ". "), plain: true, on: s.id == place.id) { give(s) }
                    .disabled(!can && s.id != now.id)
            }
            Button("Add a server for this") { power = .add(job) }.voice(.body, Ink.redText).listRowBackground(Ink.surface)
        } header: { head("Server") }
    }
    private func give(_ s: ModelServer) {
        if s.id == now.id { looks = nil } else if let m = app.moving(job, to: s) { looks = nil; app.choose(job, m, on: s) } else { looks = s.id }
    }
    private func pick(_ id: String) { app.choose(job, id, on: place); dismiss() }
}

extension ServerModel {
    func fits(_ words: String) -> Bool { words.isEmpty || id.localizedCaseInsensitiveContains(words) || title?.localizedCaseInsensitiveContains(words) == true }
    /// The line under a name: only what the server says about it.
    var can: String? {
        let parts = [vision == true ? "reads photos" : nil, tools == false ? "cannot use tools" : nil, loaded == false ? "not loaded yet" : nil].compactMap(\.self)
        return parts.isEmpty ? nil : parts.joined(separator: ", ")
    }
    /// Stated facts for the Research picker: self-searching, tools, window, price.
    var researchDetail: String? {
        let win = window >= 1_000_000 ? "\(window / 1_000_000)M window" : window >= 1_000 ? "\(window / 1_000)k window" : window > 0 ? "\(window) window" : nil
        let cost = price.map { p -> String in
            if p.input == 0, (p.output ?? 0) == 0 { return "free" }
            func fmt(_ v: Double) -> String { v == v.rounded() ? "$\(Int(v))" : String(format: "$%.2f", v) }
            return p.output.map { "\(fmt(p.input)) / \(fmt($0)) per 1M" } ?? "\(fmt(p.input)) per 1M"
        }
        let parts = [searches == true ? "searches by itself" : nil, tools == true ? "uses tools" : tools == false ? "no tools" : nil, win, cost].compactMap(\.self)
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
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
                    if let detail, !detail.isEmpty { Text(detail).voice(.small, Ink.faint) }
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

/// One tap measures what the chat model can do, for the settings row and the self-help report.
private struct ModelCheckRow: View {
    @Environment(AppModel.self) private var app
    @State private var busy: Bool = {
        #if DEBUG
        return Debug.probeBusy
        #else
        return false
        #endif
    }()
    var body: some View {
        let sv = app.settings.of(.chat), model = app.model(.chat), check = app.states[sv.url].list?.check(model)
        if !model.isEmpty {
            VStack(alignment: .leading, spacing: 6) {
                Text("Sends a few small requests to your server for this model. It costs a few tokens.").voice(.small, Ink.faint)
                Button(busy ? "Checking" : "Check what this model can do") {
                    guard !busy else { return }
                    busy = true
                    Task {
                        _ = await ToolCheck.checkAndStore(app, server: sv, model: model)
                        busy = false
                    }
                }
                .buttonStyle(WordButton(color: Ink.text)).disabled(busy).target().accessibilityAddTraits(.isButton)
                if let check {
                    VStack(alignment: .leading, spacing: 2) {
                        ForEach(check.lines, id: \.self) { Text($0).voice(.body).foregroundStyle(Ink.text).multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true) }
                    }
                    .fixedSize(horizontal: false, vertical: true)
                }
            }
            .padding(.vertical, 4).id("probe-row")
        }
    }
}
