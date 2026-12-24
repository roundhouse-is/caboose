import AuthenticationServices
import SwiftUI

extension WebAuthenticationSession {
    /// Shows the sign-in page in the system's own browser sheet and gives back the address it ended on.
    @MainActor func signIn(_ page: URL) async throws -> URL { try await authenticate(using: page, callback: .customScheme(OAuth.scheme), additionalHeaderFields: [:]) }
}

/// What one server shows: a lamp and a line that says the same in words.
private struct Shown {
    let color: Color, line: String
    var pulse = false

    init(_ c: Connection, _ app: AppModel) {
        let tools = app.connections.tools, s = app.connections.signIns.status(c.id), count = tools.lists[c.id]?.count
        if !c.on { (color, line) = (Ink.faint, "Off. Caboose does not use it.") }
        else if tools.asking[c.id] != nil || s.state == .checking { (color, line, pulse) = (Ink.amber, "Checking", true) }
        else {
            switch s.state {
            case .signIn: (color, line) = (Ink.amber, s.detail.isEmpty ? app.connections.hasKey(c) ? "The service does not take this key." : "Sign in to use this service." : s.detail)
            case .fault: (color, line) = (Ink.red, "Cannot connect. \(s.detail)")
            case .partial: (color, line) = (Ink.amber, s.detail)
            case .added where count == nil: (color, line) = (Ink.faint, "Not checked")
            case .added, .ready, .checking: (color, line) = (Ink.green, count.map { "Ready, \($0 == 1 ? "1 tool" : "\($0) tools")" } ?? "Ready")
            }
        }
    }
}

struct ConnectionsView: View {
    @Environment(AppModel.self) private var app
    @State private var adding = false
    @State private var open: Connection?
    @State private var added: Connection?

    var body: some View {
        Form {
            Group {
                MailSection()
                MemSection()
                if !app.connections.all.isEmpty {
                    Section {
                        ForEach(app.connections.all) { c in
                            NavigationLink { ConnectionView(connection: c) } label: {
                                let s = Shown(c, app)
                                HStack(spacing: 12) {
                                    Lamp(color: s.color, pulse: s.pulse, size: 10)
                                    VStack(alignment: .leading, spacing: 2) { Text(c.name).voice(.body); Text(s.line).voice(.small, Ink.soft).lineLimit(3) }
                                }
                                .accessibilityElement(children: .combine)
                            }
                        }
                    } header: { head("Other services") }
                }
                Section { Button("Add a service") { adding = true }.buttonStyle(MainButton()).listRowInsets(EdgeInsets(top: 8, leading: 16, bottom: 8, trailing: 16)) } footer: {
                    foot("A service gives Caboose more tools, such as your notes or research papers. Every tool asks first until you decide otherwise.")
                }
            }
            .listRowBackground(Ink.surface)
        }
        .settingsPage("Services")
        .navigationDestination(item: $open) { ConnectionView(connection: $0) }
        // A page that is pushed while the sheet still closes comes without its title.
        .sheet(isPresented: $adding, onDismiss: { open = added; added = nil }) { AddServerView { added = $0 } }
        .task { for c in app.connections.all where c.on && !app.connections.signIns.needsSignIn(c.id) { Task { try? await app.connections.tools.list(c) } } }
    }
}

// MARK: Add

