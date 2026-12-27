import Foundation

extension Sequence {
    /// The groups in the order in which the first of each came.
    nonisolated func grouped<K: Hashable>(by key: (Element) -> K) -> [(key: K, all: [Element])] {
        var at: [K: Int] = [:], out: [(key: K, all: [Element])] = []
        for e in self {
            let k = key(e)
            if let i = at[k] { out[i].all.append(e) } else { at[k] = out.count; out.append((k, [e])) }
        }
        return out
    }
}

/// What a folder knows its mails by. A sender is in `senders` once the person kept a mail of theirs. `out` are the threads they took out whole.
nonisolated struct FolderKey: Equatable, Sendable {
    var senders: Set<String> = [], numbers: Set<String> = [], ids: Set<String> = [], out: Set<String> = []
    init(senders: Set<String>, numbers: Set<String> = [], ids: Set<String> = [], out: Set<String> = []) { self.senders = senders; self.numbers = numbers; self.ids = ids; self.out = out }
    init(_ mails: [FolderMail]) {
        for m in mails where m.place == .inside && !m.isPaper {
            if !m.own { senders.insert(FolderFit.sender(m.sender)) }
            if !m.number.isEmpty { numbers.insert(m.number) }
            ids.formUnion(FolderFit.ids(m))
        }
        out = Set(mails.filter { $0.place == .out && $0.byPerson }.flatMap(FolderFit.ids)).subtracting(ids)
    }
    func with(_ k: FolderKey) -> FolderKey { FolderKey(senders: senders.union(k.senders), numbers: numbers.union(k.numbers), ids: ids.union(k.ids), out: out.union(k.out).subtracting(k.ids)) }
}

