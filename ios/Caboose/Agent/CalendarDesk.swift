import EventKit
import Foundation

/// One calendar that comes from a mail account, with the account it belongs to.
nonisolated struct RemoteEntry: Equatable, Sendable {
    let accountId: Int, accountLabel: String, calendar: RemoteCalendar, key: String
}
/// How often in a row a place refused the login, at times that lie apart, when it did last and when first. `tried` is a later try that ended
/// in another fault.
nonisolated struct CalendarRefusal: Codable, Equatable, Hashable, Sendable {
    var times = 0, at = Date.distantPast, since = Date.distantPast, tried: Date?
    /// The last try, however it ended.
    var last: Date { max(at, tried ?? at) }
    /// What a person asks for rests for a minute. What Caboose does `alone` rests half an hour after the first no, as at the mail server, then
    /// a day: a server that is asked often locks the account.
    func rests(_ now: Date, alone: Bool) -> Bool { (0..<(!alone ? 60 : times < 2 ? MailDoor.second : 86_400)).contains(now.timeIntervalSince(at)) }
    static func again(_ was: CalendarRefusal?, _ now: Date) -> CalendarRefusal { CalendarRefusal(times: (was?.times ?? 0) + 1, at: now, since: was?.since ?? now) }
}
nonisolated struct ProtonEntry: Equatable, Sendable {
    let link: ProtonLink, url: String, key: String
}

/// Display labels for calendar sources. Never returns an email address.
nonisolated enum CalendarLabels {
    /// The name of a calendar as its server gives it, on one short line, so it cannot pass for words of Caboose.
    static func name(_ raw: String) -> String { CalendarRead.flat(raw, 40) }

    static func remote(_ box: MailName.Box, _ all: [MailName.Box]) -> String {
        let name = MailName.of(box, all)
        return name.isEmpty || name.contains("@") ? "Mail account" : name
    }

    static func phone(_ calendar: PhoneCalendar, all: [PhoneCalendar], mailBoxes: [MailName.Box]) -> String {
        let raw = calendar.account.trimmingCharacters(in: .whitespacesAndNewlines)
        if raw.isEmpty || raw == calendar.name { return "" }
        if !raw.contains("@") { return raw }
        let key = Providers.key(raw)
        if let match = mailBoxes.first(where: { Providers.key($0.address) == key }) { return remote(match, mailBoxes) }
        let pool = all.contains { Providers.key($0.account) == key } ? all : all + [calendar]
        var seen = Set<String>()
        let boxes = pool.compactMap { item -> MailName.Box? in
            guard item.account.contains("@") else { return nil }
            let k = Providers.key(item.account)
            guard !mailBoxes.contains(where: { Providers.key($0.address) == k }), seen.insert(k).inserted else { return nil }
            return MailName.Box(address: item.account, provider: providerOf(item.account, item.accountType))
        }
        let box = MailName.Box(address: raw, provider: providerOf(raw, calendar.accountType))
        let name = MailName.of(box, boxes)
        return name.isEmpty || name.contains("@") ? "Mail account" : name
    }

    private static func providerOf(_ address: String, _ accountType: String) -> String {
        let t = accountType.lowercased()
        let known: String? = switch Providers.route(address) {
        case .known(let p): p.name
        default: nil
        }
        if known == "Gmail" || t == "com.google" { return "Google account" }
        if Providers.microsoft.contains(Providers.domain(address)) || t.contains("microsoft") || t.contains("outlook") || t.contains("office365") { return "Microsoft account" }
        if t.contains("exchange") { return "Exchange account" }
        if let known { return known }
        return "Other"
    }
}

/// Finds and reads calendars that come from a mail account over CalDAV, and calendars shared by a Proton link. Writes only through the same
/// approval as the phone's own calendars.
@Observable final class CalendarDesk {
    let mail: Mailboxes
    let proton: ProtonCalendars
    private let client: CalDavClient
    /// The address that a domain names for its calendars.
    private let named: (String) async -> String

    init(mail: Mailboxes, proton: ProtonCalendars, client: CalDavClient = .shared, named: @escaping (String) async -> String = MailLookup.calendarServer) {
        self.mail = mail; self.proton = proton; self.client = client; self.named = named
    }

