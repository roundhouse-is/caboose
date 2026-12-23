import Foundation

/// What Tidy up proposes, from the rules and the decision model's sure answers.
enum TidyVerb: String { case move, takeOut, putTogether, split, close
    var word: String { switch self { case .move: "Move"; case .takeOut: "Take out"; case .putTogether: "Put together"; case .split: "Split"; case .close: "Close" } }
}

struct TidyFolder { let folder: Folder, mails: [FolderMail], entries: [FolderEntry] }

struct TidyProposal: Identifiable, Equatable {
    var id: String { key }
    let key: String
    let verb: TidyVerb
    let folderId: UUID, folderName: String
    var mailId = 0
    let title: String
    var meta = ""
    var toId: UUID?
    var toName = ""
    var otherId: UUID?
    var otherName = ""
    var numbers: [String] = []
    let reason: String
    let mark: String
}

/// The questions asked of the decision model. Nil means it did not answer.
struct TidyAsks {
    var belongs: (TidyFolder, FolderMail) async -> Bool? = { _, _ in nil }
    var sameMatter: (TidyFolder, TidyFolder) async -> Bool? = { _, _ in nil }
    var sameMatterGroups: (TidyFolder, [FolderMail], [FolderMail]) async -> Bool? = { _, _, _ in nil }
    var receipt: (TidyFolder, FolderMail) async -> Bool? = { _, _ in nil }
}

/// Tidy up: pure proposals from the rules and the sure answers of the decision model.
enum FolderTidy {
    private static let months = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"]
    static func date(_ d: Date, _ zone: TimeZone) -> String { date(Day(d, zone)) }
    static func date(_ d: Day) -> String { "\(d.day) \(months[d.month - 1])" }
    private static func title(_ m: FolderMail) -> String { let s = Conversations.subject(m.subject); return s.isBlank ? (m.subject.isBlank ? "Mail" : m.subject) : s }
    private static func from(_ m: FolderMail) -> String { m.own ? "You" : (m.name.isBlank ? m.sender : m.name) }
    private static func meta(_ m: FolderMail, _ zone: TimeZone) -> String { "\(from(m)), \(date(m.at, zone))" }

    static func mark(_ f: TidyFolder) -> String {
        var out = "\(f.folder.id.uuidString):\(f.folder.shown):\(f.folder.state.rawValue):"
        for m in f.mails.sorted(by: { $0.id < $1.id }) { out += "\(m.id)/\(m.place.rawValue)\(m.byPerson ? 1 : 0)\(m.messageId)," }
        out += ";"
        for e in f.entries.sorted(by: { $0.id < $1.id }) { out += "\(e.id)/\(e.fix?.rawValue ?? "")\(e.replaced.map(String.init) ?? "")," }
        return out
    }
    static func marks(_ fs: TidyFolder...) -> String { fs.map(mark).joined(separator: "|") }
    static func closeMarker(_ f: TidyFolder) -> String {
        let last = f.mails.filter { $0.place == .inside && !$0.isPaper }.map(\.at).max() ?? .distantPast
        return "\(f.mails.count):\(f.entries.count):\(last.timeIntervalSince1970)"
    }
    private static func numberLabel(_ f: TidyFolder, _ value: String, _ fallback: String) -> String {
        guard let e = FolderPapers.counted(f.mails, f.entries).first(where: { $0.kind == .number && $0.value.caseInsensitiveCompare(value) == .orderedSame }), let l = e.label as String?, !l.isEmpty else { return fallback }
        if l == "phone" || l == "address" { return l }
        return "\(l) number"
    }
    static func tripDays(_ f: TidyFolder, _ zone: TimeZone) -> [Day] {
        let state = FolderState(f.mails, f.entries, zone: zone)
        guard let t = state.trip else { return [] }
        var seen = Set<Day>(), out: [Day] = []
        for d in t.days.map(\.day) + t.stops.flatMap({ [$0.day, $0.endDay].compactMap(\.self) }) where seen.insert(d).inserted { out.append(d) }
        return out.sorted { $0 < $1 }
    }
    static func receiptDateReason(_ day: Day, _ first: Day, _ last: Day, _ today: Day) -> String {
        let showYear = day.year != first.year || first.year != last.year
        func fmt(_ d: Day) -> String { showYear ? "\(date(d)) \(d.year)" : date(d) }
        let range = first.month == last.month && first.year == last.year ? "\(first.day) to \(fmt(last))" : "\(fmt(first)) to \(fmt(last))"
        let tense = last > today ? "is" : "was"
        return "Dated \(fmt(day)); the trip \(tense) \(range)"
    }

