import SwiftData
import SwiftUI

struct YourTurnUndo: Identifiable {
    let id = UUID()
    let message: String
    let undo: () -> Void
}

/// Renders either the full grouped Your turn sections (Timetable) or a compact top-3 preview (Chats).
struct YourTurnSection: View {
    let list: DayList.Board, board: ActionBoard, now: Date
    var limit: Int? = nil
    let onUndo: (String, @escaping () -> Void) -> Void
    var onBanner: (String) -> Void = { _ in }

    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.openURL) private var openURL
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.scenePhase) private var phase
    @State private var reply: ReplyTarget?
    @State private var cancelSub: ReplyTarget?
    @State private var all = false
    @State private var timing: TimeOf?
    private struct TimeOf: Identifiable { let folder: Folder, of: MissingTimeOf; var id: Int { of.id } }
    private struct ReplyTarget: Identifiable { let id = UUID(), folder: UUID, entry: Int }

    var body: some View {
        Group {
            if let limit { short(limit) } else { whole }
        }
        .sheetUnderLock(item: $reply, covered: { app.store.folder($0.folder)?.isHealth == true }) { t in
            if let f = app.store.folder(t.folder), let e = f.entries.first(where: { $0.id == t.entry }) {
                FolderReplySheet(folder: f, entry: e) { msg in onUndo(msg, {}) }
            }
        }
        .sheet(item: $cancelSub) { t in
            if let f = app.store.folder(t.folder) { CancelSubSheet(folder: f, stepId: t.entry) { msg in onUndo(msg, {}) } }
        }
    }

    /// The list as it may be seen now, when it would show `items`. In the background as well: the picture for the app switcher is taken then.
    private func seen(_ items: [DayList.Item]) -> DayList.Board { app.hides(items.contains(where: DayList.covered), away: phase == .background) ? DayList.shut(list) : list }

    /// The first ones of today on Chats.
    @ViewBuilder private func short(_ limit: Int) -> some View {
        let list = seen(DayList.near(list, most: limit)), near = DayList.near(list, most: limit), head = DayList.head(list, near)
        if !near.isEmpty {
            let counts = ActionRules.turnCounts(board, limit: limit)
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .firstTextBaseline) {
                    Text(head).voice(.title).fixedSize(horizontal: true, vertical: false).accessibilityAddTraits(.isHeader)
                    Spacer(minLength: 12)
                    if let headerText = counts.headerText {
                        Text(headerText).voice(.smallStrong, counts.overdue > 0 ? Ink.redText : Ink.amberText).fixedSize(horizontal: true, vertical: false)
                    }
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(head).voice(.title).accessibilityAddTraits(.isHeader)
                    if !typeSize.isAccessibilitySize, let headerText = counts.headerText {
                        Text(headerText).voice(.smallStrong, counts.overdue > 0 ? Ink.redText : Ink.amberText).fixedSize(horizontal: false, vertical: true)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.top, 6)
            .plainRow()
            .listRowSeparator(.hidden)
            items(near, grouped: false)
            // At the largest text the count comes after them, so that the button of the card is on the screen.
            if typeSize.isAccessibilitySize, let headerText = counts.headerText {
                Text(headerText).voice(.smallStrong, counts.overdue > 0 ? Ink.redText : Ink.amberText).fixedSize(horizontal: false, vertical: true).plainRow().listRowSeparator(.hidden)
            }
            if list.items.count > near.count {
                NavigationLink(value: Router.Page.timetable) {
                    Text("See all").voice(.smallStrong, Ink.redText).frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 8)
                }
                .plainRow()
                .listRowSeparator(.hidden)
            }
        }
    }

    /// The one list by day on the Timetable.
    @ViewBuilder private var whole: some View {
        let list = seen(list.items)
        if list.quiet {
            VStack(alignment: .leading, spacing: 6) {
                Text("Nothing for you now.").voice(.strong)
                if list.sections.isEmpty { Text("Bookings, days from your folders, letters and reminders, and what waits for your OK or your answer, come here.").voice(.small, Ink.soft) }
            }
            .padding(.top, 8).plainRow().listRowSeparator(.hidden)
        }
        items(list.of(.wrong))
        let today = list.of(.now, .today), past = list.of(.earlier).flatMap { i in ([i.one].compactMap(\.self) + i.then) }
        if !today.isEmpty { heading(.today); items(today) }
        if !past.isEmpty {
            EarlierToday(cards: past.map { o in var c = o.card; c.title = DayList.title(o); return c }) { c in if let o = past.first(where: { $0.card.entryId == c.entryId && $0.card.role == c.role }) { close(o) } }
                .padding(.top, 14).plainRow().listRowSeparator(.hidden)
        }
        let ok = list.of(.ok), late = list.of(.overdue), tomorrow = list.of(.tomorrow), later = list.of(.later)
        if !ok.isEmpty { heading(.ok); items(ok) }
        if !late.isEmpty { heading(.overdue); items(late) }
        if !tomorrow.isEmpty { heading(.tomorrow); items(tomorrow) }
        if !later.isEmpty {
            Button { all.toggle() } label: {
                HStack(spacing: 10) {
                    VStack(alignment: .leading, spacing: 4) {
                        Stencil("Later", Ink.soft)
                        Text(DayList.later(later, now, .current)).voice(.body).fixedSize(horizontal: false, vertical: true)
                    }.frame(maxWidth: .infinity, alignment: .leading)
                    Image(systemName: all ? "chevron.up" : "chevron.down").foregroundStyle(Ink.soft).accessibilityHidden(true)
                }.frame(minHeight: 48).contentShape(.rect)
            }
            .buttonStyle(.plain).padding(.top, 14).accessibilityLabel("Later, \(DayList.later(later, now, .current))").accessibilityValue(all ? "Open" : "Closed").plainRow()
            if all {
                items(later.filter { $0.row == nil || $0.row?.group == .later }, dated: true)
                ForEach([ActionGroup.noday, .look], id: \.self) { g in
                    let l = later.filter { $0.row?.group == g }
                    if !l.isEmpty { heading(g); items(l) }
                }
            }
        }
    }

    private func heading(_ g: ActionGroup) -> some View {
        Stencil(g.title, sectionColor(g)).padding(.top, 14).accessibilityAddTraits(.isHeader).plainRow().listRowSeparator(.hidden)
    }

    private func items(_ l: [DayList.Item], grouped: Bool = true, dated: Bool = false) -> some View {
        ForEach(l) { i in
            if !i.shut.isEmpty { ShutRow(item: i) { Task { _ = await app.lock.unlock() } }.plainRow() } else if i.id == list.hero, let row = i.row, case .pickup(let id, _, _) = row.input.target, let p = app.parcels.one(id) {
                ParcelCard(parcel: p, moment: app.parcels.now, region: app.parcels.region, onOpen: { open(row) }, onCode: { app.parcels.open = .init(id: id, code: true) }, onPicked: { sayParcel(row, Parcel.picked) }).padding(.vertical, 4).plainRow().listRowSeparator(.hidden)
            } else if let row = i.row { rowView(row, grouped: grouped).plainRow() } else if let o = i.one {
                if o.card.cancelled || i.id == list.hero, !o.hidden, let f = o.folder.flatMap({ app.store.folder($0) }) {
                    NextMomentCardView(folder: f, card: o.card, state: FolderState([], []), onClose: closing(o), next: true, ask: { ask(f, $0) }, time: o.folder == nil ? nil : { t in timing = TimeOf(folder: f, of: t) },
                                       brief: .init(now: now, today: Day(now, .current), leave: o.plan.map { Leave.leave($0, .current) } ?? "", onOpen: { openBooking(o) }, onTicket: { t in if let id = o.folder { _ = router.open(folder: id, at: FolderSpot.ticket + t) } }))
                        // On the card and not on the section, whose rows would each open it.
                        .sheetUnderLock(item: $timing) { t in TimeSheet(ask: t.of.ask) { write(t, $0) } }
                        .padding(.vertical, 4).plainRow().listRowSeparator(.hidden)
                } else { BookingLine(one: o, dated: dated, eve: !grouped && o.card.day == Day(now, .current).plus(days: 1), onClose: closing(o)) { openBooking(o) }.plainRow() }
                ForEach(Array(i.then.enumerated()), id: \.offset) { _, t in BookingLine(one: t, dated: dated, eve: !grouped && t.card.day == Day(now, .current).plus(days: 1), onClose: nil) { openBooking(t) }.plainRow() }
            }
        }
    }
    private func write(_ t: TimeOf, _ minutes: Int) {
        Task {
            let old = await app.folders.act(t.folder) { await $0.writeTime(t.folder, t.of.id, minutes) }
            guard !old.isEmpty else { return }
            onUndo(MissingTime.saved(t.of.type, minutes)) { Task { await app.folders.act(t.folder) { await $0.undo(t.folder, entries: old) } } }
        }
    }
    private func openBooking(_ o: Ahead.One) { if let id = o.folder { _ = router.open(folder: id, at: "booking:\(o.card.entryId)") } }
    private func closing(_ o: Ahead.One) -> (() -> Void)? { o.card.closable(now, Day(now, .current)) ? { close(o) } : nil }
    private func close(_ o: Ahead.One) {
        guard let f = o.folder.flatMap({ app.store.folder($0) }), let done = app.folders.closed(f, o.card) else { return }
        onUndo(done.said, done.undo)
    }
    private func ask(_ f: Folder, _ words: String) {
        let c = ChatModel(app)
        c.about = f.id; c.draft = words
        router.open(c)
    }

    private func sectionColor(_ group: ActionGroup) -> Color {
        switch group {
        case .ok: Ink.amberText
        case .overdue: Ink.redText
        case .today: Ink.text
        case .tomorrow, .later, .noday, .look: Ink.soft
        }
    }

    @ViewBuilder
    private func rowView(_ row: ActionRow, grouped: Bool) -> some View {
        if row.kind == .approval, case .chatGate(let gateId, _, _) = row.input.target,
           let chat = router.activeChats.first(where: { $0.approval?.id == gateId }),
           let approval = chat.approval {
            VStack(alignment: .leading, spacing: 8) {
                let fromLabel = HStack(alignment: .firstTextBaseline, spacing: 6) {
                    Lamp(color: Ink.amber).firstLine(of: .smallStrong)
                    Text(row.fromText).voice(.smallStrong, Ink.amberText)
                }
                let openBtn = Button("Open chat") {
                    router.open(chat)
                }
                .buttonStyle(WordButton(color: Ink.text))
                ViewThatFits(in: .horizontal) {
                    HStack(alignment: .firstTextBaseline) {
                        fromLabel.fixedSize(horizontal: true, vertical: false)
                        Spacer(minLength: 8)
                        openBtn.fixedSize(horizontal: true, vertical: false)
                    }
                    VStack(alignment: .leading, spacing: 2) {
                        fromLabel
                        openBtn
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                if row.input.locked {
                    // The chat asks for the lock, and there the question can be read and answered.
                    Text(row.title).voice(.body).fixedSize(horizontal: false, vertical: true)
                } else {
                    ApprovalCard(approval: approval, focusOnAppear: false) { answer in
                        _ = router.actions.resolveGate(row, answer: answer, chats: router.activeChats)
                        router.actions.sync(board: router.actionsBoard())
                    }
                }
            }
            .padding(.vertical, 6)
        } else {
            YourTurnRowCard(
                row: row,
                grouped: grouped,
                onOpen: { open(row) },
                onPrimary: { primary(row) },
                onHaveIt: { haveIt(row) },
                onDone: { runDone(row) },
                onLater: { runLater(row) },
                onTrack: { runTrack(row) },
                onReturn: { runReturn(row) },
                onNoGift: { markGiftSkipped(row, said: "No gift this year") },
                onStopGift: { stopGift(row) },
                onPicked: { sayParcel(row, Parcel.picked) },
                onNotMine: { sayParcel(row, Parcel.notMine) },
                onPause: { pauseStandingWatch(row) },
                onStop: { stopStandingWatch(row) },
                onMail: { if case .pickup(let id, _, _) = row.input.target { app.parcels.open = .init(id: id, mail: true) } }
            )
        }
    }

    private func primary(_ row: ActionRow) {
        switch row.kind {
        case .run:
            router.actions.goOnRun(row, router: router)
            router.actions.sync(board: router.actionsBoard())
        case .folderReply:
            if case .folderReply(let fid, let eid) = row.input.target { reply = ReplyTarget(folder: fid, entry: eid) }
        case .folderStep, .letterStep:
            runDone(row)
        case .parcelToday:
            if let undo = router.actions.markOrderReceived(row, shop: app.shop) {
                app.shop.bump()
                onUndo("Marked received") { undo(); app.shop.bump() }
            }
            router.actions.sync(board: router.actionsBoard())
        case .returnDay:
            if let undo = router.actions.markOrderKeeping(row, store: app.store) {
                app.shop.bump()
                onUndo("Keeping it") { undo(); app.shop.bump() }
            }
            router.actions.sync(board: router.actionsBoard())
        case .deal:
            open(row)
        case .orderLate, .orderMissing:
            writeOrderMail(row)
        case .carrierAsk:
            if row.button == "Track" { runTrack(row) } else { runDone(row) }
        case .watchStill:
            keepStill(row)
        case .watchCheckIn:
            keepStandingStill(row)
        case .watchAction, .watchBlocked:
            if case .standingWatch(_, _, let urlString) = row.input.target, let url = WatchLinks.safeWebURL(urlString) {
                openURL(url)
            } else {
                open(row)
            }
        case .watchFailed:
            if case .standingWatch(let wid, _, _) = row.input.target {
                Task { await app.watching.checkNow(wid) }
            }
        case .subscriptionCancel:
            if case .subscriptionCancel(let fid, let eid, _) = row.input.target, let f = app.store.folder(fid) {
                let state = FolderState(f.mails, f.entries), today = Day(.now, state.zone)
                let sub = BillCases.of(state, zone: state.zone, today: today).first { $0.id == eid }.map { BillSubs.sub($0, today) }
                if let url = sub?.cancelUrl, !url.isEmpty { openCancelPage(url) } else { cancelSub = ReplyTarget(folder: fid, entry: eid) }
            }
        case .gift:
            startGiftIdeas(row)
        case .bill, .folderDecide, .folderSilence:
            open(row)
        case .approval, .reminder, .mailReminder, .replyDraft:
            open(row)
        case .pickup:
            guard case .pickup(let id, _, let unsure) = row.input.target else { return }
            if row.button == "Picked up" { sayParcel(row, Parcel.picked) } else { app.parcels.open = .init(id: id, code: !unsure) }
        }
    }

    private func sayParcel(_ row: ActionRow, _ state: String) {
        guard case .pickup(let id, _, _) = row.input.target, let undo = app.parcels.say(id, state) else { return }
        onUndo(state == Parcel.picked ? "Picked up" : "Not your parcel", undo)
        router.actions.sync(board: router.actionsBoard())
    }

    private func writeOrderMail(_ row: ActionRow) {
        guard case .shopOrderMail(let fid, let kind) = row.input.target,
              let folder = app.store.folder(fid), let page = app.store.shopPage(for: fid) else { return }
        let state = FolderState(folder.mails, folder.entries)
        let draft = OrderMailDraft.of(
            OrderMailDraft.order(folder: folder, page: page, state: state),
            kind == "missing" ? .missing : .late
        )
        if row.button == "Copy the mail" || !OrderMailDraft.hasMailApp {
            UIPasteboard.general.string = "\(draft.subject)\n\n\(draft.body)"
            AccessibilityNotification.Announcement("Copied").post()
        } else if let url = draft.url {
            if !draft.note.isEmpty { onBanner(draft.note) }
            if let undo = app.shop.markAsked(folder) {
                onUndo("Marked as asked") { undo(); app.shop.bump() }
            }
            openURL(url)
        }
        router.actions.sync(board: router.actionsBoard())
    }

    private func keepStill(_ row: ActionRow) {
        guard case .shopStill(let id) = row.input.target, let w = app.store.priceWatch(id) else { return }
        let before = w.stillAt
        func set(_ at: Date?) { app.store.priceWatch(id)?.stillAt = at; try? app.store.context.save(); app.shop.bump() }
        set(.now)
        onUndo("Keeping the watch") { set(before) }
        router.actions.sync(board: router.actionsBoard())
    }

    private func stopStill(_ row: ActionRow) {
        guard case .shopStill(let id) = row.input.target else { return }
        onUndo("Stopped watching", app.shop.stopWatch(id))
        router.actions.sync(board: router.actionsBoard())
    }

    private func keepStandingStill(_ row: ActionRow) {
        guard case .standingWatch(let id, _, _) = row.input.target, app.store.standingWatch(id) != nil else { return }
        let undo = app.watching.keepWatching(id)
        onUndo("Keeping the watch", undo)
        router.actions.sync(board: router.actionsBoard())
    }

    private func pauseStandingWatch(_ row: ActionRow) {
        guard case .standingWatch(let id, _, _) = row.input.target else { return }
        app.watching.pause(id)
        onUndo("Paused watching") { _ = app.watching.resume(id) }
        router.actions.sync(board: router.actionsBoard())
    }

    private func stopStandingWatch(_ row: ActionRow) {
        guard case .standingWatch(let id, _, _) = row.input.target else { return }
        onUndo("Stopped watching", app.watching.stop(id))
        router.actions.sync(board: router.actionsBoard())
    }

    private func startGiftIdeas(_ row: ActionRow) {
        guard case .shopGift(let target) = row.input.target else { return }
        let c = ChatModel(app)
        c.startGiftIdeas(target)
        router.open(c)
    }

    private func markGiftSkipped(_ row: ActionRow, said: String) {
        guard case .shopGift(let target) = row.input.target, let undo = app.shop.skipGift(target) else { return }
        onUndo(said) { undo(); app.shop.bump() }
        router.actions.sync(board: router.actionsBoard())
    }

    private func stopGift(_ row: ActionRow) {
        guard case .shopGift(let target) = row.input.target, let undo = app.shop.stopGift(target) else { return }
        onUndo(GiftStop.of(occasion: target.occasion, title: target.title).said) { undo(); app.shop.bump() }
        router.actions.sync(board: router.actionsBoard())
    }

    private func haveIt(_ row: ActionRow) {
        if row.kind == .gift { markGiftSkipped(row, said: "No gift this year"); return }
        if row.kind == .watchStill { stopStill(row); return }
        if row.kind == .watchBlocked || row.kind == .watchFailed { stopStandingWatch(row); return }
        if row.kind == .watchCheckIn { pauseStandingWatch(row); return }
        if row.kind == .watchAction { runDone(row); return }
        if row.kind == .subscriptionCancel {
            if let undo = router.actions.keepCancel(row, store: app.store) { onUndo(BillSubs.kept(row.title), undo) }
            router.actions.sync(board: router.actionsBoard())
            return
        }
        if let undo = router.actions.markOrderReceived(row, shop: app.shop) {
            app.shop.bump()
            onUndo("Marked received") { undo(); app.shop.bump() }
        }
        router.actions.sync(board: router.actionsBoard())
    }

    private func runDone(_ row: ActionRow) {
        if let undo = router.actions.done(row, store: app.store, folders: app.folders, watching: app.watching) {
            onUndo(row.kind == .folderSilence ? FolderRemind.notNeeded : "\(row.title) marked done.", undo)
        }
        router.actions.sync(board: router.actionsBoard())
    }

    private func runLater(_ row: ActionRow) {
        if row.kind == .deal {
            if let undo = router.actions.snoozeDeal(row, store: app.store) {
                app.shop.bump()
                onUndo("\(row.title) moved to tomorrow.") { undo(); app.shop.bump() }
            }
        } else if let undo = router.actions.later(row, store: app.store, folders: app.folders) {
            onUndo("\(row.title) \(MorningNotice.moved(row.input.dueDay, Moment(.now, .current)).lowercased()).", undo)
        }
        router.actions.sync(board: router.actionsBoard())
    }

    private func runTrack(_ row: ActionRow) {
        if case .shopParcel(_, let urlString) = row.input.target, let url = URL(string: urlString), !urlString.isEmpty {
            openURL(url)
        } else if case .shopCarrierAsk(_, _, let urlString) = row.input.target, let url = URL(string: urlString), !urlString.isEmpty {
            openURL(url)
        }
    }

    private func runReturn(_ row: ActionRow) {
        guard case .shopReturn(let folderId, let returnUrl) = row.input.target else { return }
        if !returnUrl.isEmpty, let url = URL(string: returnUrl) {
            openURL(url)
            return
        }
        let c = ChatModel(app)
        c.about = folderId
        c.draft = "Help me return this"
        router.open(c)
    }

    private func open(_ row: ActionRow) {
        switch row.input.target {
        case .chatGate(let gateId, _, _):
            if let chat = router.activeChats.first(where: { $0.approval?.id == gateId }) {
                router.open(chat)
            }
        case .runStop:
            router.actions.goOnRun(row, router: router)
        case .folderStep(let fid, let entry), .folderReply(let fid, let entry), .folderDecide(let fid, let entry), .healthMedicine(let fid, let entry, _), .birthday(let fid, let entry, _):
            _ = router.open(folder: fid, at: nil)
            router.person(entry, in: fid)
        case .folderSilence(let fid, let about):
            _ = router.open(folder: fid, at: about)
        case .letterStep(let entryId, _, _):
            _ = router.open(letter: entryId)
        case .billPay(let entryId):
            if let c = try? app.store.context.fetch(FetchDescriptor<Entry>(predicate: #Predicate { $0.id == entryId })).first?.chat {
                router.open(c, at: entryId)
            }
        case .shopParcel(let fid, _), .shopReturn(let fid, _), .shopOrderMail(let fid, _), .shopCarrierAsk(let fid, _, _):
            _ = router.open(folder: fid, at: nil)
        case .shopStill(let id):
            if app.store.priceWatch(id) != nil { router.path.append(.watch(id)) }
        case .standingWatch(let id, _, _):
            router.path.append(.standingWatch(id))
        case .shopDeal(_, let deal):
            _ = router.open(deal: deal)
        case .subscriptionCancel(let fid, let eid, _):
            router.path.append(.bill(BillPlace(folder: fid, step: eid)))
        case .billCase(let fid, let stepId):
            router.path.append(.bill(BillPlace(folder: fid, step: stepId)))
        case .shopGift:
            startGiftIdeas(row)
        case .replyDraft:
            break
        case .pickup(let id, _, _):
            app.parcels.open = .init(id: id)
        case .plain, .none:
            break
        }
    }
}

/// A note in Caboose while the mail app opens, such as a shop that takes no replies.
struct TurnBanner: View {
    let text: String
    var close: () -> Void

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 10) {
            Lamp(color: Ink.amber).firstLine(of: .body)
            Text(text)
                .voice(.small)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
            Button("Dismiss", systemImage: "xmark", action: close)
                .labelStyle(.iconOnly)
                .buttonStyle(.plain)
                .foregroundStyle(Ink.text)
                .target()
                .accessibilityLabel("Dismiss")
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .background(Ink.amberFill, in: .rect(cornerRadius: 14))
        .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(Ink.amber, lineWidth: 2) }
        .padding(.horizontal, 16)
        .padding(.vertical, 8)
        .background(Ink.ground)
        .onAppear { AccessibilityNotification.Announcement(text).post() }
    }
}

