import Foundation

/// Retention and training facts, proxy/IP state, and ephemeral headers for #483.
/// Terms lines reflect what Caboose knows and mark unverified entries explicitly.
nonisolated enum TrainingPolicy: String, Codable, Equatable, Sendable {
    case unknown
    case mayTrain
    case noTraining
    case userControlled
}

/// Privacy facts shown for a search provider in temporary chat.
nonisolated struct SearchPrivacyFact: Equatable, Sendable {
    var kind: SearchKind
    var label: String
    var recommended: Bool
    var retentionLine: String
    var training: TrainingPolicy
    var supportsEphemeralHeaders: Bool
    /// False until each provider's current retention/training/header policy is verified directly.
    var termsVerified: Bool

    static func fact(for kind: SearchKind) -> SearchPrivacyFact {
        switch kind {
        case .searxng:
            SearchPrivacyFact(
                kind: .searxng,
                label: "Own SearXNG",
                recommended: true,
                retentionLine: "Runs on your server. No provider training. Check your server logs.",
                training: .userControlled,
                supportsEphemeralHeaders: true,
                termsVerified: true
            )
        case .mojeek:
            SearchPrivacyFact(
                kind: .mojeek,
                label: kind.label,
                recommended: false,
                retentionLine: "Mojeek says no training; keeps queries up to 90 days for faults. Verify terms.",
                training: .noTraining,
                supportsEphemeralHeaders: true,
                termsVerified: false
            )
        case .brave:
            SearchPrivacyFact(
                kind: .brave,
                label: kind.label,
                recommended: false,
                retentionLine: "Brave keeps searches up to 90 days under its terms. Verify before use.",
                training: .unknown,
                supportsEphemeralHeaders: true,
                termsVerified: false
            )
        case .kagi:
            SearchPrivacyFact(
                kind: .kagi,
                label: kind.label,
                recommended: false,
                retentionLine: "Kagi bills searches to your account. Verify current retention terms.",
                training: .unknown,
                supportsEphemeralHeaders: true,
                termsVerified: false
            )
        case .staan:
            SearchPrivacyFact(
                kind: .staan,
                label: kind.label,
                recommended: false,
                retentionLine: "Staan bills searches to your account. Verify current retention terms.",
                training: .unknown,
                supportsEphemeralHeaders: true,
                termsVerified: false
            )
        case .parallel, .tavily, .exa:
            SearchPrivacyFact(
                kind: kind,
                label: kind.label,
                recommended: false,
                retentionLine: "\(kind.label) may keep queries and train on them. Verify current terms.",
                training: .mayTrain,
                supportsEphemeralHeaders: false,
                termsVerified: false
            )
        case .firecrawl:
            SearchPrivacyFact(
                kind: .firecrawl,
                label: kind.label,
                recommended: false,
                retentionLine: "Firecrawl keeps queries until deletion is asked. Verify current terms.",
                training: .unknown,
                supportsEphemeralHeaders: false,
                termsVerified: false
            )
        case .duckduckgo:
            SearchPrivacyFact(
                kind: .duckduckgo,
                label: kind.label,
                recommended: false,
                retentionLine: "Fallback search. Retention depends on DuckDuckGo terms. Verify before use.",
                training: .unknown,
                supportsEphemeralHeaders: false,
                termsVerified: false
            )
        case .wikipedia:
            SearchPrivacyFact(
                kind: .wikipedia,
                label: kind.label,
                recommended: false,
                retentionLine: "Wikimedia does not keep searches as a search company. Verify terms.",
                training: .noTraining,
                supportsEphemeralHeaders: false,
                termsVerified: false
            )
        case .builtIn:
            SearchPrivacyFact(
                kind: .builtIn,
                label: "Built in",
                recommended: false,
                retentionLine: "Uses free search services in order. Retention and training depend on each provider.",
                training: .mayTrain,
                supportsEphemeralHeaders: false,
                termsVerified: false
            )
        }
    }

    /// Recommended provider list for the temporary chat search card, with own SearXNG first.
    static var recommendedChoices: [SearchPrivacyFact] {
        [SearchKind.searxng, .mojeek, .kagi, .brave, .staan].map(fact(for:))
    }
}

