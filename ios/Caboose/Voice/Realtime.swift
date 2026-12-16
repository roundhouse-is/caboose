import Foundation

/// A model that hears and speaks in one open session, over OpenAI's GA realtime events on a WebSocket. See docs/design/realtime-voice.md.
/// The same rules as `Realtime` on Android, held to the cases of `realtime.json`.
nonisolated enum Realtime {
    static let path = "/v1/realtime"
    /// The rate of the sound both ways, as OpenAI and Roundhouse take it.
    static let rate = 24_000
    /// A part of the microphone's sound: 40 ms.
    static let part = rate / 25 * 2
    /// The person's words when the server sent none.
    static let spoken = "[Spoken]"

    /// The models of a list that can be talked to, in its order. Only a stated fact counts, never the name: `roundhouse.caps.realtime`, an alias
    /// whose target is a voice or another row that has it, or a path of the row that ends in `/realtime`.
    static func candidates(_ rows: [JSON]) -> [String] {
        func says(_ r: JSON?) -> Bool { r?["roundhouse"]?["caps"]?["realtime"]?.flag == true }
        let byId = Dictionary(rows.compactMap { r in r["id"]?.text.map { ($0, r) } }, uniquingKeysWith: { a, _ in a })
        return rows.compactMap { r in
            guard let id = r["id"]?.text else { return nil }
            if says(r) { return id }
            if let t = r["roundhouse"]?["target"], t.fields != nil {
                if t["kind"]?.text == "voice" { return id }
                if let m = t["model"]?.text, m != id, says(byId[m]) { return id }
            }
            let paths = (r["endpoints"] ?? r["supported_endpoints"])?.items?.compactMap(\.text) ?? []
            return paths.contains { $0.hasSuffix(path) } ? id : nil
        }
    }

    /// A tool of the chat's block in the flat form of a realtime session. Nil for one that is no function.
    static func tool(_ chat: JSON) -> JSON? {
        guard let f = chat["function"], let name = f["name"]?.text else { return nil }
        return .obj(("type", .string("function")), ("name", .string(name)), ("description", f["description"] ?? .string("")), ("parameters", f["parameters"] ?? .obj(("type", .string("object")))))
    }

    /// The words of an answer that the person heard before speaking over it: as much of the text as of the sound, back to a whole word.
    static func kept(_ text: String, played: Int, received: Int) -> String {
        guard received > 0 else { return "" }
        let chars = Array(text)
        guard played < received else { return text.trimmingCharacters(in: .whitespacesAndNewlines) }
        let n = chars.count * played / received
        guard n < chars.count else { return text.trimmingCharacters(in: .whitespacesAndNewlines) }
        let end = chars[n].isWhitespace ? n : (chars[..<n].lastIndex { $0.isWhitespace } ?? 0)
        return String(chars[..<end]).trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// Where the session of `model` opens on the server at `base`.
    static func url(_ base: String, model: String) -> URL? {
        guard var c = URLComponents(string: base.trimmingCharacters(in: CharacterSet(charactersIn: "/")) + path) else { return nil }
        c.scheme = c.scheme == "https" ? "wss" : c.scheme == "http" ? "ws" : c.scheme
        c.queryItems = [URLQueryItem(name: "model", value: model)]
        return c.url
    }

    static func item(_ role: String, _ text: String) -> JSON {
        .obj(("type", .string("conversation.item.create")), ("item", .obj(("type", .string("message")), ("role", .string(role)),
            ("content", .array([.obj(("type", .string(role == "user" ? "input_text" : "output_text")), ("text", .string(text)))])))))
    }
    static let ask = "ask"
    /// The one tool of a session whose model takes no tools, or whose window has no room for the chat's: it hands the question to the chat
    /// model, which has them all. The same bytes in both apps, see `realtime.json`.
    static let askTool = JSON.obj(("type", .string("function")), ("name", .string(ask)),
        ("description", .string("Ask the chat model of this chat, which can use all of its tools: the web, this phone, mail, the calendar, memory and the rest. Use it for anything you cannot answer from the conversation alone. It asks the user first where a tool needs that. Say its answer to the user in your own words.")),
        ("parameters", .obj(("type", .string("object")),
            ("properties", .obj(("question", .obj(("type", .string("string")), ("description", .string("The whole question, with what the user said that it needs")))))),
            ("required", .array([.string("question")])))))
    /// The question of an `ask` call, nil when its arguments have none.
    static func question(_ arguments: String) -> String? {
        guard let q = JSON.parse(arguments)?["question"]?.text?.trimmingCharacters(in: .whitespacesAndNewlines), !q.isEmpty else { return nil }
        return q
    }

    static func append(_ pcm: Data) -> JSON { .obj(("type", .string("input_audio_buffer.append")), ("audio", .string(pcm.base64EncodedString()))) }
}

/// One talk in a realtime session, without sound or socket: what comes from the server and from the player goes in, and what to send and do
/// comes out. Pure, so that both apps can be held to the same cases.
nonisolated struct RealtimeTalk {
    struct Config {
        var instructions: String, tools: [JSON], history: [(role: String, text: String)]
        var rate = Realtime.rate, maxRounds = 3
        /// The model that writes down what the person says, when the server has one for this job.
        var transcribe: String?
    }
    struct Call: Equatable { var id: String, name: String, arguments: String, output: String? }
    struct Turn: Equatable { var user: String, assistant: String, calls: [Call], cut: Bool }
    /// `interrupt`: the person tapped to speak over the answer, where the iPhone cannot hear them over it.
    enum Input { case server(JSON), played(ms: Int), playedAll, results([(id: String, output: String)]), tail(String), interrupt }
    enum Effect: Equatable {
        case send(JSON), ready, tail, play(Data), stop, calls([Call]), turn(Turn), failed(String)
    }

    /// [items]: the input items of the turn in the order they were heard, [words] what the server wrote down of each. A person who
    /// speaks again while a call runs adds to the turn, so the words of both are kept.
    private struct Open {
        var items: [String] = [], words: [String: String] = [:], said = "", calls: [Call] = [], responded = false, cut = false
        var user: String? {
            let all = items.compactMap { words[$0]?.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
            return all.isEmpty ? nil : all.joined(separator: " ")
        }
        mutating func heard(_ id: String, _ text: String) { if !items.contains(id) { items.append(id) }; words[id] = text }
    }

    let config: Config
    private(set) var ready = false
    /// What the person says now, and what the answer says so far, for the captions.
    private(set) var heard = ""
    private(set) var said = ""
    /// A tool call waits for its result.
    private(set) var asking = false
    private var updating = false, active: String?, cancelled: Set<String> = []
    private var turn: Open?, cutting: Open?
    /// Input items of saved turns: a transcript that comes for one later starts no turn.
    private var savedItems: Set<String> = []
    private var audioItem: String?, received = 0, played = 0, playedAll = false, answerDone = false, rounds = 0

    init(_ config: Config) { self.config = config }

    /// Whether the person hears an answer now, or one is made.
    var answering: Bool { active != nil || audioItem != nil && !playedAll }

    var update: JSON {
        let rate = JSON.int(config.rate), format = JSON.obj(("type", .string("audio/pcm")), ("rate", rate))
        var input: [(String, JSON)] = [("format", format), ("turn_detection", .obj(("type", .string("server_vad"))))]
        if let t = config.transcribe { input.append(("transcription", .obj(("model", .string(t))))) }
        var session: [(String, JSON)] = [("type", .string("realtime")), ("instructions", .string(config.instructions)), ("output_modalities", .array([.string("audio")])),
            ("audio", .obj(("input", .object(input.map { JSON.Field($0.0, $0.1) })), ("output", .obj(("format", format)))))]
        if !config.tools.isEmpty { session += [("tools", .array(config.tools)), ("tool_choice", .string("auto"))] }
        return .obj(("type", .string("session.update")), ("session", .object(session.map { JSON.Field($0.0, $0.1) })))
    }

    mutating func take(_ input: Input) -> [Effect] {
        switch input {
        case .server(let e): return server(e)
        case .played(let ms): played = ms; return []
        case .playedAll:
            playedAll = true
            return answerDone ? finish() : []
        case .results(let all):
            guard turn != nil else { return [] }
            var out: [Effect] = []
            for r in all {
                out.append(.send(.obj(("type", .string("conversation.item.create")), ("item", .obj(("type", .string("function_call_output")), ("call_id", .string(r.id)), ("output", .string(r.output)))))))
                if let i = turn?.calls.lastIndex(where: { $0.id == r.id }) { turn?.calls[i].output = r.output }
            }
            asking = false
            out.append(.send(rounds >= config.maxRounds ? .obj(("type", .string("response.create")), ("response", .obj(("tool_choice", .string("none"))))) : .obj(("type", .string("response.create")))))
            return out
        case .tail(let text): return ready ? [.send(Realtime.item("user", text))] : []
        case .interrupt: return cut() ?? []
        }
    }

    private mutating func server(_ e: JSON) -> [Effect] {
        let type = e["type"]?.text ?? "", response = e["response_id"]?.text
        if let response, cancelled.contains(response), type != "response.done" { return [] }
        switch type {
        case "error":
            guard !ready else { return [] }
            let error = e["error"]
            return [.failed(error?["code"]?.text ?? error?["type"]?.text ?? "error")]
        case "session.created":
            guard !updating else { return [] }
            updating = true
            return [.send(update)]
        case "session.updated":
            guard updating, !ready else { return [] }
            // A session that states no turn detection never hears the end of speech, and Live sends no commit: it would stay quiet.
            if e["session"]?["audio"]?["input"]?["turn_detection"] == .null { return [.failed("turn_detection_off")] }
            ready = true
            return config.history.map { .send(Realtime.item($0.role, $0.text)) } + [.ready, .tail]
        case "input_audio_buffer.speech_started":
            heard = ""; said = ""
            if let out = cut() { turn = Open(); return out }
            if turn == nil || turn?.responded == true && !asking { turn = Open(); resetAnswer() }
            return []
        case "input_audio_buffer.committed":
            let id = e["item_id"]?.text ?? ""
            if cutting?.items.contains(id) == true || turn?.items.contains(id) == true { return [] }
            if turn == nil { turn = Open() }
            turn?.items.append(id)
            return []
        case "conversation.item.input_audio_transcription.delta":
            let id = e["item_id"]?.text ?? ""
            guard !savedItems.contains(id) else { return [] }
            let delta = e["delta"]?.text ?? ""
            heard += delta
            if var c = cutting, c.items.contains(id) { c.heard(id, (c.words[id] ?? "") + delta); cutting = c }
            else if var t = turn { t.heard(id, (t.words[id] ?? "") + delta); turn = t }
            return []
        case "conversation.item.input_audio_transcription.completed":
            let id = e["item_id"]?.text ?? ""
            guard !savedItems.contains(id) else { return [] }
            let words = (e["transcript"]?.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            if cutting?.items.contains(id) == true { cutting?.heard(id, words); return [] }
            if turn == nil { turn = Open() }
            turn?.heard(id, words)
            heard = turn?.user ?? words
            return []
        case "response.created":
            if turn == nil { turn = Open(); resetAnswer() }
            turn?.responded = true
            active = e["response"]?["id"]?.text ?? ""
            return []
        case "response.output_item.added":
            guard e["item"]?["type"]?.text == "message" else { return [] }
            audioItem = e["item"]?["id"]?.text; received = 0; played = 0; playedAll = false
            return []
        case "response.output_audio.delta", "response.audio.delta":
            guard let d = e["delta"]?.text, let pcm = Data(base64Encoded: d), !pcm.isEmpty else { return [] }
            received += pcm.count; playedAll = false
            return [.play(pcm)]
        case "response.output_audio_transcript.delta", "response.audio_transcript.delta", "response.output_text.delta", "response.text.delta":
            turn?.said += e["delta"]?.text ?? ""
            said = turn?.said ?? said
            return []
        case "response.done":
            let r = e["response"], id = r?["id"]?.text ?? ""
            if cancelled.remove(id) != nil {
                guard let c = cutting else { return [] }
                cutting = nil
                return saved(c)
            }
            if active == id || active == "" { active = nil }
            let calls = (r?["output"]?.items ?? []).filter { $0["type"]?.text == "function_call" }.map {
                Call(id: $0["call_id"]?.text ?? "", name: $0["name"]?.text ?? "", arguments: $0["arguments"]?.text ?? "{}", output: nil)
            }
            if !calls.isEmpty, r?["status"]?.text != "cancelled", turn != nil {
                turn?.calls += calls; rounds += 1; asking = true
                return [.calls(calls)]
            }
            answerDone = true
            return audioItem == nil || playedAll ? finish() : []
        default:
            return []
        }
    }

    /// Stops the answer that plays or is made, and keeps what was heard of it. Nil when there was none.
    private mutating func cut() -> [Effect]? {
        guard let t = turn, t.responded, !asking, answering else { return nil }
        var out: [Effect] = [.stop]
        if let i = audioItem { out.append(.send(.obj(("type", .string("conversation.item.truncate")), ("item_id", .string(i)), ("content_index", .int(0)), ("audio_end_ms", .int(played))))) }
        if let a = active { out.append(.send(.obj(("type", .string("response.cancel"))))); cancelled.insert(a); active = nil }
        var cut = t
        cut.cut = true; cut.said = Realtime.kept(t.said, played: played, received: received * 1000 / (config.rate * 2))
        let done = answerDone
        turn = nil; resetAnswer()
        if done { out += saved(cut) } else { cutting = cut }
        return out
    }

    /// The session ends. A turn that is still answered is kept with the words the person heard, and one cut by speaking over it as it was.
    mutating func close() -> [Effect] {
        var out: [Effect] = []
        if let c = cutting { cutting = nil; out += saved(c) }
        guard var t = turn, t.responded || !t.calls.isEmpty else { turn = nil; return out }
        if !answerDone || audioItem != nil && !playedAll {
            t.cut = true
            if audioItem != nil { t.said = Realtime.kept(t.said, played: played, received: received * 1000 / (config.rate * 2)) }
        }
        turn = nil; resetAnswer()
        return out + saved(t)
    }

    /// Saves the turn that was answered, once its answer is made and heard.
    private mutating func finish() -> [Effect] {
        guard let t = turn else { return [] }
        turn = nil; resetAnswer()
        return saved(t)
    }
    private mutating func resetAnswer() { audioItem = nil; received = 0; played = 0; playedAll = false; answerDone = false; rounds = 0; asking = false }
    private mutating func saved(_ t: Open) -> [Effect] {
        savedItems.formUnion(t.items)
        return [.turn(Turn(user: t.user ?? Realtime.spoken, assistant: t.said.trimmingCharacters(in: .whitespacesAndNewlines), calls: t.calls, cut: t.cut)), .tail]
    }
}
