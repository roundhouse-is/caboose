import Foundation
import Observation
import SwiftData
import WidgetKit

/// Until when the person put off a thing that has no memory of its own: until a morning, or until 18:00 of today. No words are kept.
nonisolated final class LaterStore {
    static let defaultKey = "your_turn_later_v1"
    private static let evening = "T18:00"
    private let defaults: UserDefaults
    private let key: String
    private let clock: () -> Date

    init(defaults: UserDefaults = .standard, key: String = defaultKey, clock: @escaping () -> Date = { .now }) {
        self.defaults = defaults
        self.key = key
        self.clock = clock
    }

    /// The day until which `id` is hidden. What comes back this evening counts as tomorrow until then.
    func get(_ id: String, today: Day) -> Day? {
        guard let raw = raw(id), let day = Day(String(raw.prefix(10))) else { return nil }
        if day == today, raw.hasSuffix(Self.evening) { return Moment(clock(), .current).minute < MorningNotice.evening ? today.plus(days: 1) : nil }
        return day > today ? day : nil
    }
    /// When `id` comes back, or nil when nobody put it off or that day is over.
    func back(_ id: String, today: Day) -> Moment? {
        guard let raw = raw(id), let day = Day(String(raw.prefix(10))), day >= today else { return nil }
        return Moment(day, raw.hasSuffix(Self.evening) ? MorningNotice.evening : MorningNotice.morning)
    }

    func set(_ id: String, until: Day?) { put(id, until?.iso) }
    /// As `MorningNotice.later` gives it.
    func set(_ id: String, until: Moment) { put(id, until.day.iso + (until.minute == MorningNotice.evening ? Self.evening : "")) }
    /// As it is kept, for Undo.
    func raw(_ id: String) -> String? { load()[id] }
    func put(_ id: String, _ raw: String?) {
        // What is over is forgotten here.
        let today = Day(clock(), .current).iso
        var map = load().filter { $0.value.prefix(10) >= today }
        map[id] = raw
        save(map)
    }

    func clear() {
        defaults.removeObject(forKey: key)
    }

    private func load() -> [String: String] {
        defaults.dictionary(forKey: key) as? [String: String] ?? [:]
    }

    private func save(_ map: [String: String]) {
        if map.isEmpty {
            defaults.removeObject(forKey: key)
        } else {
            defaults.set(map, forKey: key)
        }
    }
}

/// Live pointer board and source mutations for Your turn.
@Observable @MainActor
final class ActionsDesk {
    var revision = 0
    @ObservationIgnored let laterStore: LaterStore

    init(laterStore: LaterStore = LaterStore()) {
        self.laterStore = laterStore
    }

    func bump() {
        revision += 1
        PlannedNotices.soon()
    }

    func board(
        store: Store,
        folders: FolderDesk,
        timetable: Timetable?,
        chats: [ChatModel],
        today: Day = Day(.now, .current),
        zone: TimeZone = .current,
        hasMailbox: Bool = true,
        giftEnabled: Bool = false,
        giftCalendars: Set<String> = [],
        giftEvents: [GiftDays.Event] = [],
        parcels: [Parcel] = [],
        moment: Moment? = nil,
        /// With what the person put off, for the notices of the days to come.
        later: Bool = false,
        locked: (ChatModel) -> Folder? = { _ in nil },
        health: (UUID?) -> Folder? = { _ in nil }
    ) -> ActionBoard {
        _ = revision
        let inputs = Self.collect(
            store: store,
            remind: { folders.work.remind($0) },
            looked: { f, s in folders.work.looked(f, s) },
            busy: { folders.busy[$0]?.runs == true },
            timetable: timetable,
            chats: chats,
            laterStore: laterStore,
            today: today,
            zone: zone,
            hasMailbox: hasMailbox,
            giftEnabled: giftEnabled,
            giftCalendars: giftCalendars,
            giftEvents: giftEvents,
            parcels: parcels,
            moment: moment,
            locked: locked,
            health: health
        )
        return ActionRules.build(inputs, today: today, later: later)
    }

