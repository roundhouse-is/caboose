import Foundation

/// "What this mail adds": the rows of the card on top of a kept mail, each one an entry of the folder or a field of its booking data, in
/// Caboose's words and with no model. Pure, and the same as on Android; the cases are in `mail-view.json`.
nonisolated enum MailCard {
    /// `quote` is the sentence of the mail that the row rests on, `note` the line for booking data that differs from it, `compare` a row that
    /// does not agree with its sentence.
    struct Row: Equatable, Sendable, Identifiable {
        var label: String, value: String, quote = "", note = "", compare = false
        var id: String { label }
    }

    struct Card: Equatable, Sendable {
        var rows: [Row] = []
        var copyLabel = "", copy = "", map = "", call = ""
        var isEmpty: Bool { rows.isEmpty }
    }

    /// `address` with the only places a line may break: after the at sign and before a dot. Zero-width, so copying and reading give the address.
    static func breakable(_ address: String) -> String { address.replacingOccurrences(of: "@", with: "@\u{200B}").replacingOccurrences(of: ".", with: "\u{200B}.") }
    /// `words` with each address in them `breakable`.
    static func breaksIn(_ words: String) -> String { words.replacing(/[^\s@]+@[^\s@]+/) { breakable(String($0.output)) } }

    private static let most = 6
    private static let days = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]
    private static let months = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"]

    /// "Sun 27 Dec 2026, 10:00" from 2026-12-27T10:00, or the day alone.
    static func at(_ value: String, day: Day? = nil) -> String {
        guard let d = FolderCheck.date(value) ?? day else { return value.hasPrefix("T") ? String(value.dropFirst()) : value }
        let t = FolderCheck.time(value).map { String(format: ", %02d:%02d", $0.hour, $0.minute) } ?? ""
        return "\(days[d.weekday - 1]) \(d.day) \(months[d.month - 1]) \(d.year)\(t)"
    }

    private static func money(_ es: [FolderEntry]) -> String? {
        guard let e = es.first(where: { $0.kind == .money }) else { return nil }
        return e.value + ((e.label + " " + e.words + " " + e.quote).range(of: #"\bpaid\b"#, options: [.regularExpression, .caseInsensitive]) != nil ? ", paid" : "")
    }

    private static func place(_ s: TripSpot) -> String { s.address.isEmpty ? s.shown : s.address }

    private static func note(_ e: FolderEntry, _ leg: Leg) -> String { leg.data ? BookingDiff.line(value: e.value, quote: e.quote) ?? "" : "" }

    private static func trip(_ e: FolderEntry, _ leg: Leg, _ others: [FolderEntry]) -> [Row] {
        var rows: [Row] = []
        func add(_ label: String, _ value: String, _ note: String = "", _ compare: Bool = false) {
            if !value.trimmingCharacters(in: .whitespaces).isEmpty { rows.append(Row(label: label, value: value, quote: e.quote, note: note, compare: compare)) }
        }
        let start = FolderCheck.date(e.value), when = e.value.isEmpty ? "" : at(e.value)
        let ends = leg.end.isEmpty ? "" : at(leg.end, day: start), compare = e.doubt == .compare
        let cancel = others.first { $0.kind == .deadline && ($0.label + " " + $0.words).range(of: "cancel", options: .caseInsensitive) != nil }.map { at($0.value) } ?? ""
        switch leg.type {
        case Leg.car:
            add("Booking", leg.booking); add("Pick-up", when, note(e, leg), compare); add("Return", ends); add("Where", place(leg.from)); add("Price", money(others) ?? "")
        case Leg.stay:
            add("Booking", leg.booking); add("Check-in", when, note(e, leg), compare); add("Check-out", ends); add("Where", place(leg.from)); add("Price", money(others) ?? ""); add("Free cancellation until", cancel)
        case Leg.table, Leg.event:
            add("Booking", leg.booking); add("When", when, note(e, leg), compare); add("Where", place(leg.from))
        default:
            add("Booking", leg.booking)
            add("Leaves", when + (!leg.from.shown.isEmpty && leg.moves ? " from \(leg.from.shown)" : ""), note(e, leg), compare)
            add("Arrives", ends + (!leg.to.shown.isEmpty && leg.moves && !ends.isEmpty ? " at \(leg.to.shown)" : ""))
            add("Travellers", leg.people.map(\.name).filter { !$0.isEmpty }.joined(separator: ", "))
        }
        return rows
    }

    /// A step's word for a person: what it asks, never the raw label of the model.
    private static func stepLabel(_ label: String) -> String {
        switch label {
        case "answer": "To answer"
        case "pay": "To pay"
        case "send": "To send"
        case "visit": "Visit"
        default: "To do"
        }
    }

    private static func plain(_ e: FolderEntry) -> Row? {
        let label = e.kind == .step ? stepLabel(e.label) : e.kind == .event && e.label == FolderEntry.away ? "Away" : e.label.isEmpty ? [FolderEntry.Kind.money: "Amount", .deadline: "Date", .number: "Number", .person: "Person"][e.kind] ?? "When" : e.label
        let value: String
        switch e.kind {
        case .deadline, .appointment, .event, .expect, .act: value = FolderCheck.date(e.value) != nil ? at(e.value) : (e.value.isEmpty ? e.words : e.value)
        case .step: value = e.words.isEmpty ? e.value : e.words
        default: value = e.value.isEmpty ? e.words : e.value
        }
        return value.trimmingCharacters(in: .whitespaces).isEmpty ? nil : Row(label: label, value: value, quote: e.quote, compare: e.doubt == .compare)
    }

    /// `entries` are the entries of this one mail.
    static func of(_ entries: [FolderEntry]) -> Card {
        let live = entries.filter(\.current)
        let legs = live.compactMap { e in Leg.of(e).map { (e, $0) } }
        var card = Card(), rows: [Row] = []
        if let (e, leg) = legs.first {
            rows += trip(e, leg, live.filter { $0.kind != .plan })
            card.copy = leg.booking; card.copyLabel = leg.booking.isEmpty ? "" : "Copy booking number"
            card.map = leg.from.known && !leg.from.address.isEmpty ? place(leg.from) : ""
            card.call = leg.from.phone
        } else {
            rows += live.compactMap(plain)
            if let n = live.first(where: { $0.kind == .number }) { card.copy = n.value; card.copyLabel = "Copy " + (n.label.isEmpty ? "number" : n.label.lowercased()) }
        }
        card.rows = Array(rows.prefix(most))
        return card
    }
}
