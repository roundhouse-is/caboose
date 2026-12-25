import SwiftUI

struct SetupView: View {
    @Environment(AppModel.self) private var app
    @State private var path: [PowerPage] = []
    @State private var found: Reached?
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        NavigationStack(path: $path) {
            GeometryReader { g in ScrollView { VStack(alignment: .leading, spacing: 18) {
                Spacer(minLength: 0)
                ArchMark(width: type.isAccessibilitySize ? 60 : 110)
                Text("CABOOSE").voice(.display(112)).lineLimit(1).minimumScaleFactor(0.3).accessibilityLabel("Caboose").accessibilityAddTraits(.isHeader)
                Text("Your assistant on your iPhone. It gets things done.").voice(.lead, Ink.soft)
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 24).padding(.vertical, 16).frame(maxWidth: .infinity, minHeight: g.size.height, alignment: .leading) }.scrollBounceBehavior(.basedOnSize) }
            .safeAreaInset(edge: .bottom) { VStack(spacing: 4) { Button("Get started") { path = [.choose] }.buttonStyle(MainButton()); RestoreRow(quiet: true) }.padding(.horizontal, 24).padding(.vertical, 16).background(Ink.ground) }
            .background(Ink.ground)
            .navigationDestination(for: PowerPage.self) { PowerPages(page: $0, path: $path, found: $found) { app.greeting = false } }
        }
        // The server that is found here would otherwise open the chats at once, over the page that says what works.
        .onAppear { app.greeting = true }
    }
}

/// Said where an address is typed. There is no page of a company that says it.
struct GoesToServer: View {
    var body: some View { Text("What you ask goes to this server, with your photos and what Caboose looks up for you.").voice(.small, Ink.soft) }
}

