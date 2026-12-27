import CoreLocation
import UIKit
import UserNotifications
import WidgetKit

/// Shows the notices of `Ahead`. iOS shows what is planned without Caboose, so all of it is worked out from the store each time that
/// `PlannedNotices` brings iOS in line, which is at every change of a folder, every start and every return to the app. `stand` puts right what
/// is shown already, and `planned` gives what is still to come. No mailbox and no server is asked.
enum AheadBell {
    nonisolated static let front = "ahead:", done = "aheaddone", closed = "ahead closed", undo = "ahead undo", way = "ahead way", ticket = "ahead ticket", list = "ahead list"
    /// The answers to the question of an evening, see `AheadAsk`: a button with its words behind this, or what was typed.
    nonisolated static let pick = "ahead pick:", typed = "ahead typed"
    nonisolated private static let asks = front + "asks:"
    /// The questions whose buttons iOS knows by now, as the names of their kinds.
    private static var asking: Set<String> = []
    /// The notice at the place, which iOS shows by itself. It is not one that is planned for a time.
    nonisolated static let arrived = "arrived:"
    /// One that names the place.
    nonisolated private static let there = arrived + "there:"
    nonisolated private static let until = "until"
    nonisolated private static let evening = front + "evening:", morning = front + "today:", go = front + "go:", stack = front + "all", told = "ahead"
    private static var center: any NoticeCenter { Notices.center }
    /// What is still to pack for the trip `folder`, for the notice of the evening before.
    struct Pack: Equatable, Sendable { let folder: UUID, line: String }
    /// By the day on which the trip begins. `stand` finds it out, and `planned` comes after it.
    private static var packs: [Day: Pack] = [:]

    // MARK: What was said

    /// What this iPhone planned, showed and saw put away. It is of this iPhone alone, so it is not in the backup.
    struct Memory: Codable, Equatable {
        /// A notice that iOS has, by its name. `day` is that of an evening or a morning, `mark` what it says.
        struct Bell: Codable, Equatable { var id: String, at: Date, keys: [String], day = "", mark: String }
        /// What was said: `said` by the time to go, `named` by an evening that rang, on `days`, and `told` by a morning. `gone` is what is not to
        /// be said any more.
        var said: Set<String> = [], gone: Set<String> = [], days: Set<String> = [], named: Set<String> = [], told: Set<String> = [], plan: [Bell] = [], shown: [Bell] = []
        /// When the time to go was said, in minutes, by its key. Nil from a version before it.
        var rang: [String: Int]?

        /// iOS has shown what was planned until `now`, so it was said.
        mutating func caughtUp(_ now: Date) {
            for b in plan where b.at <= now { say(b) }
            plan.removeAll { $0.at <= now }
        }
        /// `aloud`: it rang. An evening notice that is only worded anew names nothing, because nobody heard of it.
        mutating func say(_ b: Bell, aloud: Bool = true) {
            if b.id.hasPrefix(evening) { days.insert(b.day); if aloud { named.formUnion(b.keys) } } else if b.id.hasPrefix(morning) { told.formUnion(b.keys) } else {
                said.formUnion(b.keys)
                // The name has the time that the notice was for, and what was said first counts.
                if let t = Int(b.id.dropFirst(go.count)) { rang = Dictionary(b.keys.map { ($0, t) }) { a, _ in a }.merging(rang ?? [:]) { _, first in first } }
            }
            shown = shown.filter { $0.id != b.id } + [b]
        }
        /// What was said of a flight while only its boarding was known counts for its departure, see `Ahead.carried`.
        mutating func carry(_ all: [Ahead.One]) {
            said = Ahead.carried(all, said); gone = Ahead.carried(all, gone); named = Ahead.carried(all, named); told = Ahead.carried(all, told)
            for o in all { if let w = o.was, let t = rang?[w], rang?[o.key] == nil { rang?[o.key] = t } }
        }
        /// Forgets what is over for days.
        mutating func tidy(_ now: Date, _ zone: TimeZone) {
            let first = Int(now.timeIntervalSince1970) / 60 - 3 * 1_440, day = Day(now, zone).plus(days: -3).iso
            func fresh(_ k: String) -> Bool { k.split(separator: ":").last.flatMap { Int($0) }.map { $0 >= first } ?? false }
            said = said.filter(fresh); gone = gone.filter(fresh); named = named.filter(fresh); told = told.filter(fresh); days = days.filter { $0 >= day }
            shown.removeAll { $0.at < now - 3 * 86_400 }
            rang = rang?.filter { said.contains($0.key) }
        }
    }
    private static func memory(_ app: AppModel) -> Memory { app.defaults.data(forKey: told).flatMap { try? JSONDecoder().decode(Memory.self, from: $0) } ?? Memory() }
    private static func keep(_ m: Memory, _ app: AppModel) { if m != memory(app), let d = try? JSONEncoder().encode(m) { app.defaults.set(d, forKey: told) } }

