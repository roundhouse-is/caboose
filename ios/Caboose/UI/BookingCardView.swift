import PassKit
import SwiftUI

/// The booking of a card as the folder has it now. `moved`: a mail or the person gave it another day or time after the chat. A time for the same day is no move.
struct BookingNow {
    let card: MomentCard.Card, entry: FolderEntry, from: FolderMail?, moved: Bool
    /// `start`: the day and time that the row of the card had, as "2026-12-29T13:14". A row of the end of a rental or a stay shows that end,
    /// also when the entry is a part of its rental by now. Any other shows the start until that is over, and then the end.
    static func of(_ ref: Int, _ start: String, _ state: FolderState, _ terms: AgreementTerms.Result, _ at: Date) -> BookingNow? {
        guard let was = state.given.first(where: { $0.id == ref }) else { return nil }
        // The entry that stands for it by now, also when that has the same time.
        var now = was, seen: Set<Int> = [was.id]
        while let id = now.replaced, seen.insert(id).inserted, let next = state.given.first(where: { $0.id == id }) { now = next }
        guard let trip = state.dayTrip else { return nil }
        let cards = (MomentCard.all(trip, terms) + MomentCard.lost(trip, terms)).filter { $0.entryId == now.id || $0.sources.contains(now.id) }
        let day = String(start.prefix(10)), time = String(start.dropFirst(11))
        let said = cards.firstIndex { $0.day.iso == day && (time == $0.time ?? "" || $0.times.contains(time)) }
        let end = cards.lastIndex { $0.role == "end" }.flatMap { e in said == e || said == nil && cards[e].day.iso == day && cards.filter { $0.day == cards[e].day }.count == 1 ? cards[e] : nil }
        guard let card = end ?? cards.first(where: { !$0.closed && at < $0.past }) ?? cards.last else { return nil }
        return BookingNow(card: card, entry: now, from: state.mail(now), moved: now.id != was.id && said == nil && !cards.contains { $0.day.iso == start } && !card.cancelled)
    }
}

/// One booking: the card of the trip page itself, with what the folder says now. Without the folder it is the row that was saved.
struct BookingCardView: View {
    let card: FactCard, open: Bool
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @State private var codes: [Int: [DetectedCode]] = [:]
    @State private var lost: Set<Int> = []
    @State private var pass: OpenTicket?
    @State private var wallet: WalletPass?
    private struct OpenTicket: Identifiable { let id: String }
    private struct WalletPass: Identifiable { let id = UUID(), pass: PKPass }

    private var folder: Folder? { card.rows.first.flatMap { UUID(uuidString: $0.folder) }.flatMap { app.folders.folder($0) }.flatMap { $0.kindName == Folder.tripKind ? $0 : nil } }

    var body: some View {
        if let f = folder, let ref = Int(card.ref) {
            let state = FolderState(f.mails, f.entries, cancels: f.told.cancels), terms = AgreementTerms.of(state.given, mails: state.mails, zone: state.zone)
            if let b = BookingNow.of(ref, card.rows.first?.start ?? "", state, terms, app.folders.now()) { live(f, state, terms, b) } else if f.state != .closed, let a = state.rentalAsks.first(where: { $0.entry.id == ref }) { asked(f, a) } else { saved }
        } else { saved }
    }

    /// The folder or the booking is gone: the words that were saved, which open nothing.
    @ViewBuilder private var saved: some View {
        if let r = card.rows.first { FactFrame(card: card, open: open) { CardRow(time: [FactCards.dayHead(r, card, now: .now, zone: .current), FactCards.times(r)].filter { !$0.isEmpty }.joined(separator: ", "), text: r.text, sub: r.sub) } }
    }

    /// Nobody knows yet what this one is, so the card asks what the trip page asks. The answer is given there.
    private func asked(_ f: Folder, _ a: RentalEnd.Ask) -> some View {
        var head = card
        head.title = "Rental car"
        return FactFrame(card: head, open: open) { CardRow(time: "", text: RentalEnd.which, sub: a.line) { _ = router.open(folder: f.id, at: nil) } }
    }

    private func live(_ f: Folder, _ state: FolderState, _ terms: AgreementTerms.Result, _ b: BookingNow) -> some View {
        let now = app.folders.now(), over = b.card.closed || b.card.past <= now, today = Day(now, .current)
        var head = card
        head.title = b.card.title + (b.card.cancelled ? ", cancelled" : over ? ", over" : "")
        let desk = TicketDesk(state, codes: codes, trip: state.dayTrip, frame: f.trip.not ? nil : state.frame(f.trip, line: f.shown, today: today, calendar: []), terms: terms, now: now, today: today, lost: lost)
        let shown = desk.on(b.card)
        // What is past needs no large card, and its codes are of no more use. A tap still opens it.
        let moment = NextMomentCardView(folder: f, card: b.card, state: state, onRead: { _ in go(f, b) }, onPaper: { _ in go(f, b) }, next: false,
                                        tickets: shown.isEmpty ? nil : CardTickets(items: shown, open: { pass = OpenTicket(id: $0) }, openPaper: { _ in go(f, b) }, wallet: { wallet = WalletPass(pass: $0) }))
        let line = Text(moved(b.from, now)).voice(.strong).fixedSize(horizontal: false, vertical: true)
        return Group {
            // Open it is that card itself, without a second frame and its name twice.
            if open, !over {
                VStack(alignment: .leading, spacing: 8) {
                    if b.moved { line }
                    moment
                    CardRow(time: "", text: f.shown, sub: "Your trip", rule: false) { go(f, b) }.card()
                }
                .accessibilityElement(children: .contain).accessibilityIdentifier("card-booking")
            } else {
                FactFrame(card: head, open: false) {
                    if b.moved { line.padding(.horizontal, 14).padding(.vertical, 8) }
                    moment.padding(.horizontal, 6).padding(.vertical, 4)
                    CardRow(time: "", text: f.shown, sub: "Your trip") { go(f, b) }
                }
            }
        }
        .id("\(b.card.entryId)|\(over)")
        .task(id: state.papers.map(\.id)) {
            let at = FolderFiles.folder(app.store), papers = state.papers
            lost = Set(papers.filter { p in p.file.map { !FileManager.default.fileExists(atPath: at.appending(path: $0.name).path) } ?? true }.map(\.id))
            await TicketKept.read(papers, app.store) { codes = $0 }
        }
        .viewerUnderLock(item: $pass) { t in BoardingPassFullView(passes: desk.deck.passes, start: t.id) { _ in pass = nil; go(f, b) } }
        .sheetUnderLock(item: $wallet) { AddToWalletSheet(pass: $0.pass) }
    }
    private func go(_ f: Folder, _ b: BookingNow) { _ = router.open(folder: f.id, at: "booking:\(b.entry.id)") }
    private func moved(_ m: FolderMail?, _ now: Date) -> String {
        guard let m else { return "Changed after this chat" }
        let w = FactCards.dueWords(m.at.ms, now: now, zone: .current)
        return "Moved, by a mail from " + (w.hasPrefix("Today") ? "today" + w.dropFirst(5) : w)
    }
}
