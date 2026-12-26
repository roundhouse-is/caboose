import SwiftUI

extension FileDrafts {
    /// The mails that wait beside the text box, as cards.
    func cards(_ app: AppModel) -> [ChatMail.Card] {
        guard all.contains(where: { $0.text.mail == .mail }) else { return [] }
        let sees = app.caps.vision, seen = all.map { $0.seen(sees).text }, whole = FileMessage.whole(seen, app.budget)
        return ChatMail.cards(all.enumerated().map { ($0.element.name, $0.element.text.status, whole.contains($0.offset)) })
            .map { c in var c = c; c.files += ChatMail.named(all[c.at].text).filter { !c.files.contains($0) }; return c }
    }
}

/// The mails of a message, one card each, or a single one from the fourth on. `remove` is there before it is sent. `locked` shows no word of them.
struct MailCards: View {
    let cards: [ChatMail.Card]
    var locked = false
    let open: (ChatMail.Card) -> Void
    var remove: ((ChatMail.Card) -> Void)?
    @State private var all = false
    /// The mail that was tapped in the list of all. It opens when the list is gone: two sheets do not stand at once.
    @State private var next: ChatMail.Card?
    @Environment(\.dynamicTypeSize) private var type
    /// Beside the text box in large text, where a card with all its words would run over the message: one short card, and the rest a tap away.
    private var short: Bool { remove != nil && type.isAccessibilitySize }
    init(cards: [ChatMail.Card], locked: Bool = false, open: @escaping (ChatMail.Card) -> Void, remove: ((ChatMail.Card) -> Void)? = nil) { self.cards = cards; self.locked = locked; self.open = open; self.remove = remove }
    var body: some View {
        VStack(spacing: 6) {
            if cards.count <= (short ? 1 : ChatMail.cards) { ForEach(cards) { row($0, short: short) { c in open(c) } } }
            else {
                let m = ChatMail.many(cards)
                frame("\(m.title). \(m.who)", { all = true }) { Text(m.title).voice(.strong); Text(locked ? PrivacyWords.private : m.who).voice(.small, Ink.soft).lineLimit(short ? 2 : nil) }
            }
        }
        .sheetUnderLock(isPresented: $all, onDismiss: { if let c = next { next = nil; open(c) } }) { SheetPage(title: ChatMail.many(cards).title) { VStack(spacing: 6) { ForEach(cards) { row($0) { c in next = c; all = false } } } } }
        .onChange(of: cards.isEmpty) { if cards.isEmpty { all = false } }
    }
    @ViewBuilder private func row(_ c: ChatMail.Card, short: Bool = false, _ tap: @escaping (ChatMail.Card) -> Void) -> some View {
        if locked { frame("A mail, locked", { tap(c) }) { Text("Mail").voice(.strong); Text(PrivacyWords.private).voice(.small, Ink.soft) } }
        else {
            let with = ChatMail.with(c.files)
            frame(["Mail from \(c.sender)", c.subject, with, c.long ? ChatMail.long : ""].filter { !$0.isEmpty }.joined(separator: ". "), { tap(c) }, away: remove.map { r in ("Remove the mail \(c.subject)", { r(c) }) }) {
                Text(c.sender).voice(.strong).lineLimit(short ? 1 : nil); Text(c.subject).voice(.body).lineLimit(short ? 2 : 3)
                if !with.isEmpty { Text(short && c.files.count > 1 ? "With \(c.files.count) files" : with).voice(.small, Ink.soft).lineLimit(short ? 2 : nil) }
                if c.long { Text(ChatMail.long).voice(.small, Ink.soft) }
            }
        }
    }
    private func frame(_ said: String, _ tap: @escaping () -> Void, away: (label: String, act: () -> Void)? = nil, @ViewBuilder _ words: () -> some View) -> some View {
        HStack(spacing: 0) {
            Button(action: tap) {
                HStack(spacing: 12) {
                    if !type.isAccessibilitySize { Image(systemName: "envelope").font(.title3).foregroundStyle(Ink.redText).accessibilityHidden(true) }
                    VStack(alignment: .leading, spacing: 2) { words() }.multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
                    if away == nil { Image(systemName: "chevron.right").font(.system(size: 14, weight: .bold)).foregroundStyle(Ink.soft).accessibilityHidden(true) }
                }
                .padding(.leading, 12).padding(.trailing, away == nil ? 12 : 0).padding(.vertical, 8).frame(minHeight: 48).contentShape(.rect)
            }
            .buttonStyle(.plain).accessibilityLabel(said).accessibilityHint("Opens it to read")
            if let away { Button(away.label, systemImage: "xmark", action: away.act).labelStyle(.iconOnly).foregroundStyle(Ink.text).buttonStyle(.plain).target() }
        }
        .card()
    }
}

/// The words of a mail that still waits beside the text box.
struct MailTextSheet: View {
    let name: String, text: FileText
    var body: some View {
        SheetPage(title: "Mail") {
            Text(name).voice(.title).accessibilityAddTraits(.isHeader)
            ForEach(text.parts.indices, id: \.self) { Text(ChatMail.shown(text, $0)).voice(.body).textSelection(.enabled) }
        }
    }
}

/// The page to pick mails for the message that is being written in `chat`.
struct ChatMailPick: View {
    let chat: ChatModel
    var body: some View {
        let had = Set(chat.files.all.compactMap { $0.text.mail == .mail ? ChatMail.id($0.text) : nil })
        MailPickView(purpose: .chat, room: max(PickFor.chat.most - had.count, 0), here: { had.contains("\($0.box)-a\($0.mail.uid)") ? "In your message" : nil }) { l, skip in chat.attach(mails: l, skip: skip) }
    }
}