    static func calendarKey(_ accountId: Int, _ calendarId: String) -> String { "caldav:\(accountId):\(calendarId)" }
    static func protonKey(_ id: UUID) -> String { "proton:\(id.uuidString)" }

    static func providerBase(_ provider: String) -> String {
        switch provider {
        case "iCloud": "https://caldav.icloud.com"
        case "Fastmail": "https://caldav.fastmail.com"
        case "Kagi Mail": "https://mail.kagimail.com"
        default: ""
        }
    }
    static func discoveryBase(_ box: Mailbox) -> String {
        let known = providerBase(box.provider)
        if !known.isEmpty { return known }
        let domain = Providers.domain(box.address)
        return domain.isEmpty ? "" : "https://\(domain)"
    }

    var entries: [RemoteEntry] {
        let boxes = mail.all
        let names = boxes.map { MailName.Box(address: $0.address, provider: $0.provider) }
        return zip(boxes, names).flatMap { box, name in
            let label = CalendarLabels.remote(name, names)
            return box.caldavCalendars.map { c in RemoteEntry(accountId: box.id, accountLabel: label, calendar: c, key: Self.calendarKey(box.id, c.id)) }
        }
    }
    var protonEntries: [ProtonEntry] {
        // One whose link does not open has an empty address. It stays in the list, so that a look can say that it was not read.
        proton.all.map { ProtonEntry(link: $0, url: proton.secret($0.id), key: Self.protonKey($0.id)) }
    }
    func hasReadable(off: Set<String>) -> Bool {
        entries.contains { !off.contains($0.key) } || protonEntries.contains { !off.contains($0.key) }
    }
    private func credential(_ box: Mailbox) -> (String, String)? {
        guard box.kind == .password, mail.works(box) else { return nil }
        let pw = mail.password(box)
        guard !pw.isEmpty else { return nil }
        return (box.imapUser ?? box.user, pw)
    }
    /// Every request that takes the login to a stored calendar at `href` goes through here. It waits for half an hour after the mail server
    /// refused the login once, and after a no of the calendar server, see `CalendarRefusal`. That no says nothing about the mailbox:
    /// calendars can be closed while mail works. `began` is the sign-in that the login belongs to. `alone` is for what nobody asked for just now.
    func asked<T>(_ id: Int, _ began: Int, _ href: String, now: Date = .now, alone: Bool = false, _ what: () async throws -> T) async throws -> T {
        let place = LoginHosts.place(href)
        guard let box = mail[id] else { throw CalDavFault("The mail account of this calendar is not connected.") }
        if mail.justRefused(box) { throw CalDavFault("The mail server of this account did not let Caboose in just now. Ask again in half an hour, or tap Try again on the page of this mailbox in Connections.") }
        if box.calendarRefused[place]?.rests(now, alone: alone) == true {
            throw CalDavFault(alone ? "The calendar server refused the app password. Caboose tries it again later." : "The calendar server refused the app password just now. Ask again in a minute.", refused: true)
        }
        // A new sign-in meanwhile: what the old login met says nothing about it.
        func note(_ f: (inout CalendarRefusal?) -> Void) { if mail[id] != nil, mail.signedIn(id) == began { mail.change(id) { f(&$0.calendarRefused[place]) } } }
        do {
            let out = try await what()
            if mail[id]?.calendarRefused[place] != nil { note { $0 = nil } }
            return out
        } catch let e as CalDavFault {
            if e.refused { note { $0 = .again($0, now) } } else if mail[id]?.calendarRefused[place] != nil { note { $0?.tried = now } }
            throw e
        }
    }

