import Foundation

/// Where a mail was found.
nonisolated enum MailPlace: Sendable { case inbox, sent, all }

/// What a server calls its folder of all mail and its folder of sent mail, as LIST gave them. Nil for one that it does not have.
nonisolated struct MailPlaces: Sendable {
    var all: String?, sent: String?
    /// For a server that marks no folder as the sent one (RFC 6154): the names that mail programs give it.
    private static let names: Set = ["sent", "sent mail", "sent messages", "sent items", "gesendet", "gesendete elemente", "gesendete objekte", "gesendete nachrichten"]
    init() {}
    init(_ l: [(name: String, flags: String)]) {
        func marked(_ flag: String) -> String? { l.first { $0.flags.lowercased().split(separator: " ").contains { $0 == flag } }?.name }
        all = marked("\\all")
        sent = marked("\\sent") ?? l.first { f in
            let last = f.name.split(separator: "/").last.map(String.init) ?? f.name
            return Self.names.contains((last.hasPrefix("INBOX.") ? String(last.dropFirst(6)) : last).lowercased())
        }?.name
    }
}

/// A mail with the folder it was found in. `own` when the person wrote it.
nonisolated struct Placed: Sendable { let place: MailPlace, mail: Mail, own: Bool }

/// A mail that was asked for, and the other mails of its conversation, the oldest first.
nonisolated struct MailHit: Sendable { let at: Placed; var talk: [Placed] = [] }

/// What a look gave. `searched` are the folders the hits are from, `followed` those the conversations were looked for in, empty when that failed.
/// Nil where a mailbox cannot say.
nonisolated struct Looked: Sendable { var hits: [MailHit], searched: Set<MailPlace>? = nil, followed: Set<MailPlace>? = nil
    /// No mail has all that was asked for, and these have some of the words, see `Wider`.
    var some = false
}

/// Where to look when a search finds nothing: `words` for all of the words in any place of the mail, then `some` for the mails with the most of
/// `any`.
nonisolated struct Wider: Sendable { let words: String?; var any: [String] = [], some = "" }

/// One open connection of a mailbox. A folder is opened only when it is not open already.
nonisolated final class MailRoom: @unchecked Sendable {
    let own: String
    private let c: ImapClient
    private var names: MailPlaces?, at = ""
    init(_ c: ImapClient, own: String) { self.c = c; self.own = own }

    private func places() async -> MailPlaces {
        if let names { return names }
        let l = MailPlaces((try? await c.folders()) ?? [])
        names = l
        return l
    }
    func has(_ p: MailPlace) async -> Bool { switch p { case .inbox: true; case .sent: await places().sent != nil; case .all: await places().all != nil } }
    func enter(_ p: MailPlace) async throws {
        let n: String? = switch p { case .inbox: nil; case .sent: await places().sent; case .all: await places().all }
        if n ?? "INBOX" != at { try await c.examine(n ?? "INBOX"); at = n ?? "INBOX" }
    }
    func uids(_ p: MailPlace, _ criteria: String) async throws -> [Int] { try await enter(p); return try await c.search(criteria) }
    func fetch(_ p: MailPlace, _ uids: [Int]) async throws -> [Mail] { try await enter(p); return try await c.fetch(uids, most: 30_000).map(Mail.init) }
    func whole(_ p: MailPlace, _ uid: Int) async throws -> Mail? { try await enter(p); return try await MailServer.get(c, uid) }
    /// Those of `uids` in all mail that the server itself knows as sent, from whatever address of the person. Empty where it cannot say.
    /// Gmail keeps a sent mail in all mail with a mark (developers.google.com/workspace/gmail/imap/imap-extensions).
    func sent(_ uids: [Int]) async throws -> Set<Int> {
        guard !uids.isEmpty, let all = await places().all, all.hasPrefix("[Gmail]/") || all.hasPrefix("[Google Mail]/") else { return [] }
        try await enter(.all)
        do { return Set(try await c.search("UID \(uids.map(String.init).joined(separator: ",")) X-GM-RAW \"in:sent\"")) } catch let e as MailFault where e.kind == .noSearch { return [] }
    }
}

