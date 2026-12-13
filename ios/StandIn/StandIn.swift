import Foundation
import Network

/// A small model server for tests. It answers each chat request with the next of its replies and keeps what it was sent.
nonisolated final class StandIn: @unchecked Sendable {
    struct Request: Sendable { var method: String, path: String, headers: [String: String], body: String }
    struct Reply: Sendable {
        var code = 200
        var type = "text/event-stream"
        var headers: [String: String] = [:]
        var pieces: [Data]
        /// Seconds between two pieces.
        var gap = 0.0
        /// Sends fewer bytes than it announced, as a connection that drops.
        var drops = false

        static func words(_ text: String, gap: Double = 0, chunk: Int = 12) -> Reply {
            var rest = Substring(text), pieces: [Data] = []
            while !rest.isEmpty { pieces.append(event(#"{"choices":[{"delta":{"content":\#(quoted(String(rest.prefix(chunk))))}}]}"#)); rest = rest.dropFirst(chunk) }
            return Reply(pieces: pieces + [event(#"{"model":"stand-in-9b","choices":[{"delta":{},"finish_reason":"stop"}]}"#), event(#"{"choices":[],"usage":{"prompt_tokens":1200,"completion_tokens":40,"prompt_tokens_details":{"cached_tokens":900}}}"#), done], gap: gap)
        }
        static func call(_ name: String, _ arguments: String, id: String = "c1") -> Reply {
            Reply(pieces: [event(#"{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"\#(id)","function":{"name":"\#(name)","arguments":\#(quoted(arguments))}}]}}]}"#), event(#"{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}"#), done])
        }
        static func raw(_ text: String, drops: Bool = false) -> Reply { Reply(pieces: [Data(text.utf8)], drops: drops) }
        static func json(_ code: Int, _ text: String) -> Reply { Reply(code: code, type: "application/json", pieces: [Data(text.utf8)]) }

        static func event(_ json: String) -> Data { Data("data: \(json)\n\n".utf8) }
        private static let done = Data("data: [DONE]\n\n".utf8)
        private static func quoted(_ s: String) -> String { String(decoding: try! JSONEncoder().encode(s), as: UTF8.self) }
    }

    static let models = #"{"object":"list","data":[{"id":"auto","owned_by":"roundhouse-alias","modality":"text","context_length":131072,"supported_parameters":["max_tokens","tools"],"architecture":{"input_modalities":["text","image"]},"roundhouse":{"kind":"alias"}},{"id":"small-9b","owned_by":"roundhouse","modality":"text","context_length":32768,"supported_parameters":["tools"],"roundhouse":{"kind":"model"}},{"id":"image","owned_by":"roundhouse-alias","modality":"image_generation"},{"id":"transcribe","owned_by":"roundhouse-alias","modality":"audio"},{"id":"tts","owned_by":"roundhouse-alias","modality":"speech"}]}"#

    private let listener: NWListener
    private let queue = DispatchQueue(label: "stand-in")
    private let lock = NSLock()
    private var replies: [Reply] = []
    private var kept: [Request] = []
    private var list = StandIn.models
    private var own: [String: @Sendable (Request) -> Reply] = [:]
    var url: String { "http://127.0.0.1:\(listener.port!.rawValue)" }
    var chats: [Request] { lock.withLock { kept.filter { $0.path == "/v1/chat/completions" } } }
    var requests: [Request] { lock.withLock { kept } }
    var paths: [String] { lock.withLock { kept.map(\.path) } }

    init(_ replies: Reply..., models: String = StandIn.models) throws {
        self.replies = replies; list = models
        listener = try NWListener(using: .tcp, on: .any)
        let ready = DispatchSemaphore(value: 0)
        listener.stateUpdateHandler = { if case .ready = $0 { ready.signal() } }
        listener.newConnectionHandler = { [weak self] c in guard let self else { return }; c.start(queue: queue); read(c, Data()) }
        listener.start(queue: queue)
        guard ready.wait(timeout: .now() + 5) == .success else { throw CocoaError(.fileReadUnknown) }
    }
    deinit { listener.cancel() }
    func add(_ reply: Reply...) { lock.withLock { replies += reply } }
    /// Answers a path, without its query, in a way of the test's own.
    func on(_ path: String, _ answer: @escaping @Sendable (Request) -> Reply) { lock.withLock { own[path] = answer } }

    private func read(_ c: NWConnection, _ had: Data) {
        c.receive(minimumIncompleteLength: 1, maximumLength: 1 << 20) { [weak self] data, _, end, _ in
            guard let self else { return }
            var all = had
            if let data { all.append(data) }
            guard let head = all.range(of: Data("\r\n\r\n".utf8)) else { if !end { read(c, all) }; return }
            let lines = String(decoding: all[..<head.lowerBound], as: UTF8.self).components(separatedBy: "\r\n")
            let headers = Dictionary(lines.dropFirst().compactMap { l in l.firstIndex(of: ":").map { (l[..<$0].lowercased(), l[l.index(after: $0)...].trimmingCharacters(in: .whitespaces)) } }, uniquingKeysWith: { a, _ in a })
            let body = all[head.upperBound...]
            guard body.count >= Int(headers["content-length"] ?? "0") ?? 0 else { if !end { read(c, all) }; return }
            let first = lines[0].split(separator: " ").map(String.init)
            send(answer(Request(method: first.first ?? "", path: first.dropFirst().first ?? "", headers: headers, body: String(decoding: body, as: UTF8.self))), c)
        }
    }

    private func answer(_ r: Request) -> Reply {
        lock.withLock {
            kept.append(r)
            if let f = own[String(r.path.prefix { $0 != "?" })] { return f(r) }
            switch r.path {
            case "/v1/models": return .json(200, list)
            case "/v1/audio/voices": return .json(200, #"{"voices":["anna","ben"]}"#)
            case "/v1/audio/transcriptions": return .json(200, #"{"text":"How long is the platform?"}"#)
            case "/v1/audio/speech": return Reply(type: "audio/pcm", pieces: [Data(count: 24_000)])
            case "/v1/images/generations": return .json(200, #"{"data":[{"b64_json":"iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJRU5ErkJggg=="}]}"#)
            case "/v1/chat/completions": return replies.isEmpty ? .words("Nothing more to say.") : replies.removeFirst()
            default: return .json(404, "{}")
            }
        }
    }

    private func send(_ r: Reply, _ c: NWConnection) {
        let length = r.drops ? r.pieces.reduce(0) { $0 + $1.count } + 5_000 : r.pieces.reduce(0) { $0 + $1.count }
        c.send(content: Data("HTTP/1.1 \(r.code) X\r\nContent-Type: \(r.type)\r\nContent-Length: \(length)\r\n\(r.headers.map { "\($0): \($1)\r\n" }.joined())Connection: close\r\n\r\n".utf8), completion: .contentProcessed { _ in })
        for (i, p) in r.pieces.enumerated() { queue.asyncAfter(deadline: .now() + r.gap * Double(i)) { c.send(content: p, completion: .contentProcessed { _ in }) } }
        queue.asyncAfter(deadline: .now() + r.gap * Double(r.pieces.count) + 0.05) { c.send(content: nil, contentContext: .finalMessage, isComplete: true, completion: .contentProcessed { _ in c.cancel() }) }
    }
}
