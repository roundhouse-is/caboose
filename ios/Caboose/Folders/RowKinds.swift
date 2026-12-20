import Foundation

/// How far a field of a row is shown, from most to least. A recipe may only move a field down this list.
nonisolated enum Seen: String, CaseIterable, Comparable, Sendable {
    /// In the list.
    case row
    /// In the row only when something is wrong with it.
    case warning
    /// On the item's own page.
    case open
    /// Only after the folder's lock.
    case locked
    /// Not shown at all.
    case never

    static func < (a: Seen, b: Seen) -> Bool { allCases.firstIndex(of: a)! < allCases.firstIndex(of: b)! }
}

/// The fixed row kinds of folders and the visibility of each field, set in code and never by a model. A recipe picks a row kind and may lower a
/// field; it cannot invent a kind or a field. The general folder draws its numbers as the kind `note`. See docs/design/generated-folders.md. The
/// table is in recipes.json, which both apps are held to. The same as `RowKinds` of the Android app.
nonisolated enum RowKinds {
    typealias Fields = KeyValuePairs<String, Seen>

    /// Each kind with its fields in order.
    static let all: [(kind: String, fields: Fields)] = [
        ("bill", ["name": .row, "what_for": .row, "amount": .row, "pay_by": .row, "state": .row, "account": .warning, "reference": .open, "invoice_number": .open, "code": .open,
                  "paid_to": .open, "patient": .open, "address": .open, "invoice_lines": .locked, "fee_codes": .locked]),
        ("subscription", ["name": .row, "what_for": .row, "per_month": .row, "per_year": .row, "next_charge": .row, "how_to_end": .row, "term": .open, "notice": .open,
                          "account": .warning, "contract_number": .open, "price_change": .warning]),
        ("order", ["name": .row, "item": .row, "state": .row, "day": .row, "order_number": .open, "carrier": .open, "tracking": .open, "address": .open, "missing": .warning]),
        ("medicine", ["name": .row, "strength": .row, "order_by": .row, "dose": .open, "pack": .open, "diagnosis": .locked]),
        ("appointment", ["name": .row, "when": .row, "place": .row, "address": .open, "phone": .open, "reason": .locked]),
        ("booking", ["name": .row, "when": .row, "from_to": .row, "number": .open, "seat": .open, "gate": .open, "traveller": .open, "tight": .warning]),
        ("result", ["name": .row, "day": .row, "value": .locked, "range": .locked]),
        ("step", ["words": .row, "by": .row, "who": .row, "quote": .open]),
        ("person", ["name": .row, "role": .row, "phone": .open, "email": .open, "address": .open]),
        ("note", ["words": .row, "day": .row, "case": .row, "order": .row, "booking": .row, "tracking": .row, "serial": .open, "phone": .open, "account": .warning,
                  "address": .open, "other": .open, "card": .never, "pin": .never, "password": .never]),
    ]

    static func seen(_ kind: String, _ field: String) -> Seen? { all.first { $0.kind == kind }?.fields.first { $0.key == field }?.value }

    /// True when a recipe may show `field` of `kind` as `to`: only towards less, and never a field that is not shown at all.
    static func lower(_ kind: String, _ field: String, to: Seen) -> Bool {
        guard let now = seen(kind, field) else { return false }
        return now != .never && to >= now
    }

    /// The field of the general folder that a number fills, by its label.
    static func field(_ e: FolderEntry) -> String { seen(note, e.label) != nil ? e.label : "other" }

    /// Up to two sure numbers whose field is shown in the list, the case first. They stand on top of the general folder.
    static func key(_ numbers: [FolderEntry]) -> [FolderEntry] {
        let l = numbers.filter { $0.sure && $0.kind == .number && seen(note, field($0)) == .row }
        func rank(_ e: FolderEntry) -> Int { first.firstIndex(of: e.label) ?? first.count }
        return Array(l.enumerated().sorted { (rank($0.element), $0.offset) < (rank($1.element), $1.offset) }.map(\.element).prefix(2))
    }

    /// What the general folder says on top about a field that is shown only when it is wrong: a new account that is not the one before, and
    /// that the person has not looked at. A first account is no change.
    static func warnings(_ numbers: [FolderEntry]) -> [String] {
        var out: [String] = []
        for e in warned(numbers) { if let w = said[e.label], !out.contains(w) { out.append(w) } }
        return out
    }
    /// The numbers that `warnings` speaks of, the first of each kind, so that the warning on top carries their This is right and their rows do not
    /// say it again.
    static func warned(_ numbers: [FolderEntry]) -> [FolderEntry] {
        var out: [FolderEntry] = []
        for e in numbers where e.kind == .number && seen(note, field(e)) == .warning && !e.sure && e.doubt == .new
            && numbers.contains(where: { $0.sure && $0.label == e.label && $0.at < e.at && plain($0.value) != plain(e.value) }) {
            if said[e.label] != nil, !out.contains(where: { $0.label == e.label }) { out.append(e) }
        }
        return out
    }
    static func warning(_ e: FolderEntry) -> String? { said[e.label] }
    /// What to do about a new account, under its warning.
    static let check = "Call them on a number you already know before you pay."

    private static func plain(_ s: String) -> String { s.filter { $0.isLetter || $0.isNumber }.uppercased() }
    private static let note = "note", first = ["case", "order", "booking"]
    private static let said = ["account": "New account. Check before paying."]
}
