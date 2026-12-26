import SwiftUI

/// What a chat noted about somebody of Your people, with Undo and the way to their page, or the one question that is open before it is noted. The
/// same as `PeopleChatCard` of the Android app.
struct PeopleChatCard: View {
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    let entry: Entry, card: PeopleCard, chat: ChatModel
    /// Leaves Live before the page opens.
    var leave: (() -> Void)?

    private var asks: Bool { card.state == .which || card.state == .new || card.state == .ask }
    var body: some View {
        let today = Day(.now, .current), folder = app.store.folder(card.folder).flatMap { $0.state == .kept ? $0 : nil }
        let book = People.Book(folder?.entries ?? [], today: today)
        VStack(alignment: .leading, spacing: 10) {
            if card.state == .undone {
                Text(card.title).voice(.small, Ink.soft)
                if !card.stay.isEmpty { Text(card.stay).voice(.body).fixedSize(horizontal: false, vertical: true) }
            } else {
                Text(card.title).voice(.strong).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
                ForEach(Array(card.notes.enumerated()), id: \.offset) { _, n in
                    VStack(alignment: .leading, spacing: 2) { Text(n.head).voice(.small, Ink.soft); Text(n.line(today)).voice(.body).fixedSize(horizontal: false, vertical: true) }
                        .accessibilityElement(children: .ignore).accessibilityLabel("\(n.head): \(n.line(today))")
                }
            }
            if card.state == .kept, folder != nil {
                HStack(spacing: 24) {
                    Button("Undo") { chat.undoNote(entry); if let c = FolderSlip(entry.text)?.people { say([c.title, c.stay].filter { !$0.isEmpty }.joined(separator: ". ")) } }.buttonStyle(WordButton(color: Ink.text)).frame(minHeight: 48).accessibilityLabel("Undo, take this back from \(card.name)")
                    if book.person(card.person) != nil { Button("Open") { open() }.buttonStyle(WordButton()).frame(minHeight: 48).accessibilityLabel("Open the page of \(card.name)") }
                }
            } else if !card.stay.isEmpty, folder != nil, book.person(card.person) != nil {
                Button("Open") { open() }.buttonStyle(WordButton()).frame(minHeight: 48).accessibilityLabel("Open the page of \(card.name)")
            } else if asks, folder == nil { Text("\(People.name) is no longer open.").voice(.small, Ink.soft) }
            else if asks { choices(book) }
        }
        .padding(.horizontal, 14).padding(.top, 14).padding(.bottom, card.state == .kept || !card.stay.isEmpty ? 4 : 14).frame(maxWidth: .infinity, alignment: .leading)
        .background(Ink.surface, in: .rect(cornerRadius: 12)).overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(Ink.line))
    }
    @ViewBuilder private func choices(_ book: People.Book) -> some View {
        switch card.state {
        case .which:
            VStack(spacing: 8) {
                if card.secret { Text("It becomes a private note. \(PrivateNotes.place(app.lock.isEnabled))").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading) }
                ForEach(card.options.compactMap(book.person)) { p in Button { pick(p.id) } label: { Text(p.name).frame(maxWidth: .infinity) }.buttonStyle(OutlineButton()).accessibilityLabel("Note it for \(p.name)") }
                if !card.name.isEmpty { Button { pick(0) } label: { Text("Someone else").frame(maxWidth: .infinity) }.buttonStyle(OutlineButton()).accessibilityLabel("Add another \(card.name)") }
            }
        case .new where card.secret, .ask where card.secret:
            Text(PrivateNotes.place(app.lock.isEnabled) + (card.state == .new ? " \(card.name) comes to \(People.name)." : "")).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            Button { pick(card.person) } label: { Text("Keep as a private note").frame(maxWidth: .infinity) }.buttonStyle(MainButton())
        case .new: Button { pick(0) } label: { Text("Add \(card.name)").frame(maxWidth: .infinity) }.buttonStyle(MainButton())
        default:
            Button { pick(card.person) } label: { Text("Keep it").frame(maxWidth: .infinity) }.buttonStyle(MainButton())
        }
    }
    private func pick(_ id: Int) { chat.choosePerson(entry, id); if let c = FolderSlip(entry.text)?.people, c.state == .kept { say(c.title) } }
    private func open() { leave?(); router.path.append(.folder(card.folder)); router.path.append(.people(PeoplePlace(folder: card.folder, what: .person(card.person)))); if card.secret { router.path.append(.people(PeoplePlace(folder: card.folder, what: .secret(card.person)))) } }
    private func say(_ s: String) { AccessibilityNotification.Announcement(s).post() }
}