    /// Where a refusal of the search is kept in `Mailbox.calendarRefused`, which has places otherwise.
    private static let search = ""
    /// The refusal that the page of the mailbox tells: of the stored calendars, or of the search while there are none.
    static func refused(_ b: Mailbox) -> CalendarRefusal? {
        if b.caldavCalendars.isEmpty {
            switch b.calendarState {
            case "refused": return b.calendarRefused[search] ?? b.calendarAt.map { CalendarRefusal(times: 1, at: $0, since: $0) }
            // The try after it did not get an answer to the login.
            case "offline", "error": var r = b.calendarRefused[search]; r?.tried = b.calendarAt; return r
            default: return nil
            }
        }
        let all = Set(b.caldavCalendars.map { LoginHosts.place($0.href) }).compactMap { b.calendarRefused[$0] }
        guard var first = all.min(by: { $0.since < $1.since }) else { return nil }
        first.at = all.map(\.at).max() ?? first.at; first.tried = all.compactMap(\.tried).max()
        return first
    }
    /// The person wants what `refused` tells to be tried again. At most once a minute, the page says when the last try was.
    func tryAgain(_ id: Int, now: Date = .now) async {
        guard let box = mail[id] else { return }
        if box.caldavCalendars.isEmpty {
            if Self.refused(box)?.rests(now, alone: false) != true { await discover(id, now: now) }
            return
        }
        guard let cred = credential(box) else { return }
        let began = mail.signedIn(id)
        var places = Set<String>()
        for c in box.caldavCalendars where box.calendarRefused[LoginHosts.place(c.href)] != nil && places.insert(LoginHosts.place(c.href)).inserted {
            // What went wrong is kept by `asked`, and the page shows it.
            _ = try? await asked(id, began, c.href, now: now) {
                try await client.events(calendar: c, from: now, to: now + 86_400, user: cred.0, password: cred.1, hosts: Self.hosts(box))
            }
        }
    }
    func hasWritable(off: Set<String>) -> Bool {
        entries.contains { !off.contains($0.key) && $0.calendar.writable && mail[$0.accountId].flatMap(credential) != nil }
    }

    /// Looks for calendars with the account's saved password and records what it found. Never throws: a calendar fault does not stop mail.
    func discover(_ id: Int, now: Date = .now) async {
        guard let box = mail[id], box.kind == .password else { return }
        // The mail server did not take this login. Until it is clear whether it is still good, no other server is tried with it.
        guard mail.works(box), !mail.rests(box) else { return }
        // A search that began before a new sign-in, or before the mailbox was removed, writes nothing.
        let began = mail.signedIn(id)
        var stands: Bool { mail[id] != nil && mail.signedIn(id) == began }
        if LoginHosts.google(box.imap) { return mail.setCalendars(id, box.caldavCalendars, state: "none", at: now) }
        let pw = mail.password(box)
        guard !pw.isEmpty else { return }
        let domain = MailBuilder.host(Providers.domain(box.address)), known = Self.providerBase(box.provider)
        let record = known.isEmpty && !domain.isEmpty ? await named(domain) : ""
        let whereBase = record.isEmpty ? Self.discoveryBase(box) : record
        if whereBase.isEmpty { return }
        let user = box.imapUser ?? box.user, hosts = Self.hosts(box)
        do {
            var found: [RemoteCalendar]
            do {
                found = try await client.discover(base: whereBase, user: user, password: pw, hosts: hosts, guessed: known.isEmpty && record.isEmpty)
            } catch let e as CalDavFault where e.refused && user.contains("@") && box.provider == "iCloud" {
                found = try await client.discover(base: whereBase, user: String(user.prefix { $0 != "@" }), password: pw, hosts: hosts)
            }
            guard stands else { return }
            // Stored calendars that wait for an answer stay until it comes, and those at the mail server itself or an agreed place that this
            // search did not look at.
            let looked = LoginHosts.place(whereBase), own = LoginHosts.place("https://" + box.imap.trimmingCharacters(in: .whitespaces))
            let no = mail[id]?.calendarNo ?? [], yes = mail[id]?.calendarYes ?? [], ids = Set(found.map(\.id)), seen = Set(found.map { LoginHosts.place($0.href) })
            let open = (mail[id]?.caldavCalendars ?? []).filter { c in
                let place = LoginHosts.place(c.href)
                return (Self.waits(c, hosts) || !seen.contains(place) && (yes.contains(place) || place == own && place != looked)) && !ids.contains(c.id)
            }
            found = (found + open).filter { !no.contains(LoginHosts.place($0.href)) }.map { var c = $0; c.account = box.address; return c }
            mail.setCalendars(id, found, state: found.isEmpty ? "none" : "found", at: now)
            mail.change(id) { for p in seen.union([Self.search]) { $0.calendarRefused[p] = nil } }
        } catch let e as CalDavFault {
            guard stands else { return }
            let there = mail[id]?.caldavCalendars ?? []
            if e.none || mail[id]?.calendarNo.contains(e.ask) == true {
                let was = mail[id]?.calendarState ?? ""
                mail.change(id) { $0.calendarRefused[Self.search] = nil }
                return mail.setCalendars(id, there, state: there.isEmpty ? "none" : was.isEmpty ? "found" : was, at: now)
            }
            if !e.ask.isEmpty { return mail.setCalendars(id, there, state: "ask", ask: e.ask, at: now) }
            if e.refused { mail.change(id) { $0.calendarRefused[Self.search] = .again($0.calendarRefused[Self.search], now) } }
            mail.setCalendars(id, there, state: e.refused ? "refused" : e.offline ? "offline" : "error", note: e.message, at: now)
        } catch {
            guard stands else { return }
            mail.setCalendars(id, mail[id]?.caldavCalendars ?? [], state: "error", note: error.told(""), at: now)
        }
    }

