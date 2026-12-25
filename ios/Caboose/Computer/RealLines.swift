#if DEBUG
import ComputerLine
import Foundation
import Network
import Synchronization

/// The lines to real computers, one for each key. Nothing dials by itself: a line begins with the first question for its computer, rests while the
/// app is away, and is then dialed again. The Android app has the same.
nonisolated final class RealLines: ComputerMeeting {
    typealias Pairs = @Sendable (_ code: String, _ tunnel: Bool, _ stop: LineStop) async throws -> Paired
    typealias Opens = @Sendable (_ key: String, _ events: any LineEvents) throws -> PhoneLine

    private enum Place { case away, covered, front }
    private struct App {
        var at = Place.away
        /// How many times it went away.
        var gone = 0
        /// How many times something lay over it, or it went away.
        var hidden = 0
    }
    private let app = Watched(App())
    private let links = Mutex<[String: Link]>([:])
    private let model: String, back: Duration, tunnel: @Sendable () -> Bool, pairs: Pairs, opens: Opens
    private let network = NWPathMonitor()

    /// `model` is what this phone is, see `LineRules.model`. `back` is the longest that a line which broke may take to come back while somebody
    /// at the computer is asked. `tunnel` is whether this phone is in a private network such as Tailscale now.
    init(model: String, back: Duration = ComputerBound.answer, tunnel: @escaping @Sendable () -> Bool = { LineRules.hasTunnel }, pairs: @escaping Pairs = { try await pair(text: $0, kind: .iphone, tunnel: $1, stop: $2) }, opens: @escaping Opens = { try PhoneLine(key: $0, events: $1) }) {
        self.model = model; self.back = back; self.tunnel = tunnel; self.pairs = pairs; self.opens = opens
    }

    private var all: [Link] { links.withLock { Array($0.values) } }
    func front() { app.change { $0.at = .front }; for link in all { link.goesOn() } }
    /// A question of the system or the list of apps lies over it.
    func covered() { app.change { if $0.at == .front { $0.at = .covered; $0.hidden += 1 } } }
    func away() { app.change { $0.at = .away; $0.gone += 1; $0.hidden += 1 }; for link in all { link.rests() } }

    /// Another network has no way for the old line.
    func networkChanged() { if app.value.at != .away { for link in all { link.moves() } } }
    func follow() {
        let last = Mutex<String?>(nil)
        network.pathUpdateHandler = { [weak self] path in
            guard path.status == .satisfied else { return }
            let new = (path.availableInterfaces.prefix(1).map(\.name) + path.gateways.map { "\($0)" }).joined(separator: " ")
            let was = last.withLock { l in defer { l = new }; return l }
            if let was, was != new { self?.networkChanged() }
        }
        network.start(queue: .global(qos: .utility))
    }

    /// Nil when the key is none, or that of another computer.
    func line(_ id: ComputerId, _ key: String) -> (any ComputerLine)? { link(key).flatMap { $0.computer == id ? Asker($0) : nil } }

    private func link(_ key: String) -> Link? {
        links.withLock { all in
            if let link = all[key] { return link }
            guard let link = try? Link(key, model: model, app: app, tunnel: tunnel, opens: opens, closed: { [weak self] link in self?.links.withLock { if $0[key] === link { $0[key] = nil } } }) else { return nil }
            all[key] = link
            return link
        }
    }

    func meet(_ code: String) async throws -> ComputerMet {
        let paired: Paired
        do { paired = try await met(code) } catch let e as PairingFault { try Task.checkCancellation(); return .not(LineRules.why(e)) }
        let key = paired.key()
        guard let link = link(key) else { return .not(.other) }
        // One row for each language when the code does not say which one the computer shows.
        let rows = paired.words()
        let words = (rows.first ?? []).indices.map { i in rows.compactMap { $0.indices.contains(i) ? $0[i] : nil }.joined(separator: " / ") }
        return .met(.init(id: paired.computer(), key: key, name: nil, words: words, computerKey: paired.computerKey()) { [weak self] in try await self?.said(link) })
    }

    /// The first call at home makes the iPhone ask whether Caboose may look there, and until the answer nothing gets through. So what did not
    /// reach the computer while that question stood is tried once more after it.
    private func met(_ code: String) async throws -> Paired {
        let before = app.value
        do { return try await once(code) } catch PairingFault.NotReached where before.at != .front || app.value.hidden > before.hidden {
            _ = try await app.first { $0.at == .front }
            return try await once(code)
        }
    }
    /// Swift does not tell the library that nobody waits any more.
    private func once(_ code: String) async throws -> Paired {
        let stop = LineStop()
        return try await withTaskCancellationHandler { try await pairs(code, tunnel(), stop) } onCancel: { stop.stop() }
    }

    /// Waits for the yes or no. The computer goes on asking when the line breaks, so the phone comes back to it.
    private func said(_ link: Link) async throws -> ComputerHello? {
        let asker = Asker(link)
        while true {
            let hello: ComputerHello?
            do { hello = try await asker.hello(wait: true) } catch let e where e is URLError || e is ComputerTooMuch {
                // While the app is away nobody counts, and the next greeting waits for it.
                do { try await ComputerBound.within(back) { try await asker.changed() } } catch let late as URLError {
                    if app.value.at != .away { throw late }
                }
                continue
            }
            guard let hello else { return nil }
            if hello.standing == .waiting { continue }
            // The computer knows this phone by the new key alone.
            if hello.standing == .in { for other in all where other !== link && other.computer == link.computer { other.close() } }
            return hello
        }
    }

    // One line

    private struct Now {
        var line = LineIs.resting, why = WhyNot.nothing, lines: UInt32 = 0
        /// How many times it was lost or not reached.
        var lost = 0
        /// How many live lines there are. A second one ends the first.
        var lives = 0
        /// Nobody asks over it any more.
        var closed = false
    }
    private final class Heard: LineEvents {
        let now = Watched(Now())
        private let tunnel: @Sendable () -> Bool
        init(_ tunnel: @escaping @Sendable () -> Bool) { self.tunnel = tunnel }
        func hasTunnel() -> Bool { tunnel() }
        func changed(state: LineState) { now.change { $0.line = state.line; $0.why = state.why; $0.lines = state.lines; if state.line == .waiting { $0.lost += 1 } } }
    }

    private final class Link: Sendable {
        private struct Is {
            /// The number of the line on which the computer has greeted. Before that a line counts for nothing.
            var greeted: UInt32 = 0
            /// The one on which the computer has heard what this phone is. It never changes while the app runs, so once for each line is enough.
            var named: UInt32 = 0
            var wanted = false
        }
        private let its = Mutex(Is())
        private let heard: Heard
        private let raw: PhoneLine, model: String, app: Watched<App>, gone: @Sendable (Link) -> Void
        let computer: ComputerId
        var now: Watched<Now> { heard.now }

        init(_ key: String, model: String, app: Watched<App>, tunnel: @escaping @Sendable () -> Bool, opens: Opens, closed: @escaping @Sendable (Link) -> Void) throws {
            heard = Heard(tunnel)
            raw = try opens(key, heard); computer = raw.computer(); self.model = model; self.app = app; gone = closed
        }

        private var goes: Bool { its.withLock { $0.wanted } && !now.value.closed }
        func goesOn() { if goes { dial() } }
        /// The app may have gone away since somebody looked, and then nobody else ends this line. It may also come back before the rest, and
        /// then nobody else dials.
        private func dial() { repeat { raw.connect(); if app.value.at != .away { return }; raw.rest() } while app.value.at != .away }
        func rests() { raw.rest() }
        func moves() { if goes { raw.networkChanged() } }
        func close() {
            now.change { $0.closed = true }
            gone(self)
            // Without a hand on it the library lets go of the key by itself.
            raw.rest()
        }

        private static func trouble(_ since: Now, _ now: Now) -> LineRules.Trouble? { LineRules.trouble(now.line, now.why, failed: now.lost - since.lost) }

        /// One request, until `take` has what it wants of the answer. While the app is away it waits.
        private func ask<T: Sendable>(_ method: String, _ path: String, _ headers: [Header] = [], _ body: Data? = nil, bound: Duration = ComputerBound.answer, goes: () -> Void = {}, take: (Reply) async throws -> T) async throws -> T {
            _ = try await app.first { $0.at != .away }
            let since = now.value
            if let trouble = Self.trouble(since, since) { throw trouble.fault }
            guard !since.closed else { throw URLError(.cancelled) }
            its.withLock { $0.wanted = true }
            dial()
            goes()
            // Swift does not tell the library that nobody waits any more.
            let stop = LineStop(), found = Mutex<LineRules.Trouble?>(nil)
            func fault(_ e: any Error) -> any Error {
                if Task.isCancelled { return CancellationError() }
                if let trouble = found.withLock({ $0 }) ?? Self.trouble(since, now.value) { return trouble.fault }
                guard let e = e as? RequestFault else { return e is CancellationError ? URLError(.networkConnectionLost) : e }
                return e == .TooLarge ? ComputerTooLarge() : URLError(.networkConnectionLost)
            }
            let asks = Task { [raw] in try await raw.request(method: method, path: path, headers: headers, body: body, boundMs: bound.milliseconds, stop: stop) }
            let watch = Task { [now] in
                let trouble = Self.trouble(since, try await now.first { Self.trouble(since, $0) != nil })
                found.withLock { $0 = trouble }
                stop.stop(); asks.cancel()
            }
            defer { watch.cancel() }
            return try await withTaskCancellationHandler {
                do {
                    let reply = try await asks.value
                    watch.cancel()
                    return try await take(reply)
                } catch { throw fault(error) }
            } onCancel: { stop.stop(); asks.cancel() }
        }
        private static func next(_ reply: Reply) async throws -> Data? { try await reply.next(boundMs: ComputerBound.answer.milliseconds) }
        private static func ok(_ reply: Reply) -> Bool { (200..<300).contains(reply.status()) }
        private static func text(_ reply: Reply, _ most: Int) async throws -> String {
            var all = Data()
            while let piece = try await next(reply) { all += piece; if all.count > most { throw ComputerUnreadable() } }
            return String(decoding: all, as: UTF8.self)
        }

        /// `on` hears which line it is that answered.
        func hello(wait: Bool = false, on: (UInt32) -> Void = { _ in }) async throws -> ComputerHello? {
            let state = raw.state(), knows = state.line == .open && state.lines == its.withLock { $0.named }
            let (line, text) = try await ask("GET", LineRules.hello(wait: wait, model: knows ? "" : model), bound: wait ? ComputerBound.answer * 2 : ComputerBound.answer) { reply in
                let line = raw.state().lines
                if !knows { its.withLock { $0.named = line } }
                on(line)
                return (line, try await Self.text(reply, LineRules.hello))
            }
            guard let hello = ContractReading.read(ComputerHello.self, text) else { return nil }
            // The line has the key of this computer. One that calls itself something else is not listened to.
            guard hello.computer == computer else { throw ComputerNotVerified() }
            its.withLock { $0.greeted = line }
            return hello
        }
        /// A new line counts only after a greeting.
        private func greet() async throws {
            let state = raw.state()
            if state.line != .open || state.lines != its.withLock({ $0.greeted }), try await hello() == nil { throw ComputerUnreadable() }
        }

        func state(_ contract: Int) async throws -> ComputerState? {
            try await greet()
            return try await ask("GET", "/caboose/\(contract)/state") { ContractReading.read(ComputerState.self, try await Self.text($0, LineRules.state)) }
        }
        /// A computer that has not caught up with this phone says so, and a moment later the same is fine.
        private func patiently<T: Sendable>(_ ask: () async throws -> T) async throws -> T {
            for _ in 1..<LineRules.patience {
                let wait: Duration
                do {
                    let said = try await ask()
                    guard case .fault(let f)? = said as? ComputerCallResult, let one = LineRules.waits(f.why, f.seconds) else { return said }
                    wait = one
                } catch let e as ComputerRefused {
                    guard let one = LineRules.waits(e.refusal.why, e.refusal.seconds) else { throw e }
                    wait = one
                }
                try await Task.sleep(for: wait)
            }
            return try await ask()
        }
        func call(_ contract: Int, _ call: ComputerCall, id: String) async throws -> ComputerCallResult? { try await patiently { try await once(contract, call, id: id) } }
        private func once(_ contract: Int, _ call: ComputerCall, id: String) async throws -> ComputerCallResult? {
            try await greet()
            let body = try JSONEncoder().encode(ComputerCalled(id: id, call: call))
            let bound = switch call { case .open, .take: ComputerBound.answer * ComputerBound.reads; default: ComputerBound.answer }
            return try await ask("POST", "/caboose/\(contract)/call", [Header(name: "content-type", value: "application/json")], body, bound: bound) { LineRules.answer(ok: Self.ok($0), try await Self.text($0, LineRules.most(call)), id: id) }
        }
        func parcel(_ contract: Int, _ parcel: ComputerId, from: Int64, take: @escaping @MainActor (Data) async throws -> Void) async throws -> Bool? {
            guard let path = ContractRules.parcelPath(parcel) else { return false }
            return try await patiently {
                try await greet()
                return try await ask("GET", "/caboose/\(contract)/\(path)", from > 0 ? [Header(name: "range", value: "bytes=\(from)-")] : []) { reply -> Bool? in
                    switch reply.status() {
                    case from > 0 ? 206 : 200: while let piece = try await Self.next(reply) { try await take(piece) }; return true
                    case 404, 410: return false
                    default: if let refusal = Refusal.read(try await Self.text(reply, LineRules.call)) { throw ComputerRefused(refusal: refusal) }; return nil
                    }
                }
            }
        }
        func question(_ contract: Int, _ id: ComputerId, _ body: String?, from: Int, for use: AskFor, take: @escaping @MainActor (Data) async throws -> Void) async throws -> Bool? {
            guard let path = ContractRules.answerPath(id) else { return nil }
            // The answer begins when the AI does, which may take minutes. The line has signs of life of its own.
            let bound = ComputerBound.answer * ComputerBound.reads
            let reads: (Reply) async throws -> Bool? = { reply in
                guard Self.ok(reply) else {
                    let said = try await Self.text(reply, LineRules.call)
                    if let refusal = Refusal.read(said) { throw ComputerRefused(refusal: refusal) }
                    throw ComputerServiceFault(status: Int(reply.status()), body: said)
                }
                while let piece = try await reply.next(boundMs: nil) { try await take(piece) }
                return true
            }
            return try await patiently {
                guard let body else { try await greet(); return try await ask("GET", "/caboose/\(contract)/\(path)?from=\(from)", bound: bound, take: reads) }
                var went = false
                do {
                    try await greet()
                    return try await ask("POST", "/v1/chat/completions", [Header(name: "content-type", value: "application/json"), Header(name: "caboose-request", value: id), Header(name: "caboose-for", value: use.rawValue)] + (use.kept ? [Header(name: "caboose-keep", value: "1")] : []), Data(body.utf8), bound: bound, goes: { went = true }, take: reads)
                } catch { throw went || error is CancellationError ? error : ComputerNeverLeft(why: error) }
            }
        }
        func lets(_ contract: Int, _ question: ComputerId) async throws {
            guard let path = ContractRules.answerPath(question) else { return }
            try await greet()
            try await ask("DELETE", "/caboose/\(contract)/\(path)") { _ in }
        }
        func have(_ contract: Int, _ parcel: ComputerId) async throws {
            guard let path = ContractRules.parcelPath(parcel) else { return }
            try await greet()
            try await ask("DELETE", "/caboose/\(contract)/\(path)") { _ in }
        }

        func live(_ contract: Int, after: Int, heard: @escaping @MainActor (ComputerLive) async throws -> Void) async throws {
            try await greet()
            let gone = app.value.gone, before = now.value
            now.change { $0.lives += 1 }
            defer { now.change { $0.lives -= 1 } }
            do {
                try await ask("GET", "/caboose/\(contract)/live?after=\(after)") { reply in
                    guard Self.ok(reply) else { throw ComputerUnreadable() }
                    var events = LineRules.Events()
                    // The line has signs of life of its own, so a quiet computer is not a lost one.
                    while let piece = try await reply.next(boundMs: nil) {
                        for said in try events.take(piece) {
                            if let message = ContractReading.read(ComputerLive.self, said) { try await heard(message); continue }
                            guard let state = try await state(contract) else { throw ComputerUnreadable() }
                            try await heard(.state(state))
                        }
                    }
                }
            } catch let e as URLError where app.value.gone > gone {
                // It rests because the app is away, which says nothing about the computer. The page is still there and shows what it knew, until
                // the line is back or does not come.
                if try await now.first({ $0.line == .open && $0.lines > before.lines || $0.lost > before.lost || $0.line == .revoked || $0.closed }).line != .open { throw e }
            }
        }
    }

    /// What one page or one task holds of a line. It remembers what it was told, whoever else asks on the same line.
    private final class Asker: ComputerLine, ComputerChanges {
        private let link: Link
        private let told = Mutex((line: UInt32(0), revoked: false))
        init(_ link: Link) { self.link = link }

        func hello(wait: Bool) async throws -> ComputerHello? {
            let before = link.now.value
            do { return try await link.hello(wait: wait) { line in told.withLock { $0.line = line } } } catch {
                // A line that was open and did not answer is not worth another look, or this would go round and round.
                if before.line == .open { told.withLock { $0.line = max($0.line, before.lines) } }
                throw error
            }
        }
        func hello() async throws -> ComputerHello? { try await hello(wait: false) }
        func state(_ contract: Int) async throws -> ComputerState? { try await link.state(contract) }
        func call(_ contract: Int, _ call: ComputerCall, id: String) async throws -> ComputerCallResult? { try await link.call(contract, call, id: id) }
        func parcel(_ contract: Int, _ parcel: ComputerId, from: Int64, take: @escaping @MainActor (Data) async throws -> Void) async throws -> Bool? { try await link.parcel(contract, parcel, from: from, take: take) }
        func question(_ contract: Int, _ id: ComputerId, _ body: String?, from: Int, for use: AskFor, take: @escaping @MainActor (Data) async throws -> Void) async throws -> Bool? { try await link.question(contract, id, body, from: from, for: use, take: take) }
        func lets(_ contract: Int, _ question: ComputerId) async throws { try await link.lets(contract, question) }
        func have(_ contract: Int, _ parcel: ComputerId) async throws { try await link.have(contract, parcel) }
        func live(_ contract: Int, after: Int, heard: @escaping @MainActor (ComputerLive) async throws -> Void) async throws { try await link.live(contract, after: after, heard: heard) }
        func close() { link.close() }

        func changed() async throws {
            // Whoever took the live line over gives it back when that one is over.
            let another = link.now.value.lives > 0, was = told.withLock { $0 }
            let now = try await link.now.first { $0.closed || $0.line == .open && ($0.lines > was.line || another && $0.lives == 0) || $0.line == .revoked && !was.revoked }
            if now.line == .revoked { told.withLock { $0.revoked = true } }
        }
    }
}

private nonisolated extension Duration {
    var milliseconds: UInt64 { UInt64(max(0, components.seconds)) * 1000 + UInt64(max(0, components.attoseconds)) / 1_000_000_000_000_000 }
}

/// A value that somebody can wait for.
nonisolated final class Watched<Value: Sendable>: Sendable {
    private let all: Mutex<(value: Value, tells: [UUID: AsyncStream<Value>.Continuation])>
    init(_ value: Value) { all = Mutex((value, [:])) }
    var value: Value { all.withLock { $0.value } }
    func change(_ f: (inout Value) -> Void) { all.withLock { a in f(&a.value); for tell in a.tells.values { tell.yield(a.value) } } }
    /// The first one that fits, beginning with the one of now.
    @discardableResult func first(_ fits: (Value) -> Bool) async throws -> Value {
        let (values, tell) = AsyncStream<Value>.makeStream(), id = UUID()
        all.withLock { $0.tells[id] = tell; tell.yield($0.value) }
        defer { all.withLock { $0.tells[id] = nil } }
        for await value in values where fits(value) { return value }
        throw CancellationError()
    }
}
#endif
