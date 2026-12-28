#if DEBUG
import Foundation
import SwiftData

/// An invented answer with one of the cards that the app draws (`CABOOSE_SEED_CARDS`), for pictures and UI tests. The reminders are a list in memory.
extension Debug {
    static var cardsSeed: String? { env["CABOOSE_SEED_CARDS"].flatMap { $0.isEmpty ? nil : $0 } }

    @MainActor
    static func seedCards(_ app: AppModel, router: Router) {
        guard let mode = cardsSeed else { return }
        let offline = env["CABOOSE_SERVER_URL"] ?? "http://127.0.0.1:1/"
        app.settings.servers = [ModelServer(id: ModelServer.first, url: offline, name: "Roundhouse")]
        app.settings.out = false; app.greeting = false; app.settings.look = .system
        app.states.set(offline, list: ModelList(models: [ServerModel(id: "auto", tools: true)], url: offline))
        app.states.set(offline, link: .ok)
        let ctx = app.store.context
        for c in (try? ctx.fetch(FetchDescriptor<Chat>())) ?? [] { ctx.delete(c) }
        for f in app.store.folders { ctx.delete(f) }
        let now = Date.now, zone = TimeZone.current, today = Day(now, zone), day = today.plus(days: 4), iso = day.iso
        func at(_ d: Day, _ h: Int) -> Date { When.date("\(d.iso)T\(h < 10 ? "0" : "")\(h):00", zone: zone) ?? now }

        let cake = "Take the cake out of the freezer"
        func reminder(_ title: String = cake, _ h: Int = 18, held: Bool = true) -> FactCard {
            let due = at(today.plus(days: 1), h)
            app.reminders = .inMemory(held ? [PlainReminder(id: "r1", title: title, due: due)] : [])
            var c = FactCard(FactCard.reminder)
            c.title = title; c.ref = "r1"; c.due = due.ms; c.state = FactCard.set
            return c
        }
        func trip(moved: Bool, off: Bool = false) -> FactCard {
            let f = Folder(name: "Tarn Island, 29 to 31 Dec", at: now)
            f.state = .kept; f.kindName = Folder.tripKind; f.checked = now
            ctx.insert(f); app.store.number(f)
            func mail(_ h: String) -> FolderMail {
                var m = FolderMail(id: f.numbered(), box: 1, uid: 1, messageId: "<ferry-\(h)@ferry.example>", sender: "service@ferry.example", name: "Tarn Ferries", subject: "Your ferry", at: at(today, 0), text: "Ferry on \(day.long) at \(h):15")
                m.place = .inside
                return m
            }
            func ferry(_ h: String, _ end: String, _ m: FolderMail) -> FolderEntry {
                FolderEntry(id: f.numbered(), kind: .plan, words: "Ferry", value: "\(iso)T\(h):15", quote: "Ferry on \(day.long) at \(h):15", mail: m.id, at: now,
                            plan: Leg(type: Leg.boat, number: "TF 12", booking: "KQ7R2M", from: TripSpot(name: "Kornmark harbour", address: "Pier 4, Harbour Road, Kornmark"), to: TripSpot(name: "Tarn Island"), end: "\(iso)T\(end):40", cancelled: off).text)
            }
            let old = mail("08"); var first = ferry("08", "09", old)
            if moved { let new = mail("10"), second = ferry("10", "11", new); first.replaced = second.id; f.mails = [old, new]; f.entries = [first, second] } else { f.mails = [old]; f.entries = [first] }
            var c = FactCard(FactCard.booking)
            c.title = "Ferry TF 12 to Tarn Island"; c.first = iso; c.last = iso; c.ref = "\(first.id)"
            c.rows = [FactRow(c.title, sub: "Kornmark harbour", start: "\(iso)T08:15", end: "\(iso)T09:40", kind: "entry", ref: c.ref, folder: f.id.uuidString)]
            return c
        }
        func dayCard(_ n: Int = 4) -> FactCard {
            let f = Folder(name: "Dr Marlow", at: now)
            f.state = .kept; f.kindName = Folder.healthKind; f.checked = now
            ctx.insert(f)
            var c = FactCard(FactCard.day)
            c.first = iso; c.last = iso; c.whole = true
            c.rows = Array([FactRow("Dentist, Dr Marlow", sub: "4 Harbour Road", start: "\(iso)T09:00", end: "\(iso)T10:30"), FactRow("Call with Nadia", start: "\(iso)T13:00", end: "\(iso)T13:30"),
                            FactRow(FactCards.hidden, start: "\(iso)T15:00", kind: "private", ref: "1", folder: f.id.uuidString, health: true),
                            FactRow("Choir", sub: "Linden Hall", start: "\(iso)T17:00", end: "\(iso)T19:00")].prefix(n))
            return c
        }
        func forty() -> FactCard {
            var c = FactCard(FactCard.day)
            c.first = iso; c.last = day.plus(days: 6).iso; c.whole = true
            c.rows = (0..<40).map { i in
                let d = day.plus(days: i / 6).iso, h = String(format: "%02d", 8 + i % 6 * 2)
                return FactRow(i == 1 ? "Kindergartenelternbeiratssitzung with the Hollingsworth-Featherstonehaugh family about the summer party" : "Entry \(i + 1)",
                               sub: i % 3 == 0 ? "Linden Hall, 12 Mill Lane, Kornmark" : "", start: "\(d)T\(h):00", end: "\(d)T\(h):45")
            }
            return c
        }
        /// Lessons over New Year, more than the card has. Two of them were taken out since.
        func lessons() -> [Step] {
            var c = FactCard(FactCard.day), out = Step(id: "seed-out", tool: CalendarChange.name, arguments: "{}", state: .done, result: "Took 2 events out of the calendar.\n- Piano lesson\n- Choir practice", seconds: 0.3)
            c.first = "2026-12-28"; c.last = "2027-01-09"; c.whole = true; c.more = 4
            c.rows = (0..<13).map { i in FactRow(i % 2 == 0 ? "Piano lesson" : "Choir practice", sub: i % 2 == 0 ? "Music school, room 4" : "", start: "\(Day("2026-12-28")!.plus(days: i).iso)T17:00", end: "\(Day("2026-12-28")!.plus(days: i).iso)T17:45", ref: "lesson-\(i)") }
            out.undo = CalendarChange.encoded([2, 3].map { EventBack(how: .out, id: "lesson-\($0)", title: c.rows[$0].text, begin: When.date(c.rows[$0].start, zone: zone)!) })
            return [step("calendar_read", c), out]
        }
        func contacts(_ rows: [FactRow]) -> FactCard { var c = FactCard(FactCard.contacts); c.rows = rows; return c }
        let nadia = FactRow("Nadia Brandt", kind: "contact", values: [FactValue(kind: "phone", text: "+41 79 555 01 20", label: "mobile"),
            FactValue(kind: "mail", text: "nadia.brandt-hollingsworth@longcompanyname.example", label: "work"), FactValue(kind: "address", text: "7 Lake Street, 8000 Zurich", label: "home")])
        func step(_ tool: String, _ c: FactCard) -> Step { var s = Step(id: "seed-\(tool)", tool: tool, arguments: "{}", state: .done, result: "", seconds: 0.4); s.card = c; return s }

        let said: String, steps: [Step]
        switch mode {
        case "reminder": (said, steps) = ("Done, tomorrow at 18:00.", [step("reminder_add", reminder())])
        case "reminder-changed":
            var c = reminder(cake, 17); c.state = FactCard.changed; c.was = c.due + 3_600_000; c.had = cake
            (said, steps) = ("Changed to 17:00.", [step("reminder_add", c)])
        case "reminder-long": (said, steps) = ("Set.", [step("reminder_add", reminder("Take the Kindergartenelternbeiratssitzung papers for Mrs Hollingsworth-Featherstonehaugh to the town hall"))])
        case "reminder-out":
            var c = reminder(held: false); c.state = FactCard.out
            (said, steps) = ("Set for tomorrow.", [step("reminder_add", c)])
        case "day": (said, steps) = ("The dentist in the morning, and Choir in the evening.", [step("calendar_read", dayCard())])
        case "day-one": (said, steps) = ("Only the dentist.", [step("calendar_read", dayCard(1))])
        case "day-lessons": (said, steps) = ("Lessons until 9 January, and two are out.", lessons())
        case "day-forty": (said, steps) = ("A full week.", [step("calendar_read", forty())])
        case "day-old": var c = dayCard(); c.at -= 5 * 86_400_000; (said, steps) = ("Two things then.", [step("calendar_read", c)])
        case "booking": (said, steps) = ("Your ferry leaves at 08:15.", [step("calendar_read", trip(moved: false))])
        case "booking-cancelled": (said, steps) = ("The ferry was cancelled.", [step("calendar_read", trip(moved: false, off: true))])
        case "booking-moved": (said, steps) = ("It leaves at 08:15 from the harbour.", [step("calendar_read", trip(moved: true))])
        case "contact": (said, steps) = ("Her mobile is the best way.", [step("contacts_read", contacts([nadia]))])
        case "contacts":
            (said, steps) = ("There are three of them.", [step("contacts_read", contacts(["Ada Marlow", "Ben Marlow", "Dr Ivo Marlow"].enumerated().map { i, n in
                FactRow(n, kind: "contact", values: [FactValue(kind: "phone", text: "+41 79 555 02 0\(i)", label: "mobile")] + (i == 2 ? [FactValue(kind: "address", text: "4 Harbour Road, Kornmark", label: "work")] : []))
            }))])
        case "place":
            var c = FactCard(FactCard.place); c.title = "Tarn Lighthouse"; c.sub = "North Path 1, Tarn Island"
            (said, steps) = ("About 12 km away.", [step("location_read", c)])
        case "several":
            var w = Step(id: "seed-weather", tool: WeatherTool.name, arguments: "{}", state: .done, result: "", seconds: 0.4); w.weather = seededWeather
            (said, steps) = ("Rain on Tuesday, and Nadia can take you.", [w, step("calendar_read", dayCard()), step("contacts_read", contacts([nadia]))])
        case "memory", "memory-long": (said, steps) = ("The rent is 980 euros a month.", [])
        // Words of the test, for what an answer draws from them.
        case "answer": (said, steps) = (env["CABOOSE_SEED_ANSWER"] ?? "", [])
        default: return
        }
        let chat = Chat(title: "Tuesday", system: "")
        ctx.insert(chat)
        let ask = Entry(order: 0, role: .user, text: "What about it?"), answer = Entry(order: 1, role: .assistant, text: said)
        answer.steps = steps
        var all = [ask, answer]
        if mode.hasPrefix("memory") {
            let o = mode == "memory" ? MemoryOffer(text: "Pays the rent to a new account at Kornmark Bank", topic: "home", from: Outside.photo)
                : MemoryOffer(text: "Goes to the Kindergartenelternbeiratssitzung with the Hollingsworth-Featherstonehaugh family every second Tuesday", from: Outside.many)
            all.append(Entry(order: 2, role: .system, kind: .memoryOffer, text: o.encode()))
        }
        for e in all { ctx.insert(e); e.chat = chat }
        try? ctx.save()
        router.open(router.model(chat))
    }
}
#endif