    static func hosts(_ box: Mailbox) -> LoginHosts { LoginHosts(mail: box.imap, agreed: box.calendarYes) }

    /// Whether opening the mailbox looks for calendars: the first time, after a search that was cut off or had no connection, and once a day
    /// while there are none.
    static func due(_ box: Mailbox, now: Date) -> Bool {
        guard box.calendarAsk.isEmpty else { return false }
        if box.calendarState.isEmpty { return true }
        guard box.caldavCalendars.isEmpty else { return false }
        if box.calendarState == "offline" { return true }
        return box.calendarAt.map { !(0..<86_400).contains(now.timeIntervalSince($0)) } ?? true
    }

    private static func waits(_ c: RemoteCalendar, _ hosts: LoginHosts) -> Bool { URL(string: c.href).map { LoginHosts.secure($0) && !hosts.may($0) } == true }

    /// What the person has to be asked for this mailbox: first about calendars that were found the old way, with the login, at a place that is
    /// not the provider's.
    static func ask(_ box: Mailbox) -> CalendarAsk? {
        guard box.kind == .password else { return nil }
        let hosts = hosts(box)
        let old = box.caldavCalendars.first { waits($0, hosts) }
        let place = old.map { LoginHosts.place($0.href) } ?? box.calendarAsk
        if place.isEmpty { return nil }
        return CalendarAsk(place: place, address: box.address, mail: box.imap, names: box.caldavCalendars.filter { LoginHosts.place($0.href) == place }.map { CalendarLabels.name($0.name) })
    }

    /// Keeps the person's answer about `place`. A yes looks for calendars there at once, a no takes the ones there off the list.
    func answer(_ id: Int, _ place: String, yes: Bool, now: Date = .now) async {
        var look = false
        mail.change(id) {
            look = yes && ($0.calendarAsk == place || $0.caldavCalendars.isEmpty)
            // A server at another place goes on waiting for its own answer.
            if $0.calendarAsk == place { $0.calendarAsk = "" }
            if yes {
                $0.calendarYes.insert(place); $0.calendarNo.remove(place)
                // The blank state makes the next opening look again when this search is cut off.
                if look { $0.calendarState = "" }
            } else {
                $0.calendarNo.insert(place); $0.calendarAt = now
                $0.caldavCalendars.removeAll { LoginHosts.place($0.href) == place }
                if $0.caldavCalendars.isEmpty, $0.calendarAsk.isEmpty { $0.calendarState = "none" }
            }
        }
        guard look else { return }
        await discover(id, now: now)
        if mail[id]?.calendarState == "none" { mail.change(id) { $0.calendarNote = "No calendars were found at \(place)." } }
    }

