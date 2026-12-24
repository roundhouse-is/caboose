import UIKit

/// Signing in at OpenRouter: the system's browser sheet, the way back, the key and its list of models.
@Observable final class ModelSignIn {
    enum State: Equatable {
        case idle, waiting, working, done
        /// The page showed a code, which the person brings back by hand.
        case code
        case failed(title: String, line: String)
    }
    private(set) var state = State.idle
    private(set) var account: OpenRouter.Account?
    private var verifier = ""
    private let keep: (Reached) throws -> Void
    /// `keep` takes the key. Without one it is the server that chats run on.
    init(_ app: AppModel, keep: ((Reached) throws -> Void)? = nil) { self.keep = keep ?? { try app.connect($0) } }

    /// `browser` shows the page and gives back the address it ended on. With `byHand` the page ends with a code to copy and the person closes it.
    func begin(limit: Int, byHand: Bool = false, browser: (URL) async throws -> URL) async {
        guard state != .waiting, state != .working else { return }
        state = .waiting; verifier = PKCE.word()
        let secret = PKCE.word(24), way = byHand ? nil : await Loopback.open()
        let woken = NotificationCenter.default.addObserver(forName: UIApplication.willEnterForegroundNotification, object: nil, queue: .main) { _ in Task { await way?.reopen() } }
        defer { NotificationCenter.default.removeObserver(woken); way?.close() }
        let back: URL
        do { back = try await browser(OpenRouter.page(challenge: PKCE.challenge(verifier), limit: limit, callback: way?.callback, state: secret)) } catch {
            // Closing the sheet is how a page without a way back ends.
            state = way == nil ? .code : Self.no
            return
        }
        switch OpenRouter.Reply.of(back, state: secret) {
        case .code(let c): await finish(c)
        case .denied: state = Self.no
        case .stranger: state = .failed(title: "Not signed in", line: "The answer did not belong to this sign-in. Try again.")
        }
    }
    private static let no = State.failed(title: "Not signed in", line: "Nothing was changed.")

    /// False when the text holds no code.
    func paste(_ text: String) async -> Bool {
        guard state == .code, let c = OpenRouter.pasted(text) else { return false }
        await finish(c)
        return true
    }
    func cancel() { state = .idle; verifier = "" }

    private func finish(_ code: String) async {
        state = .working
        defer { verifier = "" }
        let s = Service.openRouter
        do {
            let key = try await OpenRouter.key(s.api, code: code, verifier: verifier)
            account = await OpenRouter.account(s.api, key: key).account
            var list: ModelList?
            // The key is good, so a list that does not come now is fetched later.
            if case .listed(let l) = await Server(url: s.api, key: key).look() { list = l }
            try keep(Reached(url: s.api, key: key, list: list, chat: nil))
            state = .done
        } catch { state = .failed(title: "Not signed in", line: error.told("Something went wrong. Try again.")) }
    }
}

/// What somebody copied from a message or a terminal, taken apart: the address and the key, either may be missing.
nonisolated struct Pasted: Equatable {
    var url = "", key = ""
    static func of(_ text: String) -> Pasted {
        let ends = CharacterSet(charactersIn: ",;\"'<>()`")
        let words = text.split(whereSeparator: \.isWhitespace).map { ServerKey.clean(String($0)).trimmingCharacters(in: ends) }.filter { !$0.isEmpty }
        let key = words.first { $0.hasPrefix("rh_") && $0.count > 10 } ?? ""
        if let url = words.first(where: { $0.lowercased().hasPrefix("http://") || $0.lowercased().hasPrefix("https://") }) { return Pasted(url: url, key: key) }
        if words.count == 1, key.isEmpty, words[0].count < 100, words[0].contains(where: { ".:".contains($0) }), Address.clean(words[0]) != nil { return Pasted(url: words[0]) }
        return Pasted(key: key)
    }
    /// One word of the length keys have, and not an address.
    static func looksLikeKey(_ t: String) -> Bool { (16...512).contains(t.count) && !t.contains(where: \.isWhitespace) && !t.contains("://") }
}
