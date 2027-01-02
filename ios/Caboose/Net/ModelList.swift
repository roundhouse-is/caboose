import Foundation

nonisolated struct ServerModel: Codable, Equatable, Identifiable {
    var id: String
    var kind = "text"
    var alias = false
    /// Usable prompt window in tokens, 0 when the server does not say.
    var window = 0
    /// Nil when the list does not say.
    var tools: Bool?
    /// Nil when the list does not say. The photo is then sent, and a refusal is remembered, see `PhotoRefusal`.
    var vision: Bool?
    /// Whether the server holds its answers to a schema, so tools may go in strict mode. Nil when the list does not say.
    var strict: Bool?
    var decision = false
    /// False when the first message has to wait until the server has loaded it, nil when the list does not say.
    var loaded: Bool?
    /// An image model that takes a seed. Nil in a list that was kept before the app asked.
    var seed: Bool?
    /// How many pictures an image model takes for one change. Nil when nothing says so.
    var pictures: Int?
    /// The voices of a speech model, when the list names them, or those a server named for one that talks in realtime or reads aloud, see `speaks`.
    var voices: [String]?
    /// A model that reads text aloud with server-named voices, found by probing `/v1/realtime` or `/props`.
    var speaks: Bool { (realtimeProbed == true || ttsProbed == true) && voices?.isEmpty == false }
    /// The server only passes it on to a service, which may bill each question. Nil when the list does not say.
    var remote: Bool?
    /// What it is called for people, when the list has another name for that.
    var title: String?
    /// It hears and speaks in one session, see `Realtime`. Nil when the list does not say so.
    var realtime: Bool?
    /// A probe found that it opens a realtime session, not the list.
    var realtimeProbed: Bool?
    /// A probe of `/props` (or realtime) found voices for a model that reads text aloud.
    var ttsProbed: Bool?
    /// The list states `owned_by == "llamacpp"`.
    var llamaCpp: Bool?
    /// The list states audio among its input or output modalities.
    var audio: Bool?
    /// The name the list gives it, where that is not its id. Live says it for the model it talks to.
    var named: String?
    /// The formats it is served in, see `Wire`. Nil when the list does not say.
    var wires: [String]?
    /// What it costs, when the list says. Caboose never ranks models by it.
    var price: Price?
    /// The server states that this model searches and reads by itself (a deep-research model). Never guessed from the name.
    var searches: Bool?
    /// Its stated job is reading text from pictures: its id, name or a label names "ocr", and the list says it takes images. Nil when not.
    var ocr: Bool?
    /// Optional internal role hint explicitly declared by the server model list (e.g. "extract", "translate", "fast_helper").
    var role: String?
    /// The name for a screen.
    var shown: String { title ?? id }
}

/// Dollars for a million tokens. `output` is nil when the list gives only the price of what is read.
nonisolated struct Price: Codable, Equatable, Sendable { var input: Double, output: Double? }

/// The formats in which a server takes a chat. A list in the shape of models.dev names them for each model, OpenCode in `api`, models.dev by
/// the AI SDK package in `provider.npm`. Caboose speaks `chat` and `responses`; a model served only in another one cannot be offered.
nonisolated enum Wire {
    static let chat = "chat", responses = "responses", messages = "messages", google = "google"
    private static let names = ["chat-completions": chat, "responses": responses, "messages": messages, "generate-content": google, "interactions": google]
    private static let packages = ["@ai-sdk/openai-compatible": chat, "@ai-sdk/openai": responses, "@ai-sdk/anthropic": messages, "@ai-sdk/google": google]
    static func named(_ key: String) -> String? { names[key] }
    static func packaged(_ npm: String) -> String? { packages[npm] }
    /// False only when the list says, and says no format that Caboose speaks.
    static func spoken(_ wires: [String]?) -> Bool { wires.map { $0.contains(chat) || $0.contains(responses) } ?? true }
    static func onlyResponses(_ wires: [String]?) -> Bool { wires.map { !$0.contains(chat) && $0.contains(responses) } ?? false }
}

