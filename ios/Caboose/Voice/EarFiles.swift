import CryptoKit
import Foundation
import Hearing

/// Why the iPhone cannot listen, in words for a person. Trying the same again would not help.
nonisolated struct EarFault: Told, Equatable {
    var text: String
    var errorDescription: String? { text }
}

nonisolated struct EarFile: Equatable, Sendable { let name: String, size: Int64, sha256: String }

/// A model in memory. `hear` takes 16 kHz samples.
nonisolated protocol EarEngine: AnyObject { func hear(_ pcm: [Int16]) throws -> String }

/// What is downloaded, and how it becomes a model.
nonisolated struct EarModel: Sendable {
    let base: String, files: [EarFile]
    let start: @Sendable (URL) throws -> any EarEngine
    var bytes: Int64 { files.reduce(0) { $0 + $1.size } }

    /// Parakeet TDT 0.6B v3 by NVIDIA, CC BY 4.0, in the int8 files of sherpa-onnx. The files are those of `EarModel` on Android. The address
    /// has a fixed version, and a file with another sum is thrown away.
    static let parakeet = EarModel(base: "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/47ae16ffe8296c615b38407145d645adf5f9e8c0/", files: [
        EarFile(name: "tokens.txt", size: 93_939, sha256: "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d"),
        EarFile(name: "joiner.int8.onnx", size: 6_355_277, sha256: "cbd02f3696e9944970111fb439d9c3fd365a80374565f13f2b9c7007d253fc98"),
        EarFile(name: "decoder.int8.onnx", size: 11_845_274, sha256: "0222a86147299d4dee90edf95b6d13827edb42ad8b7c9cf0b2582f030937c0b5"),
        EarFile(name: "encoder.int8.onnx", size: 653_312_901, sha256: "269c3819b33395c9a85b68afa6378d76cb52ccb2f38cb9e657285c23e0a1ebe8"),
    ], start: Parakeet.init)
}

nonisolated func megabytes(_ n: Int64) -> String { "\((n + 500_000) / 1_000_000) MB" }