private struct YourTurnRowCard: View {
    let row: ActionRow
    let grouped: Bool
    let onOpen: () -> Void
    let onPrimary: () -> Void
    let onHaveIt: () -> Void
    let onDone: () -> Void
    let onLater: () -> Void
    let onTrack: () -> Void
    let onReturn: () -> Void
    let onNoGift: () -> Void
    let onStopGift: () -> Void
    let onPicked: () -> Void
    let onNotMine: () -> Void
    let onPause: () -> Void
    let onStop: () -> Void
    let onMail: () -> Void

    @Environment(\.dynamicTypeSize) private var typeSize

    private var accentColor: Color {
        if row.overdue { return Ink.redText }
        if row.group == .ok { return Ink.amberText }
        return Ink.soft
    }

    var body: some View {
        let whenShown = ActionRules.displayWhen(row, grouped: grouped)
        let second = row.detail.isEmpty ? row.fromText : row.detail
        let info = VStack(alignment: .leading, spacing: 4) {
            Text(row.title)
                .voice(.strong)
                .fixedSize(horizontal: false, vertical: true)
            if !whenShown.isEmpty || !second.isEmpty {
                let meta: Text = {
                    let sep = !whenShown.isEmpty && !second.isEmpty ? Text(" · ").foregroundColor(Ink.soft) : Text("")
                    let whenPart = whenShown.isEmpty ? Text("") : Text(whenShown).foregroundColor(accentColor).fontWeight(row.overdue || row.group == .ok ? .bold : .regular)
                    let restPart = second.isEmpty ? Text("") : Text(second).foregroundColor(Ink.soft)
                    return whenPart + sep + restPart
                }()
                HStack(alignment: .firstTextBaseline, spacing: 6) {
                    if row.overdue || row.group == .ok {
                        Lamp(color: row.overdue ? Ink.red : Ink.amber).firstLine(of: .small)
                    }
                    meta.voice(.small).fixedSize(horizontal: false, vertical: true)
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(.rect)
        .onTapGesture(perform: onOpen)

        let action = Button(row.button, action: onPrimary).buttonStyle(OutlineButton())
        let secondLabel = ActionRules.secondButton(row.kind)

        Group {
            if let secondLabel {
                VStack(alignment: .leading, spacing: 10) {
                    info
                    ActionPair {
                        Button(secondLabel, action: row.kind == .watchCheckIn ? onPause : onHaveIt).buttonStyle(OutlineButton())
                    } main: {
                        if row.kind == .gift {
                            Button(row.button, action: onPrimary).buttonStyle(MainButton())
                        } else {
                            action
                        }
                    }
                }
            } else if typeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 10) {
                    info
                    action
                }
            } else {
                HStack(alignment: .center, spacing: 12) {
                    info
                    action
                }
            }
        }
        .padding(.vertical, 6)
        .accessibilityElement(children: .contain)
        .accessibilityLabel(ActionRules.rowSpoken(row))
        .contextMenu {
            if row.menu.contains("Track") {
                Button("Track", systemImage: "shippingbox", action: onTrack)
            }
            if row.menu.contains("Return it") {
                Button("Return it", systemImage: "arrow.uturn.left", action: onReturn)
            }
            if row.menu.contains("Done") {
                Button("Done", systemImage: "checkmark", action: onDone)
            }
            if row.menu.contains(FolderRemind.notNeeded) {
                Button(FolderRemind.notNeeded, systemImage: "bell.slash", action: onDone)
            }
            if row.menu.contains("Later") {
                Button("Later", systemImage: "clock.arrow.circlepath", action: onLater)
            }
            if row.menu.contains("Pause") {
                Button("Pause", systemImage: "pause", action: onPause)
            }
            if row.menu.contains("Stop watching") {
                Button("Stop watching", systemImage: "stop.circle", action: row.kind == .watchCheckIn ? onStop : onHaveIt)
            }
            if row.menu.contains("Open watch") {
                Button("Open watch", systemImage: "eye", action: onOpen)
            }
            if row.menu.contains("No gift this year") {
                Button("No gift this year", systemImage: "gift", action: onNoGift)
            }
            if row.kind == .gift, let stop = row.menu.first {
                Button(stop, systemImage: "bell.slash", action: onStopGift)
            }
            if row.menu.contains("Picked up") { Button("Picked up", systemImage: "checkmark", action: onPicked) }
            if row.menu.contains("Not my parcel") { Button("Not my parcel", systemImage: "xmark", action: onNotMine) }
            if row.kind == .pickup { Button("Open mail", systemImage: "envelope", action: onMail) } else if let openLabel = row.menu.first(where: { $0.hasPrefix("Open") && $0 != "Open watch" }) {
                Button(openLabel, systemImage: "arrow.up.right.square", action: onOpen)
            }
        }
    }
}

/// What stands for the steps `item` of a locked folder, on Chats and in the Timetable. The unlock brings them back in its place, with their buttons.
private struct ShutRow: View {
    let item: DayList.Item, onUnlock: () -> Void
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        let words = VStack(alignment: .leading, spacing: 4) {
            Text(item.words).voice(.strong).fixedSize(horizontal: false, vertical: true)
            Text(item.shut).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
        }
        .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(.rect).onTapGesture(perform: onUnlock)
        .accessibilityElement(children: .combine).accessibilityAddTraits(.isButton).accessibilityAction(.default, onUnlock)
        let unlock = Button(HealthWords.unlock, action: onUnlock).buttonStyle(OutlineButton()).accessibilityLabel("\(HealthWords.unlock) \(item.shut)")
        Group {
            if type.isAccessibilitySize { VStack(alignment: .leading, spacing: 10) { words; unlock } } else { HStack(spacing: 12) { words; unlock } }
        }
        .padding(.vertical, 6)
    }
}

