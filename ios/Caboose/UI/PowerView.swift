import AuthenticationServices
import SwiftUI

/// The pages that lead to a server: one question, the page behind the answer, and what works now.
enum PowerPage: Hashable {
    case choose, example, roundhouse, address, home, openRouter, plans, plan(String), key(String), give, server(String)
    /// A ChatGPT plan, for the server at this address or for a new one.
    case chatGpt(String)

    /// Where the key or the sign-in of a server is renewed.
    static func again(_ url: String) -> PowerPage {
        switch Service.at(url) { case nil: .address; case .openRouter: .openRouter; case .chatGpt: .chatGpt(url); case let s?: .plan(s.id) }
    }
}
/// What somebody goes through these pages for.
enum PowerGoal: Hashable {
    /// The first server, or the one after a sign-out.
    case setup
    /// Another address or key for the server with this id.
    case again(String)
    /// One more server, for a job or for what it can do.
    case add(Job?)

    /// The server whose address and key are being changed.
    @MainActor func server(_ app: AppModel) -> ModelServer? { switch self { case .setup: app.settings.servers.isEmpty ? nil : app.settings.of(.chat); case .again(let id): app.settings.server(id); case .add: nil } }
    /// The one that has this address already, so that it cannot be used once more.
    @MainActor func twin(_ app: AppModel, _ url: String) -> ModelServer? { self == .setup ? nil : app.settings.server(at: url).flatMap { $0.id == server(app)?.id ? nil : $0 } }
    var adds: Bool { if case .add = self { true } else { false } }
}

/// The pages as a sheet, from Settings or from a chat whose server said no. What is in use stays until the new one works.
struct PowerSheet: View, Identifiable {
    let start: PowerPage, goal: PowerGoal
    var id: String { "\(start) \(goal)" }
    static func again(_ s: ModelServer) -> PowerSheet { PowerSheet(start: .again(s.url), goal: .again(s.id)) }
    static func add(_ job: Job? = nil) -> PowerSheet { PowerSheet(start: .choose, goal: .add(job)) }
    static func renews(_ s: ModelServer) -> String { s.service == .openRouter || s.service == .chatGpt ? "Sign in again" : s.service != nil ? "Change the key" : "Change address or key" }
    @Environment(\.dismiss) private var dismiss
    @State private var path: [PowerPage] = []
    @State private var found: Reached?
    var body: some View {
        NavigationStack(path: $path) {
            page(start)
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() }.tint(Ink.text) } }
                .navigationDestination(for: PowerPage.self) { page($0) }
        }
        .tint(Ink.redText)
        // A plan that signed in for a server that was not added after all.
        .onDisappear { app.tidyPlans() }
    }
    @Environment(AppModel.self) private var app
    private func page(_ p: PowerPage) -> some View {
        PowerPages(page: p, path: $path, found: $found, goal: goal) { dismiss() }.environment(\.openServer) { path = [.server($0.id)] }
    }
}
/// The way out when a server said no to a job: another one that is there, or else one more.
struct AnotherServer: View {
    let job: Job
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        if app.settings.servers.count < 2 { PowerSheet.add(job) } else {
            NavigationStack { ModelPicker(job: job).toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() }.tint(Ink.text) } } }.tint(Ink.redText)
        }
    }
}

struct PowerPages: View {
    let page: PowerPage
    @Binding var path: [PowerPage]
    @Binding var found: Reached?
    var goal = PowerGoal.setup
    let close: () -> Void
    @Environment(AppModel.self) private var app

