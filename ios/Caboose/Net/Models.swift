import Foundation

/// What a person gives a model to do. `kind` is the kind of model in a server's list that can do it and `usual` the name taken
/// when nothing was chosen.
nonisolated enum Job: String, CaseIterable, Codable, Identifiable {
    case chat, images, hear, speak
    var id: String { rawValue }
    var kind: String { switch self { case .chat: "text"; case .images: "image_generation"; case .hear: "audio"; case .speak: "speech" } }
    var usual: String { switch self { case .chat: "auto"; case .images: "image"; case .hear: "transcribe"; case .speak: "tts" } }
    var label: String { switch self { case .chat: "Chat model"; case .images: "Image model"; case .hear: "Speech to text"; case .speak: "Text to speech" } }
    /// Where a server has it, and where OpenRouter keeps its pictures.
    var paths: [String] { switch self { case .chat: ["/v1/chat/completions"]; case .images: ["/v1/images/generations", "/v1/images"]; case .hear: ["/v1/audio/transcriptions"]; case .speak: ["/v1/audio/speech"] } }
    var noun: String { switch self { case .chat: "chat"; case .images: "images"; case .hear: "speech to text"; case .speak: "text to speech" } }
}

/// What the app can do with this server. The screen hides what it cannot. A list that has not loaded hides nothing.
nonisolated struct Caps: Equatable {
    var images = true, hear = true, speak = true, vision = true, tools = true
    /// False while nobody has said whether the chat model reads photos.
    var visionKnown = false
    var live: Bool { hear && speak }

    static func of(_ list: ModelList?, chatModel: String, service: Service? = nil) -> Caps {
        guard let list, !list.models.isEmpty else {
            // A known service is asked only for what its documentation has a place for, also before its list has come.
            let jobs = service?.jobs ?? Set(Job.allCases)
            return Caps(images: jobs.contains(.images), hear: jobs.contains(.hear), speak: jobs.contains(.speak))
        }
        let chat = list.models.first { $0.id == chatModel }
        return Caps(
            images: !list.models(for: .images).isEmpty, hear: !list.models(for: .hear).isEmpty, speak: !list.models(for: .speak).isEmpty,
            vision: chat?.vision != false, tools: chat?.tools != false, visionKnown: chat?.vision != nil)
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
