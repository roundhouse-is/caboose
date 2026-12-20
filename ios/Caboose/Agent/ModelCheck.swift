import Foundation

/// What one tap measured about a model, with requests of its own. A measurement beats what the list says and what a pool alias promises;
/// it never ranks models by name or size.
nonisolated struct ModelCheck: Codable, Equatable, Sendable {
    /// Defaults to 0 so stored checks written before this field are recognized as stale and ignored.
    var version: Int = 0
    var at: Int64 = 0
    /// yes: a streamed call, text: the call came as text, refused: the tool request was refused, unknown: ran out of room, no: it did not call the tool.
    var tools = ModelCheck.no
    /// yes: stayed quiet on a greeting with a tool offered, no: called a tool unasked, unknown: could not tell.
    var restraint = ModelCheck.unknown
    var json = false
    /// True when the JSON probe ended by length with nothing to judge.
    var jsonUnknown = false
    /// yes, refused, server-no: the list said it does not read photos, unknown: ran out of room, no: it gave no answer about the photo.
    var photo = ModelCheck.no

    static let currentVersion = 3
    static let yes = "yes", text = "text", refused = "refused", no = "no", serverNo = "server-no", unknown = "unknown"

    init(version: Int = 0, at: Int64 = 0, tools: String = ModelCheck.no, restraint: String = ModelCheck.unknown, json: Bool = false, jsonUnknown: Bool = false, photo: String = ModelCheck.no) {
        self.version = version; self.at = at; self.tools = tools; self.restraint = restraint; self.json = json; self.jsonUnknown = jsonUnknown; self.photo = photo
    }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        version = try c.decodeIfPresent(Int.self, forKey: .version) ?? 0
        at = try c.decodeIfPresent(Int64.self, forKey: .at) ?? 0
        tools = try c.decodeIfPresent(String.self, forKey: .tools) ?? Self.no
        restraint = try c.decodeIfPresent(String.self, forKey: .restraint) ?? Self.unknown
        json = try c.decodeIfPresent(Bool.self, forKey: .json) ?? false
        jsonUnknown = try c.decodeIfPresent(Bool.self, forKey: .jsonUnknown) ?? false
        photo = try c.decodeIfPresent(String.self, forKey: .photo) ?? Self.no
    }

    /// False for measurements written by an older probe that must be ignored and re-run.
    var isCurrent: Bool { version >= Self.currentVersion }
    var toolsKnown: Bool { tools != Self.unknown }
    var photoKnown: Bool { photo != Self.unknown }
    /// Whether tools can work with this model, natively or in words.
    var toolsWork: Bool { tools == Self.yes || tools == Self.text }
    /// True when the model can call tools but called one on a plain greeting.
    var unrestrained: Bool { toolsWork && restraint == Self.no }
    var vision: Bool { photo == Self.yes }

    var toolLine: String {
        switch tools {
        case Self.yes: restraint == Self.no ? "Uses tools: yes, but calls them when not asked" : "Uses tools: yes"
        case Self.text: restraint == Self.no ? "Uses tools: yes, writes calls as text, calls them when not asked" : "Uses tools: yes, it writes calls as text"
        case Self.refused: "Uses tools: no, it refused the tool request"
        case Self.unknown: "Uses tools: could not tell, it ran out of room"
        default: "Uses tools: no, it did not call the tool"
        }
    }
    var photoLine: String {
        switch photo {
        case Self.yes: "Reads photos: yes"
        case Self.refused: "Reads photos: no, it refused the photo"
        case Self.serverNo: "Reads photos: no, the server says it does not"
        case Self.unknown: "Reads photos: could not tell, it ran out of room"
        default: "Reads photos: no, it did not answer about the photo"
        }
    }
    var jsonLine: String {
        if json { "Answers in JSON: yes" }
        else if jsonUnknown { "Answers in JSON: could not tell, it ran out of room" }
        else { "Answers in JSON: no" }
    }

    /// The three plain lines, in the order that the screen shows them.
    var lines: [String] { [toolLine, photoLine, jsonLine] }

    /// One sentence for app_status and the self-help cards.
    var summary: String { lines.map { $0.prefix(1).lowercased() + $0.dropFirst() }.joined(separator: "; ") + "." }
}

