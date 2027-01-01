import SwiftData
import SwiftUI

/// The questions asked from the box of a folder page and the sheet they are asked in. See docs/design/folder-work.md.
@MainActor @Observable final class FolderAsking {
    let folder: UUID
    /// The questions are those from the private notes about this person, 0 for those of the page, see `PrivateNotes`.
    let secret: Int
    /// The sheet is up, over the page or over Show all.
    var open = false
    var all = false
    /// When the sheet was opened, for the 30 minutes of quiet that start a new question.
    private(set) var opened = Date.now
    /// The entry that the New line stands above, found once when a question is opened.
    private(set) var newAt: UUID?
    /// The question that quiet ended in this sheet. Its line stands above the new one and opens it again.
    private(set) var folded: UUID?
    /// The question whose sheet opens with the page, from a notice.
    var pending: UUID?
    /// The clock, which a test sets.
    @ObservationIgnored var now: () -> Date = { .now }
    init(_ folder: UUID, secret: Int = 0) { self.folder = folder; self.secret = secret }

    /// A fresh question. Nothing is sent.
    func ask(_ app: AppModel, _ router: Router, person: Int = 0) {
        let targetPerson = secret == 0 ? person : secret
        if let live = router.readingDraft(exchange: folder, secret: secret) {
            live.person = targetPerson
            live.startsTyping = true
            if live.draftSlot == nil, !live.hasUnsentDraft { live.openDraft() }
            folded = nil
            show(live, router, new: nil)
            return
        }
        let c = ChatModel(app)
        c.about = folder; c.exchange = folder; c.person = targetPerson; c.secret = secret; c.startsTyping = true
        c.openDraft()
        folded = nil
        show(c, router, new: nil)
    }

    /// The question of `chat` again, with all it holds. A message goes on with it. `again` asks once more after a failure.
    func reopen(_ chat: Chat, _ app: AppModel, _ router: Router, again: Bool = false) {
        let c = router.model(chat)
        c.exchange = folder; if c.about == nil { c.about = folder }
        let all = chat.ordered.filter { !$0.beside }
        let seen = chat.unseen ? (all.lastIndex { $0.role == .user }.map { $0 + 1 } ?? 0) : all.count
        let at = Exchanges.newAt(all.map { $0.role == .assistant && $0.kind == .text }, seen: seen).map { all[$0].id }
        if chat.unseen { chat.unseen = false; try? app.store.context.save() }
        if folded == chat.id { folded = nil }
        show(c, router, new: at)
        if again, !c.busy, all.last?.kind == .fault { c.tryAgain() }
    }

    private func show(_ c: ChatModel, _ router: Router, new: UUID?) {
        router.exchange = c; opened = now(); newAt = new; open = true
    }

    /// The question ends. An answer that is still being written goes on.
    func close(_ app: AppModel, _ router: Router) {
        if let c = router.exchange { end(c, app, router) }
        router.exchange = nil; open = false; newAt = nil; folded = nil
    }

    private func end(_ c: ChatModel, _ app: AppModel, _ router: Router) {
        c.store.drafts.flush()
        if let chat = c.chat, chat.closed == nil { chat.closed = now(); try? app.store.context.save() }
        if c.busy || c.readsPeople > 0 || c.files.reading != nil { router.hold(c) }
    }

    /// Leaving the page ends every question of it that was left open.
    func left(_ app: AppModel) {
        for c in app.store.exchanges(folder, person: secret) where c.closed == nil { c.closed = now() }
        try? app.store.context.save()
    }

    /// The page went out of sight. Only a `path` without it is leaving: a mail or a paper opened over it is not.
    func disappeared(_ app: AppModel, path: [Router.Page]) {
        if !path.contains(secret == 0 ? .folder(folder) : .people(PeoplePlace(folder: folder, what: .secret(secret)))) { left(app) }
    }

