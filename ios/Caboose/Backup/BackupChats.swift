import Foundation

/// The folders that chats were begun about, in a backup.
enum ChatFolders {
    typealias Row = BackupDoc.TalkFolder
    /// `lost` are chats whose folder is not on the iPhone now. Of a backup with a password only those that stood under the lock, of one without it
    /// all.
    struct Found { let kept: [Row], lost: Int }

    /// Only which chat belongs to which folder, for a backup that anybody can open. Not even the order tells the Explain chats, which are all about
    /// health, from the others.
    static func bare(_ rows: [Row]) -> [Row] {
        var seen: Set<String> = []
        return rows.filter { seen.insert("\($0.chat) \($0.folder) \($0.createdAt)").inserted }.sorted { $0.chat < $1.chat }
            .map { Row(chat: $0.chat, folder: $0.folder, createdAt: $0.createdAt, explains: nil, paper: nil, health: nil, guess: nil) }
    }

    /// What the iPhone knows of its chats. One whose folder was deleted is as any chat, so it is not in it. `mail` gives a paper of a folder its number.
    static func held(_ store: Store, _ links: FolderLinks, mail: (Folder, Int) -> Int = { $1 }) -> [Row] {
        let all = Dictionary(store.everyFolder.map { ($0.id, $0) }) { a, _ in a }
        func row(_ chat: UUID, _ f: Folder, _ paper: Int? = nil, guess: Bool? = nil) -> Row { Row(chat: chat.uuidString.lowercased(), folder: f.code, createdAt: f.created.milliseconds, explains: paper != nil, paper: paper ?? 0, health: f.isHealth, guess: guess) }
        return links.begun.compactMap { c, f in all[f].map { row(c, $0) } } + links.explained.compactMap { c, r in all[r.folder].map { row(c, $0, mail($0, r.mail), guess: r.guess) } }
    }

    /// Which chats of `doc` are about which folder, where `there` are the folders after the restore and `held` is what the iPhone knew before it.
    static func of(_ doc: BackupDoc, held: [Row], there: [Folder]) -> Found {
        let chats = Set(doc.conversations.map { $0.id.lowercased() }), mine = held.filter { chats.contains($0.chat) }
        // A backup without a password has no folders and no marks: what the iPhone knew says which chat is an Explain chat, or its own words do.
        // The folders of a file bring numbers of their own for their papers.
        let open = doc.folders == nil
        func own(_ r: Row) -> Row? { mine.first { $0.chat == r.chat.lowercased() && $0.explains == true && $0.folder == r.folder && $0.createdAt == r.createdAt } }
        var rows = doc.chatFolders?.filter { chats.contains($0.chat.lowercased()) } ?? mine.map { var r = $0; r.paper = 0; return r }
        for i in rows.indices where open && rows[i].paper ?? 0 == 0 {
            let r = rows[i]
            if let known = own(r) { rows[i].explains = true; rows[i].paper = known.paper; rows[i].guess = known.guess } else if there.contains(where: { $0.code == r.folder && $0.created.milliseconds == r.createdAt && $0.isHealth }),
                doc.conversations.contains(where: { $0.id.lowercased() == r.chat.lowercased() && explained(doc, $0) }) { rows[i].explains = true }
        }
        if doc.chatFolders == nil {
            let known = Set(mine.map(\.chat)), health = there.filter(\.isHealth)
            for t in doc.conversations where !known.contains(t.id.lowercased()) && explained(doc, t) {
                let name = t.title.dropFirst(HealthWords.explainTitle("").count), with = health.filter { $0.mails.contains { $0.subject == name } }, f = with.count == 1 ? with[0] : health.first
                // Not sure whose it is: it goes under the lock of a folder about health, and no button leads to it. Only with no such folder is it lost.
                rows.append(Row(chat: t.id, folder: f?.code ?? 0, createdAt: f?.created.milliseconds ?? 0, explains: true, paper: 0, health: true, guess: f != nil && with.count != 1 ? true : nil))
            }
        }
        let kept = rows.filter { r in there.contains { $0.code == r.folder && $0.created.milliseconds == r.createdAt } }, known = Set(kept.map(\.chat))
        return Found(kept: kept, lost: Set(rows.filter { ($0.health == true || open && doc.chatFolders != nil) && !known.contains($0.chat) }.map(\.chat)).count)
    }

    /// True when `t` can only have come from Explain on a paper of a health folder: the title and the question are both the app's own words.
    static func explained(_ doc: BackupDoc, _ t: BackupDoc.Talk) -> Bool {
        guard t.title.hasPrefix(HealthWords.explainTitle("")), let m = doc.messages.filter({ $0.conversationId == t.id && $0.role == "user" }).min(by: { $0.id < $1.id }) else { return false }
        let first = (m.content.range(of: "\n\n[attached: ").map { String(m.content[..<$0.lowerBound]) } ?? m.content).trimmingCharacters(in: .whitespacesAndNewlines)
        let about = HealthWords.explainAsk(patient: "|").components(separatedBy: "|")
        return first == HealthWords.explainAsk || first.hasPrefix(about[0]) && first.hasSuffix(about[1])
    }

    /// In the place of what the iPhone had, since its chats went too. `chats` are the ids that the chats of the file have here. Returns `Found.lost`.
    static func restore(_ doc: BackupDoc, held: [Row], chats: [String: UUID], _ store: Store, _ links: FolderLinks, privates: [UUID: (folder: UUID, person: Int)] = [:]) -> Int {
        let there = store.everyFolder, found = of(doc, held: held, there: there), ids = Dictionary(chats.map { ($0.key.lowercased(), $0.value) }) { a, _ in a }
        var begun: [UUID: UUID] = [:], explained: [UUID: ExplainRef] = [:]
        for r in found.kept {
            guard let c = ids[r.chat.lowercased()], let f = there.first(where: { $0.code == r.folder && $0.created.milliseconds == r.createdAt }) else { continue }
            if r.explains == true { explained[c] = ExplainRef(folder: f.id, mail: r.paper ?? 0, guess: r.guess) } else { begun[c] = f.id }
        }
        for (c, p) in privates { begun[c] = p.folder }
        links.replace(begun: begun, explained: explained, privates: privates.mapValues(\.person))
        return found.lost
    }
}