    var body: some View {
        switch page {
        case .choose: ChooseView(goal: goal) { path.append($0) }
        case .example: ExampleView { path = [.choose] }
        case .home: HomeView(goal: goal, take: take)
        case .roundhouse, .address: ConnectView(kind: page, goal: goal, take: take)
        case .openRouter: OpenRouterView(take: take) { path.append(.key(Service.openRouter.id)) }
        case .plans: PlansView { path.append(.plan($0)) }
        case .plan(let id): if let s = Service.of(id) { PlanKeyView(service: s, goal: goal, take: take) }
        case .key(let id): if let s = Service.of(id) { PlanKeyView(service: s, made: true, goal: goal, take: take) }
        case .give: if let found, case .add(let job) = goal { GiveView(found: found, only: job, done: close) }
        case .server(let id): ServerView(id: id)
        case .chatGpt(let url): ChatGptView(server: url, take: take) { if path.dropLast().last == .choose { path.removeLast() } else { path.append(.choose) } }
        }
    }
    /// Keeps what was found. The way back from what comes next would lead to a form that is done.
    private func take(_ r: Reached) throws {
        switch goal {
        case .setup:
            try app.connectFromSetup(r)
            app.greeting = false
            close()
        case .again(let id):
            try app.connect(r, to: id)
            close()
        case .add:
            // A known service has one address, so a second sign-in there is a new key.
            if let s = app.settings.server(at: r.url) { try app.connect(r, to: s.id); close() } else { found = r; path.append(.give) }
        }
    }
}

/// A scrolling page with its title and what stands under it. The stack around the foot keeps an empty one from taking all the height.
struct SetupPage<Content: View, Foot: View>: View {
    let title: String
    @ViewBuilder let content: Content
    @ViewBuilder let foot: Foot
    var body: some View {
        ScrollView {
            // Larger than this a long word no longer fits into the line and would be broken.
            VStack(alignment: .leading, spacing: 16) { Display(title, 44).dynamicTypeSize(...DynamicTypeSize.accessibility2); content }
                .padding(.horizontal, 24).padding(.vertical, 8).frame(maxWidth: .infinity, alignment: .leading)
        }
        .scrollDismissesKeyboard(.interactively).grounded()
        // The back button floats over the page, so what scrolls up must end at a solid edge under it.
        .safeAreaInset(edge: .top, spacing: 0) { Color.clear.frame(height: 0).background { Ink.ground.ignoresSafeArea(.container, edges: .top) } }
        // Pinned, so they stay above the keyboard. In the largest sizes they would leave the page a few lines, so their words stop at the size where the title stops too.
        .safeAreaInset(edge: .bottom) { VStack(spacing: 0) { foot }.dynamicTypeSize(...DynamicTypeSize.accessibility2).padding(.horizontal, 24).padding(.vertical, foot is EmptyView ? 0 : 10).frame(maxWidth: .infinity).background(Ink.ground)
            // A short fade, so what scrolls under the bar does not end in a hard cut.
            .overlay(alignment: .top) { LinearGradient(colors: [Ink.ground.opacity(0), Ink.ground], startPoint: .top, endPoint: .bottom).frame(height: 16).offset(y: -16).allowsHitTesting(false) } }
        .toolbarBackground(Ink.ground, for: .navigationBar).toolbarBackgroundVisibility(.visible, for: .navigationBar)
        .toolbarTitleDisplayMode(.inline)
    }
}
extension SetupPage where Foot == EmptyView {
    init(title: String, @ViewBuilder content: () -> Content) { self.init(title: title, content: content) { EmptyView() } }
}

/// A way in, as large as its neighbours. `tag` is for the one that is recommended.
private struct ChoiceCard: View {
    let title: String, line: String
    var tag = ""
    let act: () -> Void
    @Environment(\.dynamicTypeSize) private var size
    var body: some View {
        Button(action: act) {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 3) {
                    if !tag.isEmpty { Stencil(tag, Ink.redText).lineLimit(1).minimumScaleFactor(0.5) }
                    Text(title).voice(.strong)
                    Text(line).voice(.small, Ink.soft)
                }
                .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                // With the largest text its place is needed for the words.
                if !size.isAccessibilitySize { Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(Ink.faint).accessibilityHidden(true) }
            }
            .padding(.horizontal, 16).padding(.vertical, 14).card(tag.isEmpty ? Ink.edge : Ink.red).contentShape(.rect)
        }
        .buttonStyle(.plain)
    }
}

