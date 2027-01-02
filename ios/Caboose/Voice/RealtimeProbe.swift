import CryptoKit
import Foundation
import Network

/// What one realtime probe found. `unknown` is a timeout or a connection that did not answer: ask again with the next list.
nonisolated enum ProbeAnswer: String, Sendable { case yes, no, refused, unknown }

/// How long a refused session counts: not at all, until the list of the server loads again, a day, or until the key is another one.
nonisolated enum RealtimeNo: String, Sendable { case passes, list, day, key }

/// The rules shared by both phones for finding realtime voice on any OpenAI-compatible server. Stated facts need no probe, names
/// only order the probed models, and the probe result is the fact.
nonisolated enum RealtimeProbeRules {
    static let maximum = 6
    static let spread = Duration.milliseconds(200)
    static let timeout = Duration.seconds(3)
    static let day: TimeInterval = 86_400
    private static let hint = "(realtime|real-time|audio|voice|live|speech|talk|omni)"

    /// Whether the model list `body` says that `model` is not loaded yet: Roundhouse states it for a model, and for an alias by its members,
    /// others in the row. False where nothing is said.
    static func loads(_ body: String, _ model: String) -> Bool {
        let rows = Dictionary((JSON.parse(body)?["data"]?.items ?? []).compactMap { r in r["id"]?.text.map { ($0, r) } }) { a, _ in a }
        func state(_ id: String) -> String? { rows[id].flatMap { $0["roundhouse"]?["state"]?.text ?? $0["status"]?["value"]?.text ?? $0["state"]?.text } }
        if let own = state(model) { return waits.contains(own) }
        guard let to = rows[model]?["roundhouse"]?["target"] else { return false }
        let behind = (to["members"]?.items?.compactMap(\.text) ?? [to["model"]?.text].compactMap(\.self)).compactMap(state)
        return !behind.isEmpty && behind.allSatisfy(waits.contains)
    }
    private static let waits: Set = ["on_demand", "loading", "unloaded", "not-loaded"]

    /// A server that says nothing until the bound of the opening.
    static let silent = "timeout"
    /// A server that took the socket and closed it before the session opened, see `Refusals.refuse`.
    static let closed = "closed"
    /// Codes and types of the realtime API's error event: a refused key, what passes though the request is called invalid, and what the
    /// server cannot do. Any other one may pass.
    private static let keys: Set = ["invalid_api_key", "authentication_error"]
    private static let passing: Set = ["rate_limit_exceeded", "rate_limit_error", "insufficient_quota"]
    private static let cannot: Set = ["invalid_request_error", "not_found_error", "not_implemented", "unsupported_model", "model_not_found", RealtimeTalk.turnsOff, RealtimeTalk.noSound]

    /// The one rule for what a refusal is worth. `status` is that of a refused upgrade, 0 without one; `code` is that of an error event, see
    /// `code`. A 403 says nothing of the key: it may be the model's, or that of something between.
    static func no(_ status: Int, _ code: String = "") -> RealtimeNo {
        if status == 401 || status == 0 && keys.contains(code) { return .key }
        if status == 402 || status == 408 || status == 429 || status >= 500 && status != 501 { return .passes }
        if status > 0 || cannot.contains(code) { return .day }
        return code == silent ? .list : .passes
    }

    /// What an error event is judged by: its code or its type, whichever `no` knows, the key and what passes first. Servers send many codes
    /// with the type `invalid_request_error`, such as `invalid_value`, which only the type tells to last.
    static func code(_ e: JSON) -> String {
        let said = [e["error"]?["code"]?.text, e["error"]?["type"]?.text].compactMap { $0 }.filter { !$0.isEmpty }
        return said.first { keys.contains($0) || passing.contains($0) } ?? said.first { cannot.contains($0) } ?? said.first ?? "error"
    }

    /// What the person reads when an answer was lost to the error `code`, in the words a chat has for it.
    static func lostLine(_ code: String) -> String? { code.isEmpty ? nil : passing.contains(code) ? ServerError.busy : ServerError.fault }

    private static func kept(_ no: RealtimeNo) -> ProbeAnswer {
        switch no {
        case .key: .refused
        case .day: .no
        case .list, .passes: .unknown
        }
    }

    /// An upgrade, or an error that names the model or the session: yes. Without one the refusal counts as `no` says.
    static func endpoint(upgraded: Bool, status: Int, said: String, timedOut: Bool = false) -> ProbeAnswer {
        if timedOut { return .unknown }
        if upgraded { return .yes }
        if status == 401 { return .refused }
        if status == 404 || status == 405 { return .no }
        return said.lowercased().contains("model") || said.lowercased().contains("session") ? .yes : kept(no(status))
    }

    /// A model probe is yes only when the session opened at `session.created`; a timeout is unknown and a refusal counts as `no` says.
    static func model(sessionCreated: Bool, status: Int, timedOut: Bool = false, code: String = "") -> ProbeAnswer {
        if timedOut { return .unknown }
        return sessionCreated ? .yes : kept(no(status, code))
    }

    /// The chat prefix of a server is the realtime prefix: `/v1/chat/completions` gives `/v1/realtime`, `/chat/completions` gives `/realtime`.
    static func realtimePath(_ chat: String) -> String {
        var c = chat
        while c.hasSuffix("/") { c.removeLast() }
        if c.hasSuffix("/chat/completions") { return String(c.dropLast("/chat/completions".count)) + "/realtime" }
        if c.hasSuffix("/completions") { return String(c.dropLast("/completions".count)) + "/realtime" }
        if c.hasSuffix("/chat") { return String(c.dropLast("/chat".count)) + "/realtime" }
        return String(c[..<(c.lastIndex(of: "/") ?? c.startIndex)]) + "/realtime"
    }

    /// Rows that state audio come first, then names only order the rest. A name is never the fact.
    static func order(_ models: [ServerModel]) -> [ServerModel] {
        func rank(_ m: ServerModel) -> Int {
            if m.audio == true { return 0 }
            let text = (m.id + " " + (m.named ?? "")).lowercased()
            return text.range(of: hint, options: .regularExpression) != nil ? 1 : 2
        }
        let all = models.enumerated().filter { $0.element.kind == Job.chat.kind || $0.element.audio == true }
        return Array(all.sorted { a, b in
            let ra = rank(a.element), rb = rank(b.element)
            return ra == rb ? a.offset < b.offset : ra < rb
        }.map(\.element).prefix(maximum))
    }

    /// Candidate llama.cpp chat rows that have not yet been voice-probed, ordered by the hint rule and bounded to `maximum`.
    static func voiceOrder(_ models: [ServerModel]) -> [ServerModel] {
        order(models.filter { $0.kind == Job.chat.kind && $0.llamaCpp == true && $0.ttsProbed != true })
    }

    /// A stable fingerprint of the rows a list states, without anything a probe added, so an unchanged list is never probed twice.
    static func fingerprint(_ models: [ServerModel]) -> String {
        let text = models.map { m in
            [m.id, m.named ?? "", m.kind, m.audio == true ? "1" : "0", m.vision.map { $0 ? "true" : "false" } ?? "", m.tools.map { $0 ? "true" : "false" } ?? "", (m.wires ?? []).joined(separator: ",")].joined(separator: "\u{1f}")
        }.joined(separator: "\u{1e}")
        return SHA256.hash(data: Data(text.utf8)).map { String(format: "%02x", $0) }.joined()
    }
}