    static func collect(
        store: Store,
        remind: (Folder) -> FolderRemind,
        looked: (Folder, Nudge) -> Bool,
        busy: (UUID) -> Bool,
        timetable: Timetable?,
        chats: [ChatModel],
        laterStore: LaterStore,
        today: Day,
        zone: TimeZone,
        region: String = HealthRegion.current,
        hasMailbox: Bool = true,
        giftEnabled: Bool = false,
        giftCalendars: Set<String> = [],
        giftEvents: [GiftDays.Event] = [],
        parcels: [Parcel] = [],
        moment: Moment? = nil,
        locked: (ChatModel) -> Folder? = { _ in nil },
        health: (UUID?) -> Folder? = { _ in nil }
    ) -> [ActionInput] {
        var out: [ActionInput] = []
        let clock = Moment(today, (moment ?? Moment(.now, zone)).minute)

        var seenGates = Set<UUID>()
        var allChats = chats
        if let timetable {
            allChats += timetable.live.values
        }
        for chat in allChats {
            guard let gate = chat.approval, seenGates.insert(gate.id).inserted else { continue }
            let atMs = Int64((chat.approvalAt ?? Date()).timeIntervalSince1970 * 1000)
            let fromKind = chat.run != nil ? "Run" : "Chat"
            let rawName = chat.run?.title ?? chat.title
            let fromName = rawName.isEmpty ? "Chat" : rawName
            if let f = locked(chat) {
                let title = HealthWords.lockedPageTitle(f.shown)
                out.append(ActionInput(id: "gate:\(gate.id.uuidString)", kind: .approval, title: title, fromKind: fromKind, fromName: f.shown, at: atMs,
                                       target: .chatGate(gateId: gate.id, chatId: chat.chat?.id, temporary: chat.temporary), gateSummary: title, locked: true))
                continue
            }
            out.append(
                ActionInput(
                    id: "gate:\(gate.id.uuidString)",
                    kind: .approval,
                    title: gate.summary,
                    fromKind: fromKind,
                    fromName: fromName,
                    at: atMs,
                    target: .chatGate(gateId: gate.id, chatId: chat.chat?.id, temporary: chat.temporary),
                    gateSummary: gate.summary,
                    gateTool: gate.step.tool
                )
            )
        }

        if let timetable {
            for a in timetable.all where timetable.running(a) == nil {
                guard let last = a.last, last.needsYou else { continue }
                let comp = Calendar.current.dateComponents(in: zone, from: last.at)
                let minute = (comp.hour ?? 0) * 60 + (comp.minute ?? 0)
                let name = a.name.isEmpty ? "Scheduled run" : a.name
                out.append(
                    ActionInput(
                        id: "run:\(a.number)",
                        kind: .run,
                        title: last.asks ? RunCheck.title(name) : last.end == .unsure ? CutStep.title(name) : Timetable.stoppedForOK(last) ? "\(name) stopped for your OK" : name,
                        fromKind: "Timetable",
                        fromName: "",
                        at: Int64(last.at.timeIntervalSince1970 * 1000),
                        dueMinute: minute,
                        primaryButton: last.asks ? "Reply" : last.end == .unsure ? "Look" : "",
                        target: .runStop(number: a.number, chatId: last.chat)
                    )
                )
            }
        }

        // The paper under a step, read only when a letter and a folder ask for the same thing.
        var pages: [String: () -> ActionPage] = [:]
        let keptFolders = store.folders.filter { $0.state == .kept }
        var books: [BillPaid.Book] = [], drawn: [UUID: Set<Int>] = [:]
        let folderNames = Dictionary(uniqueKeysWithValues: keptFolders.map { ($0.id, $0.shown) })
        for f in keptFolders {
            let s = FolderState(f.mails, f.entries, zone: zone)
            let told = f.told
            if f.isPeople {
                let book = People.Book(s.given, today: today, zone: zone)
                // The birthday itself, on the day before and on its day. Until then Your shopping asks about a gift.
                for b in book.birthdays where b.day <= today.plus(days: 1) {
                    let key = Self.birthKey(b.entry, b.day.iso)
                    out.append(ActionInput(id: "folder:\(f.id.uuidString):\(key)", kind: .folderStep, title: b.title, fromKind: "Folder", fromName: b.from.isEmpty ? People.name : b.from, at: Int64(b.who.at.timeIntervalSince1970 * 1000), dueDay: b.day,
                                           folderId: f.id.uuidString, folderName: f.shown, snoozedUntil: told.hidden(key, clock), primaryButton: "Done", target: .birthday(folderId: f.id, entryId: b.entry, day: b.day.iso)))
                }
                for p in book.people {
                    for e in p.open(p.next + p.owe) {
                        // Without a day it waits on the page of the person.
                        guard let by = FolderCheck.date(e.due) else { continue }
                        out.append(ActionInput(id: "folder:\(f.id.uuidString):step:\(e.id)", kind: .folderStep, title: e.words, fromKind: "Folder", fromName: p.name, at: Int64(e.at.timeIntervalSince1970 * 1000), dueDay: by,
                                               folderId: f.id.uuidString, folderName: f.shown, snoozedUntil: told.hidden("turn:\(e.id):\(by.iso)", clock), primaryButton: "Done", target: .folderStep(folderId: f.id, entryId: e.id)))
                    }
                }
                continue
            }
            let cases = BillCases.of(s, zone: zone, today: today)
            let casesById = Dictionary(cases.map { ($0.id, $0) }) { a, _ in a }
            for entry in s.openSteps where entry.sure {
                if f.isBills { drawn[f.id, default: []].insert(entry.id) }
                let splitCase = f.isBills ? casesById[entry.id].flatMap { $0.info.isSplitShare ? $0 : nil } : nil
                let reply = splitCase == nil && FolderReply.canReply(s, entry)
                let rowId = "folder:\(f.id.uuidString):\(reply ? "reply" : "step"):\(entry.id)"
                let by = FolderCheck.date(entry.due)
                let about = by.map { "turn:\(entry.id):\($0.iso)" } ?? "step:\(entry.id)"
                let moved = told.hidden(about, clock)
                let snoozed = moved ?? laterStore.get(rowId, today: today)
                if let p = s.mail(entry), p.isPaper { pages[rowId] = { ActionPage(quote: entry.quote, text: p.text) } }
                out.append(
                    ActionInput(
                        id: rowId,
                        kind: reply ? .folderReply : .folderStep,
                        title: splitCase.map { "Pay \($0.name), \($0.amount)" } ?? entry.words,
                        fromKind: "Folder",
                        fromName: f.shown,
                        at: Int64(entry.at.timeIntervalSince1970 * 1000),
                        dueDay: by,
                        folderId: f.id.uuidString,
                        folderName: f.shown,
                        snoozedUntil: snoozed,
                        primaryButton: splitCase.map(BillsPage.paidButton) ?? (reply ? "" : CoverPart.button(entry)),
                        detail: splitCase.map { BillsPage.splitShortLine($0.info) } ?? "",
                        target: reply ? .folderReply(folderId: f.id, entryId: entry.id) : .folderStep(folderId: f.id, entryId: entry.id)
                    )
                )
            }
            if f.isBills {
                books.append(BillPaid.Book(f.id, open: true, mails: f.mails, entries: f.entries, cases: cases))
                // Calm Have a look row for unstated insurer shares or currency mismatches (never a full-sum payment reminder).
                for c in cases where c.open && (c.info.unstatedShare || c.info.shareCurrencyMismatch) {
                    let at = f.entries.first { $0.id == c.id }?.at ?? f.created
                    out.append(
                        ActionInput(
                            id: "folder:\(f.id.uuidString):whopays:\(c.id)",
                            kind: .folderDecide,
                            title: "Check who pays \(c.name)",
                            fromKind: "Folder",
                            fromName: f.shown,
                            at: Int64(at.timeIntervalSince1970 * 1000),
                            dueDay: nil,
                            folderId: f.id.uuidString,
                            folderName: f.shown,
                            primaryButton: "Open",
                            detail: c.info.shareCurrencyMismatch ? "Different currencies stated" : "Insurer mentioned, no share stated",
                            target: .billCase(folderId: f.id, stepId: c.id)
                        )
                    )
                }
            }
            for sub in BillSubs.of(cases, today) {
                guard let row = BillSubs.cancelRow(sub, today, kept: Set(told.kept)) else { continue }
                let at = f.entries.first { $0.id == sub.id }?.at ?? f.created
                out.append(
                    ActionInput(
                        id: "folder:\(f.id.uuidString):\(row.id)",
                        kind: .subscriptionCancel,
                        title: row.title,
                        fromKind: "Folder",
                        fromName: f.shown,
                        at: Int64(at.timeIntervalSince1970 * 1000),
                        dueDay: row.dueDay,
                        folderId: f.id.uuidString,
                        folderName: f.shown,
                        snoozedUntil: laterStore.get("folder:\(f.id.uuidString):\(row.id)", today: today),
                        target: .subscriptionCancel(folderId: f.id, entryId: sub.id, cancelBy: row.cancelBy.iso)
                    )
                )
            }
            for ask in s.asks {
                out.append(
                    ActionInput(
                        id: "folder:\(f.id.uuidString):decide:\(ask.id)",
                        kind: .folderDecide,
                        title: ask.kind == .plan ? s.against(ask, told.movedSame).map { MissingTime.differs(ask, $0) } ?? Leg.of(ask)?.title(ask.words) ?? ask.words : ask.words,
                        fromKind: "Folder",
                        fromName: f.shown,
                        at: Int64(ask.at.timeIntervalSince1970 * 1000),
                        dueDay: nil,
                        folderId: f.id.uuidString,
                        folderName: f.shown,
                        target: .folderDecide(folderId: f.id, entryId: ask.id)
                    )
                )
            }
            if !busy(f.id) {
                let r = remind(f)
                if let quiet = r.open(.silence), looked(f, quiet) {
                    let rowId = "folder:\(f.id.uuidString):silence:\(quiet.about)"
                    let moved = told.hidden(quiet.about, clock)
                    let snoozed = moved ?? laterStore.get(rowId, today: today)
                    let day = Day(quiet.at.date(zone), zone)
                    out.append(
                        ActionInput(
                            id: rowId,
                            kind: .folderSilence,
                            title: r.quiet,
                            fromKind: "Folder",
                            fromName: s.other ?? "",
                            at: Int64(quiet.at.date(zone).timeIntervalSince1970 * 1000),
                            dueDay: day,
                            folderId: f.id.uuidString,
                            folderName: f.shown,
                            snoozedUntil: snoozed,
                            primaryButton: FolderRemind.mailButton(ready: r.ready(quiet)),
                            target: .folderSilence(folderId: f.id, about: quiet.about)
                        )
                    )
                }
            }
            if f.isHealth {
                let ended = Set(f.told.endedMedicines)
                let trips = s.patient.isEmpty ? PackDesk.away(store.folders, zone, today) : []
                for e in s.medicines where e.sure && !e.gone && !ended.contains(e.id) {
                    let info = HealthOrders.parseInfo(e)
                    let plan = HealthOrders.plan(name: e.value, info: info, region: region, closed: HealthOrders.closed(s.notices), patient: s.patient, trips: trips)
                    guard let title = plan.turnTitle, let due = plan.turnDue else { continue }
                    let stage = info.stage == "collect" ? "collect" : "order"
                    let rowId = "folder:\(f.id.uuidString):med:\(e.id):\(stage)"
                    let about = "med:\(e.id):\(due.iso)"
                    let moved = told.hidden(about, clock)
                    let snoozed = moved ?? laterStore.get(rowId, today: today)
                    out.append(
                        ActionInput(
                            id: rowId,
                            kind: .folderStep,
                            title: title,
                            fromKind: "Folder",
                            fromName: f.shown,
                            at: Int64(e.at.timeIntervalSince1970 * 1000),
                            dueDay: due,
                            folderId: f.id.uuidString,
                            folderName: f.shown,
                            snoozedUntil: snoozed,
                            primaryButton: stage == "collect" ? HealthWords.collected : HealthWords.iOrdered,
                            detail: plan.line ?? "",
                            target: .healthMedicine(folderId: f.id, entryId: e.id, stage: stage)
                        )
                    )
                }
            }
        }

        for (entry, note) in LetterBook(store: store).all {
            guard note.doneOn == nil else { continue }
            let letter = note.letter
            let sender = letter.sender.isEmpty ? "Unknown" : letter.sender
            let folderUUID = note.kept ? note.home : nil
            let folderName = folderUUID.flatMap { folderNames[$0] } ?? ""
            for (idx, item) in letter.items.enumerated() where item.open && item.sure {
                guard let day = item.day else { continue }
                let minute = FolderCheck.time(item.value).map { $0.hour * 60 + $0.minute }
                let rowId = "letter:\(entry.id.uuidString):\(idx)"
                if folderUUID == nil { pages[rowId] = { ActionPage(quote: item.quote, text: store.data(note.words).flatMap { FileText($0) }?.parts.joined(separator: "\n") ?? "") } }
                out.append(
                    ActionInput(
                        id: rowId,
                        kind: .letterStep,
                        title: LetterSay.name(item),
                        fromKind: "Letter",
                        fromName: sender,
                        at: Int64(entry.created.timeIntervalSince1970 * 1000),
                        dueDay: day,
                        dueMinute: minute,
                        folderId: folderUUID?.uuidString ?? "",
                        folderName: folderName,
                        snoozedUntil: laterStore.get(rowId, today: today),
                        target: .letterStep(entryId: entry.id, itemIndex: idx, folderId: folderUUID),
                        health: health(entry.chat?.id)?.shown ?? ""
                    )
                )
            }
        }

        for f in store.shelf where f.isBills && f.state == .closed {
            let mails = f.mails, entries = f.entries
            books.append(BillPaid.Book(f.id, open: false, mails: mails, entries: entries, cases: BillCases.of(FolderState(mails, entries, zone: zone), zone: zone, today: today)))
        }
        let shelf = BillPaid.Shelf(books)
        for (entry, bill) in BillBook(store: store).all where bill.kind == .pay {
            let there = shelf.of(bill)
            let own = there.folder.flatMap { drawn[$0] } ?? []
            // No row when there is nothing to pay, or when its bill has a step of Your bills as its row.
            if there.closed(bill.paid != nil) || there.bill?.papers.contains(where: { own.contains($0.step) }) == true { continue }
            let linked = there.bill?.info
            if let linked {
                if linked.unstatedShare || linked.shareCurrencyMismatch || linked.insurerPaysAll || linked.isRefundFlow { continue }
            } else if let ins = bill.insurer {
                if ins.unstatedShare || ins.shareCurrencyMismatch || ins.insurerPaysAll || ins.refundFlow { continue }
            }
            let dueDay = bill.due.value.flatMap { FolderCheck.date($0) }
            guard dueDay != nil || bill.reminder != nil else { continue }
            let splitLinked = linked?.isSplitShare == true ? linked : nil
            let splitIns = linked == nil && bill.insurer?.isSplitShare == true ? bill.insurer : nil
            let amount: String? = {
                if let s = splitLinked { return BillTotals.shown(s.ownerPayable, s.ownerPayableCurrency) }
                if let ins = splitIns { return BillTotals.shown(ins.ownerShare, ins.ownerCurrency) }
                return bill.money
            }()
            let detail: String = {
                if let s = splitLinked { return BillsPage.splitShortLine(s) }
                if let ins = splitIns { return "Your part of \(BillTotals.shown(ins.wholeBill, ins.ownerCurrency)). Insurer pays the rest." }
                return ""
            }()
            let payee = bill.payee.value ?? "Bill"
            let title = amount.map { "Pay \(payee), \($0)" } ?? "Pay \(payee)"
            let rowId = "bill:\(entry.id.uuidString)"
            out.append(
                ActionInput(
                    id: rowId,
                    kind: .bill,
                    title: title,
                    fromKind: "Bill",
                    fromName: payee,
                    at: Int64(entry.created.timeIntervalSince1970 * 1000),
                    dueDay: dueDay,
                    snoozedUntil: laterStore.get(rowId, today: today),
                    detail: detail,
                    target: .billPay(entryId: entry.id),
                    health: health(entry.chat?.id)?.shown ?? ""
                )
            )
        }

        let nowMs = Int64(Date.now.timeIntervalSince1970 * 1000)
        for draft in RequestedDraftStore.shared.drafts(now: nowMs) {
            let comp = Calendar.current.dateComponents(in: zone, from: Date(timeIntervalSince1970: Double(draft.at) / 1000))
            let minute = (comp.hour ?? 0) * 60 + (comp.minute ?? 0)
            out.append(ActionInput(
                id: "draft:\(draft.id)",
                kind: .replyDraft,
                title: "Reply to \(draft.name)",
                fromKind: draft.app.name,
                fromName: "",
                at: draft.at,
                dueDay: today,
                dueMinute: minute,
                target: .replyDraft(draftId: draft.id, chatId: UUID(uuidString: draft.chatId)),
                health: health(UUID(uuidString: draft.chatId))?.shown ?? ""
            ))
        }

        let region = Locale.current.region?.identifier ?? ""
        let mailApp = OrderMailDraft.hasMailApp
        for (folder, page) in store.parcelPages() where folder.state == .kept {
            let state = FolderState(folder.mails, folder.entries, zone: zone)
            let summary = OrderSummary.build(folder: folder, page: page, state: state, zone: zone)
            let copyButton = mailApp ? "" : "Copy the mail"
            if hasMailbox, page.receivedAt == nil, page.lateAt == nil, let exp = summary.expected {
                let late = OrderLate.of(
                    shop: summary.shopName,
                    expected: exp,
                    stages: summary.stages,
                    receivedAt: page.receivedAt,
                    lateAt: page.lateAt,
                    today: today,
                    zone: zone
                )
                if late.isLate, let due = late.dueDay {
                    let rowId = "shop:late:\(folder.id.uuidString)"
                    out.append(ActionInput(
                        id: rowId,
                        kind: .orderLate,
                        title: "Ask \(summary.shopName) about your order",
                        fromKind: "Order",
                        fromName: folder.shown,
                        at: Int64((summary.step.stageAt ?? folder.created).timeIntervalSince1970 * 1000),
                        dueDay: due,
                        snoozedUntil: laterStore.get(rowId, today: today),
                        primaryButton: copyButton,
                        target: .shopOrderMail(folderId: folder.id, kind: "late")
                    ))
                }
            }
            if let missing = page.missingAt, page.receivedAt == nil, page.lateAt == nil, !OrderStep.terminal.contains(summary.step.step) {
                let later = folder.mails.contains { $0.place == .inside && !$0.own && !$0.isPaper && $0.at > missing }
                if !later {
                    out.append(ActionInput(
                        id: "shop:missing:\(folder.id.uuidString)",
                        kind: .orderMissing,
                        title: "Tell \(summary.shopName) it did not come",
                        fromKind: "Order",
                        fromName: folder.shown,
                        at: Int64(missing.timeIntervalSince1970 * 1000),
                        dueDay: today,
                        primaryButton: copyButton,
                        target: .shopOrderMail(folderId: folder.id, kind: "missing")
                    ))
                }
            }
            let numbers = summary.parcels.map(\.number).filter { !$0.isEmpty }
            for entry in summary.actEntries {
                guard let m = folder.mails.first(where: { $0.id == entry.mail }), !m.own, !m.failed else { continue }
                guard !numbers.isEmpty, numbers.contains(where: { FolderCheck.has(m.text, $0) }) else { continue }
                if entry.value == "pickup", !ParcelDesk.old(parcels, folder.id, numbers, due: Day(entry.due), at: entry.at, today: today, zone) { continue }
                let trackUrl = summary.parcels.last(where: { !$0.track.url.isEmpty })?.track.url ?? ""
                let carrier = summary.carrier.isEmpty ? "The carrier" : summary.carrier
                let title: String
                switch entry.value {
                case "customs": title = "\(carrier) asks for customs"
                case "sign": title = "Sign for it"
                default:
                    let w = entry.words.trimmingCharacters(in: .whitespacesAndNewlines)
                    title = w.isEmpty ? "Pick up the parcel" : (w.hasSuffix(".") ? String(w.dropLast()) : w)
                }
                let due = Day(entry.due) ?? today
                out.append(ActionInput(
                    id: "shop:carrier:\(folder.id.uuidString):\(entry.id)",
                    kind: .carrierAsk,
                    title: title,
                    fromKind: "Order",
                    fromName: folder.shown,
                    at: Int64(entry.at.timeIntervalSince1970 * 1000),
                    dueDay: due,
                    snoozedUntil: laterStore.get("shop:carrier:\(folder.id.uuidString):\(entry.id)", today: today),
                    primaryButton: trackUrl.isEmpty ? "Done" : "",
                    target: .shopCarrierAsk(folderId: folder.id, actId: entry.id, trackUrl: trackUrl)
                ))
            }
            if page.receivedAt == nil, !OrderStep.terminal.contains(summary.step.step),
               let exp = summary.expected, exp.from <= today, today <= exp.to {
                let trackUrl = summary.parcels.last(where: { !$0.track.url.isEmpty })?.track.url ?? ""
                let rowId = "shop:parcel:\(folder.id.uuidString)"
                out.append(ActionInput(
                    id: rowId,
                    kind: .parcelToday,
                    title: "Parcel from \(summary.shopName) today",
                    fromKind: "Order",
                    fromName: folder.shown,
                    at: Int64((summary.step.stageAt ?? folder.created).timeIntervalSince1970 * 1000),
                    dueDay: today,
                    snoozedUntil: laterStore.get(rowId, today: today),
                    target: .shopParcel(folderId: folder.id, trackUrl: trackUrl)
                ))
            }
            let ret = ReturnDay.of(
                shop: summary.named,
                returns: ReturnDay.Spec.from(summary.returnsEntry),
                ordered: summary.orderedDay,
                arrived: summary.arrivedDay,
                region: region,
                today: today,
                keeping: page.keepingAt != nil
            )
            if !summary.isReceipt, ret.row, let lastDay = ret.lastDay {
                let product = summary.firstItemName.isEmpty ? folder.shown : summary.firstItemName
                out.append(ActionInput(
                    id: "shop:return:\(folder.id.uuidString)",
                    kind: .returnDay,
                    title: "Last day to return: \(product), \(ActionRules.dayText(lastDay))",
                    fromKind: "Order",
                    fromName: folder.shown,
                    at: Int64((summary.step.stageAt ?? folder.created).timeIntervalSince1970 * 1000),
                    dueDay: lastDay,
                    snoozedUntil: laterStore.get("shop:return:\(folder.id.uuidString)", today: today),
                    target: .shopReturn(folderId: folder.id, returnUrl: summary.returnUrl)
                ))
            }
        }

        let keptFolderIds = Set(store.everyFolder.filter { $0.state == .kept }.map(\.id))
        // One row for each watch, for its biggest drop.
        for (watch, drops) in ShopDesk.told(store, store.openDeals.filter { $0.laterUntil.isEmpty || $0.laterUntil <= today.iso }) where keptFolderIds.contains(watch.folderId) {
            guard let (deal, told) = WatchRules.biggest(drops, { $0.told }) else { continue }
            out.append(ActionInput(
                id: "shop:deal:\(watch.id.uuidString)",
                kind: .deal,
                title: WatchRules.turnTitle(told),
                fromKind: "Watch",
                fromName: watch.name,
                at: Int64(deal.at.timeIntervalSince1970 * 1000),
                dueDay: today,
                target: .shopDeal(watchId: watch.id, dealId: deal.id)
            ))
        }

        let running = store.priceWatches.filter { $0.isOn && keptFolderIds.contains($0.folderId) }
        if !running.isEmpty {
            let watchOf = Dictionary(uniqueKeysWithValues: store.allShopWatches.map { ($0.id, $0.groupId?.uuidString ?? "") })
            let still = WatchStill.of(watches: running.map { w in .init(id: w.id.uuidString, groupId: "", title: w.name, createdAt: Day(w.createdAt, zone).iso, stillAt: w.stillAt.map { Day($0, zone).iso } ?? "", state: w.state) },
                deals: store.allShopDeals.map { .init(watchId: watchOf[$0.watchId] ?? "", at: Day($0.at, zone).iso) }, today: today.iso)
            if still.row, let watch = running.first(where: { $0.id.uuidString == still.watchId }) {
                out.append(ActionInput(id: "shop:still:\(watch.id.uuidString)", kind: .watchStill, title: still.title, fromKind: "Watch", fromName: watch.name,
                    at: Int64(watch.createdAt.timeIntervalSince1970 * 1000), target: .shopStill(watchId: watch.id)))
            }
        }
        if giftEnabled {
            let people = store.folders.first { $0.isPeople && $0.state == .kept }.map { People.Book($0.entries, today: today, zone: zone).birthdays.map(GiftDays.known) } ?? []
            let states = store.allShopGifts.map { g in
                GiftDays.State(eventKey: g.eventKey, occasion: g.occasion, title: g.title, day: g.day, person: g.person, state: g.state)
            }
            for g in GiftDays.rows(events: giftEvents, picked: giftCalendars, states: states, today: today.iso, people: people) {
                guard let due = Day(g.dueDay) else { continue }
                out.append(ActionInput(
                    id: "shop:gift:\(g.eventKey):\(g.day)",
                    kind: .gift,
                    title: g.label,
                    fromKind: "Gift",
                    fromName: "",
                    at: Int64(Moment(due, 9 * 60).date(zone).timeIntervalSince1970 * 1000),
                    dueDay: due,
                    snoozedUntil: laterStore.get("shop:gift:\(g.eventKey):\(g.day)", today: today),
                    target: .shopGift(GiftTarget(occasion: g.occasion, title: g.title, day: g.day, eventKey: g.eventKey, person: g.person))
                ))
            }
        }
        out += ParcelDesk.rows(parcels, moment ?? Moment(Date.now, zone), region, zone)
        // Standing watch items: ONLY ACTION, BLOCKED, FAILED, and CHECK IN enter Your turn. Routine FYI stays in Watching.
        let standing = store.allStandingWatches.filter { ![.draft, .paused, .ended, .archived].contains($0.state) }
        for w in standing {
            if StandingWatchRules.isSnoozed(w.snoozedUntilDay, today: today) { continue }
            let healthName = w.folderId.flatMap(store.folder).flatMap { $0.isHealth ? $0.shown : nil } ?? ""
            let srcs = store.watchSources(for: w.id)
            let officialUrl = srcs.first { $0.slot == .official }?.url ?? ""
            let watchEvents = store.watchEvents(for: w.id).filter { !$0.dismissed }
            if w.state == .needsYou {
                for ev in watchEvents where ev.level == .action && ev.doneAt == nil {
                    let due = ev.dueDay.isEmpty ? nil : Day(String(ev.dueDay.prefix(10)))
                    out.append(ActionInput(
                        id: ev.morningKey.isEmpty ? "standingwatch:action:\(ev.id.uuidString)" : ev.morningKey,
                        kind: .watchAction,
                        title: ev.title.isEmpty ? w.title : ev.title,
                        fromKind: "Watch",
                        fromName: w.title,
                        at: Int64(ev.checkedAt.timeIntervalSince1970 * 1000),
                        dueDay: due ?? today,
                        folderId: w.folderId?.uuidString ?? "",
                        detail: ev.dueDay.isEmpty ? w.title : "\(w.title) · By \(ev.dueDay)",
                        target: .standingWatch(watchId: w.id, eventId: ev.id, url: ev.url.isEmpty ? officialUrl : ev.url),
                        health: healthName
                    ))
                }
            }
            if w.state == .blocked || srcs.contains(where: { $0.state == .blocked }) {
                let blockedUrl = srcs.first { $0.state == .blocked && !$0.url.isEmpty }?.url ?? officialUrl
                out.append(ActionInput(
                    id: "standingwatch:blocked:\(w.id.uuidString)",
                    kind: .watchBlocked,
                    title: "Site asks you to sign in",
                    fromKind: "Watch",
                    fromName: w.title,
                    at: Int64((w.lastCheckedAt ?? w.changedAt).timeIntervalSince1970 * 1000),
                    dueDay: today,
                    folderId: w.folderId?.uuidString ?? "",
                    detail: w.title,
                    target: .standingWatch(watchId: w.id, eventId: nil, url: blockedUrl),
                    health: healthName
                ))
            } else if w.state == .failed {
                out.append(ActionInput(
                    id: "standingwatch:failed:\(w.id.uuidString)",
                    kind: .watchFailed,
                    title: "Could not reach \(w.title)",
                    fromKind: "Watch",
                    fromName: w.title,
                    at: Int64((w.lastCheckedAt ?? w.changedAt).timeIntervalSince1970 * 1000),
                    dueDay: today,
                    folderId: w.folderId?.uuidString ?? "",
                    target: .standingWatch(watchId: w.id, eventId: nil, url: officialUrl),
                    health: healthName
                ))
            }
        }
        if !standing.isEmpty {
            let checkInInputs = standing.map { w in
                WatchCheckInRules.WatchInput(
                    id: w.id,
                    title: w.title,
                    kind: w.kind,
                    state: w.state,
                    snoozedUntilDay: w.snoozedUntilDay,
                    createdAt: Day(w.createdAt, zone),
                    stillAt: w.stillAt.map { Day($0, zone) }
                )
            }
            let checkInEvents = store.allWatchEvents.map { ev in
                WatchCheckInRules.EventInput(watchId: ev.watchId, level: ev.level, at: Day(ev.checkedAt, zone))
            }
            if let checkIn = WatchCheckInRules.due(watches: checkInInputs, events: checkInEvents, today: today),
               let w = standing.first(where: { $0.id == checkIn.watchId }) {
                let healthName = w.folderId.flatMap(store.folder).flatMap { $0.isHealth ? $0.shown : nil } ?? ""
                out.append(ActionInput(
                    id: "standingwatch:still:\(w.id.uuidString)",
                    kind: .watchCheckIn,
                    title: checkIn.title,
                    fromKind: "Watch",
                    fromName: w.title,
                    at: Int64(w.createdAt.timeIntervalSince1970 * 1000),
                    folderId: w.folderId?.uuidString ?? "",
                    detail: checkIn.message,
                    target: .standingWatch(watchId: w.id, eventId: nil, url: ""),
                    health: healthName
                ))
            }
        }
        let names = Dictionary(uniqueKeysWithValues: keptFolders.filter(\.isHealth).map { ($0.id.uuidString, $0.shown) })
        return ActionRules.paged(out, pages).map { i in
            guard i.health.isEmpty, let name = names[i.folderId] else { return i }
            var i = i
            i.health = name
            return i
        }
    }

