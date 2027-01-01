import EventKit
import Foundation
import Testing
@testable import Caboose

/// What `calendar_read` reads behind one call: calendar, folder dated entries, mail. Shared cases in lookup.json.
struct DayLookupTests {
    @Test func eachCaseIsTheSameWordsOnBothPhones() throws {
        let cases = try #require(vectors("lookup")["cases"]?.items)
        #expect(cases.count >= 8)
        for c in cases {
            let cal: DayLookup.CalendarState = switch c["calendar"]?["state"]?.text ?? "" {
            case "unread": .unread(c["calendar"]?["why"]?.text ?? "")
            case "no_match": .noMatch(c["calendar"]?["not_read"]?.text ?? "")
            default: .empty(c["calendar"]?["not_read"]?.text ?? "")
            }
            let mail: DayLookup.Mail = switch c["mail"]?["state"]?.text ?? "" {
            case "found": .found(c["mail"]?["text"]?.text ?? "")
            case "not_searched": .notSearched(c["mail"]?["why"]?.text ?? "")
            case "partial": .emptyPartial(searched: c["mail"]?["searched"]?.text ?? "", missed: c["mail"]?["missed"]?.text ?? "")
            default: .empty
            }
            let entries = (c["entries"]?.items ?? []).map { e in
                DayLookup.Entry(folder: e["folder"]?.text ?? "", kind: e["kind"]?.text ?? "", words: e["words"]?.text ?? "",
                                value: e["value"]?.text ?? "", end: e["end"]?.text ?? "", shown: e["shown"]?.text ?? "", unconfirmed: e["unconfirmed"]?.flag ?? false)
            }
            let folders: DayLookup.Folders
            if c["folders"]?["state"]?.text == "skipped" { folders = .skipped(c["folders"]?["why"]?.text ?? "") } else { folders = .read(entries) }
            let first = try #require(Day(c["from"]?.text ?? "")), last = try #require(Day(c["to"]?.text ?? ""))
            let got = DayLookup.text(c["span"]?.text ?? "", cal, folders, first, last, c["words"]?.text ?? "", mail)
            #expect(got == (c["lines"]?.items ?? []).compactMap(\.text).joined(separator: "\n"), "\(c["id"]?.text ?? "")")
        }
    }

    @MainActor @Test func foldersGiveOnlyTheirDatedEntries() throws {
        let zone = TimeZone(identifier: "Europe/Berlin")!
        let date = When.date("2026-12-13T10:00", zone: zone)!
        let f = Folder(name: "Norland trip", at: date)
        f.state = .kept
        f.kindName = Folder.tripKind
        f.entries = [
            FolderEntry(id: 1, kind: .plan, words: "Train to Kornmark", value: "2026-12-13T10:30", quote: "Train R 41", mail: 0, at: date,
                        plan: Leg(type: Leg.train, number: "R 41", from: TripSpot(name: "Selvhaven"), to: TripSpot(name: "Kornmark"), end: "2026-12-13T12:10").text),
            FolderEntry(id: 2, kind: .expect, words: "Desk fan", value: "2026-12-12", due: "2026-12-15", quote: "Fan", mail: 0, at: date),
            FolderEntry(id: 3, kind: .appointment, words: "Dentist", value: "2026-12-13T09:00", quote: "Dentist", mail: 0, at: date),
            FolderEntry(id: 4, kind: .event, words: "Booked the train", value: "2026-12-13T08:00", quote: "Booked", mail: 0, at: date),
            FolderEntry(id: 5, kind: .step, words: "Pack", value: "", quote: "Pack", mail: 0, at: date),
            FolderEntry(id: 7, kind: .appointment, words: "Unconfirmed", value: "2026-12-13T11:00", quote: "Unconfirmed", mail: 0, at: date, doubt: .new),
        ]
        let whole = FolderWhole(f, zone: zone)
        let got = DayLookup.entries([whole])
        #expect(got.map(\.words).sorted() == ["Dentist", "Desk fan", "Train R 41 to Kornmark", "Unconfirmed"])
        let train = try #require(got.first { $0.words == "Train R 41 to Kornmark" })
        #expect(train.shown.contains("10:30"))
        #expect(try #require(got.first { $0.words == "Desk fan" }).shown.contains("15"))
        #expect(try #require(got.first { $0.words == "Unconfirmed" }).unconfirmed)

        let health = Folder(name: "Your health", at: date)
        health.state = .kept
        health.kindName = Folder.healthKind
        health.entries = [FolderEntry(id: 6, kind: .appointment, words: "Dentist", value: "2026-12-13T09:00", quote: "Dentist", mail: 0, at: date)]
        #expect(DayLookup.entries([FolderWhole(health, zone: zone)]).map(\.words) == ["Dentist"])
    }