extension Realtime {
    /// Where the session of `model` opens below `base` with the server's own realtime path.
    static func endpoint(_ base: String, path: String = Realtime.path, model: String? = nil) -> URL? {
        guard var c = URLComponents(string: base.trimmingCharacters(in: CharacterSet(charactersIn: "/")) + path) else { return nil }
        c.scheme = c.scheme == "https" ? "wss" : c.scheme == "http" ? "ws" : c.scheme
        if let model { c.queryItems = [URLQueryItem(name: "model", value: model)] }
        return c.url
    }
}

/// Probes on the wire: a WebSocket upgrade that closes at once, never sending audio or session.update.
nonisolated enum RealtimeProbeWire {
    static func endpoint(_ url: URL, key: String, timeout: Duration = RealtimeProbeRules.timeout) async -> ProbeAnswer {
        guard ServerKey.fits(key) else { return .unknown }
        return await race(timeout) { await Handshake(url: url, key: key).run() }
    }

    static func model(_ url: URL, key: String, timeout: Duration = RealtimeProbeRules.timeout) async -> ProbeAnswer {
        guard ServerKey.fits(key) else { return .unknown }
        let socket = RealtimeSocket(url, key: key)
        return await race(timeout) {
            await withTaskCancellationHandler {
                let stream = socket.open()
                do {
                    for try await e in stream {
                        switch e["type"]?.text {
                        case "session.created": socket.close(); return .yes
                        case "error": socket.close(); return RealtimeProbeRules.model(sessionCreated: false, status: 0, code: RealtimeProbeRules.code(e))
                        default: break
                        }
                    }
                    socket.close(); return .unknown
                } catch let f as RealtimeFault {
                    socket.close(); return RealtimeProbeRules.model(sessionCreated: false, status: f.status ?? 0)
                } catch {
                    socket.close(); return .unknown
                }
            } onCancel: { socket.close() }
        }
    }

    private static func race(_ limit: Duration, _ work: @escaping @Sendable () async -> ProbeAnswer) async -> ProbeAnswer {
        await withTaskGroup(of: ProbeAnswer.self) { group in
            group.addTask { await work() }
            group.addTask { try? await Task.sleep(for: limit); return .unknown }
            let first = await group.next() ?? .unknown
            group.cancelAll()
            return first
        }
    }

    /// A plain WebSocket handshake so that HTTP status and an error body that names the model or the session can be read. It closes
    /// as soon as the 101 answer is seen.
    private final class Handshake: @unchecked Sendable {
        private let connection: NWConnection
        private let queue = DispatchQueue(label: "realtime-probe")
        private let lock = NSLock()
        private var buffer = Data(), done = false
        private var continuation: CheckedContinuation<ProbeAnswer, Never>?
        private let request: String

        init(url: URL, key: String) {
            let c = URLComponents(url: url, resolvingAgainstBaseURL: false)
            let secure = c?.scheme == "wss" || c?.scheme == "https"
            let host = c?.host ?? "", port = c?.port ?? (secure ? 443 : 80)
            var tls: NWProtocolTLS.Options?
            if secure { let t = NWProtocolTLS.Options(); sec_protocol_options_set_min_tls_protocol_version(t.securityProtocolOptions, .TLSv12); sec_protocol_options_set_tls_server_name(t.securityProtocolOptions, host); tls = t }
            self.connection = NWConnection(host: NWEndpoint.Host(host), port: NWEndpoint.Port(rawValue: UInt16(port))!, using: tls.map { NWParameters(tls: $0, tcp: .init()) } ?? .tcp)
            let path = (c?.percentEncodedPath.isEmpty == false ? c!.percentEncodedPath : "/") + (c?.percentEncodedQuery.map { "?" + $0 } ?? "")
            let hostLine = port == (secure ? 443 : 80) ? host : "\(host):\(port)"
            let nonce = Data((0..<16).map { _ in UInt8.random(in: 0...255) }).base64EncodedString()
            var lines = ["GET \(path) HTTP/1.1", "Host: \(hostLine)", "Upgrade: websocket", "Connection: Upgrade",
                         "Sec-WebSocket-Key: \(nonce)", "Sec-WebSocket-Version: 13", "User-Agent: \(Server.agent)"]
            if !key.isEmpty { lines.append("Authorization: Bearer \(key)") }
            request = lines.joined(separator: "\r\n") + "\r\n\r\n"
        }

        func run() async -> ProbeAnswer {
            await withTaskCancellationHandler {
                await withCheckedContinuation { c in
                    lock.withLock { if done { c.resume(returning: .unknown); return }; continuation = c }
                    connection.stateUpdateHandler = { [weak self] s in
                        switch s {
                        case .ready: self?.send()
                        case .failed: self?.finish(.unknown)
                        default: break
                        }
                    }
                    connection.start(queue: queue)
                }
            } onCancel: { finish(.unknown) }
        }

        private func send() {
            connection.send(content: Data(request.utf8), completion: .contentProcessed { [weak self] e in
                if e != nil { self?.finish(.unknown) } else { self?.receive() }
            })
        }

        private func receive() {
            connection.receive(minimumIncompleteLength: 1, maximumLength: 65_536) { [weak self] data, _, complete, error in
                guard let self else { return }
                if let data { lock.withLock { buffer.append(data) } }
                if let answer = consider(final: complete || error != nil) { finish(answer); return }
                if error != nil { finish(.unknown); return }
                if complete { finish(.unknown); return }
                receive()
            }
        }

        private func consider(final: Bool) -> ProbeAnswer? {
            let data = lock.withLock { buffer }
            guard let head = data.range(of: Data("\r\n\r\n".utf8)) else { return nil }
            let lines = String(decoding: data[..<head.lowerBound], as: UTF8.self).components(separatedBy: "\r\n")
            let parts = (lines.first ?? "").split(separator: " ").map(String.init)
            guard parts.count >= 2, let status = Int(parts[1]) else { return final ? .unknown : nil }
            if status == 101 { return .yes }
            if status == 404 || status == 405 || status == 401 { return RealtimeProbeRules.endpoint(upgraded: false, status: status, said: "") }
            let bodyData = data[head.upperBound...]
            let body = String(decoding: bodyData, as: UTF8.self)
            var length: Int?
            for line in lines.dropFirst() {
                guard let colon = line.firstIndex(of: ":") else { continue }
                if line[..<colon].trimmingCharacters(in: .whitespaces).lowercased() == "content-length" {
                    length = Int(line[line.index(after: colon)...].trimmingCharacters(in: .whitespaces))
                }
            }
            if let length, bodyData.count >= length { return RealtimeProbeRules.endpoint(upgraded: false, status: status, said: body) }
            if body.lowercased().contains("model") || body.lowercased().contains("session") { return .yes }
            return final ? RealtimeProbeRules.endpoint(upgraded: false, status: status, said: body) : nil
        }

        private func finish(_ a: ProbeAnswer) {
            let c: CheckedContinuation<ProbeAnswer, Never>? = lock.withLock {
                guard !done else { return nil }
                done = true; let c = continuation; continuation = nil; return c
            }
            connection.cancel()
            c?.resume(returning: a)
        }
    }
}