/// Decides what belongs to a folder. The first rule that fits decides, as in the table of docs/architecture/folders.md.
nonisolated enum FolderFit {
    private static let shared = Providers.all.reduce(into: Providers.microsoft) { $0.formUnion($1.domains) }.union([
        "gmx.de", "gmx.net", "gmx.at", "gmx.ch", "gmx.com", "web.de", "t-online.de", "freenet.de", "aol.com", "mail.com", "proton.me", "protonmail.com", "pm.me", "posteo.de", "mailbox.org",
        "tutanota.com", "zoho.com", "yandex.com", "mail.ru", "orange.fr", "free.fr", "laposte.net", "libero.it", "qq.com", "163.com", "naver.com", "yahoo.co.uk", "yahoo.de", "yahoo.fr", "hotmail.co.uk", "hotmail.de", "hotmail.fr",
    ])

    /// The domain, or the whole address where anybody can have one at that domain.
    static func sender(_ address: String) -> String {
        let d = Providers.domain(address)
        return d.isEmpty || shared.contains(d) ? Providers.key(address) : d
    }
    static func ids(_ m: FolderMail) -> [String] { (m.refs + [m.messageId]).filter { !$0.isBlank } }

    /// The check of the person's own provider, which stands above any that came with the mail. Only a fail says something: a pass can be forged.
    static func failed(_ results: String) -> Bool {
        func said(_ what: String) -> [String] { Finder(#"(?i)\b\#(what)\s*=\s*(\w+)"#).groups(results).compactMap { $0[1]?.lowercased() } }
        let policy = said("dmarc")
        if policy.contains("fail") { return true }
        if policy.contains("pass") || policy.contains("bestguesspass") { return false }
        let rest = said("dkim") + said("spf")
        return rest.contains("fail") && !rest.contains("pass")
    }

    /// Whether a `number` can be looked for in mails of any age. A year or a short number stands in mails about anything.
    static func far(_ number: String) -> Bool { number.count { $0.isLetter || $0.isNumber } >= 5 }

    static func has(_ m: FolderMail, _ number: String) -> Bool { FolderCheck.has(m.subject, number) || FolderCheck.has(m.text, number) }

    /// Where `m` goes for the folder `here`, and why when it waits. `others` are the other open folders.
    static func place(_ m: FolderMail, _ here: FolderKey, _ others: [FolderKey] = []) -> (place: FolderMail.Place, why: FolderMail.Why?) {
        let thread = ids(m).contains(where: here.ids.contains), known = thread || here.numbers.contains { has(m, $0) }, from = sender(m.sender)
        if !thread, ids(m).contains(where: here.out.contains) { return (.out, nil) }
        if m.own { return (known ? .inside : .out, nil) }
        if m.failed { return (.waits, .failed) }
        if !here.senders.contains(from) { return (.waits, .sender) }
        if known { return (.inside, nil) }
        if others.contains(where: { $0.numbers.contains { has(m, $0) } }) { return (.out, nil) }
        if !m.number.isEmpty { return (.waits, .number) }
        if m.newsletter { return (.out, nil) }
        if others.contains(where: { $0.senders.contains(from) }) { return (.waits, .two) }
        return switch m.fits { case .yes: (.inside, nil); case .no: (.out, nil); default: (.waits, .unsure) }
    }

    /// The sender most of the fitting mails are from, with the number most of those name. Nil when nothing fits for sure.
    static func start(_ mails: [FolderMail]) -> FolderKey? {
        let fit = mails.filter { $0.fits == .yes && !$0.own && !$0.failed && !$0.newsletter }
        func weight(_ l: [FolderMail]) -> (Int, Int, Double) { (l.count, l.count { !$0.number.isEmpty }, -(l.map(\.at).min() ?? .distantPast).timeIntervalSince1970) }
        guard let group = fit.grouped(by: { sender($0.sender) }).max(by: { weight($0.all) < weight($1.all) }) else { return nil }
        func last(_ l: [FolderMail]) -> (Int, Date) { (l.count, l.map(\.at).max() ?? .distantPast) }
        let number = group.all.filter { !$0.number.isEmpty }.grouped(by: \.number).max { last($0.all) < last($1.all) }
        return FolderKey(senders: [group.key], numbers: Set([number?.key].compactMap(\.self)))
    }

    /// Places all `mails` that the person has not decided on. A mail can bring in the rest of its thread, so it goes on until nothing moves,
    /// and the order of `mails` does not matter.
    static func settle(_ mails: [FolderMail], _ start: FolderKey, _ others: [FolderKey] = []) -> [FolderMail] {
        func each(_ f: @escaping (inout FolderMail) -> Void) -> (FolderMail) -> FolderMail { { m in var m = m; if !m.byPerson { f(&m) }; return m } }
        var now = mails.map(each { $0.place = .waits; $0.why = nil })
        while true {
            let key = start.with(FolderKey(now)), next = now.map(each { ($0.place, $0.why) = place($0, key, others) })
            if next == now { return now }
            now = next
        }
    }

    /// What makes two copies one mail.
    static func same(_ m: FolderMail) -> String { m.isPaper ? "paper:\(m.id)" : m.messageId.isBlank ? "\(m.box):\(m.uid):\(m.at.timeIntervalSince1970)" : m.messageId }

    /// Whether the mails that were `found` for a new folder are about the matter that the folder with the mails `old` has already. Their numbers
    /// say it. Where one side has none, most of the mails have to be the same. The names say nothing: a second repair may have the same one.
    static func twin(_ found: [FolderMail], _ old: [FolderMail]) -> Bool {
        func core(_ l: [FolderMail]) -> [FolderMail] { let sure = l.filter { $0.place == .inside }; return sure.isEmpty ? l.filter { $0.place == .waits } : sure }
        let a = FolderKey(found).numbers, b = FolderKey(old).numbers
        if !a.isEmpty, !b.isEmpty { return !Set(a.map { $0.lowercased() }).isDisjoint(with: b.map { $0.lowercased() }) }
        let new = core(found), known = Set(core(old).map(same))
        return !new.isEmpty && new.count { known.contains(same($0)) } * 2 > new.count
    }

    /// A mail that a search found and that has nothing to do with the folder, so the person is not asked about it.
    static func stray(_ m: FolderMail, _ here: FolderKey?) -> Bool {
        let off = m.fits != .yes && m.fits != .unsure
        if m.place == .out { return true }
        // A reply of the person's own is inside by its conversation or its number, so it belongs.
        if m.own && m.place == .inside { return false }
        guard let here else { return off }
        if here.senders.contains(sender(m.sender)) || here.numbers.contains(where: { has(m, $0) }) { return false }
        return m.failed || m.newsletter || off
    }
}