struct AddServerView: View {
    enum Stage: Equatable { case form, working(String), ask(Connection), client(Connection, String), failed(String) }
    /// Called with a server that is ready.
    let ready: (Connection) -> Void
    @Environment(\.dynamicTypeSize) private var type
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.webAuthenticationSession) private var web
    @State private var stage = Stage.form
    @State private var url = ""
    @State private var name = ""
    @State private var key = ""
    @State private var header = ""
    @State private var client = ""
    @State private var secret = ""
    @State private var withKey = false
    @FocusState private var typing: Bool

    var body: some View {
        NavigationStack {
            Group {
                switch stage {
                case .form: form
                case .working(let line): message { HStack(spacing: 10) { Lamp(color: Ink.amber, pulse: true, size: 10); Text(line).voice(.body) } }
                case .ask(let c):
                    message {
                        Display("Sign in to \(c.name)", 30)
                        Text(Address.host(c.url)).voice(.mono, Ink.soft)
                        Text("You sign in on the service's own page. Caboose never sees your password and keeps the sign-in on this iPhone only.").voice(.body, Ink.soft)
                        Button("Continue to sign in") { signIn(c) }.buttonStyle(MainButton())
                        Button("Not now") { dismiss() }.buttonStyle(OutlineButton())
                    }
                case .client(let c, let why):
                    Form {
                        Section {
                            ClientFields(client: $client, secret: $secret)
                            Button("Continue to sign in") { signIn(c) }.voice(.strong, client.isEmpty ? Ink.faint : Ink.redText).disabled(client.isEmpty)
                        } footer: { foot("\(c.name) wants to know each app beforehand. Ask whoever runs it for a client id for Caboose. \(why)") }.listRowBackground(Ink.surface)
                    }
                    .scrollContentBackground(.hidden)
                case .failed(let why):
                    message {
                        HStack(spacing: 10) { Lamp(color: Ink.red, size: 10); Stencil("Not connected", Ink.redText) }
                        Text(why).voice(.body)
                        Text("The service stays in the list, so you can try it again later.").voice(.small, Ink.soft)
                        Button("Close") { dismiss() }.buttonStyle(MainButton())
                    }
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity).grounded()
            .navigationTitle("Add a service").toolbarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel", systemImage: "xmark") { dismiss() }.tint(Ink.text) }
                if stage == .form { ToolbarItem(placement: .confirmationAction) { Button("Add", systemImage: "checkmark", action: add).tint(Ink.button).disabled(!fine) } }
            }
        }
        .interactiveDismissDisabled(busy)
    }
    private var busy: Bool { if case .working = stage { true } else { false } }
    private func message(@ViewBuilder _ content: () -> some View) -> some View {
        ScrollView { VStack(alignment: .leading, spacing: 16, content: content).padding(20).frame(maxWidth: .infinity, alignment: .leading) }.scrollBounceBehavior(.basedOnSize)
    }

    private var form: some View {
        Form {
            Group {
                if !suggested.isEmpty {
                    Section {
                        ForEach(suggested, id: \.name) { s in
                            Button { url = s.url; name = s.name; withKey = false; key = ""; header = ""; add() } label: {
                                ViewThatFits(in: .horizontal) { suggestion(s, beside: true); suggestion(s, beside: false) }.contentShape(.rect)
                            }
                            .buttonStyle(.plain)
                        }
                    } header: { head("Suggested") }
                }
                Section {
                    HStack {
                        TextField("Address", text: $url, prompt: prompt("https://example.org/mcp", "Address", type)).voice(.mono).accessibilityLabel("Address").keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled().focused($typing)
                        if url.isEmpty { PasteButton(payloadType: String.self) { l in if let t = l.first { Task { @MainActor in url = t.trimmingCharacters(in: .whitespacesAndNewlines) } } }.labelStyle(.iconOnly).buttonBorderShape(.capsule).tint(Ink.text) }
                    }
                    TextField("Name", text: $name, prompt: prompt("Name, if you want another", "Name", type)).voice(.body).accessibilityLabel("Name")
                } header: { if !suggested.isEmpty { head("Another one") } } footer: { foot("Its website shows the address. It is called MCP there.") }
                Section {
                    Toggle(isOn: $withKey.animation()) { Text("It needs a key").voice(.body) }.tint(Ink.green)
                    if withKey {
                        SecureField("Key", text: $key, prompt: Text("Key").foregroundStyle(Ink.faint)).voice(.body).accessibilityLabel("Key")
                        TextField("Header", text: $header, prompt: prompt("Header, usually left empty", "Header", type)).voice(.mono).accessibilityLabel("Header").textInputAutocapitalization(.never).autocorrectionDisabled()
                    }
                } footer: {
                    if withKey { if let p = problem { Text(p).voice(.small, Ink.redText) } else { foot("The key stays in the Keychain of this iPhone. Leave the header empty, unless the service names one for the key.") } }
                }
            }
            .listRowBackground(Ink.surface)
        }
        .scrollContentBackground(.hidden)
    }
    /// The tag sits beside the words, or under them when the text is too large to share the line.
    @ViewBuilder private func suggestion(_ s: Connections.Suggestion, beside: Bool) -> some View {
        let words = VStack(alignment: .leading, spacing: 2) { Text(s.name).voice(.body); Text(s.blurb).voice(.small, Ink.faint).fixedSize(horizontal: false, vertical: true) }
        let tag = Text(s.tag).voice(.small, Ink.text).bold()
        if beside { HStack(spacing: 12) { words.frame(maxWidth: .infinity, alignment: .leading); tag } }
        else { VStack(alignment: .leading, spacing: 6) { words; tag }.frame(maxWidth: .infinity, alignment: .leading) }
    }
    private var suggested: [Connections.Suggestion] { Connections.suggested.filter { s in !app.connections.all.contains { $0.url == s.url } } }
    private var problem: String? { withKey ? ServerKey.problem(header, key) : nil }
    private var fine: Bool { Address.whole(url.trimmingCharacters(in: .whitespacesAndNewlines)) && problem == nil }

    private func add() {
        typing = false
        do {
            let c = try app.connections.add(name: name, url: url, key: withKey ? ServerKey.store(header, key) : "")
            stage = .working("Checking the address")
            Task {
                do { try await app.connections.tools.list(c); finish(c) } catch {
                    if (error as? MCPFault)?.code == 401, !app.connections.hasKey(c) { stage = .ask(c) } else { stage = .failed(error.told("It did not answer as expected.")) }
                }
            }
        } catch { stage = .failed(error.told("Something went wrong. Try again.")) }
    }
    private func signIn(_ c: Connection) {
        stage = .working("Signing in")
        Task {
            switch await app.connections.signIn(c, client: client, clientSecret: secret, browser: web.signIn) {
            case .done, .open: finish(c)
            case .needsClient(let why): stage = .client(c, why)
            case .failed(let why): stage = .failed(why)
            }
        }
    }
    private func finish(_ c: Connection) { dismiss(); ready(c) }
}