    /// Reads all enabled calendars from accounts and Proton links, and says which could not be read. `alone`: nobody asked just now.
    func occurrences(from: Date, to: Date, off: Set<String>, zone: TimeZone = .current, now: Date = .now, alone: Bool = false) async -> (events: [Occurrence], missed: [String]) {
        var out: [Occurrence] = []
        var missed: [String] = []
        for entry in entries where !off.contains(entry.key) {
            let name = CalendarLabels.name(entry.calendar.name), label = name.isEmpty ? "Calendar" : name
            guard let box = mail[entry.accountId], let cred = credential(box) else {
                let shut = mail[entry.accountId].map { mail.works($0) && mail.shut($0) } == true
                missed.append("\(label) was not read: " + (shut ? "the saved password of its mail account does not open on this iPhone now." : "its mail account is not connected or needs a sign in."))
                continue
            }
            do {
                out += try await asked(box.id, mail.signedIn(box.id), entry.calendar.href, now: now, alone: alone) {
                    try await client.events(calendar: entry.calendar, from: from, to: to, user: cred.0, password: cred.1, zone: zone, hosts: Self.hosts(box))
                }.map { var o = $0; o.event.entry = entry.key; return o }
            } catch let e as CalDavFault {
                missed.append("\(label) was not read: \(e.message)")
            } catch {
                missed.append("\(label) was not read: the calendar server did not answer.")
            }
        }
        for entry in protonEntries where !off.contains(entry.key) {
            let label = entry.link.name
            if entry.url.isEmpty { missed.append("\(label) was not read: its saved link does not open on this iPhone now."); continue }
            do {
                let ics = try await client.fetchIcs(url: entry.url)
                out += Ical.occurrences(ics, from: from, to: to, calendar: label, zone: zone)
                if !entry.link.fault.isEmpty { proton.update(entry.link.id) { $0.fault = ""; $0.checkedAt = .now } }
            } catch let e as CalDavFault {
                let line = e.refused ? "Proton no longer shares this calendar." : (e.message.isEmpty ? "The calendar link did not answer." : e.message)
                proton.update(entry.link.id) { $0.fault = line; $0.checkedAt = .now }
                missed.append("\(label) was not read: \(line)")
            } catch {
                missed.append("\(label) was not read: the calendar link did not answer.")
            }
        }
        return (out, missed)
    }

    /// What is in the calendar between two moments, combining the phone's calendars and the connected remote ones, for the card before an add.
    func there(off: Set<String>) -> EventPlan.Look {
        let phoneLook = CalendarRead.there(off: off)
        return { [weak self] from, to in
            var all: [Occurrence] = []
            var any = false
            if CalendarRead.allowed, let look = phoneLook, let got = await look(from, to) { all += got; any = true }
            if let self {
                let counts = await MainActor.run { (active: self.entries.contains { !off.contains($0.key) } || self.protonEntries.contains { !off.contains($0.key) },
                    total: self.entries.filter { !off.contains($0.key) }.count + self.protonEntries.filter { !off.contains($0.key) }.count) }
                if counts.active {
                    let rem = await self.occurrences(from: from, to: to, off: off)
                    if rem.missed.count < counts.total { any = true }
                    all += rem.events
                }
            }
            let shown = all.filter { !$0.repeatUnreadNotice }
            return any ? shown : nil
        }
    }

