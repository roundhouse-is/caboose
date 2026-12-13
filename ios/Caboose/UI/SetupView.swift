import SwiftUI

struct SetupView: View {
    var body: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: 18) {
                Spacer(minLength: 0)
                ArchMark(width: 110)
                Text("CABOOSE").voice(.display(112)).lineLimit(1).minimumScaleFactor(0.3).accessibilityLabel("Caboose").accessibilityAddTraits(.isHeader)
                Text("Your assistant, on your iPhone. Chats and memory stay here. Your own server does the thinking.").voice(.lead, Ink.soft)
                Spacer(minLength: 0)
                NavigationLink("Get started") { ConnectView() }.buttonStyle(MainButton())
            }
            .padding(.horizontal, 24).padding(.vertical, 16).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading).background(Ink.ground)
        }
    }
}

/// Address and key, checked before anything is kept. Setup uses it, and Settings to change the server.
struct ConnectView: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    var change = false
    @State private var address = ""
    @State private var key = ""
    @State private var chatModel = ""
    @State private var found: Checked?
    /// The address that was checked, without what the user typed around it.
    @State private var at = ""
    @State private var guessed = false
    @State private var busy = false
    @State private var problem: String?
    @FocusState private var field: Int?

    private var list: ModelList? { if case .listed(let l) = found { l } else { nil } }
    private var answers: Bool { list != nil || found == .noList }
    /// A server without `auto` would fail the first chat, so the model is asked for.
    private var asksModel: Bool { answers && list?.models(for: .chat).contains { $0.id == Job.chat.usual } != true }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Display(change ? "Change the server" : "Connect your server", 48)
                Text("Caboose works with a Roundhouse or any other server with OpenAI-compatible paths.").voice(.body, Ink.soft)
                VStack(alignment: .leading, spacing: 6) {
                    Stencil("Server", Ink.soft)
                    TextField("", text: $address, prompt: Text("https://roundhouse.example.net").foregroundStyle(Ink.faint)).keyboardType(.URL).textContentType(.URL).submitLabel(.next).onSubmit { field = 1 }.focused($field, equals: 0).entry(field == 0).accessibilityLabel("Server address")
                }
                VStack(alignment: .leading, spacing: 6) {
                    Stencil("Key, if it needs one", Ink.soft)
                    SecureField("", text: $key, prompt: Text("rh_…").foregroundStyle(Ink.faint)).submitLabel(.go).onSubmit(check).focused($field, equals: 1).entry(field == 1).accessibilityLabel("Key")
                }
                if let found { CheckCard(found: found, guessed: guessed) }
                if found == .noAnswer, guessed { Button("Use http instead") { address = at.replacingOccurrences(of: "https://", with: "http://"); check() }.buttonStyle(OutlineButton()) }
                if asksModel { model }
                if let problem { Text(problem).voice(.small, Ink.redText) }
                if found == nil { Text("The key stays in the Keychain of this iPhone. It is in no backup and goes only to your server.").voice(.small, Ink.soft) }
            }
            .padding(.horizontal, 24).padding(.vertical, 8)
        }
        .scrollDismissesKeyboard(.interactively).background(Ink.ground)
        .safeAreaInset(edge: .bottom) {
            Group {
                if answers { Button(busy ? "Testing" : change ? "Save" : "Continue", action: keep).disabled(busy || (asksModel && chatModel.trimmingCharacters(in: .whitespaces).isEmpty)) }
                else { Button(busy ? "Checking" : "Connect", action: check).disabled(busy || address.trimmingCharacters(in: .whitespaces).isEmpty) }
            }
            .buttonStyle(MainButton()).padding(.horizontal, 24).padding(.vertical, 10).background(Ink.ground)
        }
        .toolbarTitleDisplayMode(.inline)
        .onChange(of: address) { found = nil; problem = nil }
        .onChange(of: key) { found = nil; problem = nil }
        .onAppear { if change, address.isEmpty { address = app.settings.url } }
    }

    @ViewBuilder private var model: some View {
        VStack(alignment: .leading, spacing: 6) {
            Stencil("Chat model", Ink.soft)
            if let list {
                Menu {
                    Picker("Chat model", selection: $chatModel) { ForEach(list.models(for: .chat)) { Text($0.id).tag($0.id) } }
                } label: {
                    HStack { Text(chatModel.isEmpty ? "Pick a model" : chatModel).voice(.mono, chatModel.isEmpty ? Ink.faint : Ink.text); Spacer(); Image(systemName: "chevron.up.chevron.down").foregroundStyle(Ink.faint) }
                        .padding(.horizontal, 16).frame(minHeight: 50).card()
                }
            } else {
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
            let k = key.isEmpty && change && a.url == app.settings.url ? app.key : key.trimmingCharacters(in: .whitespacesAndNewlines)
            let r = await Server(url: a.url, key: k).look()
            found = r; busy = false
            checkedKey = k
            if case .listed(let l) = r, let only = l.models(for: .chat).first, l.models(for: .chat).count == 1 { chatModel = only.id }
        }
    }
    @State private var checkedKey = ""

    private func keep() {
        let name = asksModel ? chatModel.trimmingCharacters(in: .whitespaces) : Job.chat.usual
        busy = true
        Task {
            defer { busy = false }
            if list == nil, let why = await Server(url: at, key: checkedKey, roundhouse: false).test(name) { problem = why; return }
            let keep = change && at == app.settings.url && !asksModel ? app.model(.chat) : name
            do { try app.connect(url: at, key: checkedKey, list: list ?? ModelList(models: [], kinds: false, roundhouse: false, url: at), chatModel: keep) } catch { problem = error.localizedDescription; return }
            if change { dismiss() }
        }
    }
}