    @Test func aTimeRangeKeepsOnlyEntriesInsideIt() throws {
        let zone = TimeZone(identifier: "UTC")!
        let e = DayLookup.Entry(folder: "Clinic", kind: "appointment", words: "Dentist", value: "2026-12-13T09:00", end: "2026-12-13T09:00", shown: "Sun 13 Dec 2026 at 09:00")
        let night = DayLookup.Entry(folder: "Trip", kind: "plan", words: "Train", value: "2026-12-13T16:00", end: "2026-12-13T17:30", shown: "Sun 13 Dec 2026 at 16:00")
        let from = When.date("2026-12-13T15:00", zone: zone)!, to = When.date("2026-12-13T18:00", zone: zone)!
        let got = DayLookup.text("Sun 13 Dec 2026 15:00 to 18:00", .empty(""), .read([e, night]), Day("2026-12-13")!, Day("2026-12-13")!, "train", .empty, from: from, to: to, zone: zone)
        #expect(got.contains("Train") && !got.contains("Dentist"))
    }

    @Test func aDayThatIsLongOverIsSaidToBeSo() {
        func of(_ day: String) -> String { DayLookup.text("that day", .empty(""), .read([]), Day(day)!, Day(day)!, "dentist", .notSearched("No mail account is connected."), today: Day("2026-12-26")!) }
        #expect(of("2026-01-07").hasSuffix("\nThat time is long over, today is 2026-12-26. Unless the user named that year, look at the same days of 2027 before you answer."))
        #expect(!of("2026-12-20").contains("long over") && !of("2027-01-07").contains("long over"))
    }

    @Test func mailSearchWindowEndsAtTheAskedDayAndIncludesSixtyDays() throws {
        let last = try #require(Day("2026-12-14"))
        #expect(DayLookup.mailAfter(last).iso == "2026-10-16")
        #expect(last.plus(days: 1).iso == "2026-12-15")
    }

    @Test func aTicketMailedAWeekAgoIsFoundByWords() async throws {
        let last = try #require(Day("2026-12-14"))
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        let m = Mail(uid: 7, from: "rail@example.test", name: "Rail", to: "me@example.test", subject: "Your train ticket", date: now.addingTimeInterval(-7 * 86_400),
                     id: "<7@rail.example>", unread: false, parsed: Parsed(text: "Your train to Kornmark leaves tomorrow at 10:30."))
        var box = Mailbox("me@example.test", Provider(name: "Other", imap: "i", smtp: "s"))
        box.id = 1
        let backend = LookupFakeMail([m])
        let desk = MailDesk(boxes: { [box] }, works: { _ in true }, found: FoundAddresses(), open: { _ in backend }, now: { now })
        let args = try #require(Arguments(JSON.obj(("text", .string("train")), ("after", .string(DayLookup.mailAfter(last).iso)),
                                                    ("before", .string(last.plus(days: 1).iso)), ("all", .bool(true)), ("limit", .int(5))).encoded))
        let r = try await desk.searchResult(args)
        #expect(r.found == 1 && r.text.contains("Your train ticket"))
        #expect(backend.criteria.contains("TEXT \"train\"") && backend.criteria.contains("SINCE 16-Oct-2026") && backend.criteria.contains("BEFORE 15-Dec-2026"))
    }
}

