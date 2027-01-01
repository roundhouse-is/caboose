import Foundation

/// A time that the person said in words, against the time of the call that is to set it. "Halb acht" is 7:30, and models read it as 8:30. In
/// English also the minutes before and after the hour: "twenty to seven" is 6:40, and models read it as 7:40. A call that says another time goes back to the model once, before anybody is asked. The Android app does the same, and both read `clock-words.json`.
nonisolated enum ClockWords {
    private static let halfDay = 720
    /// The hours after the word that says half, by that word.
    private static let hours: [String: [String: Int]] = {
        let german = "eins zwei drei vier fünf sechs sieben acht neun zehn elf zwölf"
        let lists = [
            ("halb", german), ("dreiviertel", german), ("half", "een twee drie vier vijf zes zeven acht negen tien elf twaalf"), ("half", "één"),
            ("halv", "ett två tre fyra fem sex sju åtta nio tio elva tolv"), ("halv", "et to tre fire fem seks syv otte ni ti elleve tolv"), ("halv", "ett to tre fire fem seks sju åtte ni ti elleve tolv"),
            ("wpół do", "pierwszej drugiej trzeciej czwartej piątej szóstej siódmej ósmej dziewiątej dziesiątej jedenastej dwunastej"),
        ]
        var out: [String: [String: Int]] = [:]
        for (half, words) in lists { for (i, w) in words.split(separator: " ").enumerated() { out[half, default: [:]][String(w)] = i + 1 } }
        return out
    }()
    private static let english = Dictionary(uniqueKeysWithValues: "one two three four five six seven eight nine ten eleven twelve".split(separator: " ").enumerated().map { (String($1), $0 + 1) })
    private static let half = Finder(#"(?i)(?<!\p{L})(halb|half|halv|wpół do|dreiviertel)\s+(\p{L}+|\d{1,2})(?![\p{L}\d:.]\d|\p{L})"#)
    private static let minutes = ["five": 5, "ten": 10, "quarter": 15, "twenty": 20, "twenty-five": 25, "half": 30]
    /// What stands before the time tells "at ten to twelve" from the hours from ten to twelve. In digits only what is no hour is taken before "to".
    private static let beside = Finder(#"(?i)(?<!\p{L})(at |by |about |around |for )?(five|ten|(?:a )?quarter|twenty(?:[ -]five)?|half|[12]?[05])(?:\s+minutes?)?\s+(past|after|to|till|before|of)\s+("#
        + english.keys.sorted().joined(separator: "|") + #"|\d{1,2})(?![\p{L}\d]|[:.]\d)"#)
    private static let clock = Finder(#"(?i)(?<![\d:.])(\d{1,2})(?:[:.](\d{2})(?!\d)|\s?(?:uhr|h|am|pm|a\.m|p\.m|o'clock|uur)\b)"#)
    /// Another time in words, or a span such as an hour before.
    private static let other = Finder(#"(?i)(?<!\p{L})(?:(?:um|gegen|ab|bis|auf|vor|nach|und|oder|at|to|by|until|till|about|around|past|and|or|om|tegen|tot|naar|voor|na|en|of|kl\.?|klokken|klockan|klokka|til|og|och|eller|o)\s+(?:\d{1,2}|"#
        + Set(hours.values.flatMap(\.keys) + english.keys).sorted().joined(separator: "|") + #")|mittags?|mitternacht|noon|midday|midnight|middag|middernacht|midnatt|midnat|południe|północ|vor|vorher|before|earlier|voor|zeit|ortszeit|time|tijd|"#
        + #"\p{L}*stunden?|\p{L}*minuten?|hours?|minutes?|minuter|minutter|timmar?|timme|timer|godzin\p{L}*|minut\p{L}*)(?![\p{L}\d])"#)
    private static let iso = Finder(#"^\d{4}-\d{2}-\d{2}[T ](\d{2}):(\d{2})"#)

    /// The words of each time beside an hour with the minutes after 12 o'clock that they mean, and `also` those of an hour that they can begin with. Such words
    /// can count things too, "ten to twelve eggs", so they are held only against a call in the `hour` they name.
    private static func besides(_ text: String) -> [(place: NSRange, words: String, at: [Int], also: Int?, hour: Int)] {
        beside.all(in: text).compactMap { place, g in
            let at = g[1] ?? "", all = g[0] ?? "", way = (g[3] ?? "").lowercased(), h = (g[4] ?? "").lowercased()
            var word = (g[2] ?? "").lowercased()
            if word.hasPrefix("a ") { word.removeFirst(2) }
            word = word.replacingOccurrences(of: " ", with: "-")
            guard let n = minutes[word] ?? Int(word).flatMap({ (5...25).contains($0) ? $0 : nil }), let hour = english[h] ?? Int(h).flatMap({ (1...12).contains($0) ? $0 : nil }) else { return nil }
            let after = ["past", "after"].contains(way), digits = word.first?.isNumber == true
            if way == "of" && word != "quarter" || !after && digits && n <= 12 && !["at ", "by ", "about ", "around "].contains(at.lowercased()) { return nil }
            return (place, String(all.dropFirst(at.count)).trimmingCharacters(in: .whitespaces), [(hour * 60 + (after ? n : -n) + halfDay) % halfDay],
                    after || !at.isEmpty || n > 12 || n >= hour || all.lowercased().contains("minute") ? nil : n * 60, hour % 12)
        }
    }
    /// The words of each half hour with the minutes after 12 o'clock that they can mean.
    private static func said(_ text: String, dutch: Bool) -> [(words: String, at: [Int])] {
        half.groups(text.precomposedStringWithCanonicalMapping).compactMap { g in
            let w = (g[1] ?? "").lowercased(), n = (g[2] ?? "").lowercased(), digit = Int(n).flatMap { (1...12).contains($0) ? $0 : nil }
            let coming = (hours[w]?[n] ?? digit.flatMap { w != "half" || dutch ? $0 : nil }).map { $0 * 60 - (w == "dreiviertel" ? 15 : 30) }
            // English begins the word as Dutch does. Written numbers tell them apart; digits follow the message language (English by default).
            let began = w == "half" ? (english[n] ?? digit.flatMap { dutch ? nil : $0 }).map { $0 * 60 + 30 } : nil
            let at = [coming, began].compactMap(\.self).map { $0 % halfDay }
            return at.isEmpty ? nil : (g[0] ?? "", at)
        }
    }

    /// The first time of day in the arguments of a call, in minutes, or nil.
    static func at(_ args: JSON) -> Int? {
        if let h = args["hour_n"]?.count { return h * 60 + (args["minute_n"]?.count ?? 0) }
        func first(_ e: JSON) -> Int? {
            switch e {
            case .string(let s): return iso.groups(s).first.flatMap { g in Int(g[1] ?? "").flatMap { h in Int(g[2] ?? "").map { h * 60 + $0 } } }
            case .array(let l): return l.lazy.compactMap(first).first
            case .object(let l): return l.lazy.compactMap { first($0.value) }.first
            default: return nil
            }
        }
        return first(args)
    }

    private static func shown(_ m: Int) -> String { String(format: "%02d:%02d", m / 60, m % 60) }
    /// `m` in the morning or in the evening, whichever is nearer to `at`.
    private static func near(_ m: Int, _ at: Int) -> Int {
        func away(_ x: Int) -> Int { min(abs(x - at), 2 * halfDay - abs(x - at)) }
        return away(m) <= away(m + halfDay) ? m : m + halfDay
    }

    /// What the model is told when the person wrote `text` and the call says `at`, or nil when nothing speaks against it.
    static func doubt(_ text: String, _ at: Int, language: String? = nil) -> String? {
        let low = language?.lowercased() ?? ""
        let dutch = low == "nl" || low.hasPrefix("nl-") || low.hasPrefix("nl_")
        let here = text.precomposedStringWithCanonicalMapping, beside = besides(here), l = said(text, dutch: dutch) + beside.map { ($0.words, $0.at) }, now = at % halfDay
        guard let s = l.first, !l.contains(where: { $0.at.contains(now) }), !beside.contains(where: { $0.also != nil && ($0.also == now || now / 60 != $0.hour) }) else { return nil }
        let rest = NSMutableString(string: here)
        for b in beside.reversed() { rest.replaceCharacters(in: b.place, with: " ") }
        // With another time in the message, nobody but the person knows which of the two is for the call. Models that were right took the wrong one when told.
        if clock.hit(rest as String) || other.hit(rest as String) { return nil }
        let call = shown(at), meant = s.at.map { shown(near($0, at)) }.joined(separator: " or ")
        return "Not set yet: the user wrote \"\(s.words)\". On a clock that is \(meant), and this call says \(call). Call the tool again now with \(meant). "
            + "Keep \(call) only when the user asked for another time than the one they wrote, such as an hour after it."
    }
}
