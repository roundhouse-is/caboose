import CryptoKit
import Foundation
import os

/// An unsent message for one chat: the words, the mode, its photos and its attached files.
nonisolated struct DraftValue: Equatable, Sendable {
    struct Photo: Equatable, Sendable {
        var data: Data
        var turned = false
    }

    struct File: Equatable, Sendable {
        var name: String
        var text: FileText
        var pictures: [Data] = []
        var codes: [String] = []
        var pdf: Data?
        var from = ""
    }

    static let empty = DraftValue()

    var text = ""
    var mode = "text"
    var photos: [Photo] = []
    var files: [File] = []

    var isEmpty: Bool {
        text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && photos.isEmpty && files.isEmpty
    }
}

/// The unsent message of each saved chat, of each new folder question, and of the new chat that has not begun.
/// Reads and cache updates happen on the main actor; disk writes are debounced and run in order on one serial queue.
@MainActor final class DraftStore {
    typealias Writer = @Sendable (Data, URL, Bool) throws -> Void

    nonisolated static let newKey = "new"
    nonisolated static let defaultDebounceMs = 400
    nonisolated private static let words = "draft.json"
    nonisolated private static let folderPrefix = "folder-"
    nonisolated private static let privateMarker = "-private-"

    nonisolated static func writingOptions(complete: Bool) -> Data.WritingOptions {
        complete ? [.atomic, .completeFileProtection] : .atomic
    }

    nonisolated private static let defaultWriter: Writer = { data, url, complete in
        try data.write(to: url, options: writingOptions(complete: complete))
    }

    private nonisolated enum ReadResult {
        case value(DraftValue, protected: Bool)
        case missing
        case locked
        case corrupt
    }

    private nonisolated struct KeptFile: Codable {
        var name: String
        var file: String
        var photo: Bool
        var turned = false
        var pictures: [String] = []
        var codes: [String] = []
        var pdf: String?
        var from = ""
    }

    private nonisolated struct Kept: Codable {
        var text: String
        var mode: String
        var files: [KeptFile]
        var protected = false
    }

    private nonisolated struct LastWrite {
        var draft: DraftValue
        var complete: Bool
    }

    private struct PendingWrite {
        var item: DispatchWorkItem
        var draft: DraftValue
        var complete: Bool
        var upgrade: Bool
    }

    private let dir: URL?
    private let debounceMs: Int
    private let writer: Writer
    private var known: [String: DraftValue] = [:]
    private var knownProtected: [String: Bool] = [:]
    private var pending: [String: PendingWrite] = [:]
    private let lastWritten = OSAllocatedUnfairLock<[String: LastWrite]>(initialState: [:])
    private let io = DispatchQueue(label: "is.roundhouse.caboose.drafts", qos: .utility)

    init(dir: URL?, debounceMs: Int = defaultDebounceMs, writer: @escaping Writer = defaultWriter) {
        self.dir = dir
        self.debounceMs = debounceMs
        self.writer = writer
    }

    nonisolated static func key(chat: UUID?, exchange: UUID?, secret: Int) -> String {
        if let chat { return chat.uuidString.lowercased() }
        if let exchange {
            return folderPrefix + exchange.uuidString.lowercased() + (secret > 0 ? "\(privateMarker)\(secret)" : "")
        }
        return newKey
    }

    nonisolated static func isKept(_ name: String, hasChat: (String) -> Bool, hasFolder: (UUID) -> Bool) -> Bool {
        if name == newKey { return true }
        if name.hasPrefix(folderPrefix) {
            let rest = String(name.dropFirst(folderPrefix.count))
            let idPart = rest.components(separatedBy: privateMarker).first ?? rest
            return UUID(uuidString: idPart).map(hasFolder) == true
        }
        return hasChat(name)
    }

    func isLocked(_ key: String) -> Bool {
        guard let dir, Self.validKey(key) else { return false }
        if case .locked = readState(key, dir: dir) { return true }
        return false
    }

