import SwiftUI

extension AppModel.Link {
    var color: Color { switch self { case .ok: Ink.green; case .checking: Ink.amber; case .down, .refused: Ink.red; case .unknown: Ink.faint } }
}

/// One of several servers: its lamp, its name and how it stands.
struct ServerLine: View {
    let server: ModelServer
    @Environment(AppModel.self) private var app
    var body: some View {
        let s = app.status(server)
        HStack(spacing: 12) {
            Lamp(color: s.light.color, pulse: s.light == .checking, size: 10)
            VStack(alignment: .leading, spacing: 2) { Text(server.name).voice(.body); Text(s.words).voice(.small, Ink.faint) }
        }
        .accessibilityElement(children: .combine)
    }
}

/// One of several servers: its name, address and key, what it does, and the way to remove it.
struct ServerView: View {
    let id: String
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @State private var power: PowerSheet?
    @State private var removes = false
    var body: some View {
        if let s = app.settings.server(id) {
            // It has no address and no key to type, and its other pages stand under its own row in Settings.
            if let desk = s.computer.flatMap(ComputerAsServer.desks) { ComputerFrame(title: s.name) { ServerLine(server: s); ComputerChatsPanel(desk: desk, name: s.name) }.task { await app.refresh(s) } } else { page(s) }
        } else { Color.clear.grounded() }
    }
    private func page(_ s: ModelServer) -> some View {
        let jobs = app.jobs(of: s), keyed = !app.states[s.url].key.isEmpty, stays = app.moves(from: s).contains { $0.job == .chat && $0.to == nil }
        return Form {
            Group {
                Section { ServerLine(server: s) }
                Section {
                    TextField("Name", text: $name, prompt: Text("Name").foregroundStyle(Ink.faint)).voice(.body).submitLabel(.done).accessibilityLabel("Name")
                        .onChange(of: name) { if name != s.name { app.rename(s, name) } }
                } header: { head("Name") } footer: { if let p = app.settings.nameProblem(name, id) { Text(p).voice(.small, Ink.redText) } }
                if ChatGpt.owns(s.url) { Section { ChatGptLogin(server: s) } header: { head("Sign-in") } } else {
                    Section {
                        Text(s.url).voice(.mono).textSelection(.enabled)
                        Button(PowerSheet.renews(s)) { power = .again(s) }.voice(.body)
                    } header: { head("Address and key") } footer: { foot(app.states[s.url].shut ? KeyShut.words("key") : s.needsKey ? "Its key is not on this iPhone." : keyed ? "Key saved. Paste a new one to replace it." : "It is used without a key.") }
                }
                Section {
                    if jobs.isEmpty { Text("Nothing. It is not contacted.").voice(.body, Ink.soft) }
                    ForEach(jobs) { job in NavigationLink { ModelPicker(job: job) } label: { valueRow(job.label, app.model(job).isEmpty ? "Not chosen" : app.title(app.model(job), on: s)) } }
                    NavigationLink { FormTranslationSettingsPage(server: s) } label: {
                        let configured = app.settings.formConcurrency[s.id] ?? 0
                        let autoCount = app.states[s.url].list?.program != nil ? FormTranslate.localDefaultConcurrency : FormTranslate.gatewayDefaultConcurrency
                        valueRow(FormWords.formTranslationTitle, (1...5).contains(configured) ? "\(configured)" : "Auto (\(autoCount))")
                    }
                } header: { head("Used for") }
                Section {
                    if stays { Text(ServerWords.last).voice(.small, Ink.soft) } else { Button("Remove this server") { removes = true }.voice(.body, Ink.redText) }
                }
            }
            .listRowBackground(Ink.surface)
        }
        .settingsPage(s.name)
        .onAppear { name = s.name }
        .sheet(item: $power) { $0 }
        .sheet(isPresented: $removes) { RemoveServer(server: s) { dismiss() } }
        // One without a job is looked at only when somebody opens it.
        .task { await app.refresh(s) }
    }
}

