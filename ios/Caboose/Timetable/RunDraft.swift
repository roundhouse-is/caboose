import Foundation

/// A scheduled run as the model understood it from what somebody said. `placeless`: it depends on where they are, which a run cannot know.
/// The words of the request and the rules are those of the Android app.
nonisolated struct RunDraft: Equatable {
    var name: String, prompt: String, times: Repeat, hour: Int, minute: Int
    /// The day of one that comes once. Nil when nobody has named one.
    var day: Date?
    /// Nil for one of an old backup, which may use any.
    var tools: Set<String>?
    var placeless = false
    /// The moment of one that comes once. Without a day it is the next time that the clock shows this hour.
    func once(_ now: Date) -> Date? {
        guard times == .once else { return nil }
        return day.flatMap { Calendar.current.date(bySettingHour: hour, minute: minute, second: 0, of: $0) } ?? Repeat.daily.next(hour, minute, after: now)
    }

    static let lost = "Caboose did not understand that as a plan. Fill in the rest yourself."
    private static let again = "That was not the JSON object that was asked for. Reply with that object only, and with no other word."

    /// The language comes before the day, which changes.
    static func system(_ tools: [String], language: String, now: Date = .now, zone: TimeZone = .current) -> String {
        "Turn the user's request into a schedule. Reply with ONLY compact JSON: {\"name\":\"short title\",\"prompt\":\"what the assistant should do each run, written as an instruction in plain words for one single run, with no tool names and, in any language, no word about when or how often it runs, since kind, weekday, hour, minute and date hold that\",\"kind\":\"daily|weekdays|weekly|once\",\"weekday\":\"1-7 for weekly, Monday is 1, else empty\",\"hour\":0-23,\"minute\":0-59,\"date\":\"yyyy-MM-dd or empty\",\"tools\":[tool names the run needs, only from: \(tools.joined(separator: ", "))],\"needs_place\":true only if the answer depends on where the user is and the request names no place, else false}. " + PersonLanguage.line(language) + " Today is \(day(now, zone))."
    }
    static func day(_ d: Date, _ zone: TimeZone = .current) -> String { d.formatted(.iso8601.year().month().day().timeZone(separator: .omitted).locale(Locale(identifier: "en_US_POSIX"))).prefix(10).description }

    /// Nil when `raw` holds no plan. What a plan leaves out gets a plain default, because somebody sees it before it counts.
    static func parse(_ raw: String, _ words: String, _ known: Set<String>, now: Date = .now) -> RunDraft? {
        guard let from = raw.firstIndex(of: "{"), let to = raw.lastIndex(of: "}"), from < to, let j = JSON.parse(String(raw[from...to])), j.fields != nil else { return nil }
        func text(_ k: String) -> String? {
            guard let v = j[k], v.fields == nil, v.items == nil, v != .null else { return nil }
            let t = (v.text ?? v.encoded).trimmingCharacters(in: .whitespacesAndNewlines)
            return t.isEmpty ? nil : t
        }
        // Without a time or a repeat it is an object, but no plan.
        let kind = text("kind")?.lowercased(), hour = text("hour").flatMap(Int.init), said = kind.flatMap { ["daily", "weekdays", "weekly", "once"].contains($0) ? $0 : nil }
        guard said != nil || hour != nil else { return nil }
        // Without a day a weekly one begins with that of today, and the form shows it.
        let weekday = text("weekday").flatMap(Int.init).flatMap { (1...7).contains($0) ? $0 : nil } ?? (Calendar.current.component(.weekday, from: now) + 5) % 7 + 1
        return RunDraft(
            name: text("name") ?? short(words), prompt: text("prompt") ?? words, times: said == "weekly" ? .weekly(weekday) : Repeat(said ?? "daily") ?? .daily,
            hour: min(max(hour ?? 7, 0), 23), minute: min(max(text("minute").flatMap(Int.init) ?? 0, 0), 59), day: text("date").flatMap { $0.count == 10 ? When.date($0) : nil },
            tools: RunTools.drafted(j["tools"]?.items?.compactMap(\.text) ?? [], known), placeless: text("needs_place") == "true")
    }
    /// A name for a run that has none.
    static func short(_ words: String) -> String {
        let t = words.split(whereSeparator: \.isWhitespace).joined(separator: " ")
        return t.count > 30 ? t.prefix(30).trimmingCharacters(in: .whitespaces) + "…" : t
    }

    /// An answer that is no plan is sent back once. Nil when the second one is none either.
    @MainActor static func of(_ system: String, _ words: String, _ known: Set<String>, ask: ([JSON]) async throws -> String) async throws -> RunDraft? {
        let first = [Prompt.message(.system, system), Prompt.message(.user, words)], raw = try await ask(first)
        if let d = parse(raw, words, known) { return d }
        // Some servers refuse a message without words.
        let more = raw.isBlank ? first : first + [Prompt.message(.assistant, String(raw.prefix(2_000))), Prompt.message(.user, again)]
        return parse(try await ask(more), words, known)
    }
}
