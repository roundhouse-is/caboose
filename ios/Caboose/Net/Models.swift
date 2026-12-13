import Foundation

/// What a person gives a model to do. `kind` is the kind of model in a server's list that can do it and `usual` the name taken
/// when nothing was chosen.
nonisolated enum Job: String, CaseIterable, Codable, Identifiable {
    case chat, images, hear, speak
    var id: String { rawValue }
    var kind: String { switch self { case .chat: "text"; case .images: "image_generation"; case .hear: "audio"; case .speak: "speech" } }
    var usual: String { switch self { case .chat: "auto"; case .images: "image"; case .hear: "transcribe"; case .speak: "tts" } }
    var label: String { switch self { case .chat: "Chat model"; case .images: "Image model"; case .hear: "Speech to text"; case .speak: "Text to speech" } }
    var noun: String { switch self { case .chat: "chat"; case .images: "images"; case .hear: "speech to text"; case .speak: "text to speech" } }
}

nonisolated struct ServerModel: Codable, Equatable, Identifiable {
    var id: String
    var kind = "text"
    var alias = false
    /// Usable prompt window in tokens, 0 when the server does not say.
    var window = 0
    /// Nil when the list does not say.
    var tools: Bool?
    var vision = false
    var decision = false
}

/// A server's model list, kept on the phone with the address it came from, so it never speaks for another one.
nonisolated struct ModelList: Codable, Equatable {
    var models: [ServerModel] = []
    /// False when the server gives names but not what each model does.
    var kinds = true
    var roundhouse = true
    var url = ""

    func models(for job: Job) -> [ServerModel] {
        guard kinds || job == .chat else { return [] }
        return models.filter { $0.kind == job.kind }.sorted { ($0.alias ? 0 : 1, $0.id) < ($1.alias ? 0 : 1, $1.id) }
    }

    /// Nil when the body is no model list, as when a web page answers.
    static func parse(_ body: Data, url: String = "") -> ModelList? {
        guard let root = try? JSONSerialization.jsonObject(with: body) as? [String: Any], let data = root["data"] as? [Any] else { return nil }
        let rows = data.compactMap { $0 as? [String: Any] }
        let models = rows.compactMap(model)
        if models.isEmpty && !data.isEmpty { return nil }
        return ModelList(
            models: models,
            kinds: models.isEmpty || rows.contains { $0["modality"] is String },
            roundhouse: rows.isEmpty || rows.contains { $0["roundhouse"] is [String: Any] || ($0["owned_by"] as? String ?? "").hasPrefix("roundhouse") },
            url: url)
    }

    private static func model(_ o: [String: Any]) -> ServerModel? {
        guard let id = o["id"] as? String else { return nil }
        let own = o["roundhouse"] as? [String: Any]
        let decision = (own?["caps"] as? [String: Any])?["decision"] as? Bool == true
        let params = o["supported_parameters"] as? [String]
        let sees = (o["architecture"] as? [String: Any])?["input_modalities"] as? [String] ?? []
        return ServerModel(
            id: id,
            // A decision model that states no kind is not a chat model.
            kind: o["modality"] as? String ?? (decision ? "decision" : "text"),
            alias: o["owned_by"] as? String == "roundhouse-alias",
            // A pool reports its largest member; what every member can take is context_min.
            window: own?["context_min"] as? Int ?? o["context_length"] as? Int ?? o["context_window"] as? Int ?? 0,
            // An alias that lists only encoding_format says nothing about tools: unknown, not no.
            tools: params.flatMap { $0.allSatisfy { $0 == "encoding_format" } ? nil : $0.contains("tools") },
            vision: sees.contains("image"),
            decision: decision)
    }
}

/// What the app can do with this server. The screen hides what it cannot. A list that has not loaded hides nothing.
nonisolated struct Caps: Equatable {
    var images = true, hear = true, speak = true, vision = true, tools = true
    var live: Bool { hear && speak }

    static func of(_ list: ModelList?, chatModel: String) -> Caps {
        guard let list, !list.models.isEmpty else { return Caps() }
        let chat = list.models.first { $0.id == chatModel }
        return Caps(
            images: !list.models(for: .images).isEmpty, hear: !list.models(for: .hear).isEmpty, speak: !list.models(for: .speak).isEmpty,
            vision: chat?.vision ?? false, tools: chat?.tools != false)
    }
}

/// What one turn may spend, from the window of the model. A pure function, so the same model gets the same prompt bytes.
nonisolated struct Budget: Equatable {
    enum Tier { case minimal, compact, full }
    let tier: Tier, resultChars: Int, memories: Int, maxOut: Int, rounds: Int
    /// How many tools of servers a chat may carry, and the tokens the whole tool block may take: an eighth of the window, because a server's tools can be long.
    let serverTools: Int, toolTokens: Int

    static func of(window: Int) -> Budget {
        let size = window <= 0 ? 8_192 : window, tokens = max(2_048, min(size / 8, 16_000))
        return switch size {
        case ...8_192: Budget(tier: .minimal, resultChars: 1_500, memories: 3, maxOut: 1_024, rounds: 3, serverTools: 4, toolTokens: tokens)
        case ...16_384: Budget(tier: .minimal, resultChars: 3_000, memories: 8, maxOut: 2_048, rounds: 4, serverTools: 6, toolTokens: tokens)
        case ...32_768: Budget(tier: .compact, resultChars: 6_000, memories: 20, maxOut: 4_096, rounds: 6, serverTools: 10, toolTokens: tokens)
        case ...131_072: Budget(tier: .full, resultChars: 12_000, memories: 40, maxOut: 8_192, rounds: 6, serverTools: 30, toolTokens: tokens)
        default: Budget(tier: .full, resultChars: 16_000, memories: 40, maxOut: 16_384, rounds: 6, serverTools: 30, toolTokens: tokens)
        }
    }
}
