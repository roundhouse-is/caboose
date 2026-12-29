import CryptoKit
import CryptoTokenKit
import Foundation
import LocalAuthentication
import Synchronization
import Testing
import UIKit
@testable import Caboose

private final class Here {}

/// A file of a folder, from the computer in the real store to the file that is shown, with the pretend computer of a debug build. The Android app
/// has the same tests.
@MainActor final class ComputerFetchTests {
    private let home = URL.temporaryDirectory.appending(path: "fetch-\(UUID().uuidString)")
    deinit { try? FileManager.default.removeItem(at: home) }
    private nonisolated final class Drawer: Sendable {
        let keys = Mutex<[String: String]>([:])
        var box: ComputerKeys {
            ComputerKeys(save: { key, id in self.keys.withLock { $0[id] = key } }, look: { id in self.keys.withLock { $0[id] }.map { .text($0) } ?? .gone },
                         all: { self.keys.withLock { Array($0.keys) } }, remove: { id in self.keys.withLock { $0[id] = nil } })
        }
    }
    private let pretend = PretendComputers(""), film = "Film of the wedding.mov", MB: Int64 = 1 << 20
    private lazy var store = ComputerStore(home.appending(path: "computer"), keys: Drawer().box)
    private lazy var here = home.appending(path: "one")
    private var mobile = false, free = Int64.max / 2

    /// Any file of the computer: found, confirmed by the person, and then fetched like one of a folder.
    @Test(.timeLimit(.minutes(1))) func aFileFromAnywhereComesOnlyWithTheHandOfThePerson() async throws {
        let real = try await connect(), desk = ComputerDesk(store, PretendComputers.first, line: { _, _ in real }, now: { 1_798_100_000 }), mine = try #require(await pretend.open(PretendComputers.first))
        func fetch(_ f: ComputerFound) -> ComputerFetch { ComputerFetch(desk, computer: PretendComputers.first, words: "notes", list: f.list, f.files[0], key: pretend, from: "Studio") }
        func end(_ words: String, _ f: ComputerFetch) async -> ComputerFetch.Step { pretend.set(words); await f.go(); return f.step }
        #expect(await desk.find("notes", pickKey: mine) == .notSwitchedOn)
        pretend.set("anyfile")
        guard case .found(let found) = await desk.find("notes", pickKey: mine) else { Issue.record("nothing was found"); return }
        #expect(found.files.map(\.name) == ["Notes.txt"])
        let one = fetch(found)
        #expect(await end("anyfile+nohand", one) == .not(.there(.notConfirmed)))
        // The second try asks the person again.
        guard case .here(_, .text, _) = await end("anyfile", one) else { Issue.record("\(one.step)"); return }
        #expect(await end("anyfile+tooold", fetch(found)) == .not(.there(.tooOld))); #expect(await end("fetch", fetch(found)) == .not(.there(.notSwitchedOn)))
        await one.close()
    }

