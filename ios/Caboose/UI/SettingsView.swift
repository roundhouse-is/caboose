import SwiftUI

enum SettingsPage: Hashable {
    case server, connections, search, mayDo, instructions, voice, look, backup, more, skills, suggestions, browser, lock, about, shopping, runTimes, whatsNew, report
    case computer(ComputerAt)
}

/// The top of Settings: the same eight rows on both phones. Each row opens a page.
struct SettingsView: View {
    /// Apple asks for the policy inside the app as well as on the page in the store.
    static let privacy = URL(string: "https://caboose.roundhouse.is/privacy/")!
    var focus: ConnectionsFocus? = nil
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.dismiss) private var dismiss
    @State private var path: [SettingsPage] = []
    private enum ConnectionsSheet: Identifiable {
        case mail, service
        var id: Self { self }
    }
    @State private var connSheet: ConnectionsSheet?

    static func connectionsNeed(_ app: AppModel) -> Int {
        var n = 0
        for box in app.mail.all {
            // A calendar that waits for an answer counts once, with whatever the mail needs.
            if CalendarDesk.ask(box) != nil { n += 1; continue }
            guard box.read || box.send else { continue }
            if !app.mail.hasCredential(box) { n += 1; continue }
            switch box.state {
            case .failed(.signInAgain), .failed(.needsAppPassword), .failed(.appPasswordsOff): n += 1
            default: break
            }
        }
        for c in app.connections.all where c.on {
            let st = app.connections.signIns.status(c.id).state
            if st == .signIn || st == .fault { n += 1 }
        }
        return n
    }

    static func input(_ app: AppModel) -> SettingsRows.Input {
        let s = app.settings
        let server: String
        if s.servers.isEmpty { server = "Not set up" }
        else if s.servers.count > 1 { server = "\(s.servers.count) servers" }
        else {
            let name = app.service?.name ?? app.ownName(s.main) ?? Address.host(s.main.url)
            server = "\(name), \(app.link == .down || app.link == .refused ? "not answering" : "connected")"
        }
        let health = app.store.everyFolder.contains { $0.isHealth }
        let lockState = AppLock.settingsState(canLock: app.lock.canUseDeviceLock, on: s.lockOn)
        let caps = app.caps
        let voiceLine = !caps.aloud ? "" : app.settings.phoneSpeaks || !caps.speak ? "This iPhone" : (app.voice.isEmpty ? "Heart" : app.voice)
        let short = app.backups.short
        let backup: String
        if !short.isEmpty { backup = short }
        else if let last = app.backups.state.last {
            let f = DateFormatter(); f.locale = Locale(identifier: "en_GB"); f.dateFormat = "d MMM"
            backup = f.string(from: last.at)
        } else { backup = "Not backed up" }
        let look: String = switch s.look { case .system: "System"; case .light: "Light"; case .dark: "Dark" }
        let computer = ComputerSwitch.on ? ComputerShelf.shared.setting(network: true) : nil
        return SettingsRows.Input(
            platform: "iphone", hasServer: !s.servers.isEmpty, server: server,
            connectionsNeed: connectionsNeed(app), tools: app.caps.tools, autoMode: s.autoMode,
            instructionsSet: !s.instructions.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
            voice: caps.voicePage, voiceLine: voiceLine, look: look, backup: backup,
            healthFolder: health, lockState: lockState, skills: app.skilled(), suggestions: true,
            browser: app.caps.tools, bank: false, replyHelp: false, calls: false, callsNeed: false,
            screenControl: false, python: false, about: true,
            version: WhatsNew.row(WhatsNew.here), computer: computer?.value, computerAmber: computer?.amber
        )
    }

    static func result(_ app: AppModel) -> SettingsResult { SettingsRows.result(input(app)) }
    static func modelValue(for job: Job, model: String, title: String) -> String { ServerSettingsPage.modelValue(for: job, model: model, title: title) }

    var body: some View {
        @Bindable var app = app
        let result = Self.result(app)
        NavigationStack(path: $path) {
            List {
                ForEach(result.top) { e in
                    Group {
                        switch e.id {
                        case "server": NavigationLink(value: SettingsPage.server) { settingsRow(e) }
                        case "computer": NavigationLink(value: SettingsPage.computer(.home)) { settingsRow(e) }
                        case "connections": NavigationLink(value: SettingsPage.connections) { settingsRow(e) }
                        case "may-do": NavigationLink(value: SettingsPage.mayDo) { settingsRow(e) }
                        case "instructions": NavigationLink(value: SettingsPage.instructions) { settingsRow(e) }
                        case "voice": NavigationLink(value: SettingsPage.voice) { settingsRow(e) }
                        case "look": NavigationLink(value: SettingsPage.look) { settingsRow(e) }
                        case "backup": NavigationLink(value: SettingsPage.backup) { settingsRow(e) }
                        case "lock": NavigationLink(value: SettingsPage.lock) { settingsRow(e) }
                        case "more": NavigationLink(value: SettingsPage.more) { settingsRow(e) }
                        case "report": NavigationLink(value: SettingsPage.report) { settingsRow(e) }
                        default: EmptyView()
                        }
                    }
                    .listRowBackground(Ink.surface)
                }
            }
            .listStyle(.plain).scrollContentBackground(.hidden).surfaced()
            .navigationTitle("Settings").toolbarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() }.tint(Ink.text) }
            }
            .navigationDestination(for: SettingsPage.self) { page in
                Group {
                    switch page {
                    case .server: ServerSettingsPage()
                    case .connections: ConnectionsSection(onAddMail: { connSheet = .mail }, onAddService: { connSheet = .service })
                    case .search: SearchView()
                    case .mayDo: ToolsView()
                    case .instructions: InstructionsPage()
                    case .voice: VoiceSettingsPage()
                    case .look: LookPage()
                    case .backup: BackupView()
                    case .more: MoreSettingsView()
                    case .skills: SkillsView()
                    case .suggestions: SuggestionsPage()
                    case .browser: BrowserSettingsPage()
                    case .lock: LockPage()
                    case .about: AboutPage()
                    case .shopping: ShoppingSettingsPage()
                    case .runTimes: RunTimesPage()
                    case .whatsNew: WhatsNewPage()
                    case .report: ReportPage()
                    case .computer(let place): ComputerPages(place: place, path: $path) { dismiss() }.onAppear { LastPages.at(.computer) }
                    }
                }
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() }.tint(Ink.text) } }
            }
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
            .onAppear {
                #if DEBUG
                if Debug.probeSeed != nil, focus == nil { path = [.server]; return }
                #endif
                guard let focus else { return }
                switch focus {
                case .connections: path = [.connections]
                case .search: path = [.connections, .search]
                case .mailAdd: connSheet = .mail
                case .suggestions: path = [.more, .suggestions]
                case .browser: path = [.more, .browser]
                case .shopping: path = [.shopping]
                case .server: path = [.server]
                case .runTimes: path = [.more, .about, .runTimes]
                case .whatsNew: path = [.more, .whatsNew]
                }
            }
        }
        .task {
            guard ComputerSwitch.on else { return }
            ComputerShelf.shared.load()
            if let all = ComputerShelf.shared.computers, all.count == 1 { await ComputerShelf.shared.desk(all[0].id).refresh() }
        }
        .task {
            #if DEBUG
            if Debug.mailAddSeed != nil || Debug.calendarSeed != nil || Debug.probeSeed != nil || Debug.shellSeed != nil || Debug.runTimesSeed != nil { return }
            #endif
            await app.refresh()
        }
        // Back on the page under this sheet.
        .onDisappear { LastPages.at(router.place) }
        .presentationBackground(Ink.ground)
    }
}

