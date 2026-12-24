import Foundation

/// Answers the cards of works. Which one was answered is on the disk before the computer hears it, so an app that ends in between does not
/// count anew.
nonisolated struct CardAnswers {
    let works: KeptWorks
    let now: () -> Int
    let call: (ComputerCall) async throws -> ComputerCallResult?

    /// `list` is what the person has read of the files, nil when only the card was shown. `byItself` is the yes of auto mode or "always". Nil when that may not answer this card any more: then nothing was sent, and the person
    /// is asked.
    func answer(_ work: ComputerId, _ card: ComputerOkCard, _ list: CardList?, yes: Bool, byItself: Bool) async throws -> ComputerCallResult? {
        let ok = list?.ok ?? card.ok
        var may = true
        _ = try works.change(work, now()) { w in
            may = !byItself || WorkRules.byItself(w.cards, ok: ok)
            if may, !w.cards.contains(where: { $0.ok == ok }) { w.cards.append(.init(ok: ok, byItself: byItself)) }
        }
        return may ? try await call(.allow(.init(work: work, ok: ok, yes: yes, rule: byItself))) : nil
    }
}
