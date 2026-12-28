import Foundation

/// Times in a sentence as one says them. Daytime needs no more than the hour, and any other hour says when it is.
nonisolated enum ClockSay {
    private static let time = try! NSRegularExpression(pattern: #"(?<![\d:])([01]\d|2[0-3]):([0-5]\d)(?![\d:])"#)
    private static let hours = ["twelve", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven"]
    static func of(_ text: String) -> String {
        let ns = NSMutableString(string: text)
        for m in time.matches(in: text, range: NSRange(location: 0, length: ns.length)).reversed() {
            let h = Int(ns.substring(with: m.range(at: 1)))!, minutes = ns.substring(with: m.range(at: 2))
            let part = h < 5 ? " at night" : h < 12 ? " in the morning" : h < 19 ? "" : " in the evening"
            let said = h == 0 && minutes == "00" ? "midnight" : h == 12 && minutes == "00" ? "noon"
                : minutes == "00" ? "\(hours[h % 12]) o'clock\(part)" : minutes == "30" ? "half past \(hours[h % 12])\(part)" : "\(h % 12 == 0 ? 12 : h % 12):\(minutes)\(part)"
            ns.replaceCharacters(in: m.range, with: said)
        }
        return ns as String
    }
}

/// The sentence of a card, from its own facts and in the app's words. A model has no part in it. The same in both apps, `spoken-card.json`.
nonisolated enum SpokenCard {
    /// A longer text is read aloud only when the person wants to hear it.
    static let long = 240
    /// So much of a question that has no sentence of its own is spoken. The card has the rest.
    private static let most = 300
    /// A folder of the health kind is under the lock, so its words are not said.
    static let locked = "A question waits for you. Unlock Caboose to see it."
    static let password = "This needs something that only you can type. It is on the card."

    private static func word(_ a: JSON, _ k: String) -> String { (a[k]?.word ?? "").trimmingCharacters(in: .whitespacesAndNewlines) }
    private static func flat(_ s: String, _ max: Int = 120) -> String {
        let t = MailText.clean(s).split(whereSeparator: \.isWhitespace).joined(separator: " ")
        return t.count <= max ? t : t.prefix(max - 1).trimmingCharacters(in: .whitespaces) + "…"
    }
    /// Ends like a sentence, so that a voice makes a pause.
    private static func end(_ s: String) -> String { s.last.map { ".!?…".contains($0) } == true ? s : s + "." }
    private static func big(_ s: String) -> String { s.prefix(1).uppercased() + s.dropFirst() }

    private static func format(_ f: String, _ d: Date, _ zone: TimeZone) -> String {
        let x = DateFormatter()
        x.locale = Locale(identifier: "en_GB"); x.timeZone = zone; x.dateFormat = f
        return x.string(from: d)
    }
    private static func moment(_ at: Date, _ today: Date, _ zone: TimeZone) -> String {
        var c = Calendar(identifier: .gregorian)
        c.timeZone = zone
        let days = c.dateComponents([.day], from: c.startOfDay(for: today), to: c.startOfDay(for: at)).day ?? 9
        let day = days == 0 ? "today" : days == 1 ? "tomorrow" : format(c.component(.year, from: at) == c.component(.year, from: today) ? "EEEE d MMMM" : "EEEE d MMMM yyyy", at, zone)
        return "\(day), \(format("HH:mm", at, zone))"
    }
    private static func due(_ a: JSON, _ zone: TimeZone) -> Date? { When.date(word(a, "due"), zone: zone) }

    /// `tool`: its name. `args` and `summary`: as the card shows them.
    static func of(_ id: String, _ revision: Int, tool: String, label: String, args: JSON, summary: String, today: Date = .now, zone: TimeZone = .current) -> AskedCard {
        func card(_ facts: String, _ short: String, _ name: String, _ read: String = "", light: Bool = false) -> AskedCard {
            let f = ClockSay.of(end(facts))
            return AskedCard(id: id, version: revision, say: "\(f) \(read.isEmpty ? short : SpokenAsk.readIt)", short: short, name: name, read: read, light: light)
        }
        /// What the card says, line by line. Its first line is mostly a question already, and only one is asked.
        func plain(_ short: String, _ name: String) -> AskedCard {
            var said = ""
            for l in summary.split(separator: "\n").map({ flat(String($0), 160) }) where !l.isEmpty {
                var line = l
                while line.hasSuffix("?") { line.removeLast() }
                let s = end(line)
                if said.count + s.count > most { break }
                said += (said.isEmpty ? "" : " ") + s
            }
            return card(said.isEmpty ? flat(summary, most) : said, short, name)
        }
        switch tool {
        case "reminder_add":
            let title = flat(word(args, "title")).nonEmpty ?? "Reminder"
            return card("Reminder: \(title)" + (due(args, zone).map { ", " + moment($0, today, zone) } ?? ""), summary.hasPrefix("Change ") ? "Shall I change it?" : "Shall I set it?", "the reminder \(title)", light: true)
        case "email_send":
            let to = people(word(args, "to")), body = MailText.clean(word(args, "body")).trimmingCharacters(in: .whitespacesAndNewlines), about = flat(word(args, "subject"))
            return body.count <= long ? card("To \(to): \(flat(body, long))", "Shall I send it?", "the mail to \(to)")
                : card("A mail to \(to)" + (about.isEmpty ? "" : ", about \(about)"), "Shall I send it?", "the mail to \(to)", end(body))
        case "message_draft", "messages_draft":
            let to = people(word(args, "to")).nonEmpty ?? "nobody yet", body = MailText.clean(word(args, "body")).trimmingCharacters(in: .whitespacesAndNewlines)
            return body.count <= long ? card("A message to \(to)" + (body.isEmpty ? "" : ": \(flat(body, long))"), "Shall I open it for you to send?", "the message to \(to)")
                : card("A message to \(to)", "Shall I open it for you to send?", "the message to \(to)", end(body))
        case "calendar_change": return plain("Shall I change it?", "the change in your calendar")
        default: return plain("Shall I do it?", "\"\(label)\"")
        }
    }

    /// What the judge hears of a card whose day is open. The question of the card has words of the source, which could tell it what to say.
    static let whichDay = "Which day is it?"
    /// The card of events has its own words. New ones have no guests and go out again with Undo. One that is there may have some. `moved`: what the last change did, so that only that is said.
    @MainActor static func event(_ id: String, _ plan: EventPlan, moved: String = "") -> AskedCard {
        let question = plan.askedAloud, kept = plan.kept
        return AskedCard(id: id, version: plan.revision, say: ClockSay.of(moved.isEmpty ? plan.spoken : "\(end(moved)) \(question)"), short: plan.open > 0 ? whichDay : question,
                         name: kept.count == 1 ? "the event \(flat(kept[0].title, 80))" : "the \(kept.count) events", light: !kept.contains(where: \.fixed))
    }

    /// `card` after a change, saying only what is different from `was`. Every value that differs is said, also one that nobody asked to change:
    /// who hears the question must hear what the yes is for.
    static func changed(_ card: AskedCard, tool: String, was: JSON, now: JSON, today: Date = .now, zone: TimeZone = .current) -> AskedCard {
        let keys = Set(CardChange.differs(was, now))
        var parts: [String] = []
        switch tool {
        case "reminder_add":
            guard keys.isSubset(of: ["title", "due"]), let b = due(now, zone) else { return card }
            if keys.contains("title") { parts.append(flat(word(now, "title"))) }
            if keys.contains("due"), due(was, zone) != b {
                var c = Calendar(identifier: .gregorian)
                c.timeZone = zone
                parts.append(due(was, zone).map { c.isDate($0, inSameDayAs: b) } == true ? format("HH:mm", b, zone) : moment(b, today, zone))
            }
        case "email_send":
            guard keys.isSubset(of: ["to", "subject", "body"]) else { return card }
            if keys.contains("to") { parts.append("To \(people(word(now, "to")))") }
            if keys.contains("subject") { parts.append("Subject: \(flat(word(now, "subject")))") }
            if keys.contains("body") { parts.append(card.read.isEmpty ? flat(word(now, "body"), long) : "The text is a new one") }
        default: return card
        }
        guard !parts.isEmpty else { return card }
        var c = card
        c.read = keys.contains("body") ? card.read : ""
        c.say = big(ClockSay.of(parts.map { end(big($0)) }.joined(separator: " "))) + " " + (c.read.isEmpty ? card.short : SpokenAsk.readIt)
        return c
    }

    private static func people(_ to: String) -> String {
        let l = to.split { $0 == "," || $0 == ";" }.map { a in
            let name = (a.split(separator: "<", omittingEmptySubsequences: false).first ?? "").trimmingCharacters(in: CharacterSet(charactersIn: " \""))
            return flat(name.isEmpty ? a.trimmingCharacters(in: CharacterSet(charactersIn: " <>")) : name, 60)
        }.filter { !$0.isEmpty }
        return l.count > 3 ? "\(l.count) people" : l.count > 1 ? l.dropLast().joined(separator: ", ") + " and " + l.last! : l.first ?? ""
    }
}
private nonisolated extension String { var nonEmpty: String? { isEmpty ? nil : self } }

/// Whether words in Live take back the last thing that was done in it. Only asked while there is such a thing. The same words in both apps.
nonisolated enum SpokenUndo {
    static let question = "A voice assistant has just done \"did\" for the person, and they now say \"said\". Do they ask to take exactly that back, such as \"undo that\", \"take it out again\" or \"no, that was wrong, remove it\"? Answer no when they want something else, another change, or to undo another thing."
    private static let at = 0.6

    /// `did` is the name of the tool in the app's own words, never a text that somebody else wrote.
    static func ask(_ did: String, _ said: String, decide: ([Question], JSON, Double) async -> Scored, word: (String, String, Double) async -> DecideWord?) async -> Bool {
        if said.isBlank { return false }
        let state = JSON.obj(("did", .string(did)), ("said", .string(String(said.prefix(500)))))
        // The quick one alone says no, so an ordinary request waits only for that.
        let got = await decide([Question(name: "undo", words: question)], state, 1.5)
        if case .of = got, (got.chance("undo") ?? 0) < at { return false }
        if case .silent = got { return false }
        return await word(question, state.encoded, 4) == .yes
    }
}