private struct ChooseView: View {
    let goal: PowerGoal
    let go: (PowerPage) -> Void
    @Environment(AppModel.self) private var app
    @State private var others = false
    private var change: Bool { goal != .setup }
    private var why: String {
        if case .add(let job?) = goal { return "For \(job.noun). Your other jobs stay where they are." }
        return change ? "What you have stays as it is. You say what the new one does when it works." : "It runs the models that answer you."
    }
    var body: some View {
        // In Settings a person has a server already, so only the first run asks whether there is one.
        SetupPage(title: change ? "Add a server" : "Do you have an AI server?") {
            Text(why).voice(.body, Ink.soft)
            if change {
                roundhouse("Roundhouse"); home("My own computer"); openRouter("Sign in with OpenRouter", ""); chatGptChoice; plans("Use another AI plan")
            } else {
                // After a sign-out the server is still known and only needs its key.
                if case let url = app.settings.url, !url.isEmpty { ChoiceCard(title: "Go on with \(Service.at(url)?.name ?? Address.host(url))", line: ChatGpt.owns(url) ? "Sign in again." : "Enter its key again.") { go(.again(url)) } }
                openRouter("No, or I am not sure", ""); roundhouse("Yes, Roundhouse"); home("Yes, on my computer")
                Button(FirstRunChoices.other) { others.toggle() }.buttonStyle(WordButton(color: Ink.text)).frame(maxWidth: .infinity)
            }
            if change { Button(FirstRunChoices.address) { go(.address) }.buttonStyle(WordButton(color: Ink.soft)).frame(maxWidth: .infinity) }
            else if others {
                chatGptChoice; plans(FirstRunChoices.planTitle)
                Button(FirstRunChoices.example) { go(.example) }.buttonStyle(WordButton(color: Ink.soft)).frame(maxWidth: .infinity)
                Button(FirstRunChoices.address) { go(.address) }.buttonStyle(WordButton(color: Ink.soft)).frame(maxWidth: .infinity)
            }
        }
        .onDisappear { others = false }
    }
    private func roundhouse(_ title: String) -> some View { ChoiceCard(title: title, line: "On your own computers.", tag: "Recommended") { go(.roundhouse) } }
    private func home(_ title: String) -> some View { ChoiceCard(title: title, line: "With Lemonade, Ollama or LM Studio.") { go(.home) } }
    private func openRouter(_ title: String, _ first: String) -> some View { ChoiceCard(title: title, line: first + "Use OpenRouter. You pay for what you use.") { go(.openRouter) } }
    private var chatGptChoice: some View { ChoiceCard(title: ChatGptView.go, line: "Needs ChatGPT Plus or Pro, not the free plan.") { go(.chatGpt("")) } }
    private func plans(_ title: String) -> some View { ChoiceCard(title: title, line: "Mammouth, OpenCode Go and others.") { go(.plans) } }
}

/// Short statements under a heading.
struct Facts: View {
    let title: String, lines: [String]
    var body: some View {
        VStack(alignment: .leading, spacing: 8) { Stencil(title, Ink.soft); ForEach(lines, id: \.self) { Text($0).voice(.small) } }
            .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
    }
}

private struct LeavesFacts: View {
    let service: Service
    var body: some View { Facts(title: "What leaves the iPhone", lines: (service.plan?.data ?? []) + ["Your saved chats, your memory and the key stay on this iPhone."]) }
}

/// Numbered, because the person leaves the app between two of them.
struct NumberedStep<Content: View>: View {
    let number: Int, title: String
    @ViewBuilder let content: Content
    @ScaledMetric(relativeTo: .body) private var size = 28
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        // With the largest text the words need the whole width.
        (type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8)) : AnyLayout(HStackLayout(alignment: .top, spacing: 12))) {
            Text("\(number)").voice(.smallStrong).frame(width: size, height: size).overlay { Circle().strokeBorder(Ink.text, lineWidth: 2) }.accessibilityLabel("Step \(number)")
            VStack(alignment: .leading, spacing: 10) { Text(title).voice(.strong).accessibilityAddTraits(.isHeader); content }.padding(.top, 2).frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

/// What was found, or what to do about it. VoiceOver says it when it comes.
struct NoteCard: View {
    let color: Color, title: String
    var line = ""
    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 10) {
            Lamp(color: color)
            VStack(alignment: .leading, spacing: 4) { Text(title).voice(.strong); if !line.isEmpty { Text(line).voice(.small, Ink.soft) } }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(color, fill: .clear).accessibilityElement(children: .combine)
        .onAppear { AccessibilityNotification.Announcement("\(title). \(line)").post() }
    }
}