/// Address and key, checked before anything is kept.
struct ConnectView: View {
    let kind: PowerPage
    let goal: PowerGoal
    let take: (Reached) throws -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.dynamicTypeSize) private var type
    @State private var address = ""
    @State private var key = ""
    @State private var chatModel = ""
    @State private var found: Checked?
    /// The address that was checked, without what the user typed around it.
    @State private var at = ""
    @State private var guessed = false
    @State private var busy = false
    @State private var probing = false
    @State private var probeLine = ""
    @State private var probeCard: ModelProbe.Card?
    @State private var probeFailed = false
    @State private var problem: String?
    @State private var nothing = false
    @State private var help = false
    @FocusState private var field: Int?
    @Environment(\.scenePhase) private var phase
    private var roundhouse: Bool { kind == .roundhouse }

    private var list: ModelList? { if case .listed(let l) = found { l } else { nil } }
    private var answers: Bool { list != nil || found == .noList }
    /// A server that is added gets its models on the page that follows. One that does no chats is not asked for a chat model.
    private var asksModel: Bool { !goal.adds && (goal == .setup || goal.server(app)?.id == app.settings.of(.chat).id) && app.asksChat(at: at, found) }
    private var twin: ModelServer? { answers || found != nil ? goal.twin(app, at) : nil }

    var body: some View {
        SetupPage(title: roundhouse ? "Connect Roundhouse" : "Type an address") {
            Text(roundhouse ? "Roundhouse runs on your own computers. Caboose needs its address and your key." : FirstRunChoices.addressIntro).voice(.body, Ink.soft)
            if roundhouse { paste }
            VStack(alignment: .leading, spacing: 6) {
                Stencil("Address", Ink.soft)
                TextField("", text: $address, prompt: prompt(roundhouse ? "https://roundhouse.example.net" : "https://server.example.net", "https://", type)).keyboardType(.URL).textContentType(.URL).submitLabel(.next).onSubmit { field = 1 }.focused($field, equals: 0).entry(field == 0).accessibilityLabel("Server address")
                GoesToServer()
            }
            VStack(alignment: .leading, spacing: 6) {
                Stencil(roundhouse ? "Your key" : "Key", Ink.soft)
                SecureField("", text: $key, prompt: Text(roundhouse ? "rh_…" : "No key").foregroundStyle(Ink.faint)).submitLabel(.go).onSubmit(check).focused($field, equals: 1).entry(field == 1).accessibilityLabel("Key")
                if !roundhouse { Text("Only if the server asks for one").voice(.small, Ink.soft) }
            }
            if let twin { KnownServer(server: twin) } else if let found, list?.kinds != false { CheckCard(found: found, guessed: guessed, adds: goal.adds) }
            if probing { let c = ModelProbe.runningCard(probeLine); NoteCard(color: Ink.amber, title: c.title, line: c.line) }
            else if let probeCard { NoteCard(color: probeCard.tone == "green" ? Ink.green : Ink.red, title: probeCard.title, line: probeCard.line) }
            else if probeFailed { NoteCard(color: Ink.red, title: "No model answered", line: (list?.models.count ?? 0) == 1 ? "The model \(list?.models.first?.id ?? "") did not answer. Check that the server runs it, then try again." : "None of the \(list?.models.count ?? 0) models answered. Check that the server runs a chat model, then try again.") }
            if probeFailed && !probing { Button("Try again") { check() }.buttonStyle(OutlineButton()) }
            if let found, [.noAnswer, .shut].contains(found), guessed { Button("Use http instead") { address = at.replacingOccurrences(of: "https://", with: "http://"); check() }.buttonStyle(OutlineButton()) }
            if asksModel, !probing, probeCard == nil, !probeFailed, (list == nil || (list?.kinds == true && chatModel.isEmpty)) { model }
            if let problem { Text(problem).voice(.small, Ink.redText) }
            Button(help ? "Fewer details" : FirstRunChoices.connectHelp) { help.toggle() }
                .buttonStyle(WordButton(color: Ink.text))
                .multilineTextAlignment(.leading)
            if help {
                Text(roundhouse ? FirstRunChoices.roundhouseHelp : FirstRunChoices.addressHelp).voice(.small, Ink.soft)
            }
            if found == nil {
                Text("The key stays in the Keychain of this iPhone. It is in no backup and goes only to your server.").voice(.small, Ink.soft)
            }
        } foot: {
            Group {
                if probeFailed && !busy { EmptyView() }
                else if answers { Button(busy ? "Testing" : "Continue", action: keep).disabled(busy || twin != nil || (asksModel && chatModel.trimmingCharacters(in: .whitespaces).isEmpty)) }
                else { Button(busy ? "Checking" : "Connect", action: check).disabled(busy || address.trimmingCharacters(in: .whitespaces).isEmpty) }
            }
            .buttonStyle(MainButton())
        }
        .onChange(of: address) { found = nil; problem = nil; nothing = false }
        .onChange(of: key) { found = nil; problem = nil }
        // See HomeView: the question of iOS about the local network may come too late for the first try.
        .onChange(of: phase) { if phase == .active, found == .noAnswer { check() } }
        .onAppear {
            let was = goal.server(app)?.url ?? ""
            if !roundhouse, address.isEmpty, Service.at(was) == nil { address = was }
        }
    }

    @ViewBuilder private var paste: some View {
        PasteWords { t in
            let p = Pasted.of(t)
            nothing = p == Pasted()
            if !p.url.isEmpty { address = p.url }
            if !p.key.isEmpty { key = p.key }
            if !nothing, !address.isEmpty, !key.isEmpty { check() }
        }
        .accessibilityHint("Pastes an address, a key or both")
        if nothing { NoteCard(color: Ink.amber, title: "Nothing to paste", line: "Copy the address of your Roundhouse, or a key that starts with rh_. Both at once work too.") }
    }

    @ViewBuilder private var model: some View {
        if let list { ModelMenu(list: list, picked: $chatModel) } else {
            VStack(alignment: .leading, spacing: 6) {
                Stencil("Chat model", Ink.soft)
                TextField("", text: $chatModel, prompt: Text("Model name").foregroundStyle(Ink.faint)).focused($field, equals: 2).entry(field == 2).accessibilityLabel("Model name")
                Text("Continue sends it one short message to see if it answers.").voice(.small, Ink.soft)
            }
        }
    }

    private func check() {
        guard !busy else { return }
        field = nil; problem = nil
        guard let a = Address.clean(address) else { problem = "This is not a valid address."; return }
        at = a.url; guessed = a.guessed; busy = true
        Task {
            // The saved key is never shown, so an empty field means the key stays.
            let was = goal.server(app), k: String
            do { k = key.isEmpty && a.url == was?.url ? try app.savedKey(a.url) : ServerKey.clean(key) } catch { busy = false; problem = error.told("Something went wrong. Try again."); return }
            let r = await Server(url: a.url, key: k).look()
            found = r; checkedKey = k
            if case .listed(let l) = r, ModelProbe.needed(list: l, asksChat: app.asksChat(at: a.url, r)) {
                probing = true; probeLine = ""; probeCard = nil; probeFailed = false
                let run = await ModelProbe.first(server: Server(url: a.url, key: k, roundhouse: false, list: l), models: ModelProbe.candidates(l)) { m, n, c in probeLine = ModelProbe.progress(m, n, c) }
                probing = false; busy = false
                if let m = run.kept { chatModel = m; probeCard = ModelProbe.rule(models: l.models.map { ModelProbe.Model(id: $0.id, text: $0.kind == Job.chat.kind) }, chat: m, outcomes: [:]).card }
                else { probeFailed = true }
                return
            }
            busy = false
            if autoConnect, twin == nil, !asksModel { keep() }
        }
    }
    private var autoConnect: Bool { if case .add = goal { return false }; return true }
    @State private var checkedKey = ""

    private func keep() {
        let name = asksModel ? chatModel.trimmingCharacters(in: .whitespaces) : nil
        busy = true
        Task {
            defer { busy = false }
            if list == nil, let name, let why = await Server(url: at, key: checkedKey, roundhouse: false).test(name) { problem = why; return }
            do { try take(Reached(url: at, key: checkedKey, list: list ?? ModelList(models: [], kinds: false, roundhouse: false, url: at), chat: name)) } catch { problem = error.told("Something went wrong. Try again.") }
        }
    }
}