    /// The calendar through an account that takes the events of `a`, or nil when they go to the calendar of this iPhone.
    func target(_ a: Arguments, off: Set<String>) throws -> RemoteEntry? {
        let named = ["none", "null"].contains(a.text("calendar").lowercased()) ? "" : a.text("calendar")
        let writable = entries.filter { !off.contains($0.key) && $0.calendar.writable && mail[$0.accountId].flatMap(credential) != nil }
        let match = named.isEmpty ? nil : writable.first { $0.calendar.name.caseInsensitiveCompare(named) == .orderedSame } ?? writable.first { $0.calendar.name.localizedCaseInsensitiveContains(named) || $0.accountLabel.localizedCaseInsensitiveContains(named) || $0.calendar.account.localizedCaseInsensitiveContains(named) }
        if !named.isEmpty && match == nil && writable.isEmpty && !Phone.mayWriteEvents {
            throw ToolFault("No calendar that takes new events is called \"\(named.prefix(60))\".")
        }
        let status = EKEventStore.authorizationStatus(for: .event)
        let phoneLikely = Phone.mayWriteEvents || status == .fullAccess || status == .writeOnly
        return match ?? ((!phoneLikely && !writable.isEmpty) ? writable.first : nil)
    }
    /// Adds events through the usual approval: to the phone's calendar when it has access, else to a writable calendar of an account.
    func addEvents(_ a: Arguments, off: Set<String>, alone: Bool = false, far: ([EventBack]) -> Void = { _ in }, _ done: @escaping ([String]) -> Void) async throws -> String {
        let plan = try EventPlan(a)
        guard plan.open == 0 else { throw ToolFault("The day of an event is not clear. Nothing was added. Ask the user.") }
        guard let t = try target(a, off: off) else { return try await Phone.addEvents(a, done) }
        plan.usual = t.calendar.usual ?? UsualReminder()
        let made = try await addRemote(plan, in: t.calendar, account: t.accountId, calendarName: t.calendar.name, alone: alone)
        done(made.map(\.id)); far(made)
        func short(_ n: Int) -> String { EventId.of(made[n].uid, plan.events[n].title, plan.events[n].span.range(.current).lowerBound) }
        let name = t.calendar.name.isEmpty ? "the calendar" : t.calendar.name
        let when = plan.events.map { plan.when($0) }
        if plan.events.count == 1 {
            return "Added \"\(plan.events[0].title)\" to \(name) for \(when[0])\(plan.more(plan.events[0])) {id: \(short(0))}." + plan.hides
        }
        return "Added \(plan.events.count) events to \(name):\n" + plan.events.enumerated().map { "- \($0.element.title), \(when[$0.offset])\(plan.more($0.element)) {id: \(short($0.offset))}" }.joined(separator: "\n") + plan.hides
    }

    /// Adds events to a remote calendar through CalDAV. All or none. Gives what `takeOut` needs of each.
    func addRemote(_ plan: EventPlan, in calendar: RemoteCalendar, account id: Int, calendarName: String, alone: Bool = false) async throws -> [EventBack] {
        guard let box = mail[id], let cred = credential(box) else { throw ToolFault("This calendar's mail account needs you to sign in again.") }
        let events = plan.events, hosts = Self.hosts(box), began = mail.signedIn(id), at = calendar.href
        var made: [EventBack] = []
        var written: [CalDavWritten] = []
        do {
            for p in events {
                let uid = UUID().uuidString.lowercased() + "@caboose"
                let ics = IcalWrite.event(uid: uid, title: p.title, begin: p.span.start, end: p.span.end, allDay: p.span.allDay, place: p.place, notes: p.notes, zone: .current, remind: plan.alarm(p))
                let done = try await asked(id, began, at, alone: alone) { try await client.put(calendar: calendar, uid: uid, ics: ics, user: cred.0, password: cred.1, hosts: hosts) }
                written.append(done)
                // A server that does not say the tag is asked, or Undo could not tell whether somebody changed the event since.
                let found = done.etag.isEmpty ? try? await asked(id, began, at, alone: alone) { try await client.find(calendar: calendar, uid: uid, user: cred.0, password: cred.1, hosts: hosts) } : nil
                let etag = found.flatMap { Ical.uidOf($0.ics) == uid ? $0.etag : nil } ?? done.etag
                made.append(EventBack(how: .added, id: "caldav:\(id):\(done.href)", title: p.title, begin: p.span.start, account: id, calendar: calendar.id, href: done.href, etag: etag, uid: uid))
                made[made.count - 1].seen = EventSeen(title: p.title, begin: p.span.range(.current).lowerBound, end: p.span.range(.current).upperBound, allDay: p.span.allDay, place: p.place, notes: p.notes, calendar: calendarName, remind: plan.alarm(p) ?? EventPlan.none)
            }
        } catch let e as CalDavFault {
            for done in written {
                try? await asked(id, began, at) { try await client.delete(href: done.href, etag: done.etag, user: cred.0, password: cred.1, hosts: hosts) }
            }
            if e.refused { throw ToolFault("The calendar server refused the account's password.") }
            throw ToolFault(e.message.isEmpty ? "The calendar did not take it. Nothing was added." : e.message)
        }
        return made
    }