/// A mailbox without a server, which keeps the last search.
private nonisolated final class LookupFakeMail: MailBackend, @unchecked Sendable {
    let items: [Mail]
    private let lock = NSLock()
    private var last = ""
    var criteria: String { lock.withLock { last } }
    init(_ items: [Mail]) { self.items = items }
    func list(all: Bool, _ criteria: String, _ limit: Int) async throws -> [Mail] {
        lock.withLock { last = criteria }
        return Array(items.prefix(limit))
    }
    func get(all: Bool, _ uid: Int) async throws -> Mail? { items.first { $0.uid == uid } }
    func look(_ criteria: [String], _ limit: Int, cursor: ReadPlan.Cursor?, since: String) async throws -> BackendLook {
        BackendLook(mails: try await list(all: true, criteria.first ?? "", limit))
    }
    func file(all: Bool, _ uid: Int, _ _attachment: Parsed.Attachment) async throws -> Data? { nil }
    func saveDraft(_ raw: Data) async throws {}
    func send(_ to: [String], _ raw: Data) async throws {}
}

/// A stand-in that calls `calendar_read` and answers once its result is in.
private nonisolated final class LookupChat: ChatBackend, @unchecked Sendable {
    private let lock = NSLock()
    private var sent: [ChatRequest] = []
    let answer: String
    let arguments: String
    init(answer: String, arguments: String) { self.answer = answer; self.arguments = arguments }
    var requests: [ChatRequest] { lock.withLock { sent } }
    func chat(_ r: ChatRequest) -> AsyncThrowingStream<ChatEvent, Error> {
        let n = lock.withLock { sent.append(r); return sent.count }
        return AsyncThrowingStream { c in
            if n == 1 { c.yield(.calls([ToolCall(id: "c1", name: CalendarRead.name, arguments: arguments)])) }
            else { c.yield(.text(answer)) }
            c.yield(.done(finish: n == 1 ? "tool_calls" : "stop", model: nil)); c.finish()
        }
    }
}

@MainActor
struct LookupTurnTests {
    private func run(backend: LookupChat, entries: @escaping @MainActor (Day, Day) async -> DayLookup.Folders = { _, _ in .read([]) },
                     mail: @escaping @MainActor (Day, Day, String) async -> DayLookup.Mail = { _, _, _ in .notSearched("No mail account is connected.") },
                     calendar: @escaping @MainActor (CalendarRead.Window, String) async -> CalendarRead.Reading) async throws -> (String, [Step]) {
        let tool = try #require(Tools.named(CalendarRead.name))
        let a = Agent(backend: backend, model: "m", session: "s", budget: .of(window: 131_072), tools: [tool], context: { _ in
            var c = ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" })
            c.lookupFolders = entries
            c.lookupMail = mail
            c.lookupCalendar = calendar
            return c
        }, level: { $0.usual }, autoMode: { false }, ask: { _ in .once })
        var text = "", steps: [Step] = []
        try await a.run([Prompt.message(.user, "when is my train tomorrow")]) { e in
            switch e {
            case .text(let t): text += t
            case .steps(let s): steps = s
            default: break
            }
        }
        return (text, steps)
    }

