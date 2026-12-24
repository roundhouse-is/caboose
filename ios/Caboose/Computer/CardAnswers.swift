import Foundation

/// Answers the cards of works. Which one was answered is on the disk before the computer hears it, so an app that ends in between does not
/// count anew.
struct CardAnswers {
    let keep: ComputerKeep, computer: ComputerId
    let now: () -> Int
    let call: (ComputerCall) async throws -> ComputerCallResult?

    /// `byItself` is the yes of auto mode or "always". Nil when that may not answer this card any more: then nothing was sent, and the person
    /// is asked.
    func answer(_ work: ComputerId, _ ok: ComputerId, yes: Bool, byItself: Bool) async throws -> ComputerCallResult? {
        var may = true
        try keep.change(computer, work, now: now()) { w in
            may = !byItself || WorkRules.byItself(w.cards, ok: ok)
            if may, !w.cards.contains(where: { $0.ok == ok }) { w.cards.append(.init(ok: ok, byItself: byItself)) }
        }
        return may ? try await call(.allow(.init(work: work, ok: ok, yes: yes, rule: byItself))) : nil
    }
}