private nonisolated final class Parakeet: EarEngine {
    private var model: Recogniser?
    /// What it takes, and some to hear with.
    private static let needs = 1_600_000_000
    /// How long a new one waits for the one before it to give its memory back.
    private static let room: TimeInterval = 5
    /// The ones that are in memory, also one that a hang keeps until its thread comes back.
    private static let alive = NSCondition()
    nonisolated(unsafe) private static var count = 0

    init(_ dir: URL) throws {
        // iOS ends an app at its limit without asking. The model before this one may still be on its way out.
        Self.alive.lock()
        let end = Date.now + Self.room
        while !Self.fits, Self.count > 0, Self.alive.wait(until: end) {}
        let fits = Self.fits
        Self.alive.unlock()
        guard fits else { throw EarFault(text: "This iPhone has too little free memory to listen now. Close Caboose, open it again and say it again.") }
        func at(_ name: String) -> String { dir.appending(path: name).path(percentEncoded: false) }
        guard let m = Recogniser(encoder: at("encoder.int8.onnx"), decoder: at("decoder.int8.onnx"), joiner: at("joiner.int8.onnx"), tokens: at("tokens.txt"), threads: min(4, ProcessInfo.processInfo.activeProcessorCount)) else { throw EarFault(text: PhoneEar.failed) }
        model = m
        Self.alive.withLock { Self.count += 1 }
    }
    deinit {
        // The memory goes first, and then the one that waits for it hears of it.
        guard model != nil else { return }
        model = nil
        Self.alive.withLock { Self.count -= 1; Self.alive.broadcast() }
    }
    private static var fits: Bool {
        #if targetEnvironment(simulator)
        true
        #else
        os_proc_available_memory() >= needs
        #endif
    }

    func hear(_ pcm: [Int16]) throws -> String {
        let all = try EarCut.parts(pcm).map { p in
            // Half a second of silence behind it, so that the last word is not left open.
            let sound = pcm[p].map { Float($0) / 32_768 } + [Float](repeating: 0, count: EarCut.rate / 2)
            guard let said = model?.words(sound, rate: EarCut.rate) else { throw EarFault(text: PhoneEar.failed) }
            return said.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        return EarWords.said(all.filter { !$0.isEmpty }.joined(separator: " "))
    }
}

/// A piece of a file that is asked for by itself, so that a download goes on where it stopped, also after iOS ended the app.
nonisolated struct EarPart: Equatable, Sendable {
    let file: EarFile, at: Int64, size: Int64
    var whole: Bool { size == file.size }
    /// For the task, which can outlive the app.
    var mark: String { "\(file.name)|\(at)" }
}

/// The files of a model in `dir`: put together from their parts, checked against their sums and only then given their names. `free` is the
/// room on the iPhone.
nonisolated struct EarFiles: Sendable {
    let dir: URL, files: [EarFile]
    var most: Int64 = 8_000_000
    var free: @Sendable () -> Int64 = { (try? URL.homeDirectory.resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey]))?.volumeAvailableCapacityForImportantUsage ?? .max }

    static let changed = EarFault(text: "The download is not the file Caboose expects, so it was deleted. Try again.")
    private static let unsaved = EarFault(text: "The download could not be saved. Free up space, then try again.")
    private static let spare: Int64 = 300_000_000

    var bytes: Int64 { files.reduce(0) { $0 + $1.size } }
    private func done(_ f: EarFile) -> URL { dir.appending(path: f.name) }
    private func start(_ f: EarFile) -> URL { dir.appending(path: "\(f.name).part") }
    private func piece(_ p: EarPart) -> URL { dir.appending(path: "\(p.file.name).\(p.at)") }
    private func size(_ u: URL) -> Int64 { ((try? FileManager.default.attributesOfItem(atPath: u.path(percentEncoded: false)))?[.size] as? Int64) ?? 0 }
    private func whole(_ f: EarFile) -> Bool { size(done(f)) == f.size }

    func parts(_ f: EarFile) -> [EarPart] { stride(from: 0, to: f.size, by: Int(most)).map { EarPart(file: f, at: $0, size: min(most, f.size - $0)) } }
    func part(_ mark: String?) -> EarPart? { files.lazy.flatMap(parts).first { $0.mark == mark } }
    /// A part whose end was not written any more counts as missing.
    private func has(_ p: EarPart) -> Bool { whole(p.file) || size(start(p.file)) >= p.at + p.size || size(piece(p)) == p.size }
    func missing() -> [EarPart] { files.flatMap { f in parts(f).filter { !has($0) } } }
    var here: Bool { files.allSatisfy(whole) }
    func have() -> Int64 { bytes - missing().reduce(0) { $0 + $1.size } }
    func delete() { try? FileManager.default.removeItem(at: dir) }

    /// Makes the folder, which no backup takes, when there is room for what is missing.
    func prepare() throws {
        let room = free(), needs = bytes - have() + Self.spare
        guard room >= needs else { throw EarFault(text: "Listening needs \(megabytes(needs)) of free space. This iPhone has \(megabytes(room)). Free up space, then try again.") }
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        var d = dir, out = URLResourceValues()
        out.isExcludedFromBackup = true
        guard (try? d.setResourceValues(out)) != nil else { throw Self.unsaved }
    }

    /// Keeps a part that has come, and adds to the start of its file what follows on it. Only one at a time.
    func take(_ came: URL, _ p: EarPart) throws {
        guard size(came) == p.size else { throw Self.changed }
        let fm = FileManager.default
        guard !has(p) else { return }
        do {
            try? fm.removeItem(at: piece(p))
            try fm.moveItem(at: came, to: piece(p))
            let to = start(p.file)
            if !fm.fileExists(atPath: to.path(percentEncoded: false)) { guard fm.createFile(atPath: to.path(percentEncoded: false), contents: nil) else { throw Self.unsaved } }
            let out = try FileHandle(forWritingTo: to)
            defer { try? out.close() }
            for next in parts(p.file) where size(to) < next.at + next.size {
                guard size(piece(next)) == next.size else { break }
                // Over what the end of the app has cut off.
                try out.truncate(atOffset: UInt64(next.at)); try out.seekToEnd()
                try out.write(contentsOf: Data(contentsOf: piece(next), options: .mappedIfSafe))
                try? fm.removeItem(at: piece(next))
            }
        } catch { throw Self.unsaved }
    }

    /// Gives each file its name when its sum is right.
    func check() throws {
        for f in files where !whole(f) {
            let from = start(f)
            guard size(from) == f.size, try sum(from) == f.sha256 else { try? FileManager.default.removeItem(at: from); throw Self.changed }
            do { try? FileManager.default.removeItem(at: done(f)); try FileManager.default.moveItem(at: from, to: done(f)) } catch { throw Self.unsaved }
        }
    }
    private func sum(_ u: URL) throws -> String {
        let f = try FileHandle(forReadingFrom: u)
        defer { try? f.close() }
        var h = SHA256()
        while try autoreleasepool(invoking: { guard let d = try f.read(upToCount: 1 << 20), !d.isEmpty else { return false }; h.update(data: d); return true }) {}
        return Self.hex(h.finalize())
    }
    static func hex(_ d: some Sequence<UInt8>) -> String { d.map { String(format: "%02x", $0) }.joined() }
}

