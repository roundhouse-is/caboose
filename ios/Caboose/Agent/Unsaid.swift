import Foundation

/// A model that fills in every field writes false, null, "none" or 0 where nothing was said. "reminder": false was sent back as one that cannot be
/// read, five times in a row, and the event was never saved. Such a field is taken out before the call is looked at, so it is the same as one that
/// was left out. The Android app does the same, and both read `unsaid.json`.
nonisolated enum Unsaid {
    private static let fields: Set = ["title", "start", "end", "weekday", "location", "notes", "zone", "calendar", "due", "reminder"]
    private static let words: Set = ["null", "none", "false", "n/a"]

    static func drop(_ tool: String, _ a: JSON) -> JSON {
        let list: String
        switch tool { case EventPlan.name: list = "events"; case CalendarChange.name: list = "changes"; case "reminder_add": list = ""; default: return a }
        guard let top = one(a).fields else { return a }
        return .object(top.map { f in f.key == list ? f.value.items.map { .init(f.key, .array($0.map(one))) } ?? f : f })
    }

    private static func one(_ e: JSON) -> JSON { e.fields.map { l in .object(l.filter { !fields.contains($0.key) || !nothing($0.key, $0.value, e) }) } ?? e }
    private static func nothing(_ k: String, _ v: JSON, _ e: JSON) -> Bool {
        if case .null = v { return true }
        if let b = v.flag { return !b }
        guard let w = v.word?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() else { return false }
        // Zero minutes is a reminder at the start. A whole day has no such minute.
        if k == "reminder" { return words.contains(w) && w != "none" || w == "0" && e["start"]?.text?.contains(/[T ]/) != true }
        // An event may be called None.
        if k == "title" { return w == "null" }
        return words.contains(w) || v.double == 0
    }
}
