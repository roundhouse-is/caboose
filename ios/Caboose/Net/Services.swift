import Foundation

/// What a person is told before a key is made, and where that is.
nonisolated struct KeyPlan: Sendable {
    /// How it is paid and where it stops.
    let cost: [String]
    /// Who gets the messages, in the service's own terms.
    let data: [String]
    /// How to get to the keys from the front page of `site`.
    let site: String, way: String
    /// The page itself. Nil for one that also sells credit: the app names that place in words and has no link to it,
    /// see docs/reference/app-store-policy.md.
    var page: URL?
}

/// A service whose address Caboose knows, so that nobody has to type it. A server is one of these when its address says so, however it was
/// added. Its models, what they can do and their prices come from the service. `auto` is the one name kept here: the service's own word for
/// "pick one for me".
nonisolated struct Service: Identifiable, Equatable, Sendable {
    let id: String, name: String
    let real: String
    /// Where it differs from the usual places.
    var paths: [Job: String] = [:]
    var list = "/v1/models"
    /// Where it says what each model that draws has to be given.
    var pictures: String?
    /// Where it changes a picture.
    var edits = "/v1/images/edits"
    var auto = ""
    /// The jobs whose place its documentation gives.
    var jobs = Set(Job.kinds)
    /// Its list answers without a key, so it does not show whether a key is good.
    var openList = false
    var plan: KeyPlan?
    /// A page that says whether a key is good, and answers 403 to a key without the plan. Nil where `openList` needs another way.
    var usage: String?
    /// The header in which it wants one stable id per chat, sent on every request. Without it the service refuses before it reads the key.
    var session: String?
    /// It answers 403 for a model that only its own app may use, so a 403 to a chat closes that model and says nothing about the key.
    var closes = false
    /// Where a model answers that it serves only in the Responses format.
    var responses: String?

    static func == (a: Service, b: Service) -> Bool { a.id == b.id }

    /// A stand-in for all of them, in tests and debug builds.
    @TaskLocal static var base = usualBase
    private static var usualBase: String {
        #if DEBUG
        ProcessInfo.processInfo.environment["CABOOSE_SERVICES"] ?? ""
        #else
        ""
        #endif
    }

    /// The address of the server, without `/v1`.
    var api: String { Self.base.isEmpty ? real : "\(Self.base)/\(id)" }

    var usualChat: String? { auto.isEmpty ? nil : auto }

    static func at(_ url: String) -> Service? {
        if ChatGpt.owns(url) { return chatGpt }
        guard let u = Address.clean(url)?.url.lowercased() else { return nil }
        return all.first { $0.api.lowercased() == u }
    }
    static func of(_ id: String) -> Service? { all.first { $0.id == id } }
    static let all = [openRouter] + plans

    static let openRouter = Service(
        id: "openrouter", name: "OpenRouter", real: "https://openrouter.ai/api", paths: [.images: "/v1/images"],
        // Without the question the list leaves out every model that does not write text.
        list: "/v1/models?output_modalities=all", pictures: "/v1/images/models", edits: "/v1/images", auto: "openrouter/auto", openList: true, plan: KeyPlan(
            cost: ["You pay OpenRouter for what you use. Caboose takes nothing.", "One message can take several requests. Caboose shows what an answer cost when OpenRouter says so."],
            data: ["Your messages, photos and what Caboose looks up for you go to OpenRouter and to the company that runs the model.", "Settings in your OpenRouter account decide whether these companies may learn from them."],
            site: "openrouter.ai", way: "Keys"))

    /// A ChatGPT plan. A server is this one because somebody signed in, never because of its address: that is also the address of who pays
    /// OpenAI with a key.
    static let chatGpt = Service(id: "chatgpt", name: ChatGpt.plan, real: "https://api.openai.com", paths: [.chat: ResponsesBody.path], jobs: [.chat])

    /// Plans people already pay for, reached with a key, in the order they are shown.
    static let plans = [
        Service(id: "mammouth", name: "Mammouth", real: "https://api.mammouth.ai", auto: "mammouth-recommended", jobs: [.chat, .images], plan: KeyPlan(
            cost: ["A Mammouth plan includes a small credit for other apps each month. It is separate from what you can use in the Mammouth app.",
                   "Caboose can send several requests for one message, so the credit can run out. There is also a limit for every three hours. When you reach it, wait until they are over.",
                   "You can set a monthly limit where you make the key."],
            data: ["Your messages go to Mammouth in France, and from there to the company that runs the model.", "Mammouth says nobody trains on them, and that these companies keep them for 30 days at most."],
            site: "mammouth.ai", way: "Settings, then API")),
        Service(id: "opencode-go", name: "OpenCode Go", real: "https://opencode.ai/inference/go", paths: [.chat: "/openai/v1/chat/completions"], jobs: [.chat], openList: true, plan: KeyPlan(
            cost: ["OpenCode Go is a monthly plan for open models, from 10 dollars.",
                   "It has a limit for every five hours, every week and every month. Caboose can send several requests for one message. When you reach a limit, wait, or turn on Use balance at OpenCode."],
            data: ["Your messages go to OpenCode, and from there to the company that runs the model, in Europe or the US.",
                   "Depending on the model, they are kept from 0 to 55 days. By default no model may train on them."],
            site: "opencode.ai", way: "Console, then Account, then Personal API keys, in the workspace that has Go"),
            usage: "/v1/usage", session: "x-opencode-session", closes: true, responses: "/openai/v1/responses"),
        Service(id: "mistral", name: "Mistral", real: "https://api.mistral.ai", jobs: [.chat, .hear, .speak], plan: KeyPlan(
            cost: ["You need a Mistral account with API access. The Pro and Team plans include a monthly allowance.", "You can set a spending limit in Mistral's admin pages."],
            data: ["Your messages go to Mistral. Whether it may learn from them depends on a switch in your Mistral account."],
            site: "console.mistral.ai", way: "API Keys", page: URL(string: "https://console.mistral.ai/api-keys"))),
        Service(id: "gemini", name: "Gemini", real: "https://generativelanguage.googleapis.com", paths: [.chat: "/v1beta/openai/chat/completions", .images: "/v1beta/openai/images/generations"],
                list: "/v1beta/openai/models", jobs: [.chat, .images], plan: KeyPlan(
            cost: ["A key from Google AI Studio works for free up to a limit. After that you pay for what you use.", "Google AI Pro and Ultra include a monthly credit, which you claim in AI Studio."],
            data: ["Your messages go to Google.", "With free use, people at Google may read them and Google may learn from them, except in the European Economic Area, Switzerland and the United Kingdom. With paid use they do not."],
            site: "aistudio.google.com", way: "Get API key", page: URL(string: "https://aistudio.google.com/apikey"))),
        Service(id: "ollama", name: "Ollama Cloud", real: "https://ollama.com", jobs: [.chat], openList: true, plan: KeyPlan(
            cost: ["Uses your Ollama account. The Pro and Max plans include more use.", "This is for Ollama's own servers. For Ollama on your computer, go back and choose your own computer."],
            data: ["Your messages go to Ollama. It says it does not store them or train on them."],
            site: "ollama.com", way: "Settings, then Keys", page: URL(string: "https://ollama.com/settings/keys"))),
    ]
}

