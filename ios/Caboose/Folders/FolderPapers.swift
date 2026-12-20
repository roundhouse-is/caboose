import Foundation

/// How a paper came into a folder. The names are those of Android, so a backup means the same on both.
/// `document` is one of the app's own documents or files in Library, kept as its words. The raw values are those of Android, for a backup.
nonisolated enum FolderPaper: String, Codable, Sendable { case mail, camera, shared, bill, document = "doc" }

/// A paper as it lies on the phone: `name` in the folder of `FolderFiles`, what it is by its first bytes, and its bytes.
nonisolated struct PaperFile: Codable, Equatable, Sendable {
    static let pdf = "application/pdf", pass = "application/vnd.apple.pkpass"
    var name: String, kind: String, size: Int
    var end: String { Self.ends[kind] ?? "" }
    static let ends = [pdf: "pdf", pass: "pkpass", "image/png": "png", "image/jpeg": "jpg", "image/webp": "webp"]
}

/// The same paper, from one or more mails: `rows` newest first.
nonisolated struct PaperGroup: Identifiable, Equatable, Sendable {
    let rows: [FolderMail]
    var first: FolderMail { rows[rows.count - 1] }
    var latest: FolderMail { rows[0] }
    var file: PaperFile? { latest.file }
    /// How many mails it came with. Papers that the person put in count as one each.
    var mails: Int { Set(rows.map { $0.part ?? -$0.id }).count }
    /// The row whose words were read, for **What it says**.
    var words: FolderMail? { rows.first { !$0.text.isBlank } }
    var id: Int { latest.id }
}

nonisolated extension FolderMail {
    var isPaper: Bool { paper != nil }
    /// The person put this paper in. Nobody else has it, so it is never fetched again.
    var added: Bool { isPaper && part == nil }
}