/// Retention and network facts for the selected AI model server.
nonisolated struct ServerPrivacyFact: Equatable, Sendable {
    var serverName: String
    var host: String
    var serviceId: String?
    var isLocalNetwork: Bool
    var retentionSummary: String
    var supportsEphemeralHeaders: Bool

    static func of(server: ModelServer, roundhouse: Bool = false) -> ServerPrivacyFact {
        let host = server.url.isEmpty ? "" : Address.host(server.url)
        let service = server.service
        let local = isLocalHost(host)
        let name = server.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? (service?.name ?? host)
            : server.name
        let retention: String
        if let service, let data = service.plan?.data, !data.isEmpty {
            retention = data.joined(separator: " ")
        } else if local {
            retention = "On your network. Retention is set by your server."
        } else {
            retention = "Retention and training are set by this server."
        }
        return ServerPrivacyFact(
            serverName: name,
            host: host,
            serviceId: service?.id,
            isLocalNetwork: local,
            retentionSummary: retention,
            supportsEphemeralHeaders: roundhouse && service == nil
        )
    }

    static func isLocalHost(_ rawHost: String) -> Bool {
        let h = rawHost.lowercased().trimmingCharacters(in: CharacterSet(charactersIn: "[]"))
        if h.isEmpty { return false }
        if h == "localhost" || h == "::1" || h.hasSuffix(".local") || h.hasSuffix(".lan") || h.hasSuffix(".home.arpa") {
            return true
        }
        let parts = h.split(separator: ".").compactMap { Int($0) }
        guard parts.count == 4, parts.allSatisfy({ (0...255).contains($0) }) else { return false }
        if parts[0] == 127 || parts[0] == 10 { return true }
        if parts[0] == 192 && parts[1] == 168 { return true }
        if parts[0] == 172 && (16...31).contains(parts[1]) { return true }
        return false
    }
}

/// Honest state for optional proxy or relay support. Caboose ships no relay server.
nonisolated struct ProxyStatus: Equatable, Sendable {
    var configured: Bool
    var available: Bool
    var label: String
    var ipNote: String
    var ephemeralHeadersNote: String

    static let none = ProxyStatus(
        configured: false,
        available: false,
        label: "None",
        ipNote: "Your IP address is visible without a proxy.",
        ephemeralHeadersNote: "No-log headers are sent when supported, but they do not hide your IP."
    )
}

/// Compact network and provider summary passed to the Wave-2 search provider card and Privacy sheet.
nonisolated struct NetworkPrivacyCard: Equatable, Sendable {
    var webSearchOn: Bool
    var search: SearchPrivacyFact
    var server: ServerPrivacyFact
    var readerFallbacksOn: Bool
    var readersSummary: String
    var freeReadersNote: String
    var proxy: ProxyStatus
    var recommendedSearch: SearchPrivacyFact
    var ephemeralHeadersEnabled: Bool

    static func build(
        webSearchOn: Bool,
        searchKind: SearchKind,
        server: ModelServer,
        roundhouse: Bool,
        readerFallbacksOn: Bool,
        ephemeralHeadersEnabled: Bool,
        proxy: ProxyStatus = .none
    ) -> NetworkPrivacyCard {
        NetworkPrivacyCard(
            webSearchOn: webSearchOn,
            search: SearchPrivacyFact.fact(for: searchKind),
            server: ServerPrivacyFact.of(server: server, roundhouse: roundhouse),
            readerFallbacksOn: readerFallbacksOn,
            readersSummary: readerFallbacksOn ? "Free page readers: On." : "Free page readers: Off.",
            freeReadersNote: "Parallel, Firecrawl, Exa. Keep off to limit who sees URLs.",
            proxy: proxy,
            recommendedSearch: SearchPrivacyFact.fact(for: .searxng),
            ephemeralHeadersEnabled: ephemeralHeadersEnabled
        )
    }
}

/// Ephemeral and no-log request headers sent only when requested (temporary chat or Private mode).
/// Ordinary chats stay byte-identical unless Private mode is turned on.
/// These headers signal intent only and never hide the phone's IP address.
nonisolated enum EphemeralHeaders {
    static let dnt = "DNT"
    static let gpc = "Sec-GPC"
    static let cacheControl = "Cache-Control"
    static let pragma = "Pragma"
    static let roundhouseEphemeral = "x-roundhouse-ephemeral"

    static func headerMap(roundhouse: Bool) -> [String: String] {
        var headers: [String: String] = [
            dnt: "1",
            gpc: "1",
            cacheControl: "no-store",
            pragma: "no-cache",
        ]
        if roundhouse {
            headers[roundhouseEphemeral] = "1"
        }
        return headers
    }

    static func apply(to request: inout URLRequest, roundhouse: Bool = false) {
        for (k, v) in headerMap(roundhouse: roundhouse) {
            request.setValue(v, forHTTPHeaderField: k)
        }
    }
}