    /// Takes out what `addRemote` put in, also after a restart. Gives those that are out: what
    /// somebody changed since stays, and one that is gone already counts as out where the server has tags. `asked` is false when one could not
    /// be asked: the ones before it are out all the same, the card keeps its Undo for the rest, and a second try goes on with them.
    func takeOut(_ all: [EventBack]) async -> (out: [EventBack], asked: Bool) {
        var out: [EventBack] = []
        for b in all {
            guard let gone = await takeOut(b) else { return (out, false) }
            if gone { out.append(b) }
        }
        return (out, true)
    }
    /// False for one that was changed since, and nil when nobody could say.
    private func takeOut(_ b: EventBack) async -> Bool? {
        guard b.how == .added, let c = entries.first(where: { $0.accountId == b.account && $0.calendar.id == b.calendar })?.calendar, let box = mail[b.account], let cred = credential(box) else { return nil }
        let hosts = Self.hosts(box), began = mail.signedIn(box.id)
        /// The event as it stands there now. Nil when it is gone.
        func now() async throws -> CalDavItem? {
            let item = try await asked(box.id, began, c.href) { try await client.find(calendar: c, uid: b.uid, user: cred.0, password: cred.1, hosts: hosts) }
            return item.flatMap { Ical.uidOf($0.ics) == b.uid ? $0 : nil }
        }
        do {
            var tag = b.etag
            if tag.isEmpty {
                // Without the tag of the write a delete would take an event that somebody changed since.
                guard let item = try await now(), Self.added(item.ics, b) else { return false }
                tag = item.etag
            }
            do { try await asked(box.id, began, c.href) { try await client.delete(href: b.href, etag: tag.isEmpty ? nil : tag, user: cred.0, password: cred.1, hosts: hosts) } }
            catch let e as CalDavFault where !e.refused {
                // It may be out by an earlier try, or by one whose answer was lost.
                guard let item = try await now() else { return true }
                return Self.added(item.ics, b) && item.etag == tag ? nil : false
            }
            return true
        } catch { return nil }
    }
    /// Whether it is still what Caboose added. Other people and repeats are never from Caboose.
    static func added(_ ics: String, _ b: EventBack) -> Bool {
        let f = IcalEdit.facts(ics, own: [])
        return Ical.uidOf(ics) == b.uid && !f.repeats && f.guests == 0 && Ical.occurrences(ics, from: b.begin - 1, to: b.begin + 1, calendar: "").contains { $0.title == b.title && $0.begin == b.begin }
    }

    // MARK: Changes

