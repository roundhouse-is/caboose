import Foundation

/// The folders that chats were begun about, in a backup.
enum ChatFolders {
    typealias Row = BackupDoc.TalkFolder
    /// `lost` are chats that stood under the lock, and their folder is not on the iPhone now.
    struct Found { let kept: [Row], lost: Int }

    /// What the iPhone knows of its chats. One whose folder was deleted is as any chat, so it is not in it. `mail` gives a paper of a folder its number.
    static func held(_ store: Store, _ links: FolderLinks, mail: (Folder, Int) -> Int = { $1 }) -> [Row] {
        let all = Dictionary(store.everyFolder.map { ($0.id, $0) }) { a, _ in a }
        func row(_ chat: UUID, _ f: Folder, _ paper: Int? = nil) -> Row { Row(chat: chat.uuidString.lowercased(), folder: f.code, createdAt: f.created.milliseconds, explains: paper != nil, paper: paper ?? 0, health: f.isHealth) }
        return links.begun.compactMap { c, f in all[f].map { row(c, $0) } } + links.explained.compactMap { c, r in all[r.folder].map { row(c, $0, mail($0, r.mail)) } }
    }

    /// Which chats of `doc` are about which folder, where `there` are the folders after the restore and `held` is what the iPhone knew before it.
    static func of(_ doc: BackupDoc, held: [Row], there: [Folder]) -> Found {
        let chats = Set(doc.conversations.map { $0.id.lowercased() }), mine = held.filter { chats.contains($0.chat) }
        // The folders of the file bring numbers of their own for their papers.
        func own(_ r: Row) -> Int { doc.folders == nil ? mine.first { $0.chat == r.chat && $0.explains == true && $0.folder == r.folder && $0.createdAt == r.createdAt }?.paper ?? 0 : 0 }
        var rows = doc.chatFolders?.filter { chats.contains($0.chat.lowercased()) } ?? mine.map { var r = $0; r.paper = 0; return r }
        for i in rows.indices where rows[i].explains == true && rows[i].paper ?? 0 == 0 { rows[i].paper = own(rows[i]) }
        if doc.chatFolders == nil {
            let known = Set(mine.map(\.chat)), health = there.filter(\.isHealth)
            for t in doc.conversations where !known.contains(t.id.lowercased()) && explained(doc, t) {
                let name = t.title.dropFirst(HealthWords.explainTitle("").count), with = health.filter { $0.mails.contains { $0.subject == name } }, f = with.count == 1 ? with[0] : health.first
                rows.append(Row(chat: t.id, folder: f?.code ?? 0, createdAt: f?.created.milliseconds ?? 0, explains: true, paper: 0, health: true))
            }
        }
        let kept = rows.filter { r in there.contains { $0.code == r.folder && $0.created.milliseconds == r.createdAt } }, known = Set(kept.map(\.chat))
        return Found(kept: kept, lost: Set(rows.filter { $0.health == true && !known.contains($0.chat) }.map(\.chat)).count)
    }

    /// True when `t` can only have come from Explain on a paper of a health folder: the title and the question are both the app's own words.
    static func explained(_ doc: BackupDoc, _ t: BackupDoc.Talk) -> Bool {
        guard t.title.hasPrefix(HealthWords.explainTitle("")), let m = doc.messages.filter({ $0.conversationId == t.id && $0.role == "user" }).min(by: { $0.id < $1.id }) else { return false }
        let first = (m.content.range(of: "\n\n[attached: ").map { String(m.content[..<$0.lowerBound]) } ?? m.content).trimmingCharacters(in: .whitespacesAndNewlines)
        let about = HealthWords.explainAsk(patient: "|").components(separatedBy: "|")
        return first == HealthWords.explainAsk || first.hasPrefix(about[0]) && first.hasSuffix(about[1])
    }

    /// In the place of what the iPhone had, since its chats went too. `chats` are the ids that the chats of the file have here. Returns `Found.lost`.
    static func restore(_ doc: BackupDoc, held: [Row], chats: [String: UUID], _ store: Store, _ links: FolderLinks) -> Int {
        let there = store.everyFolder, found = of(doc, held: held, there: there), ids = Dictionary(chats.map { ($0.key.lowercased(), $0.value) }) { a, _ in a }
        var begun: [UUID: UUID] = [:], explained: [UUID: ExplainRef] = [:]
        for r in found.kept {
            guard let c = ids[r.chat.lowercased()], let f = there.first(where: { $0.code == r.folder && $0.created.milliseconds == r.createdAt }) else { continue }
            if r.explains == true { explained[c] = ExplainRef(folder: f.id, mail: r.paper ?? 0) } else { begun[c] = f.id }
        }
        links.replace(begun: begun, explained: explained)
        return found.lost
    }
}
