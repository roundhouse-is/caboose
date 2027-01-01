import CryptoKit
import Foundation
import Synchronization
import Testing
import UIKit
@testable import Caboose

/// A recognizer that never answers, to check the bound that leaves it behind.
nonisolated final class HangRun: SystemRun, @unchecked Sendable {
    private let lock = NSLock()
    private var was = (cancelled: false, destroyed: false)
    var cancelled: Bool { lock.withLock { was.cancelled } }
    var destroyed: Bool { lock.withLock { was.destroyed } }
    func cancel() { lock.withLock { was.cancelled = true } }
    func destroy() { lock.withLock { was.destroyed = true } }
}

/// A run that tells when it is cancelled or destroyed.
nonisolated final class HeldRun: SystemRun, @unchecked Sendable {
    private let lock = NSLock()
    private var was = (cancelled: false, destroyed: false)
    var cancelled: Bool { lock.withLock { was.cancelled } }
    var destroyed: Bool { lock.withLock { was.destroyed } }
    func cancel() { lock.withLock { was.cancelled = true }; changed() }
    func destroy() { lock.withLock { was.destroyed = true }; changed() }
}

/// Hangs in `start` until the test lets it go, then gives its run back.
nonisolated final class HeldStart: @unchecked Sendable {
    let run = HeldRun()
    private let lock = NSLock()
    private let go = DispatchSemaphore(value: 0)
    private var inside = false, cameBack = false
    var entered: Bool { lock.withLock { inside } }
    var returned: Bool { lock.withLock { cameBack } }
    func release() { go.signal() }
    func start(_ done: @escaping @Sendable (Result<String, Error>) -> Void) -> any SystemRun {
        lock.withLock { inside = true }
        changed()
        go.wait()
        lock.withLock { cameBack = true }
        changed()
        return run
    }
}

/// A run whose `cancel` waits until the test lets it go.
nonisolated final class SlowCancel: SystemRun, @unchecked Sendable {
    private let lock = NSLock()
    private let go = DispatchSemaphore(value: 0)
    private var was = (cancelled: false, cameBack: false, destroyed: false)
    var cancelled: Bool { lock.withLock { was.cancelled } }
    var cameBack: Bool { lock.withLock { was.cameBack } }
    var destroyed: Bool { lock.withLock { was.destroyed } }
    func release() { go.signal() }
    func cancel() {
        lock.withLock { was.cancelled = true }
        changed()
        go.wait()
        lock.withLock { was.cameBack = true }
        changed()
    }
    func destroy() {
        lock.withLock { was.destroyed = true }
        changed()
    }
}

/// The cases of WhoHearsTest and EarFilesTest on Android, and what differs on an iPhone.
@Suite struct EarTests {
    // MARK: Who listens