    /// Keep it ends a cancel row for that term, with Undo.
    func keepCancel(_ row: ActionRow, store: Store) -> (() -> Void)? {
        guard case .subscriptionCancel(let fid, let entryId, let cancelBy) = row.input.target, let f = store.folder(fid) else { return nil }
        let key = "cancel:\(entryId):\(cancelBy)"
        let old = f.told.kept
        var told = f.told
        if !told.kept.contains(key) { told.kept.append(key) }
        f.told = told
        try? store.context.save()
        bump()
        return { [weak self] in
            if let f = store.folder(fid) { var t = f.told; t.kept = old; f.told = t; try? store.context.save() }
            self?.bump()
        }
    }

    private static func birthKey(_ entry: Int, _ day: String) -> String { "birth:\(entry):\(day)" }

    /// Done on a row, and on the same letter in a chat when the row stands for both.
    func done(_ row: ActionRow, store: Store, folders: FolderDesk, watching: WatchDesk? = nil, today: Day = Day(.now, .current)) -> (() -> Void)? {
        guard let own = ended(row.input.target, row, store, folders, watching, today) else { return nil }
        guard let twin = row.input.twin.flatMap({ ended($0, row, store, folders, watching, today) }) else { return own }
        return { own(); twin() }
    }

    private func ended(_ target: ActionTarget, _ row: ActionRow, _ store: Store, _ folders: FolderDesk, _ watching: WatchDesk?, _ today: Day) -> (() -> Void)? {
        var undo: (() -> Void)?
        switch target {
        case .folderStep(let fid, let entryId), .folderReply(let fid, let entryId):
            guard let f = store.folder(fid) else { return nil }
            if f.isPeople {
                guard let was = folders.work.tickPeople(f, entryId, true) else { return nil }
                bump()
                return { [weak self] in if let f = store.folder(fid) { folders.work.undoPeople(f, was) }; self?.bump() }
            }
            guard let doneId = folders.work.done(f, step: entryId) else { return nil }
            undo = { [weak self] in
                if let f = store.folder(fid) {
                    folders.work.untell(f, [doneId])
                }
                self?.bump()
            }
        case .birthday(let fid, let entryId, let day):
            guard let f = store.folder(fid), let d = Day(day) else { return nil }
            let key = Self.birthKey(entryId, day)
            var t = f.told
            t.move(key, to: d.plus(days: 1)); f.told = t
            try? store.context.save()
            undo = { [weak self] in
                if let f = store.folder(fid) { var t = f.told; t.moved[key] = nil; f.told = t; try? store.context.save() }
                self?.bump()
            }
        case .healthMedicine(let fid, let entryId, let stage):
            guard let f = store.folder(fid) else { return nil }
            if stage == "collect" {
                guard let old = folders.work.markCollected(f, entryId: entryId, on: today) else { return nil }
                undo = { [weak self] in
                    if let f = store.folder(fid) {
                        Task { await folders.work.undo(f, entries: [old]) }
                    }
                    self?.bump()
                }
            } else {
                guard let prev = folders.work.markOrdered(f, entryId: entryId, on: today) else { return nil }
                undo = { [weak self] in
                    if let f = store.folder(fid) {
                        folders.work.restoreHealthOrdered(f, entry: prev.old, healthOrdered: prev.wasOrdered)
                    }
                    self?.bump()
                }
            }
        case .shopParcel(let fid, _):
            // Clearing a day row only ends the row: received comes only from I have it.
            guard let f = store.folder(fid), let page = store.shopPage(for: fid) else { return nil }
            let summary = OrderSummary.build(folder: f, page: page, state: FolderState(f.mails, f.entries))
            let last = summary.expected?.to ?? today
            laterStore.set(row.id, until: last.plus(days: 1))
            undo = { [weak self] in
                self?.laterStore.set(row.id, until: nil)
                self?.bump()
            }
        case .folderSilence(let fid, _):
            guard let f = store.folder(fid) else { return nil }
            let back = folders.work.notNeeded(f)
            undo = { [weak self] in
                back()
                self?.bump()
            }
        case .letterStep(let entryId, let idx, _):
            guard let e = fetchEntry(entryId, in: store) else { return nil }
            guard let changed = LetterBook(store: store).change(e, { $0.did([idx], today) }) else { return nil }
            let prevItemDone = idx < changed.was.letter.items.count ? changed.was.letter.items[idx].doneOn : nil
            let prevCardDone = changed.was.doneOn
            undo = { [weak self] in
                if let cur = Self.fetchEntry(entryId, in: store) {
                    _ = LetterBook(store: store).change(cur) { note in
                        var updated = note
                        if idx < updated.letter.items.count {
                            updated.letter.items[idx].doneOn = prevItemDone
                        }
                        updated.doneOn = prevCardDone
                        return updated
                    }
                }
                self?.bump()
            }
        case .billPay(let entryId):
            guard let e = fetchEntry(entryId, in: store), let back = folders.paid(e) else { return nil }
            undo = { [weak self] in back(); self?.bump() }
        case .shopOrderMail(let fid, let kind):
            guard kind == "missing", let page = store.shopPage(for: fid) else { return nil }
            let prev = page.missingAt
            page.missingAt = nil
            try? store.context.save()
            undo = { [weak self] in
                if let p = store.shopPage(for: fid) {
                    p.missingAt = prev
                    try? store.context.save()
                }
                self?.bump()
            }
        case .shopCarrierAsk(let fid, let actId, _):
            guard let f = store.folder(fid), let idx = f.entries.firstIndex(where: { $0.id == actId }), f.entries[idx].fix != .gone else { return nil }
            let old = f.entries[idx]
            var all = f.entries
            all[idx].fix = .gone
            all[idx].fixed = .now
            f.entries = all
            f.settle()
            try? store.context.save()
            undo = { [weak self] in
                if let f = store.folder(fid), let i = f.entries.firstIndex(where: { $0.id == actId }) {
                    var a = f.entries
                    a[i] = old
                    f.entries = a
                    f.settle()
                    try? store.context.save()
                }
                self?.bump()
            }
        case .standingWatch(let watchId, let eventId, _):
            if let eventId, let ev = store.watchEvent(eventId) {
                let prevDone = ev.doneAt
                let prevRead = ev.readAt
                let now = Date.now
                ev.doneAt = now
                ev.readAt = ev.readAt ?? now
                if let w = store.standingWatch(watchId) {
                    let partial = WatchDesk.recalculateWatchState(w, store: store, today: today, now: now)
                    watching?.setPartialFailure(partial, for: watchId)
                }
                try? store.context.save()
                watching?.bump()
                undo = { [weak self, weak watching] in
                    if let cur = store.watchEvent(eventId) {
                        let undoNow = Date.now
                        cur.doneAt = prevDone
                        cur.readAt = prevRead
                        if let w = store.standingWatch(watchId) {
                            let partial = WatchDesk.recalculateWatchState(w, store: store, today: today, now: undoNow)
                            watching?.setPartialFailure(partial, for: watchId)
                        }
                        try? store.context.save()
                        watching?.bump()
                    }
                    self?.bump()
                }
            } else {
                return nil
            }
        default:
            return nil
        }

        bump()
        return undo
    }