/// Asks for the parts. iOS goes on with it while Caboose is closed, and hands over what came when it is opened again.
nonisolated final class EarLine: NSObject, URLSessionDownloadDelegate, @unchecked Sendable {
    private struct Tasks: @unchecked Sendable { let list: [URLSessionTask] }
    enum News: Sendable { case come(Int64), part, again(EarPart), fault(EarFault) }
    private let files: EarFiles, base: String, tell: @Sendable (News) -> Void
    private let timeout: Duration
    private let listTasks: (@Sendable () async -> [URLSessionTask])?
    private let queue = OperationQueue()
    private var session: URLSession!
    // Only on `queue`.
    private var running: [Int: Int64] = [:], taken: Set<Int> = [], told: Int64 = 0

    init(_ files: EarFiles, base: String, _ config: URLSessionConfiguration, timeout: Duration = .seconds(10), allTasks: (@Sendable () async -> [URLSessionTask])? = nil, tell: @escaping @Sendable (News) -> Void) {
        self.files = files; self.base = base; self.timeout = timeout; self.listTasks = allTasks; self.tell = tell
        super.init()
        queue.maxConcurrentOperationCount = 1
        config.urlCache = nil
        session = URLSession(configuration: config, delegate: self, delegateQueue: queue)
    }
    func invalidate() { session.invalidateAndCancel() }

    private func tasks() async -> [URLSessionTask] {
        let fetch: @Sendable () async -> [URLSessionTask] = listTasks ?? { [s = session!] in await s.allTasks }
        return (await first(within: timeout) { Tasks(list: await fetch()) })?.list ?? []
    }

    /// Asks for what is missing and not on its way yet. `fresh` ends what is on its way, because it has other rules for mobile data. Only
    /// `all` asks for more than a few at a time: one connection takes as many as it gets, and then Stop would lose a piece of each.
    func ask(mobile: Bool, fresh: Bool, all whole: Bool) async {
        // One that has just ended can still be in the list, and nothing would come after it.
        let all = await tasks().filter { $0.state == .running || $0.state == .suspended }
        if fresh { all.forEach { $0.cancel() } }
        let on = fresh ? [] : Set(all.compactMap(\.taskDescription))
        for p in files.missing().filter({ !on.contains($0.mark) }).prefix(whole ? .max : max(0, 3 - on.count)) { start(p, mobile: mobile, after: 0) }
    }
    func ask(_ p: EarPart, mobile: Bool, after wait: Double) async {
        let all = await tasks().filter { $0.state == .running || $0.state == .suspended }
        let on = Set(all.compactMap(\.taskDescription))
        guard !on.contains(p.mark), files.missing().contains(p) else { return }
        start(p, mobile: mobile, after: wait)
    }
    private func start(_ p: EarPart, mobile: Bool, after wait: Double) {
        guard let url = URL(string: base + p.file.name) else { return }
        var r = URLRequest(url: url)
        r.allowsCellularAccess = mobile; r.allowsExpensiveNetworkAccess = mobile
        if !p.whole { r.setValue("bytes=\(p.at)-\(p.at + p.size - 1)", forHTTPHeaderField: "Range") }
        let t = session.downloadTask(with: r)
        t.taskDescription = p.mark
        if wait > 0 { t.earliestBeginDate = .now + wait }
        t.resume()
    }
    func stop() async { for t in await tasks() { t.cancel() } }

    func urlSession(_ s: URLSession, downloadTask t: URLSessionDownloadTask, didWriteData _: Int64, totalBytesWritten n: Int64, totalBytesExpectedToWrite _: Int64) {
        guard let p = files.part(t.taskDescription) else { return }
        // More than was asked for is another file, or a server that sends all of it for each part.
        if n > p.size, (t.response as? HTTPURLResponse).map({ $0.statusCode < 300 }) == true { t.cancel(); tell(.fault(EarFiles.changed)); return }
        running[t.taskIdentifier] = n
        let now = running.values.reduce(0, +)
        if abs(now - told) >= 2_000_000 || told == 0 { told = now; tell(.come(files.have() + now)) }
    }
    func urlSession(_ s: URLSession, downloadTask t: URLSessionDownloadTask, didFinishDownloadingTo at: URL) {
        guard let p = files.part(t.taskDescription), let code = (t.response as? HTTPURLResponse)?.statusCode, code == 206 || code == 200 && p.whole else { return }
        do { try files.take(at, p); taken.insert(t.taskIdentifier) } catch { tell(.fault(error as? EarFault ?? EarFiles.changed)); taken.insert(t.taskIdentifier) }
    }
    func urlSession(_ s: URLSession, task t: URLSessionTask, didCompleteWithError e: Error?) {
        running[t.taskIdentifier] = nil
        if taken.remove(t.taskIdentifier) != nil { return tell(.part) }
        if (e as? URLError)?.code == .cancelled { return }
        if let p = files.part(t.taskDescription) { tell(.again(p)) }
    }
}
