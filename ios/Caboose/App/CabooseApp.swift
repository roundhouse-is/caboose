import os
import SwiftData
import SwiftUI
import UserNotifications

extension ChatModel: Hashable {
    static func == (a: ChatModel, b: ChatModel) -> Bool { a === b }
    func hash(into h: inout Hasher) { h.combine(ObjectIdentifier(self)) }
}

/// Which chat is open. Chats are the root and an open chat stands on top, so a swipe back leads to the history.
@Observable final class Router {
    enum ReturnMark: Hashable {
        case chat(UUID)
        case temporary
    }
    var showSettings = false
    var settingsFocus: ConnectionsFocus? = nil
    /// The mailbox to sign in to again, over any page.
    var signingIn: Mailbox?
    var live: LiveModel?
    let app: AppModel
    enum Page: Hashable { case files, timetable, run(Int), watch(UUID), allWatches, standingWatch(UUID), chat(ChatModel), form(FormPlace), folder(UUID), health(HealthPlace), mail(FolderPlace), newFolder, bill(BillPlace), bills(BillsPlace), billSeries(BillSeriesPlace), people(PeoplePlace), pack(UUID), folders, work(UUID), /** One folder, or all of them. */ tidy(UUID?) }
    var path: [Page] = [] {
        didSet {
            let openChats = path.compactMap { if case .chat(let c) = $0 { c } else { nil } }
            if let t = temporary {
                if openChats.contains(t) {
                    temporary = nil
                } else if !openChats.isEmpty {
                    temporary = nil
                    if lastLeft == .temporary { lastLeft = nil }
                    t.close()
                }
            }
            for case .chat(let c) in oldValue where !path.contains(.chat(c)) { left(c, openingAnother: !openChats.isEmpty) }
            for case .folder(let id) in oldValue where !path.contains(.folder(id)) { app.folders.left(id) }
            if let chat = now?.chat, chat.unseen {
                chat.unseen = false
                try? app.store.context.save()
            }
            // A chat knows only what was deleted in itself.
            if now != nil, deleted == nil { removal.finish() }
        }
    }
    /// The open chat.
    var now: ChatModel? { if case .chat(let c) = path.last { c } else { nil } }
    /// Also one that a folder was opened from, which stands on top of it.
    private var chats: [ChatModel] {
        let inPath = path.compactMap { if case .chat(let c) = $0 { c } else { nil } }
        let held = temporary.flatMap { t in inPath.contains(t) ? nil : t }
        return running + [held].compactMap(\.self) + inPath + (cover.map { $0.chats + [$0.exchange].compactMap(\.self) } ?? [])
    }
    var activeChats: [ChatModel] { chats }
    private var temporaryChats: [ChatModel] {
        let formChats = path.compactMap { if case .form(let p) = $0 { p.chat } else { nil } }
        return chats + [live?.chat, exchange].compactMap(\.self) + formChats + (cover?.temporaryChats ?? [])
    }
    var activeTemporaryStoreIds: Set<String> { Set(temporaryChats.filter(\.temporary).map { $0.store.media.lastPathComponent }) }
    /// Chats that were left while an answer was still coming. It goes on, and opening the chat again shows it.
    private var running: [ChatModel] = []
    private var readingPeople = false
    /// A temporary chat with messages, kept in memory while Chats is shown until another chat opens.
    private(set) var temporary: ChatModel?
    /// The row in Chats that the person just left (or the saved talk from Live), marked and focused on return.
    private(set) var lastLeft: ReturnMark?
    /// Increments when Chats should scroll and move accessibility focus onto `lastLeft`.
    private(set) var returned = 0
    /// The router of the app, when this one is that of a cover. What still answers when the cover goes is held there.
    @ObservationIgnored private weak var under: Router?
    /// The router of the cover that lies over the pages, see `TidyCover`.
    @ObservationIgnored private weak var cover: Router?
    /// Keeps a chat whose answer began without being opened.
    func hold(_ c: ChatModel) { if let under { under.hold(c); return }; running.removeAll { !$0.busy && $0.readsPeople == 0 && $0.files.reading == nil }; if !running.contains(c) { running.append(c) } }
    func isViewing(_ id: UUID) -> Bool { now?.chat?.id == id || exchange?.chat?.id == id || cover?.isViewing(id) == true }
    func isWriting(_ chat: Chat) -> Bool { activeChats.contains { $0.chat?.id == chat.id && $0.busy && $0.work?.isCancelled != true } }
    func markReturned(_ mark: ReturnMark?) { lastLeft = mark; if mark != nil { returned += 1 } }
    func startLive(in chat: ChatModel, origin: LiveOrigin = .chat) {
        guard live == nil else { return }
        live = LiveModel(chat, origin: origin)
    }
    /// Ends Live, keeps its words, and lands in the chat it came from or on Chats with the saved talk's row marked.
    func endLive(toFolder folderId: UUID? = nil, openChat: Bool = false) {
        guard let current = live else { return }
        current.end()
        if let folderId {
            path.append(.folder(folderId))
        } else if !openChat, current.origin == .chats {
            let savedId = current.chat.temporary ? nil : current.chat.chat?.id
            path = []
            markReturned(savedId.map(ReturnMark.chat))
        }
        live = nil
    }
    func dropTemporary() {
        guard let t = temporary else { return }
        temporary = nil
        if lastLeft == .temporary { lastLeft = nil }
        t.close()
    }
    func openTemporary() { guard let t = temporary else { return }; open(t) }
    @ObservationIgnored private(set) lazy var timetable = Timetable(self)
    @ObservationIgnored private(set) lazy var actions = ActionsDesk(laterStore: LaterStore(defaults: app.defaults))
    func actionsBoard(today: Day = Day(.now, .current), later: Bool = false) -> ActionBoard {
        actions.board(store: app.store, folders: app.folders, timetable: timetable, chats: chats + timetable.live.values, today: today, hasMailbox: app.shop.hasMailbox,
            giftEnabled: app.settings.shopGifts, giftCalendars: app.settings.giftCalendars, giftEvents: app.shop.giftEvents,
            parcels: app.parcels.all, moment: app.parcels.now, later: later, locked: { [app] c in app.lock.lockedFolder(for: c.chat?.id, about: c.about, person: c.secret, store: app.store, links: app.links) },
            health: { [app] id in app.lock.healthFolder(for: id, store: app.store, links: app.links) })
    }
    /// The one list by day for a screen, see `DayList`. Its bookings are those that were worked out last, see `FolderDays`.
    func dayList(_ board: ActionBoard, now: Date) -> DayList.Board {
        let known = app.folders.days.known ?? .init()
        return DayList.build(board, AheadBell.filled(app, now, known.booked), lost: known.lost.filter { now < $0.card.past }, now, .current)
    }
    /// The list as Live and a chat read it: the same things in the same order. Blank when it is empty.
    func dayOrder() -> DayList.Said {
        let now = app.folders.now(), board = DayList.build(actionsBoard(), AheadBell.filled(app, now, all: true), lost: app.folders.days.lost(now), now, .current)
        let lines = DayList.lines(board, .current)
        let health = board.items.contains { i in (i.one?.folder ?? i.row.flatMap { UUID(uuidString: $0.input.folderId) }).flatMap(app.store.folder)?.isHealth == true }
        return lines.isEmpty ? .init() : .init(text: "\n\(DayList.order)\n" + lines.joined(separator: "\n"), health: health)
    }
    /// Asks iOS for notices once, when the first folder item or run is due to come.
    func askNoticesIfDue() async {
        #if DEBUG
        // The question of iOS would lie over the pictures.
        if ParcelDebug.seed != nil { return }
        #endif
        guard app.ready, await Bell.needsAsk() else { return }
        let folders = app.store.folders.contains { f in
            guard f.state == .kept else { return false }
            let r = app.folders.work.remind(f)
            return r.next != nil || !r.due.isEmpty || !r.coming.isEmpty
        }
        let runs = timetable.all.contains { $0.on && $0.due != nil }
        // A reminder can have been noted while iOS was silent, and then its question never came.
        let noted = !BillBook(store: app.store).ahead().isEmpty || !LetterBook(store: app.store).ahead().isEmpty
        guard NoticeAsk.due(actions: actionsBoard().count, folder: folders, timetable: runs || noted) else { return }
        await Bell.ask()
    }
    /// What was deleted from a list and can still be brought back.
    let removal: Removal<Filed>
    var deleted: Chat? { if case .chat(let c) = removal.thing { c } else { nil } }
    /// What goes with a deleted chat is out of sight like the chat.
    /// Nothing of a chat behind the shut lock is listed or found.
    func shows(_ f: Filed) -> Bool { there(f) && !app.locked(f.chat) }
    /// It is kept, though the lock can hide it. What came in a chat on private notes is in that chat alone.
    func there(_ f: Filed) -> Bool { !removal.things.contains(f) && f.chat != nil && f.chat != deleted && f.chat?.person == 0 }

