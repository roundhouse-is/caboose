import Foundation
import SwiftUI
import Synchronization
import Testing
@testable import Caboose

private final class Here {}

/// The words of the pages, which are the same on both phones, and the way from the scanned code to the folders over the real store, with the
/// pretend computers of a debug build. The Android app has the same tests.
@MainActor final class ComputerPagesTests {
    private let folder = URL.temporaryDirectory.appending(path: "pages-\(UUID().uuidString)/computer")
    deinit { try? FileManager.default.removeItem(at: folder.deletingLastPathComponent()) }
    private nonisolated final class Drawer: Sendable {
        let keys = Mutex<[String: String]>([:])
        var box: ComputerKeys {
            ComputerKeys(save: { key, id in self.keys.withLock { $0[id] = key } }, look: { id in self.keys.withLock { $0[id] }.map { .text($0) } ?? .gone },
                         all: { self.keys.withLock { Array($0.keys) } }, remove: { id in self.keys.withLock { $0[id] = nil } })
        }
    }
    private let drawer = Drawer(), now = 1_798_100_000
    private lazy var store = ComputerStore(folder, keys: drawer.box)
    private var saved: [String] { get throws { try ComputerStore(folder, keys: drawer.box).book.computers.map(\.id) } }

    // MARK: The words

    private func pages() throws -> JSON {
        let at = try #require(Bundle(for: Here.self).url(forResource: "pages", withExtension: "json", subdirectory: "computer"))
        return try #require(JSON.parse(String(contentsOf: at, encoding: .utf8)))
    }
    private func of(_ key: String) throws -> [JSON] { let all = try #require(pages()[key]?.items); #expect(!all.isEmpty); return all }
    private func line(_ j: JSON) -> ComputerPageWords.Line? { j["title"]?.text.map { .init(title: $0, rest: j["rest"]?.text ?? "") } }
    private func standing(_ j: JSON) throws -> Standing {
        let until = j["until"]?.count
        switch j["standing"]?.text {
        case "NoNetwork": return .noNetwork
        case "Away": return .away(since: 0)
        case "Closed": return .off(uninstalled: false)
        case "Uninstalled": return .off(uninstalled: true)
        case "Paused": return .paused(until: until)
        case "Waiting": return .waiting
        case "ConnectAgain": return .connectAgain
        case "KeyShut": return .keyShut
        case "Removed": return .removed(until: until)
        case "VisitOver": return .visitOver
        default: return try #require(j["standing"]?.text == "Ready" ? .ready : nil)
        }
    }

    @Test func aCodeIsThatOfAComputerOrNot() throws {
        for c in try of("codes") { #expect(try ConnectCode.read(#require(c["text"]?.text)).rawValue == c["read"]?.text, "\(c)") }
    }

    @Test func everyReasonHasItsWords() throws {
        let cases = try of("not")
        #expect(Set(cases.compactMap { $0["why"]?.text }) == Set(NotConnected.allCases.map(\.rawValue)))
        for c in cases { #expect(try ComputerPageWords.not(#require(c["why"]?.text.flatMap(NotConnected.init))) == line(c)) }
    }

    @Test func noTwoComputersLookTheSame() throws {
        for c in try of("names") {
            let given = (c["computers"]?.items ?? []).map { (name: $0["name"]?.text, system: $0["system"]?.text.flatMap(ComputerSystem.init)) }
            #expect(ComputerPageWords.names(given) == c["shown"]?.items?.compactMap(\.text))
        }
    }

    @Test func howItStandsIsSaidAboveThePage() throws {
        let all = try pages(), now = try #require(all["now"]?.count), last = try #require(all["last"]?.count)
        for c in try of("top") { #expect(try ComputerPageWords.top(standing(c), "Studio", last: last, now: now, zone: .gmt) == line(c), "\(c)") }
        for c in try of("gone") { #expect(try ComputerPageWords.gone(standing(c), "Studio", zone: .gmt) == line(c), "\(c)") }
        // Its AI is not spoken of on these pages.
        for s in [Standing.noAi, .noRoom, .switchedOff, .gettingReady(seconds: 4), .busy(before: 1, seconds: 2)] { #expect(s.worker == .ready) }
    }

    @Test func foldersAndFilesHaveTheirWords() throws {
        let now = try #require(pages()["now"]?.count)
        for c in try of("folders") {
            let f = SharedFolder(id: "f-1", name: "Photos", files: c["files"]?.count ?? 0, away: c["away"] == nil ? nil : .init(since: c["since"]?.count))
            #expect(ComputerPageWords.detail(f, now: now, zone: .gmt) == c["shown"]?.text)
        }
        for c in try of("sizes") { #expect(ComputerPageWords.size(Int64(c["bytes"]?.count ?? -1)) == c["shown"]?.text) }
        for c in try of("own") { #expect(ComputerPageWords.own(c["things"]?.count ?? -1) == c["shown"]?.text) }
        for c in try of("row") { #expect(ComputerPageWords.foldersRow(own: c["own"]?.flag == true, folders: c["folders"]?.count ?? -1) == c["shown"]?.text) }
        for c in try of("also") { #expect(ComputerPageWords.also(c["names"]?.items?.compactMap(\.text) ?? []) == c["shown"]?.text) }
    }

    @Test func aRefusalSaysWhatItMeansForAFolder() throws {
        let now = try #require(pages()["now"]?.count)
        for c in try of("said") {
            let fault = ComputerFault(why: try #require(c["why"]?.text.flatMap(ComputerWhy.init)), seconds: c["seconds"]?.count, until: c["until"]?.count.map { Int64($0) })
            let said = ComputerDesk.said(.fault(fault), inside: c["inside"] != nil, away: c["away"] == nil ? nil : .init(since: c["since"]?.count))
            #expect(ComputerPageWords.said(said, "Studio", now: now, zone: .gmt) == line(c), "\(c)")
        }
    }

    // MARK: Connecting

    private func pairing(_ pretend: PretendComputers) -> ComputerPairing { ComputerPairing(store, pretend, line: { id, _ in pretend.line(id) }, now: { 1_798_100_000 }) }
    private func desk(_ pretend: PretendComputers, _ id: ComputerId = PretendComputers.first) -> ComputerDesk { ComputerDesk(store, id, line: { id, _ in pretend.line(id) }, now: { 1_798_100_000 }) }

    /// Ends when `step` is one that `fits`. The time limit of the test bounds it.
    private func until(_ p: ComputerPairing, _ fits: @escaping (ComputerPairing.Step) -> Bool) async {
        while !fits(p.step) {
            await withCheckedContinuation { (go: CheckedContinuation<Void, Never>) in withObservationTracking { _ = p.step } onChange: { go.resume() } }
            await Task.yield()
        }
    }
    private func settledDown(_ s: ComputerPairing.Step) -> Bool { switch s { case .hold, .asking: false; default: true } }

    /// Scans, waits for the words, and lets somebody at the computer say yes.
    @discardableResult private func scan(_ pretend: PretendComputers, _ given: ComputerPairing? = nil) async -> (words: ComputerPairing.Step, end: ComputerPairing.Step) {
        let p = given ?? pairing(pretend), run = Task { await p.run(pretend.code) }
        await until(p, settledDown)
        let words = p.step
        if case .words = words { pretend.yes() }
        await run.value
        return (words, p.step)
    }

    @Test(.timeLimit(.minutes(1))) func aScannedCodeConnectsOnlyAfterTheYesThere() async throws {
        let pretend = PretendComputers(""), p = pairing(pretend), run = Task { await p.run(pretend.code) }
        await until(p, settledDown)
        #expect(p.step == .words(name: nil, ["maple", "river", "lantern"], replaces: nil))
        #expect(try store.book.computers.isEmpty, "connected before the yes")
        pretend.yes(); await run.value
        #expect(p.step == .connected(PretendComputers.first, name: nil))
        #expect(try saved == [PretendComputers.first])
    }

    @Test(.timeLimit(.minutes(1))) func eachReasonIsSaidAndNothingIsKept() async throws {
        for (word, why) in [("used", NotConnected.usedByAnother), ("over", .codeOver), ("nobody", .noSuchComputer), ("clock", .notChecked), ("tries", .tooManyTries), ("failed", .other), ("no", .saidNo),
                            ("notin", .notLetIn), ("stranger", .other), ("lost", .brokeOff), ("early", .lost), ("old", .updateComputer), ("new", .updatePhone)] {
            let pretend = PretendComputers(word), p = pairing(pretend)
            #expect(await scan(pretend, p).end == .not(why), "\(word)")
            #expect(try store.book.computers.isEmpty && store.book.met.isEmpty, "\(word)")
            p.again(); #expect(p.step == .hold(other: false))
        }
    }

    /// Somebody else may have been faster, so whatever is no clear answer after the words sends the person to the computer.
    @Test(.timeLimit(.minutes(1)), arguments: ["unread", "cut", "much", "stranger"]) func whatBreaksOffAfterTheWordsSendsThePersonToTheComputer(_ how: String) async throws {
        struct Odd: ComputerMeeting {
            let real: PretendComputers, how: String
            func meet(_ code: String) async throws -> ComputerMet {
                guard case .met(let m) = try await real.meet(code) else { return .not(.other) }
                return .met(.init(id: m.id, key: m.key, name: m.name, words: m.words) { [how] in
                    _ = try await m.said()
                    switch how { case "cut": throw URLError(.networkConnectionLost); case "much": throw ComputerTooMuch(); case "stranger": throw ComputerNotVerified(); default: return nil }
                })
            }
        }
        let real = PretendComputers(""), p = ComputerPairing(store, Odd(real: real, how: how), line: { id, _ in real.line(id) }, now: { 1 })
        #expect(await scan(real, p).end == .not(.brokeOff))
        #expect(try store.book.met.isEmpty && store.book.computers.isEmpty)
    }

    @Test func anotherCodeKeepsTheCameraOpen() async {
        let p = pairing(PretendComputers(""))
        await p.run("https://example.org/menu"); #expect(p.step == .hold(other: true))
        await p.run("https://caboose.example/connect#v=2"); #expect(p.step == .not(.updatePhone))
    }

    @Test(.timeLimit(.minutes(1))) func leavingThePageEndsItHereAndThere() async throws {
        let pretend = PretendComputers(""), (heard, tell) = AsyncStream.makeStream(of: ComputerCall.self)
        let p = ComputerPairing(store, pretend, line: { _, _ in Ear(tell: tell) }, now: { 1 }), run = Task { await p.run(pretend.code) }
        await until(p, settledDown)
        run.cancel(); await run.value
        #expect(try store.book.met.isEmpty && store.book.computers.isEmpty)
        for await call in heard { #expect(call == .disconnect); break }
    }
    private nonisolated struct Ear: ComputerLine {
        let tell: AsyncStream<ComputerCall>.Continuation
        func hello() async throws -> ComputerHello? { nil }
        func state(_ contract: Int) async throws -> ComputerState? { nil }
        func call(_ contract: Int, _ call: ComputerCall, id: String) async throws -> ComputerCallResult? { tell.yield(call); return .done }
    }

    @Test(.timeLimit(.minutes(1))) func wordsAreAStrangersText() async throws {
        struct Odd: ComputerMeeting {
            func meet(_ code: String) async throws -> ComputerMet {
                .met(.init(id: "pretend-1", key: "key", name: "Stu\u{202E}dio\n" + String(repeating: "x", count: 200), words: ["ma\u{0}ple", "river\nriver", String(repeating: "l", count: 90)]) { try await Task.sleep(for: .seconds(3600)); return nil })
            }
        }
        let p = ComputerPairing(store, Odd(), line: { _, _ in nil }, now: { 1 }), run = Task { await p.run(PretendComputers("").code) }
        await until(p, settledDown)
        guard case .words(let name, let words, _) = p.step else { Issue.record("no words"); return }
        run.cancel(); await run.value
        #expect(words[0] == "maple" && words[1] == "river river" && words[2].count == 24)
        #expect(name?.hasPrefix("Studio x") == true && name?.count == 80)
    }

    @Test(.timeLimit(.minutes(1))) func theSameComputerAgainIsReplacedAndAnotherIsAdded() async throws {
        let pretend = PretendComputers("")
        await scan(pretend)
        #expect(await scan(pretend).words == .words(name: nil, ["maple", "river", "lantern"], replaces: "Home computer"))
        #expect(try store.book.computers.count == 1)
        #expect(await scan(PretendComputers("second+named")).words == .words(name: "Studio", ["maple", "river", "lantern"], replaces: nil))
        #expect(try ComputerPageWords.names(store.book.computers) == ["Home computer", "Studio"])
    }

    // MARK: The folders

    @Test(.timeLimit(.minutes(1))) func itsFoldersAreSeenAndOneThatIsAwayKeepsItsPlace() async throws {
        let pretend = PretendComputers("folderaway"); await scan(pretend)
        let desk = desk(pretend); #expect(desk.view.folders == nil, "not asked is not empty")
        await desk.refresh()
        let folders = try #require(desk.view.folders)
        #expect(folders.map(\.name) == ["Photos 2026", "Holiday slides", "Tax and insurance papers of the whole family"])
        #expect(folders.map { $0.away != nil } == [false, true, false])
        guard case .folderAway = await desk.list("f-2", "") else { Issue.record("it is not away"); return }
        #expect(await desk.remove("f-2") == .done)
        #expect(desk.view.folders?.map(\.id) == ["f-1", "f-3"])
    }

    @Test(.timeLimit(.minutes(1))) func whatWasSaidLastStaysWhenTheComputerIsAway() async throws {
        let pretend = PretendComputers(""); await scan(pretend)
        let desk = desk(pretend); await desk.refresh()
        pretend.set("off"); await desk.refresh()
        #expect(desk.view.folders?.count == 3 && desk.view.standing(network: true, now: now) == .away(since: now))
        #expect(await desk.remove("f-1") == .notReached); #expect(desk.view.folders?.count == 3)
        #expect(await desk.list("f-1", "") == .notReached)
        pretend.set("later"); #expect(await desk.list("f-1", "") == .later(seconds: 240)); #expect(await desk.remove("f-1") == .later(seconds: 240))
        #expect(desk.view.folders?.count == 3)
        pretend.set("removed"); await desk.refresh()
        #expect(ComputerPageWords.gone(try #require(desk.view.standing(network: true, now: now)), "Studio") != nil)
    }

    /// A stranger or a wrong clock is never taken for a removal, and it is well again without a new pairing.
    @Test(.timeLimit(.minutes(1))) func oneThatIsNotCheckedIsNotRemoved() async throws {
        let pretend = PretendComputers(""); await scan(pretend)
        let desk = desk(pretend); await desk.refresh()
        pretend.set("clock"); await desk.refresh()
        #expect(desk.view.reach == .notChecked && desk.view.folders?.count == 3)
        #expect(ComputerPageWords.gone(try #require(desk.view.standing(network: true, now: now)), "Studio") == nil)
        let line = ComputerPageWords.said(await desk.list("f-1", ""), "Studio", now: now)
        #expect(line == .init(title: "Studio could not be checked.", rest: "A clock may be wrong, or another computer answered. Check that the time is right on both. This phone keeps trying."))
        pretend.set(""); await desk.refresh(); #expect(desk.view.standing(network: true, now: now)?.worker == .ready)
    }

    /// It may have a new key. Then only a new code helps, and that is offered when trying does not.
    @Test(.timeLimit(.minutes(1))) func aNewCodeIsOfferedAfterTheThirdTryByHand() async throws {
        let pretend = PretendComputers(""); await scan(pretend)
        let desk = desk(pretend); await desk.refresh()
        pretend.set("clock")
        for _ in 0..<5 { await desk.refresh() }
        for _ in 0..<2 { await desk.refresh(byHand: true) }
        #expect(!desk.view.anew, "before the third try")
        await desk.refresh(byHand: true); #expect(desk.view.anew)
        pretend.set("off"); await desk.refresh(); #expect(!desk.view.anew)
        pretend.set(""); await desk.refresh(); pretend.set("clock"); await desk.refresh(byHand: true); #expect(!desk.view.anew, "it was well in between")
    }

    @Test(.timeLimit(.minutes(1))) func aNewCodeIsOfferedWhenItGoesOnForMoreThanADay() async throws {
        let pretend = PretendComputers(""); await scan(pretend); pretend.set("clock")
        // Each look is after another start of the app.
        func looks(_ at: Int) async -> Bool {
            let desk = ComputerDesk(ComputerStore(folder, keys: drawer.box), PretendComputers.first, line: { id, _ in pretend.line(id) }, now: { at })
            await desk.refresh()
            return desk.view.anew
        }
        #expect(await !looks(now)); #expect(await !looks(now + Since.day)); #expect(await looks(now + Since.day + 1))
        pretend.set(""); #expect(await !looks(now + Since.day + 1))
        pretend.set("clock"); #expect(await !looks(now + Since.day + 1), "it counts anew")
    }

    @Test(.timeLimit(.minutes(1))) func theOldKeyGoesOnlyWhenTheNewConnectionStands() async throws {
        let pretend = PretendComputers(""); await scan(pretend)
        let old = try store.key(PretendComputers.first), desk = desk(pretend)
        pretend.set("clock"); for _ in 0..<3 { await desk.refresh(byHand: true) }
        #expect(try store.key(PretendComputers.first) == old)
        for word in ["no", "lost", "notin"] { pretend.set(word); await scan(pretend); #expect(try store.key(PretendComputers.first) == old && saved.count == 1, "\(word)") }
        pretend.set(""); await scan(pretend)
        #expect(try store.key(PretendComputers.first) != old && store.keyIs(PretendComputers.first) == .there && saved.count == 1)
        await desk.refresh(); #expect(!desk.view.anew && desk.view.standing(network: true, now: now)?.worker == .ready)
    }

    /// The line opens again after a removal, and the greeting is looked at each time.
    @Test(.timeLimit(.minutes(1))) func aRemovalIsSaidAndEndsWhenSomebodyThereTakesItBack() async throws {
        let pretend = PretendComputers(""); await scan(pretend)
        let desk = desk(pretend)
        for _ in 0..<2 {
            pretend.set("removed"); await desk.refresh()
            #expect(ComputerPageWords.gone(try #require(desk.view.standing(network: true, now: now)), "Studio")?.title.hasPrefix("This phone was removed at Studio.") == true)
            pretend.set(""); await desk.refresh(); #expect(desk.view.standing(network: true, now: now)?.worker == .ready)
        }
    }

    /// An AI that is on again is no news. A state from before the news cannot say that.
    @Test(.timeLimit(.minutes(1))) func whatIsOverIsNoNews() async throws {
        let pretend = PretendComputers(""); await scan(pretend); await desk(pretend).refresh()
        var book = try store.book
        func heard(_ n: Int64) -> Int64? { book.hears(PretendComputers.first, .news(.init(n: n, at: 1, news: .switchedOff(.init(service: nil, name: nil)))), now: now)?.n }
        #expect(heard(1) == nil); #expect(heard(2) == 2)
    }

    /// The computer cannot call a phone, so the phone looks when it comes to the front: put back there, it is connected without a code.
    @Test(.timeLimit(.minutes(1))) func aPhoneThatWasPutBackIsConnectedWhenTheAppComesToTheFront() async throws {
        let pretend = PretendComputers(""); await scan(pretend); pretend.set("second"); await scan(pretend)
        let shelf = ComputerShelf(store, line: { id, _ in pretend.line(id) }), ids = try store.book.computers.map(\.id), key = try store.key(PretendComputers.first)
        #expect(ids.count == 2)
        pretend.set("removed"); await shelf.wake()
        for id in ids { guard case .removed = shelf.desk(id).view.standing(network: true, now: now) else { Issue.record("\(id) is not removed"); continue } }
        pretend.set(""); await shelf.wake()
        for id in ids { #expect(shelf.desk(id).view.standing(network: true, now: now)?.worker == .ready) }
        #expect(try store.key(PretendComputers.first) == key && store.book.met.isEmpty)
    }

    /// One occasion asks once: not while an answer is awaited, also not from a page that opens meanwhile, and not when it is connected.
    @Test(.timeLimit(.minutes(1))) func comingToTheFrontAsksOnce() async throws {
        struct Slow: ComputerLine {
            let real: any ComputerLine, asked: Count, began: AsyncStream<Void>.Continuation, go: AsyncStream<Void>
            func hello() async throws -> ComputerHello? { asked.add(); began.yield(); for await _ in go { break }; return try await real.hello() }
            func state(_ contract: Int) async throws -> ComputerState? { try await real.state(contract) }
            func call(_ contract: Int, _ call: ComputerCall, id: String) async throws -> ComputerCallResult? { try await real.call(contract, call, id: id) }
        }
        let pretend = PretendComputers(""); await scan(pretend)
        let asked = Count(), (begun, began) = AsyncStream.makeStream(of: Void.self), (gate, go) = AsyncStream.makeStream(of: Void.self)
        let slow = Slow(real: pretend.line(PretendComputers.first), asked: asked, began: began, go: gate)
        let desk = ComputerDesk(store, PretendComputers.first, line: { _, _ in slow }, now: { 1_798_100_000 })
        let first = Task { await desk.wake() }
        for await _ in begun { break }
        await desk.wake()
        let page = Task { await desk.watch() }
        await Task.yield()
        go.finish(); await first.value; await page.value
        #expect(asked.n == 1 && desk.view.standing(network: true, now: now)?.worker == .ready)
        await desk.wake(); #expect(asked.n == 1)
    }

    /// The clock of this phone can be wrong, so neither a date that is over nor an `unknown` takes the key.
    @Test(.timeLimit(.minutes(1))) func aRemovalNeverTakesTheKey() async throws {
        let pretend = PretendComputers(""); await scan(pretend); pretend.set("removed"); await desk(pretend).refresh()
        let after = Int(Date().timeIntervalSince1970) + 7 * 24 * 3600
        let later = ComputerDesk(store, PretendComputers.first, line: { id, _ in pretend.line(id) }, now: { after })
        for word in ["off", "unknown"] {
            pretend.set(word); await later.refresh(); try ComputerStore(folder, keys: drawer.box).tidy(now: after)
            #expect(try ComputerStore(folder, keys: drawer.box).keyIs(PretendComputers.first) == .there)
            #expect(later.view.standing(network: true, now: after) == .removed(until: nil))
        }
        pretend.set(""); await later.refresh()
        #expect(later.view.standing(network: true, now: after)?.worker == .ready)
    }

    /// One that answers under another name is not the computer, and the page says that it could not be checked.
    @Test(.timeLimit(.minutes(1))) func anAnswerUnderAnotherNameIsSaid() async throws {
        let pretend = PretendComputers(""); await scan(pretend); pretend.set("stranger")
        let desk = desk(pretend); await desk.refresh()
        #expect(desk.view.reach == .notChecked && desk.view.key == .there)
    }

    @Test(.timeLimit(.minutes(1))) func aRevokedKeyIsForgottenAndTooMuchIsNoRemoval() async throws {
        let pretend = PretendComputers(""); await scan(pretend)
        let desk = desk(pretend); await desk.refresh()
        pretend.set("full"); await desk.refresh()
        #expect(desk.view.reach == .later && desk.view.key == .there)
        #expect(await desk.list("f-1", "") == .later(seconds: nil))
        #expect(ComputerPageWords.gone(try #require(desk.view.standing(network: true, now: now)), "Studio") == nil)
        pretend.set("revoked"); await desk.refresh()
        #expect(desk.view.standing(network: true, now: now) == .removed(until: nil))
        #expect(try store.keyIs(PretendComputers.first) == .gone)
    }

    /// Only the computer can say no. When this phone does not take its answer, that is a fault of its own.
    @Test(.timeLimit(.minutes(1)), arguments: ["somebody-else", "waiting"]) func whatThisPhoneRefusesIsNobodysNo(_ how: String) async throws {
        struct Odd: ComputerMeeting {
            let real: PretendComputers, how: String
            func meet(_ code: String) async throws -> ComputerMet {
                guard case .met(let m) = try await real.meet(code) else { return .not(.lost) }
                return .met(.init(id: m.id, key: m.key, name: m.name, words: m.words) { [how] in
                    try await m.said().map { h in ComputerHello(contract: h.contract, app: h.app, computer: how == "waiting" ? h.computer : how, name: h.name, language: h.language, standing: how == "waiting" ? .waiting : h.standing, can: h.can) }
                })
            }
        }
        let real = PretendComputers(""), p = ComputerPairing(store, Odd(real: real, how: how), line: { id, _ in real.line(id) }, now: { 1 })
        #expect(await scan(real, p).end == .not(.other))
        #expect(try store.book.met.isEmpty && store.book.computers.isEmpty)
    }

    /// Whoever connects a computer before anything else has no settings yet. A new install after the app was deleted has no file of computers.
    @Test(.timeLimit(.minutes(1))) func theKeyOfAComputerOutlivesAStartWithoutSettings() async throws {
        let name = "pages-\(UUID().uuidString)", defaults = try #require(UserDefaults(suiteName: name))
        defer { defaults.removePersistentDomain(forName: name) }
        func start() { CabooseApp.clearOldKeys(defaults, ComputerStore(folder, keys: drawer.box)) { self.drawer.keys.withLock { $0.removeAll() } } }
        drawer.keys.withLock { $0["left"] = "of an app that was deleted" }
        start(); #expect(drawer.keys.withLock { $0.isEmpty })
        await scan(PretendComputers(""))
        start()
        #expect(try ComputerStore(folder, keys: drawer.box).keyIs(PretendComputers.first) == .there)
    }

    @Test(.timeLimit(.minutes(1))) func aLookIntoAFolderGoesOnPageByPage() async throws {
        let pretend = PretendComputers(""); await scan(pretend)
        let desk = desk(pretend)
        guard case .page(let top, _) = await desk.list("f-1", ""), let into = top.first(where: { $0.files != nil }) else { Issue.record("no list"); return }
        guard case .page(let one, let next?) = await desk.list("f-1", into.path) else { Issue.record("no first page"); return }
        #expect(one.count == 50)
        guard case .page(let two, let end) = await desk.list("f-1", into.path, after: next) else { Issue.record("no second page"); return }
        #expect(two.count == 10 && end == nil)
        guard case .page(let found, _) = await desk.list("f-1", into.path, find: "Picture 42") else { Issue.record("nothing found"); return }
        #expect(found.count == 1)
        pretend.set("notallowed"); #expect(await desk.list("f-1", "") == .notAllowed); #expect(await desk.list("f-1", into.path) == .notThere)
    }

    @Test(.timeLimit(.minutes(1))) func disconnectTakesAllAwayAndSaysWhetherTheComputerKnows() async throws {
        let pretend = PretendComputers(""); await scan(pretend)
        #expect(try await desk(pretend).disconnect()); #expect(try saved.isEmpty && drawer.keys.withLock { $0.isEmpty })
        await scan(pretend); pretend.set("off")
        let desk = desk(pretend)
        #expect(try await !desk.disconnect()); #expect(desk.view.computer == nil); #expect(try saved.isEmpty)
    }

    // MARK: Hidden

    @Test func theRowInSettingsIsOnlyThereForAnAppThatHasIt() throws {
        func rows(_ computer: String?) -> [SettingsEntry] {
            SettingsRows.result(.init(platform: "iphone", hasServer: true, server: "", connectionsNeed: 0, tools: true, autoMode: false, instructionsSet: false, voice: false, voiceLine: "", look: "", backup: "", healthFolder: false,
                                      lockState: "", skills: true, suggestions: true, browser: true, bank: false, replyHelp: false, calls: false, callsNeed: false, screenControl: false, python: false, about: true, computer: computer, computerAmber: true)).top
        }
        #expect(!rows(nil).contains { $0.id == "computer" })
        #expect(rows("Connect again").prefix(3).map(\.id) == ["server", "computer", "connections"])
        #expect(rows("Connect again")[1] == SettingsEntry("computer", "Your computer", "Connect again", amber: true))
    }

    private func sources() throws -> [(name: String, text: String)] {
        let app = URL(filePath: #filePath).deletingLastPathComponent().appending(path: "../Caboose").standardizedFileURL
        let files = try #require(FileManager.default.enumerator(at: app, includingPropertiesForKeys: nil)).compactMap { $0 as? URL }.filter { $0.pathExtension == "swift" }
        #expect(files.count > 100)
        return try files.map { ($0.lastPathComponent, try String(contentsOf: $0, encoding: .utf8)) }
    }

    /// These tests run on a debug build without an address, which is what a release always is. What it compiles is checked in its sources.
    @Test func aReleaseHasNoWayToThePages() throws {
        #expect(!ComputerSwitch.on && ComputerBuild.meeting == nil && ComputerBuild.standIn == nil)
        #expect(!SettingsView.result(AppModel(store: try Store.temporary(), defaults: UserDefaults(suiteName: "pages-\(UUID().uuidString)")!)).top.contains { $0.id == "computer" })
        let drawn = ImageRenderer(content: ComputerPages(place: .home, path: .constant([]))).uiImage
        #expect(drawn == nil || drawn?.size == .zero, "the page shows something")
        let all = try sources(), build = try #require(all.first { $0.name == "ComputerSwitch.swift" }).text
        let release = try #require(build.components(separatedBy: "#else").last)
        for line in ["static let door: String? = nil", "static let typedCodes = false", "static var meeting: (any ComputerMeeting)? { nil }", "static var standIn: (any ComputerStandIn)? { nil }"] { #expect(release.contains(line)) }
        let pretend = try #require(all.first { $0.name == "PretendComputers.swift" }).text
        #expect(pretend.hasPrefix("#if DEBUG\n") && pretend.hasSuffix("#endif\n"))
        // One way in, and the page itself asks the switch too.
        #expect(all.filter { $0.text.contains("ComputerPages(") }.map(\.name) == ["SettingsView.swift"])
        #expect(try #require(all.first { $0.name == "ComputerPages.swift" }).text.contains("if ComputerSwitch.on {"))
    }

    /// Codes are only scanned. The rules for typed ones are there for the talks with the pretend program, and no page asks for them.
    @Test func noPageTakesATypedCode() throws {
        let own: Set = ["ContractRules.swift", "ComputerStore.swift", "ComputerBook.swift", "PlainLine.swift"]
        for word in ["typedCode(", "theyMatch(", "typed: true"] { #expect(try sources().filter { $0.text.contains(word) && !own.contains($0.name) }.isEmpty, "\(word)") }
    }
}