/// The system's own button, so that iOS does not ask whether Caboose may read what was copied.
struct PasteWords: View {
    let take: (String) -> Void
    var body: some View {
        PasteButton(payloadType: String.self) { all in let t = all.joined(separator: " "); Task { @MainActor in take(t) } }
            .buttonBorderShape(.capsule).controlSize(.large).tint(Ink.button)
    }
}

// MARK: OpenRouter

/// What it costs and who gets the messages, then the browser, then back.
private struct OpenRouterView: View {
    let take: (Reached) throws -> Void, hasKey: () -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.webAuthenticationSession) private var web
    @Environment(\.dynamicTypeSize) private var size
    @State private var limit = OpenRouter.limit
    @State private var flow: ModelSignIn?
    @State private var typed = ""
    @State private var bad = false
    var body: some View {
        SetupPage(title: "Sign in with OpenRouter") {
            switch flow?.state ?? .idle {
            case .waiting: NoteCard(color: Ink.amber, title: "OpenRouter is open", line: "When you have agreed there, this page goes on by itself.")
            case .working, .done: NoteCard(color: Ink.amber, title: "Signing in", line: "Fetching your key and the list of models.")
            case .code: code
            case .failed(let title, let line): NoteCard(color: Ink.amber, title: title, line: line); about
            case .idle: about
            }
        } foot: {
            switch flow?.state ?? .idle {
            case .idle:
                VStack(spacing: 2) {
                    Button("Agree and go to OpenRouter") { begin() }.buttonStyle(MainButton())
                    Button("I have a key") { hasKey() }.buttonStyle(WordButton(color: Ink.soft))
                }
            case .failed:
                VStack(spacing: 2) {
                    Button("Try again") { begin() }.buttonStyle(MainButton())
                    Button("It does not come back") { begin(byHand: true) }.buttonStyle(WordButton(color: Ink.soft))
                }
            case .code: Button("Cancel") { flow?.cancel() }.buttonStyle(WordButton(color: Ink.soft))
            default: EmptyView()
            }
        }
    }
    private func begin(byHand: Bool = false) {
        let f = flow ?? ModelSignIn(app, keep: take)
        flow = f; bad = false; typed = ""
        Task { await f.begin(limit: limit, byHand: byHand, browser: web.signIn) }
    }
    @ViewBuilder private var about: some View {
        Text("OpenRouter is a company that passes your messages to many AI models. You use your own account there.").voice(.body, Ink.soft)
        Facts(title: "What it costs", lines: Service.openRouter.plan?.cost ?? [])
        Stencil("Stop Caboose at", Ink.soft)
        // The system's segments do not grow with the text.
        if size.isAccessibilitySize { Wrap { ForEach(OpenRouter.limits, id: \.self) { n in Chip(text: "$\(n)", on: n == limit) { limit = n } } } } else {
            Picker("Stop Caboose at", selection: $limit) { ForEach(OpenRouter.limits, id: \.self) { Text("$\($0)").tag($0) } }.pickerStyle(.segmented)
        }
        Text("This fills in the limit on OpenRouter's page. You can change it there, also later.").voice(.small, Ink.soft)
        LeavesFacts(service: .openRouter)
    }
    @ViewBuilder private var code: some View {
        Text("Paste the code that OpenRouter showed you.").voice(.body, Ink.soft)
        PasteWords { t in Task { bad = await flow?.paste(t) != true } }
        KeyField(text: $typed, hint: "Or type it here", label: "Code from OpenRouter") { Task { bad = await flow?.paste(typed) != true } }
        if !typed.isEmpty { Button("Use this code") { Task { bad = await flow?.paste(typed) != true } }.buttonStyle(OutlineButton()) }
        if bad { NoteCard(color: Ink.red, title: "That does not look like a code", line: "Copy it again on OpenRouter's page.") }
        Text("The code works once and for ten minutes.").voice(.small, Ink.soft)
        Button("Open the page again") { begin(byHand: true) }.buttonStyle(WordButton(color: Ink.text))
    }
}

