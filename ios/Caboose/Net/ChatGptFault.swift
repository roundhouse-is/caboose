import Foundation

/// What ChatGPT means by an error: https://developers.openai.com/siwc/token-sharing-open-source/errors-and-recovery.md. The code counts
/// before the number. A body without one, such as `{"detail": ...}`, comes before a request was let in, and there only the number counts.
nonisolated enum ChatGptFault {
    private static let own = "subscription_sharing_", kept = ServiceFault.kept
    private static func fault(_ why: ServiceFault, _ message: String, _ code: Int, _ said: String = "") -> ServerError { ServerError(kind: .refused, code: code, message: message, said: said, service: why) }

    static let signedOut = fault(.signedOut, "Sign in to ChatGPT again. Your chats are safe.\(kept)", 401)
    static let planOff = fault(.planOff, "You are signed in, but Caboose may not use your plan yet. Continue with ChatGPT and allow it there, or use another server.\(kept)", 403)
    static let shut = fault(.later, KeyShut.words("sign-in for ChatGPT") + kept, 503)
    static func later(_ code: Int, _ said: String = "") -> ServerError { fault(.later, "You are still signed in. Try again in a moment.\(kept)", code, said) }

    /// `status` is 0 for an error inside an answer that had begun. `request` is the id under which OpenAI can find it.
    static func of(_ status: Int, _ error: JSON?, said: String, request: String? = nil) -> ServerError {
        let code = error?["code"]?.text ?? "", param = error?["param"]?.text ?? ""
        let words = said.trimmingCharacters(in: .whitespacesAndNewlines), plain = words.isEmpty || words.hasPrefix("{") || words.hasPrefix("<") ? "" : String(words.prefix(300))
        let quote = plain.isEmpty ? "" : " It said: \(plain)" + (".!?".contains(plain.last!) ? "" : ".")
        let id = request.flatMap { $0.isBlank || $0.count >= 80 ? nil : " Request: \($0)." } ?? ""
        func no(_ why: ServiceFault, _ message: String) -> ServerError { fault(why, message, status > 0 ? status : why == .usage || why == .busy ? 429 : 403, said) }
        func refused(_ message: String) -> ServerError { no(.refused, "\(message)\(quote)\(id)\(kept)") }
        switch code {
        case own + "usage_limit_exceeded": return no(.usage, "This can be the limit of your plan, or the one that is set for Caboose. ChatGPT shows which it is. Caboose does not know when it starts again.\(kept)")
        case own + "user_not_eligible": return no(.notCovered, "ChatGPT does not allow this account or workspace to be used in other apps. OpenAI names the Plus and Pro plans for it.\(kept)")
        case own + "usage_unavailable", own + "user_unavailable": return later(503, said)
        case own + "unsupported_capability":
            // The part is named by its place in the request or by its kind.
            let photo = "\(param) \(said)".lowercased().contains("image")
            return ServerError(kind: .refused, code: 400, message: param == "model" ? noModel : "ChatGPT does not take a part of this message\(param.isBlank ? "" : " (\(param))").\(quote)\(id)", said: photo ? "image input is not supported: \(said)" : said)
        case "model_not_found": return ServerError(kind: .refused, code: 404, message: noModel, said: said)
        case own + "invalid_user": return unknown()
        case _ where code.hasPrefix(own) || code.hasPrefix("chatpass_v2_"): return refused("ChatGPT did not allow this request. Trying again does not help. A newer version of Caboose may.")
        case _ where status == 401: return unknown()
        case _ where status == 403: return refused("ChatGPT does not allow this here.")
        case _ where status == 503: return later(503, said)
        case _ where code == "rate_limit_exceeded" || status == 429: return no(.busy, "ChatGPT takes no more for a moment. Try again soon.\(kept)")
        default: return ServerError(kind: .refused, code: codes[code] ?? status, message: plain.isEmpty ? status > 0 ? "ChatGPT error \(status)" : "ChatGPT reported an error." : plain, said: said)
        }
        func unknown() -> ServerError { refused("ChatGPT could not check your account. Try again in a moment. If it stays like this, sign out in Settings and sign in again.") }
    }
    private static let noModel = "Your ChatGPT account does not have this model now. Pick another one in Settings, Models."
    /// The number that an error inside an answer would have had.
    private static let codes = ["context_length_exceeded": 400, "invalid_prompt": 400, "server_error": 500]
}