/// A booking of the list that is not the next one, `eve` of tomorrow with no heading that says it: when, what, where, and its closing button on its day.
private struct BookingLine: View {
    let one: Ahead.One, dated: Bool, eve: Bool, onClose: (() -> Void)?, onOpen: () -> Void
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        let c = one.card, title = DayList.title(one)
        let head = [eve ? "Tomorrow" : "", dated ? "" : c.clock, title].filter { !$0.isEmpty }.joined(separator: " ")
        let when = dated ? [TripFrame.short(c.day), c.clock].filter { !$0.isEmpty }.joined(separator: ", ") : ""
        let leave = one.hidden ? "" : one.plan.map { Leave.leave($0, .current) } ?? ""
        let sub = [when, leave, one.hidden ? "" : c.placeLine, Ahead.onPhone(c, .current)].filter { !$0.isEmpty && !title.contains($0) }.joined(separator: " · ")
        let words = VStack(alignment: .leading, spacing: 4) {
            Text(head).voice(.strong).fixedSize(horizontal: false, vertical: true)
            if !sub.isEmpty { Text(sub).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
        }
        .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(.rect).onTapGesture(perform: onOpen)
        .accessibilityElement(children: .combine).accessibilityAddTraits(.isButton).accessibilityAction(.default, onOpen)
        let done = onClose.map { Button(c.closing, action: $0).buttonStyle(OutlineButton()).accessibilityLabel("\(c.closing): \(title)") }
        Group {
            if type.isAccessibilitySize { VStack(alignment: .leading, spacing: 10) { words; done } } else { HStack(spacing: 12) { words; done } }
        }.padding(.vertical, 6)
    }
}