/// A field for a key or a code. What is in it is not shown.
struct KeyField: View {
    @Binding var text: String
    let hint: String, label: String
    /// The hint when the text is too large for the whole one.
    var short = "Code"
    let go: () -> Void
    @FocusState private var on: Bool
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        SecureField("", text: $text, prompt: prompt(hint, short, type)).submitLabel(.go).onSubmit(go).focused($on).entry(on).accessibilityLabel(label)
    }
}

// MARK: Plans

private struct PlansView: View {
    let go: (String) -> Void
    var body: some View {
        SetupPage(title: "Your AI plan") {
            Text("These services give you a key for other apps. You make it there, copy it and paste it here.").voice(.body, Ink.soft)
            ForEach(Service.plans) { p in ChoiceCard(title: p.name, line: p.plan?.cost.first ?? "") { go(p.id) } }
        }
    }
}

/// A service with a key to fetch: what it costs, its page, paste, check.
extension ModelList {
    /// What a key that works opens: the models that a job can use.
    var opens: String {
        let n = models.filter { m in Job.kinds.contains { $0.kind == m.kind } }.count
        return n == 1 ? "It opens 1 model." : "It opens \(n) models."
    }
}

private struct PlanKeyView: View {
    let service: Service
    /// The person has a key already, so there is none to make.
    var made = false
    let goal: PowerGoal
    let take: (Reached) throws -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.openURL) private var open
    @State private var agreed = false
    @Environment(\.dynamicTypeSize) private var type
    @State private var key = ""
    @State private var found: Checked?
    @State private var busy = false
    @State private var note: String?
    @State private var chat = ""

    private var plan: KeyPlan { service.plan! }
    private var list: ModelList? { if case .listed(let l) = found { l } else { nil } }
    private var asks: Bool { !goal.adds && list != nil && app.asksChat(at: service.api, found) }

    var body: some View {
        SetupPage(title: service.name) {
            if made { bring; LeavesFacts(service: service) } else if agreed { steps } else {
                Facts(title: "What it costs", lines: plan.cost)
                LeavesFacts(service: service)
            }
        } foot: {
            if !agreed, !made { Button(plan.page != nil ? "Agree and open \(type.isAccessibilitySize ? service.name : plan.site)" : "Agree and go on") { agreed = true; if let p = plan.page { open(p) } }.buttonStyle(MainButton()) }
            else if list != nil { Button("Continue", action: keep).buttonStyle(MainButton()).disabled(asks && chat.isEmpty) }
        }
        .onChange(of: key) { if !key.isEmpty { found = nil; note = nil } }
    }

    @ViewBuilder private var steps: some View {
        NumberedStep(number: 1, title: "Make a key") {
            Text(plan.page != nil ? "On \(plan.site), sign in and make a new key, under \(plan.way). Then copy it." : "In your browser, open \(plan.site) and sign in. Go to \(plan.way). Make a new key, then copy it.").voice(.small, Ink.soft)
            if let p = plan.page { Button("Open \(plan.site)") { open(p) }.buttonStyle(OutlineButton()) }
        }
        NumberedStep(number: 2, title: "Bring it here") { field }
        result
    }
    @ViewBuilder private var bring: some View {
        Text("Copy a key from \(plan.site), under \(plan.way).").voice(.body, Ink.soft)
        field
        result
    }
    @ViewBuilder private var field: some View {
        Text("A key works like a password. It stays in the Keychain of this iPhone.").voice(.small, Ink.soft)
        PasteWords { t in let k = ServerKey.clean(t); if Pasted.looksLikeKey(k) { check(k) } else { found = nil; note = "Copy it again at \(plan.site)." } }.disabled(busy)
        KeyField(text: $key, hint: "Or type it here", label: "Key", short: "Key") { check(key) }
        if !key.isEmpty, found == nil { Button(busy ? "Checking" : "Check this key") { check(key) }.buttonStyle(OutlineButton()).disabled(busy) }
    }
    @ViewBuilder private var result: some View {
        if let note { NoteCard(color: Ink.red, title: "That does not look like a key", line: note) }
        if let found {
            switch found {
            case .refused, .needsKey, .notAllowed("", key: true): NoteCard(color: Ink.red, title: "\(service.name) refused this key", line: "It may be incomplete, or it was deleted there. Make a new one and paste it.")
            case .notAllowed(let said, key: true) where !said.isEmpty: NoteCard(color: Ink.red, title: "\(service.name) refused this key", line: said.trimmingCharacters(in: .whitespaces))
            case .noPlan: NoteCard(color: Ink.red, title: "This key has no \(service.name) plan", line: "Make the key in the workspace that has the plan, then paste it.")
            case .noAnswer, .noName: NoteCard(color: Ink.red, title: "Cannot reach \(service.name)", line: "Check the connection, then try again.")
            case .listed(let l): NoteCard(color: Ink.green, title: "The key works", line: l.opens)
            default: CheckCard(found: found, guessed: false)
            }
        }
        if probing { let c = ModelProbe.runningCard(probeLine); NoteCard(color: Ink.amber, title: c.title, line: c.line) }
        else if let probeCard { NoteCard(color: probeCard.tone == "green" ? Ink.green : Ink.red, title: probeCard.title, line: probeCard.line) }
        else if probeFailed { NoteCard(color: Ink.red, title: "No model answered", line: (list?.models.count ?? 0) == 1 ? "The model \(list?.models.first?.id ?? "") did not answer. Check that the server runs it, then try again." : "None of the \(list?.models.count ?? 0) models answered. Check that the server runs a chat model, then try again.") }
        if probeFailed && !probing { Button("Try again") { check(key) }.buttonStyle(OutlineButton()) }
        if asks, let list, list.kinds, !probing, chat.isEmpty { ModelMenu(list: list, picked: $chat) }
    }

    private func check(_ raw: String) {
        let k = ServerKey.clean(raw)
        guard !busy, !k.isEmpty else { return }
        busy = true; note = nil; found = nil
        Task {
            let r = await Server(url: service.api, key: k).look()
            checked = k; found = r; busy = false
            if r == .refused { key = "" }
            if case .listed(let l) = r, ModelProbe.needed(list: l, asksChat: app.asksChat(at: service.api, r)) {
                probing = true; probeLine = ""; probeCard = nil; probeFailed = false
                let run = await ModelProbe.first(server: Server(url: service.api, key: k, roundhouse: false, list: l), models: ModelProbe.candidates(l)) { m, n, c in probeLine = ModelProbe.progress(m, n, c) }
                probing = false
                if let m = run.kept { chat = m; probeCard = ModelProbe.rule(models: l.models.map { ModelProbe.Model(id: $0.id, text: $0.kind == Job.chat.kind) }, chat: m, outcomes: [:]).card }
                else { probeFailed = true }
            }
        }
    }
    @State private var checked = ""
    @State private var probing = false
    @State private var probeLine = ""
    @State private var probeCard: ModelProbe.Card?
    @State private var probeFailed = false
    private func keep() {
        do { try take(Reached(url: service.api, key: checked, list: list, chat: asks ? chat : nil)) } catch { note = error.told("Something went wrong. Try again.") }
    }
}

