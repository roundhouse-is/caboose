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
/// `mails` are all it has of mails, by `FolderFit.same`, for another folder that has the same one. `matter` is false for a folder that gathers
/// mails of many matters, such as Your bills: what stands there says nothing about where else a mail belongs.
nonisolated struct FolderKey: Equatable, Sendable {
    var senders: Set<String> = [], numbers: Set<String> = [], ids: Set<String> = [], out: Set<String> = []
    var mails: [String: FolderMail] = [:], matter = true
    /// The `senders` as their addresses are written, to search for: a mail server knows no other way to write one.
    var written: Set<String> = []
    init(senders: Set<String>, numbers: Set<String> = [], ids: Set<String> = [], out: Set<String> = [], written: Set<String>? = nil) { self.senders = senders; self.numbers = numbers; self.ids = ids; self.out = out; self.written = written ?? senders }
    init(_ mails: [FolderMail]) {
        for m in mails where m.place == .inside && !m.isPaper {
            if !m.own { senders.formUnion(FolderFit.senders(m)); written.formUnion(FolderFit.writtenAll(m)) }
            if !m.number.isEmpty { numbers.insert(m.number) }
            ids.formUnion(FolderFit.ids(m))
        }
        out = Set(mails.filter { $0.place == .out && $0.byPerson }.flatMap(FolderFit.ids)).subtracting(ids)
    }
    /// The key of another folder, with its mails.
    static func other(_ mails: [FolderMail], matter: Bool) -> FolderKey {
        var k = FolderKey(mails)
        k.mails = Dictionary(mails.filter { !$0.isPaper }.map { (FolderFit.same($0), $0) }) { _, b in b }; k.matter = matter
        return k
    }
    func with(_ k: FolderKey) -> FolderKey { FolderKey(senders: senders.union(k.senders), numbers: numbers.union(k.numbers), ids: ids.union(k.ids), out: out.union(k.out).subtracting(k.ids), written: written.union(k.written)) }
}

