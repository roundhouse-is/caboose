import SwiftData
import SwiftUI

enum ChatListRules {
    static func folderName(for chatId: UUID, folders: [Folder], links: FolderLinks) -> String? {
        guard let folderId = FolderChats.of(chatId, links),
              let folder = folders.first(where: { $0.id == folderId && ($0.state == .kept || $0.state == .closed) }) else {
            return nil
        }
        return folder.shown
    }

    static func matchingChats(_ chats: [Chat], textHits: Set<UUID>, query: String, folders: [Folder], links: FolderLinks, hidden: Set<UUID> = []) -> [Chat] {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return chats }
        let matchingFolders = Set(folders.filter { ($0.state == .kept || $0.state == .closed) && ($0.shown.localizedStandardContains(q) || $0.name.localizedStandardContains(q)) }.map(\.id))
        return chats.filter { chat in
            if hidden.contains(chat.id) { return false }
            if textHits.contains(chat.id) { return true }
            if let folderId = FolderChats.of(chat.id, links), matchingFolders.contains(folderId) { return true }
            return false
        }
    }

    /// The title in the list. An Explain chat under the lock hides the paper's name.
    static func displayTitle(_ title: String, explain: Bool, locked: Bool) -> String {
        explain && locked ? HealthWords.lockedExplainTitle : title
    }

    /// Status dot diameter, spacing and upward lift from the first text baseline for a chat row title.
    static func rowDotMetrics(fontSize: CGFloat, capHeight: CGFloat) -> (size: CGFloat, spacing: CGFloat, baselineLift: CGFloat) {
        let size = max(9, (fontSize * (9.0 / Voice.strong.size)).rounded())
        let spacing = min(16, max(8, (fontSize * (8.0 / Voice.strong.size)).rounded()))
        return (size, spacing, capHeight / 2)
    }
}

