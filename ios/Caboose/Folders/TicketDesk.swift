import Foundation

/// Which ticket belongs to a booking and a moment. It takes the bookings and the codes of a folder and no page, so that every place that names
/// a booking can offer its ticket. A paper whose codes are not read, or whose file is gone, has no ticket here, and its button stays.
nonisolated struct TicketDesk: Sendable {
    let deck: BoardingPassDeck
    private let lost: Set<Int>, now: Date

    static let none = TicketDesk(deck: .hidden, lost: [], now: .distantPast)
    private init(deck: BoardingPassDeck, lost: Set<Int>, now: Date) { self.deck = deck; self.lost = lost; self.now = now }

    /// `codes` are those that were read, by the paper, and `lost` the papers whose file is gone. `same` answers for the lines of what to bring,
    /// see `BringLines`.
    init(_ state: FolderState, codes: [Int: [DetectedCode]], trip: FolderTrip?, frame: TripFrame?, terms: AgreementTerms.Result?, now: Date, today: Day, lost: Set<Int> = [],
         same: (String, String) -> Bool? = { _, _ in nil }) {
        deck = codes.isEmpty ? .hidden : BoardingPasses.of(trip: trip, frame: frame, state: state, codesByPaper: codes, today: today, terms: terms, now: now, same: same)
        self.lost = lost; self.now = now
    }

    /// The tickets that `card` shows itself, one for each code. A code that fits the booking for sure goes before one that may be old.
    func on(_ card: MomentCard.Card?) -> [BoardingPassItem] {
        guard let card, deck.visible, Leg.ways.contains(card.legType) else { return [] }
        let fits = deck.passes.filter { p in !lost.contains(p.paperId) && !p.entries.isDisjoint(with: card.sources) }
        let sure = fits.filter { !Self.differs(card, $0) }
        return sure.isEmpty ? fits : sure
    }

    /// The deck without `shown`, so that each ticket stands in one place.
    func without(_ shown: [BoardingPassItem]) -> BoardingPassDeck {
        if shown.isEmpty { return deck }
        let ids = Set(shown.map(\.id)), rest = deck.passes.filter { !ids.contains($0.id) }
        return rest.isEmpty ? .hidden : BoardingPassDeck(visible: deck.visible, initialIndex: BoardingPasses.first(rest, now), passes: rest)
    }

    /// True when `item` may be old for the booking of `card`. Another ride of the same ticket says nothing about this one.
    private static func differs(_ card: MomentCard.Card, _ item: BoardingPassItem) -> Bool { item.unsure || item.rides.contains { $0.doubtful && card.sources.contains($0.entry) } }

    /// True when the ticket on `card` says Compare. A doubtful booking says so itself.
    static func compare(_ card: MomentCard.Card, _ item: BoardingPassItem) -> Bool { differs(card, item) && !card.doubtful }

    /// What the ticket says beside Compare, about the bookings `on`: what its paper has otherwise, or only that nobody knows what the code is for.
    static func says(_ item: BoardingPassItem, on: [Int]? = nil) -> String {
        let l = notes(item, on: on)
        return l.isEmpty ? unclear : l.map(\.note.line).joined(separator: " ")
    }
    /// What differs between the ticket and the bookings `on`, each once and with its booking.
    static func notes(_ item: BoardingPassItem, on: [Int]? = nil) -> [(entry: Int, note: BookingCompare.Note)] {
        let on = on ?? item.entries.sorted(); var seen = Set<[String]>()
        return (on.compactMap { id in item.changed[id].map { (entry: id, note: $0) } } + item.rides.filter { on.contains($0.entry) }.compactMap { r in r.note.map { (entry: r.entry, note: $0) } })
            .filter { seen.insert($0.note.lines).inserted }
    }
    private static let unclear = "Compare: this code may be for something else."

    static func button(_ card: MomentCard.Card) -> String { buttons[card.legType == Leg.flight ? 1 : 0] }
    static let buttons = ["Show ticket", "Show boarding pass"]

    /// "Show the ticket for the 13:14 train to Nordhafen". It names no train that is not sure, and never what is in the code.
    static func spoken(_ card: MomentCard.Card, _ item: BoardingPassItem) -> String {
        let ride = card.doubtful ? nil : item.rides.first { card.sources.contains($0.entry) && !$0.doubtful }
        return (card.legType == Leg.flight ? "Show the boarding pass" : "Show the ticket") + (ride.map { " for the \($0.said)" } ?? "")
    }
}
