import Foundation

/// Pure, deterministic merge of term facts per agreement and topic. Newer papers update earlier ones by precedence: person edits win, an
/// agreement that was cancelled keeps its refund and end terms, an explicit replacement keeps a Before line, add-ons stack and survive,
/// explicit contradictions become Compare, web terms fill gaps only, and unlinked facts wait as such. Order comes from source time `at`
/// and `id`, never from read order.
nonisolated enum AgreementTerms {
    struct SourceRef: Equatable, Sendable {
        var id: Int, name: String, date: String, fullDate: String, at: Date, failed: String = ""
        /// False for a mail that somebody sent, so the words can say who it is from.
        var paper = true
    }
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
        /// The mail that cancels this ticket, and why it is this one. Nil for one that stands.
        var mark: TicketCancel.Mark?
        /// The way and the day of a ticket, as far as they are known, when the folder has more than one.
        var trip: [String] = []
        /// "Way out" or "Way back" when a paper says which way the ticket is, else blank.
        var way = ""
        /// The bookings of its papers that do not run because it is cancelled, each with the time until which a booking is meant by that.
        var lost: [Int: Date] = [:]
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
    /// A line that says that the ticket is cancelled.
    private static func cancels(_ l: TermLine) -> Bool { l.fact.effect == TermFact.cancels && (l.fact.topic == "agreement" || l.fact.topic == "notice_cancel.cancel") }
    /// A line that a ticket has of its own, so that its paper is the ticket and not a word about it.
    private static func ofTicket(_ l: TermLine) -> Bool { !cancels(l) && l.entry.fix != .gone }
    /// The person took the line out or corrected it.
    private static func settled(_ l: TermLine) -> Bool { l.entry.fix == .gone || l.entry.fix == .mine }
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
    /// The days on which the cancelled trip starts, without the days of a refund.
    private static func startDays(_ detail: [String: String]) -> Set<Day> { cancelDays(detail.filter { ["start", "window", "departs"].contains($0.key) }) }
    /// Two plain numbers of one train: a mail may write "9001" for "ICE 9001", but "2" is not "9002".
    private static func sameTrain(_ a: String, _ b: String) -> Bool {
        let (long, short) = a.count >= b.count ? (a, b) : (b, a)
        guard !short.isEmpty, long.hasSuffix(short) else { return false }
        return long.dropLast(short.count).last?.isNumber != true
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
        /// The mails that cancel a ticket without saying which, for the decision model and then for the person.
        var cancels: [TicketCancel.Ask] = []
        /// Those that the person is asked: the decision model has nothing more to say about them.
        var questions: [TicketCancel.Ask] { cancels.filter { !$0.fresh } }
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

    /// `told` is what the decision model or the person said about the mails that cancel, see `FolderTold.cancels`.
    static func of(_ entries: [FolderEntry], mails: [FolderMail] = [], zone: TimeZone = .current, told: [CancelTold] = [], link: (TermFact, [String]) -> Bool? = { _, _ in nil }) -> Result {
        let mailById = Dictionary(mails.map { ($0.id, $0) }) { a, _ in a }
        func sourceFor(_ e: FolderEntry) -> SourceRef {
            if let m = mailById[e.mail] {
                return SourceRef(id: m.id, name: SourceLabel.name(m), date: SourceLabel.date(m.at, zone), fullDate: SourceLabel.date(m.at, zone, year: true), at: m.at, failed: m.termsWhy, paper: m.isPaper)
            }
            return SourceRef(id: e.mail, name: "Paper", date: SourceLabel.date(e.at, zone), fullDate: SourceLabel.date(e.at, zone, year: true), at: e.at)
        }
        let lines = entries.filter { $0.kind == .term }.compactMap { e in TermFact.of(e).map { TermLine(entry: e, fact: $0, source: sourceFor(e)) } }
            .sorted { ($0.entry.at, $0.entry.id) < ($1.entry.at, $1.entry.id) }
        let plans = entries.filter { $0.kind == .plan }
        let sourceReplaces = Set(lines.filter { $0.fact.effect == TermFact.replaces }.map { $0.entry.mail })
        let legsBySource = Dictionary(grouping: plans, by: \.mail)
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
        let cancelling = Set(lines.filter(cancels).map(\.entry.mail))
        // The cards that a mail that cancels fits equally well, by the mail and the order.
        var joined: [String: Set<String>] = [:]
        // The tickets that are one paper, as after two folders are put together: they may have been read differently, and are one ticket all the same.
        var copies: [Int: [Int]] = [:]
        for l in Dictionary(grouping: mails.filter { $0.isPaper && !$0.text.isBlank && !cancelling.contains($0.id) }, by: { ["\($0.part ?? 0)", $0.subject, $0.text] }).values where l.count > 1 {
            for m in l { copies[m.id] = l.map(\.id).filter { $0 != m.id } }
        }
        func addGroup(_ base: String, _ id: String, _ line: TermLine) {
            let sig = sigBySource[line.entry.mail] ?? Sig()
            let kind = line.fact.agreementKind.isEmpty ? "other" : line.fact.agreementKind
            if let prior = sourceGroup[line.entry.mail]?[base] ?? (copies[line.entry.mail] ?? []).lazy.compactMap({ sourceGroup[$0]?[base] }).first {
                sourceGroup[line.entry.mail, default: [:]][base] = prior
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
            } else if let h = hit, cancelling.contains(line.entry.mail), !fits.isEmpty, !fits.contains(where: { $0.0 == .same }), !sig.journey.isEmpty {
                // What it prints is of the ticket only when it is clear which one it is.
                joined["\(line.entry.mail) \(base)"] = Set(fits.map(\.1))
                sourceGroup[line.entry.mail, default: [:]][base] = h
                groups[h, default: []].append(line)
                if !line.fact.parties.isBlank, groupParties[h] == nil { groupParties[h] = line.fact.parties }
                return
            } else if let h = hit {
                if cancelling.contains(line.entry.mail), !fits.isEmpty {
                    let same = fits.filter { $0.0 == .same }
                    joined["\(line.entry.mail) \(base)"] = Set((same.isEmpty ? fits : same).map(\.1))
                }
                // "Your return trip is cancelled" does not say of a ticket that it is the way back.
                var add = sig
                if cancels(line), (groupSig[h]?.direction ?? "").isEmpty { add.direction = "" }
                groupSig[h] = merged(groupSig[h] ?? Sig(), add, replace: replaces)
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
            let matches = plans.compactMap { e -> (FolderEntry, Leg, Int)? in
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
            bookingsByKey[k] = plans.compactMap { e in Leg.of(e).map { (e, $0) } }.filter { srcs.contains($0.0.mail) }
        }
        let cancelLines = order.flatMap { groups[$0] ?? [] }.filter(cancels)
        var orderOf: [Int: String] = [:]
        for k in order { for l in groups[k] ?? [] { orderOf[l.entry.id] = groupBase[k] ?? k } }
        let cancelSources = Set(cancelLines.filter { !settled($0) }.map(\.entry.mail))
        /// The cancelled bookings that go with a line that the person took out or corrected, and those that they took out themselves.
        func dropped(_ e: FolderEntry, _ l: Leg) -> Bool {
            if !l.cancelled || e.fix == .mine { return false }
            if e.fix == .gone { return true }
            let own = cancelLines.filter { $0.entry.mail == e.mail }, taken = own.filter(settled), left = own.filter { !settled($0) }, day = FolderCheck.date(e.value)
            func names(_ x: TermLine) -> Bool {
                if !x.fact.leg.isBlank, Leg.plain(x.fact.leg) == Leg.plain(l.number) { return true }
                return day.map { cancelDays(x.fact.detail).contains($0) } ?? false
            }
            return !taken.isEmpty && (left.isEmpty || taken.contains(where: names) && !left.contains(where: names))
        }
        let legs = plans.filter { e in Leg.of(e).map { !dropped(e, $0) } ?? true }
        /// The cancelled bookings that the person took out of a mail that is no ticket itself.
        let takenBookings = plans.compactMap { e -> (FolderEntry, Leg)? in
            guard e.fix == .gone, let l = Leg.of(e), l.cancelled, tickets.contains(l.type), !lines.contains(where: { $0.entry.mail == e.mail && ofTicket($0) }) else { return nil }
            return (e, l)
        }
        /// True when the booking `l` is one of the order `base`.
        func belongs(_ l: Leg, _ base: String) -> Bool {
            order.filter { (groupBase[$0] ?? $0) == base }.compactMap { groupId[$0] }.contains { !l.booking.isBlank && $0 == l.booking || !l.number.isBlank && Leg.plain(l.number) == Leg.plain($0) }
        }
        /// The person took out or corrected a cancellation of the order `base` that another mail said before `e`, and no later mail undoes that.
        func takenBefore(_ base: String, _ e: FolderEntry) -> Bool {
            let words = cancelLines.filter { settled($0) && orderOf[$0.entry.id] == base }.map(\.entry) + takenBookings.filter { belongs($0.1, base) }.map(\.0)
            return words.contains { $0.mail != e.mail && ($0.at, $0.id) < (e.at, e.id) }
        }
        func cardsOf(_ base: String) -> [String] { order.filter { (groupBase[$0] ?? $0) == base }.sorted() }
        /// The cards of `base` that a ticket stands on, not only a mail that cancels.
        func ticketsOf(_ base: String) -> [String] { cardsOf(base).filter { (groups[$0] ?? []).contains(where: ofTicket) } }
        /// True when an earlier unsettled cancellation of `base` precedes a newer ticket or booking of `base` at or before `at`.
        func rebooked(_ base: String, source: Int, at: Date, bookingsAt: [(FolderEntry, Leg)]) -> Bool {
            let earlier = cancelLines.filter { !settled($0) && orderOf[$0.entry.id] == base && $0.entry.mail != source && $0.entry.at < at }.map(\.entry.at) +
                legs.compactMap { e -> Date? in
                    guard let l = Leg.of(e), l.cancelled, e.fix != .gone, e.mail != source, e.at < at, belongs(l, base) else { return nil }
                    return e.at
                }
            guard let firstCancel = earlier.min() else { return false }
            if ticketsOf(base).contains(where: { k in (groups[k] ?? []).contains { $0.entry.mail != source && ofTicket($0) && $0.entry.at > firstCancel && $0.entry.at <= at } }) { return true }
            return bookingsAt.contains { $0.0.at > firstCancel && $0.0.at <= at }
        }
        /// Bookings of the ticket `k` that no mail cancels.
        func trips(_ k: String) -> [(FolderEntry, Leg)] { (bookingsByKey[k] ?? []).filter { !$0.1.cancelled && !cancelSources.contains($0.0.mail) } }
        /// The tickets of one of `days`.
        func ofDays(_ base: String, _ days: Set<Day>) -> [String] {
            ticketsOf(base).filter { k in
                if let v = span(groupSig[k]?.validity ?? Validity()), let from = Day(v.from), let to = Day(v.to), days.contains(where: { $0 >= from && $0 <= to }) { return true }
                return trips(k).contains { FolderCheck.date($0.0.value).map { days.contains($0) } ?? false }
            }
        }
        /// The tickets with a train of `named`, which are plain numbers.
        func ofTrains(_ base: String, _ named: [String]) -> [String] {
            ticketsOf(base).filter { k in
                trips(k).contains { _, l in let n = Leg.plain(l.number); return !n.isEmpty && named.contains { $0.hasSuffix(n) || n.hasSuffix($0) } }
            }
        }
        /// The tickets of a mail whose day is that of one and whose train is that of another, also when nothing more is known of either.
        func apart(_ base: String, days: Set<Day>, leg: Set<String>) -> Set<String> {
            let day = Set(ofDays(base, days)), train = Set(ofTrains(base, leg.map { Leg.plain($0) }.filter { !$0.isEmpty }))
            return day.isEmpty || train.isEmpty || !day.isDisjoint(with: train) ? [] : day.union(train)
        }
        /// The tickets of `days` when their trains are known and the mail names another one, in `leg`. After a rebooking such a ticket is the new one.
        func otherTrain(_ base: String, days: Set<Day>, leg: Set<String>) -> Set<String> {
            let named = leg.map { Leg.plain($0) }.filter { !$0.isEmpty }
            if days.isEmpty || named.isEmpty { return [] }
            let there = ofDays(base, days)
            let numbers = there.flatMap { k in trips(k).map { Leg.plain($0.1.number) } }.filter { !$0.isEmpty }
            // A mail may write "9001" for "ICE 9001".
            return numbers.isEmpty || named.contains(where: { n in numbers.contains { $0.hasSuffix(n) || n.hasSuffix($0) } }) ? [] : Set(there)
        }
        /// The tickets with a train of `leg` when their days are known and the mail names another one, in `days`.
        func otherDay(_ base: String, days: Set<Day>, leg: Set<String>) -> Set<String> {
            let named = leg.map { Leg.plain($0) }.filter { !$0.isEmpty }
            if days.isEmpty || named.isEmpty { return [] }
            let there = ofTrains(base, named)
            let open = there.contains { k in
                let v = span(groupSig[k]?.validity ?? Validity()), from = v.flatMap { Day($0.from) }, to = v.flatMap { Day($0.to) }
                let own = Set(trips(k).compactMap { FolderCheck.date($0.0.value) })
                if v == nil && own.isEmpty || !own.isDisjoint(with: days) { return true }
                guard let from, let to else { return false }
                return days.contains { $0 >= from && $0 <= to }
            }
            return open ? [] : Set(there)
        }
        /// The tickets that have only the day or only the train that a mail names. `starts` are the `days` without those of a refund.
        func halfway(_ base: String, days: Set<Day>, leg: Set<String>, starts: Set<Day>? = nil) -> Set<String> {
            otherTrain(base, days: days, leg: leg).union(otherDay(base, days: starts ?? days, leg: leg)).union(apart(base, days: days, leg: leg))
        }
        /// The cards of `base` that have one of `days` and one of the numbers `leg`, or as much of it as any card has. Empty when none has any, or
        /// when a ticket has only one of the two, see `halfway`.
        func fitting(_ base: String, days: Set<Day>, leg: Set<String>, starts: Set<Day>? = nil) -> Set<String> {
            let cards = cardsOf(base)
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
            if !both.isEmpty { return both }
            return halfway(base, days: days, leg: numbers, starts: starts).isEmpty ? dayFits.union(legFits) : []
        }
        /// True when the order `base` has one ticket, and that one has another day or another train than the mail names.
        func elsewhere(_ base: String, days: Set<Day>, leg: Set<String>) -> Bool {
            let one = ticketsOf(base)
            guard one.count == 1 else { return false }
            let v = span(groupSig[one[0]]?.validity ?? Validity()), from = v.flatMap { Day($0.from) }, to = v.flatMap { Day($0.to) }
            let own = Set(trips(one[0]).compactMap { FolderCheck.date($0.0.value) })
            let numbers = trips(one[0]).map { Leg.plain($0.1.number) }.filter { !$0.isEmpty }, named = leg.map { Leg.plain($0) }.filter { !$0.isEmpty }
            func fits(_ d: Day) -> Bool {
                if own.contains(d) { return true }
                guard let from, let to else { return false }
                return d >= from && d <= to
            }
            if !days.isEmpty, v != nil || !own.isEmpty, !days.contains(where: fits) { return true }
            // A mail may write "9001" for "ICE 9001".
            return !named.isEmpty && !numbers.isEmpty && !named.contains { n in numbers.contains { $0.hasSuffix(n) || n.hasSuffix($0) } }
        }
        /// The tickets that print the way `direction`, and those that print it or no way at all.
        func byWay(_ base: String, _ direction: String) -> (way: Set<String>, open: Set<String>) {
            // Only what a ticket itself prints says which way it is.
            var ways: [String: Set<String>] = [:]
            for k in ticketsOf(base) { ways[k] = Set((groups[k] ?? []).filter(ofTicket).compactMap { sigBySource[$0.entry.mail]?.direction }.filter { !$0.isEmpty }) }
            let open = Set(ways.filter { $0.value.isEmpty || $0.value.contains(direction) }.keys), way = Set(ways.filter { $0.value.contains(direction) }.keys)
            return (way.isEmpty && open.count == 1 && ways.count > 1 ? open : way, open)
        }
        /// The tickets among `papers` that a line means whose mail prints a way or days that fit the cards `fair`. Nil when it is not clear.
        func printed(_ base: String, _ line: TermLine, _ s: Sig, _ papers: [String], _ fair: Set<String>) -> Set<String>? {
            let f = line.fact, own = gone(line.entry.mail), all = Set(papers)
            let ownDays = Set(own.compactMap { FolderCheck.date($0.0.value) }), ownNumbers = Set(own.map { $0.1.number }.filter { !$0.isBlank })
            let days = cancelDays(f.detail), numbers: Set<String> = f.leg.isBlank ? [] : [f.leg]
            var fits: Set<String> = days.isEmpty && numbers.isEmpty ? [] : fitting(base, days: days, leg: numbers, starts: startDays(f.detail)).intersection(fair)
            for (e, l) in own { fits.formUnion(fitting(base, days: FolderCheck.date(e.value).map { [$0] } ?? [], leg: [l.number]).intersection(all)) }
            if fits.isEmpty, days.isEmpty, numbers.isEmpty, ownDays.isEmpty, ownNumbers.isEmpty {
                // It names no day and no train: the way that it prints, or the days that it is valid.
                fits = fair
                if fits.count > 1, let d = FolderCheck.date(s.validity.start) {
                    let x = fitting(base, days: [d], leg: []).intersection(fits)
                    if !x.isEmpty { fits = x }
                }
                if fits.count > 1, !s.direction.isEmpty {
                    let x = byWay(base, s.direction).way.intersection(fits)
                    if !x.isEmpty { fits = x }
                }
            }
            if elsewhere(base, days: startDays(f.detail).union(ownDays), leg: numbers.union(ownNumbers)) { return nil }
            // Nothing says that one ticket has another day, so an order of one ticket is that one.
            if fits.isEmpty, papers.count == 1 { return all }
            return fits.isEmpty || fits.count > 1 && own.count < 2 ? nil : fits
        }
        func meant(_ base: String, days: Set<Day>, leg: Set<String>) -> Set<String> {
            let fits = fitting(base, days: days, leg: leg)
            return fits.isEmpty ? Set(cardsOf(base)) : fits
        }
        /// The cancelled bookings that mail `s` lists.
        func gone(_ s: Int) -> [(FolderEntry, Leg)] {
            legs.compactMap { e in
                guard e.mail == s, let l = Leg.of(e), l.cancelled else { return nil }
                return (e, l)
            }
        }
        /// The mails that cancel without saying which ticket, with the cards that may be meant.
        var unclear: [Int: Set<String>] = [:]
        func ask(_ source: Int, _ cards: some Sequence<String>) { unclear[source, default: []].formUnion(cards) }
        /// Asks about each booking of `own` that names another train or another day than a ticket, when that ticket is not among `fits`.
        func askOthers(_ source: Int, _ base: String, _ own: [(FolderEntry, Leg)], _ fits: Set<String>) {
            if own.contains(where: { e, l in !halfway(base, days: FolderCheck.date(e.value).map { [$0] } ?? [], leg: [l.number]).isSubset(of: fits) }) { ask(source, ticketsOf(base)) }
        }
        /// The cancelling lines that mark nothing by themselves.
        var silent = Set<Int>()
        /// The mails that speak of a cancellation after the person took one out.
        var personal = Set<Int>()
        var cancelFits: [Int: Set<String>] = [:]
        var moves: [(from: String, to: String, line: TermLine)] = []
        var decided = Set<String>()
        for key in order {
            for line in groups[key] ?? [] {
                let f = line.fact
                if !cancels(line) || settled(line) { continue }
                let base = groupBase[key] ?? key, mail = line.entry.mail
                if tickets.contains(f.agreementKind), takenBefore(base, line.entry) {
                    decided.insert("\(mail) \(base)"); silent.insert(line.entry.id); personal.insert(mail)
                    if !ticketsOf(base).isEmpty { ask(mail, ticketsOf(base)) }
                    continue
                }
                let s = sigBySource[mail] ?? Sig()
                if !s.validity.start.isEmpty || !s.validity.end.isEmpty || !s.journey.isEmpty {
                    let papers = ticketsOf(base), fair = (joined["\(mail) \(base)"] ?? []).intersection(papers)
                    if fair.isEmpty { continue }
                    decided.insert("\(mail) \(base)")
                    guard let fits = printed(base, line, s, papers, fair) else { silent.insert(line.entry.id); ask(mail, papers); continue }
                    askOthers(mail, base, gone(mail), fits)
                    cancelFits[line.entry.id] = fits
                    if let first = papers.first(where: { fits.contains($0) }), first != key { moves.append((from: key, to: first, line: line)) }
                    continue
                }
                if !s.direction.isEmpty && ticketsOf(base).isEmpty { continue }
                decided.insert("\(mail) \(base)")
                let cards = cardsOf(base), own = gone(mail)
                var days = cancelDays(f.detail)
                var legNumbers: Set<String> = f.leg.isBlank ? [] : [f.leg]
                let fromBooking = days.isEmpty && legNumbers.isEmpty
                if fromBooking {
                    days = Set(own.compactMap { FolderCheck.date($0.0.value) })
                    legNumbers = Set(own.map { $0.1.number }.filter { !$0.isBlank })
                }
                let named = !days.isEmpty || !legNumbers.isEmpty, starts = fromBooking ? days : startDays(f.detail)
                var fits: Set<String> = named ? fitting(base, days: days, leg: legNumbers, starts: starts) : []
                if fits.isEmpty, !halfway(base, days: days, leg: legNumbers, starts: starts).isEmpty { silent.insert(line.entry.id); ask(mail, ticketsOf(base)); continue }
                if fits.isEmpty && !s.direction.isEmpty {
                    let (way, open) = byWay(base, s.direction)
                    fits = way
                    if fits.isEmpty { silent.insert(line.entry.id); ask(mail, open); continue }
                }
                if fits.isEmpty, ticketsOf(base).count > 1, !legNumbers.isEmpty || fromBooking && named || f.scope == TermFact.leg {
                    // It names a train or a day that no ticket of the order has, or it speaks of one journey and does not say which.
                    silent.insert(line.entry.id); ask(mail, ticketsOf(base)); continue
                }
                let codeOnly = tickets.contains(f.agreementKind) && !named && s.direction.isEmpty && s.validity.start.isEmpty && s.validity.end.isEmpty && s.journey.isEmpty && own.isEmpty && (f.detail["journey"] ?? "").isBlank && (f.detail["direction"] ?? "").isBlank
                if codeOnly, fits.isEmpty {
                    let ticketsAt = ticketsOf(base).filter { k in (groups[k] ?? []).contains { $0.entry.mail != mail && ofTicket($0) && $0.entry.at <= line.entry.at } }
                    var seenIds = Set<Int>()
                    let ownPlans = order.filter { (groupBase[$0] ?? $0) == base }.flatMap { bookingsByKey[$0] ?? [] }
                    let bookingsAt = (ownPlans + plans.compactMap { e in Leg.of(e).map { (e, $0) } }.filter { belongs($0.1, base) })
                        .filter { seenIds.insert($0.0.id).inserted && $0.1.type == f.agreementKind && !$0.1.cancelled && $0.0.fix != .gone && $0.0.mail != mail && $0.0.at <= line.entry.at }
                    func ride(_ e: FolderEntry, _ l: Leg) -> String { "\(FolderCheck.date(e.value)?.iso ?? "")|\(Leg.plain(l.number))|\(Leg.plain(l.from.name))|\(Leg.plain(l.to.name))" }
                    let manyAt = ticketsAt.count > 1 || Set(bookingsAt.map { FolderCheck.date($0.0.value) }).count > 1 ||
                        Set(bookingsAt.map(\.0.mail)).count > 1 && Set(bookingsAt.map { ride($0.0, $0.1) }).count > 1
                    if manyAt, rebooked(base, source: mail, at: line.entry.at, bookingsAt: bookingsAt) {
                        silent.insert(line.entry.id)
                        if !ticketsOf(base).isEmpty { ask(mail, ticketsOf(base)) }
                        continue
                    }
                }
                if elsewhere(base, days: starts, leg: legNumbers) { silent.insert(line.entry.id); ask(mail, ticketsOf(base)); continue }
                // The line names one train, and the mail lists more cancelled ones.
                var more = false
                if !f.leg.isBlank && !fits.isEmpty {
                    for (e, l) in own where !l.number.isBlank && Leg.plain(l.number) != Leg.plain(f.leg) {
                        let day = FolderCheck.date(e.value)
                        let also = fitting(base, days: day.map { [$0] } ?? [], leg: [l.number])
                        if !also.isEmpty { fits.formUnion(also); more = true } else if day == nil { ask(mail, ticketsOf(base)) }
                    }
                }
                if !fits.isEmpty { askOthers(mail, base, own, fits) }
                if fits.isEmpty || fits.count == cards.count && !more { continue }
                cancelFits[line.entry.id] = fits
                if let first = cards.first(where: { fits.contains($0) }), first != key { moves.append((from: key, to: first, line: line)) }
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
        /// The cards that are cancelled, each with the mails that say so.
        var marks: [String: Set<Int>] = [:]
        func mark(_ key: String, _ source: Int) { marks[key, default: []].insert(source) }
        for base in Set(order.map { groupBase[$0] ?? $0 }).sorted() {
            let cards = cardsOf(base)
            let cardIds = Set(cards.compactMap { groupId[$0] })
            for e in legs {
                guard let l = Leg.of(e), l.cancelled, e.fix != .gone, !decided.contains("\(e.mail) \(base)") else { continue }
                let idBelongs = (!l.booking.isEmpty && cardIds.contains(l.booking)) ||
                    (!l.number.isEmpty && cardIds.contains { Leg.plain(l.number) == Leg.plain($0) })
                if !idBelongs { continue }
                // As a line does: after the person took out a cancellation of this order, it only asks.
                if tickets.contains(l.type), e.fix != .mine, takenBefore(base, e) {
                    personal.insert(e.mail)
                    if !ticketsOf(base).isEmpty { ask(e.mail, ticketsOf(base)) }
                    continue
                }
                let day = FolderCheck.date(e.value)
                let days: Set<Day> = day.map { [$0] } ?? [], numbers: Set<String> = l.number.isEmpty ? [] : [l.number]
                let fits = fitting(base, days: days, leg: numbers), named = !days.isEmpty || !numbers.isEmpty
                // The booking of a ticket itself was changed to cancelled, and no other ticket has that train on that day.
                let own = cancelSources.contains(e.mail) ? [] : cards.filter { k in (groups[k] ?? []).contains { $0.entry.mail == e.mail && ofTicket($0) } }
                let live = !own.isEmpty && cards.contains { k in
                    !own.contains(k) && (bookingsByKey[k] ?? []).contains { o, x in
                        !x.cancelled && (day == nil || FolderCheck.date(o.value) == day) && (l.number.isBlank || Leg.plain(x.number) == Leg.plain(l.number))
                    }
                }
                if !own.isEmpty && !(live && named) { for k in own { mark(k, e.mail) } }
                else if fits.isEmpty && named && ticketsOf(base).count > 1 || elsewhere(base, days: days, leg: numbers) { ask(e.mail, ticketsOf(base)) }
                else { for k in meant(base, days: days, leg: numbers) { mark(k, e.mail) } }
            }
        }
        let checkedSources = mails.filter { $0.place == .inside }.sorted { ($0.at, $0.id) < ($1.at, $1.id) }.map { m in
            SourceRef(id: m.id, name: SourceLabel.name(m), date: SourceLabel.date(m.at, zone), fullDate: SourceLabel.date(m.at, zone, year: true), at: m.at, failed: m.termsWhy, paper: m.isPaper)
        }
        let failedReads = mails.filter { $0.place == .inside && !$0.termsWhy.isBlank }.sorted { ($0.at, $0.id) < ($1.at, $1.id) }.map { m in
            FailedRead(id: m.id, name: SourceLabel.name(m), date: SourceLabel.date(m.at, zone), fullDate: SourceLabel.date(m.at, zone, year: true), reason: m.termsWhy)
        }
        var built: [Agreement] = []
        var wholeCancels: [(base: String, line: TermLine)] = []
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
            for line in sorted {
                let f = line.fact, k = groupKey(f), st = state(k)
                if silent.contains(line.entry.id) { st.removed.append(line); continue }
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
                    if cancels(line) {
                        mark(key, line.entry.mail); st.removed.append(line)
                        if let fits = cancelFits[line.entry.id] {
                            for k in fits { mark(k, line.entry.mail) }
                        } else {
                            let s = sigBySource[line.entry.mail] ?? Sig()
                            if s.validity.start.isEmpty && s.validity.end.isEmpty && s.journey.isEmpty && s.direction.isEmpty {
                                wholeCancels.append((base: groupBase[key] ?? key, line: line))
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
                                   cancelled: false, termsLink: termsLink, sources: lineSources, failedReads: []))
        }
        for c in wholeCancels {
            for a in built where (meta[a.key]?.base ?? a.key) == c.base {
                if (groups[a.key] ?? []).contains(where: { ($0.entry.at, $0.entry.id) <= (c.line.entry.at, c.line.entry.id) }) {
                    mark(a.key, c.line.entry.mail)
                }
            }
        }
        let shortDay = DateFormatter()
        shortDay.locale = Locale(identifier: "en_US_POSIX"); shortDay.timeZone = .gmt; shortDay.dateFormat = "EEE d MMM"
        func dayWords(_ start: String) -> String {
            var cal = Calendar(identifier: .gregorian); cal.timeZone = .gmt
            guard let d = FolderCheck.date(start), let date = cal.date(from: DateComponents(year: d.year, month: d.month, day: d.day, hour: 12)) else { return "" }
            return shortDay.string(from: date)
        }
        var nameOf: [String: String] = [:], wayOf: [String: String] = [:]
        let grouped = Dictionary(grouping: built.filter { tickets.contains($0.kind) && !$0.id.isEmpty }) { "\($0.kind):\(meta[$0.key]?.base ?? $0.key)" }
        for (_, list) in grouped {
            for a in list {
                let dir = meta[a.key]?.direction ?? ""
                let word = dir == "out" ? "Way out" : dir == "back" ? "Way back" : ""
                guard !word.isEmpty else { continue }
                wayOf[a.key] = word
                let day = dayWords(meta[a.key]?.startDay ?? "")
                nameOf[a.key] = [word, day].filter { !$0.isEmpty }.joined(separator: ", ")
            }
        }
        // What was settled about a mail, by the card and the mail.
        var by: [String: String] = [:]
        func said(_ key: String, _ source: Int) -> String { by["\(source) \(key)"] ?? "" }
        let sayers = Dictionary(grouping: lines.map(\.entry) + plans, by: \.mail)
        func first(_ source: Int) -> Date { sayers[source]?.map(\.at).min() ?? .distantPast }
        func ref(_ source: Int) -> SourceRef? { sayers[source]?.first.map(sourceFor) }
        func other(_ key: String, _ source: Int) -> Bool { (groups[key] ?? []).contains { $0.entry.mail != source && ofTicket($0) } }
        let taken = Set(cancelLines.filter(settled).map(\.entry.mail))
        /// What mail `s` says is cancelled, in any wording. Empty when the person took it out.
        func sayingsOf(_ s: Int) -> Set<String> {
            if taken.contains(s) && !cancelSources.contains(s) { return [] }
            var all = Set<String>()
            for l in cancelLines where l.entry.mail == s && !settled(l) {
                let days = cancelDays(l.fact.detail).sorted().map(\.iso).joined(separator: " "), way = (l.fact.detail["direction"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                all.insert([l.fact.agreementKind, plain(l.fact.agreementId), Leg.plain(l.fact.leg), days, way, Leg.plain(l.fact.detail["journey"] ?? "")].joined(separator: "|"))
            }
            for (e, l) in gone(s) where e.fix != .gone {
                all.insert([l.type, Leg.plain(l.number), e.value, Leg.plain(l.from.name.isEmpty ? l.from.code : l.from.name), Leg.plain(l.to.name.isEmpty ? l.to.code : l.to.name), plain(l.booking)].joined(separator: "|"))
            }
            return all
        }
        let sayings: [Int: Set<String>] = Dictionary(uniqueKeysWithValues: sayers.keys.map { ($0, sayingsOf($0)) })
        func says(_ s: Int) -> Set<String> { sayings[s] ?? [] }
        // A mail that says the same as one with an answer has that answer, the word of the person first.
        let answers = told.filter(\.answers), answered = Set(answers.map(\.mail))
        let carried: [CancelTold] = sayers.keys.sorted().filter { !answered.contains($0) && !says($0).isEmpty }.compactMap { s in
            let l = answers.filter { says($0.mail) == says(s) }
            guard var t = l.last(where: { $0.by == CancelTold.you }) ?? l.last else { return nil }
            t.mail = s
            return t
        }
        let settledOnes = carried + told
        // The tickets of which the person said something, and those that stand by it.
        var spoken = Set<String>(), stood: [String] = []
        for t in settledOnes {
            let key = sourceGroup[t.ticket]?[t.order]
            if let key, t.stands || t.answers && t.by == CancelTold.you { spoken.insert(key) }
            if t.stands {
                guard let key else { continue }
                if !stood.contains(key) { stood.append(key) }
                if t.not { marks[key]?.remove(t.mail) }
            } else if !t.answers || says(t.mail).isEmpty { continue }
            // With 0 it is none of the tickets that the question named. What the mail marks by itself was not one of them.
            else if t.ticket != 0, let key {
                mark(key, t.mail); by["\(t.mail) \(key)"] = t.by
                if t.by == CancelTold.you { stood.removeAll { $0 == key } }
            }
        }
        // The person said of a ticket that it stands, so a later mail only asks, also when the model chose it.
        var reopened = Set<Int>()
        for key in stood {
            for s in marks[key] ?? [] where said(key, s) != CancelTold.you {
                marks[key]?.remove(s)
                if said(key, s) == CancelTold.model { reopened.insert(s) } else { ask(s, [key]) }
            }
        }
        // After a word of the person about a ticket, or about a mail that cancels none of them, no model decides on it.
        var anyTicket = settledOnes.contains { $0.answers && $0.ticket == 0 && $0.by == CancelTold.you }
        for l in cancelLines where settled(l) && tickets.contains(l.fact.agreementKind) {
            let own = ticketsOf(orderOf[l.entry.id] ?? "")
            if own.isEmpty { anyTicket = true } else { spoken.formUnion(own) }
        }
        for (_, l) in takenBookings {
            let own = Set(order.map { groupBase[$0] ?? $0 }).filter { belongs(l, $0) }.flatMap(ticketsOf)
            if own.isEmpty { anyTicket = true } else { spoken.formUnion(own) }
        }
        var wantKinds: [Int: Set<String>] = [:]
        for l in cancelLines where cancelSources.contains(l.entry.mail) && tickets.contains(l.fact.agreementKind) { wantKinds[l.entry.mail, default: []].insert(l.fact.agreementKind) }
        for e in legs where e.fix != .gone {
            if let l = Leg.of(e), l.cancelled, tickets.contains(l.type), !l.booking.isBlank || unclear[e.mail] != nil { wantKinds[e.mail, default: []].insert(l.type) }
        }
        func place(_ s: TripSpot) -> String { s.name.isEmpty ? s.code : s.name }
        func booking(_ e: FolderEntry, _ l: Leg) -> String {
            let way = [place(l.from), place(l.to)].filter { !$0.isEmpty }.joined(separator: " to "), people = l.people.map(\.name).joined(separator: ", ")
            return [l.type, l.number, e.value, way, l.booking.isEmpty ? "" : "code \(l.booking)", people.isEmpty ? "" : "for \(people)"].filter { !$0.isEmpty }.joined(separator: ", ")
        }
        /// `code`: the booking code is in the label, since the tickets to choose from have different ones.
        func ticket(_ a: Agreement, code: Bool = true) -> TicketCancel.Ticket? {
            let own = (groups[a.key] ?? []).filter(ofTicket), papers = Set(own.map(\.entry.mail))
            guard let paper = papers.min(by: { (first($0), $0) < (first($1), $1) }) else { return nil }
            let trips = legs.filter { papers.contains($0.mail) && $0.fix != .gone }.compactMap { e in Leg.of(e).map { (e, $0) } }.sorted { ($0.0.value, $0.0.id) < ($1.0.value, $1.0.id) }
            let from = trips.first.map { place($0.1.from) } ?? "", to = trips.last.map { place($0.1.to) } ?? ""
            let journey = own.lazy.compactMap { $0.fact.detail["journey"]?.trimmingCharacters(in: .whitespacesAndNewlines) }.first { !$0.isEmpty } ?? ""
            // A way that ends where it began says nothing.
            let way = !from.isEmpty && !to.isEmpty && Leg.plain(from) != Leg.plain(to) ? "\(from) to \(to)" : journey
            let direction = meta[a.key]?.direction ?? "", word = direction == "out" ? "Way out" : direction == "back" ? "Way back" : ""
            var facts = [a.id.isEmpty ? "" : "booking code \(a.id)", word, a.parties]
            facts += a.effective.prefix(mostFacts).map { "\($0.fact.plainLabel): \($0.fact.summary)" }
            facts += trips.map { booking($0.0, $0.1) }
            facts.append("its mail came on \(ref(paper)?.fullDate ?? "")")
            let trip = [way.isEmpty ? word : way, dayWords(meta[a.key]?.startDay ?? "").replacingOccurrences(of: " ", with: "\u{A0}")].filter { !$0.isEmpty }
            return TicketCancel.Ticket(paper: paper, order: meta[a.key]?.base ?? a.key, key: a.key,
                                       label: (trip + [code ? a.id : ""]).filter { !$0.isEmpty }.joined(separator: ", "), facts: facts.filter { !$0.isEmpty }, trip: trip)
        }
        var cancelAsks: [TicketCancel.Ask] = []
        for (s, kinds) in wantKinds {
            let at = first(s), open = unclear[s]
            if taken.contains(s) && open == nil { continue }
            if !reopened.contains(s), settledOnes.contains(where: { $0.mail == s && $0.answers }) || open == nil && told.contains(where: { $0.mail == s && $0.not }) { continue }
            // A mail that marked a ticket of another paper, or the booking of a ticket itself that was changed, is no question.
            if open == nil && marks.contains(where: { $0.value.contains(s) && (other($0.key, s) || !cancelSources.contains(s)) }) { continue }
            let may = built.filter { a in
                // A ticket that this mail marks already is settled.
                guard tickets.contains(a.kind), other(a.key, s), marks[a.key]?.contains(s) != true else { return false }
                if let open { return open.contains(a.key) }
                return kinds.contains(a.kind) && (groups[a.key] ?? []).contains { $0.entry.mail != s && ofTicket($0) && $0.entry.at <= at }
            }.sorted { (meta[$0.key]?.startDay ?? "", $0.key) < (meta[$1.key]?.startDay ?? "", $1.key) }
            // A ticket that is cancelled already can be the one that is meant, but with no other there is nothing to ask.
            guard may.contains(where: { (marks[$0.key] ?? []).isEmpty }), let mail = ref(s) else { continue }
            var facts = cancelLines.filter { $0.entry.mail == s }.map { l in [l.fact.summary, l.fact.agreementId, l.fact.leg, l.fact.quote].filter { !$0.isBlank }.joined(separator: ", ") }
            facts += gone(s).map { "cancelled: " + booking($0.0, $0.1) }
            let fresh = !told.contains { $0.mail == s } && !personal.contains(s) && !anyTicket && !may.contains { spoken.contains($0.key) }
            cancelAsks.append(TicketCancel.Ask(mail: mail, facts: facts, tickets: may.compactMap { a in ticket(a, code: may.contains { $0.id != a.id }) }, fresh: fresh))
        }
        cancelAsks.sort { ($0.mail.at, $0.mail.id) < ($1.mail.at, $1.mail.id) }
        // Two mails that say the same are one question, and the answer holds for both.
        var asked = Set<Set<String>>()
        cancelAsks = cancelAsks.filter { says($0.mail.id).isEmpty || asked.insert(says($0.mail.id)).inserted }
        func markOf(_ a: Agreement) -> TicketCancel.Mark? {
            func rank(_ s: Int) -> (Int, Date, Int) { (said(a.key, s) == CancelTold.you ? 0 : 1, first(s), s) }
            guard let s = marks[a.key]?.min(by: { rank($0) < rank($1) }), let mail = ref(s) else { return nil }
            let ls = cancelLines.filter { $0.entry.mail == s }, own = gone(s)
            let codes = Set((ls.map(\.fact.agreementId) + own.map { $0.1.booking }).filter { !$0.isBlank }.map(plain))
            let days = ls.reduce(into: Set(own.compactMap { FolderCheck.date($0.0.value) })) { $0.formUnion(cancelDays($1.fact.detail)) }
            let numbers = Set((ls.map(\.fact.leg) + own.map { $0.1.number }).filter { !$0.isBlank }.map { Leg.plain($0) })
            let trips = (bookingsByKey[a.key] ?? []).filter { $0.0.mail != s }, v = span(groupSig[a.key]?.validity ?? Validity())
            var agrees: [String] = []
            if codes.contains(plain(a.id)) { agrees.append("booking code") }
            if days.contains(where: { d in
                if let v, let from = Day(v.from), let to = Day(v.to), d >= from, d <= to { return true }
                return trips.contains { FolderCheck.date($0.0.value) == d }
            }) { agrees.append("day") }
            if trips.contains(where: { !$0.1.number.isBlank && numbers.contains(Leg.plain($0.1.number)) }) { agrees.append(a.kind == "flight" ? "flight number" : "number") }
            return TicketCancel.Mark(mail: mail, ticket: ticket(a)?.paper ?? 0, order: meta[a.key]?.base ?? a.key, by: said(a.key, s), agrees: agrees,
                                     all: (marks[a.key] ?? []).sorted().filter { m in !carried.contains { $0.mail == m } }.map { .init(mail: $0, by: said(a.key, $0)) })
        }
        /// The trains among `then` that mail `s` means. Empty when that is not sure.
        func meantBy(_ base: String, _ s: Int, until: Date, _ then: [(FolderEntry, Leg)]) -> [(FolderEntry, Leg)] {
            let ls = cancelLines.filter { $0.entry.mail == s }, own = gone(s)
            let days = Set(ls.flatMap { startDays($0.fact.detail) } + own.compactMap { FolderCheck.date($0.0.value) })
            let numbers = (ls.map(\.fact.leg) + own.map(\.1.number)).map(Leg.plain).filter { $0.contains(where: \.isNumber) }
            let there = days.isEmpty ? then : then.filter { FolderCheck.date($0.0.value).map(days.contains) == true }
            // A train that is not in the folder says nothing of the others.
            if !numbers.isEmpty, then.contains(where: { !$0.1.number.isBlank }) { return there.filter { t in numbers.contains { sameTrain($0, Leg.plain(t.1.number)) } } }
            if there.count < 2 { return there }
            func way(_ l: TermLine) -> Bool { !(l.fact.detail["direction"] ?? "").isBlank }
            if !numbers.isEmpty || ls.contains(where: { $0.fact.scope == TermFact.leg && !way($0) }) { return [] }
            // One way without its train: not when they are of more days, or when the last one ends where the first one began.
            let inOrder = there.sorted { $0.0.value < $1.0.value }, from = inOrder[0].1.from, to = inOrder[inOrder.count - 1].1.to
            let manyDays = Set(there.map { FolderCheck.date($0.0.value) }).count > 1
            let roundTrip = from.known && to.known && BookingTerms.near(from, to)
            if !ls.contains(where: way) {
                // A code-only mail after a rebooking must not hide multiple distinct bookings under the same code.
                func ride(_ e: FolderEntry, _ l: Leg) -> String { "\(FolderCheck.date(e.value)?.iso ?? "")|\(Leg.plain(l.number))|\(Leg.plain(l.from.name))|\(Leg.plain(l.to.name))" }
                let many = manyDays || roundTrip || Set(there.map(\.0.mail)).count > 1 && Set(there.map { ride($0.0, $0.1) }).count > 1
                return own.isEmpty && numbers.isEmpty && days.isEmpty && many && rebooked(base, source: s, at: until, bookingsAt: then) ? [] : there
            }
            return manyDays || roundTrip ? [] : there
        }
        /// The trains that go with a mark, each with the time until which a booking is meant by it. Only what is sure: a mail that names a train or
        /// a day means only that one, and where it stays open which of several trains is meant, none goes. A train that is hidden though it runs
        /// is worse than one that is still named.
        func lostOf(_ a: Agreement) -> [Int: Date] {
            let trips = (bookingsByKey[a.key] ?? []).filter { $0.1.type == a.kind && !$0.1.cancelled && $0.0.fix != .gone }
            var out: [Int: Date] = [:]
            for s in marks[a.key] ?? [] {
                let at = first(s), chosen = said(a.key, s) == CancelTold.you
                // The ticket that the person chose can have come after the mail that cancels. What was booked after both is a new one.
                let papers = chosen ? settledOnes.filter { $0.mail == s && $0.answers }.compactMap { sayers[$0.ticket]?.map(\.at).max() } : []
                let until = max(at, papers.max() ?? at), then = trips.filter { $0.0.mail != s && $0.0.at <= until }, meant = meantBy(meta[a.key]?.base ?? a.key, s, until: until, then)
                for (e, _) in meant.isEmpty && chosen && then.count == 1 ? then : meant { out[e.id] = max(until, out[e.id] ?? .distantPast) }
            }
            return out
        }
        let own = Set(built.filter { a in tickets.contains(a.kind) && (groups[a.key] ?? []).contains(where: ofTicket) }.map(\.key))
        let agreements = built.map { a -> Agreement in
            var a = a
            let single = built.count == 1
            a.sources = single ? (checkedSources.isEmpty ? a.sources : checkedSources) : (a.sources.isEmpty ? checkedSources : a.sources)
            a.failedReads = single ? failedReads : failedReads.filter { f in a.sources.contains { $0.id == f.id } }
            a.cancelled = !(marks[a.key] ?? []).isEmpty
            a.mark = markOf(a)
            a.name = nameOf[a.key] ?? ""; a.way = wayOf[a.key] ?? ""
            if tickets.contains(a.kind) { a.lost = lostOf(a) }
            if own.count > 1, own.contains(a.key) { a.trip = ticket(a)?.trip ?? [] }
            return a
        }
        return Result(agreements: agreements, unlinked: unlinked.sorted { ($0.entry.at, $0.entry.id) < ($1.entry.at, $1.entry.id) }, failedReads: failedReads, checkedSources: checkedSources, cancels: cancelAsks)
    }
    /// The most terms of a ticket that the decision model compares.
    private static let mostFacts = 12
}