    static func doneLine(made: Int, skipped: Int) -> String {
        let base = made == 1 ? "1 change made." : "\(made) changes made."
        let left = skipped == 0 ? "" : skipped == 1 ? " 1 was left: its folder changed." : " \(skipped) were left: their folders changed."
        return base + left
    }

    /// The word for leaving a proposal as it is, the other answer of its row.
    static func keepWord(_ v: TidyVerb) -> String {
        switch v { case .move: "Keep here"; case .takeOut: "Keep in this folder"; case .putTogether: "Keep apart"; case .split: "Keep whole"; case .close: "Keep open" }
    }

    /// The main button, which makes the `changes` and keeps the rest.
    static func makeLabel(changes: Int, keeps: Int) -> String {
        if changes == 0 { return "Keep as it is" }
        if keeps == 0 { return changes == 1 ? "Make 1 change" : "Make \(changes) changes" }
        return "Make \(changes), keep \(keeps)"
    }

    /// The same for VoiceOver, with nothing left to guess.
    static func makeSpoken(changes: Int, keeps: Int) -> String {
        if changes == 0 || keeps == 0 { return makeLabel(changes: changes, keeps: keeps) }
        return "\(changes == 1 ? "Make 1 change" : "Make \(changes) changes"), keep \(keeps) as \(keeps == 1 ? "it is" : "they are")"
    }

    static func doneSummary(_ applied: [TidyVerb], kept: Int = 0) -> String {
        guard !applied.isEmpty || kept > 0 else { return "" }
        let labels: [(TidyVerb, String)] = [(.move, "moved"), (.takeOut, "taken out"), (.putTogether, "put together"), (.split, "split"), (.close, "closed")]
        let parts = labels.compactMap { verb, label -> String? in
            let count = applied.count { $0 == verb }
            return count > 0 ? "\(count) \(label)" : nil
        } + (kept > 0 ? ["\(kept) kept"] : [])
        return parts.isEmpty ? "" : parts.joined(separator: ", ") + "."
    }

    /// The most mails of each answer the person gave that the server's check sees as examples.
    private static let decidedMost = 6

    /// What BELONGS reads. The folder comes first, then the mail, and last the mails the person kept in or took out of this folder, so the
    /// check learns from them. Those change only when the person decides, never from turn to turn.
    static func belongsState(_ f: TidyFolder, _ m: FolderMail) -> JSON {
        let senders = FolderKey(f.mails.filter { $0.id != m.id }).senders.sorted()
        func who(_ x: FolderMail) -> String { x.name.isBlank ? x.sender : "\(x.name) <\(x.sender)>" }
        return .obj(
            ("folder", .obj(("name", .string(f.folder.shown)), ("said", .string(f.folder.said.trimmingCharacters(in: .whitespacesAndNewlines))), ("numbers", .array(FolderPapers.counted(f.mails, f.entries).filter { $0.kind == .number && !$0.gone }.map { .string($0.value) })),
                            ("senders", .array(senders.prefix(12).map { .string($0) })))),
            ("mail", .obj(("subject", .string(m.subject)), ("sender", .string(who(m))), ("known_sender", .bool(senders.contains(FolderFit.sender(m.sender)))), ("text", .string(String(MailText.clean(FolderRead.fresh(m.text)).prefix(600)))))),
            ("decided", .array(decided(f, m).map { d in .obj(("subject", .string(d.subject)), ("sender", .string(who(d))), ("belongs", .bool(d.place == .inside))) }))
        )
    }