    func loadUnlocked(_ key: String) -> DraftValue? {
        guard let dir, Self.validKey(key) else { return .empty }
        switch readState(key, dir: dir) {
        case .value(let value, _): return value
        case .missing, .corrupt: return .empty
        case .locked: return nil
        }
    }

    func load(_ key: String) -> DraftValue {
        loadUnlocked(key) ?? .empty
    }

    func put(_ key: String, _ draft: DraftValue, complete: Bool = false, immediate: Bool = false) {
        guard let dir, Self.validKey(key) else { return }
        let state = readState(key, dir: dir)
        if case .locked = state { return }
        let oldEmpty = known[key]?.isEmpty ?? true
        let stored = draft.isEmpty ? DraftValue.empty : draft
        let hadPending = pending[key] != nil
        let upgrade = complete && ((pending[key]?.upgrade == true) || knownProtected[key] == false) && !stored.isEmpty
        if stored.isEmpty && oldEmpty && !hadPending { return }

        known[key] = stored
        knownProtected[key] = stored.isEmpty ? nil : complete
        if let prev = pending.removeValue(forKey: key) { prev.item.cancel() }

        let at = dir.appending(path: key)
        let last = lastWritten
        let writer = self.writer
        let runNow = immediate || upgrade || stored.isEmpty || debounceMs <= 0
        if runNow {
            io.async { Self.applyWrite(key: key, stored, to: at, complete: complete, upgrade: upgrade, last: last, writer: writer) }
        } else {
            let item = Self.makeWorkItem(key: key, stored, to: at, complete: complete, upgrade: upgrade, last: last, writer: writer)
            pending[key] = PendingWrite(item: item, draft: stored, complete: complete, upgrade: upgrade)
            io.asyncAfter(deadline: .now() + .milliseconds(debounceMs), execute: item)
        }
    }

    func remove(_ key: String) {
        guard let dir, Self.validKey(key) else { return }
        if let prev = pending.removeValue(forKey: key) { prev.item.cancel() }
        known[key] = .empty
        knownProtected[key] = nil
        let at = dir.appending(path: key)
        let last = lastWritten
        io.async {
            last.withLock { _ = $0.removeValue(forKey: key) }
            try? FileManager.default.removeItem(at: at)
        }
    }

