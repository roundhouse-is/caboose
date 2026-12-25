import Foundation

/// What a backup file says about itself without being opened. In a locked one it can be read before the passphrase is typed, and it is
/// bound to the locked part, so a file whose header was changed does not open. It holds counts and sizes, and no text.
nonisolated struct BackupHeader: Codable, Equatable {
    var version = 2, createdAt: Int, encrypted: Bool
    var chats: Int, memories: Int, automations = 0
    var servers: Int?, files: Int?, mediaFiles: Int?, mediaBytes: Int?, mediaIncluded: Bool?, device: String?, documents: Int?

    /// Only chats are named where there are none.
    var counts: String {
        [plural(chats, "chat"), documents.flatMap { $0 > 0 ? plural($0, "document") : nil }, memories > 0 ? plural(memories, "thing about you", "things about you") : nil, automations > 0 ? plural(automations, "scheduled run") : nil]
            .compactMap(\.self).joined(separator: ", ")
    }
    var date: Date { Date(milliseconds: createdAt) }
}
nonisolated func plural(_ n: Int, _ one: String, _ many: String? = nil) -> String { "\(n) \(n == 1 ? one : many ?? one + "s")" }

extension Date {
    nonisolated init(milliseconds: Int) { self.init(timeIntervalSince1970: Double(milliseconds) / 1000) }
    nonisolated var milliseconds: Int { Int((timeIntervalSince1970 * 1000).rounded()) }
}

/// The rules for a passphrase, and for the key of 64 signs that the Android app can make in its place.
nonisolated enum BackupKey {
    /// A key typed back with spaces, dashes or capitals means the same key. Anything else is a passphrase and stays as it is.
    static func normal(_ typed: String) -> String {
        let t = typed.filter { !$0.isWhitespace && $0 != "-" }.lowercased()
        return t.utf8.count == 64 && t.utf8.allSatisfy { (48...57).contains($0) || (97...102).contains($0) } ? t : typed
    }
    /// Why the two fields will not do yet, or nil when they will.
    static func problem(_ first: String, _ second: String) -> String? {
        if first.isEmpty { return "Type a passphrase first." }
        // Counted as on Android.
        if first.utf16.count < 8 { return "Use at least 8 characters." }
        return second.isEmpty ? "Type it again in the second field." : first == second ? nil : "The two do not match."
    }
}