    /// The person starts to write after 30 minutes of quiet: the old question ends and the words go to a new one.
    func typed(_ app: AppModel, _ router: Router) {
        guard let c = router.exchange, let chat = c.chat, !c.busy, !c.draft.isEmpty else { return }
        let said = chat.ordered.last { $0.role == .user }?.created
        guard Exchanges.startsNew(opened: opened, said: said, now: now()) else { return }
        let words = c.draft
        c.draft = ""
        end(c, app, router)
        folded = chat.id
        let n = ChatModel(app)
        n.about = folder; n.exchange = folder; n.person = c.person; n.secret = secret; n.draft = words; n.startsTyping = true
        n.openDraft(keepCurrent: true)
        show(n, router, new: nil)
    }
}

/// What a question of a folder shows as a row of Work.
@MainActor enum WorkRows {
    static let waiting = "Waiting for your OK", writing = "Writing the answer", kept = "Your server did not answer. Your question is kept."

    static func of(_ chats: [Chat], _ router: Router) -> [Exchanges.Row] {
        let models = router.activeChats + [router.exchange].compactMap(\.self)
        return chats.map { c in
            let m = models.first { $0.chat?.id == c.id && $0.busy }
            let all = c.ordered
            let answer = all.last { $0.role == .assistant && $0.kind == .text && !$0.text.isBlank }
            let fault = all.last { $0.role == .assistant }.flatMap { $0.kind == .fault ? $0 : nil }
            let noted = all.contains { $0.kind == .folder && noted($0.text) }
            let title = c.title.isEmpty ? (all.first { $0.role == .user }?.text ?? "") : c.title
            let (state, line): (Exchanges.State, String) =
                if let m, m.approval != nil { (.waiting, waiting) }
                else if let m { (.working, m.waitsFor ?? m.steps.last { $0.state == .running }?.label ?? writing) }
                else if !c.waiting.isEmpty { (.failed, kept) }
                else if fault != nil { (.failed, kept) }
                else { (.done, Exchanges.line(answer?.text ?? "", noted: noted)) }
            return Exchanges.Row(id: c.id.uuidString, title: title, line: line, state: state, at: state == .working ? (m?.began ?? c.changed) : c.changed,
                                 unseen: c.unseen && state == .done)
        }
    }

    /// True when a card of the folder tool kept something that is still there.
    private static func noted(_ text: String) -> Bool {
        guard let s = FolderSlip(text) else { return false }
        if let r = s.receipt { return !r.undone && ["note", "change", "add"].contains(r.action) && (!r.entries.isEmpty || !r.mails.isEmpty) }
        return !s.noted.isEmpty
    }
}