    /// The bookings with the time to leave. A new travel time does not bring a notice once more.
    static func filled(_ app: AppModel, _ now: Date, all: Bool = false) -> [Ahead.One] { filled(app, now, app.folders.moments(all: all)) }
    static func filled(_ app: AppModel, _ now: Date, _ moments: [Ahead.One]) -> [Ahead.One] {
        var m = memory(app)
        m.caughtUp(now); m.carry(moments)
        return app.leave.filled(moments.map { o in
            var o = o
            if m.said.contains(o.key), let t = m.rang?[o.key], Double(t * 60) <= now.timeIntervalSince1970 { o.rang = Date(timeIntervalSince1970: Double(t * 60)) }
            return o
        }, now)
    }
    /// Gives the home screen the bookings of the next days, as kind and time.
    static func home(_ app: AppModel, _ now: Date) {
        let next = DayList.glances(DayList.glances(filled(app, now, all: true), now, .current), parcels: app.parcels.glances(), now)
        guard next != TurnBadge.next() else { return }
        TurnBadge.write(next: next)
        WidgetCenter.shared.reloadTimelines(ofKind: "home")
    }
    /// What the notice with `i` is about.
    static func one(_ i: Info, _ app: AppModel) -> Ahead.One? {
        let l = app.folders.moments().filter { $0.folder == i.folder && $0.key == i.keys.first }
        // The booking was told anew since the notice came: then its time says which one it is, when only one has it.
        return l.first { $0.card.sources.contains(i.entry) } ?? (l.count == 1 ? l[0] : nil)
    }

    // MARK: What stands now