    /// The hand of the person, counted. `under` happens while it is asked for.
    @MainActor private final class Hand: PickKey {
        let real: PretendComputers
        var hands = 0, under: () -> Void = {}, back: () async -> Void = {}
        init(_ real: PretendComputers) { self.real = real }
        @MainActor func open(_ computer: ComputerId) async -> String? { await real.open(computer) }
        @MainActor func kept(_ computer: ComputerId) async -> KeptPickKey? { await real.kept(computer) }
        @MainActor func sign(_ text: String, _ computer: ComputerId, _ reads: ComputerPageWords.Line) async -> String? {
            hands += 1
            if hands > 4 { Issue.record("asked again and again"); back = {} }
            under(); await back()
            return await real.sign(text, computer, reads)
        }
    }
    /// Face ID covers the app, so the page is in front again each time. That is no wish for another try.
    @Test(.timeLimit(.minutes(1))) func onlyATapAsksForTheHandAgain() async throws {
        let real = try await connect(), desk = ComputerDesk(store, PretendComputers.first, line: { _, _ in real }, now: { 1_798_100_000 }), hand = Hand(pretend)
        pretend.set("anyfile")
        guard case .found(let found) = await desk.find("notes", pickKey: try #require(await pretend.open(PretendComputers.first))) else { Issue.record("nothing was found"); return }
        let f = ComputerFetch(desk, computer: PretendComputers.first, words: "notes", list: found.list, found.files[0], key: hand, from: "Studio")
        hand.back = { await f.back() }
        hand.under = { [pretend] in pretend.set("off") }; await f.go()
        #expect(f.step == .not(.there(.notReached)) && hand.hands == 1)
        pretend.set("anyfile"); hand.under = {}; await f.back(); #expect(hand.hands == 1, "coming back asks nobody")
        // It breaks off in the middle, and the rest needs no hand.
        hand.under = { [pretend] in pretend.set("anyfile+cut") }; await f.go(); #expect(hand.hands == 2 && real.from.count == 2); #expect(try text(f) == PretendComputers.notes); await f.close()
    }

    /// The end of a pause asks for the hand once. Coming back to the page during it does not, because the question itself does that.
    @Test(.timeLimit(.minutes(1))) func aPickedFileGoesOnAfterAPause() async throws {
        final class Box { var hands = 0, pause = true; weak var fetch: ComputerFetch? }
        let box = Box(), words = Data(PretendComputers.notes.utf8), sum = SHA256.hash(data: words).map { String(format: "%02x", $0) }.joined(), paused = ComputerDesk.Said.paused(until: 1_798_103_600)
        let f = ComputerFetch(ComputerItem(name: "Notes.txt", path: "Notes.txt", files: nil, bytes: 1, changed: 1),
                              ask: { box.hands += 1; if box.hands < 5 { await box.fetch?.back() }; return box.pause ? paused : .ready(ComputerParcel(parcel: "p", name: "Notes.txt", bytes: Int64(words.count), sha256: sum, until: 0)) },
                              bytes: { _, _, take in try? await take(words); return .done }, have: { _ in }, part: ComputerPart(here), free: { self.free }, mobile: { false }, confirms: true)
        box.fetch = f
        await f.go(); #expect(f.step == .not(.there(paused))); await f.back(); #expect(box.hands == 1, "coming back asks nobody")
        await f.back(pauseOver: true); #expect(f.step == .not(.there(paused)), "a new pause"); #expect(box.hands == 2)
        box.pause = false; await f.back(pauseOver: true); #expect(try text(f) == PretendComputers.notes); #expect(box.hands == 3); await f.close()
    }

    /// A key that only did not open just now stays: the computer knows this one.
    @Test func onlyADeadKeyIsTakenAway() {
        #expect(PhonePickKey.isDead(NSError(domain: TKErrorDomain, code: TKError.Code.corruptedData.rawValue)) && PhonePickKey.isDead(TKError(.objectNotFound)))
        for e: any Error in [LAError(.userCancel), LAError(.notInteractive), TKError(.canceledByUser), TKError(.communicationError), NSError(domain: NSOSStatusErrorDomain, code: Int(errSecInteractionNotAllowed))] { #expect(!PhonePickKey.isDead(e), "\(e)") }
    }

    // MARK: The rules, as on Android

    private func files() throws -> JSON {
        let at = try #require(Bundle(for: Here.self).url(forResource: "files", withExtension: "json", subdirectory: "computer"))
        return try #require(JSON.parse(String(contentsOf: at, encoding: .utf8)))
    }
    private func of(_ key: String) throws -> [JSON] { let all = try #require(files()[key]?.items); #expect(!all.isEmpty); return all }
    private func bytes(_ hex: String?) throws -> Data {
        let h = Array(try #require(hex))
        return Data(stride(from: 0, to: h.count, by: 2).compactMap { UInt8(String(h[$0...$0 + 1]), radix: 16) })
    }

    @Test func aNameLeadsNowhereAndHidesNothing() throws { for c in try of("names") { #expect(ComputerFileRules.name(c["given"]?.text ?? "none") == c["name"]?.text, "\(c)") } }

    @Test func aLongNameKeepsItsEndAndFitsOnTheDisk() throws {
        for c in try of("longNames") {
            let letter = try #require(c["letter"]?.text), times = try #require(c["times"]?.count), left = try #require(c["left"]?.count), end = try #require(c["end"]?.text)
            let name = ComputerFileRules.name(String(repeating: letter, count: times) + end)
            #expect(name == String(repeating: letter, count: left) + (left < times ? "\u{2026}" : "") + end && name.utf8.count <= 200, "\(c)")
        }
    }

    @Test func whatIsInsideSaysWhatShowsIt() throws { for c in try of("kinds") { #expect(try ComputerFileRules.kind(bytes(c["head"]?.text)).rawValue == c["kind"]?.text, "\(c)") } }

    @Test func wordsAreReadHoweverTheyWereSaved() throws { for c in try of("texts") { #expect(try ComputerFileRules.text(bytes(c["bytes"]?.text), cut: c["cut"]?.flag == true) == c["text"]?.text, "\(c)") } }

    @Test func bothPhonesSayTheSame() throws {
        let done = 12 * MB, total = 48 * MB
        func line(_ l: ComputerPageWords.Line) -> String { "\(l.title) \(l.rest)" }
        func not(_ why: ComputerFetch.Why) -> String { line(ComputerPageWords.not(why, "Studio", now: 0)) }
        func words(_ j: JSON?) -> [String: String] { Dictionary(uniqueKeysWithValues: (j?.fields ?? []).map { ($0.key, $0.value.text ?? "") }) }
        // Keeping is the one thing that the two do in different ways, see docs/design/your-computer.md.
        let own = words(try files()["iphoneWords"]), without = Set(try of("androidOnly").compactMap(\.text))
        #expect(own.count == 4 && without.count == 2)
        #expect(words(try files()["words"]).filter { !without.contains($0.key) }.merging(own) { $1 } == [
            "fetching": ComputerPageWords.fetching("Studio"), "from": ComputerPageWords.from("Studio"), "far": ComputerPageWords.far(done, total), "keepOpen": ComputerPageWords.keepOpen,
            "mobile": line(ComputerPageWords.mobile(total)), "mobileYes": ComputerPageWords.mobileYes, "notNow": ComputerPageWords.notNow, "empty": ComputerPageWords.emptyFile, "noView": ComputerPageWords.noView,
            "textCut": ComputerPageWords.textCut, "keep": ComputerPageWords.keep, "kept": ComputerPageWords.kept("Notes.txt"), "dotName": ComputerPageWords.dotName, "share": ComputerPageWords.share, "ask": ComputerPageWords.askAbout,
            "brokeOff": not(.brokeOff(done, of: total)), "noSpaceHere": not(.noSpaceHere(total)), "damaged": not(.damaged), "notWritten": not(.notWritten),
            "noSpaceThere": not(.there(.noSpaceThere)), "tooLargeThere": not(.there(.tooLarge)), "removed": not(.there(.removed)),
        ])
    }

    /// The reader of attached files goes by the ending, and the ending is a stranger's word.
    @Test func aFileIsAskedAboutUnderANameThatFitsWhatIsInside() throws {
        for c in try of("asked") {
            let name = try #require(c["name"]?.text), kind = try #require(ComputerFileRules.Kind(rawValue: c["kind"]?.text ?? ""))
            #expect(ComputerFileRules.asked(name, kind) == c["asked"]?.text, "\(c)")
        }
        // Here every ending counts, and on Android only those of files that a chat reads.
        #expect(ComputerFileRules.asked("a.mov", .text) == "a.mov.txt")
    }

    // MARK: On its way

    /// The line of the pretend computer. It writes down what was asked, and a test can put its own parcel in the place.
    @MainActor private final class Watched: ComputerLine, ComputerChanges {
        typealias Take = @MainActor (Data) async throws -> Void
        let real: any ComputerLine & ComputerChanges
        var opened: [String] = [], from: [Int64] = [], reads = Duration.zero
        var instead: (@MainActor (@escaping Take) async throws -> Bool?)?, after: (@MainActor (@escaping Take) async throws -> Void)?
        init(_ real: any ComputerLine & ComputerChanges) { self.real = real }
        func hello() async throws -> ComputerHello? { try await real.hello() }
        func state(_ contract: Int) async throws -> ComputerState? { try await real.state(contract) }
        @MainActor func call(_ contract: Int, _ call: ComputerCall, id: String) async throws -> ComputerCallResult? { if case .open(let o) = call { opened.append(o.path); try await Task.sleep(for: reads) }; return try await real.call(contract, call, id: id) }
        @MainActor func parcel(_ contract: Int, _ parcel: ComputerId, from: Int64, take: @escaping Take) async throws -> Bool? {
            if let instead { return try await instead(take) }
            self.from.append(from)
            let whole = try await real.parcel(contract, parcel, from: from, take: take)
            try await after?(take)
            return whole
        }
        func have(_ contract: Int, _ parcel: ComputerId) async throws { try await real.have(contract, parcel) }
        func live(_ contract: Int, after: Int, heard: @escaping @MainActor (ComputerLive) async throws -> Void) async throws { try await real.live(contract, after: after, heard: heard) }
        func changed() async throws { try await real.changed() }
    }

    private func connect() async throws -> Watched {
        let p = ComputerPairing(store, pretend, line: { [pretend] id, _ in pretend.line(id) }, now: { 1_798_100_000 }), run = Task { await p.run(pretend.code) }
        while true { if case .words = p.step { break }; await Task.yield() }
        pretend.yes(); await run.value
        #expect(try store.book.computers.count == 1)
        return Watched(try #require(pretend.line(PretendComputers.first) as? any ComputerLine & ComputerChanges))
    }
    private func fetch(_ name: String, _ line: Watched, folder: String = "f-1", in dir: URL? = nil, bound: Duration = .seconds(30)) -> ComputerFetch {
        let desk = ComputerDesk(store, PretendComputers.first, line: { _, _ in line }, bound: bound, now: { 1_798_100_000 })
        return ComputerFetch(ComputerItem(name: name, path: name, files: nil, bytes: 100, changed: 1), ask: { await desk.open(folder, name) }, bytes: { await desk.bytes($0, from: $1, take: $2) }, have: { await desk.have($0) },
                             part: ComputerPart(dir ?? here), free: { self.free }, mobile: { self.mobile })
    }
    private func shown(_ f: ComputerFetch) throws -> (file: URL, kind: ComputerFileRules.Kind, bytes: Int64) {
        guard case .here(let file, let kind, let bytes) = f.step else { Issue.record("\(f.step)"); throw CancellationError() }
        return (file, kind, bytes)
    }
    private func text(_ f: ComputerFetch) throws -> String { try String(contentsOf: shown(f).file, encoding: .utf8) }
    private func half(_ f: ComputerFetch) async { while f.step != .going(24 * MB, of: 48 * MB) { await Task.yield() } }
    private func exists(_ u: URL) -> Bool { FileManager.default.fileExists(atPath: u.path(percentEncoded: false)) }

    @Test(.timeLimit(.minutes(1))) func aTapBringsTheFileAndLeavingTakesItAway() async throws {
        let line = try await connect(), f = fetch("Notes.txt", line); #expect(line.opened.isEmpty)
        await f.go()
        let got = try shown(f); #expect(try text(f) == PretendComputers.notes && got.file.lastPathComponent == "Notes.txt" && got.kind == .text)
        #expect(pretend.waiting == 0, "the computer still keeps it")
        await f.go(); #expect(line.opened == ["Notes.txt"])
        await f.close(); #expect(!exists(here))
    }

    @Test(.timeLimit(.minutes(1))) func itGoesOnWhereItBrokeOff() async throws {
        let line = try await connect(); pretend.set("cut"); let f = fetch(film, line)
        await f.go(); #expect(f.step == .not(.brokeOff(24 * MB, of: 48 * MB)))
        pretend.set(""); await f.back()
        let got = try shown(f); #expect(got.bytes == 48 * MB && got.kind == .other && line.from == [0, 24 * MB] && line.opened == [film])
    }

    /// iOS stops the app in the background, so it can be in front again before it hears that the line broke.
    @Test(.timeLimit(.minutes(1))) func aBreakThatIsHeardAfterComingBackGoesOnToo() async throws {
        let line = try await connect(); pretend.set("slow"); let f = fetch(film, line), run = Task { await f.go() }
        await half(f); await f.back(); pretend.set(""); await run.value
        #expect(try shown(f).bytes == 48 * MB); #expect(line.from == [0, 24 * MB])
    }

    /// The computer let the parcel go in the meantime. The part counts when the file there is still the same.
    @Test(.timeLimit(.minutes(1))) func aPartOfTheSameFileCountsUnderANewParcel() async throws {
        let line = try await connect(), f = fetch(film, line); pretend.set("cut"); await f.go(); pretend.set("")
        line.instead = { _ in line.instead = nil; return false }
        await f.go(); #expect(try shown(f).bytes == 48 * MB); #expect(line.from == [0, 24 * MB] && line.opened.count == 2)
    }

    /// Trying again shows at once that it goes on, also when the computer has to be asked for the file anew.
    @Test(.timeLimit(.minutes(1))) func tryingAgainShowsHowFarItIsBeforeTheComputerAnswers() async throws {
        let parcel = ComputerParcel(parcel: "p", name: "x", bytes: 1000, sha256: "s", until: 0), (gate, go) = AsyncStream.makeStream(of: Void.self); var asks = 0, lets = true
        let f = ComputerFetch(ComputerItem(name: "x", path: "x", files: nil, bytes: 1, changed: 1),
                              ask: { asks += 1; if asks == 3 { for await _ in gate { break } }; return asks == 1 ? .ready(parcel) : .notReached },
                              bytes: { _, _, take in if lets { lets = false; try? await take(Data(count: 400)); return .notReached }; return .notThere }, have: { _ in }, part: ComputerPart(here), free: { self.free }, mobile: { false })
        for _ in 1...2 { await f.go(); #expect(f.step == .not(.brokeOff(400, of: 1000))) }
        #expect(asks == 2)
        let run = Task { await f.go() }
        while asks < 3 { await Task.yield() }
        #expect(f.step == .going(400, of: 1000)); go.finish(); await run.value; #expect(f.step == .not(.brokeOff(400, of: 1000)))
    }

    /// The computer may still read it when the app is left, and then not one byte is here.
    @Test(.timeLimit(.minutes(1))) func itGoesOnByItselfAlsoBeforeTheFirstByte() async throws {
        let line = try await connect(); pretend.set("off"); let f = fetch("Notes.txt", line)
        await f.go(); #expect(f.step == .not(.there(.notReached)))
        pretend.set(""); await f.back(); #expect(try text(f) == PretendComputers.notes)
        pretend.set("later"); let told = fetch("Notes.txt", line, in: home.appending(path: "x")); await told.go(); pretend.set(""); await told.back()
        #expect(told.step == .not(.there(.later(seconds: 240))), "what the computer said stays")
    }

    @Test(.timeLimit(.minutes(1))) func aFileThatWasReplacedThereIsNeverJoined() async throws {
        let line = try await connect(); pretend.set("cut"); let f = fetch("Notes.txt", line); await f.go()
        guard case .not(.brokeOff) = f.step else { Issue.record("\(f.step)"); return }
        pretend.set("changed"); await f.go()
        #expect(try text(f) == "The newer one.\n" + PretendComputers.notes); #expect(line.from.last == 0)
    }

    @Test(.timeLimit(.minutes(1))) func aSecondTapIsTheSameFetch() async throws {
        let line = try await connect(); pretend.set("slow"); let f = fetch(film, line), run = Task { await f.go() }
        await half(f); await f.go()
        #expect(line.opened.count == 1 && f.step == .going(24 * MB, of: 48 * MB))
        pretend.set(""); await run.value; #expect(f.step == .not(.brokeOff(24 * MB, of: 48 * MB)))
    }

    @Test(.timeLimit(.minutes(1))) func leavingInTheMiddleLeavesNothing() async throws {
        let line = try await connect(); pretend.set("slow"); let f = fetch(film, line), run = Task { await f.go() }
        await half(f); #expect(exists(here))
        await f.close(); await run.value; #expect(!exists(here))
        await f.go(); #expect(!exists(here) && line.opened.count == 1)
    }

    @Test(.timeLimit(.minutes(1))) func eachReasonIsSaidAndAFileThatDidNotComeIsNeverEmpty() async throws {
        let line = try await connect()
        for (word, said) in [("gone", ComputerDesk.Said.notThere), ("notallowed", .notAllowed), ("later", .later(seconds: 240)), ("nospace", .noSpaceThere), ("off", .notReached), ("garbled", .failed), ("clock", .notChecked), ("stranger", .notChecked), ("revoked", .removed)] {
            pretend.set(word); let f = fetch("Notes.txt", line); await f.go()
            #expect(f.step == .not(.there(said)), "\(word)")
            if case .not(let why) = f.step { #expect(why.again == ![.notThere, .notAllowed, .removed].contains(said), "\(word)") }
        }
        pretend.set("paused"); let paused = fetch("Notes.txt", line); await paused.go()
        guard case .not(.there(.paused)) = paused.step else { Issue.record("\(paused.step)"); return }
        pretend.set("folderaway"); let away = fetch("Notes.txt", line, folder: "f-2"); await away.go()
        guard case .not(.there(.folderAway)) = away.step else { Issue.record("\(away.step)"); return }
        #expect(!exists(here))
    }

    @Test(.timeLimit(.minutes(1))) func aPhoneThatIsTakenOutInTheMiddleHearsIt() async throws {
        let line = try await connect(); pretend.set("slow"); let f = fetch(film, line), run = Task { await f.go() }
        await half(f); pretend.set("revoked"); await run.value; #expect(f.step == .not(.there(.removed)))
    }

    @Test(.timeLimit(.minutes(1))) func aLargeFileOnMobileDataIsAskedAboutOnce() async throws {
        let line = try await connect(); mobile = true
        let small = fetch("Notes.txt", line, in: home.appending(path: "x")); await small.go(); _ = try shown(small)
        line.from = []; let f = fetch(film, line); await f.go(); #expect(f.step == .mobile(48 * MB) && line.from.isEmpty)
        pretend.set("cut"); await f.go(mobileToo: true); #expect(f.step == .not(.brokeOff(24 * MB, of: 48 * MB)))
        pretend.set(""); await f.go(); _ = try shown(f)
    }

    @Test(.timeLimit(.minutes(1))) func aFullPhoneIsSaidBeforeAByteComes() async throws {
        let line = try await connect(); free = 48 * MB; let f = fetch(film, line); await f.go()
        #expect(f.step == .not(.noSpaceHere(48 * MB)) && line.from.isEmpty)
        // Nobody is asked about mobile data for a file that has no room.
        mobile = true; await f.go(); #expect(f.step == .not(.noSpaceHere(48 * MB))); mobile = false
        free = 100 * MB; await f.go(); _ = try shown(f)
        // The place of the part is taken, so nothing can be written.
        let taken = home.appending(path: "taken"); try Data().write(to: taken)
        let none = fetch("Notes.txt", line, in: taken); await none.go(); #expect(none.step == .not(.notWritten))
    }

    /// 5,000,000,000 bytes, more than a number of 32 bits counts. All are 0, and what lies on the disk is a hole, so nothing of that size is
    /// written: the line breaks off early, and the test makes the part as long as if all but the end had come.
    @Test(.timeLimit(.minutes(2))) func aFileOfFiveGigabytesComes() async throws {
        let all: Int64 = 5_000_000_000; var from: [Int64] = [], opened = 0
        let parcel = ComputerParcel(parcel: "p-1", name: "Film.mov", bytes: all, sha256: "750f9080de24a9e562c6b1fecc288c732a758003ab16e5cad014eba45c17466b", until: 0)
        let f = ComputerFetch(ComputerItem(name: "Film.mov", path: "Film.mov", files: nil, bytes: all, changed: 1), ask: { opened += 1; return .ready(parcel) },
                              bytes: { _, at, take in from.append(at); try? await take(Data(count: Int(min(1000, all - at)))); return at == 0 ? .notReached : .done }, have: { _ in },
                              part: ComputerPart(here), free: { self.free }, mobile: { false })
        free = all; await f.go(); #expect(f.step == .not(.noSpaceHere(all))); #expect(from.isEmpty, "a byte came"); #expect(opened == 0, "the computer read it for nothing")
        free = .max / 2; await f.go(); #expect(f.step == .not(.brokeOff(1000, of: all)))
        let part = try FileHandle(forWritingTo: here.appending(path: "part")); try part.truncate(atOffset: UInt64(all - 1000)); try part.close()
        await f.go(); #expect(from == [0, all - 1000] && opened == 1)
        let got = try shown(f); #expect(got.bytes == all); #expect(try got.file.resourceValues(forKeys: [.fileSizeKey]).fileSize == Int(all))
        await f.close(); #expect(!exists(here))
    }

    /// The computer takes its time, because it reads all of the file first.
    @Test(.timeLimit(.minutes(1))) func aComputerThatReadsForLongIsNotAway() async throws {
        let line = try await connect(); line.reads = .milliseconds(600)
        let f = fetch("Notes.txt", line, bound: .milliseconds(200)); await f.go(); #expect(try text(f) == PretendComputers.notes)
    }

    /// What the person chose at the computer comes, whatever it is called and whatever is in it.
    @Test(.timeLimit(.minutes(1))) func aKeyOrAPasswordFileComesLikeAnyOther() async throws {
        for (name, words) in ["id_ed25519": "an invented key\n", ".env": "TOKEN=example\n", "passwords.kdbx": "\u{3}\u{4}\u{0}", "setup.exe": "MZ\u{0}"] {
            let bytes = Data(words.utf8), parcel = ComputerParcel(parcel: "p-1", name: name, bytes: Int64(bytes.count), sha256: SHA256.hash(data: bytes).map { String(format: "%02x", $0) }.joined(), until: 0)
            let f = ComputerFetch(ComputerItem(name: name, path: name, files: nil, bytes: 1, changed: 1), ask: { .ready(parcel) }, bytes: { _, _, take in try? await take(bytes); return .done }, have: { _ in },
                                  part: ComputerPart(home.appending(path: name)), free: { self.free }, mobile: { false })
            await f.go(); #expect(try text(f) == words, "\(name)")
        }
    }

    @Test(.timeLimit(.minutes(1))) func aDamagedFileIsNeverShown() async throws {
        let line = try await connect(); pretend.set("damaged"); let f = fetch("Notes.txt", line); await f.go()
        #expect(f.step == .not(.damaged)); #expect(try FileManager.default.contentsOfDirectory(atPath: here.path).isEmpty)
        pretend.set(""); await f.go(); #expect(try text(f) == PretendComputers.notes)
        // More than it said is not the file either.
        var beyond = 0
        line.after = { try await $0(Data(count: 5000)); beyond += 1; try await $0(Data(count: 5000)) }
        let more = fetch("Notes.txt", line, in: home.appending(path: "x")); await more.go(); #expect(more.step == .not(.damaged)); #expect(beyond == 0, "it went on")
    }

    /// A size that no file has is an answer that cannot be read, and no crash.
    @Test(.timeLimit(.minutes(1))) func aSizeThatCannotBeIsNoCrash() async throws {
        for (size, step) in [(Int64.min, ComputerFetch.Step.not(.there(.failed))), (.max, .not(.noSpaceHere(.max)))] {
            let f = ComputerFetch(ComputerItem(name: "x", path: "x", files: nil, bytes: size, changed: 1), ask: { .ready(.init(parcel: "p", name: "x", bytes: size, sha256: "", until: 0)) }, bytes: { _, _, _ in .done }, have: { _ in },
                                  part: ComputerPart(here), free: { self.free }, mobile: { false })
            await f.go(); #expect(f.step == step)
        }
    }

    @Test(.timeLimit(.minutes(1))) func anEmptyFileIsAFile() async throws {
        let line = try await connect(), f = fetch("Empty list.txt", line); await f.go()
        let got = try shown(f); #expect(got.bytes == 0 && exists(got.file) && line.from.isEmpty)
    }

    /// Only the wait for the next piece ends it.
    @Test(.timeLimit(.minutes(1))) func aLineThatFallsSilentBreaksOff() async throws {
        let line = try await connect()
        line.instead = { take in try await take(Data(count: 1000)); try await Task.sleep(for: .seconds(3600)); return true }
        let f = fetch(film, line, bound: .milliseconds(200)); await f.go(); #expect(f.step == .not(.brokeOff(1000, of: 48 * MB)))
    }

    @Test(.timeLimit(.minutes(1))) func aBrokenPictureIsNoPicture() async throws {
        let line = try await connect()
        for (name, kind) in [("Beach at sunset.jpg", ComputerFileRules.Kind.picture), ("A letter.pdf", .pdf)] { let f = fetch(name, line, in: home.appending(path: name)); await f.go(); #expect(try shown(f).kind == kind) }
        for (n, head) in [Data([0xFF, 0xD8, 0xFF, 0xE0]), Data("%PDF-1.4 and nothing more".utf8)].enumerated() {
            let dir = home.appending(path: "broken\(n)"), part = ComputerPart(dir); try await part.open(); try await part.add(head)
            #expect(try await part.done("x").1 == .other)
        }
    }

    // MARK: What the person does with it

    /// It waits in the box of a new chat, and no server hears of it.
    @Test(.timeLimit(.minutes(1))) func askingPutsItIntoANewChatAndSendsNothing() async throws {
        let line = try await connect(), notes = fetch("../Notes.txt", line), beach = fetch("Beach at sunset.jpg", line, in: home.appending(path: "x")); await notes.go(); await beach.go()
        let s = try StandIn(), (a, _) = try saved(s), r = Router(a), file = try shown(notes)
        r.setTemporary(true)
        let inbox = try #require(await ComputerFileAsk.parcel(file.file, .text, as: "Notes.txt")); r.receive(inbox)
        let c = try #require(r.now); #expect(!c.temporary && c.draft.isEmpty)
        while c.files.isEmpty { await Task.yield() }
        #expect(c.files.all.map(\.name) == ["Notes.txt"] && c.files.all[0].text.parts.joined().contains("Water the plants."))
        // The page is left, and the chat has its own.
        await notes.close(); #expect(c.files.all.count == 1 && s.chats.isEmpty)
        // Unsent drafts persist across new(); clear before checking a fresh picture share.
        c.clearDraft()
        r.new(); r.receive(try #require(await ComputerFileAsk.parcel(try shown(beach).file, .picture, as: "x.jpg")))
        #expect(r.now?.photos.count == 1 && r.now?.files.isEmpty == true && s.chats.isEmpty)
    }

    /// The rules make a name that leads nowhere. If one ever came through, it would still write and delete nothing outside of its own folder.
    @Test(.timeLimit(.minutes(1))) func aNameThatLeadsElsewhereTouchesNothing() async throws {
        let mine = home.appending(path: "mine"), file = home.appending(path: "x.txt"), beside = URL.temporaryDirectory.appending(path: "beside-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: beside) }
        for u in [mine, beside] { try FileManager.default.createDirectory(at: u, withIntermediateDirectories: true); try Data("mine".utf8).write(to: u.appending(path: "kept")) }
        try Data("theirs".utf8).write(to: file)
        #expect(await ComputerFileAsk.parcel(file, .text, as: "../\(beside.lastPathComponent)/x.txt") == nil)
        #expect(try FileManager.default.contentsOfDirectory(atPath: beside.path) == ["kept"])
        for name in ["../../mine/x.txt", "../../mine/kept", "a/x.txt", "..", ".", ""] {
            let part = ComputerPart(here); try await part.open(); try await part.add(Data("theirs".utf8)); await part.close()
            await #expect(throws: (any Error).self, "\(name)") { _ = try await part.done(name) }
            #expect(try FileManager.default.contentsOfDirectory(atPath: mine.path) == ["kept"], "\(name)")
            await part.clear()
        }
    }

    /// The system takes the file that it gets, so the page keeps its own.
    @Test(.timeLimit(.minutes(1))) func whatGoesToFilesIsACopyThatGoesWithThePage() async throws {
        let line = try await connect(), f = fetch("Notes.txt", line); await f.go()
        let file = try shown(f).file, copy = try await f.copyForFiles()
        for _ in 1...2 { #expect(try await f.copyForFiles() == copy); #expect(try String(contentsOf: copy, encoding: .utf8) == PretendComputers.notes && copy != file && copy.lastPathComponent == "Notes.txt") }
        try FileManager.default.removeItem(at: copy); #expect(try text(f) == PretendComputers.notes)
        _ = try await f.copyForFiles(); await f.close(); #expect(!exists(copy) && !exists(here))
        let env = fetch(".env", line); await env.go(); #expect(try await env.copyForFiles().lastPathComponent == ".env"); await env.close()
    }
}