/// The sign-in of OpenRouter and what it says about a key.
nonisolated enum OpenRouter {
    /// Spending limits to choose from, in dollars.
    static let limits = [5, 10, 25], limit = 10
    /// The page a person sees.
    private static var door: String { Service.base.isEmpty ? "https://openrouter.ai/auth" : "\(Service.base)/auth" }

    /// The page to sign in on. Without a `callback` it ends with a code to copy, and then it returns no state.
    static func page(challenge: String, limit: Int, callback: String?, state: String) -> URL {
        var c = URLComponents(string: door)!
        c.queryItems = (callback.map { [URLQueryItem(name: "callback_url", value: $0), URLQueryItem(name: "state", value: state)] } ?? [])
            + [URLQueryItem(name: "code_challenge", value: challenge), URLQueryItem(name: "code_challenge_method", value: "S256"), URLQueryItem(name: "key_label", value: "Caboose"), URLQueryItem(name: "limit", value: String(limit))]
        return c.url!
    }

    enum Reply: Equatable { case code(String), denied, stranger
        /// What the browser came back with. Only an answer with our `state` is used, and OpenRouter sends none when the person says no.
        static func of(_ url: URL, state: String) -> Reply {
            let q = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems ?? []
            func value(_ k: String) -> String { q.first { $0.name == k }?.value ?? "" }
            if value("code").isEmpty { return .denied }
            return !state.isEmpty && value("state") == state ? .code(value("code")) : .stranger
        }
    }

    /// The code in what a person pasted: the code alone, or the whole address the browser ended on. Nil when it holds none.
    static func pasted(_ text: String) -> String? {
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        let code = t.contains("://") ? URLComponents(string: t)?.queryItems?.first { $0.name == "code" }?.value ?? "" : t
        return (8...512).contains(code.count) && !code.contains(where: \.isWhitespace) ? code : nil
    }

    private static let http: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.httpCookieStorage = nil; c.timeoutIntervalForRequest = 30; c.timeoutIntervalForResource = 30
        return URLSession(configuration: c)
    }()

    /// Trades the code for a key of the person's own account.
    static func key(_ api: String, code: String, verifier: String) async throws -> String {
        var r = URLRequest(url: URL(string: "\(api)/v1/auth/keys")!)
        r.httpMethod = "POST"; r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        r.httpBody = Data(JSON.obj(("code", .string(code)), ("code_verifier", .string(verifier)), ("code_challenge_method", .string("S256"))).encoded.utf8)
        let data: Data, status: Int
        do {
            let (d, resp) = try await http.data(for: r)
            data = d; status = (resp as? HTTPURLResponse)?.statusCode ?? 0
        } catch { throw OAuthFault("Cannot reach OpenRouter. Check the connection and start again.", .network) }
        if (400..<500).contains(status) { throw OAuthFault("OpenRouter did not take the code. It works once and for ten minutes. Start again.", .grant) }
        guard (200..<300).contains(status) else { throw OAuthFault("OpenRouter has a fault (\(status)). Try again in a moment.", .network) }
        guard let k = JSON.parse(String(decoding: data, as: UTF8.self))?["key"]?.text, !k.isEmpty else { throw OAuthFault("OpenRouter sent no key. Start again.") }
        return k
    }

    /// What OpenRouter says about the key of this app, in dollars. `limit` and `left` are nil when there is no limit.
    struct Account: Equatable, Sendable {
        var limit: Double?, left: Double?
        /// Credit was never bought, so only the free allowance is there.
        var free = false
        var spent: Bool { left.map { $0 <= 0 } ?? false }
    }
    /// The answer for one key. `account` is nil when the service could not say, which is no sign that the key is bad.
    struct Asked: Equatable, Sendable { var signedOut = false, account: Account? }

    static func account(_ api: String, key: String) async -> Asked {
        guard ServerKey.fits(key) else { return Asked() }
        var r = URLRequest(url: URL(string: "\(api)/v1/key")!)
        r.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization")
        guard let (data, resp) = try? await http.data(for: r), let status = (resp as? HTTPURLResponse)?.statusCode else { return Asked() }
        guard (200..<300).contains(status), let d = JSON.parse(String(decoding: data, as: UTF8.self))?["data"], d.fields != nil else { return Asked(signedOut: status == 401) }
        return Asked(account: Account(limit: d["limit"]?.amount, left: d["limit_remaining"]?.amount, free: d["is_free_tier"]?.flag == true))
    }
}

nonisolated enum Money {
    /// "$10", "$8.40".
    static func dollars(_ v: Double) -> String { v == v.rounded() ? "$\(Int(v))" : "$" + String(format: "%.2f", locale: Locale(identifier: "en_US_POSIX"), v) }
    /// What an answer cost: "$0.0021", "$0.04", "$1.20".
    static func cost(_ v: Double) -> String {
        guard v >= 0.0001 else { return "less than $0.0001" }
        return "$" + String(format: v >= 0.01 ? "%.2f" : "%.4f", locale: Locale(identifier: "en_US_POSIX"), v)
    }
}