    /// Brings what is shown in line with the store: a notice that is no longer right goes, one that says something else now says it without a
    /// sound, and one that is due and was never said comes at once.
    static func stand(_ app: AppModel, _ all: [Ahead.One], now: Date) async {
        guard let there = await center.shown()?.filter({ $0.hasPrefix(front) }) else { return }
        await arrivals(app, now)
        packs = await PackDesk(app).still(now)
        let zone = TimeZone.current, today = Day(now, zone), tomorrow = today.plus(days: 1)
        var m = memory(app)
        m.caughtUp(now); m.carry(all)
        // The clock was put back to before a notice: it is still to come.
        let ahead = Set(Ahead.starts(all).filter { now < $0.value }.keys)
        func after(_ d: Day) -> Set<String> { Set(all.filter { Day($0.card.at, zone) > d }.map(\.key)) }
        m.said.subtract(ahead); m.gone.subtract(ahead); m.days = m.days.filter { $0 <= tomorrow.iso }; m.named.subtract(after(tomorrow)); m.told.subtract(after(today))
        // What has begun without a word of ours is not said any more, such as that of a folder made in the evening of its day.
        m.gone.formUnion(all.filter { $0.card.timed && $0.card.at <= now && !m.said.contains($0.key) && !m.told.contains($0.key) }.map(\.key))

        // It rings for what it names for the first time, also when that was read after 18:00.
        var fresh = Ahead.isEvening(Moment(now, zone)) ? Ahead.eveningOf(all, tomorrow, zone).flatMap { m.named.isSuperset(of: $0.of.map(\.key)) ? nil : $0 } : nil
        if let say = fresh, !m.days.contains(tomorrow.iso) {
            // The last version had an evening notice for each folder. What it said today is not said once more.
            for f in app.store.folders { app.folders.work.caughtUp(f, now: now) }
            if app.store.folders.contains(where: { f in f.told.said.contains { k, d in d == today.iso && ["booking:", "appointment:", "trip:eve:"].contains { k.hasPrefix($0) } } }) {
                m.days.insert(tomorrow.iso); m.named.formUnion(say.of.map(\.key)); fresh = nil
            }
        }
        if let say = fresh { await post(bell(say, evening, tomorrow, at: now), say, sound: true, &m) }
        for id in there where id.hasPrefix(evening) && (fresh == nil || id != evening + tomorrow.iso) {
            let day = String(id.dropFirst(evening.count))
            if day == today.iso || day == tomorrow.iso, let d = Day(day), let say = Ahead.eveningOf(all, d, zone, today: d == today), now < say.until {
                offer(say, d)
                let b = bell(say, evening, d, at: now)
                if m.shown.first(where: { $0.id == id })?.mark != b.mark { await post(b, say, sound: false, &m) }
            } else { center.drop(shown: [id]) }
        }

        let way = Ahead.go(all, now, zone, gone: m.gone, said: m.said, named: m.named)
        await line(there.filter { $0.hasPrefix(go) }, way, way.map { bell($0, go, nil, at: now) }, m.said, &m)
        let rest = Ahead.morning(all, now, zone, named: m.named, said: m.said, gone: m.gone, told: m.told)
        await line(there.filter { $0.hasPrefix(morning) }, rest, rest.map { bell($0, morning, today, at: now) }, m.told, &m)
        m.tidy(now, zone)
        keep(m, app)
    }
    /// Brings the notices `there` of one kind in line with `say`. It rings for what is not in `known`.
    private static func line(_ there: [String], _ say: Ahead.Say?, _ b: Memory.Bell?, _ known: Set<String>, _ m: inout Memory) async {
        guard let say, let b else { center.drop(shown: there); return }
        let new = !known.isSuperset(of: b.keys)
        if new || !there.isEmpty, new || !there.contains(b.id) || m.shown.first(where: { $0.id == b.id })?.mark != b.mark { await post(b, say, sound: new && !say.quiet, &m) }
        center.drop(shown: there.filter { $0 != b.id })
    }
    private static func post(_ b: Memory.Bell, _ say: Ahead.Say, sound: Bool, _ m: inout Memory) async {
        let c = content(say, b)
        if !sound { c.sound = nil; c.interruptionLevel = .passive }
        if await center.add(UNNotificationRequest(identifier: b.id, content: c, trigger: nil)) { m.say(b, aloud: sound) }
    }

    // MARK: What is to come

    private static var coming: [Memory.Bell] = []
    /// The notices from `now` on, if nothing changes.
    static func planned(_ all: [Ahead.One], _ app: AppModel, now: Date) -> [Planned] {
        let zone = TimeZone.current, m = { var m = memory(app); m.carry(all); return m }(), over = m.named.union(m.told).union(m.gone), times = Ahead.times(all, now, zone, named: over)
        let evenings = times.evenings.compactMap { day in Ahead.eveningOf(all, day, zone).map { ($0, bell($0, evening, day, at: Moment(day.plus(days: -1), Ahead.evening).date(zone))) } }
        // What an evening of the plan names was heard of by the time to go.
        let named = m.named.union(evenings.flatMap(\.1.keys))
        let mornings = times.mornings.compactMap { day in
            let at = Moment(day, Ahead.morning).date(zone)
            return Ahead.morning(all, at, zone, named: named, said: m.said, gone: m.gone).map { ($0, bell($0, morning, day, at: at)) }
        }
        let goes = times.goes.compactMap { at in Ahead.go(all, at, zone, named: named).map { ($0, bell($0, go, nil, at: at)) } }
        let bells = evenings + mornings + goes
        coming = bells.map(\.1)
        return bells.sorted { $0.1.at < $1.1.at }.enumerated().map { n, both in
            let (say, b) = both
            var p = Planned(id: b.id, at: b.at, content: content(say, b))
            #if DEBUG
            p.turn = n + 1
            #endif
            // The time to go is that of the booking, wherever the iPhone is by then. The evening is that of the iPhone.
            p.zone = b.day.isEmpty ? zone : nil
            return p
        }
    }
    /// iOS took the notices `ids`. Once their time is over, they were said.
    static func planned(_ ids: Set<String>, _ app: AppModel) {
        let now = app.folders.now()
        var m = memory(app)
        m.plan = m.plan.filter { p in p.at <= now && !coming.contains { $0.id == p.id } } + coming.filter { ids.contains($0.id) }
        keep(m, app)
    }