extension View {
    func entry(_ focused: Bool) -> some View {
        voice(.mono).textInputAutocapitalization(.never).autocorrectionDisabled().padding(.horizontal, 16).frame(minHeight: 50).card(focused ? Ink.text : Ink.edge)
    }
}

nonisolated enum CheckWords {
    /// What the server says it has, and whether this phone covers missing speech jobs. It is not proof that a model works, so the word is "lists".
    static func offers(_ l: ModelList, phoneSpeaks: Bool = false, ear: EarCan = .no, system: Bool = false) -> String {
        let yes = Job.kinds.filter { !l.models(for: $0).isEmpty }, missing = Job.kinds.filter { l.models(for: $0).isEmpty }
        let phoneListens = ear == .hear || (ear == .no && system)
        let loadListens = ear == .load
        let coversStt = missing.contains(.hear) && (phoneListens || loadListens)
        let coversTts = missing.contains(.speak) && phoneSpeaks
        let speech: String? = switch (coversStt, coversTts, loadListens) {
        case (true, true, true): "Speech: this phone speaks, and listens after a download."
        case (true, true, false): "Speech: this phone listens and speaks."
        case (true, false, true): "Speech: this phone listens after a download."
        case (true, false, false): "Speech: this phone listens."
        case (false, true, _): "Speech: this phone speaks."
        case (false, false, _): nil
        }
        let no = missing.filter { !($0 == .hear && coversStt) && !($0 == .speak && coversTts) }
        return [
            yes.isEmpty ? nil : "Lists: \(yes.map(\.noun).joined(separator: ", ")).",
            speech,
            no.isEmpty ? nil : "Does not list: \(no.map(\.noun).joined(separator: ", ")).",
        ].compactMap { $0 }.joined(separator: "\n")
    }
}

/// What one look at the server found, in words.
struct CheckCard: View {
    let found: Checked, guessed: Bool
    /// What its models do is asked on the next page.
    var adds = false
    @Environment(AppModel.self) private var app
    var body: some View { let (lamp, title, detail) = words; NoteCard(color: lamp, title: title, line: detail) }
    private var words: (Color, String, String) {
        switch found {
        case .listed(let l):
            let n = "Connected, \(l.models.count == 1 ? "1 model" : "\(l.models.count) models")"
            guard l.kinds else { return (Ink.amber, n, "This server gives names but not what each model does." + (adds ? "" : " Only chat is offered.")) }
            return (Ink.green, n, CheckWords.offers(l, phoneSpeaks: app.phone.ready, ear: app.ear.can, system: app.ear.attached && SystemEar.available))
        case .noList: return (Ink.amber, "It answers, but has no model list", adds ? "You type the model names on the next page." : "Type the name of the chat model yourself.")
        case .empty: return (Ink.amber, "Connected, no models", "Add a model on the server, then check again.")
        case .refused: return (Ink.red, "The server refused this key", "")
        case .needsKey: return (Ink.red, "This server needs a key", "")
        case .notAllowed(let said, let key): return (Ink.red, key ? "The server refused this key" : "The server does not allow this", said.isEmpty ? "It took the call and said no (403). It gave no reason." : said.trimmingCharacters(in: .whitespaces))
        case .badKey: let said = ServerKey.bad.split(separator: ". ", maxSplits: 1); return (Ink.red, String(said[0]), String(said[1]))
        case .noPlan: return (Ink.red, "This key has no plan there", "Make a key in the workspace that has the plan, then paste it.")
        case .notAServer: return (Ink.red, "No model server at this address", "Something answered, but not with a model list.")
        case .trouble(let code): return (Ink.red, "The server has a fault", "It answered with error \(code). Check again in a moment.")
        case .noAnswer: return (Ink.red, "Cannot reach this address", guessed ? "Only https was tried. A server at home often uses http." : "")
        case .shut: return (Ink.red, "The computer is there, but lets nobody in", guessed ? "Only https was tried. A server at home often uses http." : "No model server is open to other devices at this address. The program may only answer its own computer.")
        case .waits(let said): return (Ink.red, said, "")
        case .noName: return (Ink.red, "Cannot reach this address", "No server has this name. Is this phone on the right network?")
        }
    }
}