/// Mails with their conversations, so that an answer the person wrote in any mail program is seen beside the mail it answers. See "Conversations"
/// in `docs/architecture/email.md`. The cases for both phones are in `mail-talk.json`.
nonisolated enum MailTalk {
    /// So many mails of the conversations are fetched from one folder, the newest ones.
    private static let most = 15
    /// What one mail beside the asked one shows of its own words.
    private static let each = 1_000
    private static let quoted = "[Quoted from an earlier email, not written in this one:]"
    private static let id = Finder(#"<[^<>\s]+>"#)

    /// Only a mail that came in has been checked by the server, so one with that check in the name of the person is not theirs.
    static func placed(_ own: String, _ place: MailPlace, _ m: Mail) -> Placed {
        Placed(place: place, mail: m, own: place == .sent || Providers.key(m.from) == Providers.key(own) && came(m))
    }
    private static func came(_ m: Mail) -> Bool { m.parsed.header("authentication-results").isBlank }

    /// `l` of `place`, each with who wrote it. The server is asked only about an unchecked mail from an address that may be another one of the person.
    private static func placed(_ r: MailRoom, _ place: MailPlace, _ l: [Mail]) async throws -> [Placed] {
        let all = l.map { placed(r.own, place, $0) }, open = place == .all ? all.filter { !$0.own && came($0.mail) } : []
        if open.isEmpty { return all }
        let sent = try await r.sent(open.map(\.mail.uid))
        return all.map { sent.contains($0.mail.uid) ? Placed(place: place, mail: $0.mail, own: true) : $0 }
    }

    /// One of each mail. A list or a copy to oneself brings an own mail back into the inbox, and there the one of the sent folder counts.
    private static func once(_ l: [Placed]) -> [Placed] {
        let own = Dictionary(l.filter(\.own).map { (key($0), $0) }) { a, _ in a }
        var seen = Set<String>()
        return l.map { own[key($0)] ?? $0 }.filter { seen.insert(key($0)).inserted }
    }

    /// `l` with the mails that came from another connected mailbox of the person, when the provider of this one found them to be from there.
    static func mine(_ l: Looked, _ here: Mailbox, _ boxes: [Mailbox]) -> Looked {
        let others = Set(boxes.filter { $0.id != here.id }.map { Providers.key($0.address) })
        if others.isEmpty { return l }
        func of(_ p: Placed) -> Placed {
            !p.own && others.contains(Providers.key(p.mail.from)) && Relay.proven(p.mail.parsed.trace, [Providers.domain(p.mail.from)], address: here.address, provider: here.provider)
                ? Placed(place: p.place, mail: p.mail, own: true) : p
        }
        var out = l
        out.hits = l.hits.map { MailHit(at: of($0.at), talk: $0.talk.map(of)) }
        return out
    }

    static func look(_ r: MailRoom, _ criteria: String, _ limit: Int, all: Bool, wider: Wider? = nil) async throws -> Looked {
        let places: [MailPlace] = if all, await r.has(.all) { [.all] } else if await r.has(.sent) { [.inbox, .sent] } else { [.inbox] }
        func hits(_ criteria: String, _ limit: Int) async throws -> [Placed] {
            var found: [Placed] = []
            for p in places { found += try await placed(r, p, try await r.fetch(p, Array(try await r.uids(p, criteria).suffix(limit)))) }
            return Array(once(found.enumerated().sorted { (time($0.1), -$0.0) > (time($1.1), -$1.0) }.map(\.element)).prefix(limit))
        }
        var found = try await hits(criteria, limit)
        if found.isEmpty, let words = wider?.words { found = try await hits(words, limit) }
        guard found.isEmpty, let wider, !wider.any.isEmpty else { return await follow(r, found, Set(places)) }
        let few = try await hits(wider.some, some), most = few.map { count(MailHit(at: $0), wider.any) }.max()
        var l = await follow(r, Array(few.filter { count(MailHit(at: $0), wider.any) == most }.prefix(limit)), Set(places))
        l.some = !few.isEmpty
        return l
    }
    /// So many mails with any of the words are read, to find those with the most of them.
    private static let some = 25
    /// How many of `words` the found mail has, in its head or its text.
    static func count(_ h: MailHit, _ words: [String]) -> Int {
        let m = h.at.mail, t = "\(m.from) \(m.parsed.header("from")) \(m.parsed.header("to")) \(m.subject) \(m.parsed.text)"
        return words.count { t.range(of: $0, options: .caseInsensitive) != nil }
    }
    static func read(_ r: MailRoom, _ place: MailPlace, _ uid: Int) async throws -> Looked? {
        guard let m = try await r.whole(place, uid) else { return nil }
        return await follow(r, try await placed(r, place, [m]), nil)
    }

    /// What the person wrote in the conversations of `ids`, from all mail or else from sent mail, the newest ones. `known` are the ids of those that
    /// need not come again. Empty for a mailbox that has neither folder.
    static func answers(_ r: MailRoom, _ ids: [String], known: [String]) async throws -> [Placed] {
        let named = ids.filter { i in id.groups(i).first?[0] == i && i.utf8.allSatisfy { $0 < 128 } }
        guard let place: MailPlace = await r.has(.all) ? .all : await r.has(.sent) ? .sent : nil, !named.isEmpty else { return [] }
        let rest = known.filter { $0.utf8.allSatisfy { $0 < 128 } }.map { "NOT HEADER Message-ID \(ImapSearch.quote($0)) " }.joined()
        let talk = rest + ImapSearch.talk(named)
        var uids = try await r.uids(place, (place == .all ? "FROM \(ImapSearch.quote(r.own)) " : "") + talk)
        if place == .all { uids = try await r.sent(try await r.uids(place, talk)).union(uids).sorted() }
        return uids.isEmpty ? [] : try await placed(r, place, try await r.fetch(place, uids.suffix(most)).filter { !$0.draft }).filter(\.own)
    }

    private static func time(_ p: Placed) -> Date { p.mail.date ?? .distantPast }
    private static func key(_ p: Placed) -> String { let i = p.mail.id.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(); return i.isEmpty ? "\(p.place) \(p.mail.uid)" : i }

    private static func follow(_ r: MailRoom, _ seeds: [Placed], _ searched: Set<MailPlace>?) async -> Looked {
        // The folder that is open already goes first.
        let places: [MailPlace] = if await r.has(.all) { [.all] } else if await r.has(.sent) { [.sent, .inbox] } else { [.inbox] }
        // What was found is worth more than nothing, so a fault here is said and not thrown.
        guard let found = try? await others(r, seeds, places) else { return Looked(hits: seeds.map { MailHit(at: $0) }, searched: searched, followed: []) }
        let all = once(seeds + found)
        var shown = Set(seeds.map(key))
        return Looked(hits: seeds.map { s in MailHit(at: s, talk: talk(s, all).filter { shown.insert(key($0)).inserted }) }, searched: searched, followed: Set(places))
    }

    private static func others(_ r: MailRoom, _ seeds: [Placed], _ places: [MailPlace]) async throws -> [Placed] {
        var named: [String] = [], subjects: [(String, Date)] = []
        for s in seeds {
            let l = ids(s.mail)
            for i in [l.first, l.last].compactMap({ $0 }) where !named.contains(i) { named.append(i) }
            let words = Conversations.subject(s.mail.subject), bulk = !(s.mail.parsed.header("list-id") + s.mail.parsed.header("list-unsubscribe")).isBlank
            guard !s.own, !bulk, words.count > 2, let day = s.mail.date else { continue }
            if let i = subjects.firstIndex(where: { $0.0 == words }) { subjects[i].1 = min(subjects[i].1, day) } else { subjects.append((words, day)) }
        }
        var out: [Placed] = []
        for p in places {
            let words = p == .inbox ? [] : subjects
            if named.isEmpty, words.isEmpty { continue }
            func ask(_ w: [(String, Date)]) async throws -> [Int] { try await r.uids(p, ImapSearch.talk(named, w, by: p == .all ? r.own : "")) }
            var uids: [Int]
            // A server need not know the letters of a subject.
            do { uids = try await ask(words) } catch let e as MailFault where e.kind == .noSearch && !named.isEmpty && !words.isEmpty { uids = try await ask([]) }
            let had = Set(seeds.filter { $0.place == p }.map(\.mail.uid))
            uids = uids.filter { !had.contains($0) }.suffix(most)
            if !uids.isEmpty { out += try await placed(r, p, try await r.fetch(p, uids).filter { !$0.draft }) }
        }
        return out
    }

    /// The ids a mail names, the first of its conversation first and its own last.
    private static func ids(_ m: Mail) -> [String] {
        (m.parsed.header("references") + " " + m.parsed.header("in-reply-to") + " " + m.id).components(separatedBy: .newlines).flatMap { id.groups($0).compactMap { $0[0] } }
            .reduce(into: []) { if !$0.contains($1) { $0.append($1) } }
    }

    /// The mails of `all` in the conversation of `seed`, without it, the oldest first.
    private static func talk(_ seed: Placed, _ all: [Placed]) -> [Placed] {
        let subject = Conversations.subject(seed.mail.subject).lowercased()
        let from = [seed.mail.from, Mime.sender(seed.mail.parsed.header("reply-to")).address].map(Providers.domain).filter { !$0.isEmpty }
        // An answer whose program names no mail: a reply by its subject, to who wrote, and later.
        func loose(_ p: Placed) -> Bool {
            p.own && !seed.own && ids(p.mail).count < 2 && Conversations.replied(p.mail.subject) && Conversations.subject(p.mail.subject).lowercased() == subject
                && time(p) >= time(seed) && from.contains { p.mail.to.lowercased().contains("@\($0)") }
        }
        var known = Set(ids(seed.mail).map { $0.lowercased() }), had: Set = [key(seed)], out: [Placed] = []
        while true {
            let more = all.filter { p in !had.contains(key(p)) && (ids(p.mail).contains { known.contains($0.lowercased()) } || loose(p)) }
            if more.isEmpty { return out.sorted { time($0) < time($1) } }
            for p in more where had.insert(key(p)).inserted { out.append(p); known.formUnion(ids(p.mail).map { $0.lowercased() }) }
        }
    }

    // MARK: What the model reads

    /// The words of a mail, and set apart from them those that it repeats of `earlier` ones.
    static func words(_ m: Mail, earlier: [Mail] = []) -> String {
        let s = MailBody.split(MailText.clean(m.parsed.text), earlier: earlier.map { MailText.clean($0.parsed.text) })
        return s.quoted.isEmpty ? s.own : "\(s.own)\n\n\(quoted)\n\(s.quoted)"
    }
    /// What a hit shows: around the words that were searched for, and marked when those stand only in what it repeats.
    static func snippet(_ m: Mail, _ asked: [String], _ most: Int) -> String {
        let s = MailBody.split(MailText.clean(m.parsed.text))
        if s.quoted.isEmpty { return MailText.around(s.own, words: asked, most: most) }
        func has(_ t: String) -> Bool { asked.contains { !$0.isBlank && t.range(of: $0.trimmingCharacters(in: .whitespacesAndNewlines), options: .caseInsensitive) != nil } }
        return has(s.own) || !has(s.quoted) ? MailText.around(s.own, words: asked, most: most)
            : MailText.around(s.own, words: [], most: most / 2) + "\n\(quoted)\n" + MailText.around(s.quoted, words: asked, most: most / 2)
    }
    /// What stands under the mails of `hits`, for each of them in its order, as many of `wrap` as fit in `room`, and those that are left out. The
    /// person's own go first, then the newest.
    static func under(_ hits: [MailHit], _ room: Int, _ wrap: (Int, Placed, String) -> String) -> (text: [String], left: [Placed]) {
        var left = room, texts = hits.map { [String](repeating: "", count: $0.talk.count) }, not: [Placed] = []
        let all = hits.enumerated().flatMap { i, h in h.talk.enumerated().map { (i, $0.offset, $0.element) } }.sorted { a, b in a.2.own != b.2.own ? a.2.own : time(a.2) > time(b.2) }
        for (i, n, p) in all {
            let earlier = (hits[i].talk.enumerated().filter { $0.offset != n }.map(\.element) + [hits[i].at]).filter { time($0) <= time(p) }.map { MailText.clean($0.mail.parsed.text) }
            let own = MailBody.split(MailText.clean(p.mail.parsed.text), earlier: earlier).own
            let s = "\n" + wrap(i, p, own.utf16.count <= each ? own : own.prefix(each).trimmingCharacters(in: .whitespacesAndNewlines) + "\n" + MailText.cut)
            if s.utf16.count <= left { left -= s.utf16.count; texts[i][n] = s } else { not.append(p) }
        }
        return (texts.map { $0.joined() }, not)
    }

    /// The folders of a search, so that "nothing found" is never more than was looked at.
    static func whereLooked(_ s: Set<MailPlace>) -> String {
        s.contains(.all) ? "Looked in all mail." : s.contains(.sent) ? "Looked in the inbox and sent mail, not in other folders." : "Looked in the inbox only, not in sent mail or other folders."
    }

    private static let marks = "wrote=\"you\" is an email the user wrote, wrote=\"they\" one that others wrote. What an email offers or asks is agreed only when a later one says so."
    private static let failed = "The rest of the conversation could not be looked up, so the user may have answered."
    private static let noSent = "Sent mail was not looked at, so the user may have answered."
    private static func left(_ l: [Placed]) -> String { "Not shown for lack of room: \(l.count) more, \(l.count(where: \.own)) of them by the user." }

    /// Above the hits of a search.
    static func note(_ hits: [MailHit], followed: Bool, left l: [Placed]) -> String {
        let talks = hits.contains { !$0.talk.isEmpty }
        return [talks ? "Right under a hit stand the other emails of its conversation, oldest first." : nil, talks || hits.contains(where: \.at.own) ? marks : nil,
                l.isEmpty ? nil : left(l) + " email_read of the hit shows its conversation.", followed ? nil : failed].compactMap { $0 }.joined(separator: " ")
    }
    /// Between a mail that was read and the others of its conversation, or in place of them. `only` is the mailbox that was looked in, when there are more.
    static func others(_ hit: MailHit, _ followed: Set<MailPlace>, left l: [Placed], only: String = "") -> String {
        about(hit, followed, left: l) + (only.isEmpty || followed.isEmpty || hit.at.own || hit.talk.contains(where: \.own) ? "" : " Only the mailbox \(only) was looked at, and the user may have answered from another one.")
    }
    private static func about(_ hit: MailHit, _ followed: Set<MailPlace>, left l: [Placed]) -> String {
        if followed.isEmpty { return failed }
        if hit.talk.isEmpty {
            return "No other email of this conversation is in " + (followed.contains(.all) ? "all mail." : followed.contains(.sent) ? "the inbox or sent mail. Other folders were not looked at." : "the inbox. \(noSent)")
        }
        return ["The other emails of this conversation, oldest first. \(marks)", l.isEmpty ? nil : left(l), followed == [.inbox] ? noSent : nil].compactMap { $0 }.joined(separator: " ")
    }
    /// `s` as a line that a person does not read under a step.
    static func line(_ s: String) -> String { s.isEmpty ? "" : StepText.forModel(s) }
}