private extension View {
    func entry(_ focused: Bool) -> some View {
        voice(.mono).textInputAutocapitalization(.never).autocorrectionDisabled().padding(.horizontal, 16).frame(minHeight: 50).card(focused ? Ink.text : Ink.line)
    }
}

/// What one look at the server found, in words.
struct CheckCard: View {
    let found: Checked, guessed: Bool
    var body: some View {
        let (lamp, title, detail) = words
        HStack(alignment: .firstTextBaseline, spacing: 10) {
            Lamp(color: lamp)
            VStack(alignment: .leading, spacing: 4) { Text(title).voice(.strong); if !detail.isEmpty { Text(detail).voice(.small, Ink.soft) } }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(lamp, fill: .clear).accessibilityElement(children: .combine)
        .onAppear { AccessibilityNotification.Announcement("\(title). \(detail)").post() }
    }
    private var words: (Color, String, String) {
        switch found {
        case .listed(let l):
            let n = "Connected, \(l.models.count == 1 ? "1 model" : "\(l.models.count) models")"
            guard l.kinds else { return (Ink.amber, n, "This server gives names but not what each model does. Only chat is offered.") }
            let (yes, no) = (Job.allCases.filter { !l.models(for: $0).isEmpty }, Job.allCases.filter { l.models(for: $0).isEmpty })
            return (Ink.green, n, [yes.isEmpty ? "" : "Lists: \(yes.map(\.noun).joined(separator: ", ")).", no.isEmpty ? "" : "Does not list: \(no.map(\.noun).joined(separator: ", "))."].filter { !$0.isEmpty }.joined(separator: "\n"))
        case .noList: return (Ink.amber, "It answers, but has no model list", "Type the name of the chat model yourself.")
        case .empty: return (Ink.amber, "Connected, no models", "Add a model on the server, then check again.")
        case .refused: return (Ink.red, "The server refused this key", "")
        case .needsKey: return (Ink.red, "This server needs a key", "")
        case .notAServer: return (Ink.red, "No model server at this address", "Something answered, but not with a model list.")
        case .trouble(let code): return (Ink.red, "The server has a fault", "It answered with error \(code). Check again in a moment.")
        case .noAnswer: return (Ink.red, "Cannot reach this address", guessed ? "Only https was tried. A server at home often uses http." : "")
        case .noName: return (Ink.red, "Cannot reach this address", "No server has this name. Is this phone on the right network?")
        }
    }
}
