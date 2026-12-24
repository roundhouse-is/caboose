import SwiftUI

/// What Caboose says about a program on one's own computer.
nonisolated enum HomeWords {
    struct Card: Equatable { var lamp: Tone, title: String, line = "" }
    enum Tone { case good, unsure, bad }

    /// What was found on the typed computer, or what to do about it. Nil for what is said about any server.
    static func card(_ c: Checked, _ typed: String, _ program: HomeProgram? = nil, phoneSpeaks: Bool = false, ear: EarCan = .no, system: Bool = false) -> Card? {
        let name = program?.label ?? "The server"
        switch c {
        case .listed(let l):
            if program != nil, l.models(for: .chat).isEmpty { return Card(lamp: .unsure, title: "Found \(name), but no model to chat with", line: "Get a chat model in \(name) on the computer, then connect again.") }
            return Card(lamp: .good, title: "Found \(program?.label ?? "it") at \(Address.bare(typed))", line: l.kinds ? CheckWords.offers(l, phoneSpeaks: phoneSpeaks, ear: ear, system: system) : "It gives names but not what each model does. Only chat is offered.")
        case .empty: return Card(lamp: .unsure, title: "\(name) has no models yet", line: program == .lmStudio ? "Load a chat model in LM Studio on the computer, then connect again." : "Get a chat model on the computer, then connect again.")
        case .noAnswer, .notAServer, .shut:
            if HomeServer.isPhone(typed) { return Card(lamp: .bad, title: "That address means this iPhone", line: "localhost and 127.0.0.1 only work on the computer itself. Use its address on your Wi-Fi.") }
            if c == .shut { return Card(lamp: .bad, title: "The computer is there, but keeps the iPhone out", line: "The program is not running, or it only answers its own computer. Do step 1 there, then connect again.") }
            if c == .noAnswer { return Card(lamp: .bad, title: "The computer does not answer", line: "Is it switched on, and is the iPhone on the same Wi-Fi? Is the address right? The computer's firewall can also block the iPhone. If you did not let Caboose use your local network, turn it on in the iPhone's Settings, under Privacy & Security, Local Network.") }
            return Card(lamp: .bad, title: "Another program answered", line: HomeServer.hasPort(typed) ? "It does not run models. Check the port in the program you want to use." : "It does not run models. Check the address, and that step 1 is done.")
        case .needsKey: return Card(lamp: .unsure, title: "Found it, and it needs a key", line: "Type the key that was set on the computer, then connect again.")
        default: return nil
        }
    }

    /// A model whose window on that computer is so small that Caboose has to leave things out.
    struct Tight: Equatable { var program: HomeProgram, model: String, window: Int }
    /// Only what is loaded says which window it has, so an idle model is no reason to worry.
    static func tight(_ list: ModelList?, _ model: String) -> Tight? {
        guard let p = list?.program, let m = list?.models.first(where: { $0.id == model }), m.loaded == true, m.window > 0, Budget.of(window: m.window).tier == .minimal else { return nil }
        return Tight(program: p, model: m.id, window: m.window)
    }
    static let away = "Your computer is not answering."
    static let tight = "Your computer gives this model little room for long chats."
    /// The whole of it, for Settings. A word takes about one and a half tokens.
    static func room(_ t: Tight) -> String {
        let words = (t.window * 2 / 3 / 100 * 100).formatted(.number.locale(Locale(identifier: "en_US")))
        return "This model got room for about \(words) words on your computer. Caboose offers it fewer tools, and a long chat ends sooner. " + {
            switch t.program {
            case .lemonade: "For more, run there:\nlemonade load \(t.model) --ctx-size 32768 --save-options"
            case .ollama: "For more, open Settings in the Ollama app and set the context length to 32k or higher. Without the app, start it with OLLAMA_CONTEXT_LENGTH=32768."
            case .lmStudio: "For more, unload the model there, then load it with a context length of 32768 or higher."
            }
        }()
    }
    static let starting = "Your computer is starting the model. This can take a minute."
    static let localNetwork = "iPhone will ask to let Caboose find devices on your Wi-Fi. Allow it."
}

