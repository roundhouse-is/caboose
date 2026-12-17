import Foundation

/// What was shared to Caboose and waits for the app to open. The Share extension writes it and the app takes it once.
/// It is one parcel: sharing again before the app was open adds to the text, and a message holds one picture, so a new one takes the place of the old.
nonisolated struct Inbox: Sendable {
    /// Longer text is cut, because a message of a book fits no model.
    static let most = 40_000
    let folder: URL

    init(folder: URL) { self.folder = folder }
    /// The folder of both programs. There is none when the app was signed without its group.
    static func shared() -> Inbox? {
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: "group.is.roundhouse.caboose").map { Inbox(folder: $0.appending(path: "Inbox")) }
    }

    private var words: URL { folder.appending(path: "text") }
    private var modeFile: URL { folder.appending(path: "mode") }
    private var pictures: URL { folder.appending(path: "pictures") }
    private var files: URL { folder.appending(path: "files") }
    private func inside(_ u: URL) -> [URL] { ((try? FileManager.default.contentsOfDirectory(at: u, includingPropertiesForKeys: nil)) ?? []).sorted { $0.lastPathComponent < $1.lastPathComponent } }
    /// What is put in counts up, so it stays in order.
    private func next(in u: URL) -> Int { 1 + (inside(u).last.flatMap { Int($0.lastPathComponent) } ?? 1_000) }

    func put(_ text: String, pictures datas: [Data] = [], files new: [URL] = [], mode: String = "chat") throws {
        var home = folder
        try FileManager.default.createDirectory(at: home, withIntermediateDirectories: true)
        var out = URLResourceValues()
        out.isExcludedFromBackup = true
        try home.setResourceValues(out)
        let all = Inbox.join((try? String(contentsOf: words, encoding: .utf8)) ?? "", text)
        try FileManager.default.createDirectory(at: pictures, withIntermediateDirectories: true)
        for data in datas { try data.write(to: pictures.appending(path: "\(next(in: pictures))"), options: [.atomic, .completeFileProtection]) }
        // Each file has a folder of its own, because two can have the same name.
        for f in new {
            let place = files.appending(path: "\(next(in: files))"), to = place.appending(path: f.lastPathComponent)
            try FileManager.default.createDirectory(at: place, withIntermediateDirectories: true)
            try FileManager.default.copyItem(at: f, to: to)
            try FileManager.default.setAttributes([.protectionKey: FileProtectionType.complete], ofItemAtPath: to.path)
        }
        if !all.isEmpty { try Data(all.utf8).write(to: words, options: [.atomic, .completeFileProtection]) }
        try Data(mode.utf8).write(to: modeFile, options: [.atomic, .completeFileProtection])
    }
    /// Each file is moved to a temporary folder of its own, and whoever takes them deletes these folders.
    func take() -> (text: String, pictures: [Data], files: [URL], mode: String)? {
        let text = (try? String(contentsOf: words, encoding: .utf8)) ?? "", datas = inside(pictures).compactMap { try? Data(contentsOf: $0) }, shared = inside(files).flatMap(inside), mode = (try? String(contentsOf: modeFile, encoding: .utf8)) ?? "chat"
        guard !text.isEmpty || !datas.isEmpty || !shared.isEmpty else { return nil }
        let files = shared.compactMap { f in
            let to = URL.temporaryDirectory.appending(path: "shared-\(UUID().uuidString)")
            return (try? FileManager.default.moveItem(at: f.deletingLastPathComponent(), to: to)) == nil ? nil : to.appending(path: f.lastPathComponent)
        }
        clear()
        return (text, datas, files, mode)
    }
    func clear() { try? FileManager.default.removeItem(at: folder) }

    /// Two texts with an empty line between them, no longer than a message may be.
    static func join(_ a: String, _ b: String) -> String {
        String([a, b].map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }.joined(separator: "\n\n").prefix(most))
    }
    /// The title or selection of a page and its address. Apps often give one of them twice.
    static func draft(_ parts: [String]) -> String {
        var kept: [String] = []
        for p in parts.map({ $0.trimmingCharacters(in: .whitespacesAndNewlines) }) where !p.isEmpty && !kept.contains(where: { $0.contains(p) }) {
            kept.removeAll { p.contains($0) }
            kept.append(p)
        }
        return String(kept.joined(separator: "\n").prefix(most))
    }
}