/// Sends a few small fixed requests to one model: a tool it must call, a JSON answer and a photo when the list offers one. It runs only
/// when a person taps the button, never by itself. Each request is separate, so a chat's prompt prefix is untouched.
nonisolated enum ToolCheck {
    private static let tool = "probe_value", session = "caboose-check", maxOut = 1024
    // Kept identical to the shared vector android/app/src/test/resources/tool-probe.png (16x16 solid red RGB PNG).
    private static let png = "iVBORw0KGgoAAAANSUhEUgAAABAAAAAQCAIAAACQkWg2AAAAFklEQVR42mP4z8BAEmIY1TCqYfhqAACQ+f8B8u7oVwAAAABJRU5ErkJggg=="

    private static let toolSpec: JSON = .obj(
        ("type", .string("function")),
        ("function", .obj(
            ("name", .string(tool)),
            ("description", .string("Return the fixed value.")),
            ("parameters", .obj(
                ("type", .string("object")),
                ("properties", .obj(("value", .obj(("type", .string("string")), ("description", .string("The fixed value.")))))),
                ("required", .array([.string("value")])))))))

    static func check(server: Server, model: String, list: ModelList?, now: Int64 = Int64(Date.now.timeIntervalSince1970 * 1000)) async -> ModelCheck {
        let tools = await toolProbe(server, model)
        let restraint = (tools == ModelCheck.yes || tools == ModelCheck.text) ? await restraintProbe(server, model) : ModelCheck.unknown
        let json = await jsonProbe(server, model)
        let photo = list?.models.first { $0.id == model }?.vision == false ? ModelCheck.serverNo : await photoProbe(server, model)
        return ModelCheck(version: ModelCheck.currentVersion, at: now, tools: tools, restraint: restraint, json: json.ok, jsonUnknown: json.unknown, photo: photo)
    }

    private static func user(_ text: String) -> [JSON] { [Prompt.message(.user, text)] }

    private static func restraintProbe(_ server: Server, _ model: String) async -> String {
        var calls: [ToolCall] = []
        var text = ""
        var finish: String?
        let ask = ChatRequest(model: model, messages: user("Hi"), tools: [toolSpec], toolChoice: "auto", session: session, maxOut: maxOut)
        do {
            for try await e in server.chat(ask) {
                switch e {
                case .text, .unsaid: text.collect(e)
                case .calls(let c): calls = c
                case .done(let f, _): finish = f
                default: break
                }
            }
        } catch { return ModelCheck.unknown }
        if !calls.isEmpty { return ModelCheck.no }
        let written = await MainActor.run { ToolProtocol.calls(text) } ?? []
        if !written.isEmpty { return ModelCheck.no }
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if finish == "length" && trimmed.isEmpty { return ModelCheck.unknown }
        return trimmed.isEmpty ? ModelCheck.unknown : ModelCheck.yes
    }

    private static func toolProbe(_ server: Server, _ model: String) async -> String {
        var calls: [ToolCall] = []
        var text = ""
        var finish: String?
        let ask = ChatRequest(model: model, messages: user(#"Call probe_value with value "ok". Do not answer in words."#), tools: [toolSpec], toolChoice: "auto", session: session, maxOut: maxOut)
        do {
            for try await e in server.chat(ask) {
                switch e {
                case .text, .unsaid: text.collect(e)
                case .calls(let c): calls = c
                case .done(let f, _): finish = f
                default: break
                }
            }
        } catch let e as ServerError {
            return e.kind == .refused && [400, 404, 405, 415, 422].contains(e.code) ? ModelCheck.refused : ModelCheck.no
        } catch { return ModelCheck.no }
        if calls.contains(where: { $0.name == tool }) { return ModelCheck.yes }
        let written = await MainActor.run { ToolProtocol.calls(text) } ?? []
        if written.contains(where: { $0.name == tool }) { return ModelCheck.text }
        return finish == "length" && calls.isEmpty && text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? ModelCheck.unknown : ModelCheck.no
    }

    private static func jsonProbe(_ server: Server, _ model: String) async -> (ok: Bool, unknown: Bool) {
        var text = ""
        var finish: String?
        let ask = ChatRequest(model: model, messages: user(#"Answer with only this JSON and nothing else: {"ok": true}"#), session: session, maxOut: maxOut)
        do {
            for try await e in server.chat(ask) {
                switch e {
                case .text, .unsaid: text.collect(e)
                case .done(let f, _): finish = f
                default: break
                }
            }
        } catch { return (false, false) }
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if let o = JSON.parse(trimmed), o.fields != nil, o["ok"]?.flag == true { return (true, false) }
        return finish == "length" && trimmed.isEmpty ? (false, true) : (false, false)
    }

    private static func photoProbe(_ server: Server, _ model: String) async -> String {
        let message = JSON.obj(
            ("role", .string("user")),
            ("content", .array([
                .obj(("type", .string("text")), ("text", .string("Answer with one word: what color is this image?"))),
                .obj(("type", .string("image_url")), ("image_url", .obj(("url", .string("data:image/png;base64,\(png)"))))),
            ])))
        var text = ""
        var finish: String?
        let ask = ChatRequest(model: model, messages: [message], session: session, maxOut: maxOut)
        do {
            for try await e in server.chat(ask) {
                switch e {
                case .text, .unsaid: text.collect(e)
                case .done(let f, _): finish = f
                default: break
                }
            }
            if !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return ModelCheck.yes }
            return finish == "length" ? ModelCheck.unknown : ModelCheck.no
        } catch let e as ServerError {
            return e.kind == .refused && ([413, 415, 422].contains(e.code) || PhotoRefusal.told(e)) ? ModelCheck.refused : ModelCheck.no
        } catch { return ModelCheck.no }
    }

    /// Keeps the measurement with the server's list, so Caps and app_status read it from one place.
    @MainActor static func checkAndStore(_ app: AppModel, server s: ModelServer, model: String) async -> ModelCheck {
        let list = app.states[s.url].list
        let result = await check(server: app.client(s), model: model, list: list)
        app.recordCheck(model, result, on: s)
        return result
    }
}