/// What happens to the jobs of a server before it goes.
private struct RemoveServer: View {
    let server: ModelServer, gone: () -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var moves: [Job: JobPick] = [:]
    @State private var changing: Job?
    var body: some View {
        // Read once, because the server is gone while the sheet closes.
        let all = app.moves(from: server)
        SetupPage(title: "Remove \(server.name)?") {
            Text(ChatGpt.owns(server.url) ? ChatGptLogin.signOut : ServerWords.lost).voice(.body, Ink.soft)
            if !all.isEmpty {
                VStack(spacing: 0) {
                    ForEach(all, id: \.job) { m in if m.job != all[0].job { Rule() }; row(m.job, moves[m.job] ?? m.to) }
                }
                .card()
            }
        } foot: {
            VStack(spacing: 2) {
                Button("Remove \(server.name)") {
                    let to = all.reduce(into: [Job: JobPick]()) { $0[$1.job] = moves[$1.job] ?? $1.to }
                    dismiss(); gone(); app.remove(server, to)
                }
                .buttonStyle(MainButton())
                Button("Cancel") { dismiss() }.buttonStyle(WordButton(color: Ink.soft))
            }
        }
        .padding(.top, 20).background(Ink.ground).presentationDragIndicator(.visible)
    }
    private func row(_ job: Job, _ to: JobPick?) -> some View {
        let others = others(job)
        return Pair {
            VStack(alignment: .leading, spacing: 2) { Text(job.title).voice(.strong); Text(line(job, to)).voice(.small, Ink.soft) }
                .frame(maxWidth: .infinity, alignment: .leading).accessibilityElement(children: .combine)
            if others.count > 1 || to == nil && !others.isEmpty {
                Button("Change") { changing = job }.buttonStyle(WordButton()).accessibilityLabel("Change \(job.title)")
                    .choices(Binding { changing == job } set: { if !$0 { changing = nil } }, job.label) { others }
            }
        }
        .padding(.horizontal, 14).padding(.vertical, 10)
    }
    private func line(_ job: Job, _ to: JobPick?) -> String {
        guard let to, let s = app.settings.server(to.server) else { return job.nobody }
        if ComputerAsServer.row(to.model) { return "Moves to \(ChatModel.named(to.model, s))" }
        return to.model.isEmpty ? "Moves to \(s.name). You pick the model there." : "Moves to \(to.model) on \(s.name)"
    }
    private func others(_ job: Job) -> [Choice] {
        app.settings.servers.filter { $0.id != server.id && !$0.needsKey }.flatMap { s in
            app.options(job, s).map { m in Choice(label: ComputerAsServer.row(m.id) ? ChatModel.named(m.id, s) : "\(m.id) on \(s.name)", on: moves[job] == JobPick(server: s.id, model: m.id)) { moves[job] = JobPick(server: s.id, model: m.id) } }
        }
    }
}

/// What a server that was just found is called and what it does from now on.
struct GiveView: View {
    let found: Reached, only: Job?, done: () -> Void
    @Environment(AppModel.self) private var app
    @State private var name = ""
    @State private var picks: [Job: String] = [:]
    @State private var picking: Job?
    @State private var busy = false
    @State private var problem: String?
    /// The list once live voice was found on a server, which no list states for one at home.
    @State private var heard: ModelList?
    private var list: ModelList? { heard ?? found.list }

    private var server: ModelServer { ModelServer(id: "", url: found.url, name: name) }
    /// Nobody but a person knows what its models do, or their names.
    private var names: Bool { list.map { !$0.kinds || $0.models.isEmpty } ?? false }
    private var jobs: [Job] { (only.map { [$0] } ?? Job.kinds + [.live]).filter { app.can($0, server, list) } }

    var body: some View {
        let wrong = app.settings.nameProblem(name)
        SetupPage(title: "Add a server") {
            if let l = list {
                if l.models.isEmpty { NoteCard(color: Ink.amber, title: "It answers, but has no model list", line: "Type the model names yourself.") }
                else { NoteCard(color: l.kinds ? Ink.green : Ink.amber, title: "Connected, \(ServerWords.count(l))", line: l.kinds ? "" : "This server gives names but not what each model does. Pick a model for each job you want it to do.") }
            }
            VStack(alignment: .leading, spacing: 6) {
                Stencil("Name", Ink.soft)
                NameField(text: $name)
                if let wrong { Text(wrong).voice(.small, Ink.redText) }
            }
            if jobs.isEmpty { Text("This server lists no model for \(only?.noun ?? "any job"). You can still add it and use it for another job.").voice(.small) } else {
                VStack(alignment: .leading, spacing: 6) {
                    Stencil("Use it for", Ink.soft)
                    VStack(spacing: 0) { ForEach(jobs) { job in if job != jobs[0] { Rule() }; row(job) } }.card()
                    Text("It gets only what these need.").voice(.small, Ink.soft)
                }
            }
            if let problem { NoteCard(color: Ink.red, title: "The model did not answer", line: problem) }
        } foot: {
            Button(busy ? "Testing" : "Add \(name.isBlank ? "server" : name.trimmingCharacters(in: .whitespaces))", action: add).buttonStyle(MainButton()).disabled(busy || wrong != nil)
        }
        .onAppear(perform: begin)
    }
    /// What nobody does yet is ticked, or the job that the server was looked for.
    private func begin() {
        guard name.isEmpty else { return }
        name = app.settings.freeName(found.url, list?.program)
        if only == nil || only == .live { app.probeRealtime(server, found.list, key: found.key) { l in
            heard = l
            if only == .live || app.talker() == nil { picks[.live] = usual(.live) }
        } }
        if names { return }
        for job in jobs where only != nil || app.model(job).isEmpty || job != .chat && !app.does(job) { if let m = usual(job) { picks[job] = m } }
    }
    private func usual(_ job: Job) -> String? { job == .live ? list?.models(for: .live).first?.id : app.usual(job, found.url, list) }