/// The background search for realtime voice on any OpenAI-compatible server. A server is asked once per address and key whether it has
/// a realtime endpoint; when the list states nothing, models are probed a bounded number at a time and a model that opened a session is
/// marked realtime exactly as a stated one is. Results are kept like refusals, see `RealtimeProbeRules.no`: what passes is asked
/// again with the next list.
@MainActor final class RealtimeProbe {
    static let shared = RealtimeProbe()
    private struct Memo { var answer: ProbeAnswer, until: Date, key: String }
    private var servers: [String: Memo] = [:], models: [String: Memo] = [:]
    private var books: [String: Set<String>] = [:]
    private var active: [String: Task<Void, Never>] = [:]
    /// Who else waits for a look that runs already, such as a page that was left and opened again.
    private var waiting: [String: [([String: [String]], String) -> Void]] = [:]
    private var waitingVoices: [String: [([String: [String]], String) -> Void]] = [:]
    /// For tests: a clock and bounds they can move.
    var now: () -> Date = { .now }
    var timeout: Duration = RealtimeProbeRules.timeout
    var spread: Duration = RealtimeProbeRules.spread

    private var asked: Set<String> = []
    /// The lists a look was begun for.
    private var begun: Set<String> = []
    /// The unchanged llama.cpp lists already probed for `/props` voices in this run.
    private var voiceProbed: Set<String> = []
    /// Whether a look for this list was begun, by the page for adding the server or by a check.
    func looked(_ url: String, _ list: ModelList, key: String) -> Bool { begun.contains(bookKey(url, hash(key), source(list))) }
    func forget() { asked = []; begun = []; voiceProbed = []; servers = [:]; models = [:]; books = [:]; active = [:]; waiting = [:]; waitingVoices = [:] }

