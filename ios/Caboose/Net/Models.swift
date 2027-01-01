import Foundation

/// What a person gives a model to do. `kind` is the kind of model in a server's list that can do it and `usual` the name taken
/// when nothing was chosen. Nobody is asked for a second opinion until a person has chosen a model for it.
nonisolated enum Job: String, CaseIterable, Codable, Identifiable {
    case chat, second, research, images, hear, speak, live
    /// What a server can have. A second opinion and research are other chats; live voice uses realtime models only.
    static let kinds = allCases.filter { $0 != .second && $0 != .research && $0 != .live }
    var id: String { rawValue }
    var kind: String { switch self { case .chat, .second, .research, .live: "text"; case .images: "image_generation"; case .hear: "audio"; case .speak: "speech" } }
    var usual: String { switch self { case .chat: "auto"; case .second, .research, .live: ""; case .images: "image"; case .hear: "transcribe"; case .speak: "tts" } }
    var label: String { switch self { case .chat: "Chat model"; case .second: "Second opinion"; case .research: "Research model"; case .images: "Image model"; case .hear: "Speech to text"; case .speak: "Text to speech"; case .live: "Live voice" } }
    /// Where a server has it, and where OpenRouter keeps its pictures.
    var paths: [String] { switch self { case .chat, .second, .research, .live: ["/v1/chat/completions"]; case .images: ["/v1/images/generations", "/v1/images"]; case .hear: ["/v1/audio/transcriptions"]; case .speak: ["/v1/audio/speech"] } }
    /// Nobody has said which model does this, and the app does not guess.
    var unnamed: ToolFault { ToolFault("No model for \(noun) is chosen. Choose one in Settings, \(label).") }
    var noun: String { switch self { case .chat: "chat"; case .second: "second opinions"; case .research: "research"; case .images: "images"; case .hear: "speech to text"; case .speak: "text to speech"; case .live: "live voice" } }
}

/// What the app can do with this server. The screen hides what it cannot. A list that has not loaded hides nothing.
nonisolated struct Caps: Equatable {
    var images = true, hear = true, speak = true, vision = true, tools = true
    /// The chat model takes tools through the interface. Without, `tools` says whether it gets them in words, see `ToolProtocol`.
    var native = true
    /// The server holds the calls of the chat model to their schema, see `StrictTools`.
    var strict = false
    /// False while nobody has said whether the chat model reads photos.
    var visionKnown = false
    /// The iPhone has a voice of its own.
    var phone = false
    /// Whether the iPhone can listen by itself. `hear` is the server.
    var ear = EarCan.no
    /// The iPhone has its own speech recognizer where Parakeet cannot fit.
    var system = false
    /// Somebody can read aloud.
    var aloud: Bool { speak || phone }
    /// Somebody can listen, or can after a download.
    var listens: Bool { hear || ear != .no || system }
    /// The lists of the servers that speak and listen have loaded. Before that nothing is known to be missing.
    var voiceKnown = false
    /// Voice in Settings is there when the server or the iPhone can speak or listen.
    var voicePage: Bool { !voiceKnown || aloud || listens }
    /// The chat server has a model that hears and speaks itself, see `Realtime`.
    var realtime = false
    var live: Bool { loop || realtime }
    /// Live can run as a loop of hearing, answering and speaking.
    var loop: Bool { listens && aloud }
    /// Nobody listens yet, and the iPhone can after a download.
    var earToLoad: Bool { !hear && ear == .load }
    /// The server has a model that can call tools: web_fetch, delegate and research need one.
    var research = true

    /// Whether the tool called `name` can work with this server and phone.
    func offers(_ name: String) -> Bool {
        switch name {
        case "image_generate": images
        case Clip.name: speak
        case ReadOut.name: aloud
        case "web_fetch", "delegate", Research.name, WatchTool.name: research
        case "browser_open", "browser_read", "browser_click", "browser_type": research
        default: true
        }
    }

    static func of(_ list: ModelList?, chatModel: String, service: Service? = nil) -> Caps {
        guard let list, !list.models.isEmpty else {
            // A known service is asked only for what its documentation has a place for, also before its list has come.
            let jobs = service?.jobs ?? Set(Job.kinds)
            return Caps(images: jobs.contains(.images), hear: jobs.contains(.hear), speak: jobs.contains(.speak))
        }
        let chat = list.models.first { $0.id == chatModel }
        let check = list.check(chatModel)
        let toolCheck = check.flatMap { $0.toolsKnown ? $0 : nil }
        let photoCheck = check.flatMap { $0.photoKnown ? $0 : nil }
        let mayTool = list.models(for: .chat).contains { m in
            if let c = list.check(m.id), c.toolsKnown { return c.toolsWork }
            return m.tools != false
        }
        return Caps(
            images: !list.models(for: .images).isEmpty, hear: !list.models(for: .hear).isEmpty, speak: !list.models(for: .speak).isEmpty,
            vision: photoCheck.map(\.vision) ?? (chat?.vision != false), tools: toolCheck?.toolsWork ?? true,
            native: toolCheck.map { $0.tools == ModelCheck.yes } ?? (chat?.tools != false),
            strict: chat?.strict == true, visionKnown: photoCheck != nil || chat?.vision != nil,
            research: mayTool)
    }
}

