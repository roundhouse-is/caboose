import SwiftData
import SwiftUI

struct YourTurnUndo: Identifiable {
    let id = UUID()
    let message: String
    let undo: () -> Void
}

/// Renders either the full grouped Your turn sections (Timetable) or a compact top-3 preview (Chats).
struct YourTurnSection: View {
    let board: ActionBoard
    var limit: Int? = nil
    let onUndo: (String, @escaping () -> Void) -> Void
    var onBanner: (String) -> Void = { _ in }

    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.openURL) private var openURL
    @State private var reply: ReplyTarget?
    @State private var cancelSub: ReplyTarget?
    private struct ReplyTarget: Identifiable { let id = UUID(), folder: UUID, entry: Int }

    var body: some View {
        let allRows = board.rows
        Group {
        if limit != nil, allRows.isEmpty {
            EmptyView()
        } else if allRows.isEmpty {
            VStack(alignment: .leading, spacing: 6) {
                Text("Your turn").voice(.title).accessibilityAddTraits(.isHeader)
                Text("Nothing waiting on you.").voice(.small, Ink.soft)
            }
            .padding(.top, 8)
            .plainRow()
            .listRowSeparator(.hidden)
        } else if let limit {
            let preview = Array(allRows.prefix(limit))
            let counts = ActionRules.turnCounts(board, limit: limit)
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .firstTextBaseline) {
                    Text("Your turn").voice(.title).fixedSize(horizontal: true, vertical: false).accessibilityAddTraits(.isHeader)
                    Spacer(minLength: 12)
                    if let headerText = counts.headerText {
                        Text(headerText)
                            .voice(.smallStrong, counts.overdue > 0 ? Ink.redText : Ink.amberText)
                            .fixedSize(horizontal: true, vertical: false)
                    }
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text("Your turn").voice(.title).accessibilityAddTraits(.isHeader)
                    if let headerText = counts.headerText {
                        Text(headerText)
                            .voice(.smallStrong, counts.overdue > 0 ? Ink.redText : Ink.amberText)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.top, 6)
            .plainRow()
            .listRowSeparator(.hidden)

            ForEach(preview) { row in
                rowView(row, grouped: false)
                    .plainRow()
            }

            if let seeAll = counts.seeAllText {
                NavigationLink(value: Router.Page.timetable) {
                    Text(seeAll)
                        .voice(.smallStrong, Ink.redText)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.vertical, 8)
                }
                .plainRow()
                .listRowSeparator(.hidden)
            }
        } else {
            Stencil("Your turn").padding(.top, 8).accessibilityAddTraits(.isHeader).plainRow().listRowSeparator(.hidden)
            let headings = ActionRules.groupHeadings(board)
            ForEach(board.sections) { section in
                if headings {
                    Stencil(section.group.title, sectionColor(section.group))
                        .padding(.top, 14)
                        .accessibilityAddTraits(.isHeader)
                        .plainRow()
                        .listRowSeparator(.hidden)
                }

                ForEach(section.rows) { row in
                    rowView(row, grouped: true)
                        .plainRow()
                }
            }
        }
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
                onStopGift: { stopGift(row) }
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
            if let undo = router.actions.markOrderReceived(row, store: app.store) {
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
        }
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
        guard case .shopStill(let gid, _) = row.input.target else { return }
        let watches = app.store.allShopWatches.filter { $0.id == gid || $0.groupId == gid }
        let before = watches.map { ($0, $0.stillAt) }
        let now = Date.now
        for w in watches { w.stillAt = now }
        try? app.store.context.save()
        app.shop.bump()
        onUndo("Keeping the watch") {
            for (w, old) in before { w.stillAt = old }
            try? app.store.context.save()
            app.shop.bump()
        }
        router.actions.sync(board: router.actionsBoard())
    }

    private func stopStill(_ row: ActionRow) {
        guard case .shopStill(let gid, _) = row.input.target else { return }
        let watches = app.store.allShopWatches.filter { $0.id == gid || $0.groupId == gid }
        let before = watches.map { ($0, $0.state) }
        for w in watches { w.state = "stopped" }
        for d in app.store.allShopDeals where d.gone == false && watches.contains(where: { $0.id == d.watchId }) { d.gone = true }
        try? app.store.context.save()
        app.shop.bump()
        onUndo("Stopped watching") {
            for (w, old) in before { w.state = old }
            try? app.store.context.save()
            app.shop.bump()
        }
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
        if row.kind == .subscriptionCancel {
            if let undo = router.actions.keepCancel(row, store: app.store) { onUndo("Kept it", undo) }
            router.actions.sync(board: router.actionsBoard())
            return
        }
        if let undo = router.actions.markOrderReceived(row, store: app.store) {
            app.shop.bump()
            onUndo("Marked received") { undo(); app.shop.bump() }
        }
        router.actions.sync(board: router.actionsBoard())
    }

    private func runDone(_ row: ActionRow) {
        if let undo = router.actions.done(row, store: app.store, folders: app.folders) {
            onUndo("Done", undo)
        }
        router.actions.sync(board: router.actionsBoard())
    }

    private func runLater(_ row: ActionRow) {
        if row.kind == .deal {
            if let undo = router.actions.snoozeDeal(row, store: app.store) {
                app.shop.bump()
                onUndo("Moved to tomorrow") { undo(); app.shop.bump() }
            }
        } else if let undo = router.actions.later(row, store: app.store, folders: app.folders) {
            onUndo("Moved to tomorrow", undo)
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
        case .folderStep(let fid, _), .folderReply(let fid, _), .folderDecide(let fid, _), .healthMedicine(let fid, _, _):
            _ = router.open(folder: fid, at: nil)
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
        case .shopStill(_, let wid):
            if app.store.shopWatch(wid) != nil, let shopping = app.store.shoppingFolder()?.0 {
                _ = router.open(folder: shopping.id, at: nil)
            }
        case .shopDeal(_, let dealId):
            if let shopping = app.store.shoppingFolder()?.0 {
                router.spotDeal = dealId
                _ = router.open(folder: shopping.id, at: nil)
            }
        case .subscriptionCancel(let fid, let eid, _):
            router.path.append(.bill(BillPlace(folder: fid, step: eid)))
        case .shopGift:
            startGiftIdeas(row)
        case .replyDraft:
            break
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
                        Button(secondLabel, action: onHaveIt).buttonStyle(OutlineButton())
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
            if row.menu.contains("Later") {
                Button("Later", systemImage: "clock.arrow.circlepath", action: onLater)
            }
            if row.menu.contains("Stop watching") {
                Button("Stop watching", systemImage: "stop.circle", action: onHaveIt)
            }
            if row.menu.contains("No gift this year") {
                Button("No gift this year", systemImage: "gift", action: onNoGift)
            }
            if row.kind == .gift, let stop = row.menu.first {
                Button(stop, systemImage: "bell.slash", action: onStopGift)
            }
            if let openLabel = row.menu.first(where: { $0.hasPrefix("Open") }) {
                Button(openLabel, systemImage: "arrow.up.right.square", action: onOpen)
            }
        }
    }
}