    @Test func theServerKeepsItsEarsAndThePhoneHearsWhatItCannot() {
        func who(_ server: Bool, _ phone: Bool, chosen: Bool = false, down: Bool = false) -> [Who] { Who.hears(server: server, phone: phone, chosen: chosen, down: down) }
        #expect(who(true, true) == [.server, .phone] && who(true, false) == [.server] && who(false, true) == [.phone] && who(false, false).isEmpty)
        #expect(who(true, true, chosen: true) == [.phone] && who(true, false, chosen: true) == [.server], "whoever chose the iPhone keeps the voice there")
        #expect(who(true, true, down: true) == [.phone] && who(true, false, down: true) == [.server])
    }
    @Test func theSystemRecognizerHearsWhereParakeetDoesNotFit() {
        func who(_ server: Bool, phone: Bool = false, fits: Bool, system: Bool, chosen: Bool = false, down: Bool = false) -> [Who] {
            Who.hears(server: server, phone: phone, fits: fits, system: system, chosen: chosen, down: down)
        }
        // Parakeet fits: it is used, and the system recognizer is never added.
        #expect(who(true, phone: true, fits: true, system: true) == [.server, .phone] && who(false, phone: true, fits: true, system: true) == [.phone])
        #expect(who(false, fits: true, system: true).isEmpty, "Parakeet fits but is not loaded")
        // Parakeet does not fit: the system recognizer steps in, also before any server model.
        #expect(who(true, fits: false, system: true) == [.server, .system] && who(false, fits: false, system: true) == [.system])
        #expect(who(true, fits: false, system: false) == [.server] && who(false, fits: false, system: false).isEmpty)
        #expect(who(true, fits: false, system: true, down: true) == [.system] && who(true, fits: false, system: true, chosen: true) == [.system])
        #expect(who(false, phone: true, fits: true, system: true, chosen: true) == [.phone], "a phone that fits Parakeet still uses it")
    }
    @MainActor @Test func thePhoneHearsTheSameRecordingWhenTheServerFails() async throws {
        let busy = ServerError.refused(503, "busy")
        var told: [ServerError?] = []
        #expect(try await Who.first([.server, .phone], fell: { told.append($0 as? ServerError) }) { if $0 == .server { throw busy }; return "phone" } == "phone" && told == [busy])
        told = []
        #expect(try await Who.first([.server, .phone], fell: { told.append($0 as? ServerError) }) { $0 == .server ? "" : "phone" } == "" && told.isEmpty, "nothing said is an answer")
        await #expect(throws: busy, "the first fault is told") { try await Who.first([.server, .phone], fell: { _ in }) { if $0 == .server { throw busy }; throw EarFault(text: "x") } }
        await #expect(throws: CancellationError.self) { try await Who.first([.server, .phone], fell: { _ in }) { if $0 == .server { throw CancellationError() }; return "phone" } }
    }
    @Test func liveIsThereWhenThePhoneCanLearnToHear() {
        func caps(_ ear: EarCan, hear: Bool = false, system: Bool = false) -> Caps { var c = Caps(hear: hear, speak: false); c.phone = true; c.ear = ear; c.system = system; return c }
        #expect(caps(.load).live && caps(.load).earToLoad && caps(.hear).live && !caps(.hear).earToLoad && !caps(.no).live && !caps(.load, hear: true).earToLoad)
        #expect(caps(.no, system: true).live && !caps(.no, system: true).earToLoad && !caps(.no, system: false).live, "the system recognizer makes Live show without a download")
    }
    /// The cases of `voice-page.json`, which the Android app runs too.
    @Test func voiceInSettingsFollowsTheSharedCases() throws {
        let cases = try #require(vectors("voice-page")["cases"]?.items)
        #expect(cases.count >= 11)
        for c in cases {
            func yes(_ k: String) throws -> Bool { try #require(c[k]?.flag, "\(k)") }
            let name = try #require(c["name"]?.text), server = try #require(c["server"]?.items).compactMap(\.text), loaded = try yes("loaded")
            var caps = loaded ? Caps(hear: server.contains("listen"), speak: server.contains("speak")) : Caps.of(nil, chatModel: "")
            caps.voiceKnown = loaded; caps.phone = try yes("phoneSpeaks"); caps.system = try yes("recognizer")
            caps.ear = switch c["ear"]?.text { case "hear": .hear; case "load": .load; default: .no }
            let page = try yes("page"), speaks = try yes("speaks"), listens = try yes("listens")
            #expect(caps.voicePage == page && caps.aloud == speaks && caps.listens == listens, Comment(rawValue: name))
        }
    }
    @Test func liveSaysWhoDoesWhat() {
        #expect(Who.live(hears: .server, speaks: .server) == nil && Who.live(hears: .phone, speaks: .phone) == "This iPhone listens and speaks. Your server answers.")
        #expect(Who.live(hears: .phone, speaks: .server) == "This iPhone listens. Your server answers and speaks." && Who.live(hears: .server, speaks: .phone) == "Your server listens and answers. This iPhone speaks.")
        #expect(Who.live(hears: .system, speaks: .phone, anytime: true) == nil && Who.live(hears: .server, speaks: .phone, anytime: true) == nil)
        #expect(Who.live(hears: .system, speaks: .server) == "Your phone's speech recognition (Apple) listens. Your server answers and speaks.")
        #expect(Who.live(hears: .system, speaks: .phone) == "Your phone's speech recognition (Apple) listens. This iPhone speaks. Your server answers.")
    }
    @Test func aRecognizerThatHangsIsCancelledDestroyedAndTold() async throws {
        let run = HangRun()
        await #expect(throws: EarFault(text: SystemEar.didNotHear)) {
            _ = try await done("the limit") { try await SystemEar.bounded(limit: 0.05) { _ in run } }
        }
        #expect(run.cancelled && run.destroyed, "the answer comes while the recognizer still hangs")
    }
    @Test nonisolated func aStartThatHangsIsBoundedAndItsLateRunIsCancelledDestroyed() async throws {
        let gate = HeldStart()
        defer { gate.release() }
        let task = Task { () -> String in
            do { return try await SystemEar.bounded(limit: 0.05) { done in gate.start(done) } }
            catch is CancellationError { return "cancelled" }
            catch { return error.told("other") }
        }
        try await until { gate.entered }
        let answer = try await done("the limit while start hangs") { await task.value }
        #expect(answer == SystemEar.didNotHear, "the answer comes while start still hangs")
        #expect(!gate.returned && !gate.run.cancelled && !gate.run.destroyed, "start has not given the run back yet")
        gate.release()
        try await until { gate.returned && gate.run.cancelled && gate.run.destroyed }
    }
    /// Which recognizer to use is asked of iOS first, and that can hang too.
    @Test nonisolated func aQuestionToIOSThatHangsIsBoundedAndStartsNothingLater() async throws {
        let (go, letGo) = AsyncStream<Void>.makeStream(), started = Mutex(0), back = Mutex(false)
        defer { letGo.finish() }
        let start: SystemEar.Start = { _ in started.withLock { $0 += 1 }; return HeldRun() }
        let answer = try await done("the limit while the question hangs") {
            do {
                return try await SystemEar.asked(limit: 0.05, { await Task { for await _ in go { break } }.value; back.withLock { $0 = true }; changed(); return true }, yes: start, no: start)
            } catch { return error.told("other") }
        }
        #expect(answer == SystemEar.didNotHear && !back.withLock { $0 }, "the answer comes while the question still hangs")
        letGo.finish()
        try await until { back.withLock { $0 } }
        #expect(started.withLock { $0 } == 0, "nothing starts for a question that nobody waits for")
    }
    @Test nonisolated func theAnswerOfIOSPicksTheRecognizer() async throws {
        for yes in [true, false] {
            let text = try await SystemEar.asked(limit: 20, { yes }, yes: { $0(.success("new")); return HeldRun() }, no: { $0(.success("old")); return HeldRun() })
            #expect(text == (yes ? "new" : "old"))
        }
    }
    @Test nonisolated func aStopWhileStartHangsEndsTheWaitAndCancelsItsLateRun() async throws {
        let gate = HeldStart()
        defer { gate.release() }
        let task = Task { () -> String in
            do { return try await SystemEar.bounded(limit: 60) { done in gate.start(done) } }
            catch is CancellationError { return "cancelled" }
            catch { return error.told("other") }
        }
        try await until { gate.entered }
        task.cancel()
        let answer = try await done("the stop while start hangs") { await task.value }
        #expect(answer == "cancelled", "a stop ends the wait while start still hangs")
        #expect(!gate.returned && !gate.run.cancelled && !gate.run.destroyed)
        gate.release()
        try await until { gate.returned && gate.run.cancelled && gate.run.destroyed }
    }
    @Test nonisolated func aStopEndsTheWaitBeforeAHangingCancelReturns() async throws {
        let run = SlowCancel()
        defer { run.release() }
        let entered = Mutex(false)
        let task = Task { () -> String in
            do { return try await SystemEar.bounded(limit: 60) { _ in entered.withLock { $0 = true }; changed(); return run } }
            catch is CancellationError { return "cancelled" }
            catch { return error.told("other") }
        }
        try await until { entered.withLock { $0 } }
        await Task.yield()
        let stopped = Task.detached { task.cancel() }
        let answer = try await done("the stop with a hanging cancel") { await task.value }
        #expect(answer == "cancelled", "the stop ends the wait while cancel hangs")
        try await until { run.cancelled && !run.cameBack }
        #expect(!run.destroyed, "the caller ends before cancel is over")
        run.release()
        await stopped.value
        try await until { run.cameBack && run.destroyed }
    }
    @Test func anAnswerIsReturnedAndTheRecognizerIsDestroyed() async throws {
        let run = HangRun()
        let text = try await SystemEar.bounded(limit: 1) { done in done(.success("The words")); return run }
        #expect(text == "The words" && run.destroyed && !run.cancelled)
    }
    @Test func anIPhoneThatIsTooSmallIsToldWhy() { #expect(EarFit.why(memory: 5_900_000_000) == nil && EarFit.why(memory: 3_900_000_000) == EarFit.memory) }

    // MARK: The recording

    @Test func aLongRecordingIsCutWhereItIsQuiet() {
        let rate = EarCut.rate
        #expect(EarCut.parts([Int16](repeating: 900, count: 10 * rate)) == [0..<10 * rate] && EarCut.parts([]).isEmpty)
        let long = (0..<70 * rate).map { i -> Int16 in (22 * rate..<23 * rate).contains(i) || (45 * rate..<46 * rate).contains(i) ? 0 : 5000 }
        let p = EarCut.parts(long)
        #expect(p.first?.lowerBound == 0 && p.last?.upperBound == long.count && zip(p, p.dropFirst()).allSatisfy { $0.upperBound == $1.lowerBound } && p.allSatisfy { $0.count <= EarCut.most })
        #expect((22 * rate..<23 * rate).contains(p[0].upperBound) && (45 * rate..<46 * rate).contains(p[1].upperBound))
    }
    @Test func noiseThatBecomesAHesitationIsNothingSaid() {
        for t in ["Uh", "Um.", " uh, um ", "Äh...", ""] { #expect(EarWords.said(t) == "") }
        for t in ["Uh, set a timer.", "Ja.", "Mhm.", "Um acht Uhr", "No"] { #expect(EarWords.said(t) == t) }
    }
    @Test func theLimitGrowsWithTheRecording() { #expect(EarLimits.hear(60 * EarCut.rate) == EarLimits.hear(0) + 60 && EarLimits.hear(5 * EarCut.rate) <= 15) }

    // MARK: The files

    private static let one = Data((0..<200_000).map { UInt8(truncatingIfNeeded: $0 * 7) }), two = Data((0..<5_000).map { UInt8(truncatingIfNeeded: $0) })
    private var one: Data { Self.one }
    private var two: Data { Self.two }
    private func pin(_ name: String, _ d: Data) -> EarFile { EarFile(name: name, size: Int64(d.count), sha256: EarFiles.hex(SHA256.hash(data: d))) }
    private func files(free: Int64 = .max) throws -> EarFiles {
        let f = EarFiles(dir: .temporaryDirectory.appending(path: UUID().uuidString), files: [pin("one", one), pin("two", two)], most: 60_000, free: { free })
        return f
    }
    private func came(_ p: EarPart, _ from: Data? = nil) throws -> URL {
        let u = URL.temporaryDirectory.appending(path: UUID().uuidString)
        try (from ?? (p.file.name == "one" ? one : two))[Int(p.at)..<Int(p.at + p.size)].write(to: u)
        return u
    }
    private func names(_ f: EarFiles) throws -> Set<String> { try Set(FileManager.default.contentsOfDirectory(atPath: f.dir.path())) }

    @Test func thePartsBecomeTheFilesInAnyOrder() throws {
        let f = try files(); try f.prepare()
        #expect(f.missing().map(\.mark) == ["one|0", "one|60000", "one|120000", "one|180000", "two|0"] && f.missing().map(\.whole) == [false, false, false, false, true])
        for k in ["one|60000", "two|0", "one|0", "one|180000"] { try f.take(came(f.part(k)!), f.part(k)!) }
        #expect(f.have() == 145_000 && f.missing().map(\.mark) == ["one|120000"] && !f.here)
        try f.take(came(f.part("one|120000")!), f.part("one|120000")!); try f.check()
        #expect(f.here && f.have() == f.bytes)
        #expect(try Data(contentsOf: f.dir.appending(path: "one")) == one && names(f) == ["one", "two"], "no leftovers")
        #expect(try f.dir.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup == true)
    }
    @Test func aPartThatWasCutOffByTheEndOfTheAppIsWrittenAgain() throws {
        let f = try files(); try f.prepare()
        try one.prefix(100_000).write(to: f.dir.appending(path: "one.part"))
        #expect(f.have() == 60_000)
        for p in f.missing() { try f.take(came(p), p) }
        try f.check(); #expect(try Data(contentsOf: f.dir.appending(path: "one")) == one)
    }
    @Test func anotherFileThanThePinnedOneIsThrownAway() throws {
        let f = try files(); try f.prepare()
        var bad = one; bad[9] += 1
        for p in f.missing() { try f.take(came(p, p.file.name == "one" ? bad : two), p) }
        #expect(throws: EarFiles.changed) { try f.check() }
        #expect(try !names(f).contains { $0.hasPrefix("one") } && !f.here)
    }
    @Test func withoutRoomNothingIsFetched() throws {
        let f = try files(free: 100_000_000)
        #expect { try f.prepare() } throws: { ($0 as? EarFault)?.text.contains("This iPhone has 100 MB.") == true }
    }
    @Test func deleteTakesThePartsToo() throws {
        let f = try files(); try f.prepare(); try f.take(came(f.missing()[1]), f.missing()[1]); f.delete()
        #expect(f.have() == 0 && !FileManager.default.fileExists(atPath: f.dir.path()))
    }
    @Test func thePinnedModelIsWhole() {
        let m = EarModel.parakeet
        #expect(m.bytes == 671_607_391 && m.files.allSatisfy { $0.sha256.count == 64 } && megabytes(m.bytes) == "672 MB" && m.base.contains(/\/resolve\/[0-9a-f]{40}\/$/))
    }

    // MARK: The download and the model

    private nonisolated final class FakeBox: @unchecked Sendable {
        /// How many were made and how many are gone. They go on the queues of their runs, two of them at the same time.
        private let counts = Mutex((made: 0, gone: 0))
        var made: Int { counts.withLock { $0.made } }
        var gone: Int { counts.withLock { $0.gone } }
        /// The second one hangs until this is signalled, as C code that is stuck.
        let free = DispatchSemaphore(value: 0)
        func next() -> Bool { counts.withLock { $0.made += 1; return $0.made == 2 } }
        func drop() { counts.withLock { $0.gone += 1 }; changed() }
    }
    private nonisolated final class Fake: EarEngine, @unchecked Sendable {
        let box: FakeBox
        let hangs: Bool
        init(_ box: FakeBox) { self.box = box; hangs = box.next() }
        deinit { box.drop() }
        func hear(_ pcm: [Int16]) -> String { if hangs { box.free.wait() }; return "\(pcm.count) samples" }
    }
    @MainActor private func ear(_ s: StandIn, _ dir: URL = .temporaryDirectory.appending(path: UUID().uuidString), _ defaults: UserDefaults, box: FakeBox = FakeBox(), start: (@Sendable (URL) throws -> any EarEngine)? = nil) -> PhoneEar {
        let e = PhoneEar()
        e.pause = 0.05
        e.attach(dir, model: EarModel(base: s.url + "/m/", files: [pin("one", one), pin("two", two)], start: start ?? { _ in Fake(box) }), defaults: defaults, memory: 8_000_000_000, part: 60_000) { .ephemeral }
        return e
    }
    /// Sends the parts that are asked for.
    private func serve(_ s: StandIn) {
        for (name, d) in [("one", Self.one), ("two", Self.two)] {
            s.on("/m/\(name)") { r in
                guard let range = r.headers["range"]?.dropFirst(6).split(separator: "-").compactMap({ Int($0) }) else { return StandIn.Reply(type: "application/octet-stream", pieces: [d]) }
                return StandIn.Reply(code: 206, type: "application/octet-stream", pieces: [Data(d[range[0]...range[1]])])
            }
        }
    }

    @MainActor @Test func theDownloadGoesOnWhereItStoppedAndAHangDoesNotStay() async throws {
        let box = FakeBox()
        var freed = false
        defer { if !freed { box.free.signal() } }
        let dir = URL.temporaryDirectory.appending(path: UUID().uuidString), d = UserDefaults(suiteName: UUID().uuidString)!
        do {
            let s = try StandIn()
            serve(s)
            s.on("/m/two") { _ in .json(503, "") }
            let e = ear(s, dir, d, box: box)
            #expect(e.at == .none && e.can == .load && s.requests.isEmpty, "nothing without a tap")
            e.load(mobile: true)
            try await until { e.done == 200_000 }
            e.stop(); #expect(e.at == .none && e.done == 200_000)
            // The app starts again, when the last try of the first one is over.
            await e.settled()
        }
        let s2 = try StandIn()
        serve(s2)
        let again = ear(s2, dir, d, box: box)
        #expect(again.done == 200_000)
        again.load(mobile: true); try await until { again.at == .ready }
        #expect(again.ready && s2.paths == ["/m/two"] && box.made == 1, "only what was missing")
        #expect(ear(s2, dir, d, box: box).ready, "also after a start")

        let wav = Wave.wav(Data(count: 3_200), rate: Wave.rate)
        again.limit = { _ in 0.3 }
        await #expect(throws: EarFault(text: PhoneEar.slow)) { try await again.hear(wav) }
        again.limit = { _ in 10 }
        #expect(try await again.hear(wav) == "1600 samples" && box.made == 3, "a fresh one, while the other still hangs")
        // The ear takes a notice of iOS at once, where it is posted.
        func post(_ n: Notification.Name) { NotificationCenter.default.post(name: n, object: nil) }
        again.hold(true); post(UIApplication.didEnterBackgroundNotification)
        #expect(try await again.hear(wav) == "1600 samples" && box.made == 3, "Live goes on with the screen off")
        post(UIApplication.didReceiveMemoryWarningNotification)
        #expect(try await again.hear(wav) == "1600 samples" && box.made == 4, "it goes when iOS says that memory is short, and comes back with the next words")
        freed = true; box.free.signal()
        again.hold(false); try await until { box.gone == 4 }
        #expect(box.gone == 4, "all the memory comes back")
        again.delete(); #expect(again.at == .none && again.done == 0 && !FileManager.default.fileExists(atPath: dir.path()))
    }
    @MainActor @Test func aModelThatDoesNotStartIsNotOffered() async throws {
        let s = try StandIn(), d = UserDefaults(suiteName: UUID().uuidString)!, dir = URL.temporaryDirectory.appending(path: UUID().uuidString)
        serve(s)
        let e = ear(s, dir, d) { _ in throw EarFault(text: "No.") }
        e.load(mobile: true); try await until { e.at == .broken }
        #expect(e.at == .broken && e.note == "No." && !ear(s, dir, d).ready)
        d.set(true, forKey: "earTrying")
        let next = ear(s, dir, d)
        #expect(next.at == .broken && next.note == PhoneEar.ended, "the app was ended by it, so it is not tried again without a tap")
    }
    @MainActor @Test func aWholeDownloadThatCannotStartOffersDeleteNotAnotherDownload() {
        #expect(PhoneEar.next(.broken, done: 600, bytes: 600, note: "No.") == .delete)
        #expect(PhoneEar.next(.broken, done: 600, bytes: 600, note: PhoneEar.ended) == .start, "the app was ended while it started, so it may start again")
        #expect(PhoneEar.next(.broken, done: 200, bytes: 600, note: "No.") == .download)
        #expect(PhoneEar.next(.none, done: 600, bytes: 600, note: "") == .start)
        #expect(PhoneEar.next(.none, done: 0, bytes: 600, note: "") == .download)
    }
    @MainActor @Test func withoutWiFiItWaitsUnlessMobileDataIsAllowed() async throws {
        let s = try StandIn(); s.hold("/m/one"); s.hold("/m/two")
        defer { s.release("/m/one"); s.release("/m/two") }
        let e = ear(s, .temporaryDirectory.appending(path: UUID().uuidString), UserDefaults(suiteName: UUID().uuidString)!)
        e.path(online: true, metered: true); e.load(mobile: false); #expect(e.at == .waiting)
        e.load(mobile: true); #expect(e.at == .loading)
        e.path(online: false, metered: false); #expect(e.at == .waiting)
        e.stop()
        await e.settled()
    }
    @MainActor @Test func theVoiceStaysHereWhenThePhoneWasChosen() async throws {
        let s = try StandIn(), (a, _) = try saved(s)
        serve(s)
        a.ear.attach(.temporaryDirectory.appending(path: UUID().uuidString), model: EarModel(base: s.url + "/m/", files: [pin("two", two)]) { _ in Still() }, defaults: UserDefaults(suiteName: UUID().uuidString)!, memory: 8_000_000_000) { .ephemeral }
        a.ear.load(mobile: true); try await until { a.ear.ready }
        let wav = Wave.wav(Data(count: 3_200), rate: Wave.rate)
        s.on("/v1/audio/transcriptions") { _ in .json(503, "{}") }
        var told = 0
        #expect(try await a.hear(wav) { told += 1 } == "here" && told == 1)
        a.settings.phoneHears = true
        let before = s.paths.count { $0 == "/v1/audio/transcriptions" }
        #expect(try await a.hear(wav) { told += 1 } == "here" && told == 1 && s.paths.count { $0 == "/v1/audio/transcriptions" } == before)
    }
    @Test func theLanguageHintUsesTheSettingOrLocaleAndNeverGuessesEnglish() {
        #expect(Who.language("de", phone: "en-US") == "de")
        #expect(Who.language(" FR-ca ", phone: "de-DE") == "fr")
        #expect(Who.language("zh-Hant-TW", phone: "en-US") == "zh")
        #expect(Who.language("", phone: "de-AT") == "de")
        #expect(Who.language("   ", phone: "en-GB") == "en")
        #expect(Who.language("DE_CH", phone: "en-US") == "de")
        #expect(Who.language("iw-IL", phone: "en-US") == "he")
        #expect(Who.language("in-ID", phone: "en-US") == "id")
        #expect(Who.language("ji", phone: "en-US") == "yi")
        #expect(Who.language("", phone: nil) == nil && Who.language("", phone: "") == nil)
        for bad in ["und", "zxx", "mul", "xx", "123", "e"] { #expect(Who.language(bad, phone: "en-US") == nil, "\(bad)") }
    }
    @MainActor @Test func serverTranscriptionSendsLanguageOnlyWhenKnown() async throws {
        let s = try StandIn(), (a, _) = try saved(s)
        let wav = Wave.wav(Data(count: 3_200), rate: Wave.rate)
        func lastBody() throws -> String { try #require(s.requests.last { $0.path == "/v1/audio/transcriptions" }).body }
        a.settings.language = "de-AT"
        #expect(try await a.hear(wav) {} == "How long is the platform?")
        #expect(try lastBody().contains("name=\"language\"\r\n\r\nde\r\n"))
        a.settings.language = "en"
        #expect(try await a.hear(wav) {} == "How long is the platform?")
        #expect(try lastBody().contains("name=\"language\"\r\n\r\nen\r\n"))
        let server = a.client(.hear)
        #expect(try await server.transcribe(wav: wav, model: "transcribe", language: "FR_be") == "How long is the platform?")
        #expect(try lastBody().contains("name=\"language\"\r\n\r\nfr\r\n"))
        for blank: String? in [nil, "", "und", "xx"] {
            #expect(try await server.transcribe(wav: wav, model: "transcribe", language: blank) == "How long is the platform?")
            #expect(try !lastBody().contains("name=\"language\""))
        }
    }
    @MainActor @Test func aFailedPartIsNotAskedTwiceAndStalledTasksDoNotHang() async throws {
        let s = try StandIn()
        serve(s)
        s.hold("/m/one")
        defer { s.release("/m/one") }
        let dir = URL.temporaryDirectory.appending(path: UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: dir) }
        let f = EarFiles(dir: dir, files: [pin("one", one)], most: 200_000)
        try f.prepare()

        let parts = Count()
        let line = EarLine(f, base: s.url + "/m/", .ephemeral) { news in
            if case .part = news { parts.add(); changed() }
        }
        defer { line.invalidate() }
        await line.ask(mobile: true, fresh: false, all: false)
        try await until { s.waiting("/m/one") == 1 }
        await line.ask(f.missing()[0], mobile: true, after: 0)
        s.release("/m/one")
        try await until { parts.n == 1 }
        #expect(s.paths == ["/m/one"])

        let stuck = Stuck()
        let hung = EarLine(f, base: s.url + "/m/", .ephemeral, timeout: .milliseconds(250), allTasks: { await stuck.here(); return [] }) { _ in }
        defer { hung.invalidate(); stuck.free() }
        try await done("stalled ear tasks") {
            await hung.ask(mobile: true, fresh: false, all: false)
            await hung.stop()
        }
    }
    private nonisolated final class Still: EarEngine { func hear(_ pcm: [Int16]) -> String { "here" } }
}