/// One of the settings rows: the name, and the state on the right, or under it when the text is large.
func settingsRow(_ e: SettingsEntry) -> some View { SettingsRowView(e: e) }

private struct SettingsRowView: View {
    let e: SettingsEntry
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        let stacked = VStack(alignment: .leading, spacing: 2) {
            Text(e.title).voice(.body)
            if !e.value.isEmpty { Text(e.value).voice(.small, e.amber ? Ink.amberText : Ink.faint) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        // At the largest text every row keeps its value under its name, so the values stay in one column.
        Group {
            if type.isAccessibilitySize { stacked } else {
                ViewThatFits(in: .horizontal) {
                    HStack {
                        Text(e.title).voice(.body).lineLimit(1).fixedSize(horizontal: true, vertical: false)
                        Spacer(minLength: 12)
                        if !e.value.isEmpty { Text(e.value).voice(.small, e.amber ? Ink.amberText : Ink.faint).lineLimit(1).fixedSize(horizontal: true, vertical: false) }
                    }
                    stacked
                }
            }
        }
        .frame(minHeight: 44).contentShape(.rect)
        .accessibilityElement(children: .combine)
    }
}

/// The server and its models, and signing out.
struct ServerSettingsPage: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var signOut = false
    @State private var power: PowerSheet?
    @State private var works = false
    @State private var naming = false