    @ViewBuilder private func row(_ job: Job) -> some View {
        let m = picks[job], all = app.options(job, server, list)
        if list?.models.isEmpty == true {
            VStack(alignment: .leading, spacing: 6) {
                Text(job.title).voice(.strong)
                TextField("", text: Binding { picks[job] ?? "" } set: { picks[job] = $0.isEmpty ? nil : $0; problem = nil }, prompt: Text("Model name").foregroundStyle(Ink.faint)).entry(false).accessibilityLabel("Model for \(job.noun)")
                Text(app.now(job)).voice(.small, Ink.soft)
            }
            .padding(14).frame(maxWidth: .infinity, alignment: .leading)
        } else {
            // One tap gives the job. Only where nothing says which model it would be a person picks one.
            let open = usual(job) == nil
            Button { if m != nil { picks[job] = nil } else if let u = usual(job) { picks[job] = u } else { picking = job } } label: {
                HStack(alignment: .top, spacing: 12) {
                    Image(systemName: m != nil ? "checkmark.square.fill" : "square").font(.title3).foregroundStyle(m != nil ? Ink.redText : Ink.soft).accessibilityHidden(true)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(job.title).voice(.strong)
                        Text(m ?? usual(job) ?? "Pick a model").voice(m == nil && open ? .small : .mono, Ink.soft)
                        Text(app.now(job)).voice(.small, Ink.soft)
                    }
                    .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(.horizontal, 14).padding(.vertical, 10).frame(minHeight: 56).contentShape(.rect)
            }
            .buttonStyle(.plain).accessibilityAddTraits(m != nil ? .isSelected : [])
            .sheet(isPresented: Binding { picking == job } set: { if !$0 { picking = nil } }) { PickModel(title: job.label, all: all) { picks[job] = $0 } }
        }
    }
    private func add() {
        busy = true; problem = nil
        Task {
            defer { busy = false }
            let jobs = picks.mapValues { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.value.isEmpty }
            // A name that no list vouches for is tried first, where one short message can tell.
            if names, let m = jobs[.chat] ?? jobs[.second] ?? jobs[.research], let why = await Server(url: found.url, key: found.key, roundhouse: false).test(m) { problem = why; return }
            do { try app.add(Reached(url: found.url, key: found.key, list: list, chat: found.chat), name: name, jobs: jobs); done() } catch { problem = error.told("Something went wrong. Try again.") }
        }
    }
}

/// A name in the look of the other fields of these pages.
private struct NameField: View {
    @Binding var text: String
    @FocusState private var on: Bool
    var body: some View {
        TextField("", text: $text, prompt: Text("Name").foregroundStyle(Ink.faint)).voice(.body).autocorrectionDisabled().submitLabel(.done).focused($on).padding(.horizontal, 16).frame(minHeight: 50).card(on ? Ink.text : Ink.edge).accessibilityLabel("Name")
    }
}

private struct PickModel: View {
    let title: String, all: [ServerModel], pick: (String) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var words = ""
    var body: some View {
        NavigationStack {
            List { ForEach(all.filter { $0.fits(words) }) { m in ModelChoice(name: m.id, detail: m.can) { pick(m.id); dismiss() } } }
                .scrollContentBackground(.hidden).groundedFlush().modifier(Searching(on: all.count > 8, words: $words)).navigationTitle(title).toolbarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) } }
        }
    }
}

/// The address belongs to a server that is there already.
struct KnownServer: View {
    let server: ModelServer
    @Environment(\.openServer) private var open
    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            NoteCard(color: Ink.amber, title: "You already have this server", line: server.name)
            Button("Open") { open(server) }.buttonStyle(WordButton(color: Ink.text))
        }
    }
}
extension EnvironmentValues { @Entry var openServer: (ModelServer) -> Void = { _ in } }