/// The papers of a folder, as rows of `FolderMail`. So their words are read, checked and shown like those of a mail, each entry points to the
/// paper it comes from, and **Not this** works the same. The rules are those of Android, see docs/architecture/folders.md. `FolderFiles` has
/// the files.
nonisolated enum FolderPapers {
    static let mostMB = 25, roomMB = 500, perMail = 20
    static let most = mostMB << 20, room = roomMB << 20

    /// The names of the files that came with a mail, as the model is told them. A picture that only makes up the mail's looks is left out.
    static func attached(_ files: [Parsed.Attachment]) -> [String] {
        var seen = Set<String>()
        return Array(files.filter { !$0.inline || $0.size >= FolderFiles.photo }.map { String(MailText.header($0.name).prefix(120)) }.filter { !$0.isBlank && seen.insert($0).inserted }.prefix(perMail))
    }

    /// Two who write must not share a request, and a paper of the person is each time somebody else.
    static func writer(_ m: FolderMail) -> String { m.added ? "paper \(m.id)" : m.sender }

    /// Whether `m` can be read for entries: a mail always, a paper when its words are there and its mail was read, so nothing is noted twice.
    static func ready(_ m: FolderMail, _ all: [FolderMail]) -> Bool {
        guard m.isPaper else { return true }
        return m.filed != nil && !m.text.isBlank && (m.added || all.contains { $0.id == m.part && $0.place == .inside && $0.read })
    }
    /// A paper that is out, or whose mail is.
    static func gone(_ m: FolderMail, _ all: [FolderMail]) -> Bool {
        m.isPaper && (m.place != .inside || m.part.map { p in !all.contains { $0.id == p && $0.place == .inside } } ?? false)
    }

    /// The row of the file `name` of the mail `m`. With a reason it is not on the phone and has nothing to read.
    static func of(_ m: FolderMail, _ name: String, _ file: PaperFile?, _ why: FolderMail.Why?, now: Date) -> FolderMail {
        var p = FolderMail()
        p.sender = m.sender; p.name = m.name; p.subject = name; p.at = m.at; p.own = m.own; p.failed = m.failed; p.newsletter = m.newsletter; p.found = m.found
        p.place = .inside; p.paper = .mail; p.part = m.id; p.file = file; p.why = why
        if why != nil { p.filed = now; p.read = true; p.readAt = now }
        return p
    }
    /// The row for the file `name` of the mail `m` whose bytes the folder holds already as `file`. Its words were read with the first, so it is
    /// done.
    static func twin(_ m: FolderMail, _ name: String, _ file: PaperFile, now: Date) -> FolderMail {
        var p = of(m, name, file, nil, now: now)
        p.filed = now; p.read = true; p.readAt = now
        return p
    }

    /// `papers` with the same file once: the same file on the phone, or for files kept before they were shared, the same name, kind and size.
    /// The order of the newest row stays.
    static func groups(_ papers: [FolderMail]) -> [PaperGroup] {
        let l = papers.sorted { ($0.at, $0.id) > ($1.at, $1.id) }
        var named: [String: String] = [:]
        for p in l { if let f = p.file, named[f.name] == nil { named[f.name] = "\(f.size) \(f.kind) \(p.subject.lowercased())" } }
        return l.grouped { p in p.file.flatMap { named[$0.name] } ?? "row \(p.id)" }.map { PaperGroup(rows: $0.all) }
    }

    /// True when `a` and `b` are the same name with or without an ending.
    static func sameName(_ a: String, _ b: String) -> Bool {
        func stem(_ s: String) -> String { (s.contains(".") ? String(s[..<s.lastIndex(of: ".")!]) : s).trimmingCharacters(in: .whitespaces) }
        return a.trimmingCharacters(in: .whitespaces).lowercased() == b.trimmingCharacters(in: .whitespaces).lowercased() || stem(a).lowercased() == stem(b).lowercased()
    }

    /// The title the reading gave the paper `m`, or nil when it has none or only repeats its raw file name.
    static func title(_ m: FolderMail) -> String? {
        let title = (m.title ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        return title.isEmpty || sameName(title, m.subject) ? nil : title
    }

    /// True when `name` says something: without its ending it has four letters or more, and is not a long run of hexadecimal digits and dashes,
    /// as an id is.
    static func named(_ name: String) -> Bool {
        let stem = (name.contains(".") ? String(name[..<name.lastIndex(of: ".")!]) : name).trimmingCharacters(in: .whitespaces)
        return stem.count(where: \.isLetter) >= 4 && !(stem.count >= 12 && stem.allSatisfy { $0.isHexDigit || $0 == "-" || $0 == "_" })
    }

    /// `m` as it is when a new picture has taken its place, or nil when it is no paper that was read poorly. The person decided, so no rule brings it back.
    static func leaving(_ m: FolderMail) -> FolderMail? {
        guard m.isPaper, m.place == .inside, m.reader == .poor else { return nil }
        var o = m; o.place = .out; o.byPerson = true; return o
    }

    /// The row of a paper that the person puts in. It is their word that it belongs.
    static func added(_ how: FolderPaper, _ name: String, _ file: PaperFile?, now: Date, text: String = "") -> FolderMail {
        var p = FolderMail()
        p.subject = name; p.at = now; p.text = text; p.place = .inside; p.byPerson = true; p.paper = how; p.file = file
        if !text.isEmpty { p.filed = now }
        return p
    }

    /// The words of a document of the app as a paper keeps them: what a person reads, without marks or tags.
    static func words(_ kind: DocKind, _ text: String) -> String { MailText.clean(kind == .markdown ? Markdown.plain(text) : kind.words(text)) }
    /// True when a paper with only these words is in the folder already.
    static func has(words: String, in mails: [FolderMail]) -> Bool { mails.contains { $0.added && $0.place == .inside && $0.file == nil && $0.text == words } }

    /// The entries `l` of the paper `p` as they go into the folder. What its mail or another file of it said already is left out. In a paper that
    /// the person found in a drawer, a day that has passed is history and asks for nothing.
    static func fit(_ p: FolderMail, _ l: [FolderEntry], _ mails: [FolderMail], _ all: [FolderEntry], zone: TimeZone) -> [FolderEntry] {
        if p.added {
            let day = Day(p.at, zone)
            func past(_ e: FolderEntry) -> Bool { (e.kind == .step ? FolderCheck.date(e.due) : e.kind == .deadline ? FolderCheck.date(e.value) : nil).map { $0 < day } ?? false }
            return l.map { e in
                guard past(e) else { return e }
                var e = e
                e.kind = .event; e.value = ""; e.due = ""; e.yours = false; e.label = ""
                return e
            }
        }
        let with = Set(mails.filter { $0.part == p.part }.map(\.id)).union(p.part.map { [$0] } ?? [])
        let known = all.filter { !$0.said && !$0.posted && with.contains($0.mail) && $0.mail != p.id }
        return l.filter { e in !known.contains { same($0, e) } }
    }
    private static func same(_ a: FolderEntry, _ b: FolderEntry) -> Bool {
        guard a.kind == b.kind else { return false }
        func plain(_ s: String) -> String { s.filter { $0.isLetter || $0.isNumber }.lowercased() }
        switch a.kind {
        case .money: return FolderCheck.amount(a.value).map { FolderCheck.amount(b.value) == $0 } ?? false
        case .step: return a.yours == b.yours && a.due == b.due && (!a.due.isEmpty || a.label == b.label)
        case .event: return a.words.lowercased() == b.words.lowercased()
        case .appointment:
            // The same start: the day, and the time where both have one.
            guard let d = FolderCheck.date(a.value), d == FolderCheck.date(b.value) else { return false }
            guard let x = FolderCheck.time(a.value), let y = FolderCheck.time(b.value) else { return true }
            return x == y
        default: return plain(a.value) == plain(b.value)
        }
    }

    /// A name for pages from the camera, which have none. `taken` are the names there are.
    static func name(_ day: Day, _ taken: Set<String>) -> String {
        let base = "Scan of \(day.long)"
        guard taken.contains(base) else { return base }
        var n = 2
        while taken.contains("\(base), \(n)") { n += 1 }
        return "\(base), \(n)"
    }
}
