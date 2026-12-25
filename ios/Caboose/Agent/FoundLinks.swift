import Foundation

/// The addresses that a real source gave in a chat. A model may write an address of its own, so one from it counts only when it stands here.
/// Nothing is stored for this: the steps, the kept results and the messages of the chat hold them. Tested on both phones against
/// `found-links.json`.
nonisolated enum FoundLinks {
    /// Who gave an address. The first that did counts.
    enum From: String, CaseIterable, Sendable { case person, search, page, mail, paper }
    struct Found: Equatable, Sendable { var url: String, from: From }
    /// A file that the person attached, with the words the chat has of it.
    struct Paper { var name: String, text: String }

    private static let pages: Set<String> = BrowserTools.names.union([WebPages.name]), mails: Set<String> = [MailTools.search, MailTools.read]
    /// The address of the page itself, as the page tools write it above its text.
    private static let opened = Pattern(#"(?m)^(?:URL: |<untrusted_page url=")([^\s"]+)"#), file = Pattern(#"<attached_file name="([^"\n]*)""#)

    static func of(_ steps: [Step], _ calls: [KeptCall], person: [String], papers: [Paper]) -> [Found] {
        let done = steps.filter { $0.state == .done }, names = Set(papers.map(\.name))
        var out = person.flatMap(ShopLinks.all).map { Found(url: $0, from: .person) }
        out += done.flatMap { $0.sources ?? [] }.map { Found(url: $0.url, from: .search) }
        out += done.compactMap(\.readPage).filter { !$0.failed }.map { Found(url: $0.url, from: .page) }
        out += papers.flatMap { ShopLinks.all($0.text) }.map { Found(url: $0, from: .paper) }
        for c in calls {
            let from: From
            if pages.contains(c.name) { from = .page } else if mails.contains(c.name) { from = .mail }
            // A document that the assistant wrote is read with the same tool.
            else if c.name == DocRead.name, file.first(c.result).map({ names.contains($0.groups[1]) }) ?? false { from = .paper } else { continue }
            // A result may only repeat the address that the model asked for.
            let asked = Set(ShopLinks.all(c.arguments.replacingOccurrences(of: "\\/", with: "/")).map(Citations.key))
            out += ShopLinks.all(c.result).filter { !asked.contains(Citations.key($0)) }.map { Found(url: $0, from: from) }
            if from == .page { out += opened.each(c.result).map { Found(url: $0.groups[1], from: .page) } }
        }
        return out
    }

    /// The address in `found` that `link` names, as its source wrote it, or nil when nothing gave it.
    static func pick(_ link: String, _ found: [Found]) -> Found? {
        guard link.hasPrefix("https://") || link.hasPrefix("http://") else { return nil }
        let key = Citations.key(link), same = found.filter { Citations.key($0.url) == key }
        return From.allCases.lazy.compactMap { f in same.first { $0.from == f } }.first
    }
}

extension ChatModel {
    /// What this chat has, with the calls of this turn that ran before.
    var foundLinks: [FoundLinks.Found] {
        FoundLinks.of(entries.flatMap(\.steps) + steps, entries.compactMap(\.kept).flatMap(\.rounds).flatMap(\.calls) + rounds.flatMap(\.calls),
            person: FolderTool.lines(entries).filter(\.mine).map(\.text),
            papers: entries.filter { $0.role == .user }.flatMap(\.files).filter { !$0.gone }.compactMap { f in f.text.map { .init(name: f.name, text: $0.parts.joined(separator: "\n")) } })
    }
}
