import Network
import UIKit

/// It did not answer in time.
nonisolated struct EarSlow: Error {}

/// One model on a queue of its own. Nothing can stop C code that hangs, so whoever waits is let go after a time, and the model goes with
/// its thread when that ever comes back.
nonisolated final class EarRun: @unchecked Sendable {
    private let queue = DispatchQueue(label: "is.roundhouse.caboose.ear", qos: .userInitiated)
    /// Only on `queue`.
    private var engine: (any EarEngine)?

    func start(_ limit: Double, _ make: @escaping @Sendable () throws -> any EarEngine) async throws { try await ask(limit) { self.engine = try make() } }
    func hear(_ pcm: [Int16], _ limit: Double) async throws -> String { try await ask(limit) { guard let e = self.engine else { throw EarSlow() }; return try e.hear(pcm) } }
    func end() { queue.async { self.engine = nil } }

    private func ask<T: Sendable>(_ limit: Double, _ work: @escaping @Sendable () throws -> T) async throws -> T {
        let once = Once<T>()
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { c in
                once.wait(c)
                queue.async { if !once.over { once.give(Result(catching: work)) } }
                DispatchQueue.global().asyncAfter(deadline: .now() + limit) { once.give(.failure(EarSlow())) }
            }
        } onCancel: { once.give(.failure(CancellationError())) }
    }
    /// Takes the first of several answers.
    private final class Once<T: Sendable>: @unchecked Sendable {
        private let lock = NSLock()
        private var waiting: CheckedContinuation<T, Error>?, early: Result<T, Error>?
        private var done = false
        var over: Bool { lock.withLock { done } }
        func wait(_ c: CheckedContinuation<T, Error>) {
            let r = lock.withLock { if early == nil { waiting = c }; return early }
            if let r { c.resume(with: r) }
        }
        func give(_ r: Result<T, Error>) {
            let c: CheckedContinuation<T, Error>? = lock.withLock {
                guard !done else { return nil }
                done = true
                if waiting == nil { early = r }
                defer { waiting = nil }
                return waiting
            }
            c?.resume(with: r)
        }
    }
}

/// The hearing of the iPhone: its download, and the words of a recording. The rules of `PhoneEar` on Android, without a process of its own,
/// which iOS does not give to an app.
@Observable final class PhoneEar {
    enum At { case unfit, none, waiting, loading, checking, ready, broken }
    private(set) var at = At.unfit
    /// How many bytes are here.
    private(set) var done: Int64 = 0
    /// Why it stopped or cannot be.
    private(set) var note = ""
    private(set) var metered = false
    /// Whether `attach` has looked at this iPhone's memory yet. Until then `fits` says nothing.
    private(set) var attached = false
    private var online = true

    var ready: Bool { at == .ready }
    var fits: Bool { at != .unfit }
    var can: EarCan { switch at { case .unfit: .no; case .ready: .hear; default: .load } }
    var bytes: Int64 { model.bytes }

    nonisolated static let failed = "This iPhone could not listen. Delete the download in Settings, under Who listens, and download it again."
    nonisolated static let slow = "This iPhone took too long to make out the words. Say it again."
    nonisolated static let ended = "Caboose ended while the model started. Try it again."

    @ObservationIgnored private var model = EarModel.parakeet
    @ObservationIgnored private var files: EarFiles!
    @ObservationIgnored private var defaults = UserDefaults.standard
    @ObservationIgnored private var config: () -> URLSessionConfiguration = { .default }
    @ObservationIgnored nonisolated(unsafe) private var line: EarLine?
    @ObservationIgnored private var tries: [String: Int] = [:]
    @ObservationIgnored private var work: Task<Void, Never>?
    /// What is asked of `line` comes one after the other, so that a Stop does not end what a later tap began.
    @ObservationIgnored private var last: Task<Void, Never>?
    @ObservationIgnored private let paths = NWPathMonitor()
    @ObservationIgnored nonisolated(unsafe) private var heard: [any NSObjectProtocol] = []
    /// For a test that does not want to wait.
    @ObservationIgnored var pause = 10.0
    @ObservationIgnored var limit: (Int) -> Double = EarLimits.hear

