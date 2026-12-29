import Foundation
import Synchronization
import Testing
@testable import Caboose

/// What is left of a connected computer after the app was closed, and what the next start does with it. The Android app has the same tests.
@MainActor final class ComputerStoreTests {
    private let folder = URL.temporaryDirectory.appending(path: "store-\(UUID().uuidString)/computer")
    deinit { try? FileManager.default.removeItem(at: folder.deletingLastPathComponent()) }

    private nonisolated final class Drawer: Sendable {
        let keys = Mutex<[String: String]>([:])
        var box: ComputerKeys {
            ComputerKeys(save: { key, id in self.keys.withLock { $0[id] = key } }, look: { id in self.keys.withLock { $0[id] }.map { .text($0) } ?? .gone },
                         all: { self.keys.withLock { Array($0.keys) } }, remove: { id in self.keys.withLock { $0[id] = nil } })
        }
    }
    private let drawer = Drawer()

    /// What the app would know after it was closed and opened again.
    private func opened() -> ComputerStore { ComputerStore(folder, keys: drawer.box) }
    private func hello(_ standing: ComputerStanding = .in, computer: String = "c-1") -> ComputerHello {
        .init(contract: .init(oldest: 1, newest: 3), app: "0.1.0", computer: computer, name: "Study", language: "en", standing: standing, can: [])
    }
    private func ended(_ n: Int64, _ work: String) -> ComputerLive { .news(.init(n: n, at: 100, news: .workEnded(.init(work: work)))) }
    @discardableResult private func pair(_ store: ComputerStore, _ id: String = "c-1", key: String = "key-1", now: Int = 100) throws -> ComputerStore {
        let pairing = try store.meets(id, key: key, typed: false)
        try store.connected(id, pairing, hello(computer: id), now: now)
        return store
    }
    private func paired() throws -> ComputerStore { try pair(opened()) }
    private func pairing(_ store: ComputerStore, _ id: String) throws -> String { try #require(store.book[id]?.pairing) }
    /// What comes over the line of the pairing of now.
    private func hear(_ store: ComputerStore, _ id: String = "c-1", _ f: (inout ComputerBook) -> Void) throws { try store.change(id, pairing(store, id), f) }
    private func kept(_ store: ComputerStore, _ id: String = "c-1", _ work: String = "w-1") throws -> KeptWork? { try store.works(id, pairing(store, id))[work] }
    private func card(_ store: ComputerStore, _ id: String = "c-1") throws { _ = try store.works(id, pairing(store, id)).change("w-1", 100) { $0.cards = [.init(ok: "o-1", byItself: true)] } }
    private var there: Bool { FileManager.default.fileExists(atPath: folder.path) }
    private var file: URL { folder.appending(path: "known.json") }
    private func text(_ name: String = "known.json") throws -> String { try String(contentsOf: folder.appending(path: name), encoding: .utf8) }
    private var keyed: [String] { drawer.keys.withLock { $0.keys.sorted() } }

    @Test func nothingOfAComputerIsKeptBeforeBothSidesSaidYes() throws {
        let store = opened()
        var p = try store.meets("c-1", key: "key-1", typed: true)
        try store.connected("c-1", p, hello(), now: 100)
        #expect(try store.key("c-1") == .gone && !there)
        try store.connected("c-1", p, hello(computer: "c-2"), now: 100); try store.unmet("c-1"); try store.theyMatch("c-1", p, now: 100)
        #expect(try store.key("c-1") == .gone && !there && keyed.isEmpty)
        p = try store.meets("c-1", key: "key-1", typed: true); try store.connected("c-1", p, hello(), now: 100); try store.theyMatch("c-1", p, now: 110)
        #expect(try store.key("c-1") == .text("key-1") && opened().key("c-1") == .text("key-1"))
        let known = try #require(opened().book["c-1"])
        #expect(known.name == "Study" && known.contact == 110 && known.shown == 0 && known.access == .in && known.pairing == p)
        #expect(try !text().contains("key-1"))
    }

    /// The keys that pick a file, by the computers that keep theirs.
    @Test func theKeyThatPicksFilesGoesWithItsComputer() throws {
        let kept = Mutex<[Set<ComputerId>]>([])
        func store() -> ComputerStore { var keys = drawer.box; keys.picks = { ids in kept.withLock { $0.append(ids) } }; return ComputerStore(folder, keys: keys) }
        let first = try pair(pair(store()), "c-2", key: "key-2"); kept.withLock { $0 = [] }
        try first.disconnect("c-1"); #expect(kept.withLock { $0 } == [["c-2"]])
        try first.disconnect("c-2"); #expect(kept.withLock { $0.last } == [])
        kept.withLock { $0 = [] }; _ = try store().book; #expect(kept.withLock { $0 } == [[]], "one that a broken disconnect left")
    }
    @Test func eachComputerHasAKeyOfItsOwnInTheKeychain() throws {
        defer { for id in ["pick-a", "pick-b"] { Keychain.remove(id, in: .pick) } }
        for id in ["pick-a", "pick-b"] { try Keychain.save("x", for: id, in: .pick) }
        PhonePickKey.keepOnly(["pick-b"])
        #expect(Keychain.read("pick-a", in: .pick) == nil && Keychain.read("pick-b", in: .pick) == "x")
    }

    @Test func whatWasShownAndTheOpenEndsAreKeptTogether() throws {
        let store = try paired()
        try hear(store) { _ = $0.hears("c-1", self.ended(5, "w-1"), now: 110) }
        try hear(store) { _ = $0.hears("c-1", self.ended(7, "w-2"), now: 110); $0.shown("c-1", news: 8); $0.missing("c-1", work: "w-1", now: 120) }
        let known = try #require(opened().book["c-1"])
        #expect(known.shown == 8 && known.ends == [5: .init(work: "w-1", unknown: .init(at: 120)), 7: .init(work: "w-2")] && known.seen == 4)
        try hear(store) { $0.stored("c-1", work: "w-1") }
        #expect(try opened().book["c-1"]?.seen == 6)
        try hear(store) { _ = $0.hears("c-1", .goodbye(.init(removed: false)), now: 110) }
        #expect(try opened().book["c-1"]?.goodbye == .closed)
        try hear(store) { _ = $0.hears("c-1", .standing(.removed(.init(until: 900))), now: 110) }
        #expect(try opened().book["c-1"]?.access == .removed(.init(until: 900)))
    }

    @Test func whereItIsAndWhoWasShownStayOverARestart() throws {
        let store = try paired()
        let state = try #require(ContractReading.read(ComputerState.self, #"{"news":1,"computer":{"system":"linux"},"you":{"may":{"type":"onlyAi"},"paused":false},"others":[],"ai":{"state":{"type":"ready"},"room":0,"answers":{"type":"nobody"},"photos":{"type":"nobody"},"voice":{"type":"nobody"},"aloud":{"type":"nobody"},"pictures":{"type":"nobody"}},"can":[],"services":[],"folders":[],"works":[],"asks":[],"ways":["direct:192.0.2.7:5186"]}"#))
        // A file without them is one of an earlier version of the app.
        #expect(try !text().contains("ways") && !text().contains("services"))
        #expect(try opened().book["c-1"]?.ways == nil && opened().book["c-1"]?.services == [])
        try hear(store) { _ = $0.hears("c-1", .state(state), now: 110); $0.sees("c-1", service: "4") }
        #expect(try opened().book["c-1"]?.ways == ["direct:192.0.2.7:5186"] && opened().book["c-1"]?.services == ["4"])
    }

    /// What it shares counts while it is off, see `PhoneLacks.shared`.
    @Test func whatItSharedLastStaysOverARestart() throws {
        let store = try paired(), by = #"{"type":"service","content":{"service":"4"}}"#, nobody = #"{"type":"nobody"}"#
        func state(_ who: String, _ services: String) throws -> ComputerState {
            try #require(ContractReading.read(ComputerState.self, #"{"news":1,"computer":{"system":"linux"},"you":{"may":{"type":"onlyAi"},"paused":false},"others":[],"ai":{"state":{"type":"ready"},"room":0,"answers":\#(who),"photos":{"type":"nobody"},"voice":\#(who),"aloud":{"type":"nobody"},"pictures":{"type":"nobody"}},"can":[],"services":[\#(services)],"folders":[],"works":[],"asks":[]}"#))
        }
        // A file without it is one of an earlier version of the app.
        #expect(try !text().contains("shares"))
        #expect(try opened().book["c-1"]?.shares == nil && !opened().lostOne)
        let shares = try state(by, #"{"service":"4","name":"Example AI","whose":{"type":"yours"},"signedIn":false,"used":true}"#), none = try state(nobody, "")
        try hear(store) { _ = $0.hears("c-1", .state(shares), now: 110) }
        #expect(try opened().book["c-1"]?.shares == ["chat", "hearing"])
        try hear(store) { _ = $0.hears("c-1", .state(none), now: 120) }
        #expect(try opened().book["c-1"]?.shares == [], "the service was taken away")
    }

    /// The phone must not say `seen` for something that the disk does not know.
    @Test func aChangeThatIsNotSavedDidNotHappen() throws {
        let store = try paired()
        try FileManager.default.createDirectory(at: folder.appending(path: "known.json.new"), withIntermediateDirectories: true)
        #expect(throws: (any Error).self) { try self.hear(store) { $0.shown("c-1", news: 8) } }
        #expect(try store.book["c-1"]?.shown == 0)
        #expect(throws: (any Error).self) { try store.disconnect("c-1") }
        #expect(try store.book["c-1"] != nil && store.key("c-1") == .text("key-1"))
    }

    @Test func theTimeAloneIsWrittenNowAndThen() throws {
        let store = try paired()
        try hear(store) { $0.hears("c-1", self.hello(), now: 699) }
        #expect(try store.book["c-1"]?.contact == 699 && opened().book["c-1"]?.contact == 100)
        try hear(store) { $0.hears("c-1", self.hello(), now: 700) }
        #expect(try opened().book["c-1"]?.contact == 700)
    }

    /// Its id has letters that no random id has, so that one found in a file is its own.
    @Test func disconnectedOrConnectedAgainLeavesNothingOfItsWorks() throws {
        let id = "study-1", store = try pair(pair(opened(), id), "c-2")
        try card(store, id); try card(store, "c-2"); try hear(store, id) { $0.shown(id, news: 8) }
        let p = try store.meets(id, key: "key-2", typed: true); try store.connected(id, p, hello(computer: id), now: 200)
        #expect(try kept(opened(), id) != nil && store.key(id) == .text("key-1"))
        try store.theyMatch(id, p, now: 200)
        #expect(try kept(opened(), id) == nil && kept(opened(), "c-2") != nil)
        #expect(try opened().key(id) == .text("key-2") && opened().book[id]?.shown == 0)
        try card(store, id)
        #expect(try text().contains(id) && text("works.json").contains(id))
        try store.disconnect(id)
        // Before the next start, which would take away what was left.
        #expect(try !text().contains(id) && !text("works.json").contains(id))
        #expect(try opened().book[id] == nil && opened().key(id) == .gone && keyed == [pairing(store, "c-2")])
    }

    @Test func anAnswerOfAPairingThatIsOverChangesNothing() throws {
        let store = try paired(), old = try pairing(store, "c-1"), works = store.works("c-1", old)
        func late() throws {
            let before = try text() + text("works.json")
            #expect(throws: PairingIsOver.self) { try store.change("c-1", old) { $0.hears("c-1", self.hello(.visitOver), now: 900) } }
            #expect(throws: PairingIsOver.self) { _ = try works.change("w-1", 900) { $0.whole = true } }
            #expect(throws: PairingIsOver.self) { _ = try works["w-1"] }
            #expect(try text() + text("works.json") == before)
        }
        try card(store)
        try store.disconnect("c-1"); try late()
        try pair(store, key: "key-2"); try late()
        #expect(try store.book["c-1"]?.access == .in && opened().book["c-1"]?.access == .in)
    }

    @Test func aComputerWithAKnownIdAndAnotherKeyIsSaidToReplaceIt() throws {
        let store = try paired()
        func replaces(_ key: String) throws -> Bool? { _ = try store.meets("c-1", key: key, typed: true); return try store.book.met.first?.replaces }
        #expect(try replaces("key-2") == true && replaces("key-1") == false)
        try store.disconnect("c-1")
        #expect(try replaces("key-2") == false)
    }

    @Test func aKeyThatIsGoneIsNotOneThatIsShut() throws {
        _ = try paired()
        var box = drawer.box
        box.look = { _ in .notNow }
        #expect(try ComputerStore(folder, keys: box).keyIs("c-1") == .notNow && opened().keyIs("c-1") == .there)
        drawer.keys.withLock { $0 = [:] }
        #expect(try opened().keyIs("c-1") == .gone)
    }

    @Test func oneDamagedEntryCostsOnlyItself() throws {
        let store = try pair(paired(), "c-2")
        try card(store); try card(store, "c-2")
        var whole = try text()
        let at = try #require(whole.range(of: #""shown":0"#))
        whole.replaceSubrange(at, with: #""shown":"x""#)
        try Data(whole.utf8).write(to: file)
        let left = try #require(opened().book.computers.first?.id), lost = left == "c-1" ? "c-2" : "c-1"
        #expect(try opened().book.computers.count == 1 && opened().key(left) == .text("key-1") && keyed == [pairing(opened(), left)])
        #expect(try !text("works.json").contains(lost) && text("works.json").contains(left))
        // The page says so once, also after another start.
        #expect(try opened().lostOne)
        try hear(opened(), left) { $0.shown(left, news: 1) }
        #expect(try opened().lostOne)
        try opened().toldLost()
        #expect(try !opened().lostOne && opened().book.computers.count == 1)
        try Data("[{".utf8).write(to: file)
        #expect(try opened().lostOne && opened().book.computers.isEmpty && keyed.isEmpty)
    }

    /// The key of the new pairing is there and the file is not.
    @Test func aPairingThatBreaksOffLeavesTheOneBeforeWithItsOwnKey() throws {
        let store = try paired(), old = try pairing(store, "c-1"), next = folder.appending(path: "known.json.new")
        try FileManager.default.createDirectory(at: next, withIntermediateDirectories: true)
        #expect(throws: (any Error).self) { try self.pair(store, key: "key-2") }
        try FileManager.default.removeItem(at: next)
        #expect(keyed.count == 2)
        #expect(try opened().key("c-1") == .text("key-1") && pairing(opened(), "c-1") == old && keyed == [old])
        try pair(opened(), key: "key-2")
        #expect(try opened().key("c-1") == .text("key-2") && keyed == [pairing(opened(), "c-1")])
    }

    @Test func damagedWorksAreSaidOnce() throws {
        try card(paired())
        #expect(try !opened().lostWorks)
        try Data("[{".utf8).write(to: folder.appending(path: "works.json"))
        #expect(try opened().lostWorks && opened().lostWorks)
        let store = opened()
        #expect(try !store.lostOne && kept(store) == nil)
        try store.toldLostWorks()
        #expect(try !store.lostWorks && !opened().lostWorks && opened().keyIs("c-1") == .there)
    }

    @Test func theStartTakesAwayWorksThatAreOver() async throws {
        let store = try paired()
        _ = try store.works("c-1", pairing(store, "c-1")).change("w-1", 100) { $0.whole = true }
        for day in 7...9 {
            #expect(try kept(opened()) != nil)
            try await starts(100 + day * 86_400) { _, _ in Issue.record("asked"); return nil }
        }
        #expect(try kept(opened()) == nil)
    }

    @Test func aDisconnectThatBrokeOffIsFinishedAtTheNextStart() throws {
        let store = try pair(paired(), "c-2"), next = folder.appending(path: "works.json.new")
        try card(store); try card(store, "c-2")
        try FileManager.default.createDirectory(at: next, withIntermediateDirectories: true)
        #expect(throws: (any Error).self) { try store.disconnect("c-1") }
        drawer.keys.withLock { $0["p-old"] = "key-1" }
        try FileManager.default.removeItem(at: next)
        #expect(try text("works.json").contains("c-1"))
        #expect(try kept(opened(), "c-2") != nil && !text("works.json").contains("c-1") && keyed == [pairing(opened(), "c-2")] && !opened().lostOne)
    }

    @Test func aFileThatCannotBeReadIsNotWrittenOver() throws {
        let store = try paired(), mark = try pairing(store, "c-1")
        try card(store)
        let before = try text()
        try FileManager.default.setAttributes([.posixPermissions: 0], ofItemAtPath: file.path)
        #expect(throws: (any Error).self) { try self.opened().book }
        #expect(throws: (any Error).self) { _ = try self.opened().meets("c-2", key: "key-2", typed: false) }
        try FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: file.path)
        #expect(try text() == before && keyed == [mark] && text("works.json").contains("c-1"))
    }

    /// The real drawer, with an id that no computer has.
    @Test func theKeyLiesInTheKeychain() throws {
        let keys = ComputerKeys(), id = "test-\(UUID().uuidString.lowercased())"
        defer { keys.remove(id) }
        try keys.save("key-1", id)
        #expect(keys.all()?.contains(id) == true)
        #expect(keys.look(id) == .text("key-1") && Keychain.look(id, in: .server) == .gone)
        keys.remove(id)
        #expect(keys.look(id) == .gone)
    }

    // MARK: The next start

    private nonisolated final class Line: ComputerLine {
        let said: ComputerHello?, works: [ComputerWork], list: ComputerCallResult
        let asked = Mutex<[String]>([])
        let seen: ComputerCallResult?, before: @Sendable () throws -> Void
        /// A start is refused until `seen` has come, or for good.
        let frees: Bool, told = Mutex(false), ids = Mutex<Set<String>>([])
        init(_ said: ComputerHello?, _ works: [String] = [], list: ComputerCallResult = .fault(.init(why: .notFound, seconds: nil, until: nil)), seen: ComputerCallResult? = .done, frees: Bool = true,
             before: @escaping @Sendable () throws -> Void = {}) {
            self.said = said; self.list = list; self.seen = seen; self.frees = frees; self.before = before
            self.works = works.map { .init(work: $0, kind: .job, place: "Holiday", started: 90, doing: nil, state: ComputerStoreTests.done, tried: nil) }
        }
        private func add(_ s: String) { asked.withLock { $0.append(s) } }
        var all: [String] { asked.withLock { $0 } }
        func hello() async throws -> ComputerHello? { guard let said else { throw URLError(.timedOut) }; add("hello"); try before(); return said }
        func state(_ contract: Int) async throws -> ComputerState? {
            add("state \(contract)")
            let ai = ComputerAi(state: .nobody, room: 0, answers: .nobody, photos: .nobody, voice: .nobody, aloud: .nobody, pictures: .nobody, computerSwitchedOff: nil)
            return .init(news: 8, computer: .init(name: "Study", system: .linux, paused: nil), you: .init(name: "Priya", may: .onlyAi, leaves: nil, paused: false), others: [], ai: ai,
                         can: [], services: [], folders: [], ownFolder: nil, works: works, asks: [])
        }
        func call(_ contract: Int, _ call: ComputerCall, id: String) async throws -> ComputerCallResult? {
            switch call {
            case .showList(let l): add("list \(l.work)"); return list
            case .seen(let s): add("seen \(s.news)"); told.withLock { $0 = true }; return seen
            case .start(let s):
                add("start \(s.work)"); ids.withLock { _ = $0.insert(id) }
                return frees && told.withLock { $0 } ? .work(works[0]) : .fault(.init(why: .endsNotSeen, seconds: nil, until: nil))
            default: add("?"); return .done
            }
        }
    }
    private nonisolated static let done = ComputerWorkState.ended(.init(files: [], count: 1, parcels: [], bytesBefore: nil, moved: nil, folders: nil, undo: nil, leftBehind: nil, alreadyThere: nil))
    private func starts(_ now: Int = 200, _ line: @Sendable (String, String) -> (any ComputerLine)?) async throws { try await ComputerCatchUp.run(opened(), now: { now }, line: line) }
    private func nobody() async throws { try await starts { _, _ in Issue.record("asked"); return nil } }
    private func twoEnds() throws {
        try hear(paired()) { _ = $0.hears("c-1", self.ended(5, "w-1"), now: 110); _ = $0.hears("c-1", self.ended(7, "w-2"), now: 110); $0.shown("c-1", news: 8) }
    }

    @Test func aPhoneWithoutAComputerOrWithoutAnOpenEndAsksNobody() async throws {
        try await nobody()
        #expect(!there)
        let store = try paired()
        try await nobody()
        try hear(store) { _ = $0.hears("c-1", self.ended(5, "w-1"), now: 110); _ = $0.hears("c-1", .standing(.visitOver), now: 110) }
        try await nobody()
    }

    @Test func theNextStartFetchesEveryOpenEndAndSaysSeenOnce() async throws {
        try twoEnds()
        let line = Line(hello(), ["w-1", "w-2"])
        try await starts { id, key in #expect(id == "c-1" && key == "key-1"); return line }
        #expect(line.all == ["hello", "state 3", "seen 8"])
        #expect(try kept(opened(), "c-1", "w-2")?.end?.state == Self.done && opened().book["c-1"]?.ends.isEmpty == true)
        try await nobody()
    }

    @Test func anEndThatIsNotKnownHoldsBackSeen() async throws {
        try twoEnds()
        let line = Line(hello(), ["w-1"])
        try await starts { _, _ in line }
        #expect(line.all == ["hello", "state 3", "list w-2", "seen 6"])
        #expect(try opened().book["c-1"]?.ends == [7: .init(work: "w-2", unknown: .init(at: 200))])
    }

    /// The computer keeps an end for 7 days. A page says once that this one is not known.
    @Test func anEndThatIsNotKnownForEightDaysIsGivenUp() async throws {
        try twoEnds()
        let day = 86_400
        func looks(_ now: Int) async throws -> [String] { let line = Line(hello(), ["w-1"]); try await starts(now) { _, _ in line }; return line.all }
        // A computer that cannot be reached says nothing about its works.
        try await starts(30 * day) { [far = Line(nil)] _, _ in far }
        _ = try await looks(40 * day)
        #expect(try opened().book["c-1"]?.ends[7] == .init(work: "w-2", unknown: .init(at: 40 * day)))
        _ = try await looks(48 * day)
        #expect(try opened().book["c-1"]?.gaveUp.isEmpty == true)
        _ = try await looks(49 * day)
        #expect(try opened().book["c-1"]?.gaveUp.isEmpty == true)
        #expect(try await looks(50 * day) == ["hello", "state 3", "list w-2", "seen 8"])
        #expect(try opened().book["c-1"]?.ends.isEmpty == true && opened().book["c-1"]?.gaveUp == [7: .init(work: "w-2")])
        try await nobody()
        try hear(opened()) { $0.told("c-1", work: "w-2") }
        #expect(try opened().book["c-1"]?.gaveUp.isEmpty == true)
    }

    /// 20 works have ended, and the computer takes another one only after `seen`.
    @Test func aStartThatIsRefusedForItsEndsFetchesThemAndGoesOutOnceMore() async throws {
        func start(_ works: [String], frees: Bool = true) async throws -> (Bool, [String]) {
            let store = opened(), line = Line(hello(), works, frees: frees)
            let said = try await WorkStarts(store: store, computer: "c-1", pairing: pairing(store, "c-1"), contract: 3, line: line, now: { 200 }).start(.init(work: "w-9", what: .sort(.init(folder: "f-1", by: .day))))
            #expect(line.ids.withLock { $0.count } == 1)
            if case .work = said { return (true, line.all) }
            guard case .fault(let f) = said, f.why == .endsNotSeen else { Issue.record("another answer"); return (false, line.all) }
            return (false, line.all)
        }
        try twoEnds()
        // Nothing may be said to be seen before the first end is here.
        #expect(try await start(["w-2"], frees: false) == (false, ["start w-9", "state 3", "list w-1", "seen 4", "start w-9"]))
        #expect(try await start(["w-1", "w-2"]) == (true, ["start w-9", "state 3", "seen 8", "start w-9"]))
        #expect(try kept(opened(), "c-1", "w-1")?.end?.state == Self.done)
        // Once, and not at all when there is nothing new to say.
        #expect(try await start([]) == (false, ["start w-9"]))
        try hear(opened()) { $0.shown("c-1", news: 9) }
        #expect(try await start([], frees: false) == (false, ["start w-9", "seen 9", "start w-9"]))
    }

    @Test func seenIsSentUntilItIsConfirmed() async throws {
        try hear(paired()) { $0.shown("c-1", news: 8) }
        for answer: ComputerCallResult? in [nil, .fault(.init(why: .failed, seconds: nil, until: nil)), .done] {
            let line = Line(hello(), seen: answer)
            try await starts { _, _ in line }
            #expect(line.all == ["hello", "seen 8"])
        }
        #expect(try opened().book["c-1"]?.confirmed == 8)
        try await nobody()
    }

    /// The person disconnects while the start still waits for the old line.
    @Test func aStartThatIsOvertakenWritesNothing() async throws {
        try twoEnds()
        let store = opened(), new = hello()
        let line = Line(hello(.visitOver), ["w-1"]) {
            try store.disconnect("c-1")
            try store.connected("c-1", store.meets("c-1", key: "key-2", typed: false), new, now: 300)
        }
        try await ComputerCatchUp.run(store, now: { 200 }) { _, _ in line }
        #expect(line.all == ["hello"])
        #expect(try opened().book["c-1"]?.access == .in && opened().book["c-1"]?.contact == 300)
    }

    /// It syncs files to the disk, which takes long enough to be felt.
    @Test func theStartStaysAwayFromTheMainThread() async throws {
        try twoEnds()
        let main = Mutex<[Bool]>([]), line = Line(hello(), ["w-1", "w-2"])
        try await ComputerCatchUp.run(opened(), now: { main.withLock { $0.append(Thread.isMainThread) }; return 200 }) { _, _ in line }
        let was = main.withLock { $0 }
        #expect(was.count >= 3 && !was.contains(true))
    }

    @Test func whoAnswersUnderAnotherIdOrDoesNotLetThePhoneInIsAskedNothingMore() async throws {
        try twoEnds()
        let other = Line(hello(computer: "c-2")), over = Line(hello(.visitOver))
        try await starts { _, _ in other }
        #expect(try opened().book["c-1"]?.access == .in)
        try await starts { _, _ in over }
        #expect(try other.all == ["hello"] && over.all == ["hello"] && opened().book["c-1"]?.access == .visitOver)
    }

    @Test func aComputerThatCannotBeReachedDoesNotKeepTheNextOneWaiting() async throws {
        let store = try pair(paired(), "c-2")
        for c in ["c-1", "c-2"] { try hear(store, c) { _ = $0.hears(c, self.ended(5, "w-1"), now: 110); $0.shown(c, news: 5) } }
        let far = Line(nil), near = Line(hello(computer: "c-2"), ["w-1"])
        try await starts { id, _ in id == "c-1" ? far : near }
        #expect(far.all.isEmpty && near.all == ["hello", "state 3", "seen 5"])
    }

    /// One falls silent at the greeting, one at its state and one at a call. Each time the next one has its turn.
    @Test(.timeLimit(.minutes(1))) func aComputerThatNeverAnswersDoesNotKeepTheNextOneWaiting() async throws {
        struct Silent: ComputerLine {
            let id: String, line: Line
            func never() async throws { try await Task.sleep(for: .seconds(3600)) }
            func hello() async throws -> ComputerHello? { if id == "c-1" { try await never() }; return try await line.hello() }
            func state(_ contract: Int) async throws -> ComputerState? { if id == "c-2" { try await never() }; return try await line.state(contract) }
            func call(_ contract: Int, _ call: ComputerCall, id: String) async throws -> ComputerCallResult? { if case .showList = call { try await never() }; return try await line.call(contract, call, id: id) }
        }
        let all = ["c-1", "c-2", "c-3", "c-4"], store = opened()
        for c in all { try hear(pair(store, c), c) { _ = $0.hears(c, self.ended(5, "w-1"), now: 110); $0.shown(c, news: 5) } }
        let lines = Dictionary(uniqueKeysWithValues: all.map { ($0, Silent(id: $0, line: Line(hello(computer: $0), $0 == "c-3" ? [] : ["w-1"]))) })
        try await ComputerCatchUp.run(opened(), now: { 200 }, bound: .milliseconds(200)) { id, _ in lines[id] }
        #expect(all.map { lines[$0]?.line.all } == [[], ["hello"], ["hello", "state 3"], ["hello", "state 3", "seen 5"]])
    }
}
