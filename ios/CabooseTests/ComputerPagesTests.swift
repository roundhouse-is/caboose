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

    @Test func anotherCodeIsOfferedOnlyWhereItHelps() throws {
        #expect(try of("newCodeDoesNotHelp").compactMap(\.text) == NotConnected.allCases.filter { !$0.newCodeHelps }.map(\.rawValue))
    }

    @Test func bothPhonesSayTheSameAroundConnecting() throws {
        let all = try #require(pages()["words"]), old = ComputerPageWords.old("Studio")
        for (key, words) in ["compareHow": ComputerPageWords.compareHow, "needs": ComputerPageWords.needs, "needsHow": ComputerPageWords.needsHow, "replaces": ComputerPageWords.replaces("Studio"), "old": old.title, "oldHow": old.rest,
                             "noFolders": ComputerPageWords.noFoldersHow, "addThere": ComputerPageWords.addThere, "addThereHow": ComputerPageWords.addThereHow, "allFiles": ComputerPageWords.allFiles, "allFilesThere": ComputerPageWords.allFilesThere] {
            #expect(all[key]?.text == words)
        }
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

    @Test func whatIsFoundAnywhereHasItsWords() throws {
        let now = try #require(pages()["now"]?.count)
        for c in try of("anyFile") {
            let said = ComputerDesk.anyFile(.fault(.init(why: try #require(c["why"]?.text.flatMap(ComputerWhy.init)), seconds: nil, until: nil)))
            #expect(ComputerPageWords.said(said, "Studio", now: now, zone: .gmt) == line(c), "\(c)")
        }
        let all = try of("notAll")
        #expect(all.count == 3)
        for c in all { #expect(try ComputerPageWords.notAll(#require(c["why"]?.text.flatMap(ComputerNotAll.init))) == c["shown"]?.text) }
        for c in try of("confirm") {
            let file = ComputerFoundFile(file: "l-1-0", name: c["name"]?.text ?? "", place: c["place"]?.items?.compactMap(\.text) ?? [], bytes: 6, changed: Int64(now)), says = ComputerPageWords.confirm(file, "Studio")
            #expect([says.title, says.rest] == c["shown"]?.items?.compactMap(\.text))
        }
        for c in try of("found") {
            let file = ComputerFoundFile(file: "l-1-0", name: "Plan.txt", place: c["place"]?.items?.compactMap(\.text) ?? [], bytes: Int64(c["bytes"]?.count ?? 0), changed: Int64(now))
            #expect(ComputerPageWords.detail(file) == c["shown"]?.text)
        }
    }

    /// A question is read as it comes, so one of a kind that is not known is among them.
    @Test func aQuestionThatWaitsIsNeverSilent() throws {
        let now = try #require(pages()["now"]?.count)
        for c in try of("asks") {
            let about = try #require(c["about"]?.encoded), until = try #require(c["until"]?.count)
            let text = #"{"news":1,"computer":{"system":"linux"},"you":{"may":{"type":"onlyAi"},"paused":false},"others":[],"ai":{"state":{"type":"nobody"},"room":0,"answers":{"type":"nobody"},"photos":{"type":"nobody"},"voice":{"type":"nobody"},"aloud":{"type":"nobody"},"pictures":{"type":"nobody"}},"can":[],"services":[],"folders":[],"works":[],"asks":[{"ask":"a-1","about":\#(about),"until":\#(until)}]}"#
            var known = KnownComputer(id: "c-1", pairing: "p-1", name: "Studio"); known.state = try #require(ContractReading.read(ComputerState.self, text))
            var view = ComputerDesk.View(computer: known, key: .there, reach: .here)
            #expect(view.question(now).map { ComputerPageWords.question($0, "Studio") } == line(c), "\(c)")
            view.reach = .notHere; #expect(view.question(now) == nil, "it is not reached, and may have its answer by now")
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

    /// The square of before may still be in view of the camera, such as after Disconnect. Asking with it again tells the computer that somebody
    /// else has it.
    @Test(.timeLimit(.minutes(1))) func aSquareThatLedToAComputerIsNotReadTwice() async throws {
        final class Counted: ComputerMeeting {
            let real: PretendComputers, asked = Watched(0)
            init(_ real: PretendComputers) { self.real = real }
            func meet(_ code: String) async throws -> ComputerMet { asked.change { $0 += 1 }; return try await real.meet(code) }
        }
        for c in try of("sameSquare") {
            let real = PretendComputers(try #require(c["computer"]?.text)), square = real.code, counted = Counted(real), most = try #require(c["asked"]?.count)
            func page() -> ComputerPairing { ComputerPairing(store, counted, line: { id, _ in real.line(id) }, now: { 1_798_100_000 }) }
            let first = page(); await scan(real, first); first.again()
            for p in [first, page()] where p.step == .hold(other: false) && counted.asked.value < 2 {
                await p.run(square)
                #expect(counted.asked.value == most, "\(c)"); #expect((p.step == .hold(other: false)) == (most == 1), "\(c)")
            }
            if most == 1 { #expect(real.code != square); await scan(real, page()); #expect(counted.asked.value == 2, "a new square") }
        }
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

    /// The answer to the code comes at the very moment in which the page is left. The computer would go on asking whether the words fit.
    @Test(.timeLimit(.minutes(1))) func leavingJustAsTheComputerAnswersEndsItThereToo() async throws {
        struct Odd: ComputerMeeting {
            let real: PretendComputers, asked: Gate, go: Gate
            func meet(_ code: String) async throws -> ComputerMet { let met = try await real.meet(code); asked.open(); await go.wait(); return met }
        }
        let pretend = PretendComputers(""), (heard, tell) = AsyncStream.makeStream(of: ComputerCall.self), asked = Gate()
        let p = ComputerPairing(store, Odd(real: pretend, asked: asked, go: Gate()), line: { _, _ in Ear(tell: tell) }, now: { 1 }), run = Task { await p.run(pretend.code) }
        await asked.wait(); run.cancel(); await run.value
        #expect(try store.book.met.isEmpty && store.book.computers.isEmpty)
        for await call in heard { #expect(call == .disconnect); break }
    }

    /// A computer that takes the code and then says nothing, and one that does not hear the goodbye.
    @Test(.timeLimit(.minutes(1))) func aPairingWaitsForNobodyForever() async throws {
        struct Silent: ComputerMeeting { func meet(_ code: String) async throws -> ComputerMet { try await Task.sleep(for: .seconds(3600)); return .not(.other) } }
        struct Deaf: ComputerLine {
            let gaveUp: Gate
            func hello() async throws -> ComputerHello? { nil }
            func state(_ contract: Int) async throws -> ComputerState? { nil }
            func call(_ contract: Int, _ call: ComputerCall, id: String) async throws -> ComputerCallResult? { do { try await Task.sleep(for: .seconds(3600)) } catch { gaveUp.open(); throw error }; return .done }
        }
        let one = ComputerPairing(store, Silent(), line: { _, _ in nil }, now: { 1 }, bound: .milliseconds(50))
        await one.run(PretendComputers("").code); #expect(one.step == .not(.lost))
        let pretend = PretendComputers("lost"), gaveUp = Gate(), two = ComputerPairing(store, pretend, line: { _, _ in Deaf(gaveUp: gaveUp) }, now: { 1 }, bound: .milliseconds(50))
        #expect(await scan(pretend, two).end == .not(.brokeOff)); await gaveUp.wait()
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

    @Test(.timeLimit(.minutes(1))) func aServiceThatThisPhoneRefusedCanBeTakenBack() async throws {
        let pretend = PretendComputers("refused"); await scan(pretend)
        let desk = desk(pretend); await desk.refresh()
        #expect(desk.view.refused.map(ComputerWords.refused) == ["This phone does not use Fernwood AI."])
        #expect(await desk.use("4", yes: true) == .done); #expect(desk.view.refused.isEmpty)
    }

    /// It says one thing to every call.
    private struct Refusing: ComputerLine {
        let real: any ComputerLine, why: ComputerWhy
        func hello() async throws -> ComputerHello? { try await real.hello() }
        func state(_ contract: Int) async throws -> ComputerState? { try await real.state(contract) }
        func call(_ contract: Int, _ call: ComputerCall, id: String) async throws -> ComputerCallResult? { .fault(.init(why: why, seconds: nil, until: nil)) }
    }

    /// Pulled out since the last look: the computer says it to the call, and nothing else that fails is taken for it.
    @Test(.timeLimit(.minutes(1))) func aFolderThatWentAwayIsSaidByTheCall() async throws {
        let pretend = PretendComputers(""), at = now; await scan(pretend); var why = ComputerWhy.folderAway
        let desk = ComputerDesk(store, PretendComputers.first, line: { id, _ in Refusing(real: pretend.line(id), why: why) }, now: { at })
        await desk.refresh(); #expect(desk.view.folders?.map(\.away) == [nil, nil, nil])
        #expect(await desk.list("f-2", "") == .folderAway(since: nil))
        pretend.set("folderaway"); await desk.refresh()
        let since = try #require(desk.view.folders?[1].away?.since)
        #expect(await desk.list("f-2", "") == .folderAway(since: since))
        why = .failed; #expect(await desk.list("f-2", "") == .failed)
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

    // MARK: What goes wrong

    /// The line of `real`, but for what a test wants otherwise.
    private struct Odd: ComputerLine, ComputerChanges {
        let real: any ComputerLine & ComputerChanges
        var greets: (@Sendable () async throws -> ComputerHello?)?, stands: (@Sendable () async throws -> ComputerState?)?, answers: (@Sendable (ComputerCall) async throws -> ComputerCallResult?)?
        func hello() async throws -> ComputerHello? { if let greets { try await greets() } else { try await real.hello() } }
        func state(_ contract: Int) async throws -> ComputerState? { if let stands { try await stands() } else { try await real.state(contract) } }
        func call(_ contract: Int, _ call: ComputerCall, id: String) async throws -> ComputerCallResult? { if let answers { try await answers(call) } else { try await real.call(contract, call, id: id) } }
        func live(_ contract: Int, after: Int, heard: @escaping @MainActor (ComputerLive) async throws -> Void) async throws { try await real.live(contract, after: after, heard: heard) }
        func changed() async throws { try await real.changed() }
    }
    private func odd(_ pretend: PretendComputers, bound: Duration = .seconds(30), _ change: @escaping (inout Odd) -> Void = { _ in }, now: @escaping () -> Int = { 1_798_100_000 }) throws -> ComputerDesk {
        let real = try #require(pretend.line(PretendComputers.first) as? any ComputerLine & ComputerChanges)
        return ComputerDesk(store, PretendComputers.first, line: { _, _ in var line = Odd(real: real); change(&line); return line }, bound: bound, now: now)
    }
    private nonisolated final class Gate: Sendable {
        private let ends: (AsyncStream<Void>, AsyncStream<Void>.Continuation) = AsyncStream.makeStream(of: Void.self)
        func open() { ends.1.finish() }
        func wait() async { for await _ in ends.0 {} }
    }

    /// A folder in the place of the file is a disk that takes nothing.
    private func fullDisk() throws -> URL {
        let file = folder.appending(path: "known.json"), kept = folder.appending(path: "kept.json")
        try FileManager.default.moveItem(at: file, to: kept)
        try FileManager.default.createDirectory(at: file.appending(path: "x"), withIntermediateDirectories: true)
        return kept
    }

    @Test(.timeLimit(.minutes(1))) func aFullDiskIsSaidAndTakesNothingAway() async throws {
        let pretend = PretendComputers(""); await scan(pretend); let desk = desk(pretend); await desk.refresh(); _ = try fullDisk()
        await #expect(throws: (any Error).self) { try await desk.disconnect() }
        #expect(desk.view.computer != nil); #expect(try store.keyIs(PretendComputers.first) == .there)
        pretend.set("revoked"); await desk.refresh()
        #expect(desk.view.reach == .failed && ComputerPageWords.setting(desk.view, network: true, now: now).value == "Something went wrong")
    }

    /// The page says which of the two needs it, and the row that it does not go on like this.
    @Test(.timeLimit(.minutes(1))) func theRowSaysThatOneOfThemNeedsAnUpdate() async throws {
        let pretend = PretendComputers(""); await scan(pretend); let desk = desk(pretend), said = try #require(pages()["needsUpdate"]?.text)
        func row(_ network: Bool = true) -> ComputerWords.Setting { ComputerPageWords.setting(desk.view, network: network, now: now) }
        for word in ["old", "new"] { pretend.set(word); await desk.refresh(); #expect(row() == .init(value: said, amber: true), "\(word)") }
        #expect(row(false).value == "Cannot be reached")
        pretend.set(""); await desk.refresh(); #expect(row().value == "Ready")
    }

    /// Connected and then back instead of Continue: the row in Settings and the list have it.
    @Test(.timeLimit(.minutes(1))) func aComputerIsInTheListAsSoonAsItIsConnected() async throws {
        let pretend = PretendComputers(""), shelf = ComputerShelf(store, line: { id, _ in pretend.line(id) })
        shelf.load(); #expect(shelf.setting(network: true).value == "Needs Caboose on your computer")
        await scan(pretend, shelf.pairing(pretend)); #expect(shelf.computers?.map(\.id) == [PretendComputers.first])
        while shelf.desk(PretendComputers.first).view.reach == .asking { await Task.yield() }
        #expect(shelf.setting(network: true).value == "Ready")
        pretend.set("second"); await scan(pretend, shelf.pairing(pretend)); #expect(shelf.computers?.count == 2)
    }

    @Test(.timeLimit(.minutes(1))) func leavingWhileItDisconnectsFinishesIt() async throws {
        let pretend = PretendComputers(""); await scan(pretend); let asked = Gate(), go = Gate()
        let desk = try odd(pretend) { $0.answers = { _ in asked.open(); await go.wait(); return .done } }
        let run = Task { _ = try await desk.disconnect() }
        await asked.wait(); run.cancel(); go.open(); _ = await run.result
        #expect(try saved.isEmpty); #expect(desk.view.computer == nil)
    }

    /// The page moved on before the answer came.
    @Test(.timeLimit(.minutes(1))) func anAnswerToAnEarlierLookIsDropped() async throws {
        let slow = Gate(), find = Gate(), begun = Gate(), sought = Gate()
        func page(_ name: String, _ more: String? = nil) -> ComputerDesk.Said { .page([ComputerItem(name: name, path: name, files: nil, bytes: 1, changed: 1)], more: more) }
        let listing = ComputerListing { path, words, after in
            if words == "x" { sought.open(); await find.wait(); return page("x") }
            if words == "xy" { return page("xy") }
            if path == "sub" { return page("s") }
            if path == "broken" { return after == nil ? page("k", "50") : .notReached }
            if after != nil { begun.open(); await slow.wait(); return page("b") }
            return page("a", "50")
        }
        var shows: [String]? { listing.shown.items?.map(\.name) }
        await listing.look("", ""); #expect(shows == ["a"])
        let more = Task { await listing.more() }; await begun.wait(); #expect(listing.shown.going)
        await listing.look("sub", ""); slow.open(); await more.value; #expect(shows == ["s"] && !listing.shown.going)
        let first = Task { await listing.look("", "x") }; await sought.wait()
        await listing.look("", "xy"); find.open(); await first.value; #expect(shows == ["xy"])
        // A page more that fails takes nothing away, and it can be asked for again.
        await listing.look("broken", ""); await listing.more(); #expect(shows == ["k"] && listing.shown.more == "50" && listing.shown.said == .notReached)
        await listing.look("", ""); await listing.more(); #expect(shows == ["a", "b"])
    }

    @Test func onlyAFolderOfThisPhoneCanBeStopped() {
        #expect(!ComputerListing.Shown(said: .notAllowed).mayStop); #expect(ComputerListing.Shown(said: .notReached).mayStop)
    }

    /// A greeting is no look at the folders.
    @Test(.timeLimit(.minutes(1))) func howItWasHasTheTimeOfThatLook() async throws {
        let pretend = PretendComputers(""); await scan(pretend); var at = now, cut = false
        let desk = try odd(pretend, { if cut { $0.stands = { throw URLError(.networkConnectionLost) } } }, now: { at })
        await desk.refresh(); at += 700; cut = true; await desk.refresh()
        #expect(desk.view.computer?.contact == now + 700 && desk.view.computer?.stateAt == now)
    }

    /// From the computer to the page: also a question that this version has never heard of. It answers none, in nobody's name.
    @Test(.timeLimit(.minutes(1))) func aQuestionOfTheComputerIsSaidAndNotAnswered() async throws {
        let pretend = PretendComputers(""); await scan(pretend); let told = Count()
        let desk = try odd(pretend) { $0.answers = { _ in told.add(); return .done } }
        await desk.refresh(); #expect(desk.view.question(1_798_100_000) == nil)
        for word in ["asks", "asksfolder"] {
            pretend.set(word); await desk.refresh()
            let isFolder = if case .addFolder? = desk.view.question(1_798_100_000) { true } else { false }
            #expect(desk.view.question(1_798_100_000) != nil && isFolder == (word == "asksfolder") && desk.view.reach == .here && desk.view.folders?.count == 3 && told.n == 0, "\(word)")
        }
    }

    @Test(.timeLimit(.minutes(1))) func anAnswerThatCannotBeReadIsNoComputerThatIsAway() async throws {
        let pretend = PretendComputers(""); await scan(pretend); let desk = desk(pretend); await desk.refresh(); pretend.set("garbled"); await desk.refresh()
        #expect(desk.view.reach == .failed && desk.view.folders?.count == 3)
        pretend.set(""); let half = try odd(pretend) { $0.stands = { nil } }; await half.refresh(); #expect(half.view.reach == .failed)
    }

    @Test(.timeLimit(.minutes(1))) func aFolderThatTheComputerDoesNotLetGoStays() async throws {
        let pretend = PretendComputers(""); await scan(pretend); var why = ComputerWhy.notAllowed
        let desk = try odd(pretend) { let fault = ComputerFault(why: why, seconds: nil, until: nil); $0.answers = { _ in .fault(fault) } }
        await desk.refresh(); #expect(await desk.remove("f-1") == .notAllowed); #expect(desk.view.folders?.count == 3)
        why = .notFound; #expect(await desk.remove("f-1") == .done); #expect(desk.view.folders?.count == 2)
    }

    /// A slow look that fails never writes over a newer one that was good.
    @Test(.timeLimit(.minutes(1))) func looksAreInARow() async throws {
        let pretend = PretendComputers(""); await scan(pretend); let began = Gate(), go = Gate(); var looks = 0
        let desk = try odd(pretend) { looks += 1; if looks == 1 { $0.greets = { began.open(); await go.wait(); throw URLError(.timedOut) } } }
        let slow = Task { await desk.refresh() }; await began.wait()
        let new = Task { await desk.refresh() }; await Task.yield(); go.open(); await slow.value; await new.value
        #expect(desk.view.reach == .here)
    }

    @Test(.timeLimit(.minutes(1))) func threeQuickTapsAreOneTry() async throws {
        let pretend = PretendComputers(""); await scan(pretend); let asked = Count(), began = Gate(), go = Gate()
        let desk = try odd(pretend) { $0.greets = { asked.add(); began.open(); await go.wait(); throw ComputerNotVerified() } }
        let taps = (0..<3).map { _ in Task { await desk.refresh(byHand: true) } }
        await began.wait(); #expect(desk.trying)
        go.open(); for t in taps { await t.value }
        #expect(asked.n == 1 && !desk.trying); #expect(!desk.view.anew, "one try is not three")
    }

    /// An id is only a name. Nothing that this phone has goes for one that uses the same.
    @Test(.timeLimit(.minutes(1))) func theSameIdWithAnotherKeyIsRefusedAndChangesNothing() async throws {
        let pretend = PretendComputers(""); await scan(pretend)
        let file = folder.appending(path: "known.json"), before = try Data(contentsOf: file), keys = drawer.keys.withLock { $0 }
        pretend.set("otherkey"); let (words, end) = await scan(pretend)
        #expect(words == .not(.other) && end == .not(.other)); #expect(try Data(contentsOf: file) == before); #expect(drawer.keys.withLock { $0 } == keys)
        pretend.set(""); await scan(pretend); #expect(try saved == [PretendComputers.first])
        #expect(throws: AnotherComputer.self) { try ComputerStore(self.folder, keys: self.drawer.box).meets(PretendComputers.first, key: "k", typed: false, computerKey: "key-of-a-stranger") }
    }

    /// It came back with a new key, so it is another one. The old one stays until the person says otherwise.
    @Test(.timeLimit(.minutes(1))) func connectingAgainAsksAboutTheOldOneOnlyWhenItIsAnother() async throws {
        let pretend = PretendComputers(""), shelf = ComputerShelf(store, line: { id, _ in pretend.line(id) }); await scan(pretend); let key = try store.key(PretendComputers.first)
        #expect(await scan(pretend, shelf.pairing(pretend, again: PretendComputers.first)).end == .connected(PretendComputers.first, name: nil))
        let new = try store.key(PretendComputers.first); #expect(new != key)
        pretend.set("second"); #expect(await scan(pretend, shelf.pairing(pretend, again: PretendComputers.first)).end == .connected(PretendComputers.second, name: nil, old: PretendComputers.first))
        // The page names both, so they have to be told apart.
        #expect(Set([PretendComputers.first, PretendComputers.second].map(shelf.name)).count == 2)
        #expect(try store.key(PretendComputers.first) == new && saved.count == 2)
    }

    /// A greeting that never comes holds nothing up.
    @Test(.timeLimit(.minutes(1))) func aComputerThatNeverAnswersDoesNotKeepThePhoneFromDisconnecting() async throws {
        let pretend = PretendComputers(""); await scan(pretend); pretend.set("quiet"); let desk = try odd(pretend, bound: .milliseconds(50))
        await desk.refresh(); #expect(desk.view.reach == .notHere)
        #expect(await desk.list("f-1", "") == .notReached); #expect(try await !desk.disconnect()); #expect(try saved.isEmpty)
    }

    @Test(.timeLimit(.minutes(1))) func nothingIsAskedOfOneThatGoesByAnotherName() async throws {
        let pretend = PretendComputers(""); await scan(pretend); pretend.set("stranger"); let asked = Count()
        let desk = try odd(pretend) { $0.answers = { _ in asked.add(); return .done } }
        #expect(await desk.list("f-1", "") == .notChecked); #expect(asked.n == 0)
    }

    /// The live line begins with the whole state, so none is taken before it, and nothing falls in between.
    @Test(.timeLimit(.minutes(1))) func aPageThatIsOpenShowsWhatHappensThere() async throws {
        let pretend = PretendComputers(""); await scan(pretend); let looks = Count()
        let desk = try odd(pretend) { $0.stands = { looks.add(); return nil } }, page = Task { await desk.watch() }
        func until(_ what: (ComputerDesk.View) -> Bool) async {
            while !what(desk.view) { await withCheckedContinuation { (go: CheckedContinuation<Void, Never>) in withObservationTracking { _ = desk.view } onChange: { go.resume() } }; await Task.yield() }
        }
        await until { $0.folders?.count == 3 }; pretend.set("empty"); await until { $0.folders?.isEmpty == true }
        pretend.set("off"); await until { $0.reach == .notHere }; pretend.set("folderaway"); await until { $0.folders?.contains { $0.away != nil } == true }
        pretend.set("removed"); await until { if case .removed = $0.computer?.access { true } else { false } }; pretend.set(""); await until { $0.standing(network: true, now: self.now)?.worker == .ready }
        pretend.set("revoked"); await until { $0.key == .gone }
        page.cancel(); await page.value; #expect(looks.n == 0)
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

    /// These tests run on a debug build without an address, so it stays off here. What a release build compiles is checked in its sources.
    @Test func aReleaseUsesTheRealLineWithoutPretend() throws {
        #expect(!ComputerSwitch.on && ComputerBuild.meeting == nil && ComputerBuild.standIn == nil)
        #expect(!SettingsView.result(AppModel(store: try Store.temporary(), defaults: UserDefaults(suiteName: "pages-\(UUID().uuidString)")!)).top.contains { $0.id == "computer" })
        let drawn = ImageRenderer(content: ComputerPages(place: .home, path: .constant([]))).uiImage
        #expect(drawn == nil || drawn?.size == .zero, "the page shows something")
        let all = try sources(), build = try #require(all.first { $0.name == "ComputerSwitch.swift" }).text
        let release = try #require(build.components(separatedBy: "#else").last)
        for line in [
            "static let door: String? = \"line\"",
            "static let typedCodes = false",
            "static let real: RealLines? = { let lines = RealLines(model: PhoneName.model(PhoneName.code)); lines.follow(); return lines }()",
            "static var meeting: (any ComputerMeeting)? { real }",
            "@MainActor static var standIn: (any ComputerStandIn)? { nil }",
            "@MainActor static var mobile: Bool? { nil }",
            "@MainActor static var free: Int64? { nil }",
            "static var pickKey: (any PickKey)? { nil }",
            "static func line(_ id: ComputerId, _ key: String) -> (any ComputerLine)? { real?.line(id, key) }",
        ] { #expect(release.contains(line), "\(line)") }
        for name in ["PretendComputers.swift", "PretendJobs.swift", "PlainLine.swift"] {
            let text = try #require(all.first { $0.name == name }).text
            #expect(text.hasPrefix("#if DEBUG\n") && text.hasSuffix("#endif\n"), "\(name)")
        }
        for name in ["RealLines.swift", "LineRules.swift", "LineLicences.swift"] {
            let text = try #require(all.first { $0.name == name }).text
            #expect(!text.contains("#if DEBUG"), "\(name)")
        }
        // One way in, and the page itself asks the switch too.
        #expect(all.filter { $0.text.contains("ComputerPages(") }.map(\.name) == ["SettingsView.swift"])
        #expect(try #require(all.first { $0.name == "ComputerPages.swift" }).text.contains("if ComputerSwitch.on {"))
    }

    /// Codes are only scanned. The rules for typed ones are there for the talks with the pretend program, and no page asks for them.
    @Test func noPageTakesATypedCode() throws {
        // The question before a day knows a typed answer from a tap, which is no code.
        let own: Set = ["ContractRules.swift", "ComputerStore.swift", "ComputerBook.swift", "PlainLine.swift", "AheadAsk.swift"]
        for word in ["typedCode(", "theyMatch(", "typed: true"] { #expect(try sources().filter { $0.text.contains(word) && !own.contains($0.name) }.isEmpty, "\(word)") }
    }
}
