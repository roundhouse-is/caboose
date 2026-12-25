import Foundation
import Testing
@testable import Caboose

/// A talk with a pretend computer of the desktop project, a program for developers that CI does not have. Each talk needs a program of its own
/// that was just started: `.scratch/pretend-computer.json` of this checkout has the two addresses that each one prints, by the name of the talk,
/// `{"connect": {"window": "...", "door": "..."}}`. A talk without them is skipped. Everything that is asked goes into `.scratch/talks.txt`, with
/// what came and whether that was right. A wrong one does not end the talk.
@MainActor final class PretendTalk {
    nonisolated struct At: Decodable { let window: String, door: String }
    private nonisolated static func scratch(_ name: String) -> URL {
        URL(filePath: #filePath).deletingLastPathComponent().appending(path: "../../.scratch/\(name)").standardizedFileURL
    }
    nonisolated static func at(_ name: String) -> At? {
        (try? Data(contentsOf: scratch("pretend-computer.json"))).flatMap { try? JSONDecoder().decode([String: At].self, from: $0) }?[name]
    }

    nonisolated struct Stuck: Error, CustomStringConvertible { let description: String }

    let name: String, window: String, door: String
    /// The contract in the path.
    var contract: Int
    var known: PlainLine.Met?
    var book = ComputerBook()
    var now: Int { Int(Date().timeIntervalSince1970) }
    var met: PlainLine.Met { get throws { try #require(known) } }

    init(_ name: String, contract: Int = 3) throws {
        let at = try #require(Self.at(name))
        self.name = name; self.contract = contract; window = at.window; door = at.door
    }

    // What was asked and what came

    func expect<T: Equatable>(_ asked: String, _ want: T, _ got: T) {
        let ok = want == got
        func short(_ v: T) -> String { let s = "\(v)".replacing("Optional", with: "").replacing("Caboose.", with: ""); return s.count > 160 ? s.prefix(160) + " ..." : s }
        let line = "\(name) | \(asked) | \(short(got)) | \(ok ? "right" : "WRONG, wanted \(short(want))")\n"
        let file = Self.scratch("talks.txt")
        if let h = try? FileHandle(forWritingTo: file) { _ = try? h.seekToEnd(); try? h.write(contentsOf: Data(line.utf8)); try? h.close() } else { try? Data(line.utf8).write(to: file) }
        if !ok { Issue.record("\(asked): wanted \(short(want)), came \(short(got))") }
    }
    /// Several things at once.
    func expect(_ asked: String, all want: [AnyHashable?], _ got: [AnyHashable?]) { expect(asked, want, got) }

    /// Until it is there. The bound is only for a failure.
    @discardableResult func soon<T>(_ what: String, _ look: () async throws -> T?) async throws -> T {
        let bound = ContinuousClock.now + .seconds(20)
        while ContinuousClock.now < bound { if let it = try await look() { return it }; await Task.yield() }
        throw Stuck(description: "\(name): \(what) did not happen")
    }

    // The two sides

    func request(_ url: String, _ body: String? = nil, method: String? = nil, headers: [String: String] = [:]) throws -> URLRequest {
        var r = URLRequest(url: try #require(URL(string: url)))
        if let body { r.httpMethod = "POST"; r.httpBody = Data(body.utf8); r.setValue("application/json", forHTTPHeaderField: "Content-Type") }
        if let method { r.httpMethod = method }
        if let known, url.hasPrefix(door) { r.setValue("Bearer \(known.key)", forHTTPHeaderField: "Authorization") }
        for (k, v) in headers { r.setValue(v, forHTTPHeaderField: k) }
        // Only a bound for a failure. `hello` waits up to 30 seconds.
        r.timeoutInterval = 40
        r.cachePolicy = .reloadIgnoringLocalCacheData
        return r
    }
    private func text(_ url: String, _ body: String? = nil) async throws -> (String, Int) {
        let (data, response) = try await URLSession.shared.data(for: request(url, body))
        return (String(decoding: data, as: UTF8.self), (response as? HTTPURLResponse)?.statusCode ?? 0)
    }
    private func inside(_ path: String) -> String { "\(door)/caboose/\(path)" }

    private func atTheWindow(_ path: String, _ body: [String: Any]) async throws {
        let s = String(decoding: try JSONSerialization.data(withJSONObject: body), as: UTF8.self), code = try await text("\(window)/api/\(path)", s).1
        if code != 204 { throw Stuck(description: "\(name): \(path) \(s) gave \(code)") }
    }
    private func view(_ path: String) async throws -> String { try await text("\(window)/api/\(path)").0 }
    func intends(_ kind: String, _ more: [String: Any] = [:]) async throws { try await atTheWindow("intent", more.merging(["kind": kind]) { a, _ in a }) }
    func happens(_ kind: String, _ more: [String: Any] = [:]) async throws { try await atTheWindow("happen", more.merging(["kind": kind]) { a, _ in a }) }
    /// The AI of the computer itself, or this service, for all phones.
    func switches(_ on: Bool, service: String? = nil) async throws {
        let source: [String: Any] = try service.map { ["kind": "service", "service": try #require(Int($0))] } ?? ["kind": "computer"]
        try await intends("setSharing", ["source": source, "on": on])
    }
    func addsAService() async throws {
        try await intends("addService"); try await intends("moreBrands"); try await intends("pickBrand", ["id": "fernwood"]); try await intends("tryKey", ["key": "fw-example-key"])
        try await happens("timePasses", ["seconds": 10]); try await stepIs("works"); try await intends("yes")
    }
    func folders(_ kind: String, _ more: [String: Any]) async throws { try await atTheWindow("door/folders", more.merging(["kind": kind, "phone": try met.phone]) { a, _ in a }) }
    /// `look` is the time in milliseconds for all files of a look.
    func pace(holds: Bool, look: Int = 30_000) async throws {
        try await atTheWindow("door/pace", ["milliseconds": 0, "holds": holds, "lookMilliseconds": look])
    }
    func cut(after bytes: Int) async throws { try await atTheWindow("door/cut", ["phone": try met.phone, "after": bytes]) }
    func arrived(_ id: String) async throws -> Int { try await JSON.parse(view("door"))?.items?.first { $0["request"]?.text == id }?["times"]?.count ?? 0 }
    func comes(_ id: String) async throws { try await soon("the question \(id)") { try await arrived(id) > 0 ? true : nil } }
    /// A work is in the middle of a file.
    func atAFile(_ yes: Bool = true) async throws { try await soon("a file under way: \(yes)") { try await view("door/folders") == "\(yes)" ? true : nil } }
    /// The file under way ends, and a pause keeps the next one from beginning.
    func endsOneFile() async throws { try await intends("pause", ["length": "hour"]); try await pace(holds: false); try await atAFile(false) }
    func goesOnToTheNext() async throws { try await pace(holds: true); try await intends("goOn"); try await atAFile() }
    private func step(_ key: String) async throws -> String? { try await JSON.parse(view("view"))?["flow"]?["step"]?[key]?.text }
    func stepIs(_ kind: String) async throws { try await soon("the step \(kind)") { try await step("kind") == kind ? true : nil } }
    func stopThere() async throws {
        let work = try await soon("a work") { try await JSON.parse(view("view"))?["sign"]?["work"]?.count }
        try await intends("stop", ["work": work])
    }

    func code() async throws -> String { try await intends("addPhone"); return try await shownCode() }
    func shownCode() async throws -> String {
        try await intends("typeCode")
        let shown = try await step("code")
        return try #require(shown.flatMap { ContractRules.typedCode($0.lowercased()) })
    }
    func meet(_ code: String) async -> Refusal.Code? {
        do { known = try await PlainLine(door: door).meet(code); return nil } catch { return (error as? PlainLine.Refused)?.refusal?.code }
    }

    func hello(wait: Int = 0) async throws -> ComputerHello { try #require(ContractReading.read(ComputerHello.self, await text(inside("hello?wait=\(wait)")).0)) }
    func state() async throws -> ComputerState { try #require(ContractReading.read(ComputerState.self, await text(inside("\(contract)/state")).0)) }
    private var calls = 0
    @discardableResult func call(_ call: ComputerCall) async throws -> ComputerCallResult {
        calls += 1
        let body = String(decoding: try JSONEncoder().encode(ComputerCalled(id: "k-\(calls)", call: call)), as: UTF8.self)
        return try #require(ContractReading.read(ComputerAnswered.self, await text(inside("\(contract)/call"), body).0)).result
    }
    @discardableResult func introduces(pickKey: String? = nil) async throws -> ComputerCallResult {
        try await call(.introduce(.init(contract: ContractRules.speaks, pickKey: pickKey, lacks: ["chat", "photos"], ownVoice: true, language: nil)))
    }
    /// The computer's answer, then the person compares the words on the phone.
    func paired(_ hello: ComputerHello) throws {
        let id = try met.computer
        book.meets(id, "p-1", typed: true); book.connected(id, "p-1", hello, now: now); book.theyMatch(id, "p-1", now: now)
    }
    func comesIn() async throws { expect("connect", nil, await meet(try await code())); try await intends("yes"); try await paired(hello(wait: 30)) }
    func getsAnAi() async throws { try await happens("timePasses", ["seconds": 7200]); try await intends("no") }

    /// In, and with an AI: it is off until somebody switches it on, and the download begins only once a phone is there.
    func connects() async throws {
        try await comesIn(); try await introduces(); try await switches(true); try await getsAnAi()
        try await soon("an AI") { if case .ready = try await state().ai.state { true } else { nil } }
    }

    // Questions

    struct Got: Sendable {
        var bytes = Data(), status: Int?, by: String?
        private var said: [String] {
            String(decoding: bytes, as: UTF8.self).split(separator: "\n").filter { $0.hasPrefix("data:") }.map { $0.dropFirst(5).trimmingCharacters(in: .whitespaces) }
        }
        /// The last line may be cut in the middle.
        var text: String { said.compactMap { JSON.parse($0)?["choices"]?.items?.first?["delta"]?["content"]?.text }.joined() }
        var whole: Bool { said.last == "[DONE]" }
        var refusal: Refusal? { status.map { 200...299 ~= $0 } == true ? nil : Refusal.read(String(decoding: bytes, as: UTF8.self)) }
        static func + (a: Got, b: Got) -> Got { Got(bytes: a.bytes + b.bytes, status: b.status, by: b.by) }
    }

    private func got(_ r: URLRequest) async throws -> Got {
        var got = Got()
        do {
            let (bytes, response) = try await URLSession.shared.bytes(for: r)
            let http = try #require(response as? HTTPURLResponse)
            got.status = http.statusCode
            got.by = http.value(forHTTPHeaderField: "Caboose-By")
            for try await b in bytes { got.bytes.append(b) }
        } catch is URLError {}
        return got
    }

    /// `of` is whom it is for, such as `computer` or `service/4`.
    func ask(_ id: String?, keep: Bool = true, purpose: String? = nil, of: String = "answers") async throws -> Got {
        var headers: [String: String] = [:]
        if let id { headers["Caboose-Request"] = id }
        if keep { headers["Caboose-Keep"] = "1" }
        if let purpose { headers["Caboose-For"] = purpose }
        return try await got(request("\(door)/v1/chat/completions", #"{"model":"\#(of)","stream":true,"messages":[{"role":"user","content":"Pack for three rainy days in March"}]}"#, headers: headers))
    }
    func takeUp(_ id: String, from: Int = 0) async throws -> Got { try await got(request(inside("\(contract)/\(ContractRules.answerPath(id) ?? "")?from=\(from)"))) }
    /// The phone has it all, or somebody pressed Stop.
    func drop(_ id: String) async throws -> Int? { try await got(request(inside("\(contract)/\(ContractRules.answerPath(id) ?? "")"), method: "DELETE")).status }
    func parcel(_ id: String, range: String? = nil, method: String? = nil) async throws -> Got {
        try await got(request(inside("\(contract)/\(ContractRules.parcelPath(id) ?? "")"), method: method, headers: range.map { ["Range": "bytes=\($0)"] } ?? [:]))
    }

    // Works

    func photos(_ which: ClosedRange<Int>) -> [ComputerPick] { which.map { ComputerPick(folder: "f-1", path: String(format: "IMG_%04d.jpg", $0)) } }
    func picks(_ paths: String...) -> [ComputerPick] { paths.map { ComputerPick(folder: "f-1", path: $0) } }
    func smaller(_ from: [ComputerPick]) -> ComputerWhatJobInner { .init(job: .smallerPhotos(.init(side: 1600)), from: from) }
    func hasPhotos(_ count: Int) async throws { try await connects(); try await pace(holds: false); try await folders("folderIsAdded", ["name": "Holiday", "photos": count]) }
    func breaks(_ path: String, _ why: String?) async throws { try await folders("fileIsBroken", ["folder": "f-1", "path": path, "why": why ?? NSNull()]) }
    func adds(_ path: String) async throws { try await folders("fileIsAdded", ["folder": "f-1", "path": path]) }
    func takesAway(_ path: String) async throws { try await folders("fileIsTakenAway", ["folder": "f-1", "path": path]) }
    @discardableResult func start(_ work: String, _ job: ComputerWhatJobInner) async throws -> ComputerCallResult { try await start(work, what: .job(job)) }
    @discardableResult func start(_ work: String, what: ComputerWhat) async throws -> ComputerCallResult { try await call(.start(.init(work: work, what: what))) }
    @discardableResult func sort(_ work: String) async throws -> ComputerCallResult { try await start(work, what: .sort(.init(folder: "f-1", by: .day))) }
    @discardableResult func stop(_ work: String) async throws -> ComputerCallResult { try await call(.stop(.init(work: work))) }
    func list(_ work: String, after: String? = nil) async throws -> ComputerCallResult { try await call(.showList(.init(work: work, after: after))) }
    func undo(_ did: String) async throws -> ComputerCallResult { try await call(.undo(.init(did: did))) }
    func seen(_ news: Int) async throws -> ComputerCallResult { try await call(.seen(.init(news: Int64(news)))) }
    @discardableResult func allow(_ work: String, _ ok: String, yes: Bool, rule: Bool = false) async throws -> ComputerCallResult {
        try await call(.allow(.init(work: work, ok: ok, yes: yes, rule: rule)))
    }
    func own() async throws -> [ComputerItem] {
        guard case .page(let p) = try await call(.list(.init(folder: "own", path: "", find: nil, after: nil))) else { throw Stuck(description: "\(name): no list of the own folder") }
        return p.items
    }
    /// Several files of one work lie in a folder.
    func ownFiles() async throws -> Int { try await own().reduce(0) { $0 + ($1.files ?? 1) } }
    func why(_ r: ComputerCallResult) -> ComputerWhy? { if case .fault(let f) = r { f.why } else { nil } }

    /// What the app itself keeps of this computer, with the real key.
    func stored(_ folder: URL) async throws -> ComputerStore {
        let store = ComputerStore(folder), id = try met.computer, pairing = try store.meets(id, key: met.key, typed: true)
        try await store.connected(id, pairing, hello(), now: now); try store.theyMatch(id, pairing, now: now)
        return store
    }
    /// What came over the live line, and was shown up to `shown`.
    func heard(_ store: ComputerStore, _ live: Live, shown: Int) throws {
        let id = try met.computer, now = now
        try store.change(id, #require(store.book[id]).pairing) { b in for l in live.heard { _ = b.hears(id, l, now: now) }; b.shown(id, news: shown) }
    }

    func computer() throws -> KnownComputer { try #require(book[try met.computer]) }
    func stands(connected: Bool = true) throws -> Standing { Standing.of(try computer(), network: true, connected: connected, turn: nil, key: .there, now: now) }
    func work(_ id: String) throws -> ComputerWork? { try computer().state?.works.first { $0.work == id } }

    func live() async throws -> Live {
        let (bytes, response) = try await URLSession.shared.bytes(for: request(inside("\(contract)/live?after=\(computer().seen)")))
        guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw Stuck(description: "\(name): no live line") }
        return Live(self, bytes)
    }

    /// The live line, each message put into the book.
    @MainActor final class Live {
        private enum Came: Sendable { case line(String), end, late(Int) }
        private unowned let talk: PretendTalk
        private let into: AsyncStream<Came>.Continuation, reader: Task<Void, Never>
        private var lines: AsyncStream<Came>.AsyncIterator
        private var waits = 0
        private(set) var news: [ComputerNews] = [], heard: [ComputerLive] = [], turns: [ComputerTurn] = []

        init(_ talk: PretendTalk, _ bytes: URLSession.AsyncBytes) {
            self.talk = talk
            let (stream, into) = AsyncStream<Came>.makeStream()
            self.into = into; lines = stream.makeAsyncIterator()
            reader = Task { do { for try await l in bytes.lines where l.hasPrefix("data:") { into.yield(.line(String(l.dropFirst(5)))) } } catch {}; into.yield(.end) }
        }
        deinit { reader.cancel() }

        /// The next message, or false when the line has ended. The bound is only for a failure.
        private func hears() async throws -> Bool {
            waits += 1
            let mine = waits, into = into, bound = Task { if (try? await Task.sleep(for: .seconds(20))) != nil { into.yield(.late(mine)) } }
            defer { bound.cancel() }
            var own = lines
            defer { lines = own }
            while let came = await own.next(isolation: #isolation) {
                switch came {
                case .late(let n): if n == mine { throw Stuck(description: "\(talk.name): the live line says nothing") }
                case .end: return false
                case .line(let line):
                    let live = try #require(ContractReading.read(ComputerLive.self, line))
                    heard.append(live)
                    if let n = talk.book.hears(try talk.met.computer, live, now: talk.now) { news.append(n.news) }
                    if case .turn(let t) = live { turns.append(t) }
                    return true
                }
            }
            return false
        }

        @discardableResult func until<T>(_ what: String, _ look: () throws -> T?) async throws -> T {
            while true {
                if let it = try look() { return it }
                guard try await hears() else { throw Stuck(description: "\(talk.name): the line ended before \(what)") }
            }
        }
        func until(_ want: Standing) async throws { try await until("\(want)") { try talk.stands() == want ? true : nil } }
        @discardableResult func over(_ id: String) async throws -> ComputerWork { try await until("the end of \(id)") { try talk.work(id).flatMap { WorkRules.isOver($0) ? $0 : nil } } }
        func card(_ id: String, not: Set<String> = []) async throws -> ComputerOkCard {
            try await until("a card of \(id)") { if case .needsOk(let c) = try talk.work(id)?.state, !not.contains(c.ok) { c } else { nil } }
        }
        func did(_ work: String) async throws -> ComputerDid {
            try await until("the record of \(work)") { news.lazy.compactMap { if case .did(let d) = $0, d.work == work { d } else { nil } }.first }
        }
        func switchedOff(_ service: String?) async throws -> ComputerNumbered {
            try await until("the news that \(service ?? "the AI") is off") {
                heard.compactMap { if case .news(let n) = $0, case .switchedOff(let off) = n.news, off.service == service { n } else { nil } }.last
            }
        }
        func workEnded(_ count: Int = 1) async throws { try await until("the news of \(count) ends") { news.filter { if case .workEnded = $0 { true } else { false } }.count >= count ? true : nil } }
        func untilItEnds() async throws { while try await hears() {} }
    }
}

extension ComputerWork {
    var ended: ComputerOutcome? { if case .ended(let o) = state { o } else { nil } }
    var stopped: ComputerWorkStateStoppedInner? { if case .stopped(let s) = state { s } else { nil } }
    var failed: ComputerWhy? { if case .failed(let f) = state { f.why } else { nil } }
}