/// A server's model list, kept on the phone with the address it came from, so it never speaks for another one.
nonisolated struct ModelList: Codable, Equatable {
    var models: [ServerModel] = []
    /// False when the server gives names but not what each model does.
    var kinds = true
    var roundhouse = true
    var url = ""
    /// The program on one's own computer that this list is from, when it is a known one.
    var program: HomeProgram?
    /// The order of the list is the advice of the service, and its first model is the one to begin with.
    var ordered: Bool?
    /// Found right under the address, with no `/v1`, so every path of this server leaves it out. Nil for the usual place.
    var bare: Bool?
    /// Models that the service keeps for its own app, and until when that counts, see `Service.closes`.
    var closedUntil: [String: Date]?
    /// What one tap measured for each model, see `ModelCheck`.
    var checks: [String: ModelCheck]?
    /// Fingerprint of the rows as the server listed them, before any probe marked a model.
    var source: String?
    /// Models a probe found able to open a realtime session, while `source` is unchanged.
    var probed: [String]?

    /// Whether the service said that Caboose may not use `id`.
    func closed(_ id: String, now: Date = .now) -> Bool { closedUntil?[id].map { now < $0 } ?? false }
    /// What a tap measured about `id`, when it was checked by the current probe version.
    func check(_ id: String) -> ModelCheck? { checks?[id].flatMap { $0.isCurrent ? $0 : nil } }

    var service: Service? { Service.at(url) }

    func models(for job: Job) -> [ServerModel] {
        if job == .live { return RealtimePicker.options(models.filter { !closed($0.id) }) }
        let lookup = (job == .second || job == .research) ? .chat : job
        guard kinds || lookup == .chat, service?.jobs.contains(lookup) != false else { return [] }
        let open = models.filter { $0.kind == lookup.kind && !closed($0.id) }
        // Research preserves the server's own order without ranking.
        if ordered == true || job == .research { return open }
        return open.sorted { ($0.alias ? 0 : 1, $0.id) < ($1.alias ? 0 : 1, $1.id) }
    }

    /// The same for a person to pick from: last those that talk in realtime and speak too. They read aloud only when somebody picked them.
    func offered(for job: Job) -> [ServerModel] {
        let own = models(for: job)
        return job != .speak ? own : own + models.filter { m in m.speaks && !closed(m.id) && !own.contains { $0.id == m.id } }
    }

    /// The decision model to ask, the same one every time.
    var decider: String? {
        let all = models.filter(\.decision).map(\.id)
        return ["decision", "decision-small"].first(where: all.contains) ?? all.min()
    }

    /// What a Roundhouse has for short jobs on the side, such as a summary. Nil when the list declares nothing for them: then the chat model does it.
    var helper: String? { ["fast", "background"].first { name in models.contains { $0.id == name && $0.alias && $0.kind == Job.chat.kind } } }

    /// The same list after `pictures`, where a service says how many pictures each model that draws has to be given. One that cannot do without
    /// only changes pictures, so it is not for the job of drawing.
    func drawing(_ pictures: String) -> ModelList {
        let takes = (JSON.parse(pictures)?["data"]?.items ?? []).compactMap { m in m["id"]?.text.map { ($0, m["supported_parameters"]?["input_references"]) } }
        let changers = Set(takes.filter { ($0.1?.number("min") ?? 0) > 0 }.map(\.0)), most = Dictionary(takes.map { ($0.0, $0.1?.number("max")) }) { a, _ in a }
        var l = self
        for i in l.models.indices where l.models[i].kind == Job.images.kind {
            l.models[i].pictures = most[l.models[i].id] ?? nil
            if changers.contains(l.models[i].id) { l.models[i].kind = ModelRow.other }
        }
        return l
    }

    /// Marks the models a probe found realtime, keeping the rows and the source they came from.
    func marking(_ ids: Set<String>) -> ModelList { marking(Dictionary(uniqueKeysWithValues: ids.map { ($0, []) })) }
    /// The same with the voices that the server named for each of them.
    func marking(_ found: [String: [String]]) -> ModelList {
        guard !found.isEmpty else { return self }
        var l = self
        for i in l.models.indices {
            guard let voices = found[l.models[i].id] else { continue }
            if l.models[i].realtime != true { l.models[i].realtime = true; l.models[i].realtimeProbed = true }
            if l.models[i].realtimeProbed == true, !voices.isEmpty {
                l.models[i].voices = voices
                if l.models[i].llamaCpp == true { l.models[i].ttsProbed = true }
            }
        }
        l.probed = Array(Set(l.probed ?? []).union(found.keys)).sorted()
        return l
    }

    /// Marks the models whose `/props` named voices, without changing `kind` or realtime flags.
    func markingVoices(_ found: [String: [String]]) -> ModelList {
        let voiced = found.filter { !$0.value.isEmpty }
        guard !voiced.isEmpty else { return self }
        var l = self
        for i in l.models.indices {
            guard let voices = voiced[l.models[i].id] else { continue }
            l.models[i].voices = voices
            l.models[i].ttsProbed = true
        }
        return l
    }

    /// Nil when the body is no model list, as when a web page answers.
    static func parse(_ body: Data, url: String = "") -> ModelList? {
        guard let o = JSON.parse(String(decoding: body, as: UTF8.self)) else { return nil }
        // llama.cpp sends both, and `data` says more there.
        guard let data = (o["data"] ?? o["models"])?.items else { return nil }
        let rows = data.filter { $0.fields != nil }.map(ModelRow.init)
        var models = rows.compactMap(\.model)
        if models.isEmpty && !data.isEmpty { return nil }
        let talks = Set(Realtime.candidates(data))
        for i in models.indices where talks.contains(models[i].id) { models[i].realtime = true }
        return ModelList(models: models, kinds: models.isEmpty || rows.contains { $0.kind != nil }, roundhouse: rows.isEmpty || rows.contains(where: \.roundhouse), url: url, program: rows.contains { $0.lemonade } ? .lemonade : nil, source: RealtimeProbeRules.fingerprint(models))
    }
}