/// How a program on a computer is opened to the phone, in the words of that program.
private enum HomeGuide: String, CaseIterable {
    case lemonade = "Lemonade", ollama = "Ollama", lmStudio = "LM Studio", other = "Another"
    var how: String {
        switch self {
        case .lemonade: "On that computer, run:"
        case .ollama: "In the Ollama app, open Settings and turn on \"Expose Ollama to the network\"."
        case .lmStudio: "Open Developer, then Server Settings, and turn on \"Serve on Local Network\"."
        case .other: "Start its server so that other devices can reach it. Many programs call this host 0.0.0.0."
        }
    }
    var command: String? { self == .lemonade ? "lemonade config set host=0.0.0.0" : nil }
    var also: String {
        switch self {
        case .lemonade: "It counts at once and stays."
        case .ollama: "Without the app, start it with OLLAMA_HOST=0.0.0.0:11434."
        case .lmStudio: "The server there must be running. Without the app, run lms server start --bind 0.0.0.0."
        case .other: "If Caboose does not find it, add its port to the address, such as 192.168.1.20:9000."
        }
    }
}

/// A computer at home: let the iPhone in, its address, connect.
struct HomeView: View {
    let goal: PowerGoal
    let take: (Reached) throws -> Void
    @Environment(AppModel.self) private var app
    @State private var guide = HomeGuide.lemonade
    @State private var address = ""
    @State private var key = ""
    @State private var chatModel = ""
    @State private var result: HomeServer.Found?
    @State private var busy = false
    @State private var probing = false
    @State private var probeLine = ""
    @State private var probeCard: ModelProbe.Card?
    @State private var probeFailed = false
    @State private var problem: String?
    @FocusState private var typing: Bool
    @Environment(\.scenePhase) private var phase

    private var list: ModelList? { if case .listed(let l) = result?.found, !l.models(for: .chat).isEmpty { l } else { nil } }
    private var asks: Bool { !goal.adds && list != nil && app.asksChat(at: result?.url ?? "", result?.found) }
    private var twin: ModelServer? { result.flatMap { goal.twin(app, $0.url) } }
    private var wantsKey: Bool { result?.found == .needsKey || result?.found.keyRefused == true || !key.isEmpty }