    var body: some View {
        @Bindable var app = app
        Form {
            Group {
                servers

                Section {
                    ForEach(Job.allCases.filter(shown)) { job in
                        NavigationLink { ModelPicker(job: job) } label: { row(job) }
                        if job == .chat {
                            ModelCheckRow(); spares
                            if app.list?.kinds == false {
                                VStack(alignment: .leading, spacing: 6) {
                                    Text("Your server does not say which model makes pictures or speaks. Name one if it has one.").voice(.small, Ink.soft)
                                    Button("Name a model") { naming = true }.voice(.body, Ink.redText)
                                }
                            }
                        }
                    }
                    if let lacking = app.lacking { missingRow(lacking) }
                    NavigationLink { FormTranslationSettingsPage(server: app.settings.of(.chat)) } label: {
                        valueRow(FormWords.formTranslationTitle, formConcurrencyLabel(app.settings.of(.chat)))
                    }
                } header: { head("Models") } footer: { foot((app.unlisted ? "Your server has no list of its models. Give the name of one to use it for pictures or speech. " : "") + "Every chat uses the chat model, also chats that are open.") }.id("models")
            }
            .listRowBackground(Ink.surface)
        }
        .settingsPage("Server")
        .sheet(isPresented: $works) { ReadySheet { works = false } }
        .sheet(isPresented: $naming) {
            NavigationStack { ModelPicker(job: .images).toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close") { naming = false } } } }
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
                .choices($signOut, "Sign out?", note: plan ? ChatGptLogin.signOut : "The key is deleted from this iPhone. Chats, About me and connections stay.") { [Choice(label: "Sign out", red: true) { dismiss(); app.signOut() }] }
        } header: { head("Server") } footer: { room } }
    }
    /// `talks`: Live has a model to talk with, chosen or not.
    static func modelValue(for job: Job, model: String, title: String, talks: Bool = true) -> String {
        if job == .live { return !talks ? "Not chosen" : model.isEmpty ? RealtimePicker.chosen : title }
        if !model.isEmpty { return title }
        if job == .second { return ModelPicker.notSet }
        return SettingsQuiet.state(job == .research ? "Same as chat" : "Not chosen")
    }
    private func row(_ job: Job) -> some View { JobRow(job: job, name: job.label) }
    private func formConcurrencyLabel(_ server: ModelServer) -> String {
        let configured = app.settings.formConcurrency[server.id] ?? 0
        if (1...5).contains(configured) { return "\(configured)" }
        let autoCount = app.states[server.url].list?.program != nil ? FormTranslate.localDefaultConcurrency : FormTranslate.gatewayDefaultConcurrency
        return "Auto (\(autoCount))"
    }
    private var spares: some View {
        ForEach(app.sparesAsked, id: \.server.id) { s in
            Toggle(isOn: Binding(get: { s.yes }, set: { app.setSpare(s.server, $0) })) {
                VStack(alignment: .leading, spacing: 2) { Text(Spare.row(s.server.name)).voice(.body); Text(Spare.note).voice(.small, Ink.faint) }
            }
            .tint(Ink.green)
        }
    }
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
        if job == .live {
            return app.settings.servers.contains { app.can(.live, $0) }
        }
        if app.settings.servers.count > 1, job != .second { return job == .chat || app.settings.servers.contains { app.can(job, $0) } }
        return app.unlisted || { switch job { case .chat: true; case .second: !app.model(.second).isEmpty || app.settings.servers.contains { s in app.options(.second, s).contains { $0.id != app.model(.chat) || s.id != app.settings.of(.chat).id } }; case .research, .live: false; case .images: app.caps.images; case .hear: app.caps.hear; case .speak: app.caps.speak || !app.options(.speak, app.settings.of(.speak)).isEmpty } }()
    }
}