/// The list as it holds still while it is looked at. Coming back to the screen, or a new day, puts it in its order.
@MainActor final class HeldDay {
    private var was: DayList.Board?, day: Day?
    /// `read`: the folders were read, so there is an order to hold.
    func of(_ new: DayList.Board, _ now: Date, read: Bool) -> DayList.Board {
        guard read else { return new }
        let today = Day(now, .current)
        let list = DayList.hold(day == today ? was : nil, new)
        was = list; day = today
        return list
    }
    func renew() { was = nil }
}

/// Gives the time to a list by day, each minute and when the screen comes back.
private struct DayClock: ViewModifier {
    @Binding var now: Date
    let held: HeldDay
    @Environment(AppModel.self) private var app
    @Environment(\.scenePhase) private var phase
    func body(content: Content) -> some View {
        content.onAppear { held.renew(); now = app.folders.now(); app.folders.days.look() }
            // Whatever changes a folder is saved.
            .onReceive(NotificationCenter.default.publisher(for: ModelContext.didSave, object: app.store.context)) { _ in app.folders.days.look() }
            .onChange(of: app.lock.isEnabled) { app.folders.days.look() }
            .task(id: phase) {
                guard phase == .active else { return }
                held.renew(); now = app.folders.now(); app.folders.days.look()
                while (try? await Task.sleep(for: .seconds(60 - Int(Date.now.timeIntervalSince1970) % 60))) != nil { now = app.folders.now(); app.folders.days.look() }
            }
    }
}
extension View { func dayClock(_ now: Binding<Date>, _ held: HeldDay) -> some View { modifier(DayClock(now: now, held: held)) } }
