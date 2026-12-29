import ComputerLine
import CryptoKit
import Foundation
import Synchronization
import Testing
@testable import Caboose

private final class Here {}

/// What the phone makes of the line to a computer, with a line that is played. The Android app has the same tests. The line itself is tried in
/// `line/phone/tests`.
@MainActor @Suite(.timeLimit(.minutes(2))) struct RealLinesTests {
    nonisolated private static let id = "dev-0123456789abcdef", now = 1_766_602_800
    /// Another one each time, because a code works once.
    private static var code: String { "https://caboose.example/connect?l=en&w=1#v=1&host=Caboose&n=\(UUID().uuidString)" }
    private static let hello = "GET /caboose/hello?model=Pixel%209"
    private let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)

    nonisolated private static func vector(_ name: String) throws -> JSON {
        let at = try #require(Bundle(for: Here.self).url(forResource: name, withExtension: "json", subdirectory: "computer"))
        return try #require(JSON.parse(String(contentsOf: at, encoding: .utf8)))
    }
    private func of(_ key: String) throws -> [JSON] { let all = try #require(Self.vector("line")[key]?.items); #expect(!all.isEmpty); return all }

    // The rules

    @Test func eachFaultOfAPairingHasItsReason() throws {
        let faults: [String: PairingFault] = ["NotACode": .NotACode, "UpdatePhone": .UpdatePhone, "OtherComputer": .OtherComputer, "NotReached": .NotReached, "OtherKey": .OtherKey, "UsedByAnother": .UsedByAnother,
            "CodeOver": .CodeOver, "BrokeOff": .BrokeOff, "Stopped": .Stopped, "Failed": .Failed]
        let cases = try of("pairing")
        #expect(Set(cases.compactMap { $0["fault"]?.text }) == Set(faults.keys))
        for c in cases { let fault = try #require(faults[c["fault"]?.text ?? ""]); #expect(LineRules.why(fault).rawValue == c["why"]?.text, "\(c)") }
    }
    @Test func aLineIsWaitedForOrNot() throws {
        let lines: [String: LineIs] = ["Resting": .resting, "Dialing": .dialing, "Open": .open, "Waiting": .waiting, "Revoked": .revoked]
        let whys: [String: WhyNot] = ["Nothing": .nothing, "NotReached": .notReached, "OtherKeyOrClock": .otherKeyOrClock, "Silent": .silent, "Broke": .broke, "TakenOut": .takenOut, "TooMuch": .tooMuch, "ClosedThere": .closedThere]
        for c in try of("trouble") {
            let line = try #require(lines[c["line"]?.text ?? ""]), why = try #require(whys[c["why"]?.text ?? ""]), failed = try #require(c["failed"]?.count)
            #expect(LineRules.trouble(line, why, failed: failed)?.rawValue == c["is"]?.text, "\(c)")
        }
    }
    @Test func thePhoneSaysWhatItIsInPlainLetters() throws {
        for c in try of("hello") { let wait = try #require(c["wait"]?.flag), model = try #require(c["model"]?.text); #expect(LineRules.hello(wait: wait, model: model) == c["path"]?.text, "\(c)") }
        for c in try of("iphone") { let code = try #require(c["code"]?.text); #expect(PhoneName.model(code) == c["is"]?.text, "\(c)") }
        #expect(PhoneName.model(PhoneName.code) != "iPhone")
    }
    @Test func messagesComeInPieces() throws {
        for c in try of("events") {
            var e = LineRules.Events()
            let said = try #require(c["pieces"]?.items).flatMap { try e.take(Data(($0.text ?? "").utf8)) }
            #expect(said == c["said"]?.items?.compactMap(\.text), "\(c)")
        }
        var e = LineRules.Events(most: 100)
        #expect(throws: LineRules.TooLong.self) { for _ in 0...10 { _ = try e.take(Data(repeating: 120, count: 10)) } }
    }
    @Test func anAnswerToACallIsReadOrNot() throws {
        for c in try of("answers") {
            let body = try #require(c["body"]), known = try #require(c["is"])
            #expect(LineRules.answer(ok: c["status"]?.count == 200, body.encoded, id: "k-1") == ContractReading.read(ComputerCallResult.self, known.encoded), "\(c)")
        }
    }
    @Test func onlyAMomentIsWaitedForByItself() throws {
        for c in try of("waits") {
            let why = try #require(ComputerWhy(rawValue: c["why"]?.text ?? ""))
            #expect(LineRules.waits(why, c["seconds"]?.count) == c["waits"]?.count.map { .seconds($0) }, "\(c)")
        }
    }
    @Test func aTunnelIsKnownByItsKindAndItsAddress() {
        #expect(LineRules.isTunnel("utun4", [100, 64, 0, 2])); #expect(LineRules.isTunnel("utun0", [100, 127, 255, 255]))
        // A mobile provider, another tunnel, and what only looks like one of these addresses.
        for (network, address) in [("pdp_ip0", [100, 64, 0, 2]), ("utun4", [10, 8, 0, 2]), ("utun4", [100, 128, 0, 1]), ("utun4", [100, 63, 0, 1]), ("en0", [192, 168, 1, 7])] as [(String, [UInt8])] { #expect(!LineRules.isTunnel(network, address), "\(network) \(address)") }
    }
    @Test func anAnswerIsOnlyAsLongAsThatQuestionNeeds() throws {
        let most = try #require(Self.vector("line")["most"]), short = try #require(most["short"]?.items).compactMap(\.text)
        #expect(["hello", "state", "call", "list"].map { most[$0]?.count } == [LineRules.hello, LineRules.state, LineRules.call, LineRules.list])
        let calls = try #require(Self.vector("wire")["Called"]?.items).compactMap { $0["call"] }
        #expect(Set(calls.compactMap { $0["type"]?.text }).count == 52)
        for c in calls { #expect(LineRules.most(try #require(ContractReading.read(ComputerCall.self, c.encoded))) == (short.contains(c["type"]?.text ?? "") ? LineRules.call : LineRules.list), "\(c)") }
    }
    @Test func aPlainDoorNeverGetsTheKeyOfARealComputer() throws {
        for c in try of("plainKeys") { let key = try #require(c["key"]?.text); #expect((PlainLine(door: "http://127.0.0.1:5185").with(key) != nil) == c["plain"]?.flag, "\(c)") }
    }
    @Test func theAiOfTheComputerIsOfferedOnlyOnceThePersonTurnedItOn() throws {
        for c in try of("can") {
            let words = try #require(c["words"]?.items).compactMap(\.text), offers = try #require(c["offers"]?.items).compactMap(\.text)
            #expect(Set(ComputerCan.offered(words, aiTurnedOn: c["aiTurnedOn"]?.flag ?? false).map(\.rawValue)) == Set(offers), "\(c)")
        }
    }

    // The line

    private nonisolated final class Said: Reply, @unchecked Sendable {
        let code: UInt16
        private let pieces: AsyncThrowingStream<String, any Error>, tell: AsyncThrowingStream<String, any Error>.Continuation
        private let turn: Mutex<AsyncThrowingStream<String, any Error>.Iterator>
        init(_ code: UInt16, _ pieces: String...) {
            self.code = code
            (self.pieces, tell) = AsyncThrowingStream.makeStream()
            turn = Mutex(self.pieces.makeAsyncIterator())
            for p in pieces { tell.yield(p) }
            super.init(noHandle: .init())
        }
        required init(unsafeFromHandle handle: UInt64) { fatalError() }
        func says(_ piece: String) { tell.yield(piece) }
        func ends() -> Said { tell.finish(); return self }
        @discardableResult func breaks() -> Said { tell.finish(throwing: RequestFault.Broke); return self }
        override func status() -> UInt16 { code }
        override func next(boundMs: UInt64?) async throws -> Data? {
            var it = turn.withLock { $0 }
            let piece = try await it.next()
            try Task.checkCancellation()
            return piece.map { Data($0.utf8) }
        }
    }

    /// One computer behind a line. `asked` has what was asked, such as `GET /caboose/hello`.
    private nonisolated final class Computer: PhoneLine, @unchecked Sendable {
        struct Is {
            var line = LineState(line: .resting, why: .nothing, lines: 0)
            var asked: [String] = [], headers: [Header] = [], dials = 0, opens = true
            /// How many greetings broke, where a test counts them.
            var broke = 0
            var standing = ComputerStanding.in, calledItself = RealLinesTests.id, can = ["folders"]
            /// What it says to a call, or nil to go on with "done".
            var says: @Sendable (String) -> JSON? = { _ in nil }
            var pause = JSON.null
            /// What happens at the very moment in which it is dialed.
            var meanwhile: (@Sendable () -> Void)?
            /// The same as it is told to rest, once.
            var atRest: (@Sendable () -> Void)?
            /// How long each call may take, in milliseconds.
            var bounds: [UInt64] = []
            /// The id of each call.
            var ids: [String] = []
            var more: [String: @Sendable (Computer) throws -> Said] = [:], lives: [Said] = []
        }
        let its: Watched<Is>
        let events: any LineEvents
        private let base: JSON
        init(_ events: any LineEvents, _ base: JSON, _ made: (inout Is) -> Void) {
            self.events = events; self.base = base
            var i = Is()
            made(&i)
            its = Watched(i)
            super.init(noHandle: .init())
        }
        required init(unsafeFromHandle handle: UInt64) { fatalError() }

        func goes(_ line: LineIs, _ why: WhyNot = .nothing) {
            its.change { $0.line = LineState(line: line, why: why, lines: $0.line.lines + (line == .open ? 1 : 0)) }
            events.changed(state: its.value.line)
        }
        func loses(_ why: WhyNot) { for l in its.value.lives { l.breaks() }; goes(.waiting, why) }
        override func computer() -> String { RealLinesTests.id }
        override func state() -> LineState { its.value.line }
        override func connect() { let now = its.value.meanwhile; its.change { $0.dials += 1; $0.meanwhile = nil }; now?(); if its.value.line.line != .open, its.value.opens { goes(.open) } }
        override func rest() { let now = its.value.atRest; its.change { $0.atRest = nil }; now?(); for l in its.value.lives { l.breaks() }; goes(.resting) }
        override func networkChanged() { goes(.open) }
        override func request(method: String, path: String, headers: [Header], body: Data?, boundMs: UInt64, stop: LineStop?) async throws -> Reply {
            #expect((1...1_800_000).contains(boundMs), "no bound")
            if path.hasSuffix("/call"), let id = JSON.parse(String(decoding: body ?? Data(), as: UTF8.self))?["id"]?.text { its.change { $0.ids.append(id) } }
            if path.hasSuffix("/call") { its.change { $0.bounds.append(boundMs) } }
            try await its.first { $0.line.line == .open }
            its.change { $0.asked.append("\(method) \(path)"); $0.headers += headers }
            let short = String(path.split(separator: "?")[0].split(separator: "/").last ?? "")
            if let more = its.value.more[short] { return try more(self) }
            switch short {
            case "hello": return Said(200, try hello().encoded).ends()
            case "state": return Said(200, state3().encoded).ends()
            case "live": let live = Said(200, "data: \(JSON.obj(("type", .string("state")), ("content", state3())).encoded)\n\n"); its.change { $0.lives.append(live) }; return live
            case "call":
                let call = JSON.parse(String(decoding: body ?? Data(), as: UTF8.self)), pause = its.value.pause
                let fault = pause == .null ? nil : JSON.obj(("type", .string("fault")), ("content", .obj(("why", .string("paused")), ("until", pause["until"] ?? .null))))
                return Said(200, JSON.obj(("id", call?["id"] ?? .null), ("result", fault ?? its.value.says(call?["call"]?["type"]?.text ?? "") ?? .obj(("type", .string("done"))))).encoded).ends()
            default: return Said(404, #"{"why":"notFound"}"#).ends()
            }
        }
        private func with(_ j: JSON?, _ new: [JSON.Field]) -> JSON {
            guard case .object(let old)? = j else { return .null }
            return .object(old.filter { o in !new.contains { $0.key == o.key } } + new)
        }
        private var can: JSON.Field { .init("can", .array(its.value.can.map { .string($0) })) }
        func hello() throws -> JSON {
            let standing = try JSONEncoder().encode(its.value.standing)
            return with(base["hello"], [.init("computer", .string(its.value.calledItself)), .init("standing", JSON.parse(String(decoding: standing, as: UTF8.self)) ?? .null), can])
        }
        private func state3() -> JSON { with(base["state"], [can, .init("computer", with(base["state"]?["computer"], [.init("paused", its.value.pause)]))]) }
        func goesOn() { its.change { $0.pause = .null }; its.value.lives.last?.says("data: \(JSON.obj(("type", .string("state")), ("content", state3())).encoded)\n\n") }
    }
    private nonisolated final class Met: Paired, @unchecked Sendable {
        let mine: String, its: String, rows: [[String]]
        init(_ key: String, _ computerKey: String = "aa", _ rows: [[String]] = [["maple", "river", "lantern"]]) { mine = key; its = computerKey; self.rows = rows; super.init(noHandle: .init()) }
        required init(unsafeFromHandle handle: UInt64) { fatalError() }
        override func computer() -> String { RealLinesTests.id }
        override func computerKey() -> String { its }
        override func words() -> [[String]] { rows }
        override func key() -> String { mine }
    }

    private nonisolated final class Drawer: Sendable {
        let keys = Mutex<[String: String]>([:])
        var box: ComputerKeys {
            ComputerKeys(save: { key, id in self.keys.withLock { $0[id] = key } }, look: { id in self.keys.withLock { $0[id] }.map { .text($0) } ?? .gone },
                         all: { self.keys.withLock { Array($0.keys) } }, remove: { id in self.keys.withLock { $0[id] = nil } })
        }
    }
    private nonisolated final class Rig: Sendable {
        struct Is { var tunnel = false, pairedInTunnel: Bool?, computers: [String: Computer] = [:], made: @Sendable (inout Computer.Is) -> Void = { _ in }, meets: @Sendable () throws -> Paired = { Met("key-1") } }
        let its = Watched(Is())
        let lines: RealLines
        init(front: Bool = true, back: Duration = .milliseconds(200)) throws {
            let base = try RealLinesTests.vector("standing")
            lines = RealLines(model: "Pixel 9", back: back, tunnel: { [its] in its.value.tunnel }, pairs: { [its] _, tunnel, _ in its.change { $0.pairedInTunnel = tunnel }; return try its.value.meets() }) { [its] key, events in
                if key == "none" { throw PairingFault.Failed }
                let c = Computer(events, base, its.value.made)
                its.change { $0.computers[key] = c }
                return c
            }
            if front { lines.front() }
        }
        func made(_ f: @escaping @Sendable (inout Computer.Is) -> Void) { its.change { $0.made = f } }
        func meets(_ f: @escaping @Sendable () throws -> Paired) { its.change { $0.meets = f } }
        func computer(_ key: String = "key-1") throws -> Computer { try #require(its.value.computers[key]) }
        func line(_ key: String = "key-1") throws -> any ComputerLine & ComputerChanges { try #require(lines.line(RealLinesTests.id, key) as? any ComputerLine & ComputerChanges) }
    }
    private func store() -> ComputerStore { ComputerStore(dir, keys: Drawer().box) }
    private func saved() throws -> Data { try Data(contentsOf: dir.appendingPathComponent("known.json")) }
    private func pairing(_ rig: Rig, _ store: ComputerStore) -> ComputerPairing { ComputerPairing(store, rig.lines, line: { rig.lines.line($0, $1) }, now: { Self.now }) }
    private func desk(_ rig: Rig, _ store: ComputerStore) -> ComputerDesk { ComputerDesk(store, Self.id, line: { rig.lines.line($0, $1) }, now: { Self.now }) }
    private func connected(_ rig: Rig, _ store: ComputerStore, _ key: String = "key-1") async throws -> Computer {
        rig.meets { Met(key) }
        let p = pairing(rig, store)
        await p.run(Self.code)
        guard case .connected = p.step else { Issue.record("\(p.step)"); throw CancellationError() }
        return try rig.computer(key)
    }
    private struct Late: Error {}
    private func until(_ look: () throws -> Bool) async throws {
        let end = ContinuousClock.now + .seconds(20)
        while try !look() { guard ContinuousClock.now < end else { throw Late() }; try await Task.sleep(for: .milliseconds(2)) }
    }

    /// A line counts only once `hello` was answered on it, and so does each one that comes after it.
    @Test func nothingIsAskedOnALineBeforeTheGreeting() async throws {
        let rig = try Rig(), line = try rig.line(), computer = try rig.computer()
        #expect(computer.its.value.dials == 0, "dialed by itself")
        #expect(try await line.state(3) != nil); #expect(try await line.state(3) != nil)
        #expect(computer.its.value.asked == [Self.hello, "GET /caboose/3/state", "GET /caboose/3/state"])
        _ = try await line.hello(); #expect(computer.its.value.asked.last == "GET /caboose/hello", "once for each line is enough")
        computer.loses(.broke); computer.goes(.open); computer.its.change { $0.asked = [] }
        _ = try await line.call(3, .addFolder)
        #expect(computer.its.value.asked == [Self.hello, "POST /caboose/3/call"])
    }

    @Test func aComputerThatCallsItselfSomethingElseIsNotListenedTo() async throws {
        let rig = try Rig(), store = store(), computer = try await connected(rig, store), before = try saved()
        computer.its.change { $0.calledItself = "dev-ffffffffffffffff"; $0.asked = [] }
        let line = try rig.line()
        await #expect(throws: ComputerNotVerified.self) { try await line.hello() }
        computer.loses(.broke); computer.goes(.open)
        await #expect(throws: ComputerNotVerified.self) { try await line.call(3, .addFolder) }
        #expect(computer.its.value.asked == ["GET /caboose/hello", Self.hello], "it was asked for more")
        #expect(try saved() == before)
        #expect(rig.lines.line("dev-ffffffffffffffff", "key-1") == nil, "another id than that of the key"); #expect(rig.lines.line(Self.id, "none") == nil)
    }

    /// The name is only a part of the key, so two computers can have the same one.
    @Test func aStrangerWithTheNameOfMyComputerReplacesNothing() async throws {
        let rig = try Rig(), store = store(); _ = try await connected(rig, store)
        let before = try saved(), p = pairing(rig, store)
        rig.meets { Met("key-2", "bb") }
        await p.run(Self.code); #expect(p.step == .not(.other))
        rig.meets { throw PairingFault.OtherComputer }
        p.again(); await p.run(Self.code); #expect(p.step == .not(.other))
        #expect(try saved() == before)
        guard case .text("key-1") = try store.key(Self.id) else { Issue.record("another key"); return }
    }

    @Test func wordsWithoutALanguageStandInBoth() async throws {
        let rig = try Rig()
        rig.meets { Met("key-1", "aa", [["maple", "river", "lantern"], ["Ahorn", "Fluss", "Laterne"]]) }
        guard case .met(let met) = try await rig.lines.meet(Self.code) else { Issue.record("not met"); return }
        #expect(met.words == ["maple / Ahorn", "river / Fluss", "lantern / Laterne"])
    }

    /// The question about the local network lies over the app at the first call at home.
    @Test func aCallThatFailedUnderAQuestionOfTheSystemIsMadeOnceMore() async throws {
        let rig = try Rig(), tries = Watched(0)
        rig.meets { [lines = rig.lines] in tries.change { $0 += 1 }; if tries.value == 1 { lines.covered() }; throw PairingFault.NotReached }
        let meets = Task { try await rig.lines.meet(Self.code) }
        try await tries.first { $0 == 1 }
        try await Task.sleep(for: .milliseconds(100)); #expect(tries.value == 1, "it called again under the question")
        rig.lines.front()
        guard case .not(.noSuchComputer) = try await meets.value else { Issue.record("met"); return }
        #expect(tries.value == 2)
        guard case .not(.noSuchComputer) = try await rig.lines.meet(Self.code) else { Issue.record("met"); return }
        #expect(tries.value == 3, "without a question once is enough")
    }

    /// The line breaks and the app is put away while somebody at the computer reads the words.
    @Test func theYesComesOverALineThatWasLostAndAnAppThatWasAway() async throws {
        let rig = try Rig(back: .seconds(3)), p = pairing(rig, store())
        rig.made { $0.standing = .waiting; $0.more["hello"] = { $0.its.change { $0.broke += 1 }; throw RequestFault.Broke } }
        let run = Task { await p.run(Self.code) }
        try await until { if case .words = p.step { true } else { false } }
        let computer = try rig.computer()
        // The one that found no line yet, and one on the line that it dialed. Then it waits for another line.
        try await computer.its.first { $0.broke >= 2 }; #expect(computer.its.value.asked.first == "GET /caboose/hello?wait=30&model=Pixel%209")
        computer.goes(.waiting, .broke); computer.goes(.open)
        // Until the third one broke too, or it would hear the yes that is only for later.
        try await computer.its.first { $0.broke >= 3 }
        rig.lines.away(); computer.its.change { $0.standing = .in; $0.more = [:] }
        try await Task.sleep(for: .milliseconds(3300)) // Longer than a line may take to come back: while the app is away nobody counts.
        guard case .words = p.step else { Issue.record("\(p.step)"); return }
        rig.lines.front(); await run.value
        guard case .connected = p.step else { Issue.record("\(p.step)"); return }
    }

    @Test func aLineThatDoesNotComeBackEndsThePairing() async throws {
        let rig = try Rig(), store = store(), p = pairing(rig, store)
        rig.made { $0.more["hello"] = { $0.goes(.waiting, .broke); throw RequestFault.Broke } }
        await p.run(Self.code)
        #expect(p.step == .not(.brokeOff)); #expect(try store.book.computers.isEmpty)
    }

    @Test func aNoIsANoAndTheKeyIsLetGo() async throws {
        let rig = try Rig(), store = store(), p = pairing(rig, store)
        rig.made { $0.standing = .unknown }
        await p.run(Self.code); #expect(p.step == .not(.saidNo))
        rig.made { $0.more["hello"] = { $0.goes(.revoked); throw RequestFault.Broke } }; rig.meets { Met("key-2") }
        p.again(); await p.run(Self.code)
        #expect(p.step == .not(.notLetIn)); #expect(try store.book.computers.isEmpty)
    }

    @Test func connectedAgainTheOldLineRests() async throws {
        let rig = try Rig(), store = store(), old = try await connected(rig, store); #expect(old.state().line == .open)
        _ = try await connected(rig, store, "key-2")
        #expect(old.state().line == .resting); let dials = old.its.value.dials
        rig.lines.away(); rig.lines.front(); #expect(old.its.value.dials == dials)
    }

    /// 1008 only means: ask again. The key goes with the word of the library, and with nothing else.
    @Test func takenOutKeepsTheKeyUntilItIsRevoked() async throws {
        let rig = try Rig(), store = store(), computer = try await connected(rig, store), desk = desk(rig, store)
        let page = Task { await desk.watch() }
        try await until { desk.view.reach == .here && desk.view.folders != nil }
        computer.its.change { $0.standing = .removed(.init(until: Int64(Self.now + 1000))) }
        computer.loses(.takenOut); computer.goes(.open)
        try await until { if case .removed = desk.view.computer?.access { true } else { false } }
        #expect(try store.keyIs(Self.id) == .there)
        // Put back: the same key.
        computer.its.change { $0.standing = .in }; computer.loses(.closedThere); computer.goes(.open)
        try await until { desk.view.computer?.access == .in && desk.view.reach == .here }
        for why in [WhyNot.otherKeyOrClock, .broke, .silent, .closedThere, .notReached] {
            computer.its.change { $0.opens = false }; computer.loses(why); computer.goes(.waiting, why); computer.goes(.waiting, why)
            try await until { desk.view.reach != .here }
            #expect(try store.keyIs(Self.id) == .there, "\(why)"); #expect(try store.book[Self.id]?.access == .in, "\(why)")
            computer.its.change { $0.opens = true }; computer.goes(.open); try await until { desk.view.reach == .here }
        }
        computer.loses(.broke); computer.goes(.revoked)
        try await until { desk.view.key == .gone }; await page.value
        #expect(try store.keyIs(Self.id) == .gone)
    }

    /// The computer says nothing to a phone that is out, and its line stays as it is.
    @Test func aPhoneThatIsPutBackIsSeenOnTheOpenPage() async throws {
        let rig = try Rig(), store = store(), computer = try await connected(rig, store), desk = desk(rig, store)
        computer.its.change { $0.standing = .removed(.init(until: Int64(Self.now + 1000))) }
        let page = Task { await desk.watch() }; defer { page.cancel() }
        try await until { if case .removed = desk.view.computer?.access { desk.view.reach == .here } else { false } }
        computer.its.change { $0.standing = .in }
        try await until { desk.view.computer?.access == .in && desk.view.folders != nil }
        computer.its.change { $0.asked = [] }; try await Task.sleep(for: ComputerBound.out + .milliseconds(500))
        #expect(computer.its.value.asked == [], "a phone that is in hears it by itself")
    }

    /// What the pages go by when they read a list again, or let a file go on.
    @Test func thePagesHearOfANewLineAndOfWhatIsGone() async throws {
        let rig = try Rig(), store = store(), computer = try await connected(rig, store), desk = desk(rig, store)
        let page = Task { await desk.watch() }
        try await until { desk.view.reach == .here && desk.view.folders != nil }
        let first = desk.greeted; #expect(first > 0)
        computer.loses(.broke); computer.goes(.open); try await until { desk.greeted > first }; page.cancel()
        let gone = JSON.parse(#"{"type":"fault","content":{"why":"notFound"}}"#)
        computer.its.change { $0.says = { _ in gone } }
        #expect(await desk.list("f-1", "Old") == .notThere); #expect(desk.missing == 0, "a list would be read again and again")
        #expect(await desk.open("f-1", "Plan.txt") == .notThere); #expect(desk.missing == 1)
        #expect(await desk.take("l-1", "l-1-0", proof: "proof") == .notThere); #expect(desk.missing == 2)
    }

    @Test func afterTooMuchNobodyCutsThePauseShort() async throws {
        let rig = try Rig(), computer = try await connected(rig, store()), line = try rig.line()
        computer.its.change { $0.opens = false }; computer.loses(.tooMuch); let dials = computer.its.value.dials
        await #expect(throws: ComputerTooMuch.self) { try await line.hello() }; #expect(computer.its.value.dials == dials)
        computer.goes(.open); #expect(try await line.hello() != nil)
    }

    /// Without an answer at all it is over as soon as the line says so, and not only after half a minute.
    @Test func aComputerThatIsOffIsKnownSoon() async throws {
        let rig = try Rig(); rig.made { $0.opens = false }
        let line = try rig.line(), computer = try rig.computer()
        for why in [WhyNot.notReached, .otherKeyOrClock] {
            let dials = computer.its.value.dials, asks = Task { try await line.hello() }
            try await computer.its.first { $0.dials > dials }
            computer.goes(.waiting, why); if why == .notReached { computer.goes(.dialing); computer.goes(.waiting, why) }
            if why == .notReached { await #expect(throws: URLError.self) { try await asks.value } } else { await #expect(throws: ComputerNotVerified.self) { try await asks.value } }
        }
    }

    @Test func theLineRestsWhileTheAppIsAway() async throws {
        let rig = try Rig(front: false), line = try rig.line(), computer = try rig.computer()
        let asks = Task { try await line.hello() }
        try await Task.sleep(for: .milliseconds(100)); #expect(computer.its.value.dials == 0, "dialed in the back")
        rig.lines.networkChanged(); #expect(computer.state().line == .resting)
        rig.lines.front(); #expect(try await asks.value != nil)
        rig.lines.networkChanged(); #expect(computer.state().lines == 2, "another network")
        rig.lines.covered(); #expect(computer.state().line == .open, "a question of the system ended it")
        rig.lines.away(); #expect(computer.state().line == .resting)
        rig.lines.front(); #expect(computer.state().line == .open)
        line.close(); rig.lines.away(); let dials = computer.its.value.dials; rig.lines.front(); #expect(computer.its.value.dials == dials)
        await #expect(throws: URLError.self) { try await line.hello() }
    }

    /// The app went away between the look and the dial. Nobody would end that line.
    @Test func aLineThatOpensAsTheAppGoesAwayRests() async throws {
        let rig = try Rig(), line = try rig.line(), computer = try rig.computer(), away: @Sendable () -> Void = { [lines = rig.lines] in lines.away() }
        computer.its.change { $0.meanwhile = away }
        let asks = Task { try await line.hello() }
        try await until { computer.its.value.dials > 0 && computer.state().line == .resting && computer.state().lines > 0 }
        #expect(computer.its.value.asked.count <= 1)
        rig.lines.front(); #expect(try await asks.value != nil)
        rig.lines.away(); computer.its.change { $0.meanwhile = away }; rig.lines.front(); #expect(computer.state().line == .resting)
    }

    /// The other way round: it comes back between that look and the rest. Until the next question nobody would dial.
    @Test func aLineThatRestsAsTheAppComesBackIsDialed() async throws {
        let rig = try Rig(), line = try rig.line(), computer = try rig.computer()
        #expect(try await line.hello() != nil); rig.lines.away()
        computer.its.change { $0.meanwhile = { [lines = rig.lines] in lines.away(); computer.its.change { $0.atRest = { lines.front() } } } }
        rig.lines.front(); #expect(computer.state().line == .open)
    }

    @Test func anAnswerThatIsTooLongIsNotTakenIn() async throws {
        let rig = try Rig(), line = try rig.line(), computer = try rig.computer()
        func says(_ what: String, _ pieces: String...) { let all = pieces; computer.its.change { $0.more = [what: { _ in let s = Said(200); for p in all { s.says(p) }; return s.ends() }] } }
        let hello = try computer.hello().encoded
        says("hello", hello, String(repeating: " ", count: LineRules.hello - hello.utf8.count)); #expect(try await line.hello() != nil)
        for (what, most) in [("hello", LineRules.hello), ("state", LineRules.state), ("call", LineRules.call)] {
            computer.its.change { $0.more = [:] }; _ = try await line.hello()
            says(what, String(repeating: " ", count: most), " ")
            await #expect(throws: ComputerUnreadable.self, "\(what)") {
                switch what { case "hello": _ = try await line.hello(); case "state": _ = try await line.state(3); default: _ = try await line.call(3, .addFolder, id: "k-1") }
            }
        }
    }

    /// An app that comes back does not say that the computer cannot be reached before it has tried.
    @Test func aPageKeepsWhatItKnewWhileTheAppIsAway() async throws {
        let rig = try Rig(), store = store(), computer = try await connected(rig, store), desk = desk(rig, store)
        let page = Task { await desk.watch() }; defer { page.cancel() }
        try await computer.its.first { $0.lives.count == 1 }; try await until { desk.view.folders != nil }
        computer.its.change { $0.opens = false }; rig.lines.away(); rig.lines.front()
        try await Task.sleep(for: .milliseconds(100)); #expect(desk.view.reach == .here)
        computer.goes(.open); try await computer.its.first { $0.lives.count == 2 }; #expect(desk.view.reach == .here)
        rig.lines.away(); rig.lines.front(); computer.goes(.waiting, .notReached)
        try await until { desk.view.reach == .notHere }
    }

    @Test func theLiveLineTellsEachThingAndTakesTheStateWhenItCannotReadOne() async throws {
        let rig = try Rig(), line = try rig.line(), computer = try rig.computer()
        let heard = Watched<[ComputerLive]>([])
        let live = Task { try await line.live(3, after: 7) { m in heard.change { $0.append(m) } } }
        guard case .state = try await heard.first({ $0.count == 1 })[0] else { Issue.record("no state"); return }
        #expect(computer.its.value.asked.contains("GET /caboose/3/live?after=7"))
        let open = try #require(computer.its.value.lives.first)
        open.says("data: {\"type\":\"good"); open.says("bye\",\"content\":{\"removed\":false}}\n\ndata: {\"type\":\"song\"}\n\n")
        let all = try await heard.first { $0.count == 3 }
        guard case .goodbye = all[1], case .state = all[2] else { Issue.record("\(all)"); return }
        #expect(computer.its.value.asked.last == "GET /caboose/3/state")
        computer.loses(.broke)
        await #expect(throws: URLError.self) { try await live.value }
        // Only a new line is worth another look.
        let done = Watched(false), waits = Task { try await line.changed(); done.change { $0 = true } }
        try await Task.sleep(for: .milliseconds(100)); #expect(!done.value)
        computer.goes(.open); _ = try await rig.line().hello(); try await waits.value
    }

    /// Two pages: the later one takes the live line over, and gives it back.
    @Test func aLiveLineThatWasTakenOverComesBack() async throws {
        let rig = try Rig(), first = try rig.line(), second = try rig.line(), computer = try rig.computer()
        let one = Task { _ = try await first.hello(); try await first.live(3, after: 0) { _ in } }
        try await computer.its.first { $0.lives.count == 1 }
        let two = Task { _ = try await second.hello(); try await second.live(3, after: 0) { _ in } }
        try await computer.its.first { $0.lives.count == 2 }
        _ = computer.its.value.lives[0].ends(); try await one.value
        let done = Watched(false), waits = Task { try await first.changed(); done.change { $0 = true } }
        try await Task.sleep(for: .milliseconds(100)); #expect(!done.value)
        two.cancel(); try await waits.value
    }

    /// The question goes as to any AI server, and the rest of a broken answer is asked for under its id.
    @Test func anAnswerComesOverTheLineAndGoesOnWhereItBroke() async throws {
        let rig = try Rig(), store = store(), computer = try await connected(rig, store), line = try rig.line(), out = Watched("")
        let take: @MainActor (Data) async throws -> Void = { d in out.change { $0 += String(decoding: d, as: UTF8.self) } }
        computer.its.change { $0.headers = []; $0.more["completions"] = { _ in Said(200, "ab", "cd").breaks() } }
        await #expect(throws: URLError.self) { try await line.question(3, "q-1", "{}", from: 0, for: .question, take: take) }
        #expect(computer.its.value.asked.last == "POST /v1/chat/completions")
        for h in [Header(name: "caboose-request", value: "q-1"), Header(name: "caboose-keep", value: "1")] { #expect(computer.its.value.headers.contains(h)) }
        for use in AskFor.allCases {
            computer.its.change { $0.headers = []; $0.more["completions"] = { _ in Said(200, "").ends() } }; _ = try await line.question(3, "q-1", "{}", from: 0, for: use) { _ in }
            let sent = computer.its.value.headers; #expect(sent.contains(Header(name: "caboose-for", value: use.rawValue)) && sent.contains { $0.name == "caboose-keep" } == use.kept)
        }
        computer.its.change { $0.more["q-1"] = { _ in Said(200, "ef").ends() } }; #expect(try await line.question(3, "q-1", nil, from: 4, for: .question, take: take) == true)
        #expect(out.value == "abcdef"); #expect(computer.its.value.asked.last == "GET /caboose/3/answer/q-1?from=4")
        computer.its.change { $0.more["completions"] = { _ in Said(409, #"{"error":{"type":"caboose","code":"changed"}}"#).ends() } }
        do { _ = try await line.question(3, "q-1", "{}", from: 0, for: .question, take: take); Issue.record("it was refused") } catch let e as ComputerRefused { #expect(e.refusal.why == .changed) }
        // The fault of a service is not one of the computer.
        computer.its.change { $0.more["completions"] = { _ in Said(429, #"{"error":{"type":"rate_limit"}}"#).ends() } };
        do { _ = try await line.question(3, "q-1", "{}", from: 0, for: .question, take: take); Issue.record("it was refused") } catch let e as ComputerServiceFault { #expect(e.status == 429) }
        // Nothing of it went out on a line that does not greet.
        let name = computer.its.value.calledItself
        computer.loses(.broke); computer.goes(.open); computer.its.change { $0.calledItself = "dev-ffffffffffffffff" }
        await #expect(throws: ComputerNeverLeft.self) { try await line.question(3, "q-1", "{}", from: 0, for: .question, take: take) }
        computer.its.change { $0.calledItself = name }; _ = try await line.hello()
        let asked = computer.its.value.asked.count
        #expect(try await line.question(3, "../state", "{}", from: 0, for: .question, take: take) == nil); #expect(computer.its.value.asked.count == asked, "an id that leads elsewhere")
    }

    @Test func aFileComesInPiecesAndGoesOnFromWhereItWas() async throws {
        let rig = try Rig(), store = store(), line = try rig.line(), computer = try rig.computer(), out = Watched("")
        let take: @MainActor (Data) async throws -> Void = { d in out.change { $0 += String(decoding: d, as: UTF8.self) } }
        computer.its.change { $0.more["p-1"] = { _ in Said(200, "ab", "cd").breaks() } }
        await #expect(throws: URLError.self) { try await line.parcel(3, "p-1", from: 0, take: take) }
        computer.its.change { $0.more["p-1"] = { _ in Said(206, "ef").ends() } }
        #expect(try await line.parcel(3, "p-1", from: 4, take: take) == true)
        #expect(out.value == "abcdef"); #expect(computer.its.value.headers == [Header(name: "range", value: "bytes=4-")])
        // Bytes from the beginning in the place of the rest would damage the file.
        computer.its.change { $0.more["p-1"] = { _ in Said(200, "abcdef").ends() } }; #expect(try await line.parcel(3, "p-1", from: 4, take: take) == nil)
        let desk = try await { _ = try await connected(rig, store); return self.desk(rig, store) }()
        for c in try of("parcels") {
            let code = UInt16(try #require(c["status"]?.count)), body = try #require(c["body"]).encoded
            computer.its.change { $0.more["p-1"] = { _ in Said(code, body).ends() } }
            let said = await desk.bytes("p-1", from: 0, take: take), until = c["body"]?["until"]?.count
            let want: ComputerDesk.Said? = switch c["said"]?.text { case "NotAllowed": .notAllowed; case "Failed": .failed; case "NotThere": .notThere; case .some(let s) where s.hasPrefix("Paused"): .paused(until: until); default: nil }
            #expect(said == want, "\(c)")
        }
        #expect(try await line.parcel(3, "p-2", from: 0, take: take) == false); #expect(try await line.parcel(3, "../state", from: 0, take: take) == false)
        #expect(out.value == "abcdef")
        try await line.have(3, "p-1"); #expect(computer.its.value.asked.last == "DELETE /caboose/3/parcel/p-1")
    }

    private func fetch(_ desk: ComputerDesk, _ part: ComputerPart, ask: (() async -> ComputerDesk.Said)? = nil) -> ComputerFetch {
        ComputerFetch(ComputerItem(name: "Plan.txt", path: "Plan.txt", files: nil, bytes: 6, changed: 1), ask: ask ?? { await desk.open("f-1", "Plan.txt") }, bytes: { await desk.bytes($0, from: $1, take: $2) },
                      have: { await desk.have($0) }, part: part, free: { .max / 2 }, mobile: { false }, paused: { await desk.paused() })
    }

    /// A pause refuses the folders and ends a file on its way. What is listed stays, and what was refused comes once after it, by itself.
    @Test func aPauseTakesNothingAwayAndGoesOnOnceAfterIt() async throws {
        let rig = try Rig(), store = store(), computer = try await connected(rig, store), desk = desk(rig, store), end = Self.now + 3600
        let page = Task { await desk.watch() }; defer { page.cancel() }
        try await until { desk.view.reach == .here && desk.view.folders != nil }
        let list = JSON.parse(#"{"type":"page","content":{"items":[{"name":"Plan.txt","path":"Plan.txt","bytes":6,"changed":1}],"more":"2"}}"#)
        let sum = SHA256.hash(data: Data("abcdef".utf8)).map { String(format: "%02x", $0) }.joined()
        let file = JSON.parse(#"{"type":"parcel","content":{"parcel":"p-1","name":"Plan.txt","bytes":6,"sha256":"\#(sum)","until":\#(end)}}"#)
        computer.its.change { $0.says = { $0 == "list" ? list : file } }
        let listing = ComputerListing { await desk.list("f-1", $0, find: $1, after: $2) }
        await listing.look("", ""); #expect(listing.shown.items?.count == 1)
        let part = ComputerPart(dir.appendingPathComponent("fetch")), fetch = fetch(desk, part), open = Said(200, "abc")
        computer.its.change { $0.more["p-1"] = { _ in open } }
        let going = Task { await fetch.go() }
        try await until { fetch.step == .going(3, of: 6) }

        // The bytes end first, and what the page knows of the pause comes from the question after it.
        // Whoever asks for the bytes in the pause is refused, as by a real computer.
        computer.its.change { $0.pause = .obj(("until", .int(end))); $0.more["p-1"] = { _ in Said(503, #"{"why":"paused","until":\#(end)}"#).ends() } }; open.breaks(); await going.value
        #expect(fetch.step == .not(.there(.paused(until: end))))
        #expect(ComputerPageWords.not(.there(.paused(until: end)), "Studio", now: Self.now, zone: .gmt).title == "Studio is paused until 20:00.")
        #expect(await part.size == 3, "what came stays"); #expect(desk.view.pause(Self.now) != nil)
        await listing.more(); #expect(listing.shown.said == .paused(until: end)); #expect(listing.shown.items?.count == 1)
        await listing.look("", ""); #expect(listing.shown.said == .paused(until: end)); #expect(listing.shown.items?.count == 1); #expect(listing.shown.more == "2")
        await fetch.back(); #expect(fetch.step == .not(.there(.paused(until: end))), "tried in the pause")

        computer.goesOn(); try await until { desk.view.pause(Self.now) == nil }
        computer.its.change { $0.more["p-1"] = { _ in Said(206, "def").ends() }; $0.asked = [] }
        await fetch.back(); await fetch.back(); await listing.goesOn(); await listing.goesOn()
        guard case .here(let here, _, _) = fetch.step, case .page? = listing.shown.said else { Issue.record("\(fetch.step)"); return }
        #expect(try String(contentsOf: here, encoding: .utf8) == "abcdef")
        let asked = computer.its.value.asked
        #expect(asked.count { $0.hasSuffix("/call") } == 1, "only the list is asked for again"); #expect(asked.count { $0.hasPrefix("GET") && $0.hasSuffix("/parcel/p-1") } == 1)
    }

    /// A line that is really gone is no pause.
    @Test func aFileThatIsCutWithoutAPauseGoesOnFromThere() async throws {
        let rig = try Rig(), store = store(), computer = try await connected(rig, store), desk = desk(rig, store)
        computer.its.change { $0.more["p-1"] = { _ in Said(200, "abc").breaks() } }
        let fetch = fetch(desk, ComputerPart(dir.appendingPathComponent("fetch"))) { .ready(ComputerParcel(parcel: "p-1", name: "Plan.txt", bytes: 6, sha256: "aa", until: Int64(Self.now))) }
        await fetch.go(); #expect(fetch.step == .not(.brokeOff(3, of: 6)))
    }

    /// The computer reads a file to its end before it answers, which takes minutes for a large one on a slow disk.
    @Test func aFileIsWaitedForLongerThanAnythingElse() async throws {
        let rig = try Rig(), store = store(), computer = try await connected(rig, store), desk = desk(rig, store)
        computer.its.change { $0.bounds = [] }
        _ = await desk.remove("f-9"); _ = await desk.open("f-1", "Plan.txt"); _ = await desk.list("f-1", ""); _ = await desk.take("l-1", "l-1-0", proof: "proof")
        #expect(computer.its.value.bounds == [30_000, 1_800_000, 30_000, 1_800_000])
    }

    /// Undo moves each file back before it answers, so it is waited for as long as a file is.
    @Test func testUndoWaitsAsLongAsAFileDoes() async throws {
        let rig = try Rig(), store = store(), computer = try await connected(rig, store), desk = desk(rig, store)
        computer.its.change { $0.bounds = [] }
        let undo = ComputerCall.undo(.init(did: "d-1"))
        let read = ComputerBound.of(.open(.init(folder: "f-1", path: "Plan.txt")))
        #expect(ComputerBound.of(undo) == read); #expect(ComputerBound.of(.take(.init(list: "l-1", file: "l-1-0", proof: "proof"))) == read)
        _ = await desk.hear(undo, within: ComputerBound.of(undo))
        #expect(computer.its.value.bounds == [UInt64(read.components.seconds) * 1000 + UInt64(read.components.attoseconds) / 1_000_000_000_000_000])
    }

    @Test func whatIsTooLargeIsSaid() async throws {
        let rig = try Rig(), store = store(), computer = try await connected(rig, store), desk = desk(rig, store)
        computer.its.change { $0.more["call"] = { _ in throw RequestFault.TooLarge } }; #expect(await desk.remove("f-9") == .tooLarge)
        computer.its.change { $0.more["call"] = { _ in Said(413, #"{"why":"tooLong"}"#).ends() } }; #expect(await desk.remove("f-9") == .tooLarge)
    }

    /// It has not caught up with this phone. Nobody hears of it, unless it goes on and on.
    @Test func aComputerThatNeedsAMomentIsAskedAgain() async throws {
        let rig = try Rig(), store = store(), computer = try await connected(rig, store), desk = desk(rig, store), asked = Watched(0)
        @Sendable nonisolated func held(_ seconds: String = #","seconds":1"#) -> Said { asked.change { $0 += 1 }; return Said(429, #"{"why":"tooMany"\#(seconds)}"#).ends() }
        computer.its.change { $0.ids = []; $0.more["call"] = { c in c.its.change { $0.more["call"] = nil }; return held() } }
        #expect(await desk.remove("f-9") == .done)
        let ids = computer.its.value.ids
        #expect(ids.count == 2); #expect(Set(ids).count == 1, "the same call")
        asked.change { $0 = 0 }
        computer.its.change { $0.more["p-1"] = { _ in asked.value == 0 ? held() : Said(200, "abc").ends() } }
        #expect(await desk.bytes("p-1", from: 0) { _ in } == .done); #expect(asked.value == 1)
        asked.change { $0 = 0 }; computer.its.change { $0.more["call"] = { _ in held() } }
        #expect(await desk.remove("f-9") == .later(seconds: 1)); #expect(asked.value == LineRules.patience)
        asked.change { $0 = 0 }; computer.its.change { $0.more["call"] = { _ in held("") } }
        #expect(await desk.remove("f-9") == .failed); #expect(asked.value == 1)
    }

    /// The line asks before each try, because a tunnel can be switched on at any time.
    @Test func theLineHearsWhetherThereIsATunnel() async throws {
        let rig = try Rig(), computer = try await connected(rig, store())
        #expect(rig.its.value.pairedInTunnel == false); #expect(!computer.events.hasTunnel())
        rig.its.change { $0.tunnel = true }; #expect(computer.events.hasTunnel())
        _ = try await rig.lines.meet(Self.code); #expect(rig.its.value.pairedInTunnel == true)
    }

    /// The first computers offer folders alone. One that has more to offer later changes nothing here by itself.
    @Test func aComputerIsNeverAskedAQuestion() async throws {
        for can in [["folders"], ["folders", "dance", "services", "chat"]] {
            let rig = try Rig(), store = ComputerStore(dir.appendingPathComponent("\(can.count)"), keys: Drawer().box)
            rig.made { $0.can = can }
            let computer = try await connected(rig, store), desk = desk(rig, store), page = Task { await desk.watch() }
            try await until { desk.view.reach == .here && desk.view.folders != nil }
            #expect(desk.view.can == [.folders])
            #expect(ComputerPageWords.setting(desk.view, network: true, now: Self.now).value == "Ready")
            _ = await desk.remove("f-9"); _ = await desk.list("f-1", ""); await desk.refresh(); page.cancel()
            let asked = computer.its.value.asked
            #expect(asked.count > 4 && asked.allSatisfy { $0.contains(" /caboose/") && !$0.contains("/answer/") }, "\(asked)")
        }
    }
}