    var body: some View {
        SetupPage(title: "My own computer") {
            NumberedStep(number: 1, title: "Let the iPhone in") {
                Wrap { ForEach(HomeGuide.allCases, id: \.self) { g in Chip(text: g.rawValue, on: g == guide) { guide = g } } }
                Text(guide.how).voice(.body)
                if let c = guide.command { Text(c).voice(.mono).textSelection(.enabled).padding(12).frame(maxWidth: .infinity, alignment: .leading).background(Ink.raised, in: .rect(cornerRadius: 8)) }
                Text(guide.also).voice(.small, Ink.soft)
                Text("Anyone on your Wi-Fi can then use it.").voice(.small)
            }
            NumberedStep(number: 2, title: "Type its address") {
                TextField("", text: $address, prompt: Text("192.168.1.20").foregroundStyle(Ink.faint)).keyboardType(.URL).submitLabel(.go).onSubmit(find).focused($typing).entry(typing).accessibilityLabel("Address of the computer")
                Text("It is in the network settings of that computer. The iPhone must be on the same Wi-Fi. Caboose tries the usual ports.").voice(.small, Ink.soft)
                Text(HomeWords.localNetwork).voice(.small, Ink.soft)
                GoesToServer()
                if wantsKey { KeyField(text: $key, hint: "Key", label: "Key", short: "Key", go: find) }
            }
            if let r = result {
                if let twin { KnownServer(server: twin) } else if list?.kinds == false { EmptyView() }
                else if let c = HomeWords.card(r.found, address, r.program, phoneSpeaks: app.phone.ready, ear: app.ear.can, system: app.ear.attached && SystemEar.available) { NoteCard(color: c.lamp == .good ? Ink.green : c.lamp == .unsure ? Ink.amber : Ink.red, title: c.title, line: c.line) }
                else { CheckCard(found: r.found, guessed: false) }
                ForEach(r.others, id: \.self) { o in Button("Use \(Address.bare(o)) instead") { address = o; find() }.buttonStyle(WordButton(color: Ink.text)) }
            }
            if probing { let c = ModelProbe.runningCard(probeLine); NoteCard(color: Ink.amber, title: c.title, line: c.line) }
            else if let probeCard { NoteCard(color: probeCard.tone == "green" ? Ink.green : Ink.red, title: probeCard.title, line: probeCard.line) }
            else if probeFailed { NoteCard(color: Ink.red, title: "No model answered", line: (list?.models.count ?? 0) == 1 ? "The model \(list?.models.first?.id ?? "") did not answer. Check that the server runs it, then try again." : "None of the \(list?.models.count ?? 0) models answered. Check that the server runs a chat model, then try again.") }
            if probeFailed && !probing { Button("Try again") { find() }.buttonStyle(OutlineButton()) }
            if asks, let list, list.kinds, !probing, chatModel.isEmpty { ModelMenu(list: list, picked: $chatModel) }
            if let problem { Text(problem).voice(.small, Ink.redText) }
        } foot: {
            Group {
                if list != nil { Button("Continue", action: keep).disabled(twin != nil || asks && chatModel.isEmpty) }
                else { Button(busy ? "Looking" : "Connect", action: find).disabled(busy || address.trimmingCharacters(in: .whitespaces).isEmpty) }
            }
            .buttonStyle(MainButton())
        }
        // At the first try iOS asks about the local network, and may refuse the connection before anybody has answered. So it is tried again
        // when that question, or a visit to Settings, is over.
        .onChange(of: phase) { if phase == .active, result?.found == .noAnswer { find() } }
        .onChange(of: address) { if address != settled { result = nil; problem = nil } }
    }
    /// The address that the result belongs to. It is put into the field with its port.
    @State private var settled = ""

    private func find() {
        guard !busy, !address.trimmingCharacters(in: .whitespaces).isEmpty else { return }
        typing = false; busy = true; problem = nil; result = nil
        let typedKey = ServerKey.clean(key)
        // A server that asks for no key would take the bad one in silence.
        if let why = ServerKey.problem("", typedKey) { busy = false; problem = why; return }
        Task {
            guard let r = await HomeServer.find(address, key: typedKey) else { busy = false; problem = "This is not a valid address."; return }
            var known = false
            switch r.found { case .listed, .needsKey: known = true; default: known = r.found.keyRefused }
            if known { settled = r.url; address = r.url }
            result = r
            // The one that is loaded answers at once.
            if let all = list?.models(for: .chat) { let up = all.filter { $0.loaded == true }; chatModel = up.count == 1 ? up[0].id : "" }
            if case .listed(let l) = r.found, ModelProbe.needed(list: l, asksChat: app.asksChat(at: r.url, r.found)) {
                probing = true; probeLine = ""; probeCard = nil; probeFailed = false
                let run = await ModelProbe.first(server: Server(url: r.url, key: typedKey, roundhouse: false, list: l), models: ModelProbe.candidates(l)) { m, n, c in probeLine = ModelProbe.progress(m, n, c) }
                probing = false; busy = false
                if let m = run.kept { chatModel = m; probeCard = ModelProbe.rule(models: l.models.map { ModelProbe.Model(id: $0.id, text: $0.kind == Job.chat.kind) }, chat: m, outcomes: [:]).card }
                else { probeFailed = true }
                return
            }
            busy = false
            if !goal.adds, twin == nil, !asks { keep() }
        }
    }
    private func keep() {
        guard let r = result, let list else { return }
        do { try take(Reached(url: r.url, key: ServerKey.clean(key), list: list, chat: asks ? chatModel : nil)) } catch { problem = error.told("Something went wrong. Try again.") }
    }
}