    private func hash(_ key: String) -> String { SHA256.hash(data: Data(key.utf8)).map { String(format: "%02x", $0) }.joined() }
    private func source(_ l: ModelList) -> String { l.source ?? RealtimeProbeRules.fingerprint(l.models) }
    private func bookKey(_ url: String, _ hash: String, _ source: String) -> String { "\(url)|\(hash)|\(source)" }
    private func realtimePath(_ s: ModelServer, _ list: ModelList) -> String {
        let chat = s.service?.paths[.chat] ?? (list.bare == true ? "/chat/completions" : "/v1/chat/completions")
        return RealtimeProbeRules.realtimePath(chat)
    }

    private func needsProbe(_ list: ModelList) -> Bool {
        if list.models.isEmpty { return false }
        // What the list states is a fact and needs no probe.
        if list.models.contains(where: { $0.realtime == true && $0.realtimeProbed != true }) { return false }
        // An unchanged list that already found a realtime model is not probed again.
        if !(list.probed ?? []).isEmpty || list.models.contains(where: { $0.realtime == true && $0.realtimeProbed == true }) { return false }
        return true
    }

    private func serverMemo(_ url: String, _ kh: String) -> ProbeAnswer? {
        guard let m = servers[url], m.key == kh, m.until > now() else { return nil }
        return m.answer
    }
    private func modelMemo(_ url: String, _ id: String, _ kh: String) -> ProbeAnswer? {
        guard let m = models["\(url)|\(id)"], m.key == kh, m.until > now() else { return nil }
        return m.answer
    }
    private func saveModel(_ url: String, _ id: String, _ answer: ProbeAnswer, _ kh: String) {
        models["\(url)|\(id)"] = Memo(answer: answer, until: answer == .refused ? .distantFuture : now().addingTimeInterval(RealtimeProbeRules.day), key: kh)
    }

