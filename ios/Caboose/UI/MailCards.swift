import SwiftUI

extension FileDrafts {
    /// The mails that wait, each by its id such as "1-a57".
    var mails: Set<String> { Set(all.compactMap { $0.text.mail == .mail ? ChatMail.id($0.text) : nil }) }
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
        let had = chat.files.mails, froms = chat.files.froms
        MailPickView(purpose: .chat, room: max(PickFor.chat.most - had.count, 0), here: { had.contains("\($0.box)-a\($0.mail.uid)") || froms.contains($0.mail.id) ? "In your message" : nil }) { l, skip, _ in chat.attach(mails: l, skip: skip) }
    }
}

/// The mails that a search found, those first that the answer names. A tap opens one.
struct FoundMails: View {
    let card: FactCard, said: String, chat: ChatModel
    @Environment(AppModel.self) private var app
    @State private var open: Opened?
    private struct Opened: Identifiable { let row: FactRow; var id: String { row.ref } }
    var body: some View {
        let boxes = app.mail.all, c = { var x = card; x.rows = FactCards.ordered(card, said); return x }()
        Few(card: c) { _, r in
            CardRow(time: "", text: r.text, sub: FactCards.byline(r, now: .now, zone: .current), tap: MailFound.here(r.ref, boxes) ? { open = Opened(row: r) } : nil)
        }
        .sheetUnderLock(item: $open) { FoundMailPage(row: $0.row, chat: chat) }
    }
}

/// One mail that a search found, to read, to ask about in `chat` and to keep in a folder.
struct FoundMailPage: View {
    let row: FactRow, chat: ChatModel
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    @State private var mail: PickRow?
    @State private var fault = ""
    @State private var said = ""
    @State private var turn = 0
    @State private var picks = false
    @State private var busy = false
    /// Where it was put just now, for Undo and for what came of it in Your bills.
    @State private var kept: (folder: Folder, added: MailsAdded)?
    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    if let mail {
                        MailTop(row: mail)
                        let files = MailPick.files(mail.mail.parsed.attachments)
                        if !files.isEmpty { Panel { ForEach(Array(files.enumerated()), id: \.offset) { i, f in
                            if i > 0 { Rule() }
                            VStack(alignment: .leading, spacing: 2) { Text(MailFile.named(f)).voice(.strong); Text(MailPick.size(f.size)).voice(.small, Ink.soft) }.padding(14).frame(maxWidth: .infinity, alignment: .leading).accessibilityElement(children: .combine)
                        } } }
                        Rule(); MailShape(mail: mail.mail)
                    } else {
                        Text(row.text).voice(.title).accessibilityAddTraits(.isHeader)
                        if fault.isEmpty { PickBusy(text: "Getting the mail") } else { Text(fault).voice(.body); Button("Try again") { turn += 1 }.buttonStyle(OutlineButton()) }
                    }
                }
                .fixedSize(horizontal: false, vertical: true).padding(16).frame(maxWidth: .infinity, alignment: .leading)
            }
            .safeAreaInset(edge: .bottom, spacing: 0) { if let mail { foot(mail) } }
            .background(Ink.ground).navigationTitle("Mail").toolbarTitleDisplayMode(.inline).toolbarBackground(Ink.ground, for: .navigationBar).toolbarBackgroundVisibility(.visible, for: .navigationBar)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) } }
        }
        .task(id: turn) {
            guard mail == nil else { return }
            fault = ""
            do { mail = try await app.mail.desk.open(row.ref); if mail == nil { fault = "This mail is not in your mailbox any more." } } catch is CancellationError {} catch { fault = app.folders.told(error) }
        }
    }
    @ViewBuilder private func foot(_ m: PickRow) -> some View {
        let folders = app.store.shelf.filter { $0.state == .kept }, big = type.isAccessibilitySize
        let l = big ? AnyLayout(VStackLayout(spacing: 8)) : AnyLayout(HStackLayout(spacing: 8))
        VStack(spacing: 0) {
            Rule(heavy: true)
            VStack(alignment: .leading, spacing: 8) {
                if busy { PickBusy(text: "Adding the mail") }
                if !said.isEmpty { HStack(spacing: 12) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(said).voice(.body)
                        if let kept, kept.folder.isBills, let c = BillsPage.added(FolderState(kept.folder.mails, kept.folder.entries), kept.added.ids) {
                            Text(c.title).voice(.small, Ink.soft).onChange(of: c.title) { AccessibilityNotification.Announcement(c.title).post() }
                        }
                    }
                    .fixedSize(horizontal: false, vertical: true)
                    Spacer(minLength: 0)
                    if let kept { Button("Undo") { kept.added.undo.forEach { $0() }; said = "Taken out of \(kept.folder.shown)"; self.kept = nil }.buttonStyle(OutlineButton(inline: true)) }
                } }
                l {
                    Button("Ask about it") { if !chat.files.mails.contains("\(m.box)-a\(m.mail.uid)") { chat.attach(mails: [(m.box, m.mail)], skip: []) }; dismiss() }.buttonStyle(MainButton())
                    if !folders.isEmpty { Button("Add to a folder") { picks = true }.buttonStyle(OutlineButton()).disabled(busy) }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading).padding(big ? 12 : 16)
        }
        .dynamicTypeSize(...DynamicTypeSize.accessibility3).background { Ink.ground.ignoresSafeArea(edges: .bottom) }
        .choices($picks, "Add to a folder") { folders.map { f in Choice(label: f.shown, icon: "tray.full") { keep(m, f) } } }
    }
    private func keep(_ m: PickRow, _ f: Folder) {
        guard !busy else { return }
        busy = true; said = ""; kept = nil
        Task {
            defer { busy = false }
            do { let a = try await MailsAdded.into(app, f, [(m.box, m.mail)]); if a.any { a.follow(app, f); kept = (f, a) }; said = a.any ? "Kept in \(f.shown)" + (a.note.isEmpty ? "" : ". \(a.note)") : "It is in \(f.shown) already" } catch is CancellationError {} catch { said = app.folders.told(error) }
            AccessibilityNotification.Announcement(said).post()
        }
    }
}
