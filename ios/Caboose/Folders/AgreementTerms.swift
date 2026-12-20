import Foundation

/// Pure, deterministic merge of term facts per agreement and topic. Newer papers update earlier ones by precedence: person edits win, an
/// agreement that was cancelled keeps its refund and end terms, an explicit replacement keeps a Before line, add-ons stack and survive,
/// explicit contradictions become Compare, web terms fill gaps only, and unlinked facts wait as such. Order comes from source time `at`
/// and `id`, never from read order.
nonisolated enum AgreementTerms {
    struct SourceRef: Equatable, Sendable { var id: Int, name: String, date: String, fullDate: String, at: Date, failed: String = "" }
    struct FailedRead: Equatable, Sendable { var id: Int, name: String, date: String, fullDate: String, reason: String }

    struct TermLine: Equatable, Sendable {
        var entry: FolderEntry, fact: TermFact, source: SourceRef
        var before: [TermLine] = []
        var mine: Bool { entry.fix == .mine }
    }

    struct TermConflict: Equatable, Sendable {
        var topic: String, scope: String, leg: String, item: String, first: TermLine, second: TermLine
    }

    struct Agreement: Equatable, Sendable {
        var key: String, kind: String, id: String, parties: String
        var effective: [TermLine], history: [TermLine], conflicts: [TermConflict]
        var asks: [TermLine], removed: [TermLine], cancelled: Bool
        var termsLink: String, sources: [SourceRef], failedReads: [FailedRead]
    }

    struct Result: Equatable, Sendable {
        var agreements: [Agreement], unlinked: [TermLine], failedReads: [FailedRead], checkedSources: [SourceRef]
    }

    private struct GroupKey: Hashable { var scope: String, ref: String, topic: String }
    private static func groupKey(_ f: TermFact) -> GroupKey {
        GroupKey(scope: f.scope, ref: f.scope == TermFact.leg ? f.leg : f.scope == TermFact.item ? f.item : "", topic: f.topic)
    }
    private static func plain(_ s: String) -> String { s.filter { $0.isLetter || $0.isNumber }.lowercased() }

    private final class State {
        var main: TermLine?
        var conflict: TermLine?
        var mineGone: FolderEntry?
        var before: [TermLine] = []
        var adds: [TermLine] = []
        var asks: [TermLine] = []
        var removed: [TermLine] = []
        var history: [TermLine] = []
    }

    static func of(_ entries: [FolderEntry], mails: [FolderMail] = [], zone: TimeZone = .current, link: (TermFact, [String]) -> Bool? = { _, _ in nil }) -> Result {
        let mailById = Dictionary(mails.map { ($0.id, $0) }) { a, _ in a }
        func sourceFor(_ e: FolderEntry) -> SourceRef {
            if let m = mailById[e.mail] {
                return SourceRef(id: m.id, name: SourceLabel.name(m), date: SourceLabel.date(m.at, zone), fullDate: SourceLabel.date(m.at, zone, year: true), at: m.at, failed: m.termsWhy)
            }
            return SourceRef(id: e.mail, name: "Paper", date: SourceLabel.date(e.at, zone), fullDate: SourceLabel.date(e.at, zone, year: true), at: e.at)
        }
        let lines = entries.filter { $0.kind == .term }.compactMap { e in TermFact.of(e).map { TermLine(entry: e, fact: $0, source: sourceFor(e)) } }
            .sorted { ($0.entry.at, $0.entry.id) < ($1.entry.at, $1.entry.id) }
        let legs = entries.filter { $0.kind == .plan }

        var groups: [String: [TermLine]] = [:], order: [String] = []
        var groupKind: [String: String] = [:], groupId: [String: String] = [:], groupParties: [String: String] = [:]
        func addGroup(_ key: String, _ id: String, _ line: TermLine) {
            if groups[key] == nil { groups[key] = []; order.append(key) }
            groups[key]?.append(line)
            groupKind[key] = line.fact.agreementKind.isEmpty ? "other" : line.fact.agreementKind
            groupId[key] = id
            if !line.fact.parties.isBlank { if groupParties[key] == nil { groupParties[key] = line.fact.parties } }
        }
        func legMatch(_ line: TermLine) -> FolderEntry? {
            let f = line.fact
            guard !f.leg.isBlank else { return nil }
            let want = Leg.plain(f.leg)
            let day0: Day = FolderCheck.date(f.detail["start"] ?? "") ?? mailById[line.entry.mail].map { Day($0.at, zone) } ?? Day(line.entry.at, zone)
            let matches = legs.compactMap { e -> (FolderEntry, Leg, Int)? in
                guard let l = Leg.of(e), Leg.plain(l.number) == want else { return nil }
                let apart = FolderCheck.date(e.value).map { abs(day0.days(to: $0)) } ?? 0
                if apart > 1 { return nil }
                return (e, l, apart)
            }
            return matches.min { ($0.2, $0.0.id) < ($1.2, $1.0.id) }?.0
        }
        var pending: [TermLine] = []
        for line in lines {
            let f = line.fact
            let id = f.agreementId.trimmingCharacters(in: .whitespacesAndNewlines)
            if !id.isEmpty { addGroup("\(f.agreementKind):\(id)", id, line); continue }
            if let matching = legMatch(line), let l = Leg.of(matching) {
                let target = l.booking.isEmpty ? f.leg : l.booking
                addGroup("\(f.agreementKind):\(target)", target, line)
                continue
            }
            if !f.leg.isBlank { addGroup("\(f.agreementKind):\(f.leg)", f.leg, line); continue }
            pending.append(line)
        }
        var senders: [String: Set<String>] = [:]
        for (key, ls) in groups {
            for l in ls {
                if let s = mailById[l.entry.mail]?.sender.lowercased(), !s.isBlank { senders[key, default: []].insert(s) }
            }
        }
        var unlinked: [TermLine] = []
        for line in pending {
            let sender = mailById[line.entry.mail]?.sender.lowercased() ?? ""
            let sameKind = order.filter { groupKind[$0] == line.fact.agreementKind }
            let candidates = sender.isBlank ? [] : sameKind.filter { senders[$0]?.contains(sender) == true }
            if candidates.count == 1, link(line.fact, [groupId[candidates[0]] ?? ""]) == true {
                let pick = candidates[0]
                groups[pick]?.append(line)
                if !line.fact.parties.isBlank, groupParties[pick] == nil { groupParties[pick] = line.fact.parties }
            } else { unlinked.append(line) }
        }
        let checkedSources = mails.filter { $0.place == .inside }.sorted { ($0.at, $0.id) < ($1.at, $1.id) }.map { m in
            SourceRef(id: m.id, name: SourceLabel.name(m), date: SourceLabel.date(m.at, zone), fullDate: SourceLabel.date(m.at, zone, year: true), at: m.at, failed: m.termsWhy)
        }
        let failedReads = mails.filter { $0.place == .inside && !$0.termsWhy.isBlank }.sorted { ($0.at, $0.id) < ($1.at, $1.id) }.map { m in
            FailedRead(id: m.id, name: SourceLabel.name(m), date: SourceLabel.date(m.at, zone), fullDate: SourceLabel.date(m.at, zone, year: true), reason: m.termsWhy)
        }
        var built: [Agreement] = []
        for key in order.sorted() {
            let rawLines = groups[key] ?? []
            let kind = groupKind[key] ?? "other"
            let id = groupId[key] ?? String(key.split(separator: ":", maxSplits: 1).last ?? "")
            let sorted = rawLines.sorted { ($0.entry.at, $0.entry.id) < ($1.entry.at, $1.entry.id) }
            let personalKeys = Set(sorted.filter { $0.fact.effect != TermFact.web }.map { groupKey($0.fact) })
            var states: [GroupKey: State] = [:]
            var stateOrder: [GroupKey] = []
            func state(_ k: GroupKey) -> State {
                if let s = states[k] { return s }
                let s = State(); states[k] = s; stateOrder.append(k); return s
            }
            var cancelled = false
            for line in sorted {
                let f = line.fact, k = groupKey(f), st = state(k)
                if line.entry.fix == .gone {
                    if let m = st.main { st.history.append(m) }
                    st.main = nil; st.conflict = nil; st.adds = []; st.before = []; st.mineGone = line.entry
                    continue
                }
                if line.entry.fix == .mine {
                    if let c = st.main, c.fact.summary != f.summary { st.before.append(c) }
                    st.main = line; st.conflict = nil; st.mineGone = nil
                    continue
                }
                if st.mineGone != nil { st.asks.append(line); continue }
                if let cur = st.main, cur.mine {
                    if plain(cur.fact.summary) != plain(f.summary) { st.asks.append(line) }
                    continue
                }
                switch f.effect {
                case TermFact.adds: st.adds.append(line)
                case TermFact.cancels:
                    if f.topic == "agreement" || f.topic == "notice_cancel.cancel" {
                        cancelled = true; st.removed.append(line)
                    } else {
                        let hit = st.adds.filter { groupKey($0.fact) == k }
                        st.removed.append(contentsOf: hit)
                        st.adds.removeAll { x in hit.contains { $0.entry.id == x.entry.id && $0.entry.at == x.entry.at } }
                        if hit.isEmpty { st.removed.append(line) }
                    }
                case TermFact.web:
                    if personalKeys.contains(k) { continue }
                    if let cur = st.main, plain(cur.fact.summary) != plain(f.summary) { st.history.append(cur) }
                    st.main = line; st.conflict = nil
                case TermFact.replaces:
                    if let cur = st.main, plain(cur.fact.summary) != plain(f.summary) { st.before.append(cur); st.history.append(cur) }
                    st.main = line; st.conflict = nil
                default:
                    if let cur = st.main {
                        if plain(cur.fact.summary) == plain(f.summary) { st.main = line }
                        else if cur.entry.confirmed && line.entry.confirmed { st.adds.append(cur); st.main = line; st.conflict = nil }
                        else { st.conflict = cur; st.main = line }
                    } else { st.main = line; st.conflict = nil }
                }
            }
            var effective: [TermLine] = [], asks: [TermLine] = [], removed: [TermLine] = [], history: [TermLine] = []
            var conflicts: [TermConflict] = []
            for k in stateOrder {
                guard let st = states[k] else { continue }
                if let m = st.main {
                    var line = m
                    if !st.before.isEmpty { line.before = st.before.sorted { ($0.entry.at, $0.entry.id) < ($1.entry.at, $1.entry.id) } }
                    effective.append(line)
                    if let old = st.conflict {
                        conflicts.append(TermConflict(topic: k.topic, scope: k.scope, leg: k.scope == TermFact.leg ? k.ref : "", item: k.scope == TermFact.item ? k.ref : "", first: old, second: m))
                    }
                }
                effective.append(contentsOf: st.adds.sorted { ($0.entry.at, $0.entry.id) < ($1.entry.at, $1.entry.id) })
                asks.append(contentsOf: st.asks); removed.append(contentsOf: st.removed); history.append(contentsOf: st.history)
            }
            var seenSources = Set<Int>()
            let lineSources = (rawLines + asks + removed).map(\.source).filter { seenSources.insert($0.id).inserted }.sorted { ($0.at, $0.id) < ($1.at, $1.id) }
            let termsLink = effective.first { !$0.fact.termsLink.isBlank }?.fact.termsLink ?? ""
            let parties = groupParties[key] ?? rawLines.first { !$0.fact.parties.isBlank }?.fact.parties ?? ""
            let legCancelled = legs.contains { e in
                guard let l = Leg.of(e), l.cancelled else { return false }
                return l.booking == id || Leg.plain(l.number) == Leg.plain(id)
            }
            built.append(Agreement(key: key, kind: kind, id: id, parties: parties, effective: effective, history: history, conflicts: conflicts, asks: asks, removed: removed,
                                   cancelled: cancelled || legCancelled, termsLink: termsLink, sources: lineSources, failedReads: []))
        }
        let agreements = built.map { a -> Agreement in
            var a = a
            let single = built.count == 1
            a.sources = single ? (checkedSources.isEmpty ? a.sources : checkedSources) : (a.sources.isEmpty ? checkedSources : a.sources)
            a.failedReads = single ? failedReads : failedReads.filter { f in a.sources.contains { $0.id == f.id } }
            return a
        }
        return Result(agreements: agreements, unlinked: unlinked.sorted { ($0.entry.at, $0.entry.id) < ($1.entry.at, $1.entry.id) }, failedReads: failedReads, checkedSources: checkedSources)
    }
}