    /// Later on a row: what ends today comes back at 18:00, and all else tomorrow.
    func later(_ row: ActionRow, store: Store, folders: FolderDesk, now: Moment = Moment(.now, .current)) -> (() -> Void)? {
        let back = MorningNotice.later(row.input.dueDay, now)
        var undo: (() -> Void)?
        switch row.input.target {
        case .folderStep(let fid, let entryId), .folderReply(let fid, let entryId):
            guard let f = store.folder(fid) else { return nil }
            let about = row.input.dueDay.map { "turn:\(entryId):\($0.iso)" } ?? "step:\(entryId)"
            let prevMoved = f.told.moved
            let movedResult = folders.work.later(f, [about])
            let prevSnooze = laterStore.raw(row.id)
            if movedResult == prevMoved {
                laterStore.set(row.id, until: back)
            }
            undo = { [weak self] in
                if let f = store.folder(fid) {
                    folders.work.moved(f, prevMoved)
                }
                self?.laterStore.put(row.id, prevSnooze)
                self?.bump()
            }
        case .healthMedicine(let fid, let entryId, _):
            guard let f = store.folder(fid) else { return nil }
            let about = row.input.dueDay.map { "med:\(entryId):\($0.iso)" } ?? "med:\(entryId)"
            let prevMoved = f.told.moved
            let prevSnooze = laterStore.raw(row.id)
            _ = folders.work.later(f, [about])
            laterStore.set(row.id, until: back)
            undo = { [weak self] in
                if let f = store.folder(fid) {
                    folders.work.moved(f, prevMoved)
                }
                self?.laterStore.put(row.id, prevSnooze)
                self?.bump()
            }
        case .folderSilence(let fid, let about):
            guard let f = store.folder(fid) else { return nil }
            let prevMoved = f.told.moved
            folders.work.later(f, [about])
            undo = { [weak self] in
                if let f = store.folder(fid) {
                    folders.work.moved(f, prevMoved)
                }
                self?.bump()
            }
        case .shopOrderMail, .letterStep, .billPay:
            let prev = laterStore.raw(row.id)
            laterStore.set(row.id, until: back)
            undo = { [weak self] in
                self?.laterStore.put(row.id, prev)
                self?.bump()
            }
        case .standingWatch:
            let prev = laterStore.raw(row.id)
            laterStore.set(row.id, until: back)
            undo = { [weak self] in
                self?.laterStore.put(row.id, prev)
                self?.bump()
            }
        default:
            return nil
        }

        bump()
        return undo
    }

