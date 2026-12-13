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
    private var picture: URL { folder.appending(path: "picture.jpg") }
    var hasPicture: Bool { FileManager.default.fileExists(atPath: picture.path) }

    func put(_ text: String, picture data: Data?) throws {
        var home = folder
        try FileManager.default.createDirectory(at: home, withIntermediateDirectories: true)
        var out = URLResourceValues()
        out.isExcludedFromBackup = true
        try home.setResourceValues(out)
        let all = Inbox.join((try? String(contentsOf: words, encoding: .utf8)) ?? "", text)
        if let data { try data.write(to: picture, options: [.atomic, .completeFileProtection]) }
        if !all.isEmpty { try Data(all.utf8).write(to: words, options: [.atomic, .completeFileProtection]) }
    }
    func take() -> (text: String, picture: Data?)? {
        let text = (try? String(contentsOf: words, encoding: .utf8)) ?? "", data = try? Data(contentsOf: picture)
        guard !text.isEmpty || data != nil else { return nil }
        clear()
        return (text, data)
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