/// Work on the folder page: what needs the person, what runs, two recent lines and one line for the rest. Nothing when nothing was asked.
struct FolderWorkPart: View {
    let asking: FolderAsking
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.dynamicTypeSize) private var type
    @Query private var chats: [Chat]

    init(_ asking: FolderAsking) {
        self.asking = asking
        let of: UUID? = asking.folder, who = asking.secret
        _chats = Query(filter: #Predicate<Chat> { $0.folder == of && $0.person == who }, sort: \Chat.changed, order: .reverse)
    }

    var body: some View {
        let rows = WorkRows.of(chats.filter { $0 != router.deleted }, router)
        let p = Exchanges.part(rows, now: .now, big: type.isAccessibilitySize)
        if p.shown {
            Stencil("Work").padding(.top, 24).accessibilityAddTraits(.isHeader).plainRow().listRowSeparator(.hidden)
            VStack(alignment: .leading, spacing: 0) {
                group("Needs you · \(p.needs.count)", p.needs, first: true)
                group("Working · \(p.working.count)", p.working, first: p.needs.isEmpty)
                group("Recent", p.recent, first: p.needs.isEmpty && p.working.isEmpty)
                if let s = p.summary {
                    if !(p.needs.isEmpty && p.working.isEmpty && p.recent.isEmpty) { Rule() }
                    Button { router.path.append(asking.secret == 0 ? .work(asking.folder) : .people(PeoplePlace(folder: asking.folder, what: .asked(asking.secret)))) } label: {
                        let l = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(spacing: 8))
                        l {
                            Text(s).voice(.strong).multilineTextAlignment(.leading).frame(maxWidth: type.isAccessibilitySize ? nil : .infinity, alignment: .leading)
                            HStack(spacing: 6) {
                                Text("Show all").voice(.body)
                                Image(systemName: "chevron.right").font(.system(size: 15, weight: .semibold)).foregroundStyle(Ink.soft)
                            }
                        }
                        .padding(.horizontal, 14).padding(.vertical, 10).frame(maxWidth: .infinity, minHeight: 56, alignment: .leading).contentShape(.rect)
                    }
                    .buttonStyle(.plain).accessibilityElement(children: .ignore).accessibilityLabel("\(s). Show all").accessibilityAddTraits(.isButton)
                    .accessibilityIdentifier("work-show-all")
                }
            }
            // The row is as high as all it holds, or the list cuts the lines and lays them over one another.
            .fixedSize(horizontal: false, vertical: true)
            .card().plainRow().listRowSeparator(.hidden).accessibilityElement(children: .contain).accessibilityLabel("Work")
        }
    }

    @ViewBuilder private func group(_ title: String, _ l: [Exchanges.Row], first: Bool) -> some View {
        if !l.isEmpty {
            if !first { Rule() }
            Stencil(title).padding(.horizontal, 14).padding(.top, 12).accessibilityAddTraits(.isHeader)
            ForEach(Array(l.enumerated()), id: \.element.id) { i, r in
                if i > 0 { Rule() }
                WorkRow(row: r, open: { open(r) }, retry: { open(r, again: true) })
            }
        }
    }

    private func open(_ r: Exchanges.Row, again: Bool = false) {
        guard let c = chats.first(where: { $0.id.uuidString == r.id }) else { return }
        asking.reopen(c, app, router, again: again)
    }
}

/// One question: its mark, title, line and time. A failed one has Try again under it.
struct WorkRow: View {
    let row: Exchanges.Row
    let open: () -> Void, retry: () -> Void
    private var needs: Bool { row.state == .waiting || row.state == .failed }
    var body: some View {
        let r = row, time = r.state == .working ? Exchanges.started(r.at) : Exchanges.stamp(r.at)
        VStack(alignment: .leading, spacing: 0) {
            Button(action: open) {
                HStack(alignment: .firstTextBaseline, spacing: 10) {
                    Group {
                        if needs || r.state == .working { Lamp(color: Ink.amber, pulse: r.state == .working) }
                        else if r.unseen { Circle().fill(Ink.red).frame(width: 9, height: 9) }
                        else { Circle().strokeBorder(Ink.edge, lineWidth: 1.5).frame(width: 9, height: 9) }
                    }
                    .firstLine(of: .strong)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(r.title).voice(.strong).fixedSize(horizontal: false, vertical: true)
                        if !r.line.isBlank { Text(r.line).voice(needs ? .smallStrong : .small, needs ? Ink.amberText : Ink.soft).fixedSize(horizontal: false, vertical: true) }
                        Text(time).voice(.small, Ink.soft)
                    }
                    .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                    Image(systemName: "chevron.right").font(.system(size: 15, weight: .semibold)).foregroundStyle(Ink.soft)
                }
                .padding(.horizontal, 14).padding(.vertical, 10).frame(minHeight: 56).contentShape(.rect)
            }
            .buttonStyle(.plain).accessibilityElement(children: .ignore)
            .accessibilityLabel([r.title, r.line.isBlank ? nil : r.line, time, r.unseen ? "New answer" : nil].compactMap(\.self).joined(separator: ". "))
            .accessibilityAddTraits(.isButton).accessibilityIdentifier("work-row")
            if r.state == .failed {
                Button("Try again", action: retry).buttonStyle(MainButton()).accessibilityLabel("Try again: \(r.title)").padding(.leading, 34).padding(.trailing, 14).padding(.bottom, 12)
            }
        }
    }
}