    private static func bell(_ say: Ahead.Say, _ kind: String, _ day: Day?, at: Date) -> Memory.Bell {
        let alert = say.of.map(\.alert).min() ?? at
        return .init(id: kind + (day?.iso ?? "\(Int(alert.timeIntervalSince1970) / 60)"), at: at, keys: say.of.map(\.key), day: day?.iso ?? "",
                     mark: ([say.title, say.text, say.head, say.locked, say.lockedText] + (kind == evening ? [day.flatMap { packs[$0]?.line }].compactMap(\.self) : []) + (asked(say, day).map { [$0] } ?? []) + say.of.map { "\($0.key)/\($0.folder?.uuidString ?? "")/\($0.card.entryId)/\($0.ticket ?? "")" }).joined(separator: "\n"))
    }

    // MARK: How it looks

    /// The title is what a locked iPhone may show, which is what and when. The text under it is hidden there, see `kinds`. A notice of iOS has one
    /// title for both, so the text begins with the name of the thing where the title leaves it out. That of a flight names the town, so its kind
    /// hides the title too and says only "A flight tomorrow".
    private static func content(_ say: Ahead.Say, _ b: Memory.Bell) -> UNMutableNotificationContent {
        let c = UNMutableNotificationContent(), first = say.of[0], others = say.lockedText.split(separator: "\n").dropLast().map(String.init)
        c.title = ([say.head.isEmpty ? say.locked : say.head] + others).joined(separator: ", ")
        let pack = b.id.hasPrefix(evening) ? Day(b.day).flatMap { packs[$0] } : nil
        c.body = [say.leave.isEmpty ? "" : say.leave + ".", say.lead, say.text].filter { !$0.isEmpty }.joined(separator: " ") + (pack.map { "\n" + $0.line } ?? "")
        c.sound = b.day.isEmpty && say.quiet ? nil : .default
        c.threadIdentifier = stack
        let open = b.day.isEmpty && !first.hidden
        offer(say, Day(b.day))
        // The ticket is what a journey asks for. Its page has the way there.
        let pass = open ? first.ticket : nil, to = open && pass == nil ? there(first) : nil
        c.categoryIdentifier = pack != nil ? packing(whom(say)) : kind(open ? first.card.closing : "", pass == nil ? to?.word ?? "" : TicketDesk.button(first.card), whom(say))
        if let k = asked(say, Day(b.day)) { c.categoryIdentifier = k }
        // A swipe ends what a morning or a time to go said. After that of an evening the time to go still comes.
        c.userInfo = Info(folder: first.folder, entry: first.card.entryId, keys: b.keys, day: b.id.hasPrefix(evening) ? b.day : "", to: to?.url.absoluteString ?? "", ticket: pass ?? "", about: say.asked?.folder, asked: say.ask?.entry.id ?? 0, pack: pack?.folder).fields
        return c
    }
    /// The name of the kind of an evening with a question: its answers stand in it, and whether a packing list is open for its `day`.
    private static func asked(_ s: Ahead.Say, _ day: Day?) -> String? { s.ask.map { a in "\(asks)\(whom(s)):\(day.flatMap { packs[$0] } != nil):\(a.typed ? "" : a.picks.map(\.label).joined(separator: "\n"))" } }
    /// iOS wants the buttons of a question said before its notice, also of one that stands since before this start.
    private static func offer(_ s: Ahead.Say, _ day: Day?) { if let k = asked(s, day), asking.insert(k).inserted { Bell.prepare() } }
    /// The way there, else the telephone.
    private static func there(_ o: Ahead.One) -> (word: String, url: URL)? {
        let c = o.card
        if !c.directions.isEmpty { return MapLink.directions(c.directions, o.plan?.by.maps ?? "drive").map { ("Directions", $0) } }
        return c.phone.isEmpty ? nil : URL(string: "tel:" + c.phone.filter { $0.isASCII && ($0.isNumber || $0 == "+") }).map { ("Call", $0) }
    }
    /// What the kind of a notice hides: of a visit, of a flight whose title names the town, or of any other booking.
    private static func whom(_ s: Ahead.Say) -> String { s.unseen.isEmpty ? "\(s.of[0].doctor)" : s.unseen }
    private static let flights = ["A flight today", "A flight tomorrow"]
    private static func packing(_ whom: String) -> String { "\(front)list:\(whom)" }
    private static func kind(_ word: String, _ to: String, _ whom: String) -> String { "\(front)\(word):\(to):\(whom)" }
    /// iOS wants each set of buttons said before. All of them need the iPhone unlocked.
    static var kinds: [UNNotificationCategory] {
        func button(_ id: String, _ title: String, opens: Bool = false) -> UNNotificationAction { UNNotificationAction(identifier: id, title: title, options: opens ? [.authenticationRequired, .foreground] : .authenticationRequired) }
        func one(_ id: String, _ actions: [UNNotificationAction], _ whom: String) -> UNNotificationCategory {
            let flight = flights.contains(whom)
            return UNNotificationCategory(identifier: id, actions: actions, intentIdentifiers: [], hiddenPreviewsBodyPlaceholder: flight ? whom : whom == "true" ? Ahead.unlockHealth : Ahead.unlock, options: flight ? .customDismissAction : [.hiddenPreviewsShowTitle, .customDismissAction])
        }
        let words = ["", "Picked up", "Returned", "Checked in", "Checked out", "On board", "Done"]
        return (["false", "true"] + flights).map { one(packing($0), [button(list, "Open the list", opens: true)], $0) } + flights.map { one(kind("", "", $0), [], $0) } + ["false", "true"].flatMap { doctor in
            words.flatMap { w in (["", "Directions", "Call"] + TicketDesk.buttons).map { to in
                one(kind(w, to, doctor), (w.isEmpty ? [] : [button(closed, w)]) + (to.isEmpty ? [] : [button(TicketDesk.buttons.contains(to) ? ticket : way, to, opens: true)]), doctor)
            } }
        } + asking.sorted().map { k in
            let parts = k.dropFirst(asks.count).split(separator: ":", maxSplits: 2, omittingEmptySubsequences: false).map(String.init), labels = parts[2].split(separator: "\n").map(String.init)
            let enter = UNTextInputNotificationAction(identifier: typed, title: AheadAsk.enter, options: .authenticationRequired, textInputButtonTitle: "Save", textInputPlaceholder: "14:30")
            return one(k, (labels.isEmpty ? [enter] : labels.map { button(pick + $0, $0) }) + (parts[1] == "true" ? [button(list, "Open the list", opens: true)] : []), parts[0])
        } + [UNNotificationCategory(identifier: done, actions: [button(undo, "Undo")], intentIdentifiers: [], hiddenPreviewsBodyPlaceholder: " ", options: [.hiddenPreviewsShowTitle, .customDismissAction])]
    }

