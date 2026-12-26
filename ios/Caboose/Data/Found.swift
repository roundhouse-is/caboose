import Foundation

/// One result in the one search. `name` is its title, `line` the matching words in a chat or file, `folder` the folder a chat belongs to.
struct FoundHit: Decodable, Equatable, Identifiable {
    let id: String
    let name: String
    let line: String?
    let folder: String?
    let at: Int64?
    let locked: Bool?
    let closed: Bool?

    init(id: String, name: String, line: String = "", folder: String = "", at: Int64 = 0, locked: Bool = false, closed: Bool = false) {
        self.id = id; self.name = name; self.line = line.isEmpty ? nil : line; self.folder = folder.isEmpty ? nil : folder
        self.at = at; self.locked = locked ? true : nil; self.closed = closed ? true : nil
    }
    var isLocked: Bool { locked ?? false }
    var isClosed: Bool { closed ?? false }
}

/// Everything one search looks through, before the groups are made.
struct FoundHits: Decodable {
    let folders: [FoundHit]
    /// Those of Your people who are not put away. The line has who is close to them.
    let people: [FoundHit]?
    let chats: [FoundHit]
    let files: [FoundHit]
    let memory: [FoundHit]
    let similar: [FoundHit]

    init(folders: [FoundHit] = [], people: [FoundHit] = [], chats: [FoundHit] = [], files: [FoundHit] = [], memory: [FoundHit] = [], similar: [FoundHit] = []) {
        self.folders = folders; self.people = people; self.chats = chats; self.files = files; self.memory = memory; self.similar = similar
    }
}

/// A group of search results, in the order both apps show them. `rows` holds at most three; `count` is the whole number.
struct FoundGroup: Equatable {
    let key: String
    let title: String
    let rows: [FoundHit]
    let count: Int
    let all: [FoundHit]
}

/// The one search: Folders, Your people, Chats, Files, About me, Similar. Three rows per group, then Show all.
enum Found {
    static let shown = 3

    static func groups(query: String, hits: FoundHits) -> [FoundGroup] {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard q.count >= 2 else { return [] }
        func has(_ s: String?) -> Bool { s?.localizedStandardContains(q) == true }
        func hit(_ h: FoundHit) -> Bool { has(h.name) || has(h.line) }
        func newest(_ a: FoundHit, _ b: FoundHit) -> Bool {
            let x = a.at ?? 0, y = b.at ?? 0
            return x != y ? x > y : a.id < b.id
        }
        let folders = hits.folders.filter { has($0.name) }.sorted { $0.name.lowercased() < $1.name.lowercased() }
        let people = (hits.people ?? []).filter(hit).sorted { $0.name.lowercased() < $1.name.lowercased() }
        let chats = hits.chats.filter { h in !h.isLocked && (has(h.name) || has(h.line) || has(h.folder)) }.sorted(by: newest)
        let files = hits.files.filter { h in !h.isLocked && hit(h) }.sorted(by: newest)
        let memory = hits.memory.filter { h in !h.isLocked && has(h.name) }.sorted(by: newest)
        let similar = hits.similar
        func group(_ key: String, _ label: String, _ all: [FoundHit], withCount: Bool = true) -> FoundGroup? {
            guard !all.isEmpty else { return nil }
            return FoundGroup(key: key, title: withCount ? "\(label) \u{00B7} \(all.count)" : label, rows: Array(all.prefix(shown)), count: all.count, all: all)
        }
        return [
            group("folders", "Folders", folders),
            group("people", People.name, people),
            group("chats", "Chats", chats),
            group("files", "Files", files),
            group("memory", "About me", memory),
            group("similar", "Similar", similar, withCount: false),
        ].compactMap { $0 }
    }
}