/// Decides what belongs to a folder. The first rule that fits decides, as in the table of docs/architecture/folders.md.
nonisolated enum FolderFit {
    /// Sender and waiting reason key for collapsing duplicate waiting mails of one group.
    struct WaitingGroup: Hashable, Sendable {
        let sender: String
        let why: FolderMail.Why
    }
    /// A waiting mail collapsed behind a representative row of the same sender and reason.
    static let grouped = "grouped:"
    /// Sender and reason for a non-paper waiting row that can own hidden grouped siblings.
    static func waitingGroup(_ m: FolderMail) -> WaitingGroup? {
        guard !m.isPaper, m.place == .waits, let why = m.why else { return nil }
        if case .grouped = why { return nil }
        let key = sender(m.sender)
        return key.isEmpty ? nil : WaitingGroup(sender: key, why: why)
    }
    /// True when `m` is an untouched hidden sibling grouped behind `(sender, why)`.
    static func isGroupedSibling(_ m: FolderMail, sender: String, why: FolderMail.Why) -> Bool {
        !m.isPaper && !m.byPerson && m.place == .out && m.why == .grouped(why.rawValue) && Self.sender(m.sender) == sender
    }

    private static let shared = Providers.all.reduce(into: Providers.microsoft) { $0.formUnion($1.domains) }.union([
        "gmx.de", "gmx.net", "gmx.at", "gmx.ch", "gmx.com", "web.de", "t-online.de", "freenet.de", "aol.com", "mail.com", "proton.me", "protonmail.com", "pm.me", "posteo.de", "mailbox.org",
        "tutanota.com", "zoho.com", "yandex.com", "mail.ru", "orange.fr", "free.fr", "laposte.net", "libero.it", "qq.com", "163.com", "naver.com", "yahoo.co.uk", "yahoo.de", "yahoo.fr", "hotmail.co.uk", "hotmail.de", "hotmail.fr",
    ])

    /// The domain, or the whole address where anybody can have one at that domain.
    static func sender(_ address: String) -> String { named(address, Providers.key) }
    /// All sender keys for `m`: the sender (or forwarder) first, and the original sender of a forward second.
    static func senders(_ m: FolderMail) -> [String] {
        let first = sender(m.sender)
        let orig = m.isPaper ? "" : Forwarded.read(subject: m.subject, text: m.text).sender
        let origKey = orig.isEmpty ? "" : sender(orig)
        var out: [String] = []
        if !first.isEmpty { out.append(first) }
        if !origKey.isEmpty, origKey != first { out.append(origKey) }
        return out
    }
    /// The same to search for: an address with dots is found by one with dots. One with a `+` part is one of a person who also writes without it.
    static func written(_ address: String) -> Set<String> {
        let a = named(address) { $0.trimmingCharacters(in: .whitespaces).lowercased() }
        guard named(address, Providers.key) != a, let at = a.lastIndex(of: "@"), let plus = a[..<at].firstIndex(of: "+") else { return [a] }
        return [a, String(a[..<plus] + a[at...])]
    }
    /// Searchable sender addresses for `m`: the sender (or forwarder) and, for a forward, the original sender too.
    static func writtenAll(_ m: FolderMail) -> Set<String> {
        let orig = m.isPaper ? "" : Forwarded.read(subject: m.subject, text: m.text).sender
        return orig.isEmpty ? written(m.sender) : written(m.sender).union(written(orig))
    }
    private static func named(_ address: String, _ whole: (String) -> String) -> String {
        let d = Providers.domain(address)
        return d.isEmpty || shared.contains(d) ? whole(address) : d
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

    private static func words(_ s: String) -> [String] { s.lowercased().split { !$0.isLetter && !$0.isNumber }.map(String.init) }

    /// Whether the sender is a person of their own: an address where anybody can have one, or one such as ada@lovelace.example of Ada Lovelace.
    /// A person writes about everything, so their address says far less than that of a company.
    static func person(_ m: FolderMail) -> Bool {
        let key = sender(m.sender)
        if key.contains("@") { return true }
        let host = words(key.split(separator: ".").dropLast().last.map(String.init) ?? key), all = words(m.name), name = Set(all).subtracting(host)
        return !host.isEmpty && Set(host).isSubset(of: all) && words(String(m.sender.prefix { $0 != "@" })).contains(where: name.contains)
    }

    private static func rank(_ m: FolderMail) -> Int { switch m.fits { case .yes: 2; case .unsure: 1; default: 0 } }

    /// Where `m` goes when `others` know its sender too, or nil when none of them could have it. The person is asked once, in the folder that it
    /// fits better. In the other one it is out with the reason `two`, and comes back when the first no longer has it.
    private static func two(_ m: FolderMail, _ others: [FolderKey]) -> (place: FolderMail.Place, why: FolderMail.Why?)? {
        let froms = senders(m), also = others.filter { o in froms.contains { o.senders.contains($0) } }, key = same(m)
        if also.allSatisfy({ $0.mails[key].map { $0.place == .out && ($0.byPerson || $0.fits == .no) } ?? false }) { return nil }
        let asked = m.fits != nil && also.filter(\.matter).compactMap { $0.mails[key] }.contains { o in
            o.place == .inside ? o.byPerson || rank(m) < 2 : o.place == .waits && rank(o) >= rank(m)
        }
        return (asked ? .out : .waits, .two)
    }

    /// Whether `m` has no subject and no words of its own, so nobody can say what it is about.
    static func wordless(_ m: FolderMail) -> Bool { Conversations.title(m.subject).isEmpty && FolderRead.fresh(m.text).isBlank }

    /// Whether a no of the model would otherwise discard `m` without a question, though another folder has its sender, the number of the folder
    /// `here` is in it, a `person` names a number, or a company sender stands in `here`.
    static func doubt(_ m: FolderMail, _ here: FolderKey, _ others: [FolderKey]) -> Bool {
        let froms = senders(m)
        return others.contains { o in froms.contains { o.senders.contains($0) } } || here.numbers.contains { has(m, $0) } ||
            !m.number.isEmpty && person(m) || !person(m) && froms.contains(where: here.senders.contains)
    }

    /// Whether no rule has settled a mail: it waits, or another folder asks about it.
    static func open(_ m: FolderMail) -> Bool { !m.byPerson && (m.place == .waits || m.place == .out && m.why == .two) }

    /// Where `m` goes for the folder `here`, and why when it waits. `others` are the other open folders.
    static func place(_ m: FolderMail, _ here: FolderKey, _ others: [FolderKey] = []) -> (place: FolderMail.Place, why: FolderMail.Why?) {
        let thread = ids(m).contains(where: here.ids.contains), known = thread || here.numbers.contains { has(m, $0) }, froms = senders(m)
        if !thread, ids(m).contains(where: here.out.contains) { return (.out, nil) }
        if m.own { return (known ? .inside : .out, nil) }
        if m.failed { return (.waits, .failed) }
        if !froms.contains(where: here.senders.contains) { return (.waits, .sender) }
        if known { return (m.fits == .no || m.fits == .unsure) && !person(m) ? (.waits, .unsure) : (.inside, nil) }
        if others.contains(where: { $0.numbers.contains { has(m, $0) } }) { return (.out, nil) }
        if !m.number.isEmpty, m.fits != .no || !person(m) { return two(m, others).flatMap { $0.place == .out ? $0 : nil } ?? (.waits, .number) }
        if m.newsletter || m.fits == .no { return (.out, nil) }
        return two(m, others) ?? (m.fits == .yes ? (.inside, nil) : (.waits, .unsure))
    }

    /// The sender most of the fitting mails are from, with the number most of those name. Nil when nothing fits for sure.
    static func start(_ mails: [FolderMail]) -> FolderKey? {
        let fit = mails.filter { $0.fits == .yes && !$0.own && !$0.failed && !$0.newsletter }
        func weight(_ l: [FolderMail]) -> (Int, Int, Double) { (l.count, l.count { !$0.number.isEmpty }, -(l.map(\.at).min() ?? .distantPast).timeIntervalSince1970) }
        guard let group = fit.grouped(by: { sender($0.sender) }).max(by: { weight($0.all) < weight($1.all) }) else { return nil }
        func last(_ l: [FolderMail]) -> (Int, Date) { (l.count, l.map(\.at).max() ?? .distantPast) }
        let number = group.all.filter { !$0.number.isEmpty }.grouped(by: \.number).max { last($0.all) < last($1.all) }
        return FolderKey(senders: Set(group.all.flatMap { senders($0) }), numbers: Set([number?.key].compactMap(\.self)), written: Set(group.all.flatMap { writtenAll($0) }))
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
        if m.place == .out { return m.why != .two }
        // A reply of the person's own is inside by its conversation or its number, so it belongs.
        if m.own && m.place == .inside { return false }
        guard let here else { return off }
        if senders(m).contains(where: here.senders.contains) || here.numbers.contains(where: { has(m, $0) }) { return false }
        return m.failed || m.newsletter || off
    }
}
