import Foundation

/// Answers the cards of works. Which one was answered is on the disk before the computer hears it, so an app that ends in between does not
/// count anew.
nonisolated struct CardAnswers {
    let works: KeptWorks
    let now: () -> Int
    let call: (ComputerCall) async throws -> ComputerCallResult?

    /// `list` is what the person has read of the files, nil when only the card was shown. `byItself` is the yes of auto mode or "always". Nil when that may not answer this card any more: then nothing was sent, and the person
    /// is asked. `sent` hears that it goes out. When nothing comes back after that, nobody knows whether it counts.
    func answer(_ work: ComputerId, _ card: ComputerOkCard, _ list: CardList?, yes: Bool, byItself: Bool, sent: () -> Void = {}) async throws -> ComputerCallResult? {
        let ok = list?.ok ?? card.ok
        var may = true
        _ = try works.change(work, now()) { w in
            may = !byItself || WorkRules.byItself(w.cards, ok: ok)
            if may, !w.cards.contains(where: { $0.ok == ok }) { w.cards.append(.init(ok: ok, byItself: byItself)) }
        }
        if may { sent() }
        return may ? try await call(.allow(.init(work: work, ok: ok, yes: yes, rule: byItself))) : nil
    }
}

/// The yes of auto mode to the steps of one job at the computer. A job of the timetable starts like one that was asked for in a chat. `auto` is
/// read once, as the job starts, and not when the entry of the timetable was made.
nonisolated struct JobYes {
    private let auto: Bool, answers: CardAnswers
    init(auto: () -> Bool, _ answers: CardAnswers) { self.auto = auto(); self.answers = answers }

    /// Nil when only a person may say yes to `card`: then it waits, also when nobody is there, and the phone tells them. `lost`: the yes went
    /// out, and nothing came back.
    func to(_ work: ComputerId, _ card: ComputerOkCard, lost: inout Bool) async throws -> ComputerCallResult? {
        lost = false
        guard auto, WorkRules.byRule(card) else { return nil }
        var sent = false
        let said = try await answers.answer(work, card, nil, yes: true, byItself: true) { sent = true }
        lost = sent && said == nil
        // The computer sees more than the card says, such as a control of a kind that it does not know, or the mouse.
        if case .fault(let f) = said, f.why == .notAllowed { return nil }
        return said
    }
    /// Who said yes to a command, nil when it needs a tap. The real terminal of the computer always does.
    func command(on: ComputerRunsOn, tapped: Bool) -> ComputerSaidYes? { tapped ? .person : auto && on == .smallComputer ? .rule : nil }
}