struct InstructionsPage: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        @Bindable var app = app
        Form {
            Section {
                NavigationLink { LanguagePicker() } label: { valueRow("Language", app.settings.language.isEmpty ? "As the iPhone" : app.settings.spoken) }
                TextField("How should Caboose answer?", text: $app.settings.instructions, prompt: Text("How should Caboose answer?").foregroundStyle(Ink.faint), axis: .vertical).voice(.body).lineLimit(3...8)
            } header: { head("Your instructions") } footer: { foot("Used in chats you start from now on.") }
            .listRowBackground(Ink.surface)

            Section {
                if type.isAccessibilitySize {
                    VStack(alignment: .leading, spacing: 8) {
                        Text(FormWords.onDeviceSettingTitle).voice(.body)
                        Toggle(FormWords.onDeviceSettingTitle, isOn: $app.settings.onDeviceFormTranslation).labelsHidden().tint(Ink.green)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .accessibilityElement(children: .combine)
                } else {
                    Toggle(isOn: $app.settings.onDeviceFormTranslation) {
                        Text(FormWords.onDeviceSettingTitle).voice(.body)
                    }
                    .tint(Ink.green)
                }
            } header: { head("Forms") } footer: { foot(FormWords.onDeviceSettingNote) }
            .listRowBackground(Ink.surface)
        }
        .settingsPage("Your instructions")
    }
}

/// Advanced per-server form translation settings: concurrency (Auto/1-5), optional per-model override, and model roles.
struct FormTranslationSettingsPage: View {
    let server: ModelServer
    @Environment(AppModel.self) private var app

    var body: some View {
        let list = app.states[server.url].list
        let autoCount = list?.program != nil ? FormTranslate.localDefaultConcurrency : FormTranslate.gatewayDefaultConcurrency
        let activeModel = app.settings.of(.chat).id == server.id ? app.model(.chat) : (list?.models(for: .chat).first?.id ?? "")
        let serverChoice = app.settings.formConcurrency[server.id] ?? 0
        let modelKey = "\(server.id)|\(activeModel)"
        let modelChoice = app.settings.formModelConcurrency[modelKey] ?? 0
        let concurrencyOptions = [(0, "Auto (\(autoCount))"), (1, "1"), (2, "2"), (3, "3"), (4, "4"), (5, "5")]
        let modelOptions = [(0, "Use server setting"), (1, "1"), (2, "2"), (3, "3"), (4, "4"), (5, "5")]

        Form {
            Section {
                ChoiceRow(FormWords.translateAtOnceTitle, concurrencyOptions, serverChoice) { picked in
                    if picked == 0 {
                        app.settings.formConcurrency[server.id] = nil
                    } else {
                        app.settings.formConcurrency[server.id] = picked
                    }
                }
            } header: { head(FormWords.translateAtOnceTitle) } footer: {
                foot("Auto runs 3 batches at once on gateways and 1 on local programs.")
            }
            .listRowBackground(Ink.surface)

            if !activeModel.isEmpty {
                Section {
                    ChoiceRow(FormWords.modelOverrideTitle, modelOptions, modelChoice) { picked in
                        if picked == 0 {
                            app.settings.formModelConcurrency[modelKey] = nil
                        } else {
                            app.settings.formModelConcurrency[modelKey] = picked
                        }
                    }
                } header: { head(activeModel) } footer: {
                    foot("Optional override for this model when it shares limited slots.")
                }
                .listRowBackground(Ink.surface)
            }

            Section {
                ForEach(ModelRole.allCases) { role in
                    let mapped = app.settings.roleMappings(for: server)[role.rawValue] ?? ""
                    NavigationLink {
                        FormRoleModelPicker(server: server, role: role)
                    } label: {
                        valueRow(role.label, mapped.isEmpty ? "Automatic" : mapped)
                    }
                }
            } header: { head(FormWords.modelRolesTitle) } footer: {
                foot("Map custom aliases on this server to a role, or leave Automatic to resolve from server capabilities and fall back to your chat model.")
            }
            .listRowBackground(Ink.surface)
        }
        .settingsPage(FormWords.formTranslationTitle)
    }
}

