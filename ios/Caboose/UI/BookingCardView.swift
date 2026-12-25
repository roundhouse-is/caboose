import PassKit
import SwiftUI

/// The booking of a card as the folder has it now. `moved`: a mail or the person gave it another time after the chat.
struct BookingNow {
    let card: MomentCard.Card, entry: FolderEntry, from: FolderMail?, moved: Bool
    static func of(_ ref: Int, _ state: FolderState, _ terms: AgreementTerms.Result) -> BookingNow? {
        guard let was = state.given.first(where: { $0.id == ref }) else { return nil }
        let now = state.changed(was) ?? was
        guard let trip = state.dayTrip, let card = MomentCard.all(trip, terms).first(where: { $0.entryId == now.id || $0.sources.contains(now.id) }) else { return nil }
        return BookingNow(card: card, entry: now, from: state.mail(now), moved: now.id != was.id)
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
            let state = FolderState(f.mails, f.entries), terms = AgreementTerms.of(state.given, mails: state.mails, zone: state.zone)
            if let b = BookingNow.of(ref, state, terms) { live(f, state, terms, b) } else { saved }
        } else { saved }
    }

    /// The folder or the booking is gone: the words that were saved, which open nothing.
    @ViewBuilder private var saved: some View {
        if let r = card.rows.first { FactFrame(card: card, open: open) { CardRow(time: [FactCards.dayHead(r), FactCards.times(r)].filter { !$0.isEmpty }.joined(separator: ", "), text: r.text, sub: r.sub) } }
    }

    private func live(_ f: Folder, _ state: FolderState, _ terms: AgreementTerms.Result, _ b: BookingNow) -> some View {
        let now = app.folders.now(), over = b.card.closed || b.card.past <= now, today = Day(now, .current)
        var head = card
        head.title = b.card.title + (over ? ", over" : "")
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
