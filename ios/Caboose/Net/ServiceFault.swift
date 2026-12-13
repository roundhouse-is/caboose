import Foundation

/// A reason of a known service that a person can do something about.
nonisolated enum ServiceFault: String, Sendable {
    /// The limit set for Caboose. The account behind it may still have credit.
    case limit
    case credit
    /// A limit of a plan or an account, and the service did not say which.
    case plan
    case busy
    case signedOut
    case message

    var title: String {
        switch self {
        case .limit: "Caboose reached its limit"
        case .credit: "No credit left"
        case .plan: "A limit is reached"
        case .busy: "Too many at once"
        case .signedOut: "Signed out"
        case .message: "This message was refused"
        }
    }

    private static let kept = " Your message is kept."

    /// What `service` means by an error, or the error as it was. OpenRouter names the limit that was reached in `limit_source`. Its pages give
    /// both 402 and 403 for the limit of a key, so the name counts before the number. Without a name `account` is asked.
    ///
    /// A store app may not tell people to buy somewhere else, so a line about credit says what is missing and where it is kept, and no more.
    static func explain(_ e: ServerError, _ service: Service, account: () async -> OpenRouter.Asked) async -> ServerError {
        guard e.kind == .refused else { return e }
        let n = service.name
        func fault(_ why: ServiceFault, _ message: String) -> ServerError { var f = e; f.message = message; f.service = why; return f }
        let words = e.said.trimmingCharacters(in: .whitespacesAndNewlines).prefix(300)
        let quote = words.isEmpty ? "" : " It said: \(words)" + (".!?".contains(words.last!) ? "" : ".")
        func limit(_ at: Double?) -> ServerError { fault(.limit, "\(n) stops Caboose\(at.map { " at \(Money.dollars($0))" } ?? " at the limit set there"). You can change this limit in your \(n) account, under Keys. Then try again.\(kept)") }
        func credit() -> ServerError { fault(.credit, "Your \(n) account has no credit for this.\(kept)") }

        if e.code == 401 {
            return fault(.signedOut, service == .openRouter ? "\(n) does not know this iPhone's key any more. Sign in again. Your chats are safe, and your message is kept." : "\(n) refused the key. It may have been deleted there. Paste a new one.\(kept)")
        }
        guard service == .openRouter else {
            return switch e.code {
            case 402: fault(.plan, "\(n) reports that a limit or your credit is used up.\(quote)\(kept)")
            case 429: fault(.plan, "\(n) takes no more for now. Try again later.\(quote)\(kept)")
            default: e
            }
        }
        switch e.limit?.source {
        case "openrouter_key_limit":
            if let at = e.limit?.dollars { return limit(at) }
            return limit(await account().account?.limit)
        case "openrouter_credits": return credit()
        case "openrouter_in_flight_budget": return fault(.busy, "\(n) is still counting your last requests. Try again in a moment.")
        case "openrouter_guardrail_budget", "openrouter_workspace_budget": return fault(.limit, "A budget in your \(n) account is used up. You can change it there. Then try again.\(kept)")
        default:
            if e.code == 402 { let a = await account().account; return a?.spent == true ? limit(a?.limit) : credit() }
            return e.code == 403 ? fault(.message, "\(n) or the company that runs the model did not accept this message.\(quote)") : e
        }
    }
}