    /// What a notice carries for its buttons.
    nonisolated struct Info: Sendable {
        var folder: UUID?, entry = 0, keys: [String] = [], day = "", to = "", ticket = "", pack: UUID?
        /// The booking that an evening asks about, and for Undo what an answer changed, as it was.
        var about: UUID?, asked = 0, was = Data()
        var fields: [String: Any] { ["folder": folder?.uuidString ?? "", "entry": entry, "keys": keys, "day": day, "to": to, "ticket": ticket, "about": about?.uuidString ?? "", "asked": asked, "was": was, "pack": pack?.uuidString ?? ""] }
        init(folder: UUID?, entry: Int, keys: [String] = [], day: String = "", to: String = "", ticket: String = "", about: UUID? = nil, asked: Int = 0, was: Data = Data(), pack: UUID? = nil) {
            self.about = about; self.asked = asked; self.was = was; self.pack = pack
            self.folder = folder; self.entry = entry; self.keys = keys; self.day = day; self.to = to; self.ticket = ticket
        }
        init(_ f: [AnyHashable: Any]) {
            self.init(folder: (f["folder"] as? String).flatMap(UUID.init), entry: f["entry"] as? Int ?? 0, keys: f["keys"] as? [String] ?? [], day: f["day"] as? String ?? "", to: f["to"] as? String ?? "", ticket: f["ticket"] as? String ?? "",
                      about: (f["about"] as? String).flatMap(UUID.init), asked: f["asked"] as? Int ?? 0, was: f["was"] as? Data ?? Data(), pack: (f["pack"] as? String).flatMap(UUID.init))
        }
    }