/// Show all: every question of the folder, newest first, after a search field.
struct FolderWorkAll: View {
    let asking: FolderAsking
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Query private var chats: [Chat]
    @State private var words = ""

    init(_ asking: FolderAsking) {
        self.asking = asking
        let of: UUID? = asking.folder, who = asking.secret
        _chats = Query(filter: #Predicate<Chat> { $0.folder == of && $0.person == who }, sort: \Chat.changed, order: .reverse)
    }

    var body: some View {
        let groups = Exchanges.groups(Exchanges.search(WorkRows.of(chats.filter { $0 != router.deleted }, router), words), now: .now)
        // A list keeps its rows for a screen reader also when it is hidden, so while the lock is shut there is none.
        ZStack { if !((isHealth || whose != nil) && app.lock.shutNow) { list(groups) } }
        .grounded()
        .navigationTitle("Work · \(name)").toolbarTitleDisplayMode(.inline)
        .sheet(isPresented: Binding(get: { asking.open && asking.all }, set: { if !$0 { asking.close(app, router) } })) { ExchangeSheet(asking: asking, name: name) }
        .onAppear { asking.all = true }
        .onDisappear { asking.all = false }
        .underLock(isHealth, page: true, notes: whose)
    }

    private func list(_ groups: [(title: String, rows: [Exchanges.Row])]) -> some View {
        List {
            SearchBox(label: "Search this folder", words: $words).padding(.top, 8).plainRow().listRowSeparator(.hidden)
            if groups.isEmpty { Text("No question has these words.").voice(.body, Ink.soft).padding(.vertical, 8).plainRow().listRowSeparator(.hidden) }
            ForEach(groups, id: \.title) { g in
                Stencil(g.title).padding(.top, 16).accessibilityAddTraits(.isHeader).plainRow().listRowSeparator(.hidden)
                VStack(alignment: .leading, spacing: 0) {
                    ForEach(Array(g.rows.enumerated()), id: \.element.id) { i, r in
                        if i > 0 { Rule() }
                        WorkRow(row: r, open: { open(r) }, retry: { open(r, again: true) })
                    }
                }
                .fixedSize(horizontal: false, vertical: true)
                .card().plainRow().listRowSeparator(.hidden)
            }
        }
        .listStyle(.plain).scrollContentBackground(.hidden)
    }

    private var isHealth: Bool { app.store.folder(asking.folder)?.isHealth == true }

    private var name: String {
        guard let f = app.store.folder(asking.folder) else { return "Folder" }
        return whose.map { "Private, \($0.split(separator: " ").first ?? "")" } ?? f.shown
    }
    /// The person whose private notes these questions came from.
    private var whose: String? { asking.secret == 0 ? nil : app.store.folder(asking.folder)?.entries.first { $0.id == asking.secret }?.value ?? "" }

    private func open(_ r: Exchanges.Row, again: Bool = false) {
        guard let c = chats.first(where: { $0.id.uuidString == r.id }) else { return }
        asking.reopen(c, app, router, again: again)
    }
}

/// The box at the foot of a folder page. It looks like the text box of a chat, and opens the sheet of a new question.
struct MessageBox: View {
    var placeholder = "Message"
    let type: () -> Void
    @Environment(\.dynamicTypeSize) private var size
    var body: some View {
        HStack(spacing: 0) {
            Button(action: type) {
                Text(placeholder).voice(.body, Ink.faint).lineLimit(1).minimumScaleFactor(0.8).padding(.horizontal, 12).frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(.rect)
            }
            .buttonStyle(.plain).accessibilityLabel(placeholder).accessibilityHint("Asks about this folder").accessibilityIdentifier("folder-message")
        }
        .padding(size.isAccessibilitySize ? 12 : 6).box().onTapGesture(perform: type)
        .padding(.horizontal, 12).padding(.top, size.isAccessibilitySize ? 12 : 8).padding(.bottom, 8)
        .frame(maxWidth: .infinity).boxGround()
    }
}

/// The sheet of a question over the folder page: its thread and a text box, with Close.
struct ExchangeSheet: View {
    let asking: FolderAsking, name: String
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    var body: some View {
        NavigationStack {
            if let c = router.exchange {
                ChatScreen(chat: c, sheet: SheetWays(folder: name, newAt: asking.newAt, folded: foldedLine) { asking.close(app, router) }).id(c.id)
                    .onChange(of: c.draft.isEmpty) { if !c.draft.isEmpty { asking.typed(app, router) } }
                    // A message goes on with a closed question.
                    .onChange(of: c.busy) { if c.busy, c.chat?.closed != nil { c.chat?.closed = nil } }
            }
        }
        .presentationDetents([.large])
    }
}

extension ExchangeSheet {
    /// The question that quiet ended here, folded to one line that opens it again.
    private var foldedLine: FoldedLine? {
        guard let id = asking.folded, let c = app.store.exchanges(asking.folder, person: asking.secret).first(where: { $0.id == id }) else { return nil }
        return FoldedLine(title: c.title) { asking.reopen(c, app, router) }
    }
}

/// What a chat needs to be the sheet of a question.
struct SheetWays {
    let folder: String
    let newAt: UUID?
    var folded: FoldedLine? = nil
    let close: () -> Void
}

/// An earlier question of this sheet, one line that opens it.
struct FoldedLine: View {
    let title: String
    let open: () -> Void
    var body: some View {
        Button(action: open) {
            HStack(spacing: 8) {
                Text("Earlier question: \(title)").voice(.small, Ink.soft).multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: "chevron.right").font(.system(size: 15, weight: .semibold)).foregroundStyle(Ink.soft)
            }
            .frame(minHeight: 48).contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityHint("Opens it")
    }
}

/// Where what came while the person was away begins.
struct NewLine: View {
    var body: some View {
        HStack(spacing: 10) {
            Rectangle().fill(Ink.red).frame(height: 2)
            Text("New").voice(.label, Ink.redText).fixedSize()
            Rectangle().fill(Ink.red).frame(height: 2)
        }
        .accessibilityElement(children: .ignore).accessibilityLabel("New").accessibilityAddTraits(.isHeader)
    }
}

/// The end of a question that was closed. Typing goes on with it, so there is no button.
struct ClosedLine: View {
    let at: Date
    var body: some View {
        VStack(spacing: 8) {
            Rule()
            Text(Exchanges.closed(at)).voice(.small, Ink.soft).multilineTextAlignment(.center).frame(maxWidth: .infinity)
        }
    }
}

/// The box, the sheet and Show all, on a folder page. What scrolls in the page is `grounded(over:)` the box and cut with `cutAbove`.
struct FolderWorkHost: ViewModifier {
    let asking: FolderAsking, name: String
    /// The box is there: a server can answer, or the list has not loaded yet.
    let box: Bool
    /// Of Your people: whose page it is.
    var person = 0
    var placeholder = "Message"
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    func body(content: Content) -> some View {
        content.safeAreaInset(edge: .bottom, spacing: 0) { if box { MessageBox(placeholder: placeholder) { asking.ask(app, router, person: person) } } }
        .sheet(isPresented: Binding(get: { asking.open && !asking.all }, set: { if !$0 { asking.close(app, router) } })) { ExchangeSheet(asking: asking, name: name) }
        .onAppear {
            #if DEBUG
            if Debug.workAll { Debug.workAll = false; router.path.append(.work(asking.folder)) }
            #endif
            if router.exchange == nil, asking.pending == nil { asking.left(app) }
        }
        // A notice of a question opens its sheet.
        .onChange(of: asking.pending, initial: true) {
            guard let id = asking.pending else { return }
            asking.pending = nil
            if let c = app.store.exchanges(asking.folder, person: asking.secret).first(where: { $0.id == id }) { asking.reopen(c, app, router) }
        }
        .onDisappear { asking.disappeared(app, path: router.path) }
    }
}