    @Test func chatAnswersFromFolderWhenCalendarIsEmptyAndDoesNotAskBack() async throws {
        let backend = LookupChat(answer: "Your train leaves tomorrow at 10:30 and comes from your folder Trip to Kornmark.", arguments: #"{"from":"tomorrow","words":"train"}"#)
        let zone = Calendar.current.timeZone
        let w = try CalendarRead().window("tomorrow", "", searching: true)
        let day = Day(w.from, zone)
        let entries = [DayLookup.Entry(folder: "Trip to Kornmark", kind: "plan", words: "Train R 41 to Kornmark", value: "\(day.iso)T10:30", end: "\(day.iso)T12:10", shown: "\(day.full) at 10:30")]
        let (text, steps) = try await run(backend: backend, entries: { _, _ in .read(entries) }, calendar: { _, _ in .empty("") })
        let toolResult = try #require(backend.requests.dropFirst().first?.messages.last?["content"]?.text)
        #expect(toolResult.contains("From your folders:"))
        #expect(toolResult.contains("Train R 41 to Kornmark") && toolResult.contains("10:30") && toolResult.contains("folder Trip to Kornmark"))
        #expect(text.contains("10:30") && text.contains("Trip to Kornmark") && !text.contains("?"))
        #expect(steps.last?.state == .done)
    }

    @Test func allEmptyIsOnePlainLine() async throws {
        let backend = LookupChat(answer: "Nothing is planned.", arguments: #"{"from":"tomorrow","words":"train"}"#)
        let read = CalendarRead()
        let w = try read.window("tomorrow", "", searching: true)
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = read.calendar.timeZone; f.dateFormat = "EEE d MMM yyyy"
        let span = f.string(from: w.from)
        _ = try await run(backend: backend, entries: { _, _ in .read([]) }, mail: { _, _, _ in .empty }, calendar: { _, _ in .empty("") })
        let toolResult = try #require(backend.requests.dropFirst().first?.messages.last?["content"]?.text)
        #expect(toolResult == "Calendar, folders and mail have nothing for \(span).")
    }

    @Test func mailAnswersWhenCalendarAndFoldersHaveNothing() async throws {
        let backend = LookupChat(answer: "The mail says 10:30.", arguments: #"{"from":"tomorrow","words":"train"}"#)
        let tool = try #require(Tools.named(CalendarRead.name))
        let a = Agent(backend: backend, model: "m", session: "s", budget: .of(window: 131_072), tools: [tool], context: { _ in
            var c = ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" })
            c.lookupCalendar = { _, _ in .empty("") }
            c.lookupFolders = { _, _ in .read([]) }
            c.lookupMail = { _, _, _ in .found("Found 1. Newest first.\n- Norland Rail: Your train at 10:30") }
            return c
        }, level: { $0.usual }, autoMode: { false }, ask: { _ in .once })
        try await a.run([Prompt.message(.user, "when is my train tomorrow")]) { _ in }
        let toolResult = try #require(backend.requests.dropFirst().first?.messages.last?["content"]?.text)
        #expect(toolResult.contains("Mail has:") && toolResult.contains("Your train at 10:30"))
    }

    @Test func anEntryOnAnotherDayStillReachesMail() async throws {
        let backend = LookupChat(answer: "Nothing came up.", arguments: #"{"from":"tomorrow","words":"train"}"#)
        let w = try CalendarRead().window("tomorrow", "", searching: true)
        let old = Day(w.from, Calendar.current.timeZone).plus(days: -240)
        let entries = [DayLookup.Entry(folder: "Old clinic", kind: "appointment", words: "Dentist last spring", value: "\(old.iso)T09:00", end: "\(old.iso)T09:00", shown: "\(old.full) at 09:00")]
        let (_, _) = try await run(backend: backend, entries: { _, _ in .read(entries) }, mail: { _, _, _ in .notSearched("No mail account is connected.") }, calendar: { _, _ in .empty("") })
        let toolResult = try #require(backend.requests.dropFirst().first?.messages.last?["content"]?.text)
        #expect(toolResult.contains("Mail was not searched: No mail account is connected.") && !toolResult.contains("Dentist last spring"))
    }

    @Test func aPartlyFailedCalendarIsNamedAndFoldersStillAnswer() async throws {
        let backend = LookupChat(answer: "Train at 10:30.", arguments: #"{"from":"tomorrow","words":"train"}"#)
        let w = try CalendarRead().window("tomorrow", "", searching: true)
        let day = Day(w.from, Calendar.current.timeZone)
        let entries = [DayLookup.Entry(folder: "Trip to Kornmark", kind: "plan", words: "Train to Kornmark", value: "\(day.iso)T10:30", end: "\(day.iso)T12:10", shown: "\(day.full) at 10:30")]
        _ = try await run(backend: backend, entries: { _, _ in .read(entries) }, calendar: { _, _ in .empty("Work was not read: the calendar server did not answer.") })
        let toolResult = try #require(backend.requests.dropFirst().first?.messages.last?["content"]?.text)
        #expect(toolResult.contains("Your calendar has nothing for") && toolResult.contains("Work was not read: the calendar server did not answer."))
        #expect(toolResult.contains("Train to Kornmark"))
    }

    @Test func aStalledCalendarDoesNotStopFolders() async throws {
        let backend = LookupChat(answer: "Train at 10:30.", arguments: #"{"from":"tomorrow","words":"train"}"#)
        let w = try CalendarRead().window("tomorrow", "", searching: true)
        let day = Day(w.from, Calendar.current.timeZone)
        let entries = [DayLookup.Entry(folder: "Trip to Kornmark", kind: "plan", words: "Train to Kornmark", value: "\(day.iso)T10:30", end: "\(day.iso)T12:10", shown: "\(day.full) at 10:30")]
        _ = try await run(backend: backend, entries: { _, _ in .read(entries) }, calendar: { _, _ in .unread("The calendar of this iPhone did not answer in time.", settings: false) })
        let toolResult = try #require(backend.requests.dropFirst().first?.messages.last?["content"]?.text)
        #expect(toolResult.contains("Your calendar was not read: The calendar of this iPhone did not answer in time."))
        #expect(toolResult.contains("Train to Kornmark"))
    }

    /// Live and a chat name the same first thing as the screens.
    @Test func aQuestionAboutTodayEndsWithTheOneListByDay() async throws {
        func ask(_ from: String, _ words: String = "", temporary: Bool = false) async throws -> Bool {
            try await CalendarRead.run(from, "", words, off: [], desk: nil, askUser: false, access: CalendarAccess(status: { .fullAccess }, consent: { true }, request: { true }),
                                       phoneRead: { _, _ in .init(events: [], any: true, used: true) }, order: { .init(text: "\nThe list.") }, temporary: temporary).hasSuffix("\nThe list.")
        }
        #expect(try await ask("today"))
        #expect(try await !ask("tomorrow"))
        #expect(try await !ask("today", "train"))
        #expect(try await !ask("today", temporary: true), "a temporary chat reads nothing that is kept")
    }

    @Test func aRealStalledPhoneCalendarRunsItsCatchAndStillReadsFolders() async throws {
        let zone = Calendar.current.timeZone
        let w = try CalendarRead().window("tomorrow", "", searching: true)
        let day = Day(w.from, zone)
        let entries = [DayLookup.Entry(folder: "Trip to Kornmark", kind: "plan", words: "Train to Kornmark", value: "\(day.iso)T10:30", end: "\(day.iso)T12:10", shown: "\(day.full) at 10:30")]
        let got = try await CalendarRead.run("tomorrow", "", "train", off: [], desk: nil, askUser: false,
            access: CalendarAccess(status: { .fullAccess }, consent: { true }, request: { true }),
            folders: { _, _ in .read(entries) }, mail: { _, _, _ in .notSearched("No mail account is connected.") },
            phoneRead: { _, _ in throw CalendarRead.stalled })
        #expect(got.contains("Your calendar was not read: The calendar of this iPhone did not answer in time."))
        #expect(got.contains("From your folders:") && got.contains("Train to Kornmark"))
    }

    @Test func anEntryOnTheSameDayThatMissesTheWordsStillReachesMail() async throws {
        let backend = LookupChat(answer: "Nothing came up.", arguments: #"{"from":"tomorrow","words":"train"}"#)
        let w = try CalendarRead().window("tomorrow", "", searching: true)
        let day = Day(w.from, Calendar.current.timeZone)
        let entries = [DayLookup.Entry(folder: "Clinic", kind: "appointment", words: "Dentist", value: "\(day.iso)T09:00", end: "\(day.iso)T09:00", shown: "\(day.full) at 09:00")]
        _ = try await run(backend: backend, entries: { _, _ in .read(entries) }, mail: { _, _, _ in .found("Found 1. Newest first.\n- Norland Rail: Your train at 10:30") }, calendar: { _, _ in .empty("") })
        let toolResult = try #require(backend.requests.dropFirst().first?.messages.last?["content"]?.text)
        #expect(toolResult.contains("Dentist") && toolResult.contains("Mail has:") && toolResult.contains("Your train at 10:30"))
    }

    @Test func switchedOffCalendarIsNamedOnce() async throws {
        let s = try StandIn()
        let app = try AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        try app.connect(url: s.url, key: "", list: ModelList.parse(Data(StandIn.models.utf8), url: s.url), chatModel: "auto")
        let id = try app.mail.keep(Mailbox("lookup-switch@example.test", Provider(name: "Other", imap: "i", smtp: "s")), "pw")
        app.mail.change(id) {
            $0.kind = .oauth
            $0.caldavCalendars = [RemoteCalendar(id: "work", name: "Work", href: "https://caldav.example.test/work/", account: "lookup-switch@example.test")]
        }
        var off = Set(EKEventStore().calendars(for: .event).map(\.calendarIdentifier))
        off.insert(CalendarDesk.calendarKey(id, "work"))
        let got = try await CalendarRead.run("tomorrow", "", "train", off: off, desk: app.calendars, askUser: false,
            access: CalendarAccess(status: { .fullAccess }, consent: { true }, request: { true }),
            folders: { _, _ in .read([]) }, mail: { _, _, _ in .empty })
        #expect(got.contains("Your calendar was not read: Every calendar is switched off for Caboose.") && !got.contains("Not read. Every"))
    }
}

@MainActor
struct LookupChatModelTests {
    private func app(_ s: StandIn) throws -> AppModel {
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(StandIn.models.utf8), url: s.url), chatModel: "auto")
        let id = try a.mail.keep(Mailbox("lookup-cal@example.test", Provider(name: "Other", imap: "i", smtp: "s")), "pw")
        a.mail.change(id) {
            $0.kind = .oauth
            $0.caldavCalendars = [RemoteCalendar(id: "work", name: "Work", href: "https://caldav.example.test/work/", account: "lookup-cal@example.test")]
        }
        return a
    }

    private func addTrain(_ a: AppModel) throws {
        let now = Date.now, day = Day(now, .current).plus(days: 1)
        let f = Folder(name: "Trip to Kornmark", at: now)
        f.state = .kept; f.kindName = Folder.tripKind; f.checked = now
        a.store.context.insert(f); a.store.number(f)
        f.entries = [FolderEntry(id: f.numbered(), kind: .plan, words: "Train to Kornmark", value: "\(day.iso)T10:30", quote: "Train R 41 on \(day.long) at 10:30.", mail: 0, at: now,
                                plan: Leg(type: Leg.train, number: "R 41", from: TripSpot(name: "Selvhaven"), to: TripSpot(name: "Kornmark"), end: "\(day.iso)T12:10").text)]
        try a.store.context.save()
    }

    private func toolResult(_ s: StandIn, _ i: Int) throws -> String {
        let j = try #require(JSON.parse(s.chats[i].body))
        return try #require(j["messages"]?.items?.last?["content"]?.text)
    }

    @Test func chatModelReadsFoldersFromTheAppStore() async throws {
        let s = try StandIn(.call("calendar_read", #"{"from":"tomorrow","words":"train"}"#), .words("Your train leaves at 10:30."))
        let a = try app(s); try addTrain(a)
        let c = ChatModel(a)
        c.submit("when is my train tomorrow"); await c.wait()
        let real = try toolResult(s, 1)
        #expect(s.chats.count == 2, "requests: \(s.chats.count)")
        #expect(real.contains("Train R 41 to Kornmark") && real.contains("10:30") && real.contains("folder Trip to Kornmark"), "tool: \(real)")
        #expect(c.entries.last?.text == "Your train leaves at 10:30.")
    }

    @Test func aTemporaryChatModelSearchesNeitherFoldersNorMail() async throws {
        let s = try StandIn(.call("calendar_read", #"{"from":"tomorrow","words":"train"}"#), .words("Nothing was searched."))
        let a = try app(s); try addTrain(a)
        a.calendarAccess = CalendarAccess(status: { .fullAccess }, consent: { true }, request: { true })
        let temp = ChatModel(a, store: try .temporary())
        temp.setTempResearchAndTools(true)
        temp.submit("when is my train tomorrow"); await temp.wait()
        let temporary = try toolResult(s, 1)
        #expect(temporary.contains("Your folders were not searched: This chat is temporary."))
        #expect(temporary.contains("Mail was not searched: This chat is temporary."))
        #expect(!temporary.contains("Train R 41 to Kornmark"))
    }

    @Test func chatModelSaysWhenMailNeedsAsking() async throws {
        let s = try StandIn(.call("calendar_read", #"{"from":"tomorrow","words":"train"}"#), .words("Mail was not searched."))
        let a = try app(s)
        _ = try a.mail.keep(Mailbox("lookup-mail@example.test", Provider(name: "Other", imap: "i", smtp: "s")), "pw")
        a.settings.levels[MailTools.search] = .ask
        let c = ChatModel(a)
        c.submit("when is my train tomorrow"); await c.wait()
        let tool = try toolResult(s, 1)
        #expect(tool.contains("Mail was not searched: email_search needs asking. Call email_search to ask."))
    }

    @Test func chatModelSaysWhenMailIsOff() async throws {
        let s = try StandIn(.call("calendar_read", #"{"from":"tomorrow","words":"train"}"#), .words("Mail was not searched."))
        let a = try app(s)
        _ = try a.mail.keep(Mailbox("lookup-mail@example.test", Provider(name: "Other", imap: "i", smtp: "s")), "pw")
        a.settings.levels[MailTools.search] = .off
        let c = ChatModel(a)
        c.submit("when is my train tomorrow"); await c.wait()
        let tool = try toolResult(s, 1)
        #expect(tool.contains("Mail was not searched: email_search is off."))
    }

    private func addDentist(_ a: AppModel, day: Day) throws {
        let now = Date.now
        let f = Folder(name: "Clinic", at: now)
        f.state = .kept; f.checked = now
        a.store.context.insert(f); a.store.number(f)
        f.entries = [FolderEntry(id: f.numbered(), kind: .appointment, words: "Dentist", value: "\(day.iso)T09:00", quote: "Dentist on \(day.long) at 09:00.", mail: 0, at: now)]
        try a.store.context.save()
    }

    private func box(_ id: Int, _ address: String) -> Mailbox {
        var b = Mailbox(address, Provider(name: "Other", imap: "i", smtp: "s"))
        b.id = id
        return b
    }

    private func desk(_ boxes: [Mailbox], _ backend: LookupFakeMail, works: @escaping (Mailbox) -> Bool = { _ in true }) -> MailDesk {
        MailDesk(boxes: { boxes }, works: works, found: FoundAddresses(), open: { _ in backend }, now: { .now })
    }

    @Test func chatModelAllowedMailFindsTicket() async throws {
        let s = try StandIn(.call("calendar_read", #"{"from":"tomorrow","words":"train"}"#), .words("Your train leaves at 10:30."))
        let a = try app(s)
        _ = try a.mail.keep(Mailbox("lookup-mail@example.test", Provider(name: "Other", imap: "i", smtp: "s")), "pw")
        let now = Date.now
        try addDentist(a, day: Day(now, .current).plus(days: 1))
        let m = Mail(uid: 7, from: "rail@example.test", name: "Rail", to: "lookup-mail@example.test", subject: "Your train ticket", date: now.addingTimeInterval(-7 * 86_400),
                     id: "<7@rail.example>", unread: false, parsed: Parsed(text: "Your train to Kornmark leaves tomorrow at 10:30."))
        let backend = LookupFakeMail([m])
        a.mailDesk = desk([box(1, "lookup-mail@example.test")], backend)
        let c = ChatModel(a)
        c.submit("when is my train tomorrow"); await c.wait()
        let tool = try toolResult(s, 1)
        #expect(tool.contains("Mail has:") && tool.contains("Your train ticket"), "tool: \(tool)")
        #expect(backend.criteria.contains("TEXT \"train\""), "criteria: \(backend.criteria)")
    }

    @Test func chatModelMailWindowEndsAtTodayForAFarFutureDay() async throws {
        let today = Day(Date.now, .current)
        let future = today.plus(days: 300)
        let s = try StandIn(.call("calendar_read", #"{"from":"\#(future.iso)","words":"flight"}"#), .words("Nothing came up."))
        let a = try app(s)
        _ = try a.mail.keep(Mailbox("lookup-mail@example.test", Provider(name: "Other", imap: "i", smtp: "s")), "pw")
        try addDentist(a, day: future)
        let backend = LookupFakeMail([])
        a.mailDesk = desk([box(1, "lookup-mail@example.test")], backend)
        let c = ChatModel(a)
        c.submit("when is my flight"); await c.wait()
        let tool = try toolResult(s, 1)
        let since = try ImapSearch.date(today.plus(days: -59).iso), before = try ImapSearch.date(today.plus(days: 1).iso)
        let oldSince = try ImapSearch.date(future.plus(days: -59).iso), oldBefore = try ImapSearch.date(future.plus(days: 1).iso)
        #expect(backend.criteria.contains("SINCE \(since)") && backend.criteria.contains("BEFORE \(before)"), "criteria: \(backend.criteria)")
        #expect(!backend.criteria.contains(oldSince) && !backend.criteria.contains(oldBefore))
        #expect(tool.contains("in the last 60 days."))
    }

    @Test func chatModelPastDayMailWordingIsNotLastSixtyDays() async throws {
        let past = Day(Date.now, .current).plus(days: -8)
        let s = try StandIn(.call("calendar_read", #"{"from":"\#(past.iso)","words":"train"}"#), .words("Nothing came up."))
        let a = try app(s)
        _ = try a.mail.keep(Mailbox("lookup-mail@example.test", Provider(name: "Other", imap: "i", smtp: "s")), "pw")
        try addDentist(a, day: past)
        let backend = LookupFakeMail([])
        a.mailDesk = desk([box(1, "lookup-mail@example.test")], backend)
        let c = ChatModel(a)
        c.submit("when is my train"); await c.wait()
        let tool = try toolResult(s, 1)
        #expect(tool.contains("in the 60 days before the day asked about."), "tool: \(tool)")
        #expect(!tool.contains("last 60 days"), "tool: \(tool)")
    }

    @Test func chatModelOneFailedMailboxSaysWhichWasSearched() async throws {
        let s = try StandIn(.call("calendar_read", #"{"from":"tomorrow","words":"train"}"#), .words("Nothing came up."))
        let a = try app(s)
        _ = try a.mail.keep(Mailbox("lookup-mail@example.test", Provider(name: "Other", imap: "i", smtp: "s")), "pw")
        try addDentist(a, day: Day(Date.now, .current).plus(days: 1))
        let work = box(1, "work@example.test"), home = box(2, "home@example.test")
        let backend = LookupFakeMail([])
        a.mailDesk = desk([work, home], backend, works: { $0.address == "work@example.test" })
        let c = ChatModel(a)
        c.submit("when is my train tomorrow"); await c.wait()
        let tool = try toolResult(s, 1)
        #expect(tool.contains("Searched work@example.test") && tool.contains("Not searched: home@example.test"), "tool: \(tool)")
        #expect(!tool.contains("Mail was not searched"), "tool: \(tool)")
    }
}