private struct FormRoleModelPicker: View {
    let server: ModelServer
    let role: ModelRole
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let current = app.settings.roleMappings(for: server)[role.rawValue] ?? ""
        let models = app.states[server.url].list?.models(for: .chat) ?? []
        List {
            Section {
                Text(role.detail).voice(.small, Ink.soft)
            }
            .listRowBackground(Color.clear).listRowSeparator(.hidden)

            Section {
                ModelChoice(name: "Automatic", plain: true, on: current.isEmpty) {
                    setMapping("")
                }
                ForEach(models) { m in
                    ModelChoice(name: m.shown, detail: m.can, on: current == m.id) {
                        setMapping(m.id)
                    }
                }
            }
        }
        .scrollContentBackground(.hidden).groundedFlush()
        .navigationTitle(role.label)
        .toolbarTitleDisplayMode(.inline)
    }

    private func setMapping(_ id: String) {
        var map = app.settings.formRoleModels[server.id] ?? [:]
        map[role.rawValue] = id.isEmpty ? nil : id
        app.settings.formRoleModels[server.id] = map.isEmpty ? nil : map
        dismiss()
    }
}

private struct VoiceSettingsPage: View {
    var body: some View {
        List {
            TalksSection()
            ListenSection()
            VoiceSection()
        }
        .listStyle(.plain).scrollContentBackground(.hidden).groundedFlush()
        .settingsPage("Voice")
    }
}

private struct LookPage: View {
    @Environment(AppModel.self) private var app
    var body: some View {
        Form {
            Section {
                ChoiceRow("Appearance", [(Settings.Look.system, "System"), (.light, "Light"), (.dark, "Dark")], app.settings.look) { app.settings.look = $0 }
            } header: { head("Look") }
            .listRowBackground(Ink.surface)
        }
        .settingsPage("Look")
    }
}

private struct SuggestionsPage: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        @Bindable var app = app
        Form {
            Section {
                if type.isAccessibilitySize {
                    VStack(alignment: .leading, spacing: 8) {
                        Text("Suggestions").voice(.body)
                        Toggle("Suggestions", isOn: $app.settings.suggestionsOn).labelsHidden().tint(Ink.green)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .accessibilityElement(children: .combine)
                } else {
                    Toggle(isOn: $app.settings.suggestionsOn) { Text("Suggestions").voice(.body) }.tint(Ink.green)
                }
            } header: { head("Suggestions") } footer: { foot("Show one quiet card under an answer when a missing ability would have helped. Off turns every suggestion card off.") }
            .listRowBackground(Ink.surface)
        }
        .settingsPage("Suggestions")
    }
}

private struct ShoppingSettingsPage: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        @Bindable var app = app
        Form {
            Section {
                VStack(alignment: .leading, spacing: 6) {
                    if type.isAccessibilitySize {
                        VStack(alignment: .leading, spacing: 8) {
                            Text("Birthday and end-of-year reminders").voice(.body)
                            Toggle("Birthday and end-of-year reminders", isOn: $app.settings.shopGifts).labelsHidden().tint(Ink.green)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .accessibilityElement(children: .combine)
                    } else {
                        Toggle(isOn: $app.settings.shopGifts) {
                            Text("Birthday and end-of-year reminders").voice(.body)
                        }
                        .tint(Ink.green)
                    }
                    Text("Birthdays come to Your turn two weeks ahead, end-of-year gifts from 1 December. Off ends the steps; your gift lists stay.")
                        .voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                Button {
                    app.shop.showGiftCalendars = true
                } label: {
                    HStack(spacing: 8) {
                        valueRow("Calendars for birthdays", app.settings.giftCalendars.isEmpty ? "None" : app.settings.giftCalendars.count == 1 ? "1 chosen" : "\(app.settings.giftCalendars.count) chosen")
                        Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(Ink.faint).accessibilityHidden(true)
                    }
                }
                .buttonStyle(.plain)
                .foregroundStyle(Ink.text)
            }
            .listRowBackground(Ink.surface)
            let stopped = app.shop.stoppedGifts
            if !stopped.isEmpty {
                Section {
                    ForEach(stopped, id: \.id) { g in
                        let name = GiftStop.of(occasion: g.occasion, title: g.title).listed
                        let again = Button("Remind me again") { app.shop.remindAgain(g) }
                            .voice(.smallStrong, Ink.redText)
                            .buttonStyle(.plain)
                            .target()
                            .accessibilityLabel("Remind me again: \(name)")
                        ViewThatFits(in: .horizontal) {
                            HStack(spacing: 12) {
                                Text(name).voice(.body).frame(maxWidth: .infinity, alignment: .leading)
                                again.fixedSize()
                            }
                            VStack(alignment: .leading, spacing: 4) {
                                Text(name).voice(.body).fixedSize(horizontal: false, vertical: true)
                                again
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                        }
                    }
                } header: {
                    Text("No reminders for").voice(.smallStrong, Ink.soft).accessibilityAddTraits(.isHeader)
                }
                .listRowBackground(Ink.surface)
            }
        }
        .settingsPage("Your shopping")
    }
}

private struct BrowserSettingsPage: View {
    var body: some View {
        List { BrowserSettingsSection() }
            .listStyle(.plain).scrollContentBackground(.hidden).groundedFlush()
            .settingsPage("Browser")
    }
}

private struct LockPage: View {
    var body: some View {
        List { LockSettingsSection() }
            .listStyle(.plain).scrollContentBackground(.hidden).groundedFlush()
            .settingsPage("Lock")
    }
}

/// The lock of Settings over a page that needs it, so that Done leads back to that page.
struct LockSheet: View {
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        NavigationStack {
            LockPage().toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() }.tint(Ink.text) } }
        }
        .presentationBackground(Ink.ground)
    }
}

