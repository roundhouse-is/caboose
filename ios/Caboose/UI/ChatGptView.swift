import SwiftUI

/// A ChatGPT plan: what it uses and who gets the messages, then the browser, then back. The words are those of Android.
struct ChatGptView: View {
    /// The address of the server it is for, blank for a new one.
    let server: String
    let take: (Reached) throws -> Void
    /// Leads to the other ways.
    let other: () -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.webAuthenticationSession) private var web
    @State private var flow: ChatGptSignIn?
    @State private var problem: String?

    static let go = "Continue with ChatGPT"
    /// The line under it where it is one of several ways.
    static let row = "Needs ChatGPT Plus or Pro, not the free plan. For chats and photos."

    var body: some View {
        let state = flow?.state ?? .idle
        SetupPage(title: "Your ChatGPT plan") {
            switch state {
            case .waiting: NoteCard(color: Ink.amber, title: "ChatGPT is open", line: "When you have agreed there, this page goes on by itself.")
            case .working: NoteCard(color: Ink.amber, title: "Signing in", line: "Checking the answer and fetching the list of models.")
            case .done(_, true): NoteCard(color: Ink.green, title: "You're using your ChatGPT plan", line: "What ChatGPT answers in Caboose counts as use of your plan. You can see and limit it in your ChatGPT settings, under Usage.")
            case .done: EmptyView()
            case .noPlan: NoteCard(color: Ink.amber, title: "Signed in, but your plan is not in use", line: "Caboose may not use your plan yet, so it cannot answer. \(ChatGpt.needsPlan) If you have one of them, continue with ChatGPT and allow it there.")
            // Who comes back from a failed try has read the rest, and needs the way on without scrolling.
            case .failed(let line, let fine): FailedCard(line: line, fine: fine)
            case .idle: about
            }
            if let problem { NoteCard(color: Ink.red, title: ChatGptSignIn.notSignedIn, line: problem) }
        } foot: {
            switch state {
            case .waiting, .working, .done(_, false): EmptyView()
            case .done(let r, true): Button("Got it") { keep(r) }.buttonStyle(MainButton())
            case .noPlan(let client):
                VStack(spacing: 2) {
                    Button(Self.go) { begin(client, consent: true) }.buttonStyle(MainButton())
                    Button("Choose another way", action: other).buttonStyle(WordButton(color: Ink.soft))
                }
            case .idle, .failed: ways
            }
        }
        .onChange(of: state) { if case .done(let r, false) = state { keep(r) } }
    }

    /// The account of this server, or those that are known and have no server.
    private var known: [ChatGptAccount] {
        if let mine = app.chatGpt.of(server) { return [mine] }
        return app.chatGpt.all.filter { ($0.server.isEmpty || app.settings.server(at: $0.server) == nil) && !$0.leaving && !$0.gone }
    }
    @ViewBuilder private var ways: some View {
        let known = known
        VStack(spacing: 8) {
            ForEach(known) { a in
                if !a.email.isEmpty { Text("Account: \(a.email)").voice(.small).frame(maxWidth: .infinity, alignment: .leading) }
                Button(Self.go) { begin(a.client, consent: a.signedIn && !a.mayChat) }.buttonStyle(MainButton())
            }
            if known.isEmpty { Button(Self.go) { begin("") }.buttonStyle(MainButton()) } else { Button("Use another account") { begin("") }.buttonStyle(OutlineButton()) }
            Button("Choose another way", action: other).buttonStyle(WordButton(color: Ink.soft))
        }
    }
    @ViewBuilder private var about: some View {
        Text(ChatGpt.needsPlan).voice(.strong)
        Text("It answers chats and can look at photos. It makes no pictures and has no voice for Caboose.").voice(.body, Ink.soft)
        Facts(title: "What it costs", lines: ["Caboose takes nothing. What you ask here counts as use of your ChatGPT plan.", "One message can take several requests. ChatGPT shows what Caboose used, and you can set a limit for it there."])
        Facts(title: "What leaves the iPhone", lines: [
            "Your messages, photos and what Caboose looks up for you go to OpenAI, which runs the models.",
            "Caboose asks OpenAI not to store the answers. OpenAI's terms decide what else it keeps and what it may learn from.",
            "Caboose sees your name and email address at ChatGPT, not your chats there. It keeps the address on this iPhone, to show which account you use.",
            "Your saved chats, your memory and the sign-in stay on this iPhone.",
        ])
    }

    private func begin(_ client: String, consent: Bool = false) {
        let f = flow ?? ChatGptSignIn(app)
        flow = f; problem = nil
        Task { await f.begin(client: client, server: server, consent: consent, browser: web.signIn) }
    }
    private func keep(_ r: Reached) {
        do { try take(r); flow?.reset() } catch { problem = error.told("Something went wrong. Try again.") }
    }
}