    /// The mails of `f` that the person kept in or took out, newest of each first, without `m`.
    static func decided(_ f: TidyFolder, _ m: FolderMail) -> [FolderMail] {
        let mine = f.mails.filter { $0.byPerson && $0.id != m.id && !$0.own && !$0.isPaper && ($0.place == .inside || $0.place == .out) }
            .sorted { $0.at != $1.at ? $0.at > $1.at : $0.id < $1.id }
        return Array(mine.filter { $0.place == .inside }.prefix(decidedMost)) + Array(mine.filter { $0.place == .out }.prefix(decidedMost))
    }
    static func sameMatterState(_ a: TidyFolder, _ b: TidyFolder) -> JSON {
        func one(_ f: TidyFolder) -> JSON { .obj(("name", .string(f.folder.shown)), ("said", .string(f.folder.said)), ("numbers", .array(FolderPapers.counted(f.mails, f.entries).filter { $0.kind == .number && !$0.gone }.map { .string($0.value) }))) }
        return .obj(("first", one(a)), ("second", one(b)))
    }
    static func sameMatterGroupsState(_ f: TidyFolder, _ a: [FolderMail], _ b: [FolderMail]) -> JSON {
        .obj(("folder", .string(f.folder.shown)), ("first", .array(a.prefix(12).map { .string($0.subject) })), ("second", .array(b.prefix(12).map { .string($0.subject) })))
    }

