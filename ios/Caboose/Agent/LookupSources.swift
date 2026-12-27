import Foundation
import SwiftData

/// The extra stores beside folders and calendar on the iPhone: folders, letters and orders in SwiftData.
nonisolated enum LookupSources {
    static let folderUnread = "Folders not read."
    static let letterUnread = "Letters not read."
    static let orderUnread = "Orders not read."

    enum Loaded<T: Sendable>: Sendable {
        case read(T)
        case unread(String)
    }

    /// What the app lock lets this chat see, taken from the real lock on the main actor.
    struct Access: Sendable {
        var on = true, canLock = false, shut = false
        var about: UUID? = nil
        /// The folders that each chat is on.
        var chats: [UUID: Set<UUID>] = [:]
        func locked(_ id: UUID) -> Bool { on && canLock && (shut || about != id) }
        @MainActor static func of(_ lock: AppLock, about: UUID?, links: FolderLinks? = nil) -> Access {
            Access(on: lock.isOn(), canLock: lock.canUseDeviceLock, shut: lock.isShut, about: about, chats: links?.chats ?? [:])
        }
    }

    struct LetterSource: Sendable {
        let id: UUID, note: LetterNote
        /// Its chat is on a health folder that is locked, or the chat cannot be told.
        let locked: Bool
    }

    struct OrderPage: Sendable {
        let folderId: UUID, shop: String, number: String
        let receivedAt: Date?, keepingAt: Date?
    }

    struct Snapshot: Sendable {
        let folders: Loaded<[LookupFolder]>
        let letters: Loaded<[LetterSource]>
        let orders: Loaded<[OrderPage]>
        let lockedHealth: Set<UUID>
        let healthIds: Set<UUID>
        let removedHealth: Set<UUID>
        /// The folders about health while the lock is on, also when it is open now: a card stays in the chat, so it is saved without their words.
        var closes: Set<UUID> = []
        var trips: Set<UUID> = []
    }

    struct Rows: Sendable {
        let entries: [DayLookup.Entry]
        let folderRead: Moments.Read
        let extra: [String: Moments.Read]
    }

    /// Reads and decodes the stores off the main actor, once for a whole lookup call.
    @concurrent static func snapshot(container: ModelContainer, zone: TimeZone, now: Date = .now, access: Access,
                                     before: (@Sendable (String) async throws -> Void)? = nil) async throws -> Snapshot {
        let context = ModelContext(container)
        let folders: Loaded<[LookupFolder]>
        var healthIds: Set<UUID> = [], removedHealth: Set<UUID> = [], trips: Set<UUID> = []
        do {
            if let before { try await before("folder") }
            let all = try context.fetch(FetchDescriptor<Folder>(sortBy: [SortDescriptor(\.created, order: .reverse)]))
            healthIds = Set(all.filter(\.isHealth).map(\.id))
            removedHealth = Set(all.filter { $0.isHealth && $0.state == .removed }.map(\.id))
            trips = Set(all.filter { $0.kindName == Folder.tripKind }.map(\.id))
            let kept = all.filter { $0.state == .kept }, closed = all.filter { $0.state == .closed }
            folders = .read((kept + closed).map { f in
                let state = FolderState(f.mails, f.entries, zone: zone, cancels: f.told.cancels)
                return LookupFolder(id: f.id, shown: f.shown, isHealth: f.isHealth, created: f.created, state: state, name: f.name,
                                    planned: TripStops.planned(state.dayTrip, f.entries))
            })
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            return Snapshot(folders: .unread(folderUnread), letters: .unread(letterUnread),
                            orders: .unread(orderUnread), lockedHealth: [], healthIds: [], removedHealth: [])
        }
        guard case .read = folders else {
            return Snapshot(folders: .unread(folderUnread), letters: .unread(letterUnread),
                            orders: .unread(orderUnread), lockedHealth: [], healthIds: [], removedHealth: [])
        }
        let lockedHealth = Set(healthIds.filter { access.locked($0) })
        let letters: Loaded<[LetterSource]>
        do {
            if let before { try await before("letter") }
            let kind = Entry.Kind.letter.rawValue
            let all = try context.fetch(FetchDescriptor<Entry>(predicate: #Predicate { $0.kindName == kind }))
            letters = .read(all.compactMap { e in
                // A folder that was deleted locks nothing. When the folders cannot be read, no letter is told, see above.
                let locked = e.chat.map { !(access.chats[$0.id] ?? []).isDisjoint(with: lockedHealth.union(removedHealth)) } ?? (access.on && access.canLock)
                return LetterNote(e.text).map { LetterSource(id: e.id, note: $0, locked: locked) }
            })
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            letters = .unread(letterUnread)
        }
        let orders: Loaded<[OrderPage]>
        do {
            if let before { try await before("order") }
            let all = try context.fetch(FetchDescriptor<ShopPage>(predicate: #Predicate { $0.role == "order" && $0.kind == "order" }))
            orders = .read(all.map { OrderPage(folderId: $0.folderId, shop: $0.shop, number: $0.number,
                                               receivedAt: $0.receivedAt, keepingAt: $0.keepingAt) })
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            orders = .unread(orderUnread)
        }
        return Snapshot(folders: folders, letters: letters, orders: orders, lockedHealth: lockedHealth,
                        healthIds: healthIds, removedHealth: removedHealth, closes: access.on && access.canLock ? healthIds : [], trips: trips)
    }

    @MainActor static func snapshot(store: Store, zone: TimeZone, now: Date = .now, access: Access,
                                    before: (@Sendable (String) async throws -> Void)? = nil) async throws -> Snapshot {
        try await snapshot(container: store.container, zone: zone, now: now, access: access, before: before)
    }

    private static func letterRows(_ letters: [LetterSource], snapshot: Snapshot) -> [Moments.Row] {
        guard case .read(let folders) = snapshot.folders else { return [] }
        let allEntries = folders.flatMap(\.entries), known = snapshot.healthIds.union(folders.map(\.id))
        var out: [Moments.Row] = []
        for source in letters {
            let note = source.note
            guard note.doneOn == nil else { continue }
            // One that is only in a chat is as secret as that chat. One that was kept in a folder is told as what the folder holds, until that is removed.
            let kept = note.kept ? note.home.flatMap { known.contains($0) ? $0 : nil } : nil
            let secret = if let kept { snapshot.removedHealth.contains(kept) }
                else { source.locked || note.home.map { snapshot.removedHealth.contains($0) || snapshot.lockedHealth.contains($0) } == true }
            for i in note.letter.items {
                if i.doneOn != nil { continue }
                guard [.todo, .may, .appointment, .day].contains(i.kind) else { continue }
                if i.kind != .day, !i.open { continue }
                guard let day = i.day else { continue }
                let value = i.value.isEmpty ? day.iso : i.value
                if note.kept, allEntries.contains(where: { $0.letter == source.id && ($0.value == value || $0.was == value) }) { continue }
                let sure = i.sure
                out.append(Moments.Row(
                    from: "letter", name: secret ? "" : note.letter.sender,
                    kind: i.kind == .appointment ? "event" : "deadline",
                    what: secret ? "" : (i.words.isEmpty ? "Letter" : i.words), role: i.kind.rawValue,
                    start: value, zone: "", zoneFrom: "guessed", place: secret ? "" : i.place,
                    state: sure ? "sure" : "unchecked", doubt: sure ? "" : i.doubt.rawValue, grounded: true, secret: secret, folderId: note.kept ? note.home : nil))
            }
        }
        return out
    }

    private static func orderRows(_ orders: [OrderPage], snapshot: Snapshot, zone: TimeZone, now: Date) -> [Moments.Row] {
        guard case .read(let folders) = snapshot.folders else { return [] }
        let byId = Dictionary(uniqueKeysWithValues: folders.map { ($0.id, $0) })
        var out: [Moments.Row] = []
        let today = Day(now, zone)
        for page in orders {
            guard let w = byId[page.folderId] else { continue }
            let state = w.state
            let stages = state.timeline.filter { $0.kind == .stage && $0.current }
            let delivered = page.receivedAt != nil || stages.contains { $0.value == "delivered" }
            let live = state.timeline.filter { [.expect, .act, .returns].contains($0.kind) && ($0.current || !$0.sure) }
            // The shop stands only in the app's own name; a name the person gave is the order's title.
            let name = MailText.header(w.shown), own = MailText.header(w.name)
            let named = ShopName.inName(own)
            let shop = named.isEmpty ? (page.shop.isEmpty ? "" : ShopName.of(page.shop)) : named
            let parts = own.split(separator: ":", maxSplits: 1, omittingEmptySubsequences: false)
            let after = name != own ? name : parts.count > 1 ? parts[1].trimmingCharacters(in: .whitespaces) : ""
            let item = after.isEmpty || after == page.number ? "" : after
            let base = item.isEmpty ? (shop.isEmpty ? "Order" : shop) : item
            let rowName = shop.isEmpty ? name : shop
            var seen = Set<FolderEntry.Kind>()
            for e in live {
                if !e.sure, e.doubt == .new { continue }
                let speaker = w.state.mail(e).map { FolderPapers.speaker($0, w.state.mails).text }
                func grounded(_ start: String) -> Bool { e.sure || (speaker.map { PlanCheck.dayIn(start, $0) } ?? true) }
                if e.kind != .returns, !grounded(e.kind == .expect ? e.value : e.due) { continue }
                guard seen.insert(e.kind).inserted else { continue }
                let stateName = e.sure ? "sure" : "unchecked"
                let doubt = e.sure ? "" : (e.doubt?.rawValue ?? "")
                switch e.kind {
                case .expect:
                    if delivered { continue }
                    guard FolderCheck.date(e.value) != nil else { continue }
                    let end = FolderCheck.date(e.due) != nil && String(e.due.prefix(10)) != String(e.value.prefix(10)) ? e.due : ""
                    out.append(Moments.Row(from: "order", name: rowName, kind: "window",
                        what: e.words.isEmpty ? "\(base) delivery" : e.words, role: "delivery",
                        start: e.value, end: end, zone: "", zoneFrom: "guessed", state: stateName, doubt: doubt,
                        grounded: grounded(e.value), folderId: w.id, entryId: e.id))
                case .act:
                    if delivered { continue }
                    guard FolderCheck.date(e.due) != nil else { continue }
                    let what: String = if !e.words.isEmpty { e.words } else {
                        switch e.value {
                        case "pickup": "Pick up \(base)"
                        case "customs": "Pay customs for \(base)"
                        case "sign": "Sign for \(base)"
                        default: "\(base) needs you"
                        }
                    }
                    out.append(Moments.Row(from: "order", name: rowName, kind: "deadline", what: what,
                        role: "deadline", start: e.due, zone: "", zoneFrom: "guessed", state: stateName, doubt: doubt,
                        grounded: grounded(e.due), folderId: w.id, entryId: e.id))
                case .returns:
                    if page.keepingAt != nil { continue }
                    let ordered = stages.filter { $0.value == "ordered" }.min { ($0.at, $0.id) < ($1.at, $1.id) }.map { Day($0.at, zone).iso } ?? Day(w.created, zone).iso
                    let deliveredStage = stages.filter { $0.value == "delivered" }.max { ($0.at, $0.id) < ($1.at, $1.id) }.map { Day($0.at, zone).iso } ?? ""
                    let arrived = page.receivedAt.map { Day($0, zone).iso } ?? deliveredStage
                    let spec = ReturnDay.Spec.from(e)
                    let ret = ReturnDay.of(shop: shop, returns: spec, ordered: Day(ordered), arrived: arrived.isEmpty ? nil : Day(arrived),
                                           region: Locale.current.region?.identifier ?? "", today: today, keeping: page.keepingAt != nil)
                    if let last = ret.lastDay {
                        out.append(Moments.Row(from: "order", name: rowName, kind: "deadline", what: "Return \(base)",
                            role: "return", start: last.iso, zone: "", zoneFrom: "guessed", state: stateName, doubt: doubt,
                            folderId: w.id, entryId: e.id))
                    }
                default: break
                }
            }
        }
        return out
    }

    /// Builds all rows for one lookup from the snapshot, using its folders once for folder, letter and order rows.
    static func rows(_ snapshot: Snapshot, zone: TimeZone, now: Date) -> Rows {
        let folders: [LookupFolder] = if case .read(let list) = snapshot.folders { list } else { [] }
        let entries = DayLookup.entries(folders, zone: zone)
        let orders: [OrderPage] = if case .read(let list) = snapshot.orders { list } else { [] }
        let orderIds = Set(orders.map(\.folderId))
        let folderRows = entries.filter { ($0.folderId.map { !orderIds.contains($0) } ?? true) && $0.doubt != "new" && $0.grounded }.map(Moments.of)
        let folderRead: Moments.Read = switch snapshot.folders {
        case .unread(let why): .unread(why)
        case .read: .rows(folderRows)
        }
        var extra: [String: Moments.Read] = [:]
        extra["letter"] = switch snapshot.letters {
        case .unread(let why): .unread(why)
        case .read(let list): .rows(letterRows(list, snapshot: snapshot))
        }
        extra["order"] = switch snapshot.orders {
        case .unread(let why): .unread(why)
        case .read(let list): .rows(orderRows(list, snapshot: snapshot, zone: zone, now: now))
        }
        return Rows(entries: entries, folderRead: folderRead, extra: extra)
    }
}