/// What one turn may spend, from the window of the model. A pure function, so the same model gets the same prompt bytes.
nonisolated struct Budget: Equatable {
    enum Tier { case minimal, compact, full }
    let tier: Tier, resultChars: Int, memories: Int, maxOut: Int, rounds: Int
    /// How many tools of servers a chat may carry, and the tokens the whole tool block may take: an eighth of the window, because a server's tools can be long.
    /// The same as on Android, with no floor: a small window has room for a small block, see `ToolShape`.
    var serverTools: Int, toolTokens: Int
    /// How many messages stay as they are when a chat is summed up, and the words of the summary.
    let keepLast: Int, summaryWords: Int
    /// Whether the chat starts with every built-in tool. False when tool support is unknown or unrestrained.
    var allBuiltIn = true
    /// True when an unrestrained model with a decision model starts with no tools until `Sensor` adds them.
    var emptyBase = false
    /// The window this was made for, and the tokens at which a chat is full and summed up: 70 percent of it. In a very large one, and where a
    /// model reads slowly, it comes earlier, see `ReadSpeed`.
    var window = 8_192, full = 0
    /// Tokens a request may take: 85 percent of the window, and never so much that the answer has no room.
    var hard: Int { Self.hardLimit(window, maxOut) }
    /// A server that states its raw window counts the answer in it, so the prompt leaves `maxOut` free.
    static func hardLimit(_ window: Int, _ maxOut: Int) -> Int { min(window * 85 / 100, window - maxOut) }
    /// The tokens a model may think before a short answer.
    private static let thought = 4_096
    /// The limit to send for an answer of at most `words` tokens. A model that thinks first spends the same limit on that, and nothing says
    /// beforehand that it does, so every model gets the room on top. One that does not think stops by itself. Both together take at most half of a `window`,
    /// so that what is asked still fits. A `window` of 0 is not known.
    static func roomy(_ words: Int, window: Int) -> Int { window > 0 ? max(words, min(words + min(thought, window / 8), window / 2)) : words + thought }
    /// Before a message goes out: the turn would fill the window.
    func overflows(_ size: Int) -> Bool { size > hard }
    /// Tokens that the files of one message may take whole, and that what tools said may take in a chat. It does not grow with `full`: the
    /// words of people are to have the rest, and a file can still be read page by page.
    var part: Int {
        let most = switch window { case ...8_192: 1_400; case ...16_384: 2_800; case ...32_768: 5_600; case ...131_072: 15_000; default: 22_000 }
        return min(window * 7 / 30, most)
    }
    /// What one read of a page returns. A small window still gets a whole part, or every answer would take ten calls.
    var pageChars: Int { max(resultChars, min(window * 54 / 100, 3_000)) }
    /// Characters of files that one message may hold whole.
    var fileChars: Int { part * 36 / 10 }
    /// Rounds for work that is many steps of one size. It may take half the window.
    func steps(of chars: Int) -> Int { min(max(max(window, 8_192) / 2 / (chars * 10 / 36 + 60), 4), 30) }
    /// A rough count. Tokens are never shown, they only decide what fits.
    static func tokens(_ s: String) -> Int { s.utf16.count * 10 / 36 + 1 }

    /// What one picture counts as.
    static let photo = 1_000
    /// 70 percent of a window of 128k. A larger one is filled further only once it is known how fast the model reads, since a chat is now and then read anew.
    private static let unknown = 92_000

    static func of(window: Int, reads: [ReadSpeed.Seen] = [], toolsUnknown: Bool = false) -> Budget {
        let size = window <= 0 ? 8_192 : window, tokens = min(size / 8, size >= 128_000 ? 24_000 : 16_000)
        var b = switch size {
        case ...8_192: Budget(tier: .minimal, resultChars: 1_500, memories: 3, maxOut: 1_024, rounds: 3, serverTools: 4, toolTokens: tokens, keepLast: 4, summaryWords: 120)
        case ...16_384: Budget(tier: .minimal, resultChars: 3_000, memories: 8, maxOut: 2_048, rounds: 4, serverTools: 6, toolTokens: tokens, keepLast: 6, summaryWords: 160)
        case ...32_768: Budget(tier: .compact, resultChars: 6_000, memories: 20, maxOut: 4_096, rounds: 6, serverTools: 10, toolTokens: tokens, keepLast: 8, summaryWords: 200)
        case ...131_072: Budget(tier: .full, resultChars: 12_000, memories: 40, maxOut: 8_192, rounds: 6, serverTools: 30, toolTokens: tokens, keepLast: 10, summaryWords: 300)
        default: Budget(tier: .full, resultChars: 16_000, memories: 40, maxOut: 16_384, rounds: 6, serverTools: 30, toolTokens: tokens, keepLast: 12, summaryWords: 300)
        }
        b.window = size
        let most = size * 7 / 10
        b.full = min(b.hard, ReadSpeed.point(reads, usual: min(most, unknown), least: b.part * 3, most: most))
        if toolsUnknown {
            b.allBuiltIn = false
            b.serverTools = min(b.serverTools, 12)
        }
        return b
    }
}