private struct ClientFields: View {
    @Binding var client: String
    @Binding var secret: String
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        TextField("Client id", text: $client, prompt: Text("Client id").foregroundStyle(Ink.faint)).voice(.mono).accessibilityLabel("Client id").textInputAutocapitalization(.never).autocorrectionDisabled()
        SecureField("Client secret", text: $secret, prompt: prompt("Client secret, if it has one", "Secret", type)).voice(.body).accessibilityLabel("Client secret")
    }
}

// MARK: One server

struct ConnectionView: View {
    let connection: Connection
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.webAuthenticationSession) private var web
    @State private var asked: String?
    @State private var client = ""
    @State private var secret = ""
    @State private var removing = false
    @State private var words = ""

    /// As it is now. The value this page was opened with does not change.
    private var c: Connection { app.connections.all.first { $0.id == connection.id } ?? connection }
    private var tools: [(name: String, tool: MCPTool)]? { app.connections.tools.lists[c.id].map(c.names) }

    var body: some View {
        let s = Shown(c, app), signIns = app.connections.signIns
        Form {
            Group {
                Section {
                    HStack(spacing: 12) {
                        Lamp(color: s.color, pulse: s.pulse, size: 10)
                        VStack(alignment: .leading, spacing: 2) { Text(Address.host(c.url)).voice(.mono); Text(s.line).voice(.small, Ink.soft) }
                    }
                    .accessibilityElement(children: .combine)
                    Toggle(isOn: Binding { c.on } set: { app.connections.turn(c, on: $0); if $0 { load() } }) { Text("Use this service").voice(.body) }.tint(Ink.green)
                    if c.on {
                        if signIns.needsSignIn(c.id), !app.connections.hasKey(c) {
                            if asked != nil { ClientFields(client: $client, secret: $secret) }
                            Button(signIns.lost.contains(c.id) ? "Sign in again" : "Sign in", action: signIn).voice(.strong, Ink.redText).disabled(asked != nil && client.isEmpty)
                            if signIns.signedIn(c.id) { Button("Try again") { load(refresh: true) }.voice(.body, Ink.redText).disabled(s.pulse) }
                        } else {
                            Button("Look for new tools") { load(refresh: true) }.voice(.body, Ink.redText).disabled(s.pulse)
                            if signIns.signedIn(c.id) { Button("Sign out") { app.connections.signOut(c) }.voice(.body, Ink.redText) }
                        }
                    }
                } footer: { if let asked { foot("This service wants to know each app beforehand. Ask whoever runs it for a client id for Caboose. \(asked)") } }

                if c.on, let tools {
                    if tools.isEmpty { Text("This service has no tools.").voice(.body, Ink.soft) } else {
                        Section {
                            let now = same(tools)
                            ChoiceRow("All tools", (now == nil ? [(Permission?.none, "Some on, some off")] : []) + Permission.allCases.map { ($0, $0.word) }, now) { l in if let l { for t in tools { app.settings.levels[t.name] = l } } }
                        } footer: { foot("Acts without asking runs the tool with no question. Caboose does not use a tool that is off.") }
                        Section {
                            if tools.count > 12 { TextField("Search tools", text: $words, prompt: Text("Search tools").foregroundStyle(Ink.faint)).voice(.body).autocorrectionDisabled() }
                            ForEach(tools.filter { t in words.isEmpty || [ToolWords.title(t.tool), t.tool.name, t.tool.description].contains { $0.localizedCaseInsensitiveContains(words) } }, id: \.name) { ToolRow(name: $0.name, tool: $0.tool) }
                        } header: { head("Tools") }
                    }
                }
                Section {
                    Button("Remove this service") { removing = true }.voice(.body, Ink.redText)
                        .choices($removing, "Remove \(c.name)?", note: "Its sign-in or key is deleted from this iPhone.") {
                            [Choice(label: "Remove", red: true) {
                                for t in tools ?? [] { app.settings.levels[t.name] = nil }
                                dismiss(); app.connections.remove(c)
                            }]
                        }
                }
            }
            .listRowBackground(Ink.surface)
        }
        .settingsPage(c.name)
        .onAppear { if c.on, !signIns.needsSignIn(c.id) { load() } }
    }

    private func same(_ tools: [(name: String, tool: MCPTool)]) -> Permission? {
        let all = Set(tools.map { app.settings.levels[$0.name] ?? .ask })
        return all.count == 1 ? all.first : nil
    }
    private func load(refresh: Bool = false) { Task { try? await app.connections.tools.list(c, refresh: refresh) } }
    private func signIn() {
        Task {
            let r = await app.connections.signIn(c, client: client, clientSecret: secret, browser: web.signIn)
            if case .needsClient(let why) = r { asked = why } else { asked = nil }
        }
    }
}

private struct ToolRow: View {
    let name: String, tool: MCPTool
    @Environment(AppModel.self) private var app
    var body: some View {
        ChoiceRow(title: ToolWords.title(tool), all: Permission.allCases.map { ($0, $0.word) }, value: app.settings.levels[name] ?? .ask) { app.settings.levels[name] = $0 } name: {
            VStack(alignment: .leading, spacing: 2) {
                Text(ToolWords.title(tool)).voice(.body)
                if let first = tool.description.split(whereSeparator: \.isNewline).first { Text(first).voice(.small, Ink.faint).lineLimit(2) }
                if tool.destructive { Stencil("Changes data", Ink.redText) }
            }
        }
    }
}
