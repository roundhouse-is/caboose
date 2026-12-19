import UIKit

/// Signing in with a ChatGPT plan: the system's browser sheet, the way back on 127.0.0.1, the tokens and the list of models. The sheet belongs
/// to Caboose, so the app stays open while the page is, and the answer of the page ends it. iOS ends no app that shows one, but if it does,
/// nothing was saved and the person starts again.
@Observable final class ChatGptSignIn {
    enum State: Equatable {
        case idle, waiting, working
        /// What was found, for the page to keep. `first` is the first account on this iPhone that may use its plan.
        case done(Reached, first: Bool)
        /// Signed in, and the plan was not allowed. `client` is the account.
        case noPlan(String)
        /// `fine` is the code of OpenAI, for a screenshot.
        case failed(String, fine: String)
    }
    private(set) var state = State.idle
    private let app: AppModel
    init(_ app: AppModel) { self.app = app }

    static let notSignedIn = "Not signed in"
    static let denied = "Nothing was changed. If ChatGPT did not let you go on, the reason can be the plan: this needs ChatGPT Plus or Pro."
    private static let stranger = "The answer did not belong to this sign-in, so it was not used. Nothing was changed."

    /// Opens the page. `client` is the registration of an account that was signed in before, blank for another account. `server` is the address
    /// of the server it is for, blank for a new one. `consent` asks for the plan again, after a person said no to it.
    func begin(client: String, server: String, consent: Bool = false, browser: (URL) async throws -> URL) async {
        guard state != .waiting, state != .working else { return }
        let accounts = app.chatGpt, known = accounts.by(client).flatMap { $0.gone ? nil : $0 }
        let id = known?.client ?? (client.isEmpty ? accounts.issued : "")
        guard let way = await Loopback.open(host: ChatGpt.home, path: ChatGpt.path) else { state = .failed("This iPhone did not let Caboose wait for the answer of the browser. Restart the iPhone and try again.", fine: ""); return }
        state = .waiting
        let woken = NotificationCenter.default.addObserver(forName: UIApplication.willEnterForegroundNotification, object: nil, queue: .main) { _ in Task { await way.reopen() } }
        defer { NotificationCenter.default.removeObserver(woken); way.close() }
        let a = ChatGptAttempt(callback: way.callback, client: id)
        let page = ChatGpt.page(callback: a.callback, host: accounts.host(), state: a.state, nonce: a.nonce, challenge: PKCE.challenge(a.verifier), client: id.isEmpty ? nil : id,
                                hint: known?.idToken ?? "", email: known?.email ?? "", consent: consent)
        let back: URL
        do { back = try await browser(page) } catch {
            // The sheet was closed. A free plan is the one reason that people meet there, and ChatGPT says it in its own words.
            state = .failed(Self.denied, fine: "")
            return
        }
        let r = ChatGpt.Reply.of(back, state: a.state, client: id.isEmpty ? nil : id)
        // An id that never got a token fits one account only. The next try may be with another one.
        if case .code = r {} else if !id.isEmpty, id == accounts.issued { accounts.forgetIssued() }
        switch r {
        case .code(let code, let client): await finish(a, code, client, server)
        case .denied: state = .failed(Self.denied, fine: ChatGpt.fine("access_denied"))
        case .stranger: state = .failed(Self.stranger, fine: "")
        case .broken(let e, let missing):
            state = missing.isEmpty ? .failed("ChatGPT ended the sign-in. \(Self.denied)", fine: ChatGpt.fine(e)) : .failed("The answer of ChatGPT was not complete. Start again.", fine: "Missing: \(missing)")
        }
    }
    func reset() { if state != .waiting, state != .working { state = .idle } }

    private func finish(_ a: ChatGptAttempt, _ code: String, _ client: String, _ server: String) async {
        state = .working
        let accounts = app.chatGpt
        do {
            let new = try await accounts.take(a, code: code, client: client)
            let row = [server, new.server].first { !$0.isEmpty && app.settings.server(at: $0) != nil }
            guard new.mayChat else {
                if let row { accounts.bind(new.client, row) }
                state = .noPlan(new.client)
                return
            }
            let url = row ?? ChatGpt.address(Settings.newID())
            // The account that had this server before is signed out, not left behind with a token.
            if let old = accounts.of(url), old.client != new.client { Task { await accounts.leave(old.client, forget: false) } }
            accounts.bind(new.client, url)
            // Another account can have other models.
            var list: ModelList?
            if case .listed(let l) = await app.client(ModelServer(id: "", url: url)).look() { list = l }
            state = .done(Reached(url: url, key: "", list: list, chat: nil), first: accounts.firstTime())
        } catch { state = .failed(error.told("Something went wrong. Try again."), fine: (error as? OAuthFault)?.fine ?? "") }
    }
}

extension AppModel {
    /// The account of a server that was signed in to, or nil.
    func account(_ s: ModelServer) -> ChatGptAccount? { ChatGpt.owns(s.url) ? chatGpt.of(s.url) : nil }
    /// Chats run on a ChatGPT plan that may be used.
    var onPlan: Bool { let s = settings.of(.chat); return !s.needsKey && account(s)?.mayChat == true }

    /// Ends the sign-in of a server at OpenAI and on this iPhone. With `forget` its registration goes as well, because the server goes.
    func leavePlan(_ url: String, forget: Bool) {
        guard ChatGpt.owns(url), let a = chatGpt.of(url) else { return }
        Task { await chatGpt.leave(a.client, forget: forget) }
    }
    /// One that signed in for a server that was not added after all.
    func tidyPlans() {
        for a in chatGpt.all where !a.server.isEmpty && settings.server(at: a.server) == nil && !a.leaving { Task { await chatGpt.leave(a.client, forget: true) } }
    }
    /// What a person reads for a model of a server.
    func title(_ model: String, on s: ModelServer? = nil) -> String { states[(s ?? settings.of(.chat)).url].list?.models.first { $0.id == model }?.title ?? model }
    /// Said once in Settings when chats run on a plan that can do nothing else, and nobody else does it. Nil when nothing is missing.
    var lacking: String? {
        guard ChatGpt.owns(settings.url) else { return nil }
        let c = caps, pictures = !c.images, voice = !c.speak && !c.phone || !c.hear && c.ear == .no && !c.system
        return pictures && voice ? "Pictures and voice need another service." : pictures ? "Pictures need another service." : voice ? "Voice needs another service." : nil
    }
    /// The sign-in of a server ended at OpenAI. It stays in the list and asks for it.
    func lostPlan(_ url: String) {
        guard var s = settings.server(at: url), !s.needsKey else { return }
        s.needsKey = true
        settings = settings.putting(s)
    }
}