    /// How often a Shortcut has changed what is open, so that a sheet over the chats gets out of the way.
    private(set) var granted = 0
    /// The router of the running app, for what starts outside its windows.
    private static weak var current: Router? {
        // The end of a job at the computer goes onto its card, also when nobody looks at it.
        didSet {
            ComputerShelf.shared.ended = { _, end in if let app = current?.app { JobNotes.change(app.store.context, end.work) { $0.last = end } } }
            ComputerShelf.shared.says = { current?.app.says($0) }
        }
    }
    /// See `dayOrder`.
    static var order: DayList.Said { current?.dayOrder() ?? .init() }
    /// The chats that are open, held or answering, a question of a folder page included.
    static var models: [ChatModel] { (current?.chats ?? []) + [current?.exchange].compactMap(\.self) }
    /// The question of a folder page that its sheet shows, see `ExchangeSheet`.
    var exchange: ChatModel?
    /// The questions of each folder page, shared by the page and its Show all.
    @ObservationIgnored private var askings: [String: FolderAsking] = [:]
    /// With `secret`, those of the private notes about this person.
    func asking(_ folder: UUID, secret: Int = 0) -> FolderAsking {
        let key = "\(folder) \(secret)"
        if let a = askings[key] { return a }
        let a = FolderAsking(folder, secret: secret); askings[key] = a
        return a
    }