private struct AboutPage: View {
    @Environment(AppModel.self) private var app
    @State private var tester = false
    var body: some View {
        List {
            Section {
                valueRow("Version", Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "")
                if let l = app.last {
                    valueRow("Last answer", l.model)
                    valueRow("Read by the server", "\(l.usage.prompt) tokens" + (l.usage.prompt > 0 ? ", \(l.usage.cached * 100 / l.usage.prompt)% from its cache" : ""))
                }
                if app.ear.can != .no || ComputerSwitch.on { NavigationLink { Credits() } label: { Text("Credits").voice(.body) } }
                if tester { NavigationLink(value: SettingsPage.runTimes) { Text("Background runs").voice(.body) } }
                Link("Privacy policy", destination: SettingsView.privacy).voice(.body, Ink.redText)
            } header: { head("About") }
            .listRowBackground(Ink.surface)
        }
        .listStyle(.plain).scrollContentBackground(.hidden).groundedFlush()
        .settingsPage("About")
        .task { tester = await RunTimesPage.tester() }
    }
}

private struct MoreSettingsView: View {
    @Environment(AppModel.self) private var app
    var body: some View {
        let result = SettingsView.result(app)
        List {
            ForEach(result.more) { e in
                Group {
                    switch e.id {
                    case "skills": NavigationLink { SkillsView() } label: { settingsRow(e) }
                    case "suggestions": NavigationLink { SuggestionsPage() } label: { settingsRow(e) }
                    case "shopping": NavigationLink { ShoppingSettingsPage() } label: { settingsRow(e) }
                    case "browser": NavigationLink { BrowserSettingsPage() } label: { settingsRow(e) }
                    case "lock": NavigationLink { LockPage() } label: { settingsRow(e) }
                    case "whats-new": NavigationLink { WhatsNewPage() } label: { settingsRow(e) }
                    case "about": NavigationLink { AboutPage() } label: { settingsRow(e) }
                    default: EmptyView()
                    }
                }
                .listRowBackground(Ink.surface)
            }
        }
        .listStyle(.plain).scrollContentBackground(.hidden).surfaced()
        .settingsPage("More settings")
    }
}