    /// Later on a notice, for all that it `shown`: each by its id with the day it ends or blank, see `MorningBell.read`.
    func later(shown: [String: String], store: Store, folders: FolderDesk, now: Moment) {
        let ids = shown.keys.map { id in (id: id, parts: id.split(separator: ":", maxSplits: 2).map(String.init)) }
        let own = ids.filter { $0.parts.count == 3 && $0.parts[0] == "folder" && !$0.parts[2].hasPrefix("cancel:") }
        for (folder, l) in own.grouped(by: { $0.parts[1] }) { if let f = UUID(uuidString: folder).flatMap(store.folder) { folders.work.later(f, l.map { $0.parts[2] }) } }
        for (id, day) in shown where !own.contains(where: { $0.id == id }) { laterStore.set(id, until: MorningNotice.later(Day(day), now)) }
        bump()
    }

    func dismissDraft(_ row: ActionRow) {
        guard case .replyDraft(let id, _) = row.input.target else { return }
        RequestedDraftStore.shared.remove(id)
        bump()
    }

    func markOrderReceived(_ row: ActionRow, shop: ShopDesk) -> (() -> Void)? {
        let fid: UUID
        switch row.input.target {
        case .shopParcel(let id, _), .shopOrderMail(let id, _): fid = id
        default: return nil
        }
        guard let folder = shop.app.store.folder(fid), let undo = shop.markReceived(folder) else { return nil }
        bump()
        return { [weak self] in
            undo()
            self?.bump()
        }
    }