/// The chat models of a server, for one that does not pick by itself.
struct ModelMenu: View {
    let list: ModelList
    @Binding var picked: String
    @State private var open = false
    @ScaledMetric(relativeTo: .body) private var chevron: CGFloat = 15
    var body: some View {
        if !list.models(for: .chat).isEmpty { menu }
    }
    private var menu: some View {
        VStack(alignment: .leading, spacing: 6) {
            Stencil("Chat model", Ink.soft)
            Button { open = true } label: {
                HStack(spacing: 8) {
                    Text(picked.isEmpty ? "Pick a model" : picked)
                        .voice(.mono, picked.isEmpty ? Ink.faint : Ink.text)
                        .multilineTextAlignment(.leading)
                        .fixedSize(horizontal: false, vertical: true)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    Image(systemName: "chevron.up.chevron.down")
                        .font(.system(size: min(chevron, 22), weight: .semibold))
                        .foregroundStyle(Ink.faint)
                        .accessibilityHidden(true)
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 12)
                .frame(maxWidth: .infinity, minHeight: 50)
                .card(Ink.edge)
                .contentShape(.rect)
            }
            .buttonStyle(.plain).choices($open, "Chat model") { list.models(for: .chat).map { m in Choice(label: m.id, on: m.id == picked) { picked = m.id } } }
        }
    }
}