/// The history. It is the root of the app, under the open chat.
struct ChatsView: View {
    /// One request when the typing stops, not one for each letter.
    private static let typing = Duration.milliseconds(600)
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Query(sort: \Chat.changed, order: .reverse) private var chats: [Chat]
    @Query(sort: \Memory.created, order: .reverse) private var memories: [Memory]
    @Query private var documents: [Document]
    @Query(filter: #Predicate<Entry> { $0.file != nil }) private var pictures: [Entry]
    @Query(filter: #Predicate<Attached> { !$0.gone && $0.entry != nil }) private var attached: [Attached]
    @Query private var runs: [Automation]
    @Query(filter: #Predicate<Folder> { $0.stateName == "kept" || $0.stateName == "closed" }, sort: \Folder.created, order: .reverse) private var folders: [Folder]
    @Environment(\.dynamicTypeSize) private var type
    @State private var desk = FileDesk()
    @State private var words = ""
    /// What comes closest to the words in meaning.
    @State private var near: Meanings.Near?
    @State private var settings = false
    /// The height of the bar at the bottom, so the list leaves room for it.
    @State private var bar: CGFloat = 0
    /// The chat that something is about to be done with.
    @State private var more: Chat?
    @State private var asks = false
    @State private var turnUndo: YourTurnUndo?
    @State private var mailBanner: String?
    @State private var back: Back?
    @State private var renaming: Folder?
    @State private var sharing: Folder?
    @AccessibilityFocusState private var focusedRow: Router.ReturnMark?
    private struct Back: Identifiable { let id = UUID(), said: String, undo: () -> Void }
    @ScaledMetric(relativeTo: .body) private var scaled = 48
    /// The button grows with the text, up to where it would take the line from the field.
    private var side: CGFloat { min(60, max(48, scaled)) }

    private func groups(_ found: [Chat]) -> [(String, [Chat])] {
        let by = Dictionary(grouping: found) { historyGroup($0.changed, pinned: $0.pinned) }
        return ["Pinned", "Today", "This week", "Earlier"].compactMap { g in by[g].map { (g, $0) } }
    }

    var body: some View {
        let hiddenChats = Set(chats.filter { app.lock.lockedFolder(for: $0.id, store: app.store, links: app.links) != nil }.map(\.id))
        let typed = words.trimmingCharacters(in: .whitespaces), files = app.store.files(words).filter(router.shows).filter { f in f.chat.map { !hiddenChats.contains($0.id) } ?? true }, there = chats.filter { $0 != router.deleted }
        let textHits = typed.isEmpty ? Set<UUID>() : Set(app.store.search(words).map(\.id)).subtracting(hiddenChats)
        let found = ChatListRules.matchingChats(there, textHits: textHits, query: typed, folders: folders, links: app.links, hidden: hiddenChats), known = typed.isEmpty ? [] : memories.filter { $0.text.localizedStandardContains(typed) }
        let orderIds = app.store.orderFolderIds()
        let matters = (folders.filter { $0.state == .kept } + folders.filter { $0.state == .closed }).filter { !orderIds.contains($0.id) && (typed.isEmpty || $0.shown.localizedStandardContains(typed) || $0.name.localizedStandardContains(typed)) }, none = found.isEmpty && files.isEmpty && known.isEmpty && matters.isEmpty
        let closeFiles = near.map { Meanings.similar($0.files, (documents.map(Filed.document) + attached.map(Filed.file)).filter(router.shows), found: files) } ?? []
        let closeChats = (near.map { Meanings.similar($0.chats, there, found: found) } ?? []).filter { !hiddenChats.contains($0.id) }, closeMemories = near.map { Meanings.similar($0.memories, memories, found: known) } ?? []
        let close = !closeFiles.isEmpty || !closeChats.isEmpty || !closeMemories.isEmpty
        let board = router.actionsBoard()
        VStack(spacing: 0) {
            ScrollViewReader { proxy in
                List {
                    if words.isEmpty {
                        VStack(alignment: .leading, spacing: 10) {
                            Display("Chats", 44).accessibilityIdentifier("chats-title")
                            Rule(heavy: true)
                        }
                        .padding(.trailing, 8).plainRow().listRowSeparator(.hidden)
                        .id("chats-top")
                        if let temp = router.temporary {
                            temporaryRow(temp)
                        }
                        YourTurnSection(board: board, limit: 3, onUndo: { msg, undo in turnUndo = YourTurnUndo(message: msg, undo: undo) }, onBanner: { mailBanner = $0 })
                        NavigationLink { MemoryView() } label: { way("Memory", "bookmark", memories.count, "saved") }.plainRow()
                        NavigationLink(value: Router.Page.files) { way("Files", "folder", (documents.map(Filed.document) + attached.map(Filed.file) + pictures.map(Filed.picture)).filter(router.shows).count, "kept") }.plainRow()
                        let waits = runs.contains { $0.last?.end == .open } || router.timetable.live.values.contains { $0.approval != nil }
                        let turnCounts = ActionRules.turnCounts(board, limit: 3)
                        let news = turnCounts.overdue > 0 ? "\(turnCounts.overdue) overdue" : (waits ? "Needs you" : nil)
                        NavigationLink(value: Router.Page.timetable) { way("Timetable", "clock", turnCounts.timetableCount, "for today", news, newsColor: turnCounts.overdue > 0 ? Ink.red : Ink.amber, countWord: "\(turnCounts.timetableCount) for today") }.plainRow()
                    }
                    FolderShelf(folders: matters, searching: !typed.isEmpty, rename: { renaming = $0 }, share: { sharing = $0 })
                    ForEach(groups(found), id: \.0) { name, rows in
                        Section { ForEach(rows) { row($0) } } header: { PlainSectionHeader(name) }
                    }
                    if !files.isEmpty {
                        Section {
                            ForEach(files) { file($0, $0.near(words)) }
                        } header: { PlainSectionHeader("Files") }
                    }
                    if !known.isEmpty { Section { ForEach(known) { MemoryRow(memory: $0) } } header: { PlainSectionHeader("Memory") } }
                    if close {
                        Section {
                            if none { Text("Nothing has these words. This comes closest.").voice(.body, Ink.soft).padding(.vertical, 8).plainRow() }
                            ForEach(closeFiles) { file($0, nil) }
                            ForEach(closeChats) { row($0) }
                            ForEach(closeMemories) { MemoryRow(memory: $0) }
                        } header: { PlainSectionHeader("Similar") }
                    }
                    if none, !close {
                        Text(words.isEmpty ? "No chats yet. What you ask is kept here, on this iPhone." : "Nothing found for \"\(words)\".").voice(.body, Ink.soft).padding(.vertical, 20).plainRow().listRowSeparator(.hidden)
                    }
                }
                .listStyle(.plain).scrollContentBackground(.hidden).grounded()
                .contentMargins(.bottom, bar, for: .scrollContent)
                .scrollDismissesKeyboard(.interactively)
                .onAppear { focusReturned(proxy) }
                .onChange(of: router.returned) { focusReturned(proxy) }
            }
            VStack(spacing: 0) {
                if let turnUndo {
                    UndoBar(said: turnUndo.message) { turnUndo.undo(); self.turnUndo = nil }
                }
                if let back { UndoBar(said: back.said, undo: { back.undo(); self.back = nil }) }
                HStack(spacing: 10) {
                    SearchBox(label: "Search chats, files, memory", words: $words)
                    Button("New chat", systemImage: "square.and.pencil") { router.new() }.labelStyle(.iconOnly).buttonStyle(.plain).font(.system(size: side * 0.4, weight: .medium)).foregroundStyle(Ink.text)
                        .frame(width: side, height: side).background(Ink.surface, in: .circle).overlay { Circle().strokeBorder(Ink.edge, lineWidth: 2) }.contentShape(.circle)
                }
                // No top padding: the list ends at the box so no row is cut early by the bar.
                .padding(.horizontal, 16).padding(.bottom, 8).background(Ink.ground)
            }
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { bar = $0 }
        }
        .background(Ink.ground.ignoresSafeArea(edges: .bottom))
        .safeAreaInset(edge: .top, spacing: 0) { if let mailBanner { TurnBanner(text: mailBanner) { self.mailBanner = nil } } }
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) { Button("Settings", systemImage: "gearshape") { settings = true }.tint(Ink.text) }
        }
        .navigationTitle("Chats").toolbarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .principal) { Text("").accessibilityHidden(true) } }
        .sheet(isPresented: $settings) { SettingsView() }
        .sheet(isPresented: Bindable(router).showSettings, onDismiss: { router.settingsFocus = nil }) { SettingsView(focus: router.settingsFocus) }
        .background { Color.clear.choices($asks, more?.title ?? "") { more.map(actions) ?? [] } }
        .task(id: typed) {
            near = nil
            if typed.count >= 2, (try? await Task.sleep(for: Self.typing)) != nil, let found = await app.near(typed), !Task.isCancelled { near = found }
        }
        .onChange(of: router.granted) { settings = false }
        .onChange(of: "\(board.count):\(board.overdueCount)", initial: true) { router.actions.sync(board: board) }
        .task(id: turnUndo?.id) {
            if turnUndo != nil, (try? await Task.sleep(for: .seconds(5))) != nil { turnUndo = nil }
        }
        .task(id: back?.id) { if back != nil, (try? await Task.sleep(for: .seconds(FolderRenameSheet.undoSeconds))) != nil { back = nil } }
        .sheet(item: $renaming) { f in
            FolderRenameSheet(folder: f) { said, old in back = Back(said: said) { app.folders.restoreGiven(f, old) } }
        }
        .sheet(item: $sharing) { f in FolderShare(folder: f, state: FolderState(f.mails, f.entries)) }
        .undoes().files(desk)
    }

    /// The way to what is kept beside the chats.
    private func way(_ name: String, _ icon: String, _ count: Int, _ what: String, _ news: String? = nil, newsColor: Color = Ink.amber, countWord: String? = nil) -> some View {
        let meta = HStack(alignment: .firstTextBaseline, spacing: 8) {
            Text(countWord ?? "\(count)").voice(.small, Ink.faint).accessibilityLabel("\(count) \(what)")
            if let news { Text("\u{00B7}").voice(.small, Ink.faint); Lamp(color: newsColor).firstLine(of: .small); Text(news).voice(.small) }
        }
        return ViewThatFits(in: .horizontal) {
            HStack(spacing: 12) {
                // In large text the words need the line.
                if !type.isAccessibilitySize { Image(systemName: icon).foregroundStyle(Ink.soft).frame(minWidth: 24).accessibilityHidden(true) }
                Text(name).voice(.strong).fixedSize(horizontal: true, vertical: false)
                Spacer(minLength: 8)
                meta.fixedSize(horizontal: true, vertical: false)
            }
            VStack(alignment: .leading, spacing: 4) {
                Text(name).voice(.strong)
                meta
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .frame(minHeight: 44)
    }

    private func focusReturned(_ proxy: ScrollViewProxy) {
        guard router.path.isEmpty, let mark = router.lastLeft else { return }
        if mark == .temporary {
            proxy.scrollTo("chats-top", anchor: .top)
        } else {
            proxy.scrollTo(mark)
        }
        Task { @MainActor in focusedRow = mark }
    }

    private func temporaryRow(_ temp: ChatModel) -> some View {
        let marked = router.lastLeft == .temporary
        let writing = temp.busy
        return Button { router.openTemporary() } label: {
            VStack(alignment: .leading, spacing: 3) {
                ChatRowTitle(title: "Temporary chat", dot: writing ? Ink.amber : nil, pulse: writing)
                Text(writing ? "Writing an answer" : "Not saved. Gone when you open another chat").voice(.small, Ink.soft).lineLimit(4).fixedSize(horizontal: false, vertical: true).multilineTextAlignment(.leading)
            }
            .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
            .padding(.horizontal, 12).padding(.vertical, 10)
            .padding(.leading, marked ? 4 : 0)
            .background(marked ? Ink.raised : Ink.surface, in: .rect(cornerRadius: 12))
            .overlay {
                RoundedRectangle(cornerRadius: 12).strokeBorder(Ink.edge, style: StrokeStyle(lineWidth: 1.5, dash: [6, 4]))
            }
            .overlay(alignment: .leading) {
                if marked {
                    UnevenRoundedRectangle(topLeadingRadius: 12, bottomLeadingRadius: 12, bottomTrailingRadius: 0, topTrailingRadius: 0)
                        .fill(Ink.text).frame(width: 4)
                }
            }
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(marked ? .isSelected : [])
        .accessibilityFocused($focusedRow, equals: .temporary)
        .accessibilityIdentifier("temporary-chat-row")
        .plainRow().listRowSeparator(.hidden)
        .id(Router.ReturnMark.temporary)
    }

    private func file(_ f: Filed, _ near: String?) -> some View {
        FileRow(file: f, desk: desk, near: near).plainRow().swipeActions { Button("Delete", systemImage: "trash", role: .destructive) { router.removal.start(f) }.tint(Ink.button) }
    }
    private func row(_ c: Chat) -> some View {
        let writing = router.isWriting(c)
        let unseen = !writing && c.unseen
        let marked = router.lastLeft == .chat(c.id)
        let folderName = ChatListRules.folderName(for: c.id, folders: folders, links: app.links)
        let locked = app.lock.lockedFolder(for: c.id, store: app.store, links: app.links) != nil
        let title = ChatListRules.displayTitle(c.title, explain: ExplainChats.of(c.id, app.links) != nil, locked: locked)
        return HStack(spacing: 4) {
            Button { router.open(c) } label: {
                VStack(alignment: .leading, spacing: 4) {
                    ChatRowTitle(title: title, dot: writing ? Ink.amber : unseen ? Ink.red : nil, pulse: writing)
                    Text(writing ? "Writing an answer" : unseen ? "An answer is ready" : detail(c)).voice(.small, writing || unseen ? Ink.soft : Ink.faint).lineLimit(3).fixedSize(horizontal: false, vertical: true).multilineTextAlignment(.leading)
                    if let folderName {
                        Text(folderName).voice(.label, Ink.soft).lineLimit(2).fixedSize(horizontal: false, vertical: true).multilineTextAlignment(.leading)
                            .padding(.horizontal, 8).padding(.vertical, 3)
                            .background(Ink.surface, in: .rect(cornerRadius: 6))
                            .overlay { RoundedRectangle(cornerRadius: 6).strokeBorder(Ink.edge, lineWidth: 1) }
                            .accessibilityLabel("Folder: \(folderName)")
                    }
                }
                .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).contentShape(.rect)
            }
            .buttonStyle(.plain)
            .accessibilityAddTraits(marked ? .isSelected : [])
            .accessibilityFocused($focusedRow, equals: .chat(c.id))
            Button("More for \(title)", systemImage: "ellipsis") { more = c; asks = true }.labelStyle(.iconOnly).buttonStyle(.plain).foregroundStyle(Ink.soft).target()
        }
        .padding(.leading, marked ? 12 : 0)
        .padding(.vertical, marked ? 4 : 0)
        .background(marked ? Ink.raised : .clear, in: .rect(cornerRadius: 10))
        .overlay(alignment: .leading) {
            if marked {
                UnevenRoundedRectangle(topLeadingRadius: 10, bottomLeadingRadius: 10, bottomTrailingRadius: 0, topTrailingRadius: 0)
                    .fill(Ink.text).frame(width: 4)
            }
        }
        .plainRow()
        .id(Router.ReturnMark.chat(c.id))
        .swipeActions(edge: .leading) { Button(c.pinned ? "Unpin" : "Pin", systemImage: c.pinned ? "pin.slash" : "pin") { pin(c) }.tint(Ink.soft) }
        .swipeActions { Button("Delete", systemImage: "trash", role: .destructive) { router.delete(c) }.tint(Ink.button) }
    }
    private func actions(_ c: Chat) -> [Choice] {
        [Choice(label: c.pinned ? "Unpin chat" : "Pin chat", icon: c.pinned ? "pin.slash" : "pin") { pin(c) }] + tracked(c) + synced(c) + [Choice(label: "Delete chat", icon: "trash", red: true) { router.delete(c) }]
    }
    private func tracked(_ c: Chat) -> [Choice] {
        app.folders.starts && c.entries.contains { $0.role == .user && !$0.text.isBlank } ? [Choice(label: ChatModel.track, detail: ChatModel.trackNote, icon: "tray.full") {
            let m = router.model(c)
            router.open(m); m.keepTrack()
        }] : []
    }
    /// Whether this chat goes to Nowledge Mem, where chats do.
    private func synced(_ c: Chat) -> [Choice] {
        guard app.settings.mem.syncs, !c.scheduled else { return [] }
        let sync = app.mem.sync, at = sync.at(c)
        if sync.skips(c) { return [Choice(label: "Sync this chat", detail: "Nothing new from it goes to your Mem now. Turning sync on sends the whole chat.", icon: "arrow.triangle.2.circlepath") { sync.skip(c, false) }] }
        return [Choice(label: "Do not sync this chat", detail: (at > 0 ? "Synced to Mem \(MemSync.time(at, .now, .current)). " : "") + "New messages then stay on this iPhone. What is already in Mem stays there.", icon: "xmark.icloud") { sync.skip(c, true) }]
    }
    private func pin(_ c: Chat) { c.pinned.toggle(); try? app.store.context.save() }

    /// The time and what the chat did.
    private func detail(_ c: Chat) -> String {
        let when = Calendar.current.isDateInToday(c.changed) ? c.changed.formatted(date: .omitted, time: .shortened) : c.changed.formatted(.dateTime.day().month(.abbreviated))
        let did = c.ordered.flatMap(\.steps).filter { $0.state == .done }.map(\.label).reduce(into: [String]()) { if !$0.contains($1) { $0.append($1) } }
        return ([when] + did.prefix(2) + (did.count > 2 ? ["\(did.count - 2) more"] : [])).joined(separator: ", ")
    }
}

extension View {
    func plainRow() -> some View { listRowBackground(Ink.ground).listRowSeparatorTint(Ink.line).listRowInsets(EdgeInsets(top: 6, leading: 16, bottom: 6, trailing: 8)) }
}

/// Row title with an optional status dot scaled to the title font and centred on its first line.
private struct ChatRowTitle: View {
    let title: String
    var dot: Color?
    var pulse = false
    @ScaledMetric(relativeTo: .body) private var titleSize = Voice.strong.size

    var body: some View {
        let titleText = Text(title).voice(.strong).lineLimit(3).fixedSize(horizontal: false, vertical: true).multilineTextAlignment(.leading)
        if let dot {
            let metrics = ChatListRules.rowDotMetrics(fontSize: titleSize, capHeight: Face.capHeight(titleSize, 700))
            HStack(alignment: .firstTextBaseline, spacing: metrics.spacing) {
                Lamp(color: dot, pulse: pulse, size: metrics.size)
                    .alignmentGuide(.firstTextBaseline) { d in
                        d[VerticalAlignment.center] + metrics.baselineLift
                    }
                titleText
            }
        } else {
            titleText
        }
    }
}

/// Everything Caboose remembers. It can be added to and deleted here.
struct MemoryView: View {
    @Environment(AppModel.self) private var app
    @Query(sort: \Memory.created, order: .reverse) private var memories: [Memory]
    @Query(filter: #Predicate<Entry> { $0.kindName == "bill" }, sort: \Entry.created, order: .reverse) private var bills: [Entry]
    @State private var new = ""
    @FocusState private var typing: Bool
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        List {
            VStack(alignment: .leading, spacing: 10) {
                Display("Memory", 44); Rule(heavy: true)
                Text("What Caboose knows about you. New chats start with it. It stays on this iPhone.").voice(.small, Ink.soft)
            }
            .padding(.trailing, 8)
            .plainRow().listRowSeparator(.hidden)
            let l = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8)) : AnyLayout(HStackLayout(alignment: .center, spacing: 10))
            l {
                TextField("Add something to remember", text: $new, prompt: Text("Add something to remember").foregroundStyle(Ink.faint), axis: .vertical).voice(.body).lineLimit((type.isAccessibilitySize ? 2 : 1)...4).focused($typing).padding(.horizontal, 14).padding(.vertical, 12).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).card(typing ? Ink.text : Ink.edge).accessibilityLabel("Something to remember").submitLabel(.done).onSubmit(add)
                Button("Add", action: add).buttonStyle(WordButton()).disabled(new.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }
            .padding(.trailing, 8)
            .plainRow().listRowSeparator(.hidden, edges: .bottom)
            if memories.isEmpty {
                Text("Nothing remembered yet. Add a fact above, or Caboose will save what it learns.")
                    .voice(.small, Ink.soft)
                    .padding(.top, 4)
                    .padding(.trailing, 8)
                    .plainRow()
                    .listRowSeparator(.hidden)
            }
            ForEach(memories) { MemoryRow(memory: $0) }
            let payees = BillBook.payees(bills.compactMap { e in e.chat == nil ? nil : e.bill.map { (e, $0) } })
            if !payees.isEmpty {
                Section {
                    Text("Payees and accounts you chose to keep from bills, to warn you when an account changes. This list is never sent to your server.").voice(.small, Ink.soft).plainRow().listRowSeparator(.hidden)
                    ForEach(payees) { PayeeRow(payee: $0) }
                } header: { PlainSectionHeader("Kept payees") }
            }
        }
        .listStyle(.plain).scrollContentBackground(.hidden).grounded()
        .navigationTitle("Memory").toolbarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .principal) { Text("").accessibilityHidden(true) } }
    }
    private func add() {
        let trimmed = new.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        app.memories.save(trimmed, learned: false)
        new = ""
    }
}

