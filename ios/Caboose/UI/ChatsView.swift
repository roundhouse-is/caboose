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
    @Query(filter: #Predicate<Chat> { $0.folder == nil }, sort: \Chat.changed, order: .reverse) private var chats: [Chat]
    @Query(sort: \Memory.created, order: .reverse) private var memories: [Memory]
    @Query private var documents: [Document]
    @Query(filter: #Predicate<Entry> { $0.file != nil }) private var pictures: [Entry]
    @Query(filter: #Predicate<Attached> { !$0.gone && $0.entry != nil }) private var attached: [Attached]
    @Query private var runs: [Automation]
    @Query(filter: #Predicate<Folder> { $0.stateName == "kept" || $0.stateName == "closed" }, sort: \Folder.created, order: .reverse) private var folders: [Folder]
    @Environment(\.dynamicTypeSize) private var type
    @State private var desk = FileDesk()
    @State private var words = ""
    @State private var said: SearchSaid?
    /// What comes closest to the words in meaning.
    @State private var near: Meanings.Near?
    @State private var settings = false
    @State private var expandedGroups: Set<String> = []
    /// The height of the bar at the bottom, so the list leaves room for it.
    @State private var bar: CGFloat = 0
    /// The height of the bar while it stands at the top for a search, so results start below it.
    @State private var searchBar: CGFloat = 0
    @FocusState private var searchFocus: Bool
    /// The chat that something is about to be done with.
    @State private var more: Chat?
    @State private var asks = false
    @State private var turnUndo: YourTurnUndo?
    @State private var mailBanner: String?
    @State private var back: Back?
    @State private var renaming: Folder?
    @State private var sharing: Folder?
    /// The room of the line about an update, kept after its cross for as long as Chats stays open.
    @State private var newsRoom = false
    private var updated: Bool { WhatsNew.line(WhatsNew.here, seen: app.settings.newsSeen) }
    @AccessibilityFocusState private var focusedRow: Router.ReturnMark?
    private let nearby: ((String) async -> Meanings.Near?)?
    /// `closest` stands in for what the server finds near to the words in meaning.
    init(words: String = "", closest: ((String) async -> Meanings.Near?)? = nil) { _words = State(initialValue: words); nearby = closest }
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
        let typed = words.trimmingCharacters(in: .whitespaces), asked = typed.isEmpty ? "" : said?.words ?? "", files: [Filed] = app.store.files(asked).filter(router.shows), there = chats.filter { $0 != router.deleted }
        let lines: [UUID: String] = said?.lines ?? [:]
        let textHits = Set(there.filter { lines[$0.id] != nil || $0.title.localizedStandardContains(asked) }.map(\.id)).subtracting(hiddenChats)
        let found = ChatListRules.matchingChats(there, textHits: textHits, query: asked, folders: folders, links: app.links, hidden: hiddenChats), known = asked.isEmpty ? [] : memories.filter { $0.text.localizedStandardContains(asked) }
        let orderIds = app.store.orderFolderIds()
        let keptFolders = (folders.filter { $0.state == .kept } + folders.filter { $0.state == .closed }).filter { !orderIds.contains($0.id) }
        let matters = keptFolders.filter { typed.isEmpty || $0.shown.localizedStandardContains(typed) || $0.name.localizedStandardContains(typed) }, none = found.isEmpty && files.isEmpty && known.isEmpty && matters.isEmpty
        let closest = asked == typed ? near : nil
        let closeFiles = closest.map { Meanings.similar($0.files, (documents.map(Filed.document) + attached.map(Filed.file)).filter { router.shows($0) && !app.asks($0) }, found: files) } ?? []
        let closeChats = closest.map { Meanings.similar($0.chats, there.filter { !hiddenChats.contains($0.id) }, found: found) } ?? [], closeMemories = closest.map { Meanings.similar($0.memories, memories, found: known) } ?? []
        let close = !closeFiles.isEmpty || !closeChats.isEmpty || !closeMemories.isEmpty
        let hits = searchHits(asked, hiddenChats: hiddenChats, chats: there, files: files, known: known, folders: keptFolders,
            closeChats: closeChats, closeFiles: closeFiles, closeMemories: closeMemories)
        let foundGroups = Found.groups(query: asked, hits: hits)
        let board = router.actionsBoard()
        let inTurn: Set<String> = Set(board.rows.prefix(3).compactMap { row -> String? in
            let id: UUID?
            switch row.input.target {
            case .folderStep(let f, _), .folderReply(let f, _), .folderDecide(let f, _), .folderSilence(let f, _), .healthMedicine(let f, _, _), .shopParcel(let f, _), .shopReturn(let f, _), .shopOrderMail(let f, _), .shopCarrierAsk(let f, _, _): id = f
            case .letterStep(_, _, let f): id = f
            default: id = nil
            }
            return id?.uuidString
        })
        ZStack(alignment: .top) {
            ScrollViewReader { proxy in
                List {
                    if words.isEmpty {
                        VStack(alignment: .leading, spacing: 10) {
                            Display("Chats", 44).accessibilityIdentifier("chats-title")
                            Rule(heavy: true)
                        }
                        .plainRow().listRowSeparator(.hidden)
                        .id("chats-top")
                        if let temp = router.temporary {
                            temporaryRow(temp)
                        }
                        YourTurnSection(board: board, limit: 3, onUndo: { msg, undo in turnUndo = YourTurnUndo(message: msg, undo: undo) }, onBanner: { mailBanner = $0 })
                        if updated || newsRoom {
                            NewsLine(on: updated, open: { router.settingsFocus = .whatsNew; router.showSettings = true }, close: { app.settings.newsSeen = WhatsNew.seen(app.settings.newsSeen, app: WhatsNew.version) })
                        }
                        NavigationLink { MemoryView() } label: { way("Memory", "bookmark", memories.count, "saved") }.plainRow()
                        let kept = (documents.map(Filed.document) + attached.map(Filed.file) + pictures.map(Filed.picture)).filter(router.there), open = kept.count { !app.locked($0.chat) }
                        NavigationLink(value: Router.Page.files) { way("Files", "folder", open, "kept", countWord: open == 0 && !kept.isEmpty ? "Locked" : nil) }.plainRow()
                        let waits = runs.contains { $0.last?.end == .open } || router.timetable.live.values.contains { $0.approval != nil }
                        let turnCounts = ActionRules.turnCounts(board, limit: 3)
                        let news = turnCounts.overdue > 0 ? "\(turnCounts.overdue) overdue" : (waits ? "Needs you" : nil)
                        NavigationLink(value: Router.Page.timetable) { way("Timetable", "clock", turnCounts.timetableCount, "for today", news, newsColor: turnCounts.overdue > 0 ? Ink.red : Ink.amber, countWord: "\(turnCounts.timetableCount) for today") }.plainRow()
                    }
                    if !typed.isEmpty {
                        searchSection(foundGroups, words: asked)
                    } else {
                        FolderShelf(folders: keptFolders, home: true, inTurn: inTurn, rename: { renaming = $0 }, share: { sharing = $0 }, tidy: { router.path.append(.tidy(nil)) })
                        ForEach(groups(found), id: \.0) { name, rows in
                            Section { ForEach(rows) { row($0) } } header: { PlainSectionHeader(name) }
                        }
                        if none { Text("No chats yet. What you ask is kept here, on this iPhone.").voice(.body, Ink.soft).padding(.vertical, 20).plainRow().listRowSeparator(.hidden) }
                    }
                }
                .listStyle(.plain).scrollContentBackground(.hidden).grounded()
                .padding(.top, typed.isEmpty ? 0 : searchBar)
                .padding(.bottom, typed.isEmpty ? bar + 12 : 12)
                .contentMargins(.bottom, typed.isEmpty ? bar : 12, for: .scrollContent)
                .scrollDismissesKeyboard(.interactively)
                .onAppear { newsRoom = updated; focusReturned(proxy) }
                .onChange(of: updated) { if updated { newsRoom = true } }
                // Under the sheet of Settings the rows may close up.
                .onChange(of: router.showSettings) { newsRoom = updated && !router.showSettings }
                .onChange(of: router.returned) { focusReturned(proxy) }
            }
            VStack(spacing: 0) {
                let compose = Button { router.new() } label: {
                    Label("New chat", systemImage: "square.and.pencil").voice(.strong).lineLimit(1).fixedSize(horizontal: true, vertical: false)
                        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
                        .padding(.horizontal, 16).frame(maxWidth: type.isAccessibilitySize ? .infinity : nil, minHeight: side)
                        .background(Ink.surface, in: .capsule).overlay { Capsule().strokeBorder(Ink.edge, lineWidth: 2) }.contentShape(.capsule)
                }.buttonStyle(.plain).foregroundStyle(Ink.text)
                let search = SearchBox(label: "Search chats, files, memory", words: $words, focus: $searchFocus)
                    .modifier(SearchReader(typed: typed, open: searchFocus || !typed.isEmpty, store: app.store, said: $said))
                // A label does not fit beside the search at the largest text, so the button goes under it.
                Group { if type.isAccessibilitySize { VStack(spacing: 8) { search; compose } } else { HStack(spacing: 10) { search; compose } } }
                // The bar sits at the bottom at rest and moves to the top while searching, so results start below it.
                .padding(.horizontal, 16).padding(.top, typed.isEmpty ? 12 : 8).padding(.bottom, 8).frame(maxWidth: .infinity).background(Ink.ground)
                .overlay(alignment: .top) { if typed.isEmpty { Rule() } }
                // What scrolls under the bar fades out above it, so a row is never cut by a hard edge.
                .overlay(alignment: .top) { if typed.isEmpty { LinearGradient(colors: [Ink.ground.opacity(0), Ink.ground], startPoint: .top, endPoint: .bottom).frame(height: 20).offset(y: -20).allowsHitTesting(false) } }
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { h in if typed.isEmpty { bar = h } else { searchBar = h } }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: typed.isEmpty ? .bottom : .top)
            // Over the list and just above the bar, which stays where it is.
            VStack(spacing: 0) {
                DeletedSaid(); PrivateSaid()
                if let turnUndo { UndoBar(said: turnUndo.message, undo: { turnUndo.undo(); self.turnUndo = nil }, gone: { self.turnUndo = nil }) }
                if let back { UndoBar(said: back.said, undo: { back.undo(); self.back = nil }, gone: { self.back = nil }) }
            }
            .padding(.bottom, typed.isEmpty ? bar : 0).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
        }
        .background(Ink.ground.ignoresSafeArea(edges: .bottom))
        .safeAreaInset(edge: .top, spacing: 0) { if let mailBanner { TurnBanner(text: mailBanner) { self.mailBanner = nil } } }
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) { Button("Settings", systemImage: "gearshape") { settings = true }.tint(Ink.text) }
        }
        .navigationTitle("Chats").toolbarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .principal) { Text("").accessibilityHidden(true) } }
        .sheet(isPresented: $settings) { SettingsView() }
        .sheet(isPresented: Bindable(router).showSettings, onDismiss: { router.settingsFocus = nil }) { SettingsView(focus: router.settingsFocus) }
        .background { Color.clear.choices($asks, more.map(shownTitle) ?? "") { more.map(actions) ?? [] } }
        .task(id: typed) {
            near = nil
            if typed.count >= 2, (try? await Task.sleep(for: Self.typing)) != nil, let found = await (nearby ?? app.near)(typed), !Task.isCancelled { near = found }
        }
        .onChange(of: router.granted) { settings = false; router.showSettings = false }
        .onChange(of: "\(board.count):\(board.overdueCount)", initial: true) { router.actions.sync(board: board) }
        .task(id: turnUndo?.id) {
            if turnUndo != nil, (try? await Task.sleep(for: .seconds(5))) != nil { turnUndo = nil }
        }
        .task(id: back?.id) { if back != nil, (try? await Task.sleep(for: .seconds(FolderRenameSheet.undoSeconds))) != nil { back = nil } }
        .sheetUnderLock(item: $renaming, covered: { $0.isHealth }) { f in
            FolderRenameSheet(folder: f) { said, old in back = Back(said: said) { app.folders.restoreGiven(f, old) } }
        }
        .sheetUnderLock(item: $sharing, covered: { $0.pdfUnderLock(app.store) }, paper: sharing.map { !app.store.privates.ofHealth($0) } == true, when: .closes) { f in FolderShare(folder: f, state: FolderState(f.mails, f.entries)) }
        // Its page is gone when it is done, so the line with Undo stands here.
        .onChange(of: app.folders.tidied != nil && router.path.isEmpty, initial: true) { _, here in
            guard here, let r = app.folders.tidied else { return }
            app.folders.tidied = nil
            back = Back(said: FolderTidy.doneLine(made: r.made, skipped: r.skipped)) { app.folders.work.undoMake(r) }
        }
        .files(desk)
    }

    /// The way to what is kept beside the chats.
    private func way(_ name: String, _ icon: String, _ count: Int, _ what: String, _ news: String? = nil, newsColor: Color = Ink.amber, countWord: String? = nil) -> some View {
        let meta = HStack(alignment: .firstTextBaseline, spacing: 8) {
            Text(countWord ?? (count == 0 ? "None yet" : "\(count) \(what)")).voice(.small, Ink.faint).accessibilityLabel(countWord ?? "\(count) \(what)")
            if let news { Text("\u{00B7}").voice(.small, Ink.faint); Lamp(color: newsColor).firstLine(of: .small); Text(news).voice(.small) }
        }
        return Group {
            if type.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 4) {
                    Text(name).voice(.strong)
                    meta
                }.frame(maxWidth: .infinity, alignment: .leading)
            } else {
                HStack(spacing: 12) {
                    Image(systemName: icon).foregroundStyle(Ink.soft).frame(minWidth: 24).accessibilityHidden(true)
                    Text(name).voice(.strong).fixedSize(horizontal: true, vertical: false)
                    Spacer(minLength: 8)
                    meta.fixedSize(horizontal: true, vertical: false)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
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
    private func searchHits(_ asked: String, hiddenChats: Set<UUID>, chats: [Chat], files: [Filed], known: [Memory], folders: [Folder], closeChats: [Chat], closeFiles: [Filed], closeMemories: [Memory]) -> FoundHits {
        let fh = folders.map { f in FoundHit(id: f.id.uuidString, name: f.shown, locked: app.lock.isLocked(f), closed: f.state == .closed) }
        let ch = chats.filter { !hiddenChats.contains($0.id) }.map { c in
            FoundHit(id: c.id.uuidString, name: shownTitle(c), line: said?.lines[c.id] ?? "",
                folder: ChatListRules.folderName(for: c.id, folders: self.folders, links: app.links) ?? "", at: Int64(c.changed.timeIntervalSince1970))
        }
        let fi = files.map { f in FoundHit(id: f.id.uuidString, name: f.name, line: app.asks(f) ? "" : f.near(asked) ?? f.line, at: Int64(f.at.timeIntervalSince1970)) }
        let me = known.map { m in FoundHit(id: m.id.uuidString, name: m.text, at: Int64(m.created.timeIntervalSince1970)) }
        let similar = closeChats.map { c in FoundHit(id: c.id.uuidString, name: c.title, line: detail(c), at: Int64(c.changed.timeIntervalSince1970)) }
            + closeFiles.map { f in FoundHit(id: f.id.uuidString, name: f.name, line: f.line, at: Int64(f.at.timeIntervalSince1970)) }
            + closeMemories.map { m in FoundHit(id: m.id.uuidString, name: m.text, at: Int64(m.created.timeIntervalSince1970)) }
        return FoundHits(folders: fh, chats: ch, files: fi, memory: me, similar: similar)
    }

    @ViewBuilder private func searchSection(_ foundGroups: [FoundGroup], words: String) -> some View {
        if words.isEmpty {
            Text("Searching").voice(.body, Ink.soft).padding(.vertical, 20).plainRow().listRowSeparator(.hidden)
        } else if foundGroups.isEmpty {
            Text("Nothing found for \"\(words)\".\nTry other words.").voice(.body, Ink.soft).padding(.vertical, 20).plainRow().listRowSeparator(.hidden)
        } else {
            let ordered = chats.filter { $0 != router.deleted }
            let byId = Dictionary(uniqueKeysWithValues: ordered.map { ($0.id.uuidString, $0) })
            let memById = Dictionary(uniqueKeysWithValues: memories.map { ($0.id.uuidString, $0) })
            let allFiles: [Filed] = documents.map(Filed.document) + attached.map(Filed.file) + pictures.map(Filed.picture)
            let filedById = Dictionary(uniqueKeysWithValues: allFiles.map { ($0.id.uuidString, $0) })
            let folderById = Dictionary(uniqueKeysWithValues: folders.map { ($0.id.uuidString, $0) })
            ForEach(foundGroups, id: \.key) { g in
                Section {
                    if g.key == "similar", foundGroups.count == 1 {
                        Text("Nothing has these words. This comes closest.").voice(.body, Ink.soft).padding(.vertical, 8).plainRow()
                    }
                    let rows = expandedGroups.contains(g.key) ? g.all : g.rows
                    ForEach(rows) { h in
                        foundRow(g.key, h, chats: byId, memories: memById, filed: filedById, folders: folderById)
                    }
                    if g.all.count > Found.shown {
                        Button(expandedGroups.contains(g.key) ? "Show less" : "Show all \(g.count)") {
                            if expandedGroups.contains(g.key) { expandedGroups.remove(g.key) } else { expandedGroups.insert(g.key) }
                        }.buttonStyle(WordButton()).plainRow()
                    }
                } header: { PlainSectionHeader(g.title) }
            }
        }
    }

    private func shownTitle(_ c: Chat) -> String {
        ChatListRules.displayTitle(c.title, explain: ExplainChats.of(c.id, app.links) != nil, locked: app.lock.lockedFolder(for: c.id, store: app.store, links: app.links) != nil)
    }
    private func row(_ c: Chat, match: String? = nil) -> some View {
        let writing = router.isWriting(c)
        let unseen = !writing && c.unseen
        let marked = router.lastLeft == .chat(c.id)
        let folderName = ChatListRules.folderName(for: c.id, folders: folders, links: app.links)
        let title = shownTitle(c)
        return HStack(spacing: 4) {
            Button { router.open(c) } label: {
                VStack(alignment: .leading, spacing: 4) {
                    ChatRowTitle(title: title, dot: writing ? Ink.amber : unseen ? Ink.green : nil, pulse: writing)
                    let lineText = match?.isEmpty == false ? match! : (writing ? "Writing an answer" : unseen ? "Answer ready" : detail(c))
                    Text(lineText).voice(.small, writing || unseen || match?.isEmpty == false ? Ink.soft : Ink.faint).lineLimit(3).fixedSize(horizontal: false, vertical: true).multilineTextAlignment(.leading)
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
    @ViewBuilder private func foundRow(_ key: String, _ h: FoundHit, chats: [String: Chat], memories: [String: Memory], filed: [String: Filed], folders: [String: Folder]) -> some View {
        switch key {
        case "folders":
            if let f = folders[h.id] { FolderRow(folder: f) { router.path.append(.folder(f.id)) }.plainRow() }
        case "files":
            if let f = filed[h.id] { file(f, h.line) }
        case "memory":
            if let m = memories[h.id] { MemoryRow(memory: m) }
        default:
            if let c = chats[h.id] { row(c, match: h.line) }
            else if let m = memories[h.id] { MemoryRow(memory: m) }
            else if let f = filed[h.id] { file(f, h.line) }
        }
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
        let when = Calendar.current.isDateInToday(c.changed) ? c.changed.formatted(date: .omitted, time: .shortened) : c.changed.formatted(.dateTime.weekday(.abbreviated).day().month(.abbreviated).locale(Locale(identifier: "en_GB")))
        let did = c.ordered.flatMap(\.steps).filter { $0.state == .done }.map(\.label).reduce(into: [String]()) { if !$0.contains($1) { $0.append($1) } }
        return ([when] + did.prefix(2) + (did.count > 2 ? ["\(did.count - 2) more"] : [])).joined(separator: ", ")
    }
}

/// What is on the screen of the search: the words, and the line of each chat that says them. It stays until all is found for the next letter.
private struct SearchSaid { let words: String, lines: [UUID: String] }

/// Reads the messages when the search opens and finds the words in them beside the screen.
private struct SearchReader: ViewModifier {
    let typed: String, open: Bool, store: Store
    @Binding var said: SearchSaid?
    @State private var texts = SearchReads()

    func body(content: Content) -> some View {
        content
            .onChange(of: open) { if open { texts.open(store.container) } else { texts.drop() } }
            // A text was written, so the next search reads again.
            .onReceive(NotificationCenter.default.publisher(for: ModelContext.didSave, object: store.context)) { _ in texts.wrote() }
            .task(id: typed) {
                guard !typed.isEmpty else { said = nil; return }
                guard let lines = await texts.find(typed, in: store.container), !Task.isCancelled else { return }
                said = SearchSaid(words: typed, lines: lines)
            }
    }
}

extension View {
    func plainRow() -> some View { listRowBackground(Ink.ground).listRowSeparatorTint(Ink.line).listRowInsets(EdgeInsets(top: 6, leading: 16, bottom: 6, trailing: 16)) }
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
    @Query(sort: [SortDescriptor(\NotSuggested.at, order: .reverse), SortDescriptor(\NotSuggested.number, order: .reverse)]) private var notSuggested: [NotSuggested]
    @State private var again: (said: String, undo: () -> Void)?
    @State private var new = ""
    @State private var backup = false
    @FocusState private var typing: Bool
    @Environment(\.dynamicTypeSize) private var type
    private var backupLine: String {
        if !app.backups.short.isEmpty { return app.backups.short }
        if let last = app.backups.state.last {
            let f = DateFormatter(); f.locale = Locale(identifier: "en_GB"); f.dateFormat = "d MMM"
            return "Last backup \(f.string(from: last.at))"
        }
        return "Not backed up yet"
    }
    var body: some View {
        List {
            VStack(alignment: .leading, spacing: 10) {
                Display("Memory", 44); Rule(heavy: true)
                Stencil("Remembered \u{00B7} \(memories.count)", Ink.soft).accessibilityAddTraits(.isHeader)
                if memories.isEmpty {
                    Text("Nothing remembered yet. Add a fact below.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                }
            }
            .padding(.trailing, 8)
            .plainRow().listRowSeparator(.hidden)
            if type.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 8) {
                    addField
                    Button("Add", action: add).buttonStyle(OutlineButton()).disabled(new.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
                .padding(.trailing, 8)
                .plainRow().listRowSeparator(.hidden, edges: .bottom)
            } else {
                HStack(alignment: .center, spacing: 10) {
                    addField
                    Button("Add", action: add).buttonStyle(WordButton()).disabled(new.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
                .padding(.trailing, 8)
                .plainRow().listRowSeparator(.hidden, edges: .bottom)
            }
            ForEach(memories) { MemoryRow(memory: $0) }
            let payees = BillBook.payees(bills.compactMap { e in e.chat == nil ? nil : e.bill.map { (e, $0) } })
            if !payees.isEmpty {
                Section {
                    Text("Payees and accounts you chose to keep from bills, to warn you when an account changes. This list is never sent to your server.").voice(.small, Ink.soft).plainRow().listRowSeparator(.hidden)
                    ForEach(payees) { PayeeRow(payee: $0) }
                } header: { PlainSectionHeader("Kept payees") }
            }
            if !notSuggested.isEmpty {
                Section {
                    Text(NotForMe.partLine).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true).plainRow().listRowSeparator(.hidden)
                    ForEach(notSuggested) { p in
                        VStack(alignment: .leading, spacing: 2) {
                            Text(p.name).voice(.strong).fixedSize(horizontal: false, vertical: true)
                            if !p.address.isBlank { Text(p.address).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                            if !p.reason.isBlank { Text(p.reason).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                            Button(NotForMe.suggestAgain) {
                                let place = p.place, undo = NotSuggestedStore(context: app.store.context).remove(place)
                                again = (NotForMe.againNote(place.name), undo)
                            }
                            .buttonStyle(WordButton()).frame(minHeight: 44).accessibilityLabel("\(NotForMe.suggestAgain): \(p.name)")
                        }
                        .frame(maxWidth: .infinity, alignment: .leading).padding(.top, 6).plainRow()
                    }
                } header: { PlainSectionHeader(NotForMe.partTitle(notSuggested.count)) }
            }
            VStack(alignment: .leading, spacing: 0) {
                HStack(alignment: .center, spacing: 12) {
                    Image(systemName: "lock").foregroundStyle(Ink.text).frame(minWidth: 24).accessibilityHidden(true)
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Stored on this\u{00A0}phone").voice(.strong)
                        Text(backupLine).voice(.small, Ink.soft)
                    }.frame(maxWidth: .infinity, alignment: .leading)
                    if !type.isAccessibilitySize {
                        Button("Backup") { backup = true }.buttonStyle(WordButton())
                    }
                }
                if type.isAccessibilitySize { Button("Backup") { backup = true }.buttonStyle(OutlineButton()).padding(.top, 10) }
            }
            .padding(14).card().contentShape(.rect).onTapGesture { backup = true }
            .plainRow().listRowSeparator(.hidden)
        }
        .listStyle(.plain).scrollContentBackground(.hidden).groundedFlush()
        .passing { if let again { UndoBar(said: again.said, undo: { again.undo(); self.again = nil }, gone: { self.again = nil }) } }
        .task(id: again?.said) { if again != nil, (try? await Task.sleep(for: .seconds(FolderRenameSheet.undoSeconds))) != nil { again = nil } }
        .navigationTitle("Memory").toolbarTitleDisplayMode(.inline).toolbar { ToolbarItem(placement: .principal) { Text("").accessibilityHidden(true) } }
        .sheet(isPresented: $backup) {
            NavigationStack { BackupView().toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { backup = false }.tint(Ink.text) } } }
        }
    }
    private var addField: some View {
        TextField("Add something to remember", text: $new, prompt: Text("Add something to remember").foregroundStyle(Ink.faint), axis: .vertical).voice(.body).lineLimit((type.isAccessibilitySize ? 2 : 1)...4).focused($typing).padding(.horizontal, 14).padding(.vertical, 12).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).card(typing ? Ink.text : Ink.edge).accessibilityLabel("Something to remember").submitLabel(.done).onSubmit(add)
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
            VStack(alignment: .leading, spacing: 3) { Text(memory.text).voice(.body); Text((memory.learned ? "learned " : "you added ") + memory.created.formatted(.dateTime.day().month(.abbreviated).locale(Locale(identifier: "en_GB")))).voice(.small, Ink.faint) }
                .frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 4).accessibilityElement(children: .combine)
            Button("Forget", systemImage: "trash", action: forget).labelStyle(.iconOnly).buttonStyle(.plain).foregroundStyle(Ink.faint).target().accessibilityLabel("Forget: \(memory.text)")
        }
        .plainRow().swipeActions { Button("Forget", systemImage: "trash", role: .destructive, action: forget).tint(Ink.button) }
    }
    private func forget() { app.store.context.delete(memory); try? app.store.context.save() }
}