    func markOrderKeeping(_ row: ActionRow, store: Store) -> (() -> Void)? {
        guard case .shopReturn(let fid, _) = row.input.target,
              let page = store.shopPage(for: fid) else { return nil }
        let prev = page.keepingAt
        page.keepingAt = .now
        try? store.context.save()
        bump()
        return { [weak self] in
            if let p = store.shopPage(for: fid) {
                p.keepingAt = prev
                try? store.context.save()
            }
            self?.bump()
        }
    }

    /// Moves all drops of the row's watch to tomorrow, so that the next one does not take the place of the first.
    func snoozeDeal(_ row: ActionRow, store: Store, today: Day = Day(.now, .current)) -> (() -> Void)? {
        guard case .shopDeal(let watch, _) = row.input.target else { return nil }
        let ids = Set(store.pages(of: watch).map(\.id)), before = store.openDeals.filter { ids.contains($0.watchId) }.map { ($0, $0.laterUntil) }
        guard !before.isEmpty else { return nil }
        for (d, _) in before { d.laterUntil = today.plus(days: 1).iso }
        try? store.context.save()
        bump()
        return { [weak self] in
            for (d, was) in before { d.laterUntil = was }
            try? store.context.save()
            self?.bump()
        }
    }

    @discardableResult
    func resolveGate(_ row: ActionRow, answer: Approval.Answer, chats: [ChatModel]) -> Bool {
        guard case .chatGate(let gateId, _, _) = row.input.target else { return false }
        guard let chat = chats.first(where: { $0.approval?.id == gateId }) else { return false }
        chat.resolve(answer)
        bump()
        return true
    }

    func goOnRun(_ row: ActionRow, router: Router) {
        guard case .runStop(let number, let chatId) = row.input.target else { return }
        if let a = router.timetable[number], router.timetable.reply(to: a) { bump(); return }
        if let chatId, router.open(ref: chatId.uuidString) {
            bump()
            return
        }
        if let a = router.timetable[number] {
            if let c = router.timetable.start(a, .person) {
                router.open(c)
            } else {
                router.path.append(.run(a.number))
            }
        }
        bump()
    }

    func sync(board: ActionBoard) {
        let next = TurnBadge.State(count: board.count, overdue: board.overdueCount)
        let prev = TurnBadge.load()
        TurnBadge.save(next)
        if prev != next {
            WidgetCenter.shared.reloadTimelines(ofKind: "home")
        }
        Notices.center.setBadge(board.count)
    }

    private func fetchEntry(_ id: UUID, in store: Store) -> Entry? {
        Self.fetchEntry(id, in: store)
    }

    private static func fetchEntry(_ id: UUID, in store: Store) -> Entry? {
        try? store.context.fetch(FetchDescriptor<Entry>(predicate: #Predicate { $0.id == id })).first
    }
}