/// The file that both apps write and read, see docs/architecture/storage.md. It is written and read as a stream, because one with pictures
/// can be larger than the memory an app gets.
nonisolated enum BackupFile {
    /// A picture from the disk, or the words of an attached file.
    struct Media: Sendable {
        enum Source { case file(URL), data(Data) }
        let name: String, source: Source
        var size: Int { switch source { case .file(let u): (try? u.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0; case .data(let d): d.count } }
    }
    struct Opened: Sendable { let doc: Data, media: [String] }
    static let notOurs = ToolFault("This is not a Caboose backup.")
    static let wrong = ToolFault("That passphrase does not open this backup, or the file is damaged.")
    static let locked = ToolFault("This backup is locked. Enter its passphrase.")

    private static let first = Data("CBK1".utf8), mark = Data("CBK2".utf8), salt = 16, iv = 12
    static func name(_ at: Date) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "yyyyMMdd-HHmm"
        return "caboose-\(f.string(from: at)).cbk"
    }

    // MARK: Writing

    /// `progress` hears how much is done, from 0 to 1. A file that was not finished is not left behind.
    @concurrent static func write(_ doc: Data, _ header: BackupHeader, _ media: [Media], pass: String, to url: URL, progress: @escaping @Sendable (Double) -> Void = { _ in }) async throws {
        do { try pack(doc, header, media, pass, url, progress) } catch {
            try? FileManager.default.removeItem(at: url)
            throw full(error) ? ToolFault("This iPhone has too little free space to make the backup.") : error
        }
    }
    private static func pack(_ doc: Data, _ header: BackupHeader, _ media: [Media], _ pass: String, _ url: URL, _ progress: @Sendable (Double) -> Void) throws {
        // An automatic one is made and sent while the iPhone is locked. An open one can be read by everybody who gets it, so iOS keeps that shut.
        try Data().write(to: url, options: pass.isEmpty ? .completeFileProtection : .completeFileProtectionUntilFirstUserAuthentication)
        let file = try FileHandle(forWritingTo: url), head = try JSONEncoder().encode(header)
        defer { try? file.close() }
        var sealing: Sealer?
        if !pass.isEmpty {
            let front = mark + withUnsafeBytes(of: UInt32(head.count).bigEndian) { Data($0) } + head, salt = try Cipher.random(salt), iv = try Cipher.random(iv)
            try file.write(contentsOf: front + salt + iv)
            sealing = try Sealer(key: Cipher.key(BackupKey.normal(pass), salt), iv: iv, bound: front)
        }
        let zip = ZipWriter { try file.write(contentsOf: sealing?.seal($0) ?? $0) }
        if sealing == nil { try zip.add("header.json", head) }
        try zip.add("backup.json", doc)
        let all = Double(max(media.reduce(0) { $0 + $1.size }, 1))
        var done = 0.0
        for m in media {
            try Task.checkCancellation()
            switch m.source {
            case .data(let d): try zip.add("media/\(m.name)", d)
            case .file(let url):
                let from = try FileHandle(forReadingFrom: url)
                defer { try? from.close() }
                try zip.add("media/\(m.name)") { try from.read(upToCount: 1 << 16) }
            }
            done += Double(m.size); progress(done / all)
        }
        try zip.finish()
        if let sealing { try file.write(contentsOf: sealing.tag()) }
    }

    // MARK: Reading

    /// What stands before the salt: the mark, and in all but the first files the length of the header and the header. Nil for an open file.
    private static func front(_ file: FileHandle) throws -> Data? {
        guard let m = try file.read(upToCount: 4), m.count == 4 else { throw notOurs }
        if m == first { return m }
        guard m == mark else { return nil }
        guard let size = try file.read(upToCount: 4), size.count == 4 else { throw notOurs }
        let n = size.reduce(0) { $0 << 8 | Int($1) }
        guard (2...4096).contains(n), let head = try file.read(upToCount: n), head.count == n else { throw notOurs }
        return m + size + head
    }

    /// `header` is nil for a locked file from before there were any.
    @concurrent static func look(_ url: URL) async throws -> (locked: Bool, header: BackupHeader?) {
        let file = try FileHandle(forReadingFrom: url)
        defer { try? file.close() }
        if let front = try front(file) {
            guard front.count > 8 else { return (true, nil) }
            guard let h = try? JSONDecoder().decode(BackupHeader.self, from: front.dropFirst(8)) else { throw notOurs }
            return (true, h)
        }
        try file.seek(toOffset: 0)
        let zip = ZipReader { try file.read(upToCount: 1 << 16) }
        while let name = try zip.next() {
            if name == "header.json" { return (false, try? JSONDecoder().decode(BackupHeader.self, from: try zip.data())) }
            if name == "backup.json" {
                guard let d = try? JSONDecoder().decode(BackupDoc.self, from: try zip.data()) else { break }
                return (false, d.header)
            }
        }
        throw notOurs
    }

    /// Checks the passphrase over the whole file before anything in it is read. The pictures and files go into the folder `to`, which is
    /// emptied first, and the file was read to its end when this returns. So what is on the phone can be replaced afterwards.
    @concurrent static func open(_ url: URL, pass: String, to folder: URL) async throws -> Opened {
        let file = try FileHandle(forReadingFrom: url)
        defer { try? file.close() }
        var read: () throws -> Data? = { try file.read(upToCount: 1 << 16) }
        if let front = try front(file) {
            if pass.isEmpty { throw locked }
            let start = front.count + salt + iv, size = Int(try file.seekToEnd()) - start - Opener.tag
            try file.seek(toOffset: UInt64(front.count))
            guard size >= 0, let s = try file.read(upToCount: salt), let v = try file.read(upToCount: iv) else { throw wrong }
            // The first files bound nothing to the locked part.
            let key = try Cipher.key(BackupKey.normal(pass), s), check = try Opener(key: key, iv: v, bound: front.count == 4 ? Data() : front)
            var left = size
            while left > 0 {
                try Task.checkCancellation()
                guard let d = try file.read(upToCount: min(1 << 16, left)), !d.isEmpty else { throw wrong }
                check.take(d); left -= d.count
            }
            guard let tag = try file.read(upToCount: Opener.tag), try check.genuine(tag) else { throw wrong }
            try file.seek(toOffset: UInt64(start))
            let opening = try Opener(key: key, iv: v, bound: Data())
            left = size
            read = {
                guard left > 0, let d = try file.read(upToCount: min(1 << 16, left)) else { return nil }
                left -= d.count
                return try opening.open(d)
            }
        } else { try file.seek(toOffset: 0) }
        do { return try unpack(ZipReader(read), folder) } catch {
            if error is CancellationError || error is ToolFault { throw error }
            throw full(error) ? ToolFault("This iPhone has too little free space to open the backup.") : notOurs
        }
    }
    private static func unpack(_ zip: ZipReader, _ folder: URL) throws -> Opened {
        try? FileManager.default.removeItem(at: folder)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        var doc: Data?, media: [String] = []
        while let name = try zip.next() {
            try Task.checkCancellation()
            if name == "backup.json" { doc = try zip.data(); continue }
            let n = String(name.dropFirst(6))
            // A name cannot lead out of the folder.
            guard name.hasPrefix("media/"), !n.isEmpty, n != ".", !n.contains(".."), !n.contains("/"), !n.contains("\\") else { continue }
            let at = folder.appending(path: n)
            try Data().write(to: at, options: .completeFileProtection)
            let out = try FileHandle(forWritingTo: at)
            defer { try? out.close() }
            while let d = try zip.read() { try out.write(contentsOf: d) }
            media.append(n)
        }
        guard let doc else { throw notOurs }
        return Opened(doc: doc, media: media)
    }

    /// True when the phone ran out of storage.
    static func full(_ e: Error) -> Bool {
        let n = e as NSError
        return (n.domain == NSPOSIXErrorDomain && n.code == Int(ENOSPC)) || (n.domain == NSCocoaErrorDomain && n.code == CocoaError.fileWriteOutOfSpace.rawValue) || (n.userInfo[NSUnderlyingErrorKey] as? NSError).map(full) == true
    }
}
