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
        var name = ""
    }
    private struct Validity: Equatable { var start = "", end = "" }
    private struct Route: Hashable { var from: String, to: String }
    private struct Journey: Equatable {
        var routes: Set<Route> = [], texts: Set<String> = []
        var isEmpty: Bool { routes.isEmpty && texts.isEmpty }
    }
    private struct Sig { var validity = Validity(), journey = Journey(), direction = "", startDay = "" }
    private enum Match: Equatable { case same, different, unknown }
    private static let tickets: Set = ["flight", "train", "bus", "boat"]
    private static func earlyDay(_ v: String) -> String {
        let t = v.trimmingCharacters(in: .whitespacesAndNewlines)
        return t.count >= 16 && t.dropFirst(11).prefix(5) == "00:00" ? String(t.prefix(10)) : t
    }
    private static func previousDay(_ iso: String) -> String {
        let parts = iso.split(separator: "-").compactMap { Int($0) }
        guard parts.count == 3 else { return iso }
        var cal = Calendar(identifier: .gregorian); cal.timeZone = TimeZone(identifier: "UTC")!
        let comps = DateComponents(year: parts[0], month: parts[1], day: parts[2], hour: 12)
        guard let date = cal.date(from: comps), let prev = cal.date(byAdding: .day, value: -1, to: date) else { return iso }
        let back = cal.dateComponents([.year, .month, .day], from: prev)
        return String(format: "%04d-%02d-%02d", back.year ?? 0, back.month ?? 0, back.day ?? 0)
    }
    private static func endDay(_ v: String) -> String {
        let s = v.trimmingCharacters(in: .whitespacesAndNewlines)
        if s.count >= 16 && s.dropFirst(11).prefix(5) == "00:00" { return previousDay(String(s.prefix(10))) }
        return s
    }
    private static func cancelDays(_ detail: [String: String]) -> Set<Day> {
        var days = Set<Day>()
        for k in ["start", "window", "departs"] {
            if let v = detail[k], let d = Day(String(earlyDay(v).prefix(10))) { days.insert(d) }
        }
        for k in ["end", "until"] {
            if let v = detail[k], let d = Day(String(endDay(v).prefix(10))) { days.insert(d) }
        }
        return days
    }
    private struct Span { var from: String, to: String }
    private static func span(_ v: Validity) -> Span? {
        if v.start.isEmpty && v.end.isEmpty { return nil }
        let from = v.start.isEmpty ? String(v.end.prefix(10)) : v.start
        let to = v.end.isEmpty ? v.start : String(v.end.prefix(10))
        return Span(from: from, to: to)
    }
    private static func sameValidity(_ a: Validity, _ b: Validity) -> Bool {
        (a.start.isEmpty || b.start.isEmpty || a.start == b.start) && (a.end.isEmpty || b.end.isEmpty || a.end == b.end)
    }
    private static func overlaps(_ a: Validity, _ b: Validity) -> Bool {
        guard let x = span(a), let y = span(b) else { return true }
        return x.from <= y.to && y.from <= x.to
    }
    private static func routeInText(_ text: String, _ route: Route) -> Bool {
        guard !route.from.isEmpty, !route.to.isEmpty else { return false }
        var search = text.startIndex
        while let from = text.range(of: route.from, options: [], range: search..<text.endIndex) {
            if text.range(of: route.to, options: [], range: from.upperBound..<text.endIndex) != nil { return true }
            search = text.index(after: from.lowerBound)
        }
        return false
    }
    private static func routeOrder(_ text: String, _ route: Route) -> Match {
        if route.from.isEmpty || route.to.isEmpty { return .unknown }
        let forward = routeInText(text, route)
        let backward = routeInText(text, Route(from: route.to, to: route.from))
        if forward && backward { return .unknown }
        if forward { return .same }
        if backward { return .different }
        return .unknown
    }
    private static func textsAgainstRoutes(_ texts: Set<String>, _ routes: Set<Route>) -> Match {
        var same = false, different = false
        for text in texts { for route in routes {
            switch routeOrder(text, route) {
            case .same: same = true
            case .different: different = true
            case .unknown: break
            }
        } }
        if same { return .same }
        if different { return .different }
        return .unknown
    }
    private static func swappedPrefixSuffix(_ a: String, _ b: String) -> Bool {
        if a.isEmpty || b.isEmpty { return false }
        let ca = Array(a), cb = Array(b)
        let lim = min(ca.count, cb.count)
        var left = 0
        for k in 1...lim { if Array(ca[0..<k]) == Array(cb[(cb.count - k)..<cb.count]) { left = k } }
        var right = 0
        for k in 1...lim { if Array(ca[(ca.count - k)..<ca.count]) == Array(cb[0..<k]) { right = k } }
        if left == 0 || right == 0 || left + right > lim { return false }
        let middleA = Array(ca[left..<(ca.count - right)])
        let middleB = Array(cb[right..<(cb.count - left)])
        return middleA.count <= 4 && middleB.count <= 4
    }
    private static func textsMatch(_ a: String, _ b: String) -> Match {
        if a == b { return .same }
        if swappedPrefixSuffix(a, b) { return .different }
        return .unknown
    }
    private static func textsAgainstTexts(_ a: Set<String>, _ b: Set<String>) -> Match {
        var different = false
        for x in a { for y in b {
            switch textsMatch(x, y) {
            case .same: return .same
            case .different: different = true
            case .unknown: break
            }
        } }
        return different ? .different : .unknown
    }
    private static func routesAgainstRoutes(_ a: Set<Route>, _ b: Set<Route>) -> Match {
        if a.isEmpty || b.isEmpty { return .unknown }
        return a.isSubset(of: b) || b.isSubset(of: a) ? .same : .different
    }
    private static func sameJourney(_ a: Journey, _ b: Journey) -> Match {
        if a.isEmpty || b.isEmpty { return .unknown }
        let results = [
            textsAgainstTexts(a.texts, b.texts),
            textsAgainstRoutes(a.texts, b.routes),
            textsAgainstRoutes(b.texts, a.routes),
            routesAgainstRoutes(a.routes, b.routes),
        ]
        if results.contains(.same) { return .same }
        if results.contains(.different) { return .different }
        return .unknown
    }
    private static func fit(_ a: Sig, _ b: Sig) -> Match? {
        if !a.direction.isEmpty && !b.direction.isEmpty && a.direction != b.direction { return nil }
        let m = sameJourney(a.journey, b.journey)
        switch m {
        case .different: return nil
        case .same: return overlaps(a.validity, b.validity) ? m : nil
        case .unknown: return sameValidity(a.validity, b.validity) ? m : nil
        }
    }
    private static func merged(_ a: Sig, _ b: Sig, replace: Bool) -> Sig {
        if replace {
            return Sig(validity: b.validity.start.isEmpty && b.validity.end.isEmpty ? a.validity : b.validity,
                       journey: b.journey.isEmpty ? a.journey : b.journey,
                       direction: b.direction.isEmpty ? a.direction : b.direction,
                       startDay: b.startDay.isEmpty ? a.startDay : b.startDay)
        }
        let starts = [a.validity.start, b.validity.start].filter { !$0.isEmpty }.sorted()
        let ends = [a.validity.end, b.validity.end].filter { !$0.isEmpty }.sorted()
        let days = [a.startDay, b.startDay].filter { !$0.isEmpty }.sorted()
        return Sig(validity: Validity(start: starts.first ?? "", end: ends.last ?? ""),
                   journey: Journey(routes: a.journey.routes.union(b.journey.routes), texts: a.journey.texts.union(b.journey.texts)),
                   direction: a.direction.isEmpty ? b.direction : a.direction,
                   startDay: days.first ?? "")
    }
    private static func plain(_ s: String) -> String { s.filter { $0.isLetter || $0.isNumber }.lowercased() }

    struct Result: Equatable, Sendable {
        var agreements: [Agreement], unlinked: [TermLine], failedReads: [FailedRead], checkedSources: [SourceRef]
    }

    private struct GroupKey: Hashable { var scope: String, ref: String, topic: String }
    private static func groupKey(_ f: TermFact) -> GroupKey {
        GroupKey(scope: f.scope, ref: f.scope == TermFact.leg ? f.leg : f.scope == TermFact.item ? f.item : "", topic: f.topic)
    }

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
        let sourceReplaces = Set(lines.filter { $0.fact.effect == TermFact.replaces }.map { $0.entry.mail })
        let legsBySource = Dictionary(grouping: legs, by: \.mail)
        var sigBySource: [Int: Sig] = [:]
        for (sid, ls) in Dictionary(grouping: lines, by: { $0.entry.mail }) {
            var vStart = "", vEnd = ""
            for l in ls where l.fact.topic == "dates_term" || l.fact.topic.hasPrefix("dates_term.") {
                let f = l.fact
                let starts = [f.detail["start"], f.detail["window"]].compactMap { $0 }.filter { !$0.isEmpty }.map { String(earlyDay($0).prefix(10)) }.filter { !$0.isEmpty }.sorted()
                let ends = [f.detail["end"], f.detail["until"]].compactMap { $0 }.filter { !$0.isEmpty }.map(endDay).filter { !$0.isEmpty }.sorted()
                if let s = starts.first, vStart.isEmpty || s < vStart { vStart = s }
                if let e = ends.last, vEnd.isEmpty || e > vEnd { vEnd = e }
            }
            if !vStart.isEmpty && !vEnd.isEmpty && vEnd < vStart { vEnd = vStart }
            let validity = Validity(start: vStart, end: vEnd)
            let orderedLegs = (legsBySource[sid] ?? []).compactMap { e -> (FolderEntry, Leg)? in
                guard let l = Leg.of(e) else { return nil }
                return (e, l)
            }.sorted { (FolderCheck.date($0.0.value)?.iso ?? "", $0.0.id) < (FolderCheck.date($1.0.value)?.iso ?? "", $1.0.id) }
            var routes = Set<Route>()
            for (_, l) in orderedLegs {
                let a = Leg.plain(l.from.name.isEmpty ? l.from.code : l.from.name), b = Leg.plain(l.to.name.isEmpty ? l.to.code : l.to.name)
                if !a.isEmpty && !b.isEmpty { routes.insert(Route(from: a, to: b)) }
            }
            if orderedLegs.count > 1, let first = orderedLegs.first?.1, let last = orderedLegs.last?.1 {
                let a = Leg.plain(first.from.name.isEmpty ? first.from.code : first.from.name), b = Leg.plain(last.to.name.isEmpty ? last.to.code : last.to.name)
                if !a.isEmpty && !b.isEmpty { routes.insert(Route(from: a, to: b)) }
            }
            var texts = Set<String>()
            for l in ls {
                if let j = l.fact.detail["journey"], !j.isEmpty {
                    let t = Leg.plain(j)
                    if !t.isEmpty { texts.insert(t) }
                }
            }
            let direction = ls.compactMap { l -> String? in let d = (l.fact.detail["direction"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased(); return ["out", "back"].contains(d) ? d : nil }.first ?? ""
            let firstLeg = (legsBySource[sid] ?? []).compactMap { FolderCheck.date($0.value)?.iso }.sorted().first
            sigBySource[sid] = Sig(validity: validity, journey: Journey(routes: routes, texts: texts), direction: direction, startDay: validity.start.isEmpty ? (firstLeg ?? "") : validity.start)
        }

        var groups: [String: [TermLine]] = [:], order: [String] = []
        var groupKind: [String: String] = [:], groupId: [String: String] = [:], groupParties: [String: String] = [:]
        var groupBase: [String: String] = [:], groupSig: [String: Sig] = [:]
        var sourceGroup: [Int: [String: String]] = [:]
        func addGroup(_ base: String, _ id: String, _ line: TermLine) {
            let sig = sigBySource[line.entry.mail] ?? Sig()
            let kind = line.fact.agreementKind.isEmpty ? "other" : line.fact.agreementKind
            if let prior = sourceGroup[line.entry.mail]?[base] {
                groups[prior, default: []].append(line)
                if !line.fact.parties.isBlank, groupParties[prior] == nil { groupParties[prior] = line.fact.parties }
                return
            }
            let keys = order.filter { (groupBase[$0] ?? $0) == base }
            let replaces = sourceReplaces.contains(line.entry.mail)
            let fits = tickets.contains(kind) && !replaces ? keys.compactMap { k -> (Match, String)? in
                guard let m = fit(groupSig[k] ?? Sig(), sig) else { return nil }
                return (m, k)
            } : []
            let hit: String?
            if !tickets.contains(kind) {
                hit = keys.first
            } else if replaces {
                let compared = keys.map { ($0, sameJourney(groupSig[$0]?.journey ?? Journey(), sig.journey)) }
                let matched = compared.filter { $0.1 == .same }.map { $0.0 }
                if matched.count == 1 { hit = matched[0] }
                else if !matched.isEmpty { hit = nil }
                else if compared.contains(where: { $0.1 == .different }) { hit = nil }
                else {
                    let byDir = keys.filter { !sig.direction.isEmpty && (groupSig[$0]?.direction ?? "") == sig.direction }
                    let only = keys.count == 1 ? keys[0] : nil
                    let onlyDir = only.flatMap { groupSig[$0]?.direction } ?? ""
                    let opposite = !sig.direction.isEmpty && !onlyDir.isEmpty && onlyDir != sig.direction
                    if byDir.count == 1 { hit = byDir[0] }
                    else if let o = only, !opposite { hit = o }
                    else { hit = nil }
                }
            } else {
                hit = (fits.first { $0.0 == .same } ?? fits.first { $0.0 == .unknown })?.1
            }
            let key = hit ?? (keys.isEmpty ? base : "\(base)#\(keys.count + 1)")
            if hit == nil {
                groupBase[key] = base; groupSig[key] = sig
                groupKind[key] = kind
                groupId[key] = id
            } else if let h = hit {
                groupSig[h] = merged(groupSig[h] ?? Sig(), sig, replace: replaces)
            }
            sourceGroup[line.entry.mail, default: [:]][base] = key
            if groups[key] == nil { groups[key] = []; order.append(key) }
            groups[key]?.append(line)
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
        var bookingsByKey: [String: [(FolderEntry, Leg)]] = [:]
        for k in order {
            let srcs = Set((groups[k] ?? []).map(\.entry.mail))
            bookingsByKey[k] = legs.compactMap { e in Leg.of(e).map { (e, $0) } }.filter { srcs.contains($0.0.mail) }
        }
        let cancelSources = Set(groups.values.flatMap { $0 }.filter { l in
            let f = l.fact
            return f.effect == TermFact.cancels && (f.topic == "agreement" || f.topic == "notice_cancel.cancel") &&
                l.entry.fix != .gone && l.entry.fix != .mine
        }.map(\.entry.mail))
        func cardsOf(_ base: String) -> [String] { order.filter { (groupBase[$0] ?? $0) == base }.sorted() }
        func meant(_ base: String, days: Set<Day>, leg: Set<String>) -> Set<String> {
            let cards = cardsOf(base)
            if cards.isEmpty { return [] }
            let numbers = Set(leg.filter { !$0.isBlank }.map { Leg.plain($0) })
            let evidence = Dictionary(uniqueKeysWithValues: cards.map { k in
                (k, (bookingsByKey[k] ?? []).filter { !$0.1.cancelled && !cancelSources.contains($0.0.mail) })
            })
            let dayFits: Set<String> = days.isEmpty ? [] : Set(cards.filter { k in
                let sp = span(groupSig[k]?.validity ?? Validity())
                let inValidity: Bool = {
                    guard let sp, let from = Day(sp.from), let to = Day(sp.to) else { return false }
                    return days.contains { $0 >= from && $0 <= to }
                }()
                let onBooking = days.contains { d in (evidence[k] ?? []).contains { FolderCheck.date($0.0.value) == d } }
                return inValidity || onBooking
            })
            let legFits: Set<String> = numbers.isEmpty ? [] : Set(cards.filter { k in
                (evidence[k] ?? []).contains { numbers.contains(Leg.plain($0.1.number)) }
            })
            let both = dayFits.intersection(legFits)
            let fits = !days.isEmpty && !numbers.isEmpty && !both.isEmpty ? both : dayFits.union(legFits)
            return !fits.isEmpty && fits.count < cards.count ? fits : Set(cards)
        }
        var cancelFits: [Int: Set<String>] = [:]
        var moves: [(from: String, to: String, line: TermLine)] = []
        var decided = Set<String>()
        for key in order {
            for line in groups[key] ?? [] {
                let f = line.fact
                if f.effect != TermFact.cancels || !(f.topic == "agreement" || f.topic == "notice_cancel.cancel") { continue }
                if line.entry.fix == .gone || line.entry.fix == .mine { continue }
                let s = sigBySource[line.entry.mail] ?? Sig()
                if !s.validity.start.isEmpty || !s.validity.end.isEmpty || !s.journey.isEmpty || !s.direction.isEmpty { continue }
                decided.insert("\(line.entry.mail) \(groupBase[key] ?? key)")
                var days = cancelDays(f.detail)
                var legNumbers: Set<String> = f.leg.isBlank ? [] : [f.leg]
                if days.isEmpty && legNumbers.isEmpty {
                    let own = legs.compactMap { e -> (FolderEntry, Leg)? in
                        guard let l = Leg.of(e), l.cancelled else { return nil }
                        return (e, l)
                    }.filter { $0.0.mail == line.entry.mail }
                    days = Set(own.compactMap { FolderCheck.date($0.0.value) })
                    legNumbers = Set(own.map { $0.1.number }.filter { !$0.isEmpty })
                }
                if days.isEmpty && legNumbers.isEmpty { continue }
                let base = groupBase[key] ?? key
                let cards = cardsOf(base)
                let fits = meant(base, days: days, leg: legNumbers)
                if !fits.isEmpty && fits.count < cards.count {
                    cancelFits[line.entry.id] = fits
                    if let first = cards.first(where: { fits.contains($0) }), first != key { moves.append((from: key, to: first, line: line)) }
                }
            }
        }
        for m in moves {
            groups[m.from]?.removeAll { $0.entry.id == m.line.entry.id && $0.entry.mail == m.line.entry.mail }
            groups[m.to, default: []].append(m.line)
        }
        for k in order where (groups[k] ?? []).isEmpty {
            groups[k] = nil
            if let i = order.firstIndex(of: k) { order.remove(at: i) }
        }
        var bookingCancelledKeys = Set<String>()
        for base in Set(order.map { groupBase[$0] ?? $0 }) {
            let cards = cardsOf(base)
            let cardIds = Set(cards.compactMap { groupId[$0] })
            for e in legs {
                guard let l = Leg.of(e), l.cancelled, !decided.contains("\(e.mail) \(base)") else { continue }
                let idBelongs = (!l.booking.isEmpty && cardIds.contains(l.booking)) ||
                    (!l.number.isEmpty && cardIds.contains { Leg.plain(l.number) == Leg.plain($0) })
                if !idBelongs { continue }
                let days: Set<Day> = FolderCheck.date(e.value).map { [$0] } ?? []
                let numbers: Set<String> = l.number.isEmpty ? [] : [l.number]
                bookingCancelledKeys.formUnion(meant(base, days: days, leg: numbers))
            }
        }
        let checkedSources = mails.filter { $0.place == .inside }.sorted { ($0.at, $0.id) < ($1.at, $1.id) }.map { m in
            SourceRef(id: m.id, name: SourceLabel.name(m), date: SourceLabel.date(m.at, zone), fullDate: SourceLabel.date(m.at, zone, year: true), at: m.at, failed: m.termsWhy)
        }
        let failedReads = mails.filter { $0.place == .inside && !$0.termsWhy.isBlank }.sorted { ($0.at, $0.id) < ($1.at, $1.id) }.map { m in
            FailedRead(id: m.id, name: SourceLabel.name(m), date: SourceLabel.date(m.at, zone), fullDate: SourceLabel.date(m.at, zone, year: true), reason: m.termsWhy)
        }
        var built: [Agreement] = []
        var wholeCancels: [(base: String, at: Date, id: Int)] = []
        var ruleCancelled = Set<String>()
        var meta: [String: (base: String, direction: String, startDay: String)] = [:]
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
                        if let fits = cancelFits[line.entry.id] {
                            ruleCancelled.formUnion(fits)
                        } else {
                            let s = sigBySource[line.entry.mail] ?? Sig()
                            if s.validity.start.isEmpty && s.validity.end.isEmpty && s.journey.isEmpty && s.direction.isEmpty {
                                wholeCancels.append((base: groupBase[key] ?? key, at: line.entry.at, id: line.entry.id))
                            }
                        }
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
            let sig = groupSig[key] ?? Sig()
            meta[key] = (base: groupBase[key] ?? key, direction: sig.direction, startDay: sig.startDay)
            built.append(Agreement(key: key, kind: kind, id: id, parties: parties, effective: effective, history: history, conflicts: conflicts, asks: asks, removed: removed,
                                   cancelled: cancelled || bookingCancelledKeys.contains(key), termsLink: termsLink, sources: lineSources, failedReads: []))
        }
        var wholeCancelled = Set<String>()
        for c in wholeCancels {
            for a in built where (meta[a.key]?.base ?? a.key) == c.base {
                if (groups[a.key] ?? []).contains(where: { ($0.entry.at, $0.entry.id) <= (c.at, c.id) }) {
                    wholeCancelled.insert(a.key)
                }
            }
        }
        let ticketKinds: Set = ["flight", "train", "bus", "boat"]
        let shortDay = DateFormatter()
        shortDay.locale = Locale(identifier: "en_US_POSIX"); shortDay.timeZone = .gmt; shortDay.dateFormat = "EEE d MMM"
        var nameOf: [String: String] = [:]
        let grouped = Dictionary(grouping: built.filter { ticketKinds.contains($0.kind) && !$0.id.isEmpty }) { "\($0.kind):\(meta[$0.key]?.base ?? $0.key)" }
        for (_, list) in grouped {
            for a in list {
                let dir = meta[a.key]?.direction ?? ""
                let word = dir == "out" ? "Way out" : dir == "back" ? "Way back" : ""
                guard !word.isEmpty else { continue }
                var day = ""
                if let d = FolderCheck.date(meta[a.key]?.startDay ?? "") {
                    var cal = Calendar(identifier: .gregorian); cal.timeZone = .gmt
                    if let date = cal.date(from: DateComponents(year: d.year, month: d.month, day: d.day, hour: 12)) { day = shortDay.string(from: date) }
                }
                nameOf[a.key] = [word, day].filter { !$0.isEmpty }.joined(separator: ", ")
            }
        }
        let agreements = built.map { a -> Agreement in
            var a = a
            let single = built.count == 1
            a.sources = single ? (checkedSources.isEmpty ? a.sources : checkedSources) : (a.sources.isEmpty ? checkedSources : a.sources)
            a.failedReads = single ? failedReads : failedReads.filter { f in a.sources.contains { $0.id == f.id } }
            a.cancelled = a.cancelled || wholeCancelled.contains(a.key) || ruleCancelled.contains(a.key)
            a.name = nameOf[a.key] ?? ""
            return a
        }
        return Result(agreements: agreements, unlinked: unlinked.sorted { ($0.entry.at, $0.entry.id) < ($1.entry.at, $1.entry.id) }, failedReads: failedReads, checkedSources: checkedSources)
    }
}