// MARK: Ready

/// What works now, in the words of the jobs, as a sheet behind the green line and in Settings.
struct ReadySheet: View {
    let close: () -> Void
    @Environment(AppModel.self) private var app
    @State private var account: OpenRouter.Account?
    /// Empty when the server does both.
    private func speech(_ c: Caps, _ no: String) -> String {
        if c.earToLoad { return "This iPhone can listen after a download of \(megabytes(app.ear.bytes))." }
        if !c.hear, c.ear == .hear || c.ear == .no && c.system { return c.speak ? "This iPhone listens. Your server speaks." : c.phone ? "This iPhone listens and speaks." : "This iPhone listens, but nothing speaks." }
        if c.hear { return c.speak ? "" : c.phone ? "Your server listens. This iPhone speaks." : "It listens, but cannot speak." }
        if !c.hear, c.ear == .no, !c.system, !app.ear.note.isEmpty {
            let base = c.speak ? "It speaks, but cannot listen." : c.phone ? "This iPhone reads answers aloud. Your server cannot listen." : no
            return "\(base) \(app.ear.note)"
        }
        return c.speak ? "It speaks, but cannot listen." : c.phone ? "This iPhone reads answers aloud. Your server cannot listen." : no
    }
    @ScaledMetric(relativeTo: .body) private var mark = 24
    var body: some View {
        let caps = app.caps, chat = app.model(.chat), no = app.list?.kinds == false ? "Your server does not say which model does this. Name one in Settings, Server, if it has one." : app.unlisted ? "Name a model for it in Settings, if your server has one." : "Not from this server."
        NavigationStack {
            SetupPage(title: "What works") {
                Text("Caboose uses \(app.serverName).").voice(.body, Ink.soft)
                if account?.free == true { NoteCard(color: Ink.amber, title: "No credit on this account yet", line: "Free models work for a few messages a day.") }
                VStack(spacing: 0) {
                    row("Chat", chat == app.service?.auto ? "The model is picked for each message." : "Model: \(app.title(chat))", true)
                    Rule(); row("Photos you send", !caps.vision ? "This model cannot see photos." : caps.visionKnown ? "" : "Not known yet. Try one.", caps.vision, sure: caps.visionKnown)
                    Rule(); row("Making pictures", caps.images ? "" : no, caps.images)
                    Rule(); row("Speaking and listening", speech(caps, no), caps.live && !caps.earToLoad)
                }
                .card()
                if let limit = account?.limit { Text("OpenRouter stops Caboose at \(Money.dollars(limit)). You can change that in your account there.").voice(.small, Ink.soft) }
                Text("You can change the server and its models in Settings.").voice(.small, Ink.soft)
            } foot: {
                Button("Done", action: close).buttonStyle(MainButton())
            }
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { close() }.tint(Ink.text) } }
        }
        .task { if app.service == .openRouter { account = await OpenRouter.account(app.settings.url, key: app.key).account } }
    }
    private func row(_ title: String, _ note: String, _ yes: Bool, sure: Bool = true) -> some View {
        HStack(spacing: 12) {
            Image(systemName: yes && sure ? "checkmark" : "minus").font(.body.bold()).foregroundStyle(yes && sure ? Ink.green : Ink.faint).frame(width: mark).accessibilityLabel(!yes ? "No" : sure ? "Yes" : "Maybe")
            VStack(alignment: .leading, spacing: 2) { Text(title).voice(.strong, yes ? Ink.text : Ink.soft); if !note.isEmpty { Text(note).voice(.small, Ink.soft) } }
        }
        .padding(.horizontal, 14).padding(.vertical, 10).frame(maxWidth: .infinity, minHeight: 52, alignment: .leading).accessibilityElement(children: .combine)
    }
}