    /// Only the lines of the event that change are written over, and only when nobody changed it since it was read.
    func change(_ s: EventStep, alone: Bool) async throws -> EventBack {
        guard let entry = entries.first(where: { $0.key == s.was.event.entry }), let box = mail[entry.accountId], let cred = credential(box) else { throw ToolFault("This calendar's mail account needs you to sign in again.") }
        let c = entry.calendar, hosts = Self.hosts(box), began = mail.signedIn(box.id)
        do {
            guard let item = try await asked(box.id, began, c.href, alone: alone, { try await client.find(calendar: c, uid: s.was.uid, user: cred.0, password: cred.1, hosts: hosts) }), Ical.uidOf(item.ics) == s.was.uid else { throw ToolFault("That event is no longer in the calendar.") }
            let ics = try IcalEdit.change(item.ics, s.was, s.now, all: s.all, .current, remind: s.remind), tag = item.etag.isEmpty ? nil : item.etag, after = s.now ?? s.was
            var b = EventBack(how: ics == nil ? .out : .changed, title: after.title, begin: after.begin, account: box.id, calendar: c.id, href: item.href, uid: s.was.uid, ics: item.ics, before: item.etag)
            do {
                if let ics { b.etag = try await put(c, b, ics, tag, box, cred, began, alone: alone) }
                else { try await asked(box.id, began, c.href, alone: alone) { try await client.delete(href: item.href, etag: tag, user: cred.0, password: cred.1, hosts: hosts) } }
            } catch let e as CalDavFault where !e.refused {
                // The answer was lost, and the write may have come through. The event itself says so. A write that was sent twice is refused the second time.
                func plain(_ s: String) -> String { s.replacingOccurrences(of: "\r\n", with: "\n").trimmingCharacters(in: .newlines) }
                let found: CalDavItem?
                do { found = try await client.find(calendar: c, uid: s.was.uid, user: cred.0, password: cred.1, hosts: hosts) } catch { throw e.offline ? CalendarChange.unsure : e }
                let there = found.flatMap { Ical.uidOf($0.ics) == s.was.uid ? $0 : nil }
                guard ics == nil ? there == nil : there.map({ plain($0.ics) }) == ics.map(plain) else { throw e.offline ? ToolFault(Self.noAnswer) : e }
                b.etag = there?.etag ?? ""
            }
            return b
        } catch let e as CalDavFault {
            throw ToolFault(e.refused ? "The calendar server refused the account's password. Nothing was changed." : e.message.isEmpty ? "The calendar did not take it. Nothing was changed." : e.message)
        }
    }
    nonisolated static let noAnswer = "The calendar server did not answer. Nothing was changed."
    /// How the event of `b` stands in its calendar now.
    func look(_ b: EventBack, off: Set<String>) async -> EventLook {
        guard let entry = entries.first(where: { $0.accountId == b.account && $0.calendar.id == b.calendar }), !off.contains(entry.key), let box = mail[b.account], let cred = credential(box) else { return .away }
        let c = entry.calendar, hosts = Self.hosts(box)
        // Nothing found is another answer than none.
        let found: CalDavItem?
        do { found = try await asked(box.id, mail.signedIn(box.id), c.href) { try await client.find(calendar: c, uid: b.uid, user: cred.0, password: cred.1, hosts: hosts) } } catch { return .away }
        guard let ics = found?.ics, Ical.uidOf(ics) == b.uid else { return .gone }
        let own: Set = [c.account], f = IcalEdit.facts(ics, own: own), at = b.seen?.begin ?? b.begin, wide = (f.repeats ? 1.0 : 7_300) * 86_400
        let all = Ical.occurrences(ics, from: at - wide, to: at + wide, calendar: CalendarLabels.name(c.name))
        guard var o = f.repeats ? all.first(where: { $0.begin == at }) : all.first else { return f.repeats ? .away : .gone }
        o.event.entry = entry.key; o.event.facts = c.writable ? f : nil; o.event.people = IcalEdit.people(ics, own: own)
        return .there(.init(event: o, remind: f.repeats ? nil : IcalWrite.minutes(alarm: ics) ?? EventPlan.none))
    }
    /// The ETag after the write. A server that does not say it is asked, or Undo could write over what somebody changed meanwhile.
    private func put(_ c: RemoteCalendar, _ b: EventBack, _ ics: String, _ tag: String?, _ box: Mailbox, _ cred: (String, String), _ began: Int, alone: Bool = false, fresh: Bool = false) async throws -> String {
        let hosts = Self.hosts(box)
        return try await asked(box.id, began, c.href, alone: alone) {
            let done = try await client.put(calendar: c, uid: b.uid, ics: ics, user: cred.0, password: cred.1, href: b.href, etag: tag, hosts: hosts, fresh: fresh)
            if !done.etag.isEmpty { return done.etag }
            return (try? await client.find(calendar: c, uid: b.uid, user: cred.0, password: cred.1, hosts: hosts))?.etag ?? ""
        }
    }
    /// Puts the text back that was there, and gives its ETag. The tag is nil when it was not put back: `reached` is true when somebody changed the event
    /// since, or nothing says that nobody did, and false when the calendar could not be asked, or did not answer as it should.
    func putBack(_ b: EventBack, tag: String) async -> (tag: String?, reached: Bool) {
        guard let c = entries.first(where: { $0.accountId == b.account && $0.calendar.id == b.calendar })?.calendar, let box = mail[b.account], let cred = credential(box) else { return (nil, false) }
        // Without the tag of the write nothing says whether somebody changed the event since, and what stands there is not written over.
        if b.how != .out && tag.isEmpty { return (nil, true) }
        do { return (try await put(c, b, b.ics, b.how == .out ? nil : tag, box, cred, mail.signedIn(box.id), fresh: b.how == .out), true) }
        catch let e as CalDavFault { return (nil, e.changed) }
        catch { return (nil, false) }
    }
}
