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
                         remove: { id in self.keys.withLock { $0[id] = nil } })
        }
    }
    private let drawer = Drawer()

    /// What the app would know after it was closed and opened again.
    private func opened() -> ComputerStore { ComputerStore(folder, keys: drawer.box) }
    private func hello(_ standing: ComputerStanding = .in, computer: String = "c-1") -> ComputerHello {
        .init(contract: .init(oldest: 1, newest: 3), app: "0.1.0", computer: computer, name: "Study", language: "en", standing: standing, can: [])
    }
    private func ended(_ n: Int64, _ work: String) -> ComputerLive { .news(.init(n: n, at: 100, news: .workEnded(.init(work: work)))) }
    private func paired() throws -> ComputerStore {
        let store = opened()
        try store.meets("c-1", key: "key-1", typed: false)
        try store.connected("c-1", hello(), now: 100)
        return store
    }
    private var there: Bool { FileManager.default.fileExists(atPath: folder.path) }

    @Test func nothingOfAComputerIsKeptBeforeBothSidesSaidYes() throws {
        let store = opened()
        try store.meets("c-1", key: "key-1", typed: true)
        try store.connected("c-1", hello(), now: 100)
        #expect(try store.key("c-1") == .gone && !there)
        try store.connected("c-1", hello(computer: "c-2"), now: 100); try store.unmet("c-1"); try store.theyMatch("c-1", now: 100)
        #expect(try store.key("c-1") == .gone && !there)
        #expect(drawer.keys.withLock { $0.isEmpty })
        try store.meets("c-1", key: "key-1", typed: true); try store.connected("c-1", hello(), now: 100); try store.theyMatch("c-1", now: 110)
        #expect(try store.key("c-1") == .text("key-1") && opened().key("c-1") == .text("key-1"))
        let known = try #require(opened().book["c-1"])
        #expect(known.name == "Study" && known.contact == 110 && known.shown == 0 && known.access == .in)
        #expect(try !String(contentsOf: folder.appending(path: "known.json"), encoding: .utf8).contains("key-1"))
    }

    @Test func whatWasShownAndTheOpenEndsAreKeptTogether() throws {
        let store = try paired()
        try store.change { _ = $0.hears("c-1", self.ended(5, "w-1"), now: 110) }
        try store.change { _ = $0.hears("c-1", self.ended(7, "w-2"), now: 110); $0.shown("c-1", news: 8) }
        let known = try #require(opened().book["c-1"])
        #expect(known.shown == 8 && known.ends == [5: "w-1", 7: "w-2"] && known.seen == 4)
        try store.change { $0.stored("c-1", work: "w-1") }
        #expect(try opened().book["c-1"]?.seen == 6)
        try store.change { _ = $0.hears("c-1", .goodbye(.init(removed: false)), now: 110) }
        #expect(try opened().book["c-1"]?.goodbye == .closed)
        try store.change { _ = $0.hears("c-1", .standing(.removed(.init(until: 900))), now: 110) }
        #expect(try opened().book["c-1"]?.access == .removed(.init(until: 900)))
    }

    /// The phone must not say `seen` for something that the disk does not know.
    @Test func aChangeThatIsNotSavedDidNotHappen() throws {
        let store = try paired()
        try FileManager.default.createDirectory(at: folder.appending(path: "known.json.new"), withIntermediateDirectories: true)
        #expect(throws: (any Error).self) { try store.change { $0.shown("c-1", news: 8) } }
        #expect(try store.book["c-1"]?.shown == 0)
        #expect(throws: (any Error).self) { try store.disconnect("c-1") }
        #expect(try store.book["c-1"] != nil && store.key("c-1") == .text("key-1"))
    }

    @Test func theTimeAloneIsWrittenNowAndThen() throws {
        let store = try paired()
        try store.change { $0.hears("c-1", self.hello(), now: 699) }
        #expect(try store.book["c-1"]?.contact == 699 && opened().book["c-1"]?.contact == 100)
        try store.change { $0.hears("c-1", self.hello(), now: 700) }
        #expect(try opened().book["c-1"]?.contact == 700)
    }

    @Test func disconnectedOrConnectedAgainLeavesNothingOfItsWorks() throws {
        let store = try paired()
        func card(_ computer: String) throws { try store.keep.change(computer, "w-1", now: 100) { $0.cards = [.init(ok: "o-1", byItself: true)] } }
        try card("c-1"); try card("c-2"); try store.change { $0.shown("c-1", news: 8) }
        try store.meets("c-1", key: "key-2", typed: true); try store.connected("c-1", hello(), now: 200)
        #expect(try opened().keep["c-1", "w-1"] != nil && store.key("c-1") == .text("key-1"))
        try store.theyMatch("c-1", now: 200)
        #expect(try opened().keep["c-1", "w-1"] == nil && opened().keep["c-2", "w-1"] != nil)
        #expect(try opened().key("c-1") == .text("key-2") && opened().book["c-1"]?.shown == 0)
        try card("c-1"); try store.disconnect("c-1")
        #expect(try opened().keep["c-1", "w-1"] == nil && opened().book["c-1"] == nil && opened().key("c-1") == .gone)
        #expect(drawer.keys.withLock { $0.isEmpty })
    }

    @Test func aFileThatCannotBeReadIsNotWrittenOver() throws {
        _ = try paired()
        let file = folder.appending(path: "known.json")
        try FileManager.default.removeItem(at: file)
        try FileManager.default.createDirectory(at: file, withIntermediateDirectories: true)
        #expect(throws: (any Error).self) { try self.opened().book }
        #expect(throws: (any Error).self) { try self.opened().meets("c-2", key: "key-2", typed: false) }
        try FileManager.default.removeItem(at: file)
        try Data("[{".utf8).write(to: file)
        #expect(try opened().book.computers.isEmpty)
    }

    /// The real drawer, with an id that no computer has.
    @Test func theKeyLiesInTheKeychain() throws {
        let keys = ComputerKeys(), id = "test-\(UUID().uuidString.lowercased())"
        defer { keys.remove(id) }
        try keys.save("key-1", id)
        #expect(keys.look(id) == .text("key-1") && Keychain.look(id, in: .server) == .gone)
        keys.remove(id)
        #expect(keys.look(id) == .gone)
    }

    // MARK: The next start

    private nonisolated final class Line: ComputerLine {
        let said: ComputerHello?, works: [ComputerWork], list: ComputerCallResult
        let asked = Mutex<[String]>([])
        init(_ said: ComputerHello?, _ works: [String] = [], list: ComputerCallResult = .fault(.init(why: .notFound, seconds: nil, until: nil))) {
            self.said = said; self.list = list
            self.works = works.map { .init(work: $0, kind: .job, place: "Holiday", started: 90, doing: nil, state: ComputerStoreTests.done, tried: nil) }
        }
        private func add(_ s: String) { asked.withLock { $0.append(s) } }
        var all: [String] { asked.withLock { $0 } }
        func hello() async throws -> ComputerHello? { guard let said else { throw URLError(.timedOut) }; add("hello"); return said }
        func state(_ contract: Int) async throws -> ComputerState? {
            add("state \(contract)")
            let ai = ComputerAi(state: .nobody, room: 0, answers: .nobody, photos: .nobody, voice: .nobody, aloud: .nobody, pictures: .nobody)
            return .init(news: 8, computer: .init(name: "Study", system: .linux, paused: nil), you: .init(name: "Priya", may: .onlyAi, leaves: nil, paused: false), others: [], ai: ai,
                         can: [], services: [], folders: [], ownFolder: nil, works: works, asks: [])
        }
        func call(_ contract: Int, _ call: ComputerCall) async throws -> ComputerCallResult? {
            switch call {
            case .showList(let l): add("list \(l.work)"); return list
            case .seen(let s): add("seen \(s.news)"); return .done
            default: add("?"); return .done
            }
        }
    }
    private nonisolated static let done = ComputerWorkState.ended(.init(files: [], count: 1, parcels: [], bytesBefore: nil, moved: nil, folders: nil, undo: nil, leftBehind: nil))
    private func starts(_ line: (String, String) -> (any ComputerLine)?) async throws { try await ComputerCatchUp.run(opened(), now: { 200 }, line: line) }
    private func nobody() async throws { try await starts { _, _ in Issue.record("asked"); return nil } }
    private func twoEnds() throws {
        try paired().change { _ = $0.hears("c-1", self.ended(5, "w-1"), now: 110); _ = $0.hears("c-1", self.ended(7, "w-2"), now: 110); $0.shown("c-1", news: 8) }
    }

    @Test func aPhoneWithoutAComputerOrWithoutAnOpenEndAsksNobody() async throws {
        try await nobody()
        #expect(!there)
        let store = try paired()
        try await nobody()
        try store.change { _ = $0.hears("c-1", self.ended(5, "w-1"), now: 110); _ = $0.hears("c-1", .standing(.visitOver), now: 110) }
        try await nobody()
    }

    @Test func theNextStartFetchesEveryOpenEndAndSaysSeenOnce() async throws {
        try twoEnds()
        let line = Line(hello(), ["w-1", "w-2"])
        try await starts { id, key in #expect(id == "c-1" && key == "key-1"); return line }
        #expect(line.all == ["hello", "state 3", "state 3", "seen 8"])
        #expect(try opened().keep["c-1", "w-2"]?.end?.state == Self.done && opened().book["c-1"]?.ends.isEmpty == true)
        try await nobody()
    }

    @Test func anEndThatIsNotKnownHoldsBackSeen() async throws {
        try twoEnds()
        let line = Line(hello(), ["w-1"])
        try await starts { _, _ in line }
        #expect(line.all == ["hello", "state 3", "state 3", "list w-2", "seen 6"])
        #expect(try opened().book["c-1"]?.ends == [7: "w-2"])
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
        let store = try paired()
        try store.meets("c-2", key: "key-2", typed: false); try store.connected("c-2", hello(computer: "c-2"), now: 100)
        for c in ["c-1", "c-2"] { try store.change { _ = $0.hears(c, self.ended(5, "w-1"), now: 110); $0.shown(c, news: 5) } }
        let far = Line(nil), near = Line(hello(computer: "c-2"), ["w-1"])
        try await starts { id, _ in id == "c-1" ? far : near }
        #expect(far.all.isEmpty && near.all == ["hello", "state 3", "seen 5"])
    }
}