    /// With `over`, the router of a cover over the pages of that one, whose hooks stay.
    init(_ app: AppModel, over: Router? = nil) {
        self.app = app; removal = Removal { app.store.delete($0) }
        if let over { under = over; over.cover = self; return }
        app.research.hidden = { [weak self] in self?.deleted }
        app.warm.answering = { [weak self] in self?.answers ?? false }
        app.viewing = { [weak self] id in self?.isViewing(id) ?? false }
    }
    func takeWishes() {
        Router.current = self
        Wish.grant = { [weak self] w in
            guard let self, self.app.ready else { throw IntentFault.notSetUp }
            try self.grant(w)
        }
    }
    @ViewBuilder static func pageView(_ page: Page, router: Router) -> some View {
        switch page { case .files: FilesView(); case .timetable: TimetableView(); case .run(let n): RunView(number: n); case .chat(let c): ChatScreen(chat: c).id(c.id); case .form(let p): FormReviewPage(chat: p.chat, entryId: p.entryId); case .folder(let id): FolderPage(id: id); case .health(let p): FolderPage(id: p.folder, healthDest: p.dest).id(p); case .watch(let id): WatchPlaceView(id: id); case .allWatches: AllWatchesView(); case .standingWatch(let id): WatchDetailView(watchId: id); case .mail(let p): FolderReading(place: p); case .newFolder: NewFolderPage(); case .bill(let p): BillCasePage(place: p); case .bills(let p): BillsSubPage(place: p); case .billSeries(let p): BillSeriesPage(place: p); case .people(let p): PeoplePage(place: p); case .pack(let id): PackPage(id: id).id(id); case .folders: FoldersPage(); case .work(let id): FolderWorkAll(router.asking(id)); case .tidy(let id): FolderTidyView(focus: id) }
    }
    /// From a notice.
    static func show(_ chat: String, about: [String] = []) {
        guard let r = current else { return }
        if chat == BackupPhone.notice { r.tellsBackups = true; r.granted += 1; return }
        if chat.hasPrefix(MorningBell.front) { r.path = [.timetable]; r.granted += 1; return }
        if WatchBell.isWatchNotice(chat) {
            if let id = WatchBell.watchId(from: chat) {
                r.path = [.timetable, .allWatches, .standingWatch(id)]
            } else {
                r.path = [.timetable, .allWatches]
            }
            r.granted += 1
            return
        }
        if chat.hasPrefix(ShopBell.front), let deal = ShopBell.dealId(from: chat), r.open(deal: deal) {
            r.granted += 1
            return
        }
        if chat.hasPrefix("shopreturn:") {
            let parts = chat.split(separator: ":")
            if parts.count >= 2, let id = UUID(uuidString: String(parts[1])), r.open(folder: id, at: nil) {
                r.granted += 1
            }
            return
        }
        if chat.hasPrefix("shoprow:") {
            // The row of a letter, a bill or an order leads to itself, and a gift has no page.
            let parts = chat.split(separator: ":").map(String.init), id = parts.lazy.compactMap { UUID(uuidString: $0) }.first
            let opened = id.map { id in ["letter", "bill"].contains(parts[1]) ? r.open(letter: id) : r.open(folder: id, at: nil) } ?? false
            if !opened { r.path = [.timetable] }
            r.granted += 1
            return
        }
        if chat.hasPrefix(BillBell.front) {
            guard let id = UUID(uuidString: String(chat.dropFirst(BillBell.front.count))), let c = try? r.app.store.context.fetch(FetchDescriptor<Entry>(predicate: #Predicate { $0.id == id })).first?.chat, c != r.deleted else { return }
            r.open(c, at: id); r.granted += 1
            return
        }
        if chat.hasPrefix(LetterBell.front) { if let e = LetterBook(store: r.app.store).entry(of: chat), r.open(letter: e.id) { r.granted += 1 }; return }
        if let id = FolderBell.folder(chat) { if r.open(folder: id, at: about.first) { r.granted += 1 }; return }
        if chat.hasPrefix(RunBell.front) ? r.timetable.tapped(chat) : r.open(ref: chat) { r.granted += 1 }
    }
    /// **Reply** on the notice of a run. Without words it only opens the chat.
    static func reply(_ notice: String, _ words: String) {
        guard let r = current, let t = timetable else { return }
        if words.isEmpty ? t.tapped(notice) : t.reply(notice, words) { r.granted += 1 }
    }
    /// **Done** on the notice of a letter. No chat has to be open for it.
    static func did(letter notice: String) { if let r = current { LetterBook(store: r.app.store).done(notice) } }
    /// A button on the notice of the morning, which `shown` says what it is about. No page has to be open for it.
    static func did(_ act: String, morning shown: [String: String]) async {
        guard let r = current else { return }
        if act == MorningBell.later { r.actions.later(shown: shown, store: r.app.store, folders: r.app.folders, now: Moment(now, .current)) }
        else if let id = shown.keys.first, shown.count == 1, let row = r.actionsBoard(today: Day(now, .current), later: true).rows.first(where: { $0.id == id }) {
            _ = row.kind == .returnDay ? r.actions.markOrderKeeping(row, store: r.app.store) : r.actions.done(row, store: r.app.store, folders: r.app.folders, watching: r.app.watching)
        }
        r.actions.sync(board: r.actionsBoard())
        await PlannedNotices.fit()
    }
    /// A button on the notice of a folder.
    static func did(_ act: String, folder notice: String, _ about: [String], _ step: Int?) async {
        guard let r = current, let id = FolderBell.folder(notice) else { return }
        r.app.folders.did(act, id, about: about, step: step)
        await PlannedNotices.fit()
    }
    /// Everything that a notice can be planned for, with the bookings `moments` that `stand` gave. Nil before the timetable has said what it wants.
    static func notices(_ leave: FolderBell.Leave, _ moments: [Ahead.One], now: Date) -> [Planned]? {
        guard let a = current?.app, a.ready, let runs = RunBell.planned else { return nil }
        let today = Day(now, .current)
        /// The name of the health folder that `f` is, or that the chat of a card is on, while the lock is on.
        func health(_ f: Folder?) -> String { a.lock.isEnabled && f?.isHealth == true ? f?.shown ?? "" : "" }
        func health(_ e: Entry) -> String { a.lock.isEnabled ? a.lock.healthFolder(for: e.chat?.id, store: a.store, links: a.links)?.shown ?? "" : "" }
        let cards = Dictionary(uniqueKeysWithValues: BillBook(store: a.store).all.map { ($0.entry.id, $0.bill) }), quiet = a.folders.work.quietBills(), moment = Moment(now, .current), shelf = a.folders.work.billShelf()
        let bills: [MorningBell.SourceItem] = BillBook(store: a.store).all.compactMap { e, b in
            guard let at = b.reminder, at > now, !quiet.contains(e.id) else { return nil }
            let own = health(e), day = Day(at, .current), linked = shelf.of(b).bill?.info
            return MorningBell.wrap(BillBell.planned(e.id, b, at, hides: !own.isEmpty, linked: linked), lines: [.init(id: "bill:\(e.id.uuidString)", label: BillBell.words(b, day, linked: linked), day: b.due.value.flatMap { FolderCheck.date($0) })], health: own)
        }
        let letters: [MorningBell.SourceItem] = LetterBook(store: a.store).all.flatMap { e, n in
            n.ahead(moment).compactMap { t -> MorningBell.SourceItem? in
                guard let p = LetterBell.planned(e.id, n.letter, t) else { return nil }
                let today = t.time?.day ?? today, own = health(e)
                let lines = t.items.compactMap { i -> MorningBell.Line? in
                    let item = n.letter.items[i]
                    guard item.open, let day = item.day else { return nil }
                    return .init(id: "letter:\(e.id.uuidString):\(i)", label: MorningWords.step(item.words, day, today), place: n.letter.sender, day: day)
                }
                return MorningBell.wrap(p, lines: lines, health: own.isEmpty ? health(n.kept ? n.home.flatMap { a.store.folder($0) } : nil) : own)
            }
        }
        let folders: [MorningBell.SourceItem] = a.folders.ahead(leave).map { p in
            let f = FolderBell.folder(p.id).flatMap { a.store.folder($0) }
            return MorningBell.wrap(p, lines: p.lines.map { l in var l = l; l.id = "folder:\(f?.id.uuidString ?? ""):\(l.id)"; return l }, evening: p.evening, own: true, health: health(f))
        }
        /// The days on which the person has a notice of its own hour for it.
        let timed = Set((bills + letters).filter(\.ownTime).flatMap { i in i.lines.map { "\($0.id) \(Day(i.planned.at, .current).iso)" } })
        a.shop.rowFirstChosen = [:]
        let things = things(a, moment, cards)
        let rows: [MorningBell.SourceItem] = things.flatMap { t -> [MorningBell.SourceItem] in
            var days = t.rings
            if t.once, let day = days.first {
                // What is found late is still said, once.
                let first = a.shop.rowFirst(t.id, least: day > today ? day : t.day.map { min($0, day) }) { max(day, moment.minute < MorningNotice.morning ? today : today.plus(days: 1)) }
                a.shop.rowFirstChosen[t.id] = first
                days = [first].filter { d in t.day.map { d <= $0 } ?? true }
            }
            var at = days.map { Moment($0, MorningNotice.morning) }
            if let back = current?.actions.laterStore.back(t.id, today: today), !t.calm { at = [back] + at.filter { $0.day > back.day } }
            return at.filter { $0 > moment && !timed.contains("\(t.id) \($0.day.iso)") }.map { m in
                MorningBell.item("shoprow:\(t.id):\(m.day.iso)", m, t.line(m.day), evening: m.minute == MorningNotice.evening, health: t.health)
            }
        }
        func waits(_ day: Day) -> [MorningCandidate] { waiting(a, things, Moment(day, MorningNotice.morning)).filter { !timed.contains("\($0.id) \(day.iso)") } }
        let watchDue = WatchBell.plannedDueReminders(defaults: a.defaults, now: now)
        let watchSaid = WatchBell.saidKeys(today: today, defaults: a.defaults)
        let morningCandidates = bills + letters + folders + rows
        let dedupedMorning = morningCandidates.filter { item in
            !item.lines.contains { line in watchSaid.contains(line.id) }
        }
        // The notices about bookings are of their own hour, so they are not gathered with those of the morning.
        return runs + MorningBell.gather(dedupedMorning, waits: waits) + watchDue + (leave.may ? ParcelBell.planned(a.parcels, named: leave.named, now: now) + AheadBell.planned(moments, a, now: now) : [])
    }
    /// A thing of Your turn that no folder has a notice for: when it rings, and what it says on a day.
    private nonisolated struct Thing {
        let id: String, day: Day?, rings: [Day], health: String
        /// It rings one morning, the first of `rings` or as soon after it as Caboose knows of it.
        var once = false
        /// It never rings, also not when it comes back.
        var calm = false
        /// The person put it off until then.
        var back: Moment?
        /// From which day it counts to what can wait.
        var from: Day?
        let line: (Day) -> MorningBell.Line
    }
    private static func things(_ a: AppModel, _ now: Moment, _ cards: [UUID: Bill]) -> [Thing] {
        guard let r = current else { return [] }
        let today = now.day, lock = a.lock.isEnabled
        let rows = r.actionsBoard(today: today, later: true).rows
        /// What the notice of a folder says itself.
        var steps: [UUID: Set<String>] = [:]
        func said(_ f: UUID, _ words: String, _ day: Day) -> Bool {
            if steps[f] == nil { steps[f] = Set((a.store.folder(f).map { a.folders.work.remind($0).all } ?? []).filter { $0.kind == .turn }.compactMap { n in n.entry.map { "\($0.due) \($0.words)" } }) }
            return steps[f]!.contains("\(day.iso) \(words)")
        }
        var shelf: BillPaid.Shelf?
        func linkedBill(_ b: Bill) -> FolderBill.Info? { let s = shelf ?? a.folders.work.billShelf(); shelf = s; return s.of(b).bill?.info }
        return rows.compactMap { row -> Thing? in
            let i = row.input, due = i.dueDay, back = r.actions.laterStore.back(row.id, today: today), health = lock ? i.health : ""
            func thing(_ day: Day?, _ rings: [Day], once: Bool = false, calm: Bool = false, from: Day? = nil, place: String = "", _ words: @escaping (Day) -> String) -> Thing {
                Thing(id: row.id, day: day, rings: rings, health: health, once: once, calm: calm, back: back, from: from) { MorningBell.Line(id: row.id, label: words($0), place: place, day: day) }
            }
            switch i.target {
            case .letterStep(let entry, let n, let folder):
                guard let due, let item = LetterBook(store: a.store).all.first(where: { $0.entry.id == entry })?.note.letter.items[n], item.kind != .appointment, folder.map({ !said($0, item.words, due) }) ?? true else { return nil }
                return thing(due, [due.plus(days: -1), due], from: due.plus(days: -1), place: i.fromName) { MorningWords.step(item.words, due, $0) }
            case .billPay(let entry):
                guard let due, let bill = cards[entry] else { return nil }
                let linked = linkedBill(bill)
                return thing(due, [due, due.plus(days: 1)], from: due.plus(days: -3)) { BillBell.words(bill, $0, linked: linked) }
            case .shopReturn(let folder, _):
                guard let due, let f = a.store.folder(folder) else { return nil }
                let o = a.store.shopPage(for: folder).map { OrderSummary.build(folder: f, page: $0, state: FolderState(f.mails, f.entries)) }
                return thing(due, [due], place: o?.shopName ?? "") { MorningWords.returns(o?.firstItemName.isEmpty == false ? o!.firstItemName : f.shown, due, $0) }
            case .shopCarrierAsk(let folder, let act, _):
                let e = a.store.folder(folder)?.entries.first { $0.id == act }, by = e.flatMap { Day($0.due) }, pickup = e?.value == "pickup", thingOf = i.fromName.range(of: ": ").map { String(i.fromName[$0.upperBound...]) } ?? i.fromName
                return thing(by, [pickup ? by ?? today : today], once: true, place: thingOf) { d in by.map { pickup ? MorningWords.step(row.title, $0, d) : row.title } ?? row.title }
            case .subscriptionCancel:
                guard let due else { return nil }
                return thing(due, [due], place: i.folderName) { MorningWords.cancel(row.title, due, $0) }
            case .shopGift:
                guard let due, a.shop.giftEventsRead else { return nil }
                return thing(due, [due.plus(days: -3)], once: true) { _ in row.title }
            // An order that is late or did not come costs nothing more tomorrow.
            case .shopOrderMail: return thing(nil, [], calm: true, place: i.fromName) { _ in row.title }
            case .standingWatch(let watchId, let eventId, _):
                if row.kind == .watchCheckIn {
                    guard let w = a.store.standingWatch(watchId),
                          w.notifyMode != .quiet,
                          !a.watching.allPaused,
                          let checkIn = a.watching.checkIn(for: watchId, today: today, zone: .current),
                          !WatchBell.wasCheckInNotified(checkIn.windowKey, defaults: a.defaults),
                          !WatchBell.saidKeys(today: today, defaults: a.defaults).contains(checkIn.morningKey) else { return nil }
                    return thing(nil, [today], once: true, from: today, place: i.fromName) { _ in row.title }
                }
                guard row.kind == .watchAction,
                      let eventId,
                      let w = a.store.standingWatch(watchId),
                      w.notifyMode != .quiet,
                      let ev = a.store.watchEvent(eventId),
                      ev.notifiedAt == nil else { return nil }
                let due = ev.dueDay.isEmpty ? nil : Day(String(ev.dueDay.prefix(10)))
                let rings: [Day] = due.map { [$0] } ?? [today]
                return thing(due, rings, once: due == nil, from: due?.plus(days: -1) ?? today, place: i.fromName) { _ in row.title }
            default: return nil
            }
        }
    }
    /// What is there at `at` and does not ring: of the folders and of `things`.
    private static func waiting(_ a: AppModel, _ things: [Thing], _ at: Moment, besides: UUID? = nil) -> [MorningCandidate] {
        let own = a.store.folders.filter { $0.state == .kept && $0.id != besides && a.store.shopPage(for: $0.id)?.isShopping != true }.flatMap { f -> [MorningCandidate] in
            let r = a.folders.work.remind(f), shut = a.lock.isEnabled && f.isHealth ? f.shown : ""
            return r.waiting(at).map { n in
                // Two promised days that passed are one wait for one person.
                MorningCandidate(id: "folder:\(f.id.uuidString):\(n.about)", label: r.on(at).words(n), place: MailText.header(f.shown), day: r.ends(n), rings: false, own: true, health: shut, thing: n.kind == .silence ? "folder:\(f.id.uuidString):silence" : "")
            }
        }
        return own + things.filter { t in (t.back.map { $0 <= at } ?? true) && (t.from.map { $0 <= at.day } ?? true) }.map { t in
            let l = t.line(at.day)
            return MorningCandidate(id: t.id, label: l.label, place: l.place, day: l.day, rings: false, health: t.health)
        }
    }
    /// How many things can wait, for the notice of the folder `besides` that comes now.
    static func waiting(_ at: Moment, besides: UUID) -> Int {
        guard let a = current?.app, a.ready else { return 0 }
        let cards = Dictionary(uniqueKeysWithValues: BillBook(store: a.store).all.map { ($0.entry.id, $0.bill) })
        return MorningNotice.plan(waiting(a, things(a, at, cards), at, besides: besides), today: at.day).waits
    }
    static func planned(_ ids: Set<String>) { if let a = current?.app { a.folders.planned(ids); AheadBell.planned(ids, a); ParcelBell.planned(ids, a.parcels) } }
    /// The clock of the folders, which their notices keep.
    static var now: Date { current?.app.folders.now() ?? .now }
    /// Puts right what is shown about bookings. Gives the bookings, which `notices` plans from, so that they are read from the folders once.
    static func stand(_ leave: FolderBell.Leave, now: Date) async -> [Ahead.One] {
        guard let a = current?.app, a.ready else { return [] }
        await a.folders.days.ready()
        // This is called when folders changed.
        Task { await a.countInsights() }
        let moments = AheadBell.filled(a, now) + a.folders.birthdays(now)
        AheadBell.home(a, now)
        // The card on the page says when to leave also without notices.
        a.leave.learn(moments)
        guard leave.may else { return [] }
        let ready = await TicketKept.filled(moments, a, now)
        await AheadBell.stand(a, ready, now: now)
        await ParcelBell.stand(a.parcels, named: leave.named, now: now)
        return ready
    }
    static func did(_ act: String, parcel notice: String) async {
        guard let r = current else { return }
        if let o = await ParcelBell.did(act, notice, r.app.parcels) { r.app.parcels.open = o; r.granted += 1 }
        await PlannedNotices.fit()
    }
    /// A tap on a notice about a booking, a button of it, or its end.
    static func did(_ act: String, booking i: AheadBell.Info, words: String = "") async {
        guard let r = current else { return }
        switch act {
        case UNNotificationDefaultActionIdentifier: if let f = i.folder, r.open(folder: f, at: "booking:\(i.entry)") { r.granted += 1; r.person(i.entry, in: f) }
        case AheadBell.way:
            // First the notice, because Caboose may not run on behind the map.
            await AheadBell.did(act, i, r.app)
            if let o = AheadBell.one(i, r.app) { await r.app.leave.follow(o.folder.flatMap(r.app.store.folder), o.card) }
            if let u = URL(string: i.to) { await UIApplication.shared.open(MapLink.app(u)) }
        case AheadBell.list: if let f = i.pack, r.open(folder: f, at: FolderSpot.pack) { r.granted += 1 }
        case AheadBell.ticket:
            await AheadBell.did(act, i, r.app)
            if let f = i.folder, r.open(folder: f, at: FolderSpot.ticket + i.ticket) { r.granted += 1 }
        default:
            await AheadBell.did(act, i, r.app, words: words)
            await PlannedNotices.fit()
        }
    }
    /// The folders that may say something by themselves.
    static var speaking: Set<UUID>? { current.map { Set($0.app.store.folders.filter { !$0.told.off }.map(\.id)) } }
    /// Answers the question of a notice. False when nobody waits for it any more, such as after iOS has ended the app.
    static func answer(_ approval: UUID, _ yes: Bool) -> Bool {
        guard let r = current, let c = r.chats.first(where: { $0.approval?.id == approval }) else { return false }
        c.resolve(yes ? .once : .no)
        return true
    }
    /// The chat that a notice is about, while it is there.
    static func holds(_ chat: String) -> UUID? { current?.app.store.chat(chat)?.id }
    /// Nil before setup.
    static var timetable: Timetable? { current.flatMap { $0.app.ready ? $0.timetable : nil } }
    static var backups: Backups? { current?.app.backups }
    static var mem: MemSync? { current?.app.mem.sync }
    static var shop: ShopDesk? { current?.app.shop }
    static var watching: WatchDesk? { current?.app.watching }
    static var waiting: ShopWait? { current?.app.shop.waiting }
    /// The page about backups, opened from the notice about them.
    var tellsBackups = false
    /// A place alert has rung.
    static func arrived() { if let a = current?.app { Task { await a.near.look() } } }
    /// An answer is on its way that somebody can be told about.
    var answers: Bool { app.research.works || live != nil || chats.contains { $0.busy || $0.talking != nil } }
    func grant(_ w: Wish) throws {
        if w == .yourTurn { live?.end(); live = nil; path = [.timetable]; granted += 1; return }
        if w == .live, live != nil || now?.talking != nil { return }
        if w == .last, let last = app.store.newest(but: deleted) { live?.end(); live = nil; if now?.chat != last { open(last) }; granted += 1; return }
        if w != .live { live?.end(); live = nil }
        let c = ChatModel(app, store: w == .temporary ? try Store.temporary() : nil)
        if w == .live, !app.caps.live {
            // The widget and Control Center show no fault of an action, so the app says it too.
            c.hint = String(localized: IntentFault.noLive.localizedStringResource); path = [.chat(c)]; granted += 1
            throw IntentFault.noLive
        }
        c.startsLive = w == .live; c.liveOrigin = w == .live ? .chats : .chat; c.startsTyping = w == .new || w == .last
        // What is typed and not sent stays.
        if w == .new {
            if let now, now.empty, !now.temporary { c.continues(now); c.openDraft(keepCurrent: true) }
            else { c.openDraft() }
        }
        path = [.chat(c)]; granted += 1
        if case .ask(let q) = w { c.draft = q; c.send() }
    }

    /// Puts what was shared into the message box of a new chat, or of the one that has not started. It is not sent.
    func receive(_ inbox: Inbox? = .shared()) {
        guard app.ready, let parcel = inbox?.take() else { return }
        if parcel.mode == "summarise" || parcel.mode == "draft" {
            let c = ChatModel(app)
            let ask = parcel.mode == "summarise" ? "Summarise this chat:\n\n" : "Draft a reply to this message. Keep it short and plain. Do not repeat any code.\n\n"
            c.draft = ask + parcel.text
            path = [.chat(c)]; granted += 1
            c.send()
            return
        }
        var c: ChatModel
        if let now, now.empty, !now.temporary { c = now }
        else { c = ChatModel(app); c.openDraft() }
        if !Paste.long(parcel.text) || !c.paste(parcel.text) { c.draft = Inbox.join(c.draft, parcel.text) }
        if !parcel.pictures.isEmpty {
            if app.caps.vision { c.attach(photos: parcel.pictures) } else { c.hint = "Your chat model cannot read pictures, so \(parcel.pictures.count == 1 ? "the picture was" : "the pictures were") left out." }
        }
        if parcel.files.isEmpty, let link = Optional(ShopLinks.one(parcel.text)), !link.isEmpty { c.sharedLink = link }
        // The phone reads the words of a paper itself, so its card needs no model that sees.
        c.shared = parcel.text.isEmpty && parcel.files.allSatisfy { FileReader.kind($0) == .pdf } ? parcel.pictures : nil
        // The files go when they were read, so their bytes are taken first.
        let pdfs = parcel.files.filter { FileReader.kind($0) == .pdf }.compactMap { f in (try? Data(contentsOf: f)).map { (name: f.lastPathComponent, data: $0) } }
        if !parcel.files.isEmpty { c.attach(parcel.files, mine: true) }
        if !parcel.pictures.isEmpty || !pdfs.isEmpty { c.look(for: parcel.pictures, pdfs: pdfs) }
        c.mode = .text
        if now != c { path = [.chat(c)] }
        granted += 1
    }

    /// Also when a document was read without its chat.
    func left(_ c: ChatModel, openingAnother: Bool = false) {
        app.warm.left(c.id)
        c.removal.finish()
        if c.temporary {
            if c.empty || openingAnother {
                if temporary === c { temporary = nil }
                c.close()
                if path.isEmpty { lastLeft = nil }
            } else {
                temporary = c
                if path.isEmpty { markReturned(.temporary) }
            }
        } else {
            c.store.drafts.flush()
            if c.busy && c.work?.isCancelled != true || c.readsPeople > 0 || c.files.reading != nil { hold(c) }
            if path.isEmpty {
                markReturned(c.chat.map { .chat($0.id) })
            }
        }
    }
    func readingDraft(exchange: UUID? = nil, secret: Int = 0) -> ChatModel? {
        if let under { return under.readingDraft(exchange: exchange, secret: secret) }
        return running.first {
            $0.chat == nil && $0.exchange == exchange && $0.secret == secret && !$0.temporary && $0.run == nil && $0.files.reading != nil
        }
    }
    func new() {
        if let live = readingDraft() {
            if live.draftSlot == nil, !live.hasUnsentDraft { live.openDraft() }
            path = [.chat(live)]
            return
        }
        let c = ChatModel(app)
        c.openDraft()
        path = [.chat(c)]
    }
    /// After a start the app comes back to the chat that still has something to send.
    func start() { if let c = app.store.waits()?.chat { open(c) } else { new() } }
    /// The one that still answers or reads for Your people, or a new one.
    func model(_ chat: Chat) -> ChatModel {
        if let under { return under.model(chat) }
        if let live = running.first(where: { $0.chat?.id == chat.id && ($0.busy || $0.readsPeople > 0 || $0.files.reading != nil) }) {
            if live.draftSlot == nil, live.run == nil, !live.hasUnsentDraft { live.openDraft() }
            return live
        }
        let c = ChatModel(app, chat: chat)
        c.openDraft()
        return c
    }
    /// At the opening, when the server answers: reads once more what was not read to its end for Your people, because the app was killed or nobody
    /// answered.
    func readPeople() {
        let l = PeopleWaits(defaults: app.defaults).all
        guard !l.isEmpty, !readingPeople, app.ready else { return }
        readingPeople = true
        Task {
            defer { readingPeople = false }
            for one in l {
                guard let chat = app.store.chat(one.chat.uuidString) else { PeopleWaits(defaults: app.defaults).drop(one.message); continue }
                let c = chats.first { $0.chat?.id == chat.id } ?? model(chat)
                // It is being read at this moment.
                if c.peopleReads[one.message] != nil { continue }
                if !chats.contains(c) { running.append(c) }
                await c.readAgain(one)
            }
        }
    }
    /// The way back leads to where it was opened from.
    func open(_ chat: Chat, at place: UUID? = nil) {
        let c = model(chat)
        c.place = place
        open(c)
    }
    func open(_ c: ChatModel) {
        if c.draftSlot == nil, !c.temporary, c.run == nil {
            let hasUnsent = c.hasUnsentDraft
            if c.chat != nil || hasUnsent { c.openDraft(keepCurrent: hasUnsent) }
        }
        path = path.filter { if case .chat = $0 { false } else { true } } + [.chat(c)]
        timetable.opened(c)
    }
    /// The chat that a file came from, at its place.
    func open(_ f: Filed) { if let c = f.chat { open(c, at: f.place) } }

    /// The chat with the card of a letter, at the card. False when it is gone.
    func open(letter id: UUID) -> Bool {
        guard let c = try? app.store.context.fetch(FetchDescriptor<Entry>(predicate: #Predicate { $0.id == id })).first?.chat, c != deleted else { return false }
        open(c, at: id)
        return true
    }
    /// The page of a folder, at what a notice was `about`. The mailboxes are asked first, so that nothing is offered that an answer has ended.
    func open(folder id: UUID, at about: String?) -> Bool {
        guard app.folders.folder(id) != nil else { return false }
        app.folders.look(id, asked: true)
        spot = about.map { FolderSpot(folder: id, about: $0) }
        if path.last != .folder(id) { path = path.filter { $0 != .folder(id) } + [.folder(id)] }
        if case .bill(let step) = spot?.part { let page = Page.bill(BillPlace(folder: id, step: step)); spot = nil; path = path.filter { $0 != page } + [page] }
        if spot?.part == .pack { spot = nil; path = path.filter { $0 != .pack(id) } + [.pack(id)] }
        return true
    }
    /// The page of the person whom the entry is about, over Your people.
    func person(_ entry: Int, in folder: UUID) {
        if let f = app.store.folder(folder), f.isPeople, let p = People.Book(f.entries, today: Day(.now, .current)).of(entry) { path.append(.people(PeoplePlace(folder: folder, what: .person(p.id)))) }
    }
    /// Where the page of a folder goes to, once.
    var spot: FolderSpot?
    /// The page of the watch that a drop belongs to, over Your shopping. False when it is gone.
    func open(deal id: UUID) -> Bool {
        guard let watch = app.store.shopDeal(id).flatMap({ app.store.shopWatch($0.watchId) })?.groupId, app.store.priceWatch(watch) != nil, let shopping = app.store.shoppingFolder()?.0, open(folder: shopping.id, at: nil) else { return false }
        path = path.filter { $0 != .watch(watch) } + [.watch(watch)]
        return true
    }
    /// False when there is no such chat any more.
    func open(ref: String) -> Bool {
        guard let c = app.store.chat(ref), c != deleted else { return false }
        let live = c.folder.flatMap { app.store.folder($0) }.map { $0.state != .removed } ?? false
        switch Self.route(folder: c.folder, live: live, chat: c.id) {
        case .folder(let f, let question):
            if exchange?.chat?.id == question { return true }
            asking(f, secret: c.person).pending = question
            let page: [Page] = [.folder(f)] + (c.person == 0 ? [] : [.people(PeoplePlace(folder: f, what: .person(c.person))), .people(PeoplePlace(folder: f, what: .secret(c.person)))])
            if path.last != page.last { path = page }
        case .chat:
            if now?.chat?.id != c.id { open(c) }
        }
        return true
    }

    /// Where a notice of a chat leads. A question asked from a folder page opens in the sheet of its page, while the folder is there.
    enum Route: Equatable { case folder(UUID, question: UUID), chat }
    nonisolated static func route(folder: UUID?, live: Bool, chat: UUID) -> Route {
        guard let folder, live else { return .chat }
        return .folder(folder, question: chat)
    }

    /// Turns a chat that has not started into a temporary one, or back. What is typed stays.
    func setTemporary(_ on: Bool) {
        guard let now, now.empty, now.temporary != on else { return }
        let next = ChatModel(app, store: on ? try? Store.temporary() : nil)
        if on {
            next.continues(now)
            now.clearDraft()
        } else {
            next.openDraft()
            next.merge(now)
        }
        path = [.chat(next)]
    }

    /// Puts a backup in the place of the chats. No answer may be on its way into one of them.
    func restore(_ file: URL, pass: String) async throws -> BackupReport {
        let busy = ToolFault(app.research.works ? "Research is still being done. Wait for it or cancel it first." : "An answer is still being written. Wait for it or stop it first.")
        if answers { throw busy }
        let report = try await BackupRestore.run(app, file, pass: pass) {
            if answers { throw busy }
            if app.backups.packs { throw ToolFault("A backup is being made. Wait for it or cancel it first.") }
            removal.finish(); now?.removal.finish()
            dropTemporary()
            path = []
            if let e = exchange { e.detachDraft(); exchange = nil }
            for c in running { c.detachDraft() }
            running.removeAll { !$0.busy && $0.readsPeople == 0 }
        }
        // Its plan sets the reminders of the bills and letters again, in the room that iOS keeps. The restore does not wait for iOS to take them.
        timetable.restored()
        if app.ready { new() }
        return report
    }

    /// Takes the chat out of sight at once and out of the store when the time for Undo is over.
    func delete(_ chat: Chat) {
        running.filter { $0.chat?.id == chat.id }.forEach { $0.stop() }
        if lastLeft == .chat(chat.id) { lastLeft = nil }
        app.research.drop(chat.entries)
        removal.start(.chat(chat))
    }
}

@main enum Launch {
    static func main() {
        #if DEBUG
        if Debug.hostsTests { return TestHost.main() }
        if let kept = Debug.keptNotices { Notices.center = KeptNotices(kept) }
        #endif
        CabooseApp.main()
    }
}

#if DEBUG
/// The app around the unit tests. It reads no setting and starts no work, so that it calls no server that was set up before while they run.
private struct TestHost: App {
    /// The tests plan background work too. Their notices stay in memory, since the service of iOS can stall for minutes on a simulator.
    init() { Notices.center = KeptNotices(); CabooseApp.wakes() }
    var body: some Scene { WindowGroup { Color.clear } }
}
#endif

struct CabooseApp: App {
    /// iOS keeps the keys of an app that was deleted, so the first start after a new install clears them. A computer can be connected before
    /// there are settings. Its file goes with the app, so where it is, the keys are those of now.
    static func clearOldKeys(_ defaults: UserDefaults, _ computers: ComputerStore, clear: () -> Void) {
        if defaults.object(forKey: "settings") == nil, !computers.written { clear() }
    }

    @State private var app: AppModel
    @State private var router: Router
    @State private var meanings: MeaningWatch
    @Environment(\.scenePhase) private var phase

    init() {
        // Before the first unlock the settings read as empty, and nobody may save them like that. iOS starts Caboose again when it is opened.
        if Store.shut { RunWake.ask(.now + BackupPlan.hour); BackupPhone.ask(.now + BackupPlan.hour); exit(0) }
        TempChatResidue.onLaunch(); BackupFolder.clear(); Keyboard.watch()
        Self.clearOldKeys(.standard, .shared) { Keychain.clear() }
        AppChrome.solidBars()
        #if DEBUG
        if Debug.fresh { Debug.reset() }
        #endif
        // Without its store the app has nowhere to keep a chat, so it starts with one that is not saved and not at all only when that fails too.
        guard let store = (try? Store.saved()) ?? (try? Store.temporary()) else { fatalError("No storage") }
        store.keepHalves(); store.keepRuns(); store.sweepFolders(); store.sweepDrafts()
        Keychain.reopen()
        UNUserNotificationCenter.current().delegate = Bell.shared; Bell.prepare()
        let app = AppModel(store: store)
        app.watching.installNoticeHandler()
        app.hearing()
        LiveSign.clear()
        ComputerCatchUp.start()
        _app = State(initialValue: app)
        let router = Router(app)
        router.takeWishes()
        #if DEBUG
        DebugLook.hear(app)
        #if targetEnvironment(simulator)
        DebugCalendar.empty()
        #endif
        Debug.runClock(app.folders)
        Debug.seed(app, router: router)
        if Debug.connSeed != nil {
            Debug.seedConnections(app: app, router: router)
        }
        if Debug.researchSeed != nil {
            Debug.seedResearch(app: app, router: router)
        }
        if Debug.mailAddSeed != nil {
            Debug.seedMailAdd(app: app, router: router)
        }
        if Debug.calendarSeed != nil {
            Debug.seedCalendars(app: app, router: router)
        }
        if Debug.selfHelpSeed != nil {
            Debug.seedSelfHelp(app, router: router)
        }
        if Debug.slashSeed != nil {
            Debug.seedSlash(app, router: router)
        }
        if Debug.contactsSeed != nil {
            Debug.seedContacts(app, router: router)
        }
        if Debug.changeSeed != nil { Debug.seedChange(app, router: router) }
        if Debug.probeSeed != nil {
            Debug.seedProbe(app: app, router: router)
        }
        if Debug.cutStepSeed { Debug.seedCutStep(app: app, router: router) }
        if Debug.runTimesSeed != nil {
            Debug.seedRunTimes(app: app, router: router)
        }
        if Debug.messagesSeed != nil {
            Debug.seedMessages(app, router: router)
        }
        if Debug.searchSeed != nil {
            Debug.seedSearch(app, router: router)
        }
        if Debug.pagesSeed != nil {
            Debug.seedPages(app, router: router)
        }
        if Debug.partsSeed != nil {
            Debug.seedParts(app, router: router)
        }
        if Debug.orderSeed != nil {
            Debug.seedOrder(app, router: router)
        }
        if Debug.peopleSeed != nil { Debug.seedPeople(app, router: router) }
        if Debug.billSeed != nil {
            Debug.seedBill(app, router: router)
        }
        if Debug.formSeed != nil {
            Debug.seedForm(app, router: router)
        }
        if ShopDebug.seed != nil {
            ShopDebug.apply(app, router: router)
        }
        ParcelDebug.apply(app, router: router)
        if Debug.browserSeed != nil {
            Debug.seedBrowser(app, router: router)
        }
        if Debug.shellSeed != nil {
            Debug.seedShell(app, router: router)
        }
        if let had = Debug.newsHad { app.settings.newsSeen = had; app.keep(.init(last: app.ran.last, before: had)) }
        if Debug.navSeed == "chats" {
            Debug.seedNav(app, router: router)
        }
        if Debug.foldersSeed != nil {
            Debug.seedFolders(app, router: router)
        }
        if Debug.tripSeeds.contains(Debug.navSeed ?? "") {
            Debug.seedTrip(app, router: router)
        }
        if let known = Debug.places { app.position.isPlace = { known.contains($0) } }
        if let dir = Debug.pictureLookDir { Task { await Debug.measurePictureLook(app, dir) } }
        if Debug.healthSeed != nil {
            Debug.seedHealth(app, router: router)
        }
        if Debug.tidySeed != nil {
            Debug.seedTidy(app, router: router)
        }
        if Debug.privateSeed != nil {
            Debug.seedPrivate(app, router: router)
        }
        if Debug.cardsSeed != nil {
            Debug.seedCards(app, router: router)
        }
        if Debug.lookupSeed != nil {
            Debug.seedLookup(app, router: router)
        }
        if Debug.workSeed != nil {
            Debug.seedWork(app, router: router)
        }
        if Debug.pictureSeed != nil {
            Debug.seedPictures(app, router: router)
        }
        if Debug.travelTimes { app.leave.live = true }
        #else
        app.leave.live = true
        #endif
        _router = State(initialValue: router)
        Self.wakes()
        app.shop.waiting.schedule()
        app.backups.plan()
        app.folders.watch()
        _meanings = State(initialValue: MeaningWatch(app))
    }
    /// What iOS may start the app for. It takes them at launch only, and a plan for one that was not taken ends the app.
    static func wakes() {
        RunWake.register { Router.timetable }
        RunWake.take([BackupPhone.weekly]) { Router.backups }
        RunWake.take([MemSync.wake]) { Router.mem }
        RunWake.take([ShopCheck.wakeId]) { Router.shop }
        RunWake.take([WatchCheck.wakeId]) { Router.watching }
        RunWake.take([ShopWait.wakeId]) { Router.waiting }
    }

    var body: some Scene {
        WindowGroup {
            RootView().environment(app).environment(router).modelContainer(app.store.container)
                .tint(Ink.redText)
                .onChange(of: phase) { _, now in
                    if now == .inactive {
                        let grace = OSAllocatedUnfairLock<UIBackgroundTaskIdentifier>(initialState: .invalid)
                        let finish: @Sendable () -> Void = {
                            let id = grace.withLock { let v = $0; $0 = .invalid; return v }
                            if id != .invalid { Task { @MainActor in UIApplication.shared.endBackgroundTask(id) } }
                        }
                        let id = UIApplication.shared.beginBackgroundTask(expirationHandler: finish)
                        grace.withLock { $0 = id }
                        app.store.drafts.flush(after: finish)
                    } else if now == .background {
                        app.store.drafts.flush(waitUpTo: .seconds(2))
                        meanings.leave()
                    }
                }
                .preferredColorScheme(app.settings.look == .system ? nil : app.settings.look == .dark ? .dark : .light)
                .onChange(of: app.settings.look) { _, look in OpenSheets.take(look) }
        }
        .backgroundTask(.urlSession(DriveSend.name)) { await Router.backups?.sent() }
    }
}

/// `preferredColorScheme` gives a sheet the look of the moment it opens, and the sheet keeps that one. Settings is a sheet itself, so without
/// this it stayed light under the person who picked Dark in it.
enum OpenSheets {
    static func style(_ look: Settings.Look) -> UIUserInterfaceStyle { switch look { case .system: .unspecified; case .light: .light; case .dark: .dark } }
    static func take(_ look: Settings.Look) {
        let style = style(look)
        for case let scene as UIWindowScene in UIApplication.shared.connectedScenes {
            for window in scene.windows {
                var sheet = window.rootViewController?.presentedViewController
                while let open = sheet { open.overrideUserInterfaceStyle = style; sheet = open.presentedViewController }
            }
        }
    }
}

struct RootView: View {
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.scenePhase) private var phase
    @State private var consent = CalendarConsent.shared
    @State private var contactsConsent = ContactsConsent.shared
    /// A mailbox was half added when iOS closed Caboose, most often while the person made its password in Safari.
    @State private var mailDraft = false
    private var screenUnderLock: Bool {
        guard app.lock.isEnabled else { return false }
        if app.lock.showing { return true }
        switch router.path.last {
        case .folder(let id): return app.store.folder(id)?.isHealth == true
        case .health(let p): return app.store.folder(p.folder)?.isHealth == true
        case .standingWatch(let id): return app.watching.watch(id).map { app.watching.healthLocked($0) } == true
        case .mail(let p): return app.store.folder(p.folder)?.isHealth == true
        case .chat(let c): return app.lock.healthFolder(for: c.chat?.id, about: c.about, person: c.secret, store: app.store, links: app.links) != nil
        case .form(let p): return app.lock.healthFolder(for: p.chat.chat?.id, about: p.chat.about, person: p.chat.secret, store: app.store, links: app.links) != nil
        default: return false
        }
    }
    private var screenHasTemporary: Bool {
        if router.live?.chat.temporary == true || router.exchange?.temporary == true { return true }
        switch router.path.last {
        case .chat(let c): return c.temporary
        case .form(let p): return p.chat.temporary
        default: return false
        }
    }
    var body: some View {
        @Bindable var router = router
        Group {
            if app.ready, !app.greeting {
                NavigationStack(path: $router.path) {
                    ChatsView().navigationDestination(for: Router.Page.self) { Router.pageView($0, router: router) }
                }
                .onAppear {
                    #if DEBUG
                    let seededScreen = Debug.seedScreen != nil || Debug.cutStepSeed || Debug.mailAddSeed != nil || Debug.selfHelpSeed != nil || Debug.slashSeed != nil || Debug.contactsSeed != nil || Debug.probeSeed != nil || Debug.messagesSeed != nil || Debug.searchSeed != nil || Debug.calendarSeed != nil || Debug.pagesSeed != nil || Debug.partsSeed != nil || Debug.browserSeed != nil || Debug.orderSeed != nil || Debug.navSeed != nil || Debug.foldersSeed != nil || Debug.shellSeed != nil || ShopDebug.seed != nil || ParcelDebug.seed != nil || Debug.healthSeed != nil || Debug.tidySeed != nil || Debug.lookupSeed != nil || Debug.pictureSeed != nil || Debug.formSeed != nil
                    #else
                    let seededScreen = false
                    #endif
                    if router.path.isEmpty, !seededScreen { router.start() }
                    if !seededScreen, MailDraft.load(app) != nil { mailDraft = true }
                    router.receive()
                }
            } else { SetupView() }
        }
        .task {
            #if DEBUG
            if Debug.researchSeed == nil && Debug.connSeed == nil && Debug.mailAddSeed == nil && Debug.selfHelpSeed == nil && Debug.slashSeed == nil && Debug.contactsSeed == nil && Debug.probeSeed == nil && Debug.messagesSeed == nil && Debug.searchSeed == nil && Debug.calendarSeed == nil && (Debug.pagesSeed == nil || Debug.pagesSeed == "again") && Debug.partsSeed == nil && Debug.browserSeed == nil && Debug.orderSeed == nil && ShopDebug.seed == nil && Debug.healthSeed == nil && Debug.navSeed != "chats" && !Debug.tripSeeds.contains(Debug.navSeed ?? "") && Debug.foldersSeed == nil && Debug.shellSeed == nil && Debug.lookupSeed == nil && Debug.pictureSeed == nil && Debug.formSeed == nil {
                if let look = ProcessInfo.processInfo.environment["CABOOSE_SEED_THEME"]?.lowercased(), let l = Settings.Look(rawValue: look) {
                    app.settings.look = l
                }
                if !app.ready { await Debug.connect(app); Debug.search(app) }
                Debug.shutKeys(app)
                Debug.seed(app, router: router)
                if Debug.seedScreen == nil { await app.refresh() }
                if Debug.navSeed == "live" { try? router.grant(.live) }
                Debug.ask()
            }
            #else
            await app.refresh()
            #endif
            await app.store.cleanSteps()
            await app.shop.refreshGiftEvents()
            await router.askNoticesIfDue()
            await app.shop.waiting.resume()
        }
        .onChange(of: router.place, initial: true) { LastPages.at(router.place) }
        .modifier(NetworkWatch())
        .modifier(SignOutUnsure())
        .modifier(BrowserPanelHost())
        .task { app.tidyPlans(); app.store.settleWatches(); app.shop.settleGifts(); app.shop.resumeWatches(); await app.chatGpt.sweep() }
        .task {
            #if DEBUG
            if Debug.staged { return }
            #endif
            await app.mail.recheck(app.mail.all)
        }
        .modifier(CoverOverLock(under: app.ready && !app.greeting && screenUnderLock, look: app.settings.look, lock: app.lock))
        .modifier(CoverOverTemporary(active: app.ready && !app.greeting && screenHasTemporary, suppressed: app.ready && !app.greeting && screenUnderLock, look: app.settings.look))
        .sheet(isPresented: $router.tellsBackups) { NavigationStack { BackupView().toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done", systemImage: "checkmark") { router.tellsBackups = false }.tint(Ink.button) } } } }
        .sheet(isPresented: Binding(get: { app.shop.showGiftCalendars }, set: { if !$0 { app.shop.showGiftCalendars = false } })) { GiftCalendarSheet() }
        .onChange(of: app.settings.shopGifts) { _, _ in
            Task {
                await app.shop.refreshGiftEvents()
                router.actions.bump()
                router.actions.sync(board: router.actionsBoard())
            }
        }
        .onChange(of: app.settings.giftCalendars) { _, _ in
            Task {
                await app.shop.refreshGiftEvents()
                router.actions.bump()
                router.actions.sync(board: router.actionsBoard())
            }
        }
        .fullScreenCover(item: $router.live) { LiveView(live: $0) }
        .sheet(item: Binding(get: { app.parcels.open }, set: { app.parcels.open = $0 })) { ParcelPage(at: $0) }
        .sheet(isPresented: $mailDraft) { AddMailView() }
        .sheet(item: $router.signingIn) { AddMailView(old: $0) }
        .alert("Read your calendar?", isPresented: Binding(get: { consent.asking }, set: { if !$0 { consent.answer(false) } })) {
            Button("Not now", role: .cancel) { consent.answer(false) }
            Button("Allow") { consent.answer(true) }
        } message: { Text(PermissionTiming.calendar) }
        .alert("Read your contacts?", isPresented: Binding(get: { contactsConsent.asking }, set: { if !$0 { contactsConsent.answer(false) } })) {
            Button("Not now", role: .cancel) { contactsConsent.answer(false) }
            Button("Allow") { contactsConsent.answer(true) }
        } message: { Text(PermissionTiming.contacts) }
        #if DEBUG
        .onChange(of: phase, initial: true) { _, now in
            guard let lines = ComputerBuild.real else { return }
            switch now { case .active: lines.front(); case .background: lines.away(); default: lines.covered() }
        }
        #endif
        .onChange(of: app.link) { if app.link == .ok { router.readPeople(); app.shop.waiting.kick(); app.shop.resumeWatches(); Task { await router.timetable.wake(); await app.backups.wake() }; app.folders.wake(back: true) } }
        .onChange(of: app.research.up) { if app.research.up { app.research.wake() } }
        .onChange(of: app.mail.all.filter { !app.mail.works($0) }.map(\.id)) { app.folders.wake() }
        .onChange(of: ComputerShelf.shared.computers.map { _ in ComputerAsServer.names(ComputerShelf.shared.liveComputers) }) { app.settleComputers() }
        .onChange(of: phase) { _, now in
            if now == .active { router.receive(); Bell.clear(); Task { await app.phone.look(); await app.near.look(); await router.askNoticesIfDue(); await app.shop.waiting.resume() } }
            if now == .active { app.reopen(); app.shop.waiting.kick(); app.shop.resumeWatches() }
            if now == .active, !seededPages { Task { _ = await app.watching.checkDue(background: false) } }
            if now == .background { app.shop.waiting.schedule() }
            if now == .active { if let c = router.now { router.timetable.opened(c) }; Task { await router.timetable.wake(); await router.askNoticesIfDue() } }
            if now == .active, app.link == .ok { router.readPeople() }
            if now == .active, app.research.up { app.research.wake() }
            if now == .active, ComputerSwitch.on { ComputerShelf.shared.load(); Task { await ComputerShelf.shared.wake() } }
            if now == .active { app.settleComputers() }
            if now == .active { Task { await app.backups.wake() }; app.mem.wake(); Task { await app.folders.pass(); app.folders.wake(); router.timetable.plan(); await router.askNoticesIfDue() } }
            #if DEBUG
            let seededPages = Debug.pagesSeed != nil || Debug.partsSeed != nil || Debug.browserSeed != nil || Debug.orderSeed != nil || ShopDebug.seed != nil || Debug.healthSeed != nil || Debug.navSeed == "chats" || Debug.tripSeeds.contains(Debug.navSeed ?? "") || Debug.shellSeed != nil
            #else
            let seededPages = false
            #endif
            if now == .active, app.link != .unknown, !seededPages { Task { await app.refresh(quiet: true) } }
            if now == .background {
                router.removal.finish(); router.now?.removal.finish(); app.lock.noteBackground()
                TempChatResidue.onBackground(activeTempStoreIds: router.activeTemporaryStoreIds, hasTemporaryChat: screenHasTemporary || router.temporary != nil || !router.activeTemporaryStoreIds.isEmpty)
            }
            if now == .background, router.answers, NoticeTiming.offer(leftDuringAnswer: true, alreadyAnswered: false) { app.noticeOffer = true }
        }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.willTerminateNotification)) { _ in
            TempChatResidue.onTerminate()
        }
    }
}