    /// The voices the server names for each model that talks. With one it reads text aloud too.
    private func voices(_ s: ModelServer, _ list: ModelList, _ key: String, _ ids: [String]) async -> [String: [String]] {
        asked.insert(s.url)
        let server = Server(url: s.url, key: key, list: list)
        var all: [String: [String]] = [:]
        for id in ids { all[id] = await first(within: timeout) { await server.voices(of: id) } ?? [] }
        return all
    }

    /// Starts the probe beside the screen, if this list still has something to ask. `apply` gets the models that opened a session, each with its voices; `applyVoices` gets TTS-only llama.cpp models whose `/props` named voices.
    func consider(_ s: ModelServer, _ list: ModelList, key: String, apply: @escaping ([String: [String]], String) -> Void, applyVoices: (([String: [String]], String) -> Void)? = nil) {
        // Found by an earlier version, which did not ask for the voices: they are asked for once while the app runs.
        let unasked = list.probed?.isEmpty == false && !list.models.contains(where: \.speaks) && !asked.contains(s.url)
        let runRealtime = needsProbe(list) || unasked
        let src = source(list), kh = hash(key), k = bookKey(s.url, kh, src)
        let runVoices = applyVoices != nil && !RealtimeProbeRules.voiceOrder(list.models).isEmpty && !voiceProbed.contains(k)
        guard runRealtime || runVoices else { return }
        let path = realtimePath(s, list)
        begun.insert(k)
        guard active[k] == nil else {
            waiting[k, default: []].append(apply)
            if let applyVoices { waitingVoices[k, default: []].append(applyVoices) }
            return
        }
        let task = Task { @MainActor [weak self] in
            guard let self else { return }
            let found = runRealtime ? await self.look(s, list, key, path, k, kh, unasked) : [:]
            let skip = Set(found.keys).union(unasked ? Set(list.probed ?? []) : [])
            let voiced = runVoices && !Task.isCancelled ? await self.lookVoices(s, list, key, k, skip: skip) : [:]
            let more = self.waiting.removeValue(forKey: k) ?? []
            let moreVoices = self.waitingVoices.removeValue(forKey: k) ?? []
            self.active[k] = nil
            if !found.isEmpty { for tell in [apply] + more { tell(found, src) } }
            if !voiced.isEmpty { for tell in [applyVoices].compactMap(\.self) + moreVoices { tell(voiced, src) } }
            // This look may have run out of time. What is known by now is not asked again.
            if !Task.isCancelled, (found.isEmpty && !more.isEmpty) || (!runVoices && !moreVoices.isEmpty) {
                let rtMore = found.isEmpty ? more : []
                let voiceRetry: (([String: [String]], String) -> Void)? = moreVoices.isEmpty ? nil : { all, src in for tell in moreVoices { tell(all, src) } }
                self.consider(s, list, key: key, apply: { all, src in for tell in rtMore { tell(all, src) } }, applyVoices: voiceRetry)
            }
        }
        active[k] = task
    }
    /// Queries `/props?model=<id>` for bounded llama.cpp chat rows not already asked in this pass.
    private func lookVoices(_ s: ModelServer, _ list: ModelList, _ key: String, _ k: String, skip: Set<String>) async -> [String: [String]] {
        let ordered = RealtimeProbeRules.voiceOrder(list.models)
        guard !ordered.isEmpty else { return [:] }
        let candidates = ordered.filter { !skip.contains($0.id) }
        guard !candidates.isEmpty else {
            if !Task.isCancelled { voiceProbed.insert(k) }
            return [:]
        }
        let server = Server(url: s.url, key: key, list: list)
        var found: [String: [String]] = [:]
        var firstAttempt = true
        for m in candidates {
            if Task.isCancelled { return [:] }
            if !firstAttempt { try? await Task.sleep(for: spread) }
            if Task.isCancelled { return [:] }
            firstAttempt = false
            let v = await first(within: timeout) { await server.voices(of: m.id) } ?? []
            if !v.isEmpty { found[m.id] = v }
        }
        if !Task.isCancelled { voiceProbed.insert(k) }
        return found
    }
    /// The models that open a session, each with its voices.
    private func look(_ s: ModelServer, _ list: ModelList, _ key: String, _ path: String, _ k: String, _ kh: String, _ unasked: Bool) async -> [String: [String]] {
        if unasked {
            let v = await voices(s, list, key, list.probed ?? [])
            return v.values.contains { !$0.isEmpty } ? v : [:]
        }
        let endpoint: ProbeAnswer
        if let cached = serverMemo(s.url, kh) { endpoint = cached }
        else {
            guard let url = URL(string: s.url.trimmingCharacters(in: CharacterSet(charactersIn: "/")) + path) else { return [:] }
            endpoint = await RealtimeProbeWire.endpoint(url, key: key, timeout: timeout)
            if endpoint != .unknown { servers[s.url] = Memo(answer: endpoint, until: endpoint == .refused ? .distantFuture : now().addingTimeInterval(RealtimeProbeRules.day), key: kh) }
        }
        if endpoint != .yes { return [:] }
        var found = Set<String>()
        var first = true
        for m in RealtimeProbeRules.order(list.models) {
            if Task.isCancelled { return [:] }
            let id = m.id
            if let memo = modelMemo(s.url, id, kh) {
                if memo == .yes { found.insert(id) }
                continue
            }
            var started = books[k] ?? []
            if !started.contains(id) {
                guard started.count < RealtimeProbeRules.maximum else { continue }
                started.insert(id); books[k] = started
            }
            if !first { try? await Task.sleep(for: spread) }
            first = false
            guard let url = Realtime.endpoint(s.url, path: path, model: id) else { continue }
            let answer = await RealtimeProbeWire.model(url, key: key, timeout: timeout)
            if answer != .unknown { saveModel(s.url, id, answer, kh) }
            if answer == .yes { found.insert(id) }
        }
        return found.isEmpty ? [:] : await voices(s, list, key, found.sorted())
    }

    /// Waits for every probe that has started. For tests.
    func idle() async {
        while !active.isEmpty { let tasks = Array(active.values); for t in tasks { await t.value } }
    }
}