/// One entry of a model list. Every server describes its models in fields of its own, and this is the only place that knows them: where a
/// fact can stand, in order of trust. What no field says stays nil. Only a kind that no field states is read from the name, see `named`. The same
/// rules as `ModelRow` on Android, held to the same recorded lists.
nonisolated private struct ModelRow {
    private let o: JSON
    private let own: JSON?, reads: [String]?, writes: [String]?, params: [String]?, features: [String]?
    /// Mistral and LM Studio: a name and whether it holds.
    private let flags: [JSON.Field]
    /// Ollama, LocalAI and Lemonade: the abilities it has. Where they say that it chats, they also say whether it reads photos.
    private let words: [String]?
    private let complete: Bool
    /// Hugging Face: the same model at several companies.
    private let hosts: [JSON]
    /// Poe and OpenRouter name the paths that serve a model. One that is only served in batches cannot do a job here.
    private let paths: [String]?
    private let instances: [JSON]?
    /// What the row says the model is for.
    let kind: String?

    init(_ o: JSON) {
        self.o = o
        own = o.object("roundhouse")
        let arch = o.object("architecture")
        params = o.texts("supported_parameters"); features = o.texts("supported_features")
        // OpenRouter, Poe, Hugging Face and llama.cpp keep these in `architecture`, LocalAI in the row.
        reads = arch?.texts("input_modalities") ?? o.texts("input_modalities") ?? o.object("modalities")?.texts("input")
        writes = arch?.texts("output_modalities") ?? o.texts("output_modalities") ?? o.object("modalities")?.texts("output")
        flags = o["capabilities"]?.fields ?? []
        words = o.texts("capabilities") ?? o.texts("labels")
        complete = words?.contains { Self.kinds[$0] == Self.chat } == true
        hosts = o["providers"]?.items?.filter { $0.fields != nil } ?? []
        paths = o.texts("supported_endpoints") ?? o.texts("endpoints")
        instances = o["loaded_instances"]?.items?.filter { $0.fields != nil }

        let said = [o["type"]?.text, o["mode"]?.text].compactMap(\.self) + (words ?? []) + flags.filter { $0.value.flag == true }.map(\.key)
        let found = Self.kind(in: said) ?? writes.map { Self.kind(in: $0) ?? Self.other }
            // It says whether the model chats, and that was not a yes.
            ?? (flags.contains { Self.kinds[$0.key] == Self.chat } ? Self.other : nil)
        kind = o["modality"]?.text ?? found.map { [paths] in Self.reachable($0, paths) ? $0 : Self.other }
    }

    var roundhouse: Bool { own != nil || (o["owned_by"]?.text ?? "").hasPrefix("roundhouse") }

    var lemonade: Bool { o["owned_by"]?.text == "lemonade" }

    var llamaCpp: Bool { o["owned_by"]?.text == "llamacpp" }

    private static func kind(in said: [String]) -> String? {
        let k = said.compactMap { kinds[$0] }
        return k.contains(chat) ? chat : k.contains(decide) ? decide : k.first
    }
    /// The last resort for a list that says nothing about kinds: words that stand only in names of models that cannot chat. "image" alone is
    /// not one, because some models draw and also answer.
    private static func named(_ id: String) -> String? {
        let n = id.lowercased()
        if n.contains(/(^|[^a-z])(gpt-image|dall-e)/) { return Job.images.kind }
        if n.contains(/(^|[^a-z])embed(ding|dings)?([^a-z]|$)/) { return "embedding" }
        if n.contains(/(^|[^a-z])rerank(er)?([^a-z]|$)/) { return "rerank" }
        if n.contains(/(^|[^a-z])tts([^a-z]|$)/) { return Job.speak.kind }
        if n.contains(/(^|[^a-z])(whisper|parakeet|transcribe|asr)([^a-z]|$)/) { return Job.hear.kind }
        return nil
    }
    private static func reachable(_ kind: String, _ paths: [String]?) -> Bool {
        let job = Job.kinds.first { $0.kind == kind }
        guard let paths, let own = job?.paths ?? (kind == decide ? ["/v1/systemone"] : nil) else { return true }
        return paths.contains { p in own.contains { p.hasSuffix($0) } } || (job == .chat && paths.isEmpty)
    }

    /// The row states audio among its input or output modalities, or Roundhouse's audio caps.
    private var audio: Bool {
        (reads ?? []).contains { $0 == "audio" || $0.hasPrefix("audio/") } || (writes ?? []).contains { $0 == "audio" || $0.hasPrefix("audio/") } ||
            own?["caps"]?["audio_in"]?.flag == true || own?["caps"]?["audio_out"]?.flag == true
    }
    private var decision: Bool { own != nil ? own?["caps"]?["decision"]?.flag == true : kind == Self.decide }

    private var tools: Bool? {
        // What the gateway states about the model comes first.
        if let said = own?["caps"]?["tools"]?.flag { return said }
        // OpenCode, in the shape of models.dev, and models.dev itself.
        if let said = o["capabilities"]?["tools"]?["supported"]?.flag { return said }
        if let said = o["tool_call"]?.flag { return said }
        // Roundhouse lists the same few parameters for every model it reaches in a cloud, so tools missing from them is no answer.
        if own?["runs"]?.text == "cloud", params?.contains("tools") != true { return nil }
        // An alias that lists only encoding_format says nothing about tools: unknown, not no.
        if let params, params.contains(where: { $0 != "encoding_format" }) { return params.contains("tools") }
        if let features, !features.isEmpty { return features.contains("tools") }
        if !hosts.isEmpty { let said = Set(hosts.map { $0["supports_tools"]?.flag }); return said.count == 1 ? said.first! : nil }
        if let f = flag("function_calling") { return f }
        // LM Studio hands tools to the other models as well, so only the yes counts.
        if flag("trained_for_tool_use") == true { return true }
        if let words, !Set(words).isDisjoint(with: ["tools", "tool-calling", "tool_use"]) { return true }
        // Lemonade calls its tool label informational, so one that is missing is no answer.
        return complete && o["labels"] == nil ? false : nil
    }

    /// Roundhouse states it in its caps, OpenRouter among the parameters.
    private var strict: Bool? { own?["caps"]?["structured_output"]?.flag ?? (params?.contains("structured_outputs") == true ? true : nil) }

    private var vision: Bool? {
        // models.dev names a kind, OpenCode a type of file.
        if let reads { return reads.contains { $0 == "image" || $0.hasPrefix("image/") } }
        if let f = flag("vision") { return f }
        if o["type"]?.text == "vlm" { return true }
        return complete ? words?.contains("vision") == true : nil
    }
    private func flag(_ key: String) -> Bool? { flags.first { $0.key == key }?.value.flag }

    private var loaded: Bool? { (o["status"]?["value"]?.text ?? o["state"]?.text).flatMap { Self.states[$0] } ?? instances.map { !$0.isEmpty } ?? o["loaded"]?.flag }

    /// The window in use comes before the largest the model could have. A server that loads models on demand may pick a smaller one, so there
    /// the largest says nothing.
    private var window: Int {
        let usual = o.number("context_length"), most = o.number("max_context_window")
        let all = [
            // A pool reports its largest member; what every member can take is context_min.
            own?.number("context_min"), instances?.first?["config"]?.number("context_length"), o.number("loaded_context_length"),
            // Lemonade repeats the largest here until the model is loaded.
            usual == most ? nil : usual, o.number("context_window"), o["limit"]?.number("context"), o.number("max_model_len"), o.number("context_size"), o["meta"]?.number("n_ctx"),
            hosts.compactMap { $0.number("context_length") }.min(), loaded == nil ? o.number("max_context_length") : nil, o.number("max_input_tokens"),
        ]
        return all.compactMap(\.self).first { $0 > 0 } ?? 0
    }

    /// LiteLLM says a model has only the Responses format, OpenCode names each format, models.dev the package that speaks to it.
    private var wires: [String]? {
        if o["mode"]?.text == Wire.responses { return [Wire.responses] }
        let w = o.object("api")?.fields.map { $0.compactMap { Wire.named($0.key) } } ?? o["provider"]?["npm"]?.text.flatMap(Wire.packaged).map { [$0] }
        return w?.isEmpty == true ? nil : w
    }

    /// OpenCode keeps prices by what is read, models.dev has them in the row of the cost. Free is a price too.
    private var price: Price? {
        guard let cost = o.object("cost") else { return nil }
        let text = cost.object("text")
        guard let input = text?["input"]?["price"]?.amount ?? cost["input"]?.amount else { return nil }
        return Price(input: input, output: text?["output"]?["price"]?.amount ?? cost["output"]?.amount)
    }

    var model: ServerModel? {
        guard let id = ["id", "key", "slug", "model"].lazy.compactMap({ o[$0]?.text }).first else { return nil }
        let wires = wires
        let said = o["modality"]?.text ?? (decision ? Self.decide : kind ?? Self.named(id) ?? Self.chat)
        let searchesFlag = own?["caps"]?["research"]?.flag == true || own?["caps"]?["web_search"]?.flag == true || flag("web_search") == true || (o["owned_by"]?.text == "roundhouse-alias" && id == "research")
        return ServerModel(
            id: id,
            // A decision model that states no kind is not a chat model. One that is also listed as text stays one. A chat model in a format
            // Caboose does not speak can do no job here.
            kind: said == Self.chat && !Wire.spoken(wires) ? Self.other : said,
            alias: o["owned_by"]?.text == "roundhouse-alias", window: window, tools: tools, vision: vision, strict: strict, decision: decision, loaded: loaded, seed: params?.contains("seed") == true, voices: o.texts("supported_voices"), remote: o["remote_host"] != nil || own?["runs"]?.text == "cloud" ? true : nil, llamaCpp: llamaCpp ? true : nil,
            audio: audio ? true : nil, named: (o["name"]?.text ?? o["display_name"]?.text).flatMap { $0.isBlank || $0 == id ? nil : $0 }, wires: wires, price: price,
            searches: searchesFlag ? true : nil, ocr: ocr ? true : nil,
            role: (own?["role"]?.text ?? o["role"]?.text)?.trimmingCharacters(in: .whitespacesAndNewlines).nilIfEmpty)
    }

    /// The row names the job, and the model takes images. No other name counts.
    private var ocr: Bool {
        guard vision == true else { return false }
        let names = [["id", "key", "slug", "model"].lazy.compactMap { o[$0]?.text }.first, o["name"]?.text, o["display_name"]?.text].compactMap(\.self) + (words ?? [])
        return names.contains { $0.lowercased().contains(/(^|[^a-z])ocr([^a-z]|$)/) }
    }

    private static let chat = Job.chat.kind, decide = "decision"
    static let other = "other"
    private static let states = ["loaded": true, "unloaded": false, "not-loaded": false]
    /// The words servers have for a kind of model. One with several is for chat when chat is among them.
    private static let kinds: [String: String] = {
        let all = [
            chat: ["text", "chat", "completion", "completion_chat", "llm", "vlm", "responses"], Job.images.kind: ["image", "image_generation"],
            Job.hear.kind: ["transcription", "transcript", "audio_transcription"], Job.speak.kind: ["speech", "tts", "audio_speech"],
            decide: ["decision", "decisions", "systemone"], "embedding": ["embedding", "embeddings"],
            "rerank": ["rerank", "reranking"], "safety": ["moderation", "classification"],
        ]
        return Dictionary(uniqueKeysWithValues: all.flatMap { k, said in said.map { ($0, k) } })
    }()
}

nonisolated private extension JSON {
    func object(_ key: String) -> JSON? { self[key].flatMap { $0.fields == nil ? nil : $0 } }
    func texts(_ key: String) -> [String]? { self[key]?.items?.compactMap(\.text) }
    func number(_ key: String) -> Int? { self[key]?.count }
}

nonisolated private extension String {
    var nilIfEmpty: String? { isEmpty ? nil : self }
}