    @ObservationIgnored private var run: (made: EarRun, start: Task<Void, Error>)?
    @ObservationIgnored private var busy = 0
    /// Live is on and the next words may come at any time.
    @ObservationIgnored private var held = false
    /// It goes as soon as the sentence is made out.
    @ObservationIgnored private var short = false

    /// Set from the tap until it is there: whether mobile data may be used.
    private static let wanted = "earMobile"
    /// The model has started on this iPhone once.
    private static let proved = "earProved"
    /// Set while it starts for the first time. Without it an app that iOS ends for its memory would try again at each start.
    private static let trying = "earTrying"
    private var mobile: Bool? { defaults.object(forKey: Self.wanted) as? Bool }

    /// Once, before anything else. Until then the iPhone cannot listen.
    func attach(_ dir: URL, model: EarModel = .parakeet, defaults: UserDefaults = .standard, memory: UInt64 = ProcessInfo.processInfo.physicalMemory, part: Int64 = 8_000_000, forceUnfit: Bool = false, _ config: @escaping () -> URLSessionConfiguration) {
        self.model = model; self.defaults = defaults; self.config = config
        attached = true
        files = EarFiles(dir: dir, files: model.files, most: part)
        if forceUnfit { note = EarFit.memory; return }
        if let no = EarFit.why(memory: memory) { note = no; return }
        paths.pathUpdateHandler = { p in Task { @MainActor [weak self] in self?.path(online: p.status == .satisfied, metered: p.isExpensive) } }
        paths.start(queue: .main)
        for (name, then) in [(UIApplication.didReceiveMemoryWarningNotification, { [weak self] in self?.spare() }), (UIApplication.didEnterBackgroundNotification, { [weak self] in if self?.held == false { self?.spare() } }),
            // Nobody is there later to ask for the rest. iOS takes its time with what is asked for after that.
            (UIApplication.willResignActiveNotification, { [weak self] in self?.more(all: true) })] as [(Notification.Name, () -> Void)] {
            // At once where iOS posts it, on the main thread: the memory goes before iOS looks again.
            heard.append(NotificationCenter.default.addObserver(forName: name, object: nil, queue: nil) { _ in MainActor.assumeIsolated(then) })
        }
        if defaults.bool(forKey: Self.trying) { settle(.broken, Self.ended) }
        else if mobile != nil { go(fresh: false) }
        else { settle(files.here && defaults.bool(forKey: Self.proved) ? .ready : .none) }
    }
    deinit { paths.cancel(); heard.forEach(NotificationCenter.default.removeObserver); line?.invalidate() }

    // MARK: The download

    func path(online: Bool, metered: Bool) {
        self.online = online; self.metered = metered
        if at == .waiting || at == .loading { at = blocked ? .waiting : .loading }
    }
    private var blocked: Bool { !online || metered && mobile != true }