    /// Who is on the way to what is over or cancelled is told nothing there, and once the health lock is on nothing names a practice.
    private static func arrivals(_ app: AppModel, _ now: Date) async {
        for r in (await center.pending() ?? []).filter({ $0.identifier.hasPrefix(arrived) }) {
            let i = Info(r.content.userInfo), one = app.folders.moments(page: i.folder).first { o in o.folder == i.folder && [arrived + o.key, there + o.key].contains(r.identifier) && !o.card.closed }
            guard let one, !over(r, now) else { center.drop(pending: [r.identifier]); continue }
            if one.hidden, !r.content.body.isEmpty, let c = r.content.mutableCopy() as? UNMutableNotificationContent {
                c.body = ""
                center.drop(pending: [r.identifier])
                _ = await center.add(UNNotificationRequest(identifier: arrived + one.key, content: c, trigger: r.trigger))
            }
        }
        // What names nothing stays until its booking is closed.
        let hidden = app.folders.moments().filter(\.hidden)
        center.drop(shown: hidden.map { there + $0.key } + hidden.filter(\.card.closed).map { arrived + $0.key })
    }
    /// The time in which iOS watches for the arrival is over. iOS itself knows no end for it, so with Caboose closed it can still say it.
    nonisolated static func over(_ r: UNNotificationRequest, _ now: Date) -> Bool { (r.content.userInfo[until] as? Double).map { now.timeIntervalSince1970 >= $0 } ?? false }

    /// iOS shows it at `spot`, once.
    static func follow(_ o: Ahead.One, _ spot: Spot, until end: Date) async {
        let c = UNMutableNotificationContent(), id = (o.hidden ? arrived : there) + o.key
        c.title = "You are there"
        if !o.hidden { c.body = [o.card.placeLine, o.card.booking.isEmpty ? "" : "Booking \(o.card.booking)"].filter { !$0.isEmpty }.map { $0 + "." }.joined(separator: " ") }
        c.interruptionLevel = .active; c.threadIdentifier = stack; c.categoryIdentifier = kind("", "", "\(o.doctor)")
        c.userInfo = Info(folder: o.folder, entry: o.card.entryId, keys: [o.key], day: "arrived").fields.merging([until: end.timeIntervalSince1970]) { a, _ in a }
        let around = CLCircularRegion(center: .init(latitude: spot.lat, longitude: spot.lon), radius: LeaveDesk.there, identifier: id)
        around.notifyOnEntry = true; around.notifyOnExit = false
        center.drop(pending: [arrived, there].map { $0 + o.key })
        _ = await center.add(UNNotificationRequest(identifier: id, content: c, trigger: UNLocationNotificationTrigger(region: around, repeats: false)))
    }

    // MARK: The answers

    nonisolated static func mine(_ name: String) -> Bool { name.hasPrefix(front) || name == done || name.hasPrefix(arrived) }

