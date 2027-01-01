import Foundation

/// A mail that somebody forwarded, keeping the forwarder as `Judged.sender` and the original sender, subject and day as secondary facts.
/// Shop and folders both use this, the shared cases are in `forwards.json`.
nonisolated enum Forwarded {
    /// `sender` is blank when the forward holds no original part to read. `at` is the time of the original, when its Date line can be read.
    struct Read: Equatable, Sendable {
        var forwarded: Bool, sender = "", name = "", subject = "", at: Date? = nil
    }
    struct Judged: Equatable, Sendable {
        var sender: String, name: String, subject: String, at: Date, original = "", originalName = ""
    }

    private static func re(_ p: String) -> NSRegularExpression { try! NSRegularExpression(pattern: p, options: [.caseInsensitive]) }
    private static let replyOrFwd = "(?:re|aw|antw|sv|vs|res|ref|r|ynt|odp|rif|fwd?|wg|tr|rv|enc|doorst)"
    private static let fwdOnly = "(?:fwd?|wg|tr|rv|enc|doorst)"
    private static let prefix = re(#"^\s*(?:\#(replyOrFwd)\s*(?:\[\d+\]|\(\d+\))?\s*[:：]\s*)*\#(fwdOnly)\s*(?:\[\d+\]|\(\d+\))?\s*[:：]"#)
    private static let marker = re(#"^(?:-{2,}\s*(?:forwarded message|weitergeleitete nachricht|original message|urspr\S* nachricht)\s*-{2,}|(?:begin|beginning of) forwarded message:?|forwarded message:?|(?:anfang|beginn) der weitergeleiteten nachricht:?|weitergeleitete nachricht:?|content-type:\s*message/rfc822.*)$"#)
    private static let divider = re(#"^_{8,}$"#)
    private static let headerLine = re(#"^(\*{1,2}|_{1,2}|`)?\s*(from|von|de|subject|betreff|date|datum|sent|gesendet|to|an|cc|kopie|bcc|blindkopie|reply-to|antwort[- ]an|organization|organisation|message-id|importance|wichtigkeit|priority|priorität|content-type|content-transfer-encoding|content-disposition|mime-version|return-path|sender|absender|received|erhalten)\s*(\*{1,2}|_{1,2}|`)?\s*[:：]\s*(.*)$"#)
    private static let angleAddr = re(#"([^<>]*?)<\s*(?:mailto:)?\s*([^<>\s]+@[^<>\s]+)\s*>"#)
    private static let bracketAddr = re(#"([^\[\]]*?)\[\s*(?:mailto:)?\s*([^\[\]\s]+@[^\[\]\s]+)\s*\]"#)
    private static let bareAddr = re(#"([^\s<>\[\]()]+@[^\s<>\[\]()]+)"#)
    private static let htmlLt = re("&lt;"), htmlGt = re("&gt;")
    private static let parensTail = re(#"\s*\(.*\)\s*$"#), spaces = re(#"\s+"#)
    private static let weekdays = "(?:mon|monday|tue|tues|tuesday|wed|wednesday|thu|thur|thurs|thursday|fri|friday|sat|saturday|sun|sunday|mo|montag|di|dienstag|mi|mittwoch|do|donnerstag|fr|freitag|sa|samstag|so|sonntag)"
    private static let months: [String: Int] = [
        "jan": 1, "january": 1, "januar": 1,
        "feb": 2, "february": 2, "februar": 2,
        "mar": 3, "march": 3, "mär": 3, "märz": 3, "maerz": 3, "mrz": 3,
        "apr": 4, "april": 4,
        "may": 5, "mai": 5,
        "jun": 6, "june": 6, "juni": 6,
        "jul": 7, "july": 7, "juli": 7,
        "aug": 8, "august": 8,
        "sep": 9, "sept": 9, "september": 9,
        "oct": 10, "october": 10, "okt": 10, "oktober": 10,
        "nov": 11, "november": 11,
        "dec": 12, "december": 12, "dez": 12, "dezember": 12,
    ]
    private static let zones: [String: Int] = [
        "z": 0, "utc": 0, "gmt": 0, "wet": 0, "west": 60,
        "cet": 60, "mez": 60, "cest": 120, "mesz": 120,
        "eet": 120, "eest": 180,
        "est": -300, "edt": -240, "cst": -360, "cdt": -300,
        "mst": -420, "mdt": -360, "pst": -480, "pdt": -420,
    ]
    private static let timeTail = #"(?:\s*,\s*|\s+(?:at|um|@)\s+|\s+)(\d{1,2}):([0-5]\d)(?::([0-5]\d))?(?:\s*(am|pm|a\.m\.|p\.m\.|uhr))?(?:\s+([+-]\d{2}:?\d{2}|(?:gmt|utc)[+-]\d{1,2}(?::?\d{2})?|[a-z]{1,4}))?"#
    private static let dmyDate = re(#"^(?:\#(weekdays)\.?\s*,?\s*(?:den\s+)?)?(\d{1,2})\.?\s+([a-zäöü]{3,10})\.?\s+(\d{4})\#(timeTail)$"#)
    private static let mdyDate = re(#"^(?:\#(weekdays)\.?\s*,?\s*)?([a-zäöü]{3,10})\.?\s+(\d{1,2}),?\s+(\d{4})\#(timeTail)$"#)
    private static let dotDate = re(#"^(?:\#(weekdays)\.?\s*,?\s*(?:den\s+)?)?(\d{1,2})\.(\d{1,2})\.(\d{4})\#(timeTail)$"#)
    private static let isoSpaceDate = re(#"^(\d{4})-(\d{1,2})-(\d{1,2})[t ](\d{1,2}):([0-5]\d)(?::([0-5]\d))?(?:\s*([+-]\d{2}:?\d{2}|z))?$"#)
    private static let numZone = re(#"^([+-])(\d{2}):?(\d{2})$"#)
    private static let namedZone = re(#"^(?:gmt|utc)([+-])(\d{1,2})(?::?(\d{2}))?$"#)

    private struct Block { var read: Read, bodyStart: Int, quoteDepth: Int }
    private struct Found { var read: Read, lines: [String], bodyStart: Int, quoteDepth: Int }

    private static func matchEntire(_ r: NSRegularExpression, _ s: String) -> NSTextCheckingResult? {
        guard let m = r.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)), m.range.location == 0, m.range.length == s.utf16.count else { return nil }
        return m
    }
    private static func hit(_ r: NSRegularExpression, _ s: String) -> Bool {
        r.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)) != nil
    }
    private static func capture(_ m: NSTextCheckingResult, _ s: String, _ i: Int) -> String {
        guard let g = Range(m.range(at: i), in: s) else { return "" }
        return String(s[g])
    }
    private static func normSpaces(_ s: String) -> String {
        s.replacingOccurrences(of: "\u{00a0}", with: " ").replacingOccurrences(of: "\u{202f}", with: " ").trimmingCharacters(in: .whitespaces)
    }
    private static func unquote(_ line: String) -> (depth: Int, text: String) {
        var i = line.startIndex, depth = 0
        while i < line.endIndex {
            var j = i
            while j < line.endIndex, line[j] == " " || line[j] == "\t" { j = line.index(after: j) }
            if j < line.endIndex, line[j] == ">" {
                depth += 1
                i = line.index(after: j)
                if i < line.endIndex, line[i] == " " { i = line.index(after: i) }
            } else {
                break
            }
        }
        return (depth, String(line[i...]))
    }
    private static func dropQuotes(_ line: String, _ maxDepth: Int) -> String {
        guard maxDepth > 0 else { return line }
        var i = line.startIndex, dropped = 0
        while i < line.endIndex, dropped < maxDepth {
            var j = i
            while j < line.endIndex, line[j] == " " || line[j] == "\t" { j = line.index(after: j) }
            if j < line.endIndex, line[j] == ">" {
                dropped += 1
                i = line.index(after: j)
                if i < line.endIndex, line[i] == " " { i = line.index(after: i) }
            } else {
                break
            }
        }
        return dropped == 0 ? line : String(line[i...])
    }
    private static func unmarkOuter(_ s: String) -> String {
        var v = s.trimmingCharacters(in: .whitespaces)
        while v.count >= 2 {
            let pair: Int
            if v.count >= 4, v.hasPrefix("**"), v.hasSuffix("**") { pair = 2 }
            else if v.count >= 4, v.hasPrefix("__"), v.hasSuffix("__") { pair = 2 }
            else if v.hasPrefix("*"), v.hasSuffix("*") { pair = 1 }
            else if v.hasPrefix("_"), v.hasSuffix("_") { pair = 1 }
            else if v.hasPrefix("`"), v.hasSuffix("`") { pair = 1 }
            else { break }
            v = String(v.dropFirst(pair).dropLast(pair)).trimmingCharacters(in: .whitespaces)
        }
        return v
    }
    private static func stripName(_ s: String) -> String {
        var n = s.trimmingCharacters(in: .whitespaces)
        while !n.isEmpty {
            let next = unmarkOuter(n).trimmingCharacters(in: CharacterSet(charactersIn: "\" ").union(.whitespaces))
            if next == n { break }
            n = next
        }
        return n
    }
    private static func parseHeader(_ line: String) -> (key: String, value: String)? {
        guard let m = matchEntire(headerLine, line) else { return nil }
        let open = capture(m, line, 1)
        let rawKey = capture(m, line, 2).lowercased()
        let mid = capture(m, line, 3)
        var value = capture(m, line, 4).trimmingCharacters(in: .whitespaces)
        if !open.isEmpty, mid.isEmpty {
            if value.hasPrefix(open) { value = String(value.dropFirst(open.count)).trimmingCharacters(in: .whitespaces) }
            else if value.hasSuffix(open) { value = String(value.dropLast(open.count)).trimmingCharacters(in: .whitespaces) }
        }
        let key: String
        switch rawKey {
        case "from", "von", "de": key = "from"
        case "subject", "betreff": key = "subject"
        case "date", "datum", "sent", "gesendet": key = "date"
        case "to", "an": key = "to"
        default: key = rawKey
        }
        return (key, value)
    }
    private static func parseAddress(_ raw: String) -> (sender: String, name: String)? {
        var s = unmarkOuter(normSpaces(raw))
        if s.isEmpty { return nil }
        if !s.contains("<"), s.lowercased().contains("&lt;") {
            s = htmlLt.stringByReplacingMatches(in: s, range: NSRange(s.startIndex..., in: s), withTemplate: "<")
            s = htmlGt.stringByReplacingMatches(in: s, range: NSRange(s.startIndex..., in: s), withTemplate: ">")
        }
        if let m = angleAddr.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)) {
            return (capture(m, s, 2).lowercased(), stripName(capture(m, s, 1)))
        }
        if let m = bracketAddr.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)) {
            return (capture(m, s, 2).lowercased(), stripName(capture(m, s, 1)))
        }
        if let m = bareAddr.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)) {
            let trimSet = CharacterSet(charactersIn: ".,;:*_`\"'")
            var addr = capture(m, s, 1).lowercased()
            while let last = addr.unicodeScalars.last, trimSet.contains(last) { addr.removeLast() }
            if addr.hasPrefix("mailto:") { addr.removeFirst("mailto:".count) }
            guard !addr.hasPrefix("@"), !addr.hasSuffix("@") else { return nil }
            return (addr, "")
        }
        return nil
    }
    private static func readBlock(_ lines: [String], from: Int, requireSibling: Bool) -> Block? {
        var i = from, leadBlanks = 0
        while i < lines.count, leadBlanks < 4, normSpaces(unquote(lines[i]).text).isEmpty {
            i += 1
            leadBlanks += 1
        }
        guard i < lines.count else { return nil }

        var seenKeys = Set<String>()
        var fromVal = "", subjectVal = "", dateVal = "", lastKey = "", expectingValueFor = ""
        var quoteDepth = 0, headerLines = 0, end = i
        let coreKeys: Set<String> = ["from", "subject", "date"]

        while i < lines.count, headerLines < 32 {
            let (depth, raw) = unquote(lines[i])
            let trimmed = normSpaces(raw)
            if trimmed.isEmpty {
                if seenKeys.isEmpty { break }
                let next = i + 1 < lines.count ? parseHeader(normSpaces(unquote(lines[i + 1]).text)) : nil
                if let next, !seenKeys.contains(next.key) {
                    i += 1
                    continue
                }
                break
            }
            if let h = parseHeader(trimmed) {
                if seenKeys.contains(h.key), coreKeys.contains(h.key) { break }
                if seenKeys.isEmpty { quoteDepth = depth }
                seenKeys.insert(h.key)
                lastKey = h.key
                headerLines += 1
                if h.key == "from", fromVal.isEmpty { fromVal = h.value }
                if h.key == "subject", subjectVal.isEmpty { subjectVal = h.value }
                if h.key == "date", dateVal.isEmpty { dateVal = h.value }
                expectingValueFor = h.value.isEmpty && coreKeys.contains(h.key) ? h.key : ""
                end = i + 1
                i += 1
            } else if !expectingValueFor.isEmpty {
                if expectingValueFor == "from", fromVal.isEmpty { fromVal = trimmed }
                if expectingValueFor == "subject", subjectVal.isEmpty { subjectVal = trimmed }
                if expectingValueFor == "date", dateVal.isEmpty { dateVal = trimmed }
                expectingValueFor = ""
                headerLines += 1
                end = i + 1
                i += 1
            } else if !seenKeys.isEmpty, raw.hasPrefix(" ") || raw.hasPrefix("\t") || (lastKey == "from" && !fromVal.contains("@") && trimmed.hasPrefix("<") && trimmed.contains("@")) {
                if lastKey == "from", !fromVal.contains("@") { fromVal = "\(fromVal) \(trimmed)".trimmingCharacters(in: .whitespaces) }
                if lastKey == "subject", raw.hasPrefix(" ") || raw.hasPrefix("\t") { subjectVal = "\(subjectVal) \(trimmed)".trimmingCharacters(in: .whitespaces) }
                headerLines += 1
                end = i + 1
                i += 1
            } else {
                break
            }
        }

        guard !seenKeys.isEmpty, let addr = parseAddress(fromVal) else { return nil }
        if requireSibling, !seenKeys.contains("subject"), !seenKeys.contains("date"), !seenKeys.contains("to") { return nil }
        return Block(read: Read(forwarded: true, sender: addr.sender, name: addr.name, subject: subjectVal, at: time(dateVal)), bodyStart: end, quoteDepth: quoteDepth)
    }
    private static func findNext(_ lines: [String], from: Int, allowMarkerless: Bool) -> (idx: Int, depth: Int, block: Block?)? {
        var emptyMarker: (idx: Int, depth: Int, block: Block?)? = nil
        for i in from..<lines.count {
            let (depth, raw) = unquote(lines[i])
            let trimmed = normSpaces(raw)
            if trimmed.isEmpty { continue }
            if matchEntire(marker, unmarkOuter(trimmed)) != nil {
                if let blk = readBlock(lines, from: i + 1, requireSibling: false) {
                    return (i, depth, blk)
                }
                if emptyMarker == nil { emptyMarker = (i, depth, nil) }
                continue
            }
            if matchEntire(divider, trimmed) != nil, let blk = readBlock(lines, from: i + 1, requireSibling: true) {
                return (i, depth, blk)
            }
        }
        if allowMarkerless {
            for i in from..<lines.count {
                let (depth, raw) = unquote(lines[i])
                let trimmed = normSpaces(raw)
                if parseHeader(trimmed) != nil, let blk = readBlock(lines, from: i, requireSibling: true) {
                    return (i, depth, blk)
                }
            }
        }
        return emptyMarker
    }
    private static func locate(subject: String, text: String) -> Found {
        let hasPrefix = hit(prefix, subject)
        let lines = text.replacingOccurrences(of: "\r\n", with: "\n").replacingOccurrences(of: "\r", with: "\n").split(separator: "\n", omittingEmptySubsequences: false).map(String.init)
        guard let first = findNext(lines, from: 0, allowMarkerless: hasPrefix) else {
            return Found(read: Read(forwarded: hasPrefix), lines: lines, bodyStart: -1, quoteDepth: 0)
        }
        guard var current = first.block else {
            return Found(read: Read(forwarded: true), lines: lines, bodyStart: first.idx + 1, quoteDepth: first.depth)
        }
        var hops = 0
        while hops < 5, hit(prefix, current.read.subject) {
            guard let next = findNext(lines, from: current.bodyStart, allowMarkerless: true)?.block else { break }
            current = next
            hops += 1
        }
        return Found(read: current.read, lines: lines, bodyStart: current.bodyStart, quoteDepth: current.quoteDepth)
    }

    static func read(subject: String, text: String) -> Read {
        var r = locate(subject: subject, text: text).read
        guard r.forwarded, !r.sender.isEmpty else { return r }
        if r.subject.isEmpty { r.subject = subject }
        return r
    }

    /// Isolates the original message body from a forwarded mail when a marker or header block is found; otherwise returns `text`.
    static func body(subject: String, text: String) -> String {
        let found = locate(subject: subject, text: text)
        guard found.bodyStart >= 0 else { return text }
        guard found.bodyStart < found.lines.count else { return "" }
        return found.lines[found.bodyStart...].map { dropQuotes($0, found.quoteDepth) }.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static let shapes = ["EEE, MMM d, yyyy 'at' h:mm a", "EEE, MMM d, yyyy, h:mm a", "EEEE, d MMMM yyyy HH:mm", "EEE, d MMM yyyy HH:mm"]
    private static func zoneOffsetSeconds(_ zone: String) -> Int? {
        if zone.isEmpty { return 0 }
        let z = zone.lowercased()
        if let mins = zones[z] { return mins * 60 }
        if let m = matchEntire(numZone, z) {
            let sign = capture(m, z, 1) == "-" ? -1 : 1
            guard let h = Int(capture(m, z, 2)), let min = Int(capture(m, z, 3)), min < 60, h < 18 || (h == 18 && min == 0) else { return nil }
            return sign * (h * 3600 + min * 60)
        }
        if let m = matchEntire(namedZone, z) {
            let sign = capture(m, z, 1) == "-" ? -1 : 1
            guard let h = Int(capture(m, z, 2)) else { return nil }
            let min = Int(capture(m, z, 3)) ?? 0
            guard min < 60, h < 18 || (h == 18 && min == 0) else { return nil }
            return sign * (h * 3600 + min * 60)
        }
        return nil
    }
    private static func buildTime(year: Int, month: Int, day: Int, hourStr: String, minStr: String, secStr: String, meridiem: String, zoneStr: String) -> Date? {
        guard let rawHour = Int(hourStr), let minute = Int(minStr) else { return nil }
        let second = secStr.isEmpty ? 0 : Int(secStr) ?? -1
        guard second >= 0 else { return nil }
        let half = meridiem.lowercased().replacingOccurrences(of: ".", with: "")
        let hour: Int
        if half == "am" { guard (1...12).contains(rawHour) else { return nil }; hour = rawHour % 12 }
        else if half == "pm" { guard (1...12).contains(rawHour) else { return nil }; hour = rawHour % 12 + 12 }
        else { guard rawHour <= 23 else { return nil }; hour = rawHour }
        guard let offset = zoneOffsetSeconds(zoneStr), let tz = TimeZone(secondsFromGMT: offset) else { return nil }
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = tz
        var comps = DateComponents()
        comps.calendar = cal; comps.timeZone = tz
        comps.year = year; comps.month = month; comps.day = day
        comps.hour = hour; comps.minute = minute; comps.second = second
        guard let d = cal.date(from: comps) else { return nil }
        let back = cal.dateComponents([.year, .month, .day, .hour, .minute, .second], from: d)
        guard back.year == year, back.month == month, back.day == day, back.hour == hour, back.minute == minute, back.second == second else { return nil }
        return d
    }
    /// The time of a Date line. A line without an offset is taken as UTC.
    static func time(_ s: String) -> Date? {
        let base = unmarkOuter(normSpaces(s))
        let stripped = parensTail.stringByReplacingMatches(in: base, range: NSRange(base.startIndex..., in: base), withTemplate: "")
        let v = unmarkOuter(spaces.stringByReplacingMatches(in: stripped, range: NSRange(stripped.startIndex..., in: stripped), withTemplate: " ").trimmingCharacters(in: .whitespaces))
        if v.isEmpty { return nil }
        if let d = Mime.date(v) { return d }
        if let d = try? Date(v, strategy: .iso8601) { return d }
        for f in shapes {
            let d = DateFormatter()
            d.locale = Locale(identifier: "en_US_POSIX"); d.timeZone = .gmt; d.dateFormat = f
            if let t = d.date(from: v) { return t }
        }
        if let m = matchEntire(dmyDate, v), let month = months[capture(m, v, 2).lowercased()], let day = Int(capture(m, v, 1)), let year = Int(capture(m, v, 3)) {
            return buildTime(year: year, month: month, day: day, hourStr: capture(m, v, 4), minStr: capture(m, v, 5), secStr: capture(m, v, 6), meridiem: capture(m, v, 7), zoneStr: capture(m, v, 8))
        }
        if let m = matchEntire(mdyDate, v), let month = months[capture(m, v, 1).lowercased()], let day = Int(capture(m, v, 2)), let year = Int(capture(m, v, 3)) {
            return buildTime(year: year, month: month, day: day, hourStr: capture(m, v, 4), minStr: capture(m, v, 5), secStr: capture(m, v, 6), meridiem: capture(m, v, 7), zoneStr: capture(m, v, 8))
        }
        if let m = matchEntire(dotDate, v), let day = Int(capture(m, v, 1)), let month = Int(capture(m, v, 2)), let year = Int(capture(m, v, 3)) {
            return buildTime(year: year, month: month, day: day, hourStr: capture(m, v, 4), minStr: capture(m, v, 5), secStr: capture(m, v, 6), meridiem: capture(m, v, 7), zoneStr: capture(m, v, 8))
        }
        if let m = matchEntire(isoSpaceDate, v), let year = Int(capture(m, v, 1)), let month = Int(capture(m, v, 2)), let day = Int(capture(m, v, 3)) {
            return buildTime(year: year, month: month, day: day, hourStr: capture(m, v, 4), minStr: capture(m, v, 5), secStr: capture(m, v, 6), meridiem: "", zoneStr: capture(m, v, 7))
        }
        return nil
    }

    /// What a mail is judged by: `sender` and `name` keep who sent or forwarded it, while `original` and `originalName` carry a forward's
    /// original sender. `relayed` is the original sender of a mail that a relay brought, see `Relay.original`.
    static func judge(sender: String, name: String, subject: String, at: Date, text: String, relayed: (sender: String, name: String)? = nil) -> Judged {
        let (by, who) = relayed ?? (sender, name)
        let f = read(subject: subject, text: text)
        guard f.forwarded, !f.sender.isEmpty else { return Judged(sender: by, name: who, subject: subject, at: at) }
        return Judged(sender: by, name: who, subject: f.subject, at: f.at.map { $0 <= at ? $0 : at } ?? at, original: f.sender, originalName: f.name)
    }

    // MARK: Relays
    // A relay sends a mail on from an alias, see `Relay`. Its own words stand around the text.

    /// A name for an address that came without one: the name of its domain, as rentacar-example.example gives Rentacar Example.
    static func domainName(_ address: String) -> String {
        let labels = (address.split(separator: "@").last.map(String.init) ?? "").lowercased().split(separator: ".")
        guard labels.count > 1, let label = labels.dropLast().last else { return address }
        return label.split(whereSeparator: { $0 == "-" || $0 == "_" }).map { $0.prefix(1).uppercased() + $0.dropFirst() }.joined(separator: " ")
    }

    /// `text` without what a relay wrapped around it, and the lines it took off.
    struct Unwrapped: Equatable { var text: String, removed: [String] }

    private static let begin = Finder(#"(?im)^\s*-{2,}\s*begin email\s*-{2,}\s*$"#), end = Finder(#"(?i)^\s*-{2,}\s*end email\s*-{2,}\s*$"#)
    private static let aliasLine = Finder(#"(?i)^\s*this email was sent to your alias\s+\S+@\S+"#), bannerFrom = Finder(#"(?i)^\s*forwarded from\s+\S+@\S+"#), maskLine = Finder("(?i)manage this mask")
    /// How far from the top or the end a banner may stand, in lines.
    private static let near = 14

    static func unwrap(_ text: String) -> Unwrapped {
        // Swift takes the two signs at the end of a line of mail as one that is not "\n".
        var lines = text.replacingOccurrences(of: "\r\n", with: "\n").split(separator: "\n", omittingEmptySubsequences: false).map(String.init), removed: [String] = []
        func cut(_ from: Int, _ to: Int) { removed += lines[from..<to]; lines.removeSubrange(from..<to) }
        // The text banner: what stands before the begin line is the relay's, and so is all from the end line on.
        if let at = lines.firstIndex(where: begin.hit), at < near { cut(0, at + 1) }
        if let at = lines.firstIndex(where: end.hit), lines.count - at <= near { cut(at, lines.count) }
        if let i = lines.firstIndex(where: { !$0.isBlank }), i < near, aliasLine.hit(lines[i]) { cut(i, lines[i...].firstIndex(where: \.isBlank) ?? lines.count) }
        // The page banner: from "Forwarded from <alias>" to "Manage this mask", near the top or the end.
        for _ in 0..<2 {
            guard let start = lines.indices.first(where: { ($0 < near || lines.count - $0 <= near) && bannerFrom.hit(lines[$0]) }),
                  let stop = (start..<min(lines.count, start + near)).first(where: { maskLine.hit(lines[$0]) }) else { break }
            cut(start, stop + 1)
        }
        return Unwrapped(text: MailText.clean(lines.joined(separator: "\n")), removed: removed.map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty })
    }
}
