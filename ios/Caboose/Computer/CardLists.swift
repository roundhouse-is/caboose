import Foundation

/// The list behind a card, as far as it is here.
nonisolated struct CardList: Equatable, Sendable {
    /// The card that these files belong to. A yes to them goes out with it, and never with that of a newer card.
    let ok: ComputerId
    let moves: [ComputerMove]
    /// Of all pages.
    let count: Int
    /// The computer gets it back as it came. Nil when all is here.
    let more: String?
}

/// Reads the list behind a card, page by page. `showList` asks the computer, with the work and `after`.
nonisolated struct CardLists {
    let showList: (ComputerId, String?) async throws -> ComputerCallResult?

    /// `shown` with its next page, or the first page. When the work has another card by now it begins anew, and `ok` is another one: the person
    /// has to read it again. Nil when there is no list, such as after the end of the work.
    func next(_ work: ComputerId, _ card: ComputerOkCard, _ shown: CardList? = nil) async throws -> CardList? {
        if let shown, shown.more == nil { return shown }
        switch try await showList(work, shown?.more) {
        case .moves(let page):
            if let shown, let ok = page.ok, ok != shown.ok { return try await next(work, card) }
            // An older computer does not say whose list it is. A card from before the list can only be too old, and that is refused.
            return CardList(ok: page.ok ?? shown?.ok ?? card.ok, moves: (shown?.moves ?? []) + page.moves, count: page.count, more: page.moves.isEmpty ? nil : page.more)
        case .fault(let f) where f.why == .changed && shown != nil: return try await next(work, card)
        default: return nil
        }
    }
}