private struct PayeeRow: View {
    let payee: BillBook.Payee
    @Environment(AppModel.self) private var app
    var body: some View {
        HStack(spacing: 4) {
            VStack(alignment: .leading, spacing: 3) {
                Text(payee.name).voice(.body); Text(PaymentPicture.spaced(payee.account)).voice(.small)
                Text("Last bill on \(payee.last.formatted(.dateTime.day().month(.wide).year()))").voice(.small, Ink.faint)
            }
            .frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 4).accessibilityElement(children: .combine)
            Button("Forget", systemImage: "trash", action: forget).labelStyle(.iconOnly).buttonStyle(.plain).foregroundStyle(Ink.faint).frame(width: 48, height: 48).contentShape(.rect).accessibilityLabel("Forget: \(payee.name)")
        }
        .plainRow().swipeActions { Button("Forget", systemImage: "trash", role: .destructive, action: forget).tint(Ink.button) }
    }
    private func forget() { BillBook(store: app.store).forget(payee) }
}

private struct MemoryRow: View {
    let memory: Memory
    @Environment(AppModel.self) private var app
    var body: some View {
        HStack(spacing: 4) {
            VStack(alignment: .leading, spacing: 3) { Text(memory.text).voice(.body); Text(memory.learned ? "Learned in a chat" : "Added by you").voice(.small, Ink.faint) }
                .frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 4).accessibilityElement(children: .combine)
            Button("Forget", systemImage: "trash", action: forget).labelStyle(.iconOnly).buttonStyle(.plain).foregroundStyle(Ink.faint).target().accessibilityLabel("Forget: \(memory.text)")
        }
        .plainRow().swipeActions { Button("Forget", systemImage: "trash", role: .destructive, action: forget).tint(Ink.button) }
    }
    private func forget() { app.store.context.delete(memory); try? app.store.context.save() }
}