    static func propose(folders: [TidyFolder], focus: UUID? = nil, today: Day, now: Date = .now, zone: TimeZone = .current, asks: TidyAsks = TidyAsks(), excluded: Set<UUID> = []) async -> [TidyProposal] {
        let open = folders.filter { $0.folder.state == .kept && !excluded.contains($0.folder.id) }
        let scope = focus == nil ? open : open.filter { $0.folder.id == focus }
        let keys = Dictionary(folders.map { ($0.folder.id, FolderKey($0.mails)) }, uniquingKeysWith: { a, _ in a })
        func has(_ m: FolderMail, _ n: String) -> Bool { FolderCheck.has(m.subject, n) || FolderCheck.has(m.text, n) }
        var out: [TidyProposal] = []
        var handled = Set<String>()
        func hid(_ f: UUID, _ m: Int) -> String { "\(f.uuidString):\(m)" }

        for f in scope where !f.folder.isHealth {
            let others = open.filter { $0.folder.id != f.folder.id && !$0.folder.isHealth }
            let twins = Set(others.filter { FolderFit.twin(f.mails, $0.mails) }.map(\.folder.id))
            for m in f.mails where !m.isPaper && m.place == .inside && !m.own && !m.byPerson {
                let ownOthers = FolderKey(f.mails.filter { $0.id != m.id })
                var moved = false
                for o in others where !twins.contains(o.folder.id) {
                    let ok = keys[o.folder.id]!
                    guard let n = ok.numbers.first(where: { has(m, $0) }) else { continue }
                    if ownOthers.numbers.contains(where: { has(m, $0) }) { continue }
                    out.append(TidyProposal(key: "move:\(f.folder.id):\(m.id):\(o.folder.id)", verb: .move, folderId: f.folder.id, folderName: f.folder.shown, mailId: m.id, title: title(m), meta: meta(m, zone), toId: o.folder.id, toName: o.folder.shown, reason: "Its \(numberLabel(f, n, "booking number")) \(n) is the one in \(o.folder.shown)", mark: marks(f, o)))
                    handled.insert(hid(f.folder.id, m.id)); moved = true; break
                }
                if moved { continue }
                for o in others where !twins.contains(o.folder.id) {
                    let ok = keys[o.folder.id]!
                    if FolderFit.ids(m).contains(where: ok.ids.contains), !ownOthers.ids.contains(where: { FolderFit.ids(m).contains($0) }) {
                        out.append(TidyProposal(key: "move:\(f.folder.id):\(m.id):\(o.folder.id)", verb: .move, folderId: f.folder.id, folderName: f.folder.shown, mailId: m.id, title: title(m), meta: meta(m, zone), toId: o.folder.id, toName: o.folder.shown, reason: "A reply in a conversation of \(o.folder.shown)", mark: marks(f, o)))
                        handled.insert(hid(f.folder.id, m.id)); moved = true; break
                    }
                }
                if moved { continue }
                let days = tripDays(f, zone)
                if !days.isEmpty {
                    let day = Day(m.at, zone)
                    let plan = FolderPapers.counted(f.mails, f.entries).contains { $0.mail == m.id && $0.kind == .plan }
                    if (day < days.first! || day > days.last!) && !plan {
                        out.append(TidyProposal(key: "takeout:\(f.folder.id):\(m.id)", verb: .takeOut, folderId: f.folder.id, folderName: f.folder.shown, mailId: m.id, title: title(m), meta: meta(m, zone), reason: receiptDateReason(day, days.first!, days.last!, today), mark: marks(f)))
                        handled.insert(hid(f.folder.id, m.id)); continue
                    }
                    if let ans = await asks.receipt(f, m) {
                        if !ans {
                            out.append(TidyProposal(key: "takeout:\(f.folder.id):\(m.id)", verb: .takeOut, folderId: f.folder.id, folderName: f.folder.shown, mailId: m.id, title: title(m), meta: meta(m, zone), reason: "Your server's check: not from this trip", mark: marks(f)))
                        }
                        handled.insert(hid(f.folder.id, m.id)); continue
                    }
                }
                if m.fits == .no { continue }
                guard let here = await asks.belongs(f, m) else { continue }
                if here { continue }
                let sharing = others.filter { o in
                    let ok = keys[o.folder.id]!
                    return ok.senders.contains(FolderFit.sender(m.sender)) || ok.numbers.contains(where: { has(m, $0) })
                }
                var yes: [TidyFolder] = []
                for o in sharing { if await asks.belongs(o, m) == true { yes.append(o) } }
                if yes.count == 1 {
                    let o = yes[0]
                    out.append(TidyProposal(key: "move:\(f.folder.id):\(m.id):\(o.folder.id)", verb: .move, folderId: f.folder.id, folderName: f.folder.shown, mailId: m.id, title: title(m), meta: meta(m, zone), toId: o.folder.id, toName: o.folder.shown, reason: "Your server's check: about \(o.folder.shown), not this trip", mark: marks(f, o)))
                } else if yes.isEmpty {
                    out.append(TidyProposal(key: "takeout:\(f.folder.id):\(m.id)", verb: .takeOut, folderId: f.folder.id, folderName: f.folder.shown, mailId: m.id, title: title(m), meta: meta(m, zone), reason: "Your server's check: not about this folder", mark: marks(f)))
                }
            }
        }

        var pairs: [(TidyFolder, TidyFolder)] = []
        for i in 0..<open.count { for j in (i + 1)..<max(open.count, i + 1) where j < open.count {
            let a = open[i], b = open[j]
            if a.folder.isHealth || b.folder.isHealth { continue }
            if let focus, a.folder.id != focus, b.folder.id != focus { continue }
            pairs.append((a, b))
        } }
        for (a, b) in pairs {
            let ap = FolderJoin.apartKey(a.folder.code, b.folder.code)
            if a.folder.told.apart.contains(ap) || b.folder.told.apart.contains(ap) { continue }
            let ka = keys[a.folder.id]!, kb = keys[b.folder.id]!
            if FolderFit.twin(a.mails, b.mails) {
                let common = ka.numbers.first { n in kb.numbers.contains { $0.caseInsensitiveCompare(n) == .orderedSame } }
                let reason = common.map { "Both have \(numberLabel(a, $0, "case number")) \($0)" } ?? "Most of their mails are the same"
                out.append(TidyProposal(key: "put:\(a.folder.id):\(b.folder.id)", verb: .putTogether, folderId: a.folder.id, folderName: a.folder.shown, title: "With \(b.folder.shown)", toId: a.folder.id, toName: "One folder, \(a.folder.shown)", otherId: b.folder.id, otherName: b.folder.shown, reason: reason, mark: marks(a, b)))
            } else {
                let sender = !ka.senders.isDisjoint(with: kb.senders)
                let num = ka.numbers.contains { n in kb.numbers.contains { $0.caseInsensitiveCompare(n) == .orderedSame } }
                let trips = !Set(tripDays(a, zone)).isDisjoint(with: Set(tripDays(b, zone)))
                if sender || num || trips, await asks.sameMatter(a, b) == true {
                    out.append(TidyProposal(key: "put:\(a.folder.id):\(b.folder.id)", verb: .putTogether, folderId: a.folder.id, folderName: a.folder.shown, title: "With \(b.folder.shown)", toId: a.folder.id, toName: "One folder, \(a.folder.shown)", otherId: b.folder.id, otherName: b.folder.shown, reason: "Your server's check: both are about the same matter", mark: marks(a, b)))
                }
            }
        }

        for f in scope where !f.folder.isHealth {
            let mails = f.mails.filter { !$0.isPaper && $0.place == .inside && !$0.own && !$0.number.isEmpty }
            let groups = mails.grouped { $0.number }.sorted { $0.key < $1.key }
            guard groups.count == 2, groups.allSatisfy({ $0.all.count >= 2 }) else { continue }
            let nums = groups.map(\.key)
            if f.folder.told.splitSkip == nums.joined(separator: ",") { continue }
            guard let ans = await asks.sameMatterGroups(f, groups[0].all, groups[1].all) else { continue }
            if ans { continue }
            let a = groups[0], b = groups[1]
            let each = a.all.count == b.all.count ? "\(a.all.count) mails each: \(a.key) and \(b.key)" : "\(a.all.count) and \(b.all.count) mails: \(a.key) and \(b.key)"
            out.append(TidyProposal(key: "split:\(f.folder.id):\(nums.joined(separator: ","))", verb: .split, folderId: f.folder.id, folderName: f.folder.shown, title: f.folder.shown, toName: "A new folder for each number", numbers: nums, reason: "Two order numbers, \(each)", mark: marks(f)))
        }

        for f in scope where !f.folder.isHealth {
            let state = FolderState(f.mails, f.entries, zone: zone)
            if !state.stepCards.isEmpty { continue }
            let future = state.timeline.contains { e in
                guard e.current else { return false }
                let d: Day?
                if e.kind == .deadline || e.kind == .appointment || e.kind == .plan { d = FolderCheck.date(e.value) } else { d = nil }
                return d.map { $0 >= today } ?? false
            }
            if future { continue }
            let days = tripDays(f, zone)
            var reason: String?
            if let lastDay = days.last, today > lastDay { reason = "The trip ended on \(date(lastDay))" }
            else if let last = f.mails.filter({ $0.place == .inside && !$0.isPaper }).map(\.at).max() {
                let ld = Day(last, zone)
                if !(ld > today.plus(days: -30)) { reason = "Nothing open, no mail since \(date(ld))" }
            }
            guard let reason, f.folder.told.closeSkip != closeMarker(f) else { continue }
            out.append(TidyProposal(key: "close:\(f.folder.id)", verb: .close, folderId: f.folder.id, folderName: f.folder.shown, title: f.folder.shown, toName: "Closed, stays readable", reason: reason, mark: marks(f)))
        }
        return out
    }
}
