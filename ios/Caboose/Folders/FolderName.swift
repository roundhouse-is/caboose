import Foundation

/// The rules for a name the person gives a folder, see docs/design/folder-rename.md.
nonisolated enum FolderName {
    static let limit = 60, counterFrom = 45
    static let empty = "Give the folder a name."
    static let duplicate = "Another folder is called this. Pick a different name."

    /// Control signs go, and runs of spaces and line breaks become one space. A trailing space stays while typing.
    private static func clean(_ raw: String) -> String {
        var out = "", space = false
        for c in raw {
            if c.isWhitespace {
                if !space && !out.isEmpty { out.append(" "); space = true }
            } else if c.unicodeScalars.contains(where: { CharacterSet.controlCharacters.contains($0) }) {
                continue
            } else { out.append(c); space = false }
        }
        return out
    }

    /// What typing in the field keeps: no more than `limit` signs.
    static func typed(_ raw: String) -> String { String(clean(raw).prefix(limit)) }

    /// The name as it is saved: trimmed at both ends, and at most `limit` signs.
    static func normalized(_ raw: String) -> String { String(clean(raw).trimmingCharacters(in: .whitespacesAndNewlines).prefix(limit)) }

    /// Without case and accents, for names that look alike.
    static func key(_ raw: String) -> String { normalized(raw).folding(options: [.diacriticInsensitive, .caseInsensitive], locale: Locale(identifier: "en_US_POSIX")) }

    /// Why `raw` cannot be saved, or nil. `others` are the shown names of all other folders, open or closed.
    static func problem(_ raw: String, others: [String]) -> String? {
        let name = normalized(raw)
        if name.isEmpty { return empty }
        if others.contains(where: { key($0) == key(name) }) { return duplicate }
        return nil
    }

    /// The field holds the name shown now.
    static func sameAsNow(_ raw: String, _ folder: Folder) -> Bool { normalized(raw) == folder.shown }

    /// Save is on whenever the trimmed name is valid and differs from the name shown now.
    static func canSave(_ raw: String, _ folder: Folder, others: [String]) -> Bool { !sameAsNow(raw, folder) && problem(raw, others: others) == nil }

    /// The counter, shown from `counterFrom` signs on.
    static func counter(_ raw: String) -> String? { let n = typed(raw).count; return n >= counterFrom ? "\(n) of \(limit)" : nil }

    /// What `given` holds for `raw`: empty when that is the app's own name or no name at all.
    static func givenFor(_ raw: String, _ folder: Folder) -> String {
        let name = normalized(raw)
        return name.isEmpty || name == folder.name ? "" : name
    }
}