    /// A button of a notice, or its end. No page has to be open for it.
    static func did(_ act: String, _ i: Info, _ app: AppModel, words: String = "") async {
        let work = app.folders.work, now = app.folders.now()
        switch act {
        case closed:
            guard let one = one(i, app), let f = one.folder.flatMap(app.store.folder), let id = work.close(f, one.card) else { return }
            await did("\(one.card.closing) at \(FolderTrip.shown(Moment(now, .current).minute))", Info(folder: f.id, entry: id))
            await left(i, app, now)
        case way, ticket: await left(i, app, now)
        case undo:
            if let f = i.folder.flatMap(app.store.folder) {
                if let was = try? JSONDecoder().decode([FolderEntry].self, from: i.was) { await work.undo(f, entries: was); await stands(i, app, now) } else { work.reopen(f, i.entry) }
            }
            center.drop(shown: [done])
        case typed: await answered(i, app, now, words)
        case _ where act.hasPrefix(pick): await answered(i, app, now, String(act.dropFirst(pick.count)))
        case UNNotificationDismissActionIdentifier:
            var m = memory(app)
            m.caughtUp(now)
            if i.day.isEmpty { m.gone.formUnion(i.keys) }
            keep(m, app)
        default: break
        }
    }
    private static func did(_ words: String, _ i: Info) async {
        let c = UNMutableNotificationContent()
        c.title = words; c.categoryIdentifier = done; c.interruptionLevel = .passive; c.userInfo = i.fields
        _ = await center.add(UNNotificationRequest(identifier: done, content: c, trigger: nil))
    }
    /// Puts the answer into the folder. What cannot be read as a time leaves the question, which then says how to write one.
    private static func answered(_ i: Info, _ app: AppModel, _ now: Date, _ words: String) async {
        guard let o = app.folders.moments().first(where: { $0.folder == i.about && $0.ask?.entry.id == i.asked }), let ask = o.ask, let f = i.about.flatMap(app.store.folder) else { return await stands(i, app, now) }
        guard let c = ask.typed ? AheadAsk.time(words).map({ AheadAsk.typed(ask, o.card, $0) }) : ask.picks.first(where: { $0.label == words }) else { return await stands(i, app, now, again: ask.typed) }
        let was = await app.folders.work.choose(f, ask.entry.id, c)
        guard !was.isEmpty else { return await stands(i, app, now) }
        // The person set it, so the evening does not ring once more for the new time.
        var m = memory(app)
        m.named.formUnion(app.folders.moments().filter { $0.folder == i.about && $0.card.sources.contains { o.card.sources.contains($0) } }.map(\.key))
        keep(m, app)
        await stands(i, app, now)
        // A locked iPhone shows this too, so it names nothing.
        await did(ask.typed || c.part.isEmpty && o.card.places.count < 2 ? "Set to \(c.label)" : "Your answer is kept", Info(folder: f.id, entry: o.card.entryId, day: i.day, was: (try? JSONEncoder().encode(was)) ?? Data()))
    }
    /// iOS took the evening away with the button. It stands there again without a sound, with what is right now. `again`: what was typed was no time.
    /// It is the evening that `i` is of, also when midnight has passed since.
    private static func stands(_ i: Info, _ app: AppModel, _ now: Date, again: Bool = false) async {
        packs = await PackDesk(app).still(now)
        let zone = TimeZone.current, today = Day(now, zone)
        guard let day = Day(i.day), day >= today, var say = Ahead.eveningOf(filled(app, now), day, zone, today: day == today), now < say.until else { return }
        var m = memory(app)
        let b = bell(say, evening, day, at: now)
        if again, let w = say.ask?.words { say.text = say.text.replacingOccurrences(of: w, with: AheadAsk.again) }
        await post(b, say, sound: false, &m)
        keep(m, app)
    }
    /// iOS takes a notice away with every button of it. What of `i` is still open is shown again without a sound.
    private static func left(_ i: Info, _ app: AppModel, _ now: Date) async {
        guard i.day.isEmpty else { return }
        var m = memory(app)
        m.caughtUp(now)
        guard let say = Ahead.go(await TicketKept.filled(filled(app, now), app, now), now, .current, gone: m.gone, said: m.said.union(i.keys), named: m.named), say.of.allSatisfy({ i.keys.contains($0.key) }) else { return keep(m, app) }
        await post(bell(say, go, nil, at: now), say, sound: false, &m)
        keep(m, app)
    }
    /// The page of a folder is open and shows `card`. In the last half hour that is all that the notice would say, so it goes. Before that the
    /// notice stays.
    static func seen(_ card: MomentCard.Card, _ app: AppModel) {
        let key = Ahead.One(card: card).key, now = app.folders.now()
        var m = memory(app)
        m.caughtUp(now)
        if now >= card.at - 1_800, m.said.contains(key) {
            m.gone.insert(key)
            center.drop(shown: m.shown.filter { $0.keys == [key] && $0.day.isEmpty }.map(\.id))
        }
        keep(m, app)
    }
    /// Caboose is open, and what it showed is seen. A booking is still to come then, so its notices stay.
    static func clearOthers() { Task { center.drop(shown: (await center.shown() ?? []).filter { !$0.hasPrefix(front) }) } }
}