func head(_ t: String) -> some View { Stencil(t, Ink.soft) }
func foot(_ t: String) -> some View { Text(t).voice(.small, Ink.faint) }
/// `under` is a second line below the value, and `note` one below both.
/// The model that does `job`, and its server where that is not the one of the chats.
struct JobRow: View {
    let job: Job, name: String
    @Environment(AppModel.self) private var app
    /// What stands in the row.
    static func value(_ job: Job, _ app: AppModel) -> String {
        let m = app.model(job), s = app.settings.of(job)
        // Which AI that is, the computer says with each answer.
        if s.computer != nil, !m.isEmpty { return s.name }
        let title = job == .live && !m.isEmpty ? (app.states[s.url].list?.models.first { $0.id == m }.map(RealtimePicker.displayName) ?? Realtime.shownName(m)) : app.title(m, on: s)
        return ServerSettingsPage.modelValue(for: job, model: m, title: title, talks: app.realtimeResolved()?.resolved.model != nil || app.liveRefused != nil)
    }
    var body: some View {
        valueRow(name, Self.value(job, app), under: app.place(job), note: app.gone(job) ?? (job == .live ? app.liveRefused : nil))
    }
}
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
        tint(Ink.soft).scrollContentBackground(.hidden).groundedFlush().navigationTitle(title).toolbarTitleDisplayMode(.inline)
            .onAppear { if let p = ReportPlace(rawValue: title) { LastPages.at(p) } }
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
    var fromSheet = false
    var onPickedLive: (((server: String, model: String)?) -> Void)? = nil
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
                if let g = app.gone(job) ?? (job == .live ? app.liveRefused : nil), looks == nil { Text(g).voice(.small, Ink.soft).listRowBackground(fromSheet ? Ink.coal : Ink.surface) }
                if job == .live, !all.isEmpty, words.isEmpty {
                    let chosen = place.id == now.id && (app.settings.pick(.live).model.isEmpty || app.gone(.live) != nil)
                    ModelChoice(name: RealtimePicker.chosen, plain: true, on: chosen) { pick("") }.listRowBackground(fromSheet ? Ink.coal : Ink.surface)
                }
                if (job == .second || job == .research), !all.isEmpty, words.isEmpty { ModelChoice(name: job == .research ? "Same as chat" : Self.notSet, plain: true, on: app.model(job).isEmpty) { pick("") } }
                ForEach(all.filter { $0.fits(words) }) { m in
                    let name = job == .live ? RealtimePicker.displayName(m) : m.shown
                    let detail = job == .live ? RealtimePicker.from(m.realtimeProbed == true) : job == .research ? m.researchDetail : (job == .chat || job == .second ? m.can : nil)
                    let selected = job == .live ? (place.id == now.id && !app.settings.pick(.live).model.isEmpty && app.gone(.live) == nil && m.id == app.model(.live)) : (place.id == now.id && m.id == app.model(job))
                    ModelChoice(name: name, detail: detail, on: selected) { pick(m.id) }.listRowBackground(fromSheet ? Ink.coal : Ink.surface)
                }
                if all.isEmpty {
                    if job == .live { Text("No model for this is listed.").voice(.small, Ink.soft).listRowBackground(fromSheet ? Ink.coal : Ink.surface) }
                    else if several, list == nil { Text("The list of models has not come yet.").voice(.small, Ink.soft).listRowBackground(Ink.surface) }
                    else if !several || list?.models.isEmpty == true { ModelName(word: "Use", name: place.id == now.id ? app.model(job) : "", none: job != .chat, act: pick) }
                }
                else if list?.kinds == false, job != .chat, job != .live, words.isEmpty { ModelName(word: "Use", name: place.id == now.id ? app.model(job) : "", none: true, act: pick) }
            } header: { if several { head("Model") } }
        }
        .listSectionSpacing(8).scrollContentBackground(.hidden).background(fromSheet ? Ink.coal : Ink.ground)
        .modifier(Searching(on: all.count > 8, words: $words)).navigationTitle(job.label).toolbarTitleDisplayMode(.inline)
        .toolbar {
            if fromSheet { ToolbarItem(placement: .cancellationAction) { Button("Close") { dismiss() }.tint(Ink.text) } }
        }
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
                    .listRowBackground(fromSheet ? Ink.coal : Ink.surface)
            }
            if !fromSheet { Button("Add a server for this") { power = .add(job) }.voice(.body, Ink.redText).listRowBackground(Ink.surface) }
        } header: { head("Server") }
    }
    private func give(_ s: ModelServer) {
        if s.id == now.id { looks = nil } else if let m = app.moving(job, to: s) { looks = nil; let before = job == .live ? app.talkerRoute().map { ($0.server.id, $0.model.id) } : nil; app.choose(job, m, on: s); if job == .live { onPickedLive?(before) } } else { looks = s.id }
    }
    private func pick(_ id: String) {
        let before = job == .live ? app.talkerRoute().map { ($0.server.id, $0.model.id) } : nil
        app.choose(job, id, on: place)
        if job == .live { onPickedLive?(before) }
        dismiss()
    }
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
                Button(busy ? "Checking" : "Check this model") {
                    guard !busy else { return }
                    busy = true
                    Task {
                        _ = await ToolCheck.checkAndStore(app, server: sv, model: model)
                        busy = false
                    }
                }
                .buttonStyle(OutlineButton()).disabled(busy).accessibilityAddTraits(.isButton)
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
