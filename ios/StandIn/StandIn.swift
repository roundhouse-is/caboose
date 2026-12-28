import Foundation
import Network
import Security

/// A small model server for tests. It answers each chat request with the next of its replies and keeps what it was sent.
nonisolated final class StandIn: @unchecked Sendable {
    struct Request: Sendable { var method: String, path: String, headers: [String: String], body: String, bytes = Data() }
    struct Reply: Sendable {
        var code = 200
        var type = "text/event-stream"
        var headers: [String: String] = [:]
        var pieces: [Data]
        /// Seconds between two pieces.
        var gap = 0.0
        /// Ends the connection in the middle of the answer, as a connection that drops. The answer is sent in chunks and the last one is missing, so that
        /// the pieces come to the app before the end does, which a length that is not reached does not promise.
        var drops = false
        /// Ends the connection without an answer.
        var silent = false
        /// Sends `pieces` again and again, never ending, until the client closes.
        var endless = false

        static func words(_ text: String, gap: Double = 0, chunk: Int = 12) -> Reply {
            var rest = Substring(text), cut: [String] = []
            while !rest.isEmpty { cut.append(String(rest.prefix(chunk))); rest = rest.dropFirst(chunk) }
            return tokens(cut, gap: gap)
        }
        /// The text in the pieces that a model made of it, with a tool call after them or not.
        static func tokens(_ text: [String], call: String? = nil, finish: String = "stop", gap: Double = 0) -> Reply {
            let words = text.map { event(#"{"choices":[{"delta":{"content":\#(quoted($0))}}]}"#) }
            let calls = call.map { [event(#"{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"\#($0)","arguments":"{}"}}]}}]}"#)] } ?? []
            return Reply(pieces: words + calls + [event(#"{"model":"stand-in-9b","choices":[{"delta":{},"finish_reason":"\#(finish)"}]}"#), event(#"{"choices":[],"usage":{"prompt_tokens":1200,"completion_tokens":40,"prompt_tokens_details":{"cached_tokens":900}}}"#), done], gap: gap)
        }
        static func call(_ name: String, _ arguments: String, id: String = "c1") -> Reply {
            Reply(pieces: [event(#"{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"\#(id)","function":{"name":"\#(name)","arguments":\#(quoted(arguments))}}]}}]}"#), event(#"{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}"#), done])
        }
        static func raw(_ text: String, drops: Bool = false) -> Reply { Reply(pieces: [Data(text.utf8)], drops: drops) }
        static func json(_ code: Int, _ text: String) -> Reply { Reply(code: code, type: "application/json", pieces: [Data(text.utf8)]) }
        /// The same words again and again, without an end, for a stream that only stops when the client does.
        static func forever(_ text: String, gap: Double = 0.01) -> Reply { Reply(pieces: [event(#"{"choices":[{"delta":{"content":\#(quoted(text))}}]}"#)], gap: gap, endless: true) }

        static func event(_ json: String) -> Data { Data("data: \(json)\n\n".utf8) }
        private static let done = Data("data: [DONE]\n\n".utf8)
        private static func quoted(_ s: String) -> String { String(decoding: try! JSONEncoder().encode(s), as: UTF8.self) }
    }

    /// Posted after each request that it answered or holds, so that a test can wait for it instead of for a time.
    static let changed = Notification.Name("StandIn.changed")

    static let models = #"{"object":"list","data":[{"id":"auto","owned_by":"roundhouse-alias","modality":"text","context_length":131072,"supported_parameters":["max_tokens","tools"],"architecture":{"input_modalities":["text","image"]},"roundhouse":{"kind":"alias"}},{"id":"small-9b","owned_by":"roundhouse","modality":"text","context_length":32768,"supported_parameters":["tools"],"roundhouse":{"kind":"model"}},{"id":"image","owned_by":"roundhouse-alias","modality":"image_generation"},{"id":"transcribe","owned_by":"roundhouse-alias","modality":"audio"},{"id":"tts","owned_by":"roundhouse-alias","modality":"speech"}]}"#

    /// Which stand-in gave an answer, in its header `X-Stand-In`. Tests run side by side, and an answer of another one looks like a fault of the app.
    let id = UUID().uuidString
    static let mark = "X-Stand-In"

    private var listener: NWListener!
    private let queue = DispatchQueue(label: "stand-in")
    private let lock = NSLock()
    private var replies: [Reply] = []
    private var kept: [Request] = []
    private var list = StandIn.models
    private var own: [String: @Sendable (Request) -> Reply] = [:]
    private var held: [String: [@Sendable () -> Void]] = [:]
    private var open: [ObjectIdentifier: NWConnection] = [:]
    private var closeCount = 0
    private var away = false
    /// Takes over a connection that asks for a realtime session, see `RealtimeStandIn`.
    var realtime: RealtimeStandIn? { get { lock.withLock { talks } } set { lock.withLock { talks = newValue } } }
    private var talks: RealtimeStandIn?
    private let scheme: String
    var url: String { "\(scheme)://127.0.0.1:\(listener.port!.rawValue)" }
    var chats: [Request] { lock.withLock { kept.filter { $0.path == "/v1/chat/completions" && !Self.aside($0.body) } } }
    /// Live asks the chat model about its own turn where the server has no decision model, see `DoneCheck`. Such a question takes no reply of the test: the answer is no.
    private static func aside(_ body: String) -> Bool { body.contains("This is what a person said to an assistant") }
    var requests: [Request] { lock.withLock { kept } }
    var paths: [String] { lock.withLock { kept.map(\.path) } }
    /// How many connections have ended, either side.
    var closed: Int { lock.withLock { closeCount } }

    /// With `tls` it answers https alone, with a certificate that nobody trusts by itself.
    init(_ replies: Reply..., models: String = StandIn.models, ports: NWListener.Ports = .run, tls: SecIdentity? = nil) throws {
        self.replies = replies; list = models; scheme = tls == nil ? "http" : "https"
        let own = tls.flatMap(sec_identity_create)
        listener = try NWListener.opened({
            guard let own else { return .loopback() }
            let o = NWProtocolTLS.Options()
            sec_protocol_options_set_local_identity(o.securityProtocolOptions, own)
            return .loopback(NWParameters(tls: o))
        }, on: queue, ports: ports) { [weak self] c in
            guard let self, !lock.withLock({ away }) else { return c.cancel() }
            track(c); c.start(queue: queue); read(c, Data())
        }
    }
    deinit {
        listener.cancel()
        let active = lock.withLock { let all = Array(open.values); open.removeAll(); return all }
        active.forEach { $0.cancel() }
    }
    private func track(_ c: NWConnection) { lock.withLock { open[ObjectIdentifier(c)] = c } }
    private func close(_ c: NWConnection) {
        let was = lock.withLock { () -> Bool in
            let yes = open.removeValue(forKey: ObjectIdentifier(c)) != nil
            if yes { closeCount += 1 }
            return yes
        }
        c.cancel()
        if was { Self.tell() }
    }
    func add(_ reply: Reply...) { lock.withLock { replies += reply } }
    /// Answers `/v1/models` with this list from now on.
    func models(_ body: String) { lock.withLock { list = body } }
    /// Answers a path, without its query, in a way of the test's own.
    func on(_ path: String, _ answer: @escaping @Sendable (Request) -> Reply) { lock.withLock { own[path] = answer } }
    /// How a path is answered now, so that a test can put it back.
    func handler(_ path: String) -> (@Sendable (Request) -> Reply)? { lock.withLock { own[path] } }

    /// From now on every connection is turned away, as by a computer that is off.
    func sleep(_ now: Bool) { lock.withLock { away = now } }

    /// Keeps requests to a path waiting, so that a test can look at what the app shows in the meantime.
    func hold(_ path: String) { lock.withLock { held[path] = [] } }
    /// How many requests to a held path wait.
    func waiting(_ path: String) -> Int { lock.withLock { held[path]?.count ?? 0 } }
    func release(_ path: String) { lock.withLock { held.removeValue(forKey: path) ?? [] }.forEach { queue.async(execute: $0) } }

    private func read(_ c: NWConnection, _ had: Data, continued: Bool = false) {
        c.receive(minimumIncompleteLength: 1, maximumLength: 1 << 20) { [weak self] data, _, end, error in
            guard let self else { c.cancel(); return }
            if error != nil { close(c); return }
            var all = had
            if let data { all.append(data) }
            guard let head = all.range(of: Data("\r\n\r\n".utf8)) else { if end { close(c) } else { read(c, all, continued: continued) }; return }
            let lines = String(decoding: all[..<head.lowerBound], as: UTF8.self).components(separatedBy: "\r\n")
            let headers = Dictionary(lines.dropFirst().compactMap { l in l.firstIndex(of: ":").map { (l[..<$0].lowercased(), l[l.index(after: $0)...].trimmingCharacters(in: .whitespaces)) } }, uniquingKeysWith: { a, _ in a })
            let body = all[head.upperBound...]
            guard body.count >= Int(headers["content-length"] ?? "0") ?? 0 else {
                if end { close(c); return }
                if !continued, headers["expect"]?.lowercased() == "100-continue" {
                    c.send(content: Data("HTTP/1.1 100 Continue\r\n\r\n".utf8), completion: .contentProcessed { _ in })
                    read(c, all, continued: true)
                } else {
                    read(c, all, continued: continued)
                }
                return
            }
            let first = lines[0].split(separator: " ").map(String.init)
            let request = Request(method: first.first ?? "", path: first.dropFirst().first ?? "", headers: headers, body: String(decoding: body, as: UTF8.self), bytes: Data(body))
            if request.path.hasPrefix("/v1/realtime"), headers["upgrade"]?.lowercased() == "websocket", let talks = realtime {
                lock.withLock { kept.append(request); _ = open.removeValue(forKey: ObjectIdentifier(c)) }
                return talks.serve(c, request, queue)
            }
            let go: @Sendable () -> Void = { [weak self] in guard let self else { c.cancel(); return }; send(answer(request), c) }
            if lock.withLock({ held[request.path]?.append(go) != nil }) { Self.tell() } else { go() }
        }
    }

    /// The words of a request for speech.
    static func input(_ r: Request) -> String { (try? JSONSerialization.jsonObject(with: Data(r.body.utf8)) as? [String: Any])?["input"] as? String ?? "" }

    private static func tell() { NotificationCenter.default.post(name: changed, object: nil) }
    private func answer(_ r: Request) -> Reply {
        defer { Self.tell() }
        // An answer of a test's own may add another one.
        if let f = lock.withLock({ kept.append(r); return own[String(r.path.prefix { $0 != "?" })] }) { return f(r) }
        return lock.withLock {
            switch r.path {
            case "/v1/models": return .json(200, list)
            case "/v1/audio/voices": return .json(200, #"{"voices":["anna","ben"]}"#)
            case "/v1/audio/transcriptions": return .json(200, #"{"text":"How long is the platform?"}"#)
            // As the engine that was measured: a long stretch without a mark is refused.
            case "/v1/audio/speech" where Self.input(r).split(whereSeparator: { ",.;:!?".contains($0) }).contains { $0.count > 215 }: return .json(400, #"{"error":{"message":"Pocket sentence exceeds chunk capacity"}}"#)
            case "/v1/audio/speech": return Reply(type: "audio/pcm", pieces: [Data(count: 24_000)])
            case "/v1/images/generations": return .json(200, #"{"data":[{"b64_json":"iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJRU5ErkJggg=="}]}"#)
            case "/v1/chat/completions": return Self.aside(r.body) ? .words("no") : replies.isEmpty ? .words("Nothing more to say.") : replies.removeFirst()
            default:
                print("Stand-in \(id) on port \(listener.port?.rawValue ?? 0) was asked for \(r.path) of \(r.headers["host"] ?? "no host"), which it does not have. It has \(own.keys.sorted()).")
                return .json(404, "{}")
            }
        }
    }

    /// Drains until the peer closes its write side after our FIN so `cancel()` does not send a TCP RST while the peer reads.
    private func drain(_ c: NWConnection) {
        c.receive(minimumIncompleteLength: 1, maximumLength: 65_536) { [weak self] _, _, end, error in
            guard let self else { c.cancel(); return }
            if end || error != nil { close(c) } else { drain(c) }
        }
    }

    private func send(_ r: Reply, _ c: NWConnection) {
        if r.silent { close(c); return }
        let size = r.drops || r.endless ? "Transfer-Encoding: chunked" : "Content-Length: \(r.pieces.reduce(0) { $0 + $1.count })"
        let head = Data("HTTP/1.1 \(r.code) X\r\nContent-Type: \(r.type)\r\n\(size)\r\n\(Self.mark): \(id)\r\n\(r.headers.map { "\($0): \($1)\r\n" }.joined())Connection: close\r\n\r\n".utf8)
        let finish: @Sendable () -> Void = { [weak self] in
            c.send(content: nil, contentContext: .finalMessage, isComplete: true, completion: .contentProcessed { [weak self] _ in
                guard let self else { c.cancel(); return }
                drain(c)
            })
        }
        if r.endless {
            c.send(content: head, completion: .contentProcessed { _ in })
            // The peer closing its write side is how a cancelled request reaches the stand-in.
            c.receive(minimumIncompleteLength: 1, maximumLength: 65_536) { [weak self] _, _, end, error in
                guard let self else { c.cancel(); return }
                if end || error != nil { self.close(c) }
            }
            let pieces = r.pieces
            func more(_ i: Int) {
                guard lock.withLock({ open[ObjectIdentifier(c)] != nil }) else { return }
                let p = pieces[i % pieces.count]
                let frame = Data("\(String(p.count, radix: 16))\r\n".utf8) + p + Data("\r\n".utf8)
                c.send(content: frame, contentContext: .defaultMessage, isComplete: false, completion: .contentProcessed { [weak self] error in
                    guard let self else { c.cancel(); return }
                    if error != nil { self.close(c); return }
                    queue.asyncAfter(deadline: .now() + r.gap) { more(i + 1) }
                })
            }
            more(0)
            return
        }
        if !r.drops, r.gap == 0 {
            let payload = head + r.pieces.reduce(Data(), +)
            c.send(content: payload, contentContext: .finalMessage, isComplete: true, completion: .contentProcessed { [weak self] _ in
                guard let self else { c.cancel(); return }
                drain(c)
            })
            return
        }
        c.send(content: head, completion: .contentProcessed { _ in })
        if r.pieces.isEmpty { finish(); return }
        // A gap is the pace of a slow server, which is what such a test is about. The end goes with the last piece.
        for (i, p) in r.pieces.enumerated() {
            queue.asyncAfter(deadline: .now() + r.gap * Double(i)) {
                let body = r.drops ? Data("\(String(p.count, radix: 16))\r\n".utf8) + p + Data("\r\n".utf8) : p
                c.send(content: body, completion: .contentProcessed { _ in })
                if i == r.pieces.count - 1 { finish() }
            }
        }
    }
}

extension NWParameters {
    /// For a listener of a test that is only called from this machine. One on every interface waits for a network path, and a machine
    /// that has none (a CI runner) leaves it waiting until `open` gives up with "Operation timed out".
    /// It holds 127.0.0.1 itself: the system gives a listener on every address also a port that another program holds on 127.0.0.1, and then
    /// that program answers the test. On 24 Dec 2026 a virtual machine of the Mac answered for a tool server, with 200 and no tools.
    nonisolated static func loopback(_ base: NWParameters = .tcp) -> NWParameters {
        base.requiredInterfaceType = .loopback
        base.requiredLocalEndpoint = .hostPort(host: .ipv4(.loopback), port: .any)
        return base
    }
}

extension NWListener {
    /// Starts and returns once the port is open, or throws why it is not. A machine that runs all the tests at once can take seconds to open one, so the
    /// bound is only for a listener that neither opens nor fails.
    nonisolated func open(on queue: DispatchQueue, within seconds: Int = 60) throws {
        final class Fault: @unchecked Sendable {
            private let lock = NSLock()
            private var e: NWError?
            var error: NWError? { get { lock.withLock { e } } set { lock.withLock { e = newValue } } }
        }
        let ended = DispatchSemaphore(value: 0), fault = Fault()
        stateUpdateHandler = {
            switch $0 {
            case .ready: ended.signal()
            case .failed(let e): fault.error = e; ended.signal()
            case .waiting(let e): fault.error = e
            default: break
            }
        }
        start(queue: queue)
        guard ended.wait(timeout: .now() + .seconds(seconds)) == .success else { throw fault.error ?? NWError.posix(.ETIMEDOUT) }
        if let e = fault.error, port == nil { throw e }
    }

    /// An open listener. A listener of a loaded runner is sometimes left with no word at all, as a port that is never opened, and waiting longer does
    /// not help it. So the same time is spent as `tries` fresh listeners; the error of the last one is thrown only when none of them opens.
    ///
    /// A port is given out once in a run. The system hands the port of a listener that ended to the next one, and a late request to the first test's
    /// server was then answered by the server of another test.
    nonisolated static func opened(_ params: () -> NWParameters, on queue: DispatchQueue, tries: Int = 3, within seconds: Int = 20, ports: Ports = .run,
        _ connected: @escaping @Sendable (NWConnection) -> Void) throws -> NWListener {
        var last: Error = NWError.posix(.ETIMEDOUT), failed = 0, again = 0
        while failed < tries, again < 100 {
            let l = try NWListener(using: params(), on: .any)
            l.newConnectionHandler = connected
            do {
                try l.open(on: queue, within: seconds)
                if ports.first(l.port?.rawValue ?? 0) { return l }
                l.cancel(); again += 1; last = NWError.posix(.EADDRINUSE)
            } catch { l.cancel(); failed += 1; last = error }
        }
        throw last
    }

    /// The ports that listeners of this run had.
    nonisolated class Ports: @unchecked Sendable {
        static let run = Ports()
        private let lock = NSLock()
        private var had: Set<UInt16> = []
        /// Whether nobody had `port` before.
        func first(_ port: UInt16) -> Bool { lock.withLock { had.insert(port).inserted } }
    }
}