/// Why a sign-in ended, with the code of OpenAI for whoever reports it.
private struct FailedCard: View {
    let line: String, fine: String
    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            NoteCard(color: Ink.amber, title: ChatGptSignIn.notSignedIn, line: line)
            if !fine.isEmpty { Text(fine).voice(.monoSmall, Ink.soft).textSelection(.enabled).padding(.horizontal, 4) }
        }
    }
}

/// Says over the message box whose plan is used, and where to look after it.
struct PlanLine: View {
    var body: some View {
        Wrap(gap: 8) {
            Text("Using ChatGPT plan").voice(.small, Ink.soft).frame(minHeight: 44)
            ManageUsage()
        }
        .padding(.horizontal, 20).frame(maxWidth: .infinity, alignment: .leading)
    }
}
/// The place OpenAI asks every app to name while a plan is in use. It sells nothing.
struct ManageUsage: View {
    var outline = false
    @Environment(\.openURL) private var open
    var body: some View {
        if outline { Button("Manage usage") { open(ChatGpt.usage) }.buttonStyle(OutlineButton()) } else { Button("Manage usage") { open(ChatGpt.usage) }.buttonStyle(WordButton()) }
    }
}

/// The sign-in of one server with a plan, on its page in Settings. `out` offers to sign out where the page has no button for it.
struct ChatGptLogin: View {
    let server: ModelServer
    var out = true
    @Environment(AppModel.self) private var app
    @State private var power: PowerSheet?
    @State private var asking = false
    static let signOut = "The sign-in is ended at ChatGPT and deleted from this iPhone. Chats and memory stay."
    var body: some View {
        let a = app.account(server), signedIn = a?.signedIn == true && !server.needsKey
        if a == nil, app.chatGpt.shut { Text(KeyShut.words("sign-in for ChatGPT")).voice(.body, Ink.soft) }
        if let email = a?.email, !email.isEmpty { Text((signedIn ? "Signed in as " : "Last signed in as ") + email + ".").voice(.body, Ink.soft) }
        if signedIn, a?.mayChat == true { ManageUsage().frame(minHeight: 44) } else {
            if signedIn { Text("ChatGPT has not allowed Caboose to use this plan.").voice(.body) }
            Button(ChatGptView.go) { power = .again(server) }.voice(.body)
        }
        Group {
            if signedIn, a?.mayChat == true { Button("Use another account") { power = .again(server) }.voice(.body) }
            if signedIn, out {
                Button("Sign out") { asking = true }.voice(.body, Ink.redText)
                    .choices($asking, "Sign out?", note: Self.signOut) { [Choice(label: "Sign out", red: true) { app.signOut(server) }] }
            }
        }
        .sheet(item: $power) { $0 }
    }
}

/// After a sign-out that only this iPhone knows of.
struct SignOutUnsure: ViewModifier {
    @Environment(AppModel.self) private var app
    func body(content: Content) -> some View {
        @Bindable var accounts = app.chatGpt
        content.choices($accounts.unsure, "Signed out on this iPhone", note: "ChatGPT did not confirm it. To be sure, open your settings in ChatGPT and disconnect Caboose there.") { [Choice(label: "Got it")] }
    }
}