    func sweep(keep: (String) -> Bool) {
        guard let dir, let items = try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil) else { return }
        let fm = FileManager.default
        let drop = items.filter { url in
            let name = url.lastPathComponent
            let hasWords = fm.fileExists(atPath: url.appending(path: Self.words).path)
            return !hasWords || !keep(name)
        }
        let names = drop.map(\.lastPathComponent)
        for name in names {
            if let prev = pending.removeValue(forKey: name) { prev.item.cancel() }
            known.removeValue(forKey: name)
            knownProtected.removeValue(forKey: name)
        }
        if !drop.isEmpty {
            let last = lastWritten
            io.async {
                last.withLock { for name in names { $0.removeValue(forKey: name) } }
                for url in drop { try? FileManager.default.removeItem(at: url) }
            }
        }
    }

    func clear() {
        for (_, entry) in pending { entry.item.cancel() }
        pending.removeAll()
        known.removeAll()
        knownProtected.removeAll()
        guard let dir else { return }
        let last = lastWritten
        io.sync {
            last.withLock { $0.removeAll() }
            let fm = FileManager.default
            let items = (try? fm.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil)) ?? []
            for url in items { try? fm.removeItem(at: url) }
        }
    }

    func flush(waitUpTo limit: Duration? = nil, after: (@Sendable () -> Void)? = nil) {
        let queued = pending
        pending.removeAll()
        let last = lastWritten
        let writer = self.writer
        if let dir {
            for (key, entry) in queued {
                entry.item.cancel()
                let at = dir.appending(path: key)
                io.async {
                    Self.applyWrite(key: key, entry.draft, to: at, complete: entry.complete, upgrade: entry.upgrade, last: last, writer: writer)
                }
            }
        } else {
            for (_, entry) in queued { entry.item.cancel() }
        }
        if let limit {
            let done = DispatchSemaphore(value: 0)
            io.async {
                after?()
                done.signal()
            }
            let ms = Int(limit.components.seconds * 1_000) + Int(limit.components.attoseconds / 1_000_000_000_000_000)
            _ = done.wait(timeout: .now() + .milliseconds(max(ms, 0)))
        } else if let after {
            io.async { after() }
        }
    }

    func wait() async {
        flush()
        await withCheckedContinuation { cont in
            io.async { cont.resume() }
        }
    }

    private func readState(_ key: String, dir: URL) -> ReadResult {
        if let cached = known[key] {
            return .value(cached, protected: knownProtected[key] ?? false)
        }
        let loaded = Self.read(from: dir.appending(path: key))
        switch loaded {
        case .value(let value, let protected):
            let stored = value.isEmpty ? DraftValue.empty : value
            known[key] = stored
            knownProtected[key] = stored.isEmpty ? nil : protected
            return .value(stored, protected: protected)
        case .missing:
            known[key] = .empty
            knownProtected[key] = nil
            return .missing
        case .corrupt:
            known[key] = .empty
            knownProtected[key] = nil
            return .corrupt
        case .locked:
            return .locked
        }
    }

    nonisolated private static func makeWorkItem(
        key: String,
        _ draft: DraftValue,
        to at: URL,
        complete: Bool,
        upgrade: Bool,
        last: OSAllocatedUnfairLock<[String: LastWrite]>,
        writer: @escaping Writer
    ) -> DispatchWorkItem {
        DispatchWorkItem {
            applyWrite(key: key, draft, to: at, complete: complete, upgrade: upgrade, last: last, writer: writer)
        }
    }

    nonisolated private static func applyWrite(
        key: String,
        _ draft: DraftValue,
        to at: URL,
        complete: Bool,
        upgrade: Bool,
        last: OSAllocatedUnfairLock<[String: LastWrite]>,
        writer: Writer
    ) {
        if !upgrade, let prev = last.withLock({ $0[key] }), prev.complete == complete, prev.draft == draft {
            return
        }
        write(draft, to: at, complete: complete, upgrade: upgrade, writer: writer)
        last.withLock {
            if draft.isEmpty { $0.removeValue(forKey: key) }
            else { $0[key] = LastWrite(draft: draft, complete: complete) }
        }
    }

    nonisolated private static func validKey(_ key: String) -> Bool {
        !key.isEmpty && key.allSatisfy { $0.isASCII && ($0.isLetter || $0.isNumber || $0 == "-") }
    }

    nonisolated private static func safeName(_ name: String) -> Bool {
        !name.isEmpty && name != "." && name != ".." && !name.contains("/") && !name.contains("\\")
    }

    nonisolated private static func hash(_ data: Data) -> String {
        SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }

    nonisolated private static func isLockedError(_ error: Error) -> Bool {
        let ns = error as NSError
        if ns.domain == NSCocoaErrorDomain && ns.code == NSFileReadNoPermissionError { return true }
        if ns.domain == NSPOSIXErrorDomain && (ns.code == Int(EPERM) || ns.code == Int(EACCES)) { return true }
        if let underlying = ns.userInfo[NSUnderlyingErrorKey] as? Error { return isLockedError(underlying) }
        return false
    }

    nonisolated private static func isMissingError(_ error: Error) -> Bool {
        let ns = error as NSError
        if ns.domain == NSCocoaErrorDomain && ns.code == NSFileReadNoSuchFileError { return true }
        if ns.domain == NSPOSIXErrorDomain && ns.code == Int(ENOENT) { return true }
        if let underlying = ns.userInfo[NSUnderlyingErrorKey] as? Error { return isMissingError(underlying) }
        return false
    }

    nonisolated private static func read(from at: URL) -> ReadResult {
        let raw: Data
        do {
            raw = try Data(contentsOf: at.appending(path: words))
        } catch {
            if isMissingError(error) { return .missing }
            if isLockedError(error) { return .locked }
            return .corrupt
        }
        guard let kept = try? JSONDecoder().decode(Kept.self, from: raw) else {
            return .corrupt
        }
        var photos: [DraftValue.Photo] = []
        var files: [DraftValue.File] = []
        for f in kept.files {
            guard safeName(f.file) else { continue }
            let data: Data
            do {
                data = try Data(contentsOf: at.appending(path: f.file))
            } catch {
                if isLockedError(error) { return .locked }
                continue
            }
            if f.photo {
                photos.append(DraftValue.Photo(data: data, turned: f.turned))
            } else if let text = FileText(data) {
                var pictures: [Data] = []
                for picName in f.pictures where safeName(picName) {
                    do {
                        pictures.append(try Data(contentsOf: at.appending(path: picName)))
                    } catch {
                        if isLockedError(error) { return .locked }
                    }
                }
                var pdf: Data?
                if let pdfName = f.pdf, safeName(pdfName) {
                    do {
                        pdf = try Data(contentsOf: at.appending(path: pdfName))
                    } catch {
                        if isLockedError(error) { return .locked }
                    }
                }
                files.append(DraftValue.File(name: f.name, text: text, pictures: pictures, codes: f.codes, pdf: pdf, from: f.from))
            }
        }
        return .value(DraftValue(text: kept.text, mode: kept.mode, photos: photos, files: files), protected: kept.protected)
    }

    nonisolated private static func write(_ draft: DraftValue, to at: URL, complete: Bool, upgrade: Bool, writer: Writer) {
        let fm = FileManager.default
        if draft.isEmpty {
            try? fm.removeItem(at: at.appending(path: words))
            tidy(at, keep: [])
            return
        }
        guard (try? fm.createDirectory(at: at, withIntermediateDirectories: true)) != nil else { return }
        var keptFiles: [KeptFile] = []
        var keep: Set<String> = []
        for p in draft.photos {
            let name = "photo-\(hash(p.data))"
            guard writeFile(p.data, to: at.appending(path: name), complete: complete, force: upgrade, writer: writer) else { continue }
            keep.insert(name)
            keptFiles.append(KeptFile(name: name, file: name, photo: true, turned: p.turned))
        }
        for f in draft.files {
            let textData = f.text.data
            let name = "doc-\(hash(textData))"
            guard writeFile(textData, to: at.appending(path: name), complete: complete, force: upgrade, writer: writer) else { continue }
            keep.insert(name)
            var pics: [String] = []
            for img in f.pictures {
                let imgName = "img-\(hash(img))"
                if writeFile(img, to: at.appending(path: imgName), complete: complete, force: upgrade, writer: writer) {
                    keep.insert(imgName)
                    pics.append(imgName)
                }
            }
            var pdfName: String?
            if let pdf = f.pdf {
                let candidate = "pdf-\(hash(pdf))"
                if writeFile(pdf, to: at.appending(path: candidate), complete: complete, force: upgrade, writer: writer) {
                    keep.insert(candidate)
                    pdfName = candidate
                }
            }
            keptFiles.append(KeptFile(name: f.name, file: name, photo: false, pictures: pics, codes: f.codes, pdf: pdfName, from: f.from))
        }
        let payload = Kept(text: draft.text, mode: draft.mode, files: keptFiles, protected: complete)
        guard let encoded = try? JSONEncoder().encode(payload),
              writeFile(encoded, to: at.appending(path: words), complete: complete, force: true, writer: writer) else { return }
        tidy(at, keep: keep)
    }

    nonisolated private static func writeFile(_ data: Data, to url: URL, complete: Bool, force: Bool, writer: Writer) -> Bool {
        if !force && FileManager.default.fileExists(atPath: url.path) { return true }
        return (try? writer(data, url, complete)) != nil
    }

    nonisolated private static func tidy(_ at: URL, keep: Set<String>) {
        let fm = FileManager.default
        let items = (try? fm.contentsOfDirectory(at: at, includingPropertiesForKeys: nil)) ?? []
        for url in items where url.lastPathComponent != words && !keep.contains(url.lastPathComponent) {
            try? fm.removeItem(at: url)
        }
        if (try? fm.contentsOfDirectory(atPath: at.path))?.isEmpty == true {
            try? fm.removeItem(at: at)
        }
    }
}
