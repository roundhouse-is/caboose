import Foundation

/// What the opening hours that a page gives, copied word by word, say of one day. Pure, and strict: a word that it does not know makes the day
/// unknown, since a guess would send the person to a closed door. The Android app has the same rules, and both read day-maker.json.
nonisolated enum OpenHours {
    /// Minutes of the day. One past midnight ends after 1440.
    struct Span: Hashable, Sendable { let from: Int, to: Int }
    /// `last`: nobody gets in after it.
    struct Said: Equatable, Sendable {
        var known: Bool, spans: [Span] = [], last: Int? = nil
        /// Where the day is not `known`: the first and the last minute that the words speak of at all.
        var about: Span?
        /// Where the day is not `known`: the words name this weekday next to "closed".
        var shuts = false
        var closed: Bool { known && spans.isEmpty }
        /// Nobody is sent there on this day, unless they said the place themselves.
        var away: Bool { closed || shuts }
        /// "10:00 to 16:00". Blank when it is closed or not known.
        var words: String { spans.map { $0.from == 0 && $0.to == whole ? "all day" : "\(FolderTrip.shown($0.from)) to \(FolderTrip.shown($0.to % whole))" }.joined(separator: " and ") }
        /// True when one can come at `at` and stay for `stay` minutes.
        func holds(_ at: Int, _ stay: Int) -> Bool { !known ? about.map { at >= $0.from && at + stay <= $0.to } ?? true : spans.contains { at >= $0.from && at + stay <= $0.to } && last.map { at <= $0 } ?? true }
        /// The first minute from `at` at which one can come and stay for `stay` minutes. Nil when there is none.
        func first(_ at: Int, _ stay: Int) -> Int? {
            if !known, about == nil { return at }
            return (known ? spans : [about!]).first { at + stay <= $0.to && $0.from + stay <= $0.to }.map { max(at, $0.from) }
        }
    }

    private static let whole = 24 * 60, holiday = 8
    private static func table(_ l: [String]) -> [String: Int] {
        var out: [String: Int] = [:]
        for (i, words) in l.enumerated() { for w in words.split(separator: " ") { out[String(w)] = i + 1 } }
        return out
    }
    /// The days in English, German, French, Spanish, Italian, Portuguese, Dutch and the languages of the north, as pages write them. The eighth is
    /// a holiday, whose hours count on one only.
    private static let days: [String: Int] = table([
        "mo mon monday mondays montag montags lundi lun lunes lunedì lunedi segunda segunda-feira maandag ma man mandag mandage mandager måndag måndagar",
        "tu tue tues tuesday tuesdays di die dienstag dienstags mardi mar martes martedì martedi terça terça-feira dinsdag tir tirsdag tirsdage tirsdager tis tisdag tisdagar",
        "we wed weds wednesday wednesdays mi mit mittwoch mittwochs mercredi mer miércoles miercoles mié mercoledì mercoledi quarta quarta-feira woensdag wo ons onsdag onsdage onsdager onsdagar",
        "th thu thur thurs thursday thursdays do don donnerstag donnerstags jeudi jeu jueves jue giovedì giovedi gio quinta quinta-feira donderdag tor torsdag torsdage torsdager tors torsdagar",
        "fr fri friday fridays fre freitag freitags vendredi ven viernes vie venerdì venerdi sexta sexta-feira vrijdag vr fredag fredage fredager fredagar",
        "sa sat saturday saturdays sam samstag samstags sonnabend samedi sábado sabado sáb sabato sab zaterdag za lør lørdag lørdage lørdager lör lördag lördagar",
        "su sun sunday sundays so son sonntag sonntags dimanche dim domingo dom domenica zondag zo søn søndag søndage søndager sön söndag söndagar",
        "holiday holidays feiertag feiertage feiertags feiertagen fériés festivos festivi feestdagen helligdage helligdager helgdagar ph",
    ])
    private static let months: [String: Int] = table([
        "jan january januar janvier enero gennaio janeiro januari",
        "feb february februar février febrero febbraio fevereiro februari",
        "march mars märz maerz marzo março maart marts",
        "apr april avril abril aprile",
        "may mai mayo maggio maio mei maj",
        "jun june juni juin junio giugno junho",
        "jul july juli juillet julio luglio julho",
        "aug august août agosto augustus augusti",
        "sep sept september septembre septiembre settembre setembro",
        "oct october oktober octobre octubre ottobre outubro okt",
        "nov november novembre noviembre novembro",
        "dec december dezember décembre diciembre dicembre dezembro dez desember",
    ])
    private static let every = Set("""
        daily everyday täglich dagelijks dagligen daglig dagligt diariamente quotidien giornalmente tutti todos tous alle every all
        """.split { $0 == " " || $0 == "\n" }.map(String.init))
    private static let shut = Set("""
        closed geschlossen ruhetag fermé ferme cerrado chiuso fechado encerrado gesloten lukket stengt stängt
        """.split { $0 == " " || $0 == "\n" }.map(String.init))
    /// Words that change nothing. "Every" and "all" are here for "every day": the day word is what counts.
    private static let plain = Set("""
        year round then das da die der dos open opening hours hour times time uhr h from von and und et y e en og och the on at am de del du le
        les los las il la lo geöffnet öffnungszeiten ouvert abierto aperto aberto geopend åben åpent åpen öppet openingstijden åbningstider
        åpningstider öppettider horaires horario orari horário day days tage tag jours jour días dias giorni i dage dager dagar public bank an in
        kl klokken klokka week o'clock clock im season
        """.split { $0 == " " || $0 == "\n" }.map(String.init))
    private static let to = Set("""
        to bis till until through à au a al às ao tot til t/m og
        """.split { $0 == " " || $0 == "\n" }.map(String.init))
    private static let entry = Pattern(#"(?i)(last (entry|admission|entrance)|letzter einlass|dernière entrée|última entrada|ultimo ingresso|laatste toegang|siste adgang|sidste adgang|sista insläpp)( is| at| um| à| a las| alle| kl\.?|:)*\s*(\d{1,2})([:.h](\d{2}))?\s*(am|pm)?(?![\p{L}\d])(?!\s*(min|hour|stunde|uur|time))"#)
    private static let token = Pattern(#"(?i)(\d{4})(?!\d)|(\d{1,2})\s?[:.h]\s?(\d{2})(?!\d)\s*(a\.?m\.?|p\.?m\.?)?(?:h|uhr)?(?!\p{L})|(\d{1,2})\s*(a\.?m\.?|p\.?m\.?)(?!\p{L})|(\d{1,2})(?!\d)|([-–—‑])|([,;&/|\n()+•])|(\p{L}[\p{L}'’/]*(?:-feira)?)|\S"#)
    private static let always = Pattern(#"(?i)(?<![\p{L}\d])(24\s?h?\s?/\s?24|24\s?/\s?7|24[\s-]?(hours|hrs)( a day)?|24\s?h)(?![\p{L}\d])"#)
    private static let except = Pattern(#"(?i)[,;(]?\s*(?:except|excluding|außer|sauf|excepto|salvo|eccetto)\s+([^\n.;)]*)\)?"#)
    private static let slash = Pattern(#"(?<=\p{L}{2})/(?=\p{L}{2})"#)
    private static let holy = Pattern(#"(?i)(holy days|bank holidays|dias santos|jours fériés|días festivos)"#)

    /// `days` empty: every day. `holy`: the words name holidays, and `only` them.
    private struct Group { let from: Int?, till: Int?, days: Set<Int>, spans: [Span], shut: Bool, holy: Bool, only: Bool }
    private struct Clock: Equatable { let h: Int, m: Int, half: Character?, bare: Bool }
    private enum Token: Equatable { case clock(Clock), name(Int), month(Int), dash, pause, every, shut }

    /// True for a word that says nothing of whose hours they are, such as "opening" or a day. Without accents, as `DayFinder.flat` gives it.
    static func plain(_ word: String) -> Bool { bare.contains(word) }
    private static let bare = Set((Array(plain) + days.keys + months.keys + every + to).map(DayFinder.flat))

    /// The number of the weekday `name`, from Monday.
    static func weekday(_ name: String) -> Int? { days[name.lowercased()].flatMap { $0 <= 7 ? $0 : nil } }

    private static let letters = Pattern(#"\p{L}+"#)
    /// True when `text` says what is on holidays.
    static func holidays(_ text: String) -> Bool { letters.all(holy.replace(text) { _ in "holidays" }.lowercased()).contains { days[$0[0]] == holiday } }

    private static let since = Pattern(#"(?i)(?<!\p{L})(from|ab|desde|dalle|vanaf|fra|från|dès)\s+$"#)
    private static func clock(_ g: [String]) -> Clock? {
        func half(_ s: String) -> Character? { s.lowercased().first }
        return !g[2].isEmpty ? Clock(h: Int(g[2])!, m: Int(g[3])!, half: half(g[4]), bare: false) : !g[5].isEmpty ? Clock(h: Int(g[5])!, m: 0, half: half(g[6]), bare: false) : !g[7].isEmpty ? Clock(h: Int(g[7])!, m: 0, half: nil, bare: true) : nil
    }
    /// The times that `text` speaks of, whatever its other words say. Nobody comes before the first opening or after the last closing.
    private static func about(_ text: String) -> Span? {
        var l: [[String]] = [], before: [String] = [], at = ""
        // What stands before each piece says whether a time is a beginning.
        for g in token.all(always.replace(text) { _ in "0:00-24:00" }) { before.append(at); at = g[0] + " "; l.append(g) }
        var spans: [Span] = [], starts: [Int] = []
        for (i, g) in l.enumerated() {
            guard let a = clock(g) else { continue }
            if l.indices.contains(i + 2), !l[i + 1][8].isEmpty || to.contains(l[i + 1][0].lowercased()), let b = clock(l[i + 2]) {
                // "24 - 26 December" are days.
                if b.bare, l.indices.contains(i + 3), months[l[i + 3][0].lowercased()] != nil { continue }
                if let s = span(a, b) { spans.append(s) } else if !a.bare, let s = full(a, a.half) { starts.append(s) }
            } else if !since.all(before[i]).isEmpty, let s = full(a, a.half) { starts.append(s) }
        }
        guard let first = (spans.map(\.from) + starts).min() else { return nil }
        return Span(from: first, to: starts.isEmpty ? spans.map(\.to).max()! : 2 * whole)
    }

    /// What `text` says of `on`. `holiday`: it is a holiday there, so what the words say of holidays counts.
    static func of(_ text: String, _ on: Day, holiday: Bool = false) -> Said {
        guard !text.isBlank, text.count <= 1_000 else { return Said(known: false) }
        var said = read(text, on, holiday)
        if !said.known { said.about = about(text); said.shuts = shuts(text, on.weekday) }
        return said
    }
    private static let sentence = Pattern(#"(?<!\d)\.|\.(?!\d)|[;|\n]"#), piece = Pattern(#"\p{L}+|\d+|[-–—]"#)
    private static let never: Set = ["not", "never", "no", "nicht", "nie", "pas", "jamais", "non", "mai", "nunca", "niet", "nooit", "ikke", "aldri", "aldrig", "inte"]
    /// True when a sentence of `text` names the weekday `day` next to "closed", whatever its other words say: "Closed Mon & Tue for cleaning". The
    /// days that stand with a time are open.
    private static func shuts(_ text: String, _ day: Int) -> Bool {
        func time(_ w: String) -> Bool { w.first?.isNumber == true }
        func named(_ p: [String]) -> [Set<Int>] {
            var out: [Set<Int>] = [], i = 0
            func at(_ n: Int) -> String { p.indices.contains(n) ? p[n] : "" }
            while i < p.count {
                i += 1
                guard let a = weekday(p[i - 1]) else { continue }
                let b = to.contains(at(i)) || ["-", "–", "—"].contains(at(i)) ? weekday(at(i + 1)) : nil
                var g: Set<Int> = [], d = a
                while true { g.insert(d); if b == nil || d == b { break }; d = d % 7 + 1 }
                out.append(g)
                if b != nil { i += 2 }
            }
            return out
        }
        return sentence.replace(text) { _ in "\n" }.split(separator: "\n").contains { s in
            let l = piece.all(s.lowercased()).map { $0[0] }
            guard let k = l.firstIndex(where: shut.contains), !l.contains(where: never.contains) else { return false }
            let before = named(l[..<k].reversed().prefix { !time($0) }.reversed()), rest = l[(k + 1)...], after = Array(rest.prefix { !time($0) })
            let then = named(after), timed = after.count < rest.count
            // "Tue closed 12-13" is an hour of the day, not the day.
            return (before.isEmpty ? timed ? then.dropLast() : then[...] : timed && then.isEmpty ? [] : before[...]).contains { $0.contains(day) }
        }
    }
    private static func read(_ text: String, _ on: Day, _ feast: Bool) -> Said {
        let no = Said(known: false)
        var off = false, odd = false
        let usual = except.replace(text) { g in if let hit = out(g[1], on) { off = off || hit } else { odd = true }; return "" }
        if odd { return no }
        if off { return Said(known: true) }
        var last: Int?, rest = slash.replace(holy.replace(always.replace(usual) { _ in "0:00-24:00" }) { _ in "holidays" }) { _ in ", " }
        rest = entry.replace(rest) { g in
            let h = Int(g[4])!
            last = (h + (g[7].lowercased() == "pm" && h < 12 ? 12 : 0)) * 60 + (Int(g[6]) ?? 0)
            return "\n"
        }
        var l: [Token] = []
        /// Where a new sentence or line begins.
        var stops = Set<Int>()
        for g in token.all(rest) {
            var w = g[10].lowercased()
            while let c = w.last, "'’".contains(c) { w.removeLast() }
            if !g[1].isEmpty { if Int(g[1]) != on.year { return no } }
            else if let c = clock(g) { l.append(.clock(c)) }
            else if !g[8].isEmpty { l.append(.dash) }
            else if !g[9].isEmpty { l.append(.pause); if ["\n", "|", ";"].contains(g[0]) { stops.insert(l.count) } }
            else if g[0] == "." { stops.insert(l.count) }
            else if shut.contains(w) { l.append(.shut) }
            else if let d = days[w] { l.append(.name(d)) }
            // The short name for a small screen stands behind the long one: "SundaySun".
            else if let d = twice(w) { l.append(.name(d)) }
            else if let m = months[w] { l.append(.month(m)) }
            else if to.contains(w) { l.append(.dash) }
            else if every.contains(w) { l.append(.every) }
            else if plain.contains(w) || g[0] == ":" { continue }
            else { return no }
        }
        guard let all = read(l, stops) else { return no }
        // On a holiday its own hours count. Words that say nothing of holidays leave the usual ones, and the card says that they can differ.
        let own = feast && all.contains(where: \.holy), groups = all.filter { own ? $0.holy : !$0.only }
        if groups.isEmpty { return no }
        // Hours for a part of the year count before those that name none.
        let now = on.month * 100 + on.day
        func inside(_ g: Group) -> Bool { let a = g.from!, z = g.till!; return a <= z ? (a...z).contains(now) : now >= a || now <= z }
        let named = groups.filter { $0.from != nil && inside($0) }, season = named.isEmpty ? groups.filter { $0.from == nil } : named
        // Out of the one season it is closed. Hours of several that leave the day out were cut short.
        if season.isEmpty { return Set(groups.filter { $0.from != nil }.map { [$0.from, $0.till] }).count == 1 ? Said(known: true) : no }
        let day = on.weekday, exact = season.filter { $0.days.contains(day) }, mine = own ? season : exact.isEmpty ? season.filter { $0.days.isEmpty } : exact
        if mine.contains(where: \.shut), mine.contains(where: { !$0.shut }) { return no }
        // A day that the hours leave out is closed, but only where they name days at all.
        let spans = Set(mine.flatMap(\.spans)).sorted { ($0.from, $0.to) < ($1.from, $1.to) }
        return Said(known: true, spans: spans, last: !mine.isEmpty && !mine.contains(where: \.shut) ? last : nil)
    }

    private static let bits = Pattern(#"\p{L}+|\d+|[-–—]"#)
    /// Whether `on` is one of the days that `text` names, as in "24 to 26 December and 1 January". Nil where it says anything else.
    private static func out(_ text: String, _ on: Day) -> Bool? {
        let l = bits.all(text.lowercased()).map { $0[0] }
        var hit = false, i = 0
        func at(_ n: Int) -> String { l.indices.contains(n) ? l[n] : "" }
        while i < l.count {
            guard let a = Int(l[i]) else {
                if !plain.contains(l[i]) { return nil }
                i += 1; continue
            }
            let dash = to.contains(at(i + 1)) || ["-", "–", "—"].contains(at(i + 1))
            guard let z = dash ? Int(at(i + 2)) : a, let m = months[at(dash ? i + 3 : i + 1)] else { return nil }
            hit = hit || on.month == m && a <= on.day && on.day <= z
            i += dash ? 4 : 2
        }
        return l.isEmpty ? nil : hit
    }

    private static func read(_ l: [Token], _ stops: Set<Int>) -> [Group]? {
        var out: [Group] = [], from: Int?, till: Int?, days: [Int] = [], all = false, spans: [Span] = [], shut = false, early = false, range: Set<Int> = []
        func at(_ i: Int) -> Token? { l.indices.contains(i) ? l[i] : nil }
        func name(_ i: Int) -> Int? { if case .name(let d)? = at(i) { d } else { nil } }
        func month(_ i: Int) -> Int? { if case .month(let m)? = at(i) { m } else { nil } }
        /// A time comes for the days at `i` before the sentence ends.
        func timed(_ i: Int) -> Bool {
            var j = i
            while j < l.count, j == i || !stops.contains(j), name(j) != nil || l[j] == .dash || l[j] == .pause { j += 1 }
            return clock(j) != nil
        }
        func clock(_ i: Int) -> Clock? { if case .clock(let c)? = at(i) { c } else { nil } }
        func bare(_ i: Int) -> Int? { clock(i).flatMap { $0.bare ? $0.h : nil } }
        func end() -> Bool {
            if spans.isEmpty && !shut { return days.isEmpty && !all }
            if !spans.isEmpty && shut { return false }
            let named = Set(days).subtracting([holiday])
            out.append(Group(from: from, till: till, days: named, spans: spans, shut: shut, holy: days.contains(holiday), only: named.isEmpty && !days.isEmpty))
            days = []; all = false; spans = []; shut = false; early = false
            return true
        }
        var i = 0
        while i < l.count {
            switch l[i] {
            case .name(let d):
                // "Closed Mon & Tue. Wed-Sun 10-17": the times belong to the sentence that they stand in.
                if !spans.isEmpty || shut && (!early || !days.isEmpty && stops.contains(i) && timed(i)), !end() { return nil }
                range = []
                if at(i + 1) == .dash, let b = name(i + 2), d <= 7, b <= 7 {
                    var x = d
                    while true { days.append(x); range.insert(x); if x == b { break }; x = x % 7 + 1 }
                    i += 2
                } else { days.append(d) }
            case .every:
                if !spans.isEmpty || shut, !end() { return nil }
                all = true
            case .shut:
                if !spans.isEmpty, !end() { return nil }
                if days.isEmpty && !all { early = true }
                shut = true
            case .month(let m):
                if !spans.isEmpty || shut, !end() { return nil }
                if !days.isEmpty || all { return nil }
                // "May to September", "1 May - 30 September" and "May 1 - September 30".
                var j = i + 1, a = bare(i - 1)
                if a == nil, let d = bare(j), at(j + 1) == .dash, month(j + 2) != nil { a = d; j += 1 }
                if at(j) == .dash {
                    var k = j + 1, z: Int?
                    if let d = bare(k), month(k + 1) != nil { z = d; k += 1 }
                    guard let b = month(k) else { return nil }
                    k += 1
                    if z == nil, a != nil, let d = bare(k), at(k + 1) != .dash { z = d; k += 1 }
                    from = m * 100 + (a ?? 1); till = b * 100 + (z ?? 31); i = k - 1
                } else {
                    if a != nil { return nil }
                    from = m * 100 + 1; till = m * 100 + 31
                }
            case .clock(let c):
                if c.bare, month(i + 1) != nil { i += 1; continue }
                guard at(i + 1) == .dash, let b = clock(i + 2) else { return nil }
                // "Closed Mon & Tue, Wed-Sun 10-17": the last days, from one to another, are those of the times.
                if shut, early, !range.isEmpty, !Set(days).subtracting(range).isEmpty {
                    let open = range
                    days.removeAll(where: open.contains)
                    if !end() { return nil }
                    days = Array(open)
                }
                if shut { if early || days.isEmpty { return nil }; if !end() { return nil } }
                guard let s = span(c, b) else { return nil }
                spans.append(s); i += 2
            // "Mon - 10:00-17:00" has a dash that joins nothing.
            case .dash, .pause: break
            }
            i += 1
        }
        return end() && !out.isEmpty ? out : nil
    }

    private static func twice(_ w: String) -> Int? { w.count < 5 ? nil : (3..<w.count - 1).lazy.compactMap { n in days[String(w.prefix(n))].flatMap { $0 == days[String(w.dropFirst(n))] ? $0 : nil } }.first }
    private static func full(_ c: Clock, _ half: Character?) -> Int? {
        if c.m > 59 || c.h > 24 || half != nil && !(1...12).contains(c.h) { return nil }
        return (half == nil ? c.h : c.h % 12 + (half == "p" ? 12 : 0)) * 60 + c.m
    }
    private static func span(_ a: Clock, _ b: Clock) -> Span? {
        guard let z = full(b, b.half) else { return nil }
        let s: Int
        if a.half != nil || b.half == nil { guard let x = full(a, a.half) else { return nil }; s = x } else {
            // "1-5 pm" begins after noon, "10-5 pm" before it.
            guard let same = full(a, b.half) else { return nil }
            if same < z { s = same } else { guard let x = full(a, b.half == "p" ? "a" : "p") else { return nil }; s = x }
        }
        if z > s { return Span(from: s, to: z) }
        // "10-5" can be a day shop or a bar.
        return s != z && (a.half != nil || !a.bare && !b.bare || s >= 15 * 60) && z <= 6 * 60 ? Span(from: s, to: z + whole) : nil
    }

    /// A regular expression with its groups as text, blank where a group is not in the match.
    struct Pattern: @unchecked Sendable {
        private let r: NSRegularExpression
        init(_ p: String) { r = try! NSRegularExpression(pattern: p) }
        private func groups(_ m: NSTextCheckingResult, _ s: NSString) -> [String] { (0..<m.numberOfRanges).map { m.range(at: $0).location == NSNotFound ? "" : s.substring(with: m.range(at: $0)) } }
        func all(_ s: String) -> [[String]] { let n = s as NSString; return r.matches(in: s, range: NSRange(location: 0, length: n.length)).map { groups($0, n) } }
        func replace(_ s: String, _ with: ([String]) -> String) -> String {
            let n = s as NSString; var out = "", at = 0
            for m in r.matches(in: s, range: NSRange(location: 0, length: n.length)) {
                out += n.substring(with: NSRange(location: at, length: m.range.location - at)) + with(groups(m, n)); at = m.range.location + m.range.length
            }
            return out + n.substring(from: at)
        }
    }
}
