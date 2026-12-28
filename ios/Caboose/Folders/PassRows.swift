import Foundation

/// A pass often prints a row of labels and the values in the row below: "DEPARTURE BOARDING ARRIVAL" over "14:10 13:30 15:25". Here each value
/// gets its label back. A row that does not say clearly which value belongs to which label gives nothing, so what a model read of it stays a question.
nonisolated enum PassRows {
    private enum Kind: String {
        case depart = "DEPARTURE", board = "BOARDING", close = "GATE CLOSES", arrive = "ARRIVAL", gate = "GATE", seat = "SEAT", terminal = "TERMINAL", other = ""
        var timed: Bool { [.depart, .board, .close, .arrive].contains(self) }
    }
    /// What a pass says of its times, in minutes of the day.
    struct Told {
        let leaves: Int, boards: Int?, closes: Int?, lands: Int?
        /// True when `t` is one of its other times.
        func other(_ t: Int) -> Bool { t != leaves && (t == boards || t == closes || t == lands) }
    }
    private enum Value { case time(Int), code(String) }

    private static let departs: Set = ["departure", "departs", "depart", "dep", "abflug", "abfahrt", "vertrek", "partenza", "partida", "salida", "avgang", "afgang"]
    private static let arrives: Set = ["arrival", "arrives", "arrive", "arr", "arrivee", "ankunft", "landung", "aankomst", "arrivo", "llegada", "chegada", "ankomst"]
    private static let boards: Set = ["boarding", "einstieg", "einsteigen", "embarque", "embarquement", "imbarco", "instappen", "ombordstigning"]
    private static let closes: Set = ["closes", "closing", "closed", "schliesst"]
    private static let gates: Set = ["gate", "flugsteig", "porte", "puerta", "uscita", "utgang"]
    private static let seatWords = ["seat", "sitz", "sitzplatz", "platz", "siege", "asiento", "posto", "stoel", "plass"]
    private static let terminals: Set = ["terminal"]
    /// They say what kind of time the label before them has.
    private static let times: Set = ["time", "uhrzeit", "zeit", "hora", "heure", "ora", "tijd", "tid"]
    private static let fillers: Set = ["local", "scheduled", "est", "estimated", "planned"]
    /// After "boarding" they make it a column that has no time.
    private static let groups: Set = ["group", "zone", "pass", "card", "gruppe", "groupe", "grupo", "gruppo"]
    private static let others: Set = ["flight", "date", "class", "cabin", "from", "to", "sequence", "seq", "booking", "reference", "ref", "pnr", "name", "passenger", "status", "number", "no", "nr",
        "flug", "datum", "klasse", "von", "nach", "vol", "vuelo", "volo", "fecha", "data", "classe", "clase", "row", "ticket"]

    private static let word = Finder(#"\p{L}+"#), blank = Finder(#"\S+"#)
    private static func words(_ line: String) -> [String] { word.groups(line).map { PlanCheck.plainWord($0[0] ?? "").replacingOccurrences(of: "ß", with: "ss") } }

    /// The labels of a row that has nothing else, or nil.
    private static func labels(_ line: String) -> [Kind]? {
        if line.contains(where: \.isNumber) { return nil }
        var out: [Kind] = [], named = false
        for w in words(line) {
            let last = out.last; var new: Kind?
            if departs.contains(w) { new = .depart } else if arrives.contains(w) { new = .arrive } else if boards.contains(w) { new = .board }
            else if gates.contains(w) { new = .gate } else if seatWords.contains(w) { new = .seat } else if terminals.contains(w) { new = .terminal }
            else if closes.contains(w) {
                guard last == .gate || last == .board else { return nil }
                out[out.count - 1] = .close
            } else if groups.contains(w) {
                if last == .board { out[out.count - 1] = .other } else { new = .other }
            } else if times.contains(w) {
                // A time that no label explains could be any.
                guard last?.timed == true || named && last == nil else { return nil }
            } else if others.contains(w) { new = .other } else if !fillers.contains(w) { return nil }
            if let new, new != last || new == .other { out.append(new) }
            named = true
        }
        return out.isEmpty ? nil : out
    }

    /// True when `line` has times and nothing else, so it can go on with the row above it.
    private static func bare(_ line: String) -> Bool {
        let rest = NSMutableString(string: line)
        for t in PlanCheck.timesIn(line) { rest.replaceCharacters(in: t.at, with: String(repeating: " ", count: t.at.length)) }
        return words(rest as String).allSatisfy { $0 == "uhr" || fillers.contains($0) }
    }

    /// The values of `row`, where a day and a time are one each. A time is "#".
    private static func values(_ row: String) -> [String] {
        var chars = Array(row.utf16); let line = row as NSString
        func hide(_ r: NSRange, _ c: UInt16) { for n in r.location..<min(chars.count, r.upperBound) { chars[n] = n == r.location ? c : 0 } }
        for d in FolderDates.find(row) { hide(d.at, 126) }
        for t in PlanCheck.timesIn(row) { hide(NSRange(location: t.at.location, length: (line.substring(with: t.at).replacing(/\s+$/, with: "") as NSString).length), 35) }
        return blank.groups(String(decoding: chars.filter { $0 != 0 }, as: UTF16.self)).compactMap { $0[0] }
    }

    /// True when no column of `labels` can be empty in `row`: a seat like 12:30 would else be the time of an empty one.
    private static func full(_ labels: [Kind], _ row: String) -> Bool {
        if labels.allSatisfy(\.timed) { return bare(row) }
        let v = values(row)
        return v.count >= labels.count && (labels.first?.timed != true || v.first?.hasPrefix("#") == true) && (labels.last?.timed != true || v.last?.hasPrefix("#") == true)
    }

    /// True when the times can be those of one flight: boarding and the end of it are shortly before the departure.
    private static func fits(_ l: [(Kind, Int)]) -> Bool {
        func one(_ k: Kind) -> Int? { let s = Set(l.filter { $0.0 == k }.map(\.1)); return s.count == 1 ? s.first : nil }
        func near(_ a: Int?, _ b: Int?) -> Bool { if let a, let b { PlanCheck.soon(a, b) } else { true } }
        return near(one(.board), one(.depart)) && near(one(.close), one(.depart)) && near(one(.board), one(.close))
    }

    private static let shape = Finder(#"^\p{L}{0,2}\d{1,3}\p{L}?$"#)
    /// The rows of `text` with each value behind its label, as "DEPARTURE 14:10".
    static func lines(_ text: String) -> [String] {
        read(text).map { k, v in switch v { case .time(let t): "\(k.rawValue) \(FolderTrip.shown(t))"; case .code(let c): "\(k.rawValue) \(c)" } }
    }
    private static func clocks(_ text: String) -> [(Kind, Int)] { read(text).compactMap { k, v in if case .time(let t) = v { (k, t) } else { nil } } }
    /// A model that reads a picture can write its rows as a table with bars.
    private static func split(_ text: String) -> [String] { text.split(whereSeparator: \.isNewline).map { String($0.map { $0 == "|" || $0 == "*" ? " " : $0 }).trimmingCharacters(in: .whitespaces) }.filter { $0.contains { $0.isLetter || $0.isNumber } } }

    private static func read(_ text: String) -> [(Kind, Value)] {
        let rows = split(text), halves = PlanCheck.halves(text); var out: [(Kind, Value)] = [], i = 0
        while i < rows.count {
            guard let first = labels(rows[i]) else { i += 1; continue }
            // Labels can stand one below the other, and a second language can say them again.
            var heads = [first], next = i + 1
            while next < rows.count, let l = labels(rows[next]) { if l != heads.last { heads.append(l) }; next += 1 }
            if next < rows.count, let l = heads.last { codes(l, rows[next], &out) }
            let columns = heads.drop { !$0.contains(where: \.timed) }.flatMap { $0 }, want = columns.filter(\.timed)
            if !want.isEmpty, !halves {
                // One row can stand between, as the towns or "local time". It is no other label: over a single time only what kind of time it is.
                var at = next
                if at < rows.count, !rows[at].contains(where: \.isNumber), want.count > 1 ? !marked(rows[at]) : words(rows[at]).allSatisfy({ times.contains($0) || fillers.contains($0) }) { at += 1 }
                while true {
                    var got: [Int] = [], to = at
                    while to < rows.count, got.count < want.count {
                        let t = PlanCheck.timesIn(rows[to]).map(\.minute)
                        if t.isEmpty || marked(rows[to]) || !(to == at ? full(columns, rows[to]) : bare(rows[to])) { break }
                        got += t; to += 1
                    }
                    let pairs = Array(zip(want, got))
                    if got.count != want.count || !fits(pairs) { break }
                    out += pairs.map { ($0, .time($1)) }
                    at = to
                    if want.count < 2 { break }
                }
            }
            i = next
        }
        return out
    }

    /// The gate, the seat and the terminal of `row`, when it has as many values as there are `labels`.
    private static func codes(_ labels: [Kind], _ row: String, _ out: inout [(Kind, Value)]) {
        guard labels.contains(where: { !$0.timed && $0 != .other }) else { return }
        let values = values(row)
        guard values.count == labels.count else { return }
        out += zip(labels, values).filter { !$0.timed && $0 != .other && shape.hit($1) }.map { ($0, .code($1)) }
    }
    /// True when a time on `line` has a label of its own.
    private static func marked(_ line: String) -> Bool { words(line).contains { departs.contains($0) || arrives.contains($0) || boards.contains($0) || closes.contains($0) } }

    /// True when the labels of `text` have another gate, or another terminal, than `value`.
    static func otherGate(_ text: String, _ value: String) -> Bool { other(text, .gate, value) }
    static func otherTerminal(_ text: String, _ value: String) -> Bool { other(text, .terminal, value) }
    private static func other(_ text: String, _ kind: Kind, _ value: String) -> Bool {
        let l = read(text).compactMap { k, v in if k == kind, case .code(let c) = v { c.lowercased() } else { nil } }, value = value.lowercased()
        func same(_ a: String, _ b: String) -> Bool { a.hasSuffix(b) && !a.dropLast(b.count).contains(where: \.isNumber) }
        return !value.isEmpty && !l.isEmpty && !l.contains { same($0, value) || same(value, $0) }
    }

    /// What a pass `text` says, when it has one departure, one day and no time that nothing explains. Without columns only the time of boarding makes it a pass.
    static func told(_ text: String) -> Told? {
        let l = clocks(text), boards = PlanCheck.boarding(text)
        guard boards != nil || l.contains(where: { $0.0 == .depart }) else { return nil }
        let all = Set(l.map(\.1) + split(text).flatMap { PlanCheck.timesIn($0).map(\.minute) })
        func one(_ s: Set<Int>) -> Int? { s.count == 1 ? s.first : nil }
        guard let leaves = one(all.filter { PlanCheck.departs(text, $0) }), !PlanCheck.halves(text), boards.map({ PlanCheck.soon($0, leaves) }) != false, Set(FolderDates.find(text).map { $0.month * 100 + $0.day }).count <= 1, !unexplained(text) else { return nil }
        return Told(leaves: leaves, boards: boards, closes: one(Set(l.filter { $0.0 == .close }.map(\.1))), lands: one(all.filter { PlanCheck.arrives(text, $0) }))
    }

    /// True when `text` has a time of which it does not say what it is.
    static func unexplained(_ text: String) -> Bool {
        let known = Set(clocks(text).map(\.1))
        return split(text).contains { line in
            PlanCheck.timesIn(line).contains { seen in
                let t = seen.minute
                return !known.contains(t) && !PlanCheck.departs(text, t) && !PlanCheck.boards(text, t) && !PlanCheck.arrives(text, t) && !PlanCheck.beThere(text, t) && !PlanCheck.shuts(text, t) && !words(line).contains(where: closes.contains)
            }
        }
    }

    /// True when `t` stands in a row of bare times that nothing explains. Which of them is the departure is a guess, also for a model that quotes the row.
    static func loose(_ text: String, _ t: Int) -> Bool {
        let rows = split(text)
        return !PlanCheck.departs(text, t) && rows.indices.contains { i in
            let l = PlanCheck.timesIn(rows[i])
            guard l.count > 1, l.contains(where: { $0.minute == t }) else { return false }
            let line = NSMutableString(string: rows[i])
            for seen in l { line.replaceCharacters(in: seen.at, with: String(repeating: " ", count: seen.at.length)) }
            return !(line as String).contains(where: \.isLetter) && (l.count > 2 || i > 0 && labels(rows[i - 1])?.contains(where: \.timed) == true)
        }
    }

    /// `e` with the line of its day as its sentence, when a model put one together from several lines of a pass. Nil when that does not help.
    static func quoted(_ e: FolderEntry, _ text: String) -> FolderEntry? {
        guard e.kind == .plan, told(text) != nil,
              let line = text.split(whereSeparator: \.isNewline).map({ $0.trimmingCharacters(in: .whitespaces) }).first(where: { !FolderDates.find($0, text).isEmpty }),
              line != e.quote, FolderCheck.find(text, line) != nil else { return nil }
        var out = e; out.quote = line
        return out
    }

    private static let seat = Finder(#"(?i)(?<!\p{L})(?:"# + seatWords.joined(separator: "|") + #"|siège)\W{1,3}0*(\d{1,3}\p{L})(?![\p{L}\p{N}])"#)
    /// The seats that `text` has behind a label, as "12A".
    static func seats(_ text: String) -> [String] { (split(text) + lines(text)).flatMap { seat.groups($0).compactMap { $0[1]?.uppercased() } }.grouped { $0 }.map(\.key) }
}
