import CryptoKit
import Foundation
import Network

/// A realtime model for tests, behind `StandIn`: it speaks OpenAI's GA realtime events over a WebSocket of its own making on the
/// connection the stand-in took. Each turn begins once it has heard enough sound, so the app's microphone, or the WAV files that stand in
/// for it, drive it as a person would.
nonisolated final class RealtimeStandIn: @unchecked Sendable {
    struct Turn: Sendable {
        var heard: String
        /// A tool it calls before it answers, with its arguments.
        var call: (name: String, arguments: String)?
        var answer: String
        /// How long the answer sounds.
        var seconds = 3.0
        /// The time between two of its words. By itself all of them come at once.
        var pause = 0.0
        /// What the person said is written down only after the answer, as it was once on Roundhouse.
        var late = false
        /// The answer after the next `response.create`, as after a call the model wrote into its words.
        var then: String?
        /// The answer goes on until it is cancelled. Only where the server hears no turns.
        var open = false
        /// The input item of the turn, once it began.
        var item = ""
    }
    /// A Roundhouse list with one model that states that it talks.
    static let models = #"{"object":"list","data":[{"id":"auto","owned_by":"roundhouse-alias","modality":"text","context_length":131072,"supported_parameters":["max_tokens","tools"],"architecture":{"input_modalities":["text","image"]},"roundhouse":{"kind":"alias"}},{"id":"talk-2b","name":"Talk 2B","owned_by":"roundhouse","modality":"text","context_length":32768,"roundhouse":{"caps":{"tools":true,"audio_in":true,"audio_out":true,"realtime":true,"vision":false}}},{"id":"transcribe","owned_by":"roundhouse-alias","modality":"audio"},{"id":"tts","owned_by":"roundhouse-alias","modality":"speech"}]}"#
    /// Sound it hears before a turn begins.
    static let enough = 24_000 * 2 * 4 / 10

    private let lock = NSLock()
    private var turns: [Turn]
    /// The error code it answers `session.update` with, to stand for a server that cannot open the session.
    private let refuse: String?
    private var seen: [String] = []
    private var updates: [String] = []
    private var items: [String] = []
    private var heardBytes = 0, busy = false, waiting: Turn?, pending: Turn?, count = 0
    /// It answers only when asked, as a server does with `create_response` false, and says so in `session.updated`.
    private let waits: Bool
    /// The models that can open a session, when a probe asks for other ones; nil means every model can.
    private let serves: Set<String>?
    /// Where it hears no turns, see `turnless`. `commits`: it takes an end of words. `crowded`: it has no time for any answer.
    private let hearsTurns: Bool, commits: Bool, crowded: Bool
    /// It closes right after it said that the session is open, as one that fails then.
    private let leaves: Bool
    private var started = false, turnOpen = false, hasAudio = false, results = false, asked = 0, taken = 0, responding: String?
    private var line: NWConnection?
    private var no: [String] = [], cancels: [String] = [], parts = 0

    init(_ turns: Turn..., refuse: String? = nil, waits: Bool = false, serves: Set<String>? = nil, hearsTurns: Bool = true, commits: Bool = true, crowded: Bool = false, leaves: Bool = false) {
        self.turns = turns; self.refuse = refuse; self.waits = waits; self.serves = serves; self.hearsTurns = hearsTurns; self.commits = commits; self.crowded = crowded; self.leaves = leaves
    }
    /// What it said no to, the responses it was told to cancel while it made them, and how many parts of sound came. Where it hears no turns.
    var errors: [String] { lock.withLock { no } }
    var cancelled: [String] { lock.withLock { cancels } }
    var sound: Int { lock.withLock { parts } }

    /// The network goes away in the middle of the talk.
    func drop() { if let c = lock.withLock({ line }) { c.send(content: Data([0x88, 2, 0x03, 0xf3]), completion: .contentProcessed { _ in }) } }

    /// The types of the events the app sent, in order, with each append once in a row.
    var events: [String] { lock.withLock { seen } }
    /// The `session.update` events, as they came.
    var sessions: [String] { lock.withLock { updates } }
    /// The `conversation.item.create` events, as they came.
    var created: [String] { lock.withLock { items } }

    func serve(_ c: NWConnection, _ r: StandIn.Request, _ queue: DispatchQueue) {
        let accept = Data(Insecure.SHA1.hash(data: Data(((r.headers["sec-websocket-key"] ?? "") + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").utf8))).base64EncodedString()
        c.send(content: Data("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: \(accept)\r\n\r\n".utf8), completion: .contentProcessed { _ in })
        let model = URLComponents(string: "http://x" + r.path)?.queryItems?.first { $0.name == "model" }?.value
        if let serves, let model, !serves.contains(model) {
            send(c, ["type": "error", "event_id": "e0", "error": ["type": "invalid_request_error", "code": "unsupported_model", "message": "no model \(model)"]])
            read(c, Data())
            return
        }
        lock.withLock { line = c }
        started = false; turnOpen = false; hasAudio = false; results = false; asked = 0; responding = nil
        send(c, #"{"type":"session.created","event_id":"e0","session":{"id":"s1","type":"realtime"}}"#)
        read(c, Data())
    }

    // MARK: Frames

    private func send(_ c: NWConnection, _ text: String, opcode: UInt8 = 1) {
        let p = Data(text.utf8)
        var f = Data([0x80 | opcode])
        if p.count < 126 { f.append(UInt8(p.count)) } else if p.count < 65_536 { f.append(126); f.append(UInt8(p.count >> 8)); f.append(UInt8(p.count & 0xff)) }
        else { f.append(127); for i in (0..<8).reversed() { f.append(UInt8((p.count >> (i * 8)) & 0xff)) } }
        c.send(content: f + p, completion: .contentProcessed { _ in })
    }
    private func send(_ c: NWConnection, _ j: [String: Any]) {
        send(c, String(decoding: try! JSONSerialization.data(withJSONObject: j), as: UTF8.self))
    }

    private func read(_ c: NWConnection, _ had: Data) {
        c.receive(minimumIncompleteLength: 1, maximumLength: 1 << 20) { [weak self] data, _, end, error in
            guard let self else { return }
            var buf = had
            if let data { buf.append(data) }
            while let (opcode, payload, used) = Self.frame(buf) {
                buf.removeFirst(used)
                switch opcode {
                case 1: take(c, payload)
                case 8: send(c, "", opcode: 8); c.cancel(); return
                case 9: send(c, String(decoding: payload, as: UTF8.self), opcode: 10)
                default: break
                }
            }
            if end || error != nil { c.cancel(); return }
            read(c, buf)
        }
    }
    /// One whole frame from the client, which masks it.
    private static func frame(_ b: Data) -> (UInt8, Data, Int)? {
        let d = [UInt8](b)
        guard d.count >= 2 else { return nil }
        var len = Int(d[1] & 0x7f), at = 2
        if len == 126 { guard d.count >= 4 else { return nil }; len = Int(d[2]) << 8 | Int(d[3]); at = 4 }
        else if len == 127 { guard d.count >= 10 else { return nil }; len = d[2..<10].reduce(0) { $0 << 8 | Int($1) }; at = 10 }
        let masked = d[1] & 0x80 != 0, key = masked ? Array(d[at..<min(d.count, at + 4)]) : []
        if masked { at += 4 }
        guard d.count >= at + len else { return nil }
        var p = Array(d[at..<(at + len)])
        if masked { for i in p.indices { p[i] ^= key[i % 4] } }
        return (d[0] & 0x0f, Data(p), at + len)
    }

    // MARK: Events

    private func take(_ c: NWConnection, _ payload: Data) {
        guard let e = try? JSONSerialization.jsonObject(with: payload) as? [String: Any], let type = e["type"] as? String else { return }
        let new = lock.withLock { let new = seen.last != type || type != "input_audio_buffer.append"; if new { seen.append(type) }; return new }
        if new { NotificationCenter.default.post(name: StandIn.changed, object: nil) }
        if !hearsTurns { return turnless(c, type, e, payload) }
        switch type {
        case "conversation.item.create":
            lock.withLock { items.append(String(decoding: payload, as: UTF8.self)) }
        case "session.update":
            lock.withLock { updates.append(String(decoding: payload, as: UTF8.self)) }
            if let refuse {
                send(c, ["type": "error", "event_id": "e1", "error": ["type": "invalid_request_error", "code": refuse, "message": "this dispatcher cannot tunnel WebSocket sessions"]])
                return
            }
            var session: [String: Any] = ["id": "s1", "type": "realtime"]
            if waits { session["audio"] = ["input": ["turn_detection": ["type": "server_vad", "silence_duration_ms": 500, "create_response": false]]] }
            send(c, ["type": "session.updated", "event_id": "e1", "session": session])
            // The code 1011: the server failed.
            if leaves { c.send(content: Data([0x88, 2, 0x03, 0xf3]), completion: .contentProcessed { _ in }) }
        case "input_audio_buffer.append":
            let n = Data(base64Encoded: e["audio"] as? String ?? "")?.count ?? 0
            let next: Turn? = lock.withLock {
                heardBytes += n
                guard !busy, heardBytes >= Self.enough, !turns.isEmpty else { return nil }
                busy = true; heardBytes = 0
                return turns.removeFirst()
            }
            if let next { begin(c, next) }
        case "response.create":
            if let t = lock.withLock({ let t = waiting; waiting = nil; return t }) { answer(c, t) }
            else if let t = lock.withLock({ let t = pending; pending = nil; return t }) { respond(c, t) }
        default: break
        }
    }

    private func id() -> String { lock.withLock { count += 1; return String(count) } }

    private func begin(_ c: NWConnection, _ t: Turn) {
        var t = t
        t.item = "u" + id()
        send(c, ["type": "input_audio_buffer.speech_started", "item_id": t.item, "audio_start_ms": 0])
        send(c, ["type": "input_audio_buffer.speech_stopped", "item_id": t.item, "audio_end_ms": 900])
        send(c, ["type": "input_audio_buffer.committed", "item_id": t.item])
        if !t.late { send(c, ["type": "conversation.item.input_audio_transcription.completed", "item_id": t.item, "content_index": 0, "transcript": t.heard]) }
        if waits { lock.withLock { pending = t } } else { respond(c, t) }
    }

    private func respond(_ c: NWConnection, _ t: Turn) {
        if let call = t.call {
            let r = "r" + id()
            send(c, ["type": "response.created", "response": ["id": r, "status": "in_progress"]])
            send(c, ["type": "response.function_call_arguments.done", "response_id": r, "call_id": "c\(r)", "name": call.name, "arguments": call.arguments])
            // A transcript that comes late comes after the call, and only once.
            var rest = t
            rest.late = false
            lock.withLock { waiting = rest }
            send(c, ["type": "response.done", "response": ["id": r, "status": "completed", "output": [["type": "function_call", "id": "f\(r)", "call_id": "c\(r)", "name": call.name, "arguments": call.arguments]]]])
            if t.late { send(c, ["type": "conversation.item.input_audio_transcription.completed", "item_id": t.item, "content_index": 0, "transcript": t.heard]) }
        } else {
            answer(c, t)
        }
    }

    private func answer(_ c: NWConnection, _ t: Turn) {
        let r = "r" + id(), item = "i" + id()
        send(c, ["type": "response.created", "response": ["id": r, "status": "in_progress"]])
        send(c, ["type": "response.output_item.added", "response_id": r, "item": ["id": item, "type": "message", "role": "assistant"]])
        // A quiet tone, so that the ring moves, in parts of 100 ms as a server sends them.
        let rate = 24_000.0, parts = Int(t.seconds * 10)
        for p in 0..<parts {
            let samples = (0..<2_400).map { i in Int16(2_000 * sin(2 * .pi * 220 * Double(p * 2_400 + i) / rate)) }
            send(c, ["type": "response.output_audio.delta", "response_id": r, "item_id": item, "delta": samples.withUnsafeBytes { Data($0) }.base64EncodedString()])
        }
        let words = t.answer.split(separator: " ", omittingEmptySubsequences: false).enumerated().map { $0.offset == 0 ? String($0.element) : " " + $0.element }
        guard t.pause > 0 else {
            for w in words { send(c, ["type": "response.output_audio_transcript.delta", "response_id": r, "item_id": item, "delta": w]) }
            return done(c, t, r, item)
        }
        for (i, w) in words.enumerated() {
            DispatchQueue.global().asyncAfter(deadline: .now() + Double(i) * t.pause) { [self] in
                send(c, ["type": "response.output_audio_transcript.delta", "response_id": r, "item_id": item, "delta": w])
                if i == words.count - 1 { done(c, t, r, item) }
            }
        }
    }
    private func done(_ c: NWConnection, _ t: Turn, _ r: String, _ item: String) {
        send(c, ["type": "response.done", "response": ["id": r, "status": "completed", "output": [["type": "message", "id": item, "role": "assistant"]]]])
        if t.late { send(c, ["type": "conversation.item.input_audio_transcription.completed", "item_id": t.item, "content_index": 0, "transcript": t.heard]) }
        if let then = t.then { lock.withLock { waiting = Turn(heard: t.heard, answer: then, seconds: 1, item: t.item) }; return }
        lock.withLock { busy = false }
    }
}

/// A server that hears no turns, with the rules of llama.cpp's `server-realtime.cpp` (29bf7a1b): it states `turn_detection` null, takes sound
/// into the conversation at once, takes only words of the user and outputs of calls as items, knows no truncate and no delete, and answers
/// only when it is asked. All of it runs on the queue of the connection.
nonisolated private extension RealtimeStandIn {
    func refuse(_ c: NWConnection, _ message: String, _ type: String = "invalid_request_error") {
        lock.withLock { no.append(message) }
        send(c, ["type": "error", "error": ["type": type, "code": NSNull(), "message": message]])
    }
    func commit(_ c: NWConnection) -> Bool {
        guard hasAudio else { refuse(c, "the buffer is empty", "input_audio_buffer_commit_empty"); return false }
        hasAudio = false; taken += 1
        send(c, ["type": "input_audio_buffer.committed", "item_id": "u\(taken)"])
        return true
    }
    func turnless(_ c: NWConnection, _ type: String, _ e: [String: Any], _ payload: Data) {
        let item = e["item"] as? [String: Any]
        switch type {
        case "session.update":
            if started { return refuse(c, "instructions cannot change") }
            lock.withLock { updates.append(String(decoding: payload, as: UTF8.self)) }
            let format: [String: Any] = ["type": "audio/pcm", "rate": 24_000]
            send(c, ["type": "session.updated", "session": ["audio": ["input": ["format": format, "turn_detection": NSNull()], "output": ["format": format]]]])
        case "input_audio_buffer.append":
            started = true; turnOpen = true; hasAudio = true
            lock.withLock { parts += 1 }
        case "input_audio_buffer.commit":
            if commits { _ = commit(c) } else { refuse(c, "unknown event type: \(type)") }
        case "input_audio_buffer.clear": send(c, ["type": "input_audio_buffer.cleared"])
        case "conversation.item.create":
            lock.withLock { items.append(String(decoding: payload, as: UTF8.self)) }
            if item?["type"] as? String == "function_call_output" {
                if turnOpen || asked == 0 { refuse(c, "a function call output must follow the response that called it") } else { results = true }
            } else if item?["role"] as? String == "user" { started = true; turnOpen = true }
            else { refuse(c, "only user messages") }
        case "response.create":
            if !turnOpen, !results { return refuse(c, "commit audio first", "conversation_empty") }
            if hasAudio, !commit(c) { return }
            turnOpen = false; results = false
            if crowded { return refuse(c, "rate limit reached", "rate_limit_error") }
            say(c)
        case "response.cancel":
            guard let r = responding else { return }
            responding = nil
            lock.withLock { cancels.append(r) }
            send(c, ["type": "response.done", "response": ["id": r, "status": "cancelled"]])
        default: refuse(c, "unknown event type: \(type)")
        }
    }
    func say(_ c: NWConnection) {
        guard var t = lock.withLock({ turns.first }) else { return refuse(c, "the test has no more answers") }
        asked += 1
        let r = "r\(asked)", i = "i\(asked)"
        send(c, ["type": "response.created", "response": ["id": r]])
        if let call = t.call {
            t.call = nil
            let rest = t
            lock.withLock { turns[0] = rest }
            send(c, ["type": "response.done", "response": ["id": r, "status": "completed", "output": [["type": "function_call", "call_id": "c\(asked)", "name": call.name, "arguments": call.arguments]]]])
            return
        }
        lock.withLock { _ = turns.removeFirst() }
        send(c, ["type": "response.output_item.added", "response_id": r, "item": ["id": i, "type": "message"]])
        send(c, ["type": "response.output_text.delta", "response_id": r, "item_id": i, "delta": t.answer])
        send(c, ["type": "response.output_audio.delta", "response_id": r, "item_id": i, "delta": Data(count: Int(t.seconds * 48_000)).base64EncodedString()])
        if t.open { responding = r } else { send(c, ["type": "response.done", "response": ["id": r, "status": "completed", "output": [["type": "message", "id": i]]]]) }
    }
}