    /// Only after a tap on a button that states the size.
    func load(mobile: Bool) {
        defaults.set(mobile, forKey: Self.wanted); note = ""; tries = [:]
        go(fresh: true)
    }
    private func go(fresh: Bool) {
        do { try files.prepare() } catch { return settle(.broken, error.told(Self.failed)) }
        done = files.have()
        if files.missing().isEmpty { return finish() }
        at = blocked ? .waiting : .loading
        line = line ?? EarLine(files, base: model.base, config()) { n in Task { @MainActor [weak self] in self?.heard(n) } }
        more(fresh: fresh)
    }
    private func more(fresh: Bool = false, all: Bool = false) {
        guard let line else { return }
        then { if let mobile = self.mobile { await line.ask(mobile: mobile, fresh: fresh, all: all) } }
    }
    private func then(_ next: @escaping () async -> Void) { last = Task { [last] in await last?.value; await next() } }
    /// Until all that was asked of the download is done, a stop too.
    func settled() async { await last?.value }
    /// Ends the download and keeps what is here for another time.
    func stop() {
        work?.cancel(); settle(.none)
        if let line { then { await line.stop() } }
    }
    func delete() {
        stop(); close(); files.delete()
        defaults.removeObject(forKey: Self.proved)
        done = 0
    }
    private func settle(_ now: At, _ why: String = "") {
        for k in [Self.wanted, Self.trying] { defaults.removeObject(forKey: k) }
        done = files.have(); at = now; note = why
    }
    private func heard(_ n: EarLine.News) {
        guard let mobile, at == .waiting || at == .loading else { return }
        switch n {
        case .come(let n): done = min(max(done, n), bytes); if !blocked { at = .loading }
        // A part that is kept counts at once, also when the bytes on their way were last told long before.
        case .part: done = max(done, files.have()); if files.missing().isEmpty { finish() } else { more() }
        case .again(let p):
            at = .waiting
            tries[p.mark, default: 0] += 1
            let wait = min(pause * Double(tries[p.mark]!), 300)
            if let line { then { if let mobile = self.mobile { await line.ask(p, mobile: mobile, after: wait) } } }
        case .fault(let f):
            stop(); settle(.broken, f.text)
        }
    }
    /// It counts once the model has started on this iPhone.
    private func finish() {
        at = .checking; done = bytes
        let files = files!
        work?.cancel()
        work = Task {
            do {
                try await Task.detached { try files.check() }.value
                guard !Task.isCancelled else { return }
                defaults.set(true, forKey: Self.trying)
                try await open()
                guard !Task.isCancelled else { return }
                defaults.set(true, forKey: Self.proved)
                if !held { close() }
                settle(.ready)
            } catch { if !Task.isCancelled { settle(.broken, (error as? EarFault)?.text ?? Self.failed) } }
        }
    }

    // MARK: Hearing

    /// Starts the model while the person still speaks, so that the words come soon after.
    private func warm() { if ready { Task { try? await open() } } }
    /// From the start of Live to its end, also with the screen off. The memory is given back with the end. `first` when nobody is asked before the iPhone.
    func hold(_ on: Bool, first: Bool = true) { held = on; if !on { close() } else if first { warm() } }

    /// The words of a WAV recording made by the app. Empty when nothing was said.
    func hear(_ wav: Data) async throws -> String {
        let pcm = wav.dropFirst(44).withUnsafeBytes { raw in (0..<raw.count / 2).map { Int16(littleEndian: raw.loadUnaligned(fromByteOffset: $0 * 2, as: Int16.self)) } }
        guard !pcm.isEmpty else { return "" }
        busy += 1; defer { busy -= 1; if busy == 0, short { close() } }
        let r = try await open()
        do { return try await r.hear(pcm, limit(pcm.count)) } catch {
            if !(error is CancellationError) { drop(r) }
            throw error is EarSlow ? EarFault(text: Self.slow) : error
        }
    }
    @discardableResult private func open() async throws -> EarRun {
        if let run { try await run.start.value; return run.made }
        let r = EarRun(), dir = files.dir, make = model.start
        let start = Task { try await r.start(EarLimits.load) { try make(dir) } }
        run = (r, start)
        busy += 1; defer { busy -= 1 }
        do { try await start.value } catch { drop(r); throw error is EarSlow ? EarFault(text: Self.slow) : error }
        return r
    }
    /// The next words get a new one, also when this one never ends.
    private func drop(_ r: EarRun) { if run?.made === r { run = nil }; r.end() }
    private func close() { short = false; if let r = run?.made { drop(r) } }
    /// Memory is short, or Caboose is left without Live. Never in the middle of a sentence, and the next one starts it again.
    private func spare() { if busy == 0 { close() } else { short = true } }
}
