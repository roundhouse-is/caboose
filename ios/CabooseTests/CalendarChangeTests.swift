import EventKit
import Foundation
import Testing
@testable import Caboose

private final class CalendarChangeBundle {}

/// A calendar server with the events of one calendar. It keeps to the ETag: a write that names an old one is refused. Nothing leaves the test.
nonisolated final class DavWeb: URLProtocol, @unchecked Sendable {
    private static let lock = NSLock()
    nonisolated(unsafe) private static var kept: [String: String] = [:]
    nonisolated(unsafe) private static var tags: [String: Int] = [:]
    /// Every write with the ETag it names.
    nonisolated(unsafe) static var writes: [(String, String?)] = []
    /// Whether it says the new ETag after a write, which it does not have to. `good`: how many writes it takes.
    nonisolated(unsafe) static var tells = true, good = Int.max
    /// It says no ETag when it is asked for an event either.
    nonisolated(unsafe) static var mute = false
    /// The next write comes through, and its answer is lost on the way.
    nonisolated(unsafe) static var lose = false
    /// Called before each write, to change something in between.
    nonisolated(unsafe) static var before: () -> Void = {}
    /// Called before each write with the request, so a test can hold one calendar without blocking another.
    nonisolated(unsafe) static var beforeRequest: (URLRequest) -> Void = { _ in }
    /// A request whose answer waits for this gate in the background, so one calendar does not block another.
    nonisolated(unsafe) static var gateFor: (URLRequest) -> DispatchSemaphore? = { _ in nil }
    static let path = "/home/work/a.ics"

    static var events: [String: String] { lock.withLock { kept } }
    static func clear() { lock.withLock { kept = [:]; tags = [:]; writes = []; tells = true; mute = false; good = .max; lose = false; before = {}; beforeRequest = { _ in }; gateFor = { _ in nil } } }
    static func take(_ path: String) { lock.withLock { kept[path] = nil } }
    static func set(_ path: String, _ ics: String) { lock.withLock { kept[path] = ics; tags[path, default: 0] += 1 } }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        let req = request
        let load: @Sendable () -> Void = { [self] in
            var data = req.httpBody ?? Data()
            if let s = req.httpBodyStream {
                s.open()
                var b = [UInt8](repeating: 0, count: 65_536)
                while case let n = s.read(&b, maxLength: b.count), n > 0 { data.append(contentsOf: b[0..<n]) }
            }
            let (code, body, tag) = Self.answer(req, String(decoding: data, as: UTF8.self))
            if Self.lose, req.httpMethod != "REPORT" { Self.lose = false; client?.urlProtocol(self, didFailWithError: URLError(.networkConnectionLost)); return }
            client?.urlProtocol(self, didReceive: HTTPURLResponse(url: req.url!, statusCode: code, httpVersion: "HTTP/1.1", headerFields: tag.map { ["ETag": $0] } ?? [:])!, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: Data(body.utf8))
            client?.urlProtocolDidFinishLoading(self)
        }
        if let gate = Self.gateFor(request) {
            DispatchQueue.global().async {
                _ = gate.wait(timeout: .now() + 5)
                load()
            }
        } else {
            load()
        }
    }
    override func stopLoading() {}

    private static func answer(_ r: URLRequest, _ body: String) -> (Int, String, String?) {
        let path = r.url?.path(percentEncoded: true) ?? ""
        func tag(_ p: String) -> String { "\"\(tags[p] ?? 0)\"" }
        if r.httpMethod == "REPORT" {
            let uid = body.firstMatch(of: /<c:text-match[^>]*>([^<]*)</).map { String($0.1) }
            return lock.withLock { (207, #"<?xml version="1.0"?><d:multistatus xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav">"# + kept.filter { uid == nil || $0.value.contains("UID:\(uid!)") }.map { p, i in
                "<d:response><d:href>\(p)</d:href><d:propstat><d:prop><d:getetag>\(mute ? "" : tag(p))</d:getetag><c:calendar-data>\(i.replacingOccurrences(of: "&", with: "&amp;").replacingOccurrences(of: "<", with: "&lt;"))</c:calendar-data></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"
            }.joined() + "</d:multistatus>", nil) }
        }
        before()
        beforeRequest(r)
        let match = r.value(forHTTPHeaderField: "If-Match")
        return lock.withLock {
            writes.append((r.httpMethod ?? "", match))
            if writes.count > good { return (503, "", nil) }
            if let match, kept[path] == nil || match != tag(path) { return (412, "", nil) }
            if r.value(forHTTPHeaderField: "If-None-Match") == "*", kept[path] != nil { return (412, "", nil) }
            if r.httpMethod == "DELETE" { kept[path] = nil; return (204, "", nil) }
            kept[path] = body; tags[path, default: 0] += 1
            return (204, "", tells ? tag(path) : nil)
        }
    }
}

/// Asks for one new event, then answers with the result it was given.
private nonisolated final class Halves: ChatBackend, @unchecked Sendable {
    private let lock = NSLock(), call: String
    private var last = ""
    init(_ call: String) { self.call = call }
    /// What the tool said to the model.
    var told: String { lock.withLock { last } }
    func chat(_ r: ChatRequest) -> AsyncThrowingStream<ChatEvent, Error> {
        AsyncThrowingStream { c in
            if let m = r.messages.last(where: { $0["role"]?.text == "tool" }) { lock.withLock { last = m["content"]?.text ?? "" }; c.yield(.text("It is at three.")) } else { c.yield(.calls([ToolCall(id: "c1", name: EventPlan.name, arguments: call)])) }
            c.yield(.done(finish: "stop", model: nil)); c.finish()
        }
    }
}

/// Changing, moving and taking out, with the cases that both apps share and with the way back.
@Suite(.serialized) @MainActor struct CalendarChangeTests {
    let web = DavWeb.self, mail: Mailboxes, desk: CalendarDesk
    private let berlin: Calendar = { var c = Calendar(identifier: .gregorian); c.timeZone = TimeZone(identifier: "Europe/Berlin")!; return c }()
    private let shared: JSON

    init() throws {
        DavWeb.clear()
        let folder = URL.temporaryDirectory.appending(path: UUID().uuidString, directoryHint: .isDirectory)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        mail = Mailboxes(folder: folder, secrets: Secrets(saved: false))
        desk = CalendarDesk(mail: mail, proton: ProtonCalendars(folder: folder, saved: false), client: CalDavClient(protocols: [DavWeb.self]), named: { _ in "" })
        let id = try mail.keep(Mailbox("me@example.test", Provider(name: "Other", imap: "imap.post.example", smtp: "smtp.post.example")), "app-pass")
        mail.change(id) { $0.caldavCalendars = [RemoteCalendar(id: "work", name: "Work", href: "https://imap.post.example/home/work/", account: "me@example.test")]; $0.calendarState = "found" }
        let url = try #require(Bundle(for: CalendarChangeBundle.self).url(forResource: "calendar-change", withExtension: "json"))
        shared = try #require(JSON.parse(String(contentsOf: url, encoding: .utf8)))
    }

    // MARK: Shared cases

    private func cases(_ k: String) throws -> [JSON] { try #require(shared[k]?.items) }
    private func ms(_ s: String) -> Date { When.date(s, zone: berlin.timeZone)! }
    private func event(_ e: JSON?) -> Occurrence? {
        guard let e, e.fields != nil, let from = e["start"]?.text, let to = e["end"]?.text else { return nil }
        let day = from.count == 10
        return Occurrence(title: e["title"]?.text ?? "", begin: ms(from), end: day ? berlin.date(byAdding: .day, value: 1, to: ms(to))! : ms(to), allDay: day, place: e["place"]?.text ?? "", notes: e["notes"]?.text ?? "", calendar: e["calendar"]?.text ?? "")
    }
    private func said(_ j: JSON?) throws -> Arguments { let j = try #require(j); return try #require(Arguments(json: j)) }
    private func facts(_ f: JSON?) -> EventFacts { EventFacts(repeats: f?["repeats"]?.flag == true, changed: f?["changed"]?.count ?? 0, guests: f?["guests"]?.count ?? 0, host: f?["host"]?.text ?? "") }
    private func lines(_ l: JSON?) -> String? { l?.items.map { $0.compactMap(\.text).map { $0 + "\r\n" }.joined() } }
    private func ics(_ say: String) throws -> String { try #require(lines(cases("ics").first { $0["say"]?.text == say }?["ics"])) }

    @Test func lockKeysSeparateCalendars() {
        let p = Step(id: "p", tool: EventPlan.name, arguments: "{}", state: .done, events: ["p1"])
        let w = EventBack(how: .added, id: "caldav:1:/home/work/a.ics", title: "A", begin: .now, account: 1, calendar: "work", href: "/home/work/a.ics", uid: "a")
        let h = EventBack(how: .added, id: "caldav:1:/home/home/b.ics", title: "B", begin: .now, account: 1, calendar: "home", href: "/home/home/b.ics", uid: "b")
        let sW = Step(id: "w", tool: EventPlan.name, arguments: "{}", state: .done, adds: [w])
        let sH = Step(id: "h", tool: EventPlan.name, arguments: "{}", state: .done, adds: [h])
        var wChanged = w; wChanged.how = .changed
        var hChanged = h; hChanged.how = .changed
        let sBoth = Step(id: "b", tool: CalendarChange.name, arguments: "{}", state: .done, undo: CalendarChange.encoded([wChanged, hChanged]))
        #expect(EventChain.lockKeys([p, sW, sH], at: 0) == ["phone"])
        #expect(EventChain.lockKeys([p, sW, sH], at: 1) == ["remote:1:work"])
        #expect(EventChain.lockKeys([p, sW, sH], at: 2) == ["remote:1:home"])
        #expect(EventChain.lockKeys([sW, sBoth], at: 0) == ["remote:1:work", "remote:1:home"])
    }

    @Test func anIdIsTheSameOnBothPhones() throws {
        for c in try cases("ids") {
            let id = EventId.of(c["key"]?.text ?? "", c["title"]?.text ?? "", ms(c["start"]?.text ?? ""))
            #expect(id == c["id"]?.text && EventId.begin(id) == ms(c["start"]?.text ?? ""))
        }
        #expect(EventId.begin("choir-1@example.test") == nil && EventId.begin("2027-01-12-Nele") == nil)
    }

    /// Red while a second half after a pause put a second event beside the one of the first half.
    @Test func whatCabooseHasJustPutInIsMeantAgain() throws {
        for c in try cases("corrects") {
            let there = try #require(c["there"]?.items).enumerated().map { i, e in var o = try #require(event(e)); o.uid = "e\(i)@example.test"; return o }
            let made = Set(try #require(c["made"]?.items).compactMap(\.count).map { EventId.of(there[$0]) }), n = try #require(event(c["new"]))
            #expect(EventEdits.corrects(n.title, n.begin..<n.end, allDay: n.allDay, there, made: made, berlin) == c["is"]?.count.map { there[$0] }, "\(c["say"]?.text ?? "")")
        }
    }

    @Test func anEventOfTheSameDayWithSuchANameIsTheOneThatIsMeant() throws {
        for c in try cases("kin") {
            let there = try #require(c["there"]?.items).compactMap(event)
            #expect(EventEdits.kin(c["title"]?.text ?? "", ms(c["start"]?.text ?? ""), there, berlin) == c["is"]?.count.map { there[$0] }, "\(c["say"]?.text ?? "")")
        }
    }

    @Test func onlyWhatTheCallSaysBecomesAnother() throws {
        for c in try cases("after") {
            let say = c["say"]?.text ?? "", e = try #require(EventEdits.of(said(c["edit"])).first), was = try #require(event(c["was"]))
            if let why = c["error"]?.text { #expect(throws: ToolFault.self, "\(say): \(why)") { try EventEdits.after(was, e, berlin) } } else { #expect(try EventEdits.after(was, e, berlin) == event(c["now"]), "\(say)") }
        }
    }

    @Test func theSameEventAgainIsAChangeWhenItSaysSomethingNew() async throws {
        for c in try cases("again") {
            let say = c["say"]?.text ?? ""
            var was = try #require(event(c["was"]))
            was.event.facts = EventFacts()
            let there = was, p = try EventPlan(said(c["new"]), now: ms("2026-12-26T10:00"), calendar: berlin, there: { _, _ in [there] })
            await p.look()
            #expect(p.events[0].again && p.events[0].change?.now == event(c["now"]) && p.idle == (event(c["now"]) == nil), "\(say)")
        }
    }

    @Test func theCardSaysWhatElseHappens() throws {
        let o = Occurrence(title: "A", begin: .now, end: .now)
        for c in try cases("checks") { #expect(EventEdits.checks(c["out"]?.flag == true ? nil : o, facts(c["facts"]), all: c["all"]?.flag == true, kept: c["kept"]?.flag == true) == c["lines"]?.items?.compactMap(\.text)) }
    }

    @Test func onlyTheLinesThatChangeAreWrittenOver() throws {
        for c in try cases("ics") {
            let say = c["say"]?.text ?? "", was = try #require(event(c["was"])), text = try #require(lines(c["ics"])), all = c["all"]?.flag == true
            if c["error"] != nil { #expect(throws: ToolFault.self, "\(say)") { try IcalEdit.change(text, was, event(c["now"]), all: all, berlin.timeZone) } } else { #expect(try IcalEdit.change(text, was, event(c["now"]), all: all, berlin.timeZone) == lines(c["out"]), "\(say)") }
        }
        for c in try cases("facts") { #expect(try IcalEdit.facts(#require(lines(c["ics"])), own: Set(c["own"]?.items?.compactMap(\.text) ?? [])) == facts(c["facts"]), "\(c["say"]?.text ?? "")") }
    }

    @Test func aDayAtASkippedHourIsChangedAloneOnce() throws {
        let text = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nBEGIN:VEVENT\r\nUID:swim-9\r\nDTSTART;TZID=Europe/Berlin:20270321T023000\r\nDTEND;TZID=Europe/Berlin:20270321T033000\r\nRRULE:FREQ=WEEKLY;COUNT=3\r\nSUMMARY:Swim\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"
        let was = Occurrence(title: "Swim", begin: ms("2027-03-28T03:30"), end: ms("2027-03-28T04:30"))
        func day(_ ics: String, _ d: String) -> [Occurrence] {
            let from = ISO8601DateFormatter().date(from: "\(d)T00:00:00Z")!
            return Ical.occurrences(ics, from: from, to: from.addingTimeInterval(86_400), calendar: "Work", zone: berlin.timeZone)
        }
        var now = was; now.place = "Pool Nord"
        let changed = try #require(try IcalEdit.change(text, was, now, all: false, berlin.timeZone))
        #expect(day(changed, "2027-03-28").map(\.place) == ["Pool Nord"])
        #expect(day(changed, "2027-03-28").filter { $0.title == "Swim" }.count == 1)
        #expect(day(changed, "2027-03-21").map(\.place) == [""])
        #expect(day(changed, "2027-04-04").map(\.place) == [""])
        let removed = try #require(try IcalEdit.change(text, was, nil, all: false, berlin.timeZone))
        #expect(day(removed, "2027-03-28").isEmpty)
        #expect(day(removed, "2027-03-21").map(\.title) == ["Swim"])
        #expect(day(removed, "2027-04-04").map(\.title) == ["Swim"])
    }

    // MARK: Through an account

    private var reach: CalendarChange.Reach { .init(desk: desk, phone: { _, _ in [] }) }
    private func args(_ s: String) throws -> Arguments { try #require(Arguments(s)) }
    private func id(_ title: String, _ day: String) async throws -> String {
        let all = await reach.all(ms(day), ms(day) + 86_400)
        return EventId.of(try #require(all.first { $0.title == title }))
    }
    private func change(_ c: String...) throws -> Arguments { try args("{\"changes\":[\(c.joined(separator: ","))]}") }
    private func go(_ a: Arguments) async throws -> [EventBack] { try await CalendarChange.write(CalendarChange.steps(a, reach, berlin), reach).back }
    private var now: String? { web.events[web.path] }

    @Test func aChangeThroughAnAccountKeepsThePeopleTheRepeatAndTheAlarms() async throws {
        let rich = try ics("One day of a series gets a text of its own")
        for tells in [true, false] {
            web.clear(); web.tells = tells; web.set(web.path, rich)
            let id = try await id("Choir", "2027-01-11"), a = try change(#"{"id":"\#(id)","location":"Town hall","series":"all"}"#)
            let card = try await EventPlan(steps: CalendarChange.steps(a, reach, berlin), calendar: berlin).summary
            #expect(card.hasPrefix("Change \"Choir\" in Work?") && card.contains("This repeats. All of its days change") && card.contains("1 other person is invited"), "\(card)")
            let back = try await go(a), text = try #require(now)
            for l in rich.components(separatedBy: "\r\n") where !l.isEmpty { #expect(text.contains(l), "\(l) is gone") }
            #expect(text.contains("LOCATION:Town hall") && web.writes.count == 1 && web.writes[0].1 != nil)
            #expect(await CalendarChange.undo(CalendarChange.decoded(CalendarChange.encoded(back)), reach) == 1)
            #expect(now == rich)
        }
    }

    @Test func twoDaysOfOneSeriesComeBackToo() async throws {
        let rich = try ics("One day of a series gets a text of its own")
        web.set(web.path, rich)
        let one = try await id("Choir", "2027-01-11"), two = try await id("Choir", "2027-02-01")
        let back = try await go(change(#"{"id":"\#(one)","start":"20:00"}"#, #"{"id":"\#(two)","remove":true}"#))
        #expect(web.writes.count == 2)
        #expect(await CalendarChange.undo(back, reach) == 2)
        #expect(now == rich)
    }

    @Test func whatSomebodyChangesMeanwhileIsNotWrittenOver() async throws {
        let one = try ics("A place is one new line, and all else stays as it was"), other = one.replacingOccurrences(of: "teal", with: "red")
        web.set(web.path, one)
        let a = try await change(#"{"id":"\#(id("Dentist", "2027-01-07"))","location":"Town hall"}"#)
        web.before = { DavWeb.before = {}; DavWeb.set(DavWeb.path, other) }
        await #expect(throws: ToolFault.self) { try await go(a) }
        #expect(now == other)
        let back = try await go(a), by = try #require(now).replacingOccurrences(of: "red", with: "blue")
        web.set(web.path, by)
        #expect(await CalendarChange.undo(back, reach) == 0)
        #expect(now == by)
    }

    @Test func aLostAnswerIsNoLostChange() async throws {
        let one = try ics("A place is one new line, and all else stays as it was")
        web.set(web.path, one); web.lose = true
        let back = try await go(change(#"{"id":"\#(id("Dentist", "2027-01-07"))","location":"Town hall"}"#))
        #expect(now?.contains("LOCATION:Town hall") == true)
        #expect(await CalendarChange.undo(back, reach) == 1)
        #expect(now == one)
    }

    @Test func addingByItselfStillAsksWhenOtherPeopleAreThere() async throws {
        func plan(_ guests: Int) async throws -> EventPlan {
            let o = Occurrence(title: "Planning", begin: ms("2027-01-14T11:00"), end: ms("2027-01-14T12:00"), event: .init(id: "p1", facts: EventFacts(guests: guests)))
            let p = try EventPlan(args(#"{"title":"Planning","start":"2027-01-14T11:00","location":"Room Birke"}"#), calendar: berlin) { _, _ in [o] }
            await p.look()
            return p
        }
        #expect(try await plan(1).tells)
        #expect(try await !plan(0).tells)
    }

    @Test func anEventIsTakenOutAndComesBackAndOneThatNeverWasIsNot() async throws {
        let one = try ics("A place is one new line, and all else stays as it was")
        web.set(web.path, one)
        let id = try await id("Dentist", "2027-01-07"), back = try await go(change(#"{"id":"\#(id)","remove":true}"#))
        #expect(web.events.isEmpty)
        #expect(await CalendarChange.undo(back, reach) == 1)
        #expect(now == one)
        for x in ["2027-01-07-dentist", "", "k00000-0000"] { await #expect(throws: ToolFault.self) { try await CalendarChange.steps(change(#"{"id":"\#(x)","remove":true}"#), reach, berlin) } }
        #expect(try await CalendarChange.steps(change(#"{"id":"\#(id)","title":"Dentist"}"#), reach, berlin).isEmpty, "nothing new is no change")
    }

    @Test func removeWithNewFieldsIsRejectedAndEchoedOldFieldsStillDelete() async throws {
        let o = Occurrence(title: "Dentist", begin: ms("2027-01-07T15:00"), end: ms("2027-01-07T16:00"), event: .init(id: "d1", facts: EventFacts()))
        let r = CalendarChange.Reach(desk: nil, phone: { _, _ in [o] })
        let eid = EventId.of(o)
        await #expect(throws: ToolFault.self) { try await CalendarChange.steps(change(#"{"id":"\#(eid)","remove":true,"start":"2027-01-08T10:00"}"#), r, berlin) }
        await #expect(throws: ToolFault.self) { try await CalendarChange.steps(change(#"{"id":"\#(eid)","remove":true,"title":"Haircut"}"#), r, berlin) }
        let echoed = try await CalendarChange.steps(change(#"{"id":"\#(eid)","remove":true,"title":"Dentist","start":"2027-01-07T15:00"}"#), r, berlin)
        #expect(echoed.count == 1 && echoed[0].now == nil)
        #expect(CalendarChange.description.contains("from/to") && CalendarChange.description.contains("contacts"))
        let readDesc = Tools.all.first { $0.name == CalendarRead.name }?.description ?? ""
        #expect(readDesc.contains("without from or to"))
    }

    @Test func aCalendarThatCanOnlyBeReadSaysSo() async throws {
        let o = Occurrence(title: "Epiphany", begin: ms("2027-01-06T10:00"), end: ms("2027-01-06T11:00"), calendar: "Holidays", event: .init(id: "h1"))
        let r = CalendarChange.Reach(desk: nil, phone: { _, _ in [o] })
        do { _ = try await CalendarChange.steps(change(#"{"id":"\#(EventId.of(o))","remove":true}"#), r, berlin); Issue.record("it was taken") }
        catch { #expect(error.told("").hasPrefix("\"Epiphany\" is in a calendar that can only be read (Holidays)")) }
    }

    @Test func aMailThatWasOnlySearchedIsReadBeforeAnEventWithoutAPlace() throws {
        func step(_ tool: String, _ result: String = "Found 2. Newest first.") -> Step { Step(id: "1", tool: tool, arguments: "{}", state: .done, result: result) }
        let bare = try args(#"{"events":[{"title":"A","start":"2027-01-12T10:00","location":"Room 4"},{"title":"B","start":"2027-01-13T10:00","location":""}]}"#), whole = try args(#"{"title":"A","start":"2027-01-12T10:00","location":"Room 4"}"#)
        func unread(_ a: Arguments, _ s: Step...) -> Bool { EventPlan.unread("calendar_add", a, s) }
        #expect(unread(bare, step("email_search")))
        #expect(!unread(whole, step("email_search")) && !unread(bare) && !unread(bare, step("email_search", "Nothing found.")))
        #expect(!unread(bare, step("email_search"), step("email_read")) && !unread(bare, step("email_search"), step("calendar_add")), "asked once")
    }

    @Test func aReceiptSaysWhatWasDone() {
        #expect(CalendarChange.receipt("Changed 2 events and took 1 out.\n- A") == "Changed 2 events and took 1 out")
        #expect(CalendarChange.receipt("Added \"Swimming\" to Family for Fri {id: a}.\nChanged 1 event.\n- Dentist") == "Added 1 event and changed 1 event")
        #expect(CalendarChange.receipt("Added 2 events to Family:\n- A\nChanged 1 event.\n- Dentist") == "Added 2 events and changed 1 event")
    }

    // MARK: Adding by itself, with other people there

    /// A run without a person gets `.stopped`, and its notice says that it needs the OK, see `TimetableTests`.
    @Test func addingByItselfLeavesOtherPeopleAloneWithoutAnOK() async throws {
        let rich = try ics("One day of a series gets a text of its own")
        web.set(web.path, rich)
        // The hour of that evening on this machine: a time in a call is one of the phone.
        let hour = Date.ISO8601FormatStyle(timeZone: .current).year().month().day().time(includingFractionalSeconds: false).format(ms("2027-01-11T19:00"))
        let a = #"{"title":"Choir","start":"\#(hour)","location":"Town hall"}"#
        func perform(_ answer: Approval.Answer, auto: Bool = false) async throws -> (asked: [String], steps: [Step]) {
            var asked: [String] = [], steps: [Step] = []
            let tool = try #require(Tools.all.first { $0.name == EventPlan.name })
            let agent = Agent(backend: Server(url: "https://model.example", key: ""), model: "", session: "s", budget: .of(window: 128_000), tools: [tool],
                              context: { [desk] alarm in ToolContext(draw: { _, _ in "" }, alarm: alarm, search: { _ in "" }, calendars: desk) }, level: { _ in .auto }, autoMode: { auto }, ask: { asked.append($0.summary); return answer })
            _ = try? await agent.perform(ToolCall(id: "c1", name: tool.name, arguments: a), tool, &steps) { _ in }
            return (asked, steps)
        }
        for answer in [Approval.Answer.stopped, .no] {
            let (asked, steps) = try await perform(answer)
            #expect(asked.count == 1 && asked[0].contains("other person is invited"), "\(asked)")
            #expect(now == rich && web.writes.isEmpty && steps.last?.state == .skipped)
        }
        let (asked, _) = try await perform(.no, auto: true)
        #expect(asked.isEmpty && now != rich, "auto mode is the person's yes to all")
    }

    /// The look for an event of the same name on that day comes once. A call that went back for its day or its time is no such look: red while it was,
    /// and the lesson then stood twice. The line for the model after an event is not in its step either.
    @Test func aCallThatWentBackIsNoEarlierLookAtTheDay() async throws {
        web.set(web.path, try ics("One day of a series gets a text of its own"))
        let hour = Date.ISO8601FormatStyle(timeZone: .current).year().month().day().time(includingFractionalSeconds: false).format(ms("2027-01-11T20:00"))
        let a = try #require(Arguments(#"{"title":"Choir","start":"\#(hour)","location":"Town hall"}"#)), c = ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" }, calendars: desk)
        let said = try #require(await EventPlan.first(EventPlan.name, a, [], c))
        let looked = Step(id: "1", tool: EventPlan.name, arguments: "{}", state: .done, result: said)
        var back = looked
        back.result = "Nothing was added yet. The day does not fit."; back.corrected = "The paper says 7 January, not 11 January."
        #expect(await EventPlan.first(EventPlan.name, a, [looked], c) == nil)
        #expect(await EventPlan.first(EventPlan.name, a, [back], c) == said)
        #expect(await EventPlan.first(EventPlan.name, a, [back, looked], c) == nil)
        let told = "Changed 1 event.\n- Dentist, Thu 7 Jan 2027, 16:00 {id: a1b2}\n" + CalendarChange.seen
        #expect(StepText.shown(CalendarChange.name, told) == "Changed 1 event.\n- Dentist, Thu 7 Jan 2027, 16:00", "\(StepText.shown(CalendarChange.name, told))")
        // The same in a chat saved before the mark, and the line about a place, which is for the model too.
        #expect(StepText.shown(CalendarChange.name, told.replacingOccurrences(of: StepText.modelMark, with: "")) == "Changed 1 event.\n- Dentist, Thu 7 Jan 2027, 16:00")
        let bare = "Added 1 event to Home.\n- Dinner, Mon 28 Dec 2026, 19:00 {id: a1b2}\n" + StepText.modelMark + "Without a place: Dinner. If the source has one, add it with calendar_change. Else do not speak of it."
        #expect(StepText.shown(EventPlan.name, bare) == "Added 1 event to Home.\n- Dinner, Mon 28 Dec 2026, 19:00")
        #expect(StepText.shown(EventPlan.name, bare.replacingOccurrences(of: StepText.modelMark, with: "")) == "Added 1 event to Home.\n- Dinner, Mon 28 Dec 2026, 19:00")
    }

    /// "Put a haircut in my calendar on Monday", a pause, "At three": it was a second event beside the one for all day.
    @Test func aSecondHalfChangesTheEventOfTheFirst() async throws {
        web.set("/home/work/hair-1.ics", "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nBEGIN:VEVENT\r\nUID:hair-1\r\nDTSTART;VALUE=DATE:20270111\r\nDTEND;VALUE=DATE:20270112\r\nSUMMARY:Haircut\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n")
        let day = Calendar.current.date(from: DateComponents(year: 2027, month: 1, day: 11))!
        let there = try #require(await reach.all(day, day + 86_400).first { $0.title == "Haircut" })
        let model = Halves(#"{"events":[{"title":"haircut","start":"2027-01-11T15:00","end":false,"location":"none","reminder":"1 hour"}]}"#)
        var asked: [String] = []
        var agent = Agent(backend: model, model: "", session: "s", budget: .of(window: 128_000), tools: Tools.all.filter { [EventPlan.name, CalendarChange.name].contains($0.name) },
                          context: { [desk] alarm in ToolContext(draw: { _, _ in "" }, alarm: alarm, search: { _ in "" }, calendars: desk) }, level: { _ in .auto }, autoMode: { false }, ask: { asked.append($0.summary); return .once })
        agent.justBefore = [Step(id: "c0", tool: EventPlan.name, arguments: "", state: .done, result: "Added 1 event to Work.\n- Haircut, Mon 11 Jan 2027, all day {id: \(EventId.of(there))}")]
        try await agent.run([Prompt.message(.user, "At three in the afternoon")]) { _ in }
        let left = web.events.values.filter { $0.contains("haircut") || $0.contains("Haircut") }
        #expect(left.count == 1 && left[0].contains("T") && !left[0].contains("VALUE=DATE:20270111"), "\(left)")
        #expect(asked.count <= 1 && model.told.contains("Changed 1 event.") && model.told.contains("No reminder was set with it"), "\(asked) \(model.told)")
    }

    // MARK: The time zone

    @Test func aZoneStaysOnlyWhenASourceNamesIt() async throws {
        let url = try #require(Bundle(for: CalendarChangeBundle.self).url(forResource: "event-zones", withExtension: "json"))
        for c in try #require(JSON.parse(String(contentsOf: url, encoding: .utf8))?["cases"]?.items) {
            let say = c["say"]?.text ?? "", tool = c["tool"]?.text ?? "", event = try #require(c["event"])
            var asked = false
            let a = try #require(Arguments(json: .obj((tool == "calendar_add" ? "events" : "changes", .array([event])))))
            let got = await EventZones.settle(tool, a, { c["texts"]?.items?.compactMap(\.text) ?? [] }, { _ in asked = true; return c["judge"]?.flag }, here: berlin.timeZone)
            #expect(got.json.fields?.first?.value.items?.first == (c["keep"]?.flag == true ? event : c["now"]), "\(say)")
            if let want = c["asked"]?.flag { #expect(asked == want, "\(say)") }
        }
    }

    @Test func foreignTimeZonesConvertDeterministically() throws {
        let url = try #require(Bundle(for: CalendarChangeBundle.self).url(forResource: "event-zones", withExtension: "json"))
        let iso = ISO8601DateFormatter()
        for c in try #require(JSON.parse(String(contentsOf: url, encoding: .utf8))?["convert"]?.items) {
            let say = c["say"]?.text ?? "", event = try #require(c["event"])
            let a = try #require(Arguments(json: .obj(("events", .array([event])))))
            let e = try #require(try EventPlan(a, calendar: berlin).events.first)
            let wantBegin = try #require(iso.date(from: c["begin"]?.text ?? ""))
            let wantEnd = try #require(iso.date(from: c["end"]?.text ?? ""))
            #expect(e.span.start == wantBegin, "\(say) begin")
            #expect(e.span.end == wantEnd, "\(say) end")
        }
        // Invalid zone is rejected by EventPlan.
        let bad = try #require(Arguments(json: .obj(("events", .array([.obj(("title", .string("Call")), ("start", .string("2027-01-12T10:00")), ("zone", .string("Narnia")))])))))
        #expect(throws: ToolFault.self) { _ = try EventPlan(bad, calendar: berlin) }
        // Explicit zone notes show the remote wall clock.
        let zoned = try #require(Arguments(json: .obj(("events", .array([.obj(("title", .string("Talk")), ("start", .string("2027-01-12T19:00")), ("zone", .string("America/New_York")))])))))
        let p = try EventPlan(zoned, calendar: berlin), e = try #require(p.events.first)
        #expect(p.notes(e).first?.contains("Where it is: Tue") == true && p.notes(e).first?.hasSuffix("19:00") == true)
    }

    @Test func editingAZonedEventClearsTheZoneAndPreservesTheInstant() throws {
        let iso = ISO8601DateFormatter()
        let zoned = try #require(Arguments(json: .obj(("events", .array([.obj(("title", .string("Talk")), ("start", .string("2027-01-12T19:00")), ("zone", .string("America/New_York")))])))))
        let p = try EventPlan(zoned, calendar: berlin)
        p.change(EventChange(by: 15))
        let moved = try #require(p.events.first)
        #expect(moved.zoneId.isEmpty && moved.zone == nil)
        let settled = try #require(p.add())
        #expect(settled.json["zone"] == nil)
        let reparsed = try #require(try EventPlan(settled, calendar: berlin).events.first)
        #expect(reparsed.span.start == iso.date(from: "2027-01-13T00:15:00Z"))

        let q = try EventPlan(zoned, calendar: berlin)
        q.change(EventChange(allDay: true))
        let whole = try #require(q.events.first)
        #expect(whole.zoneId.isEmpty && whole.zone == nil)
        #expect(!q.notes(whole).contains { $0.hasPrefix("Where it is:") })
    }

    @Test func eventZonesKeepInvalidAndExactIanaZones() async throws {
        let bad = try #require(Arguments(json: .obj(("events", .array([.obj(("title", .string("Call")), ("start", .string("2027-01-12T10:00")), ("zone", .string("Narnia")))])))))
        let settled = await EventZones.settle("calendar_add", bad, { [] }, { _ in false }, here: berlin.timeZone)
        #expect(settled.json["events"]?.items?.first?["zone"]?.text == "Narnia")
        let day = try #require(When.date("2027-01-12T10:00", zone: .gmt))
        let kathmandu = try #require(TimeZone(identifier: "Asia/Kathmandu"))
        let moscow = try #require(TimeZone(identifier: "Europe/Moscow"))
        let london = try #require(TimeZone(identifier: "Europe/London"))
        #expect(EventZones.named(["Call at 10:00 Kathmandu time"], kathmandu, day))
        #expect(EventZones.named(["Meeting in Europe/Moscow at 10:00"], moscow, day))
        #expect(!EventZones.named(["Call at 10:00 Lisbon time"], london, day))
    }

    // MARK: On the iPhone

    @Test func onlyTheFieldsThatChangeAreSet() {
        let e = EKEvent(eventStore: EKEventStore())
        e.title = "Choir"; e.startDate = ms("2027-01-04T19:00"); e.endDate = ms("2027-01-04T20:30"); e.timeZone = berlin.timeZone; e.notes = "Bring water"; e.url = URL(string: "https://example.test/choir"); e.addAlarm(EKAlarm(relativeOffset: -1800))
        let was = Occurrence(title: "Choir", begin: ms("2027-01-11T19:00"), end: ms("2027-01-11T20:30"), notes: "Bring water")
        var n = was
        n.place = "Town hall"
        #expect(CalendarChange.change(e, was, n, all: true) == ["place"])
        #expect(e.location == "Town hall" && e.startDate == ms("2027-01-04T19:00") && e.notes == "Bring water" && e.alarms?.count == 1)
        n.begin += 3600; n.end += 3600
        #expect(CalendarChange.change(e, was, n, all: true) == ["place", "time"])
        #expect(e.startDate == ms("2027-01-04T20:00") && e.endDate == ms("2027-01-04T21:30"), "the first day of a series moves by its clock")
    }

    /// Red while an Undo without an ETag wrote over what stands on the server by now.
    /// The name and the start are the same, so only what Caboose wrote tells that somebody wrote there since.
    @Test func aPlaceANoteOrAnEndOfThePersonIsNotWrittenOver() throws {
        let start = Date(timeIntervalSince1970: 1_799_330_400)
        func event(_ edit: (EKEvent) -> Void = { _ in }) -> EKEvent {
            let e = EKEvent(eventStore: EKEventStore())
            e.title = "Tea"; e.startDate = start; e.endDate = start + 3_600; e.location = "Café Müller"; e.notes = "Bring cake"; edit(e); return e
        }
        func over(_ fields: [String], _ edit: @escaping (EKEvent) -> Void = { _ in }) -> Bool { CalendarChange.written(over: EventBack(was: EventCopy(event()), fields: fields, now: EventCopy(event())), event(edit)) }
        #expect(!over(["place", "notes", "time"]), "as Caboose wrote it")
        #expect(over(["place"]) { $0.location = "Hafenstraße 3" } && over(["notes"]) { $0.notes = "Bring cake and tea" } && over(["time"]) { $0.endDate = start + 7_200 })
        #expect(!over(["time"]) { $0.location = "Hafenstraße 3" }, "a place that Caboose did not write stays by itself")
        #expect(!CalendarChange.written(over: EventBack(was: EventCopy(event()), fields: ["place"]), event { $0.location = "Hafenstraße 3" }), "an older card does not say")
    }

    /// Red while putBack always inserted a new event on retry after an Undo ended before saving.
    @Test func aRestoredEventMatchesWithoutDuplicatingIt() {
        let start = Date(timeIntervalSince1970: 1_799_330_400)
        func event(_ edit: (EKEvent) -> Void = { _ in }) -> EKEvent {
            let e = EKEvent(eventStore: EKEventStore())
            e.title = "Tea"; e.startDate = start; e.endDate = start + 3_600; e.location = "Café Müller"; e.notes = "Bring cake"; edit(e); return e
        }
        let was = EventCopy(event())
        #expect(CalendarChange.matches(was, event(), whole: true))
        #expect(CalendarChange.matches(was, event(), whole: false))
        #expect(!CalendarChange.matches(was, event { $0.location = "Hafenstraße 3" }, whole: true))
        #expect(!CalendarChange.matches(was, event { $0.notes = "Other" }, whole: true))
        #expect(!CalendarChange.matches(was, event { $0.endDate = start + 7_200 }, whole: true))
        #expect(!CalendarChange.matches(was, event { $0.url = URL(string: "https://example.test") }, whole: true))
        #expect(!CalendarChange.matches(was, event { $0.addRecurrenceRule(EKRecurrenceRule(recurrenceWith: .weekly, interval: 1, end: .init(occurrenceCount: 4))) }, whole: true))
        #expect(!CalendarChange.matches(was, event { $0.addRecurrenceRule(EKRecurrenceRule(recurrenceWith: .weekly, interval: 1, end: .init(occurrenceCount: 4))) }, whole: false))
    }

    @Test(.enabled(if: CalendarRead.allowed)) func anUndoCutOffAfterWriteBackDoesNotDuplicateTheEvent() async throws {
        let store = EKEventStore(), home = EKCalendar(for: .event, eventStore: store), c = Calendar.current
        home.title = "Caboose undo retry test"; home.source = try #require(store.defaultCalendarForNewEvents?.source ?? store.sources.first { $0.sourceType == .local })
        try store.saveCalendar(home, commit: true)
        defer { try? store.removeCalendar(home, commit: true) }
        let day = c.date(byAdding: .day, value: 410, to: c.startOfDay(for: .now))!
        let e = EKEvent(eventStore: store)
        e.title = "Choir"; e.location = "Old hall"; e.startDate = day + 19 * 3_600; e.endDate = day + 20 * 3_600; e.calendar = home
        try store.save(e, span: .thisEvent)
        let look = CalendarRead.there(off: []), r = CalendarChange.Reach(desk: nil, phone: { from, to in await look?(from, to)?.filter { $0.calendar == "Caboose undo retry test" } })
        let choirId = EventId.of(try #require(await r.all(day, day + 86_400).first { $0.title == "Choir" }))
        let removed = try #require(try await CalendarChange.write(CalendarChange.steps(change(#"{"id":"\#(choirId)","remove":true}"#), r), r).back.first)
        let first = await CalendarChange.back([removed], r)
        // Simulate the app ending before saving, then retrying Undo with the same EventBack.
        let second = await CalendarChange.back([removed], r)
        #expect(first.done == [0])
        #expect(second.done == [0])
        #expect(first.ids[removed.id] == second.ids[removed.id])
        store.reset()
        let found = store.events(matching: store.predicateForEvents(withStart: day, end: day + 86_400, calendars: [home])).filter { $0.title == "Choir" }
        #expect(found.count == 1)
    }

    @Test func whatSomebodyWroteSinceIsNotWrittenOverWithoutATag() async throws {
        let one = try ics("A place is one new line, and all else stays as it was"), since = one.replacingOccurrences(of: "teal", with: "red")
        web.set(web.path, one)
        var back = try await go(change(#"{"id":"\#(id("Dentist", "2027-01-07"))","location":"Town hall"}"#))
        back[0].etag = ""
        for how in [EventBack.How.out, .changed] {
            back[0].how = how; web.set(web.path, since)
            #expect(await CalendarChange.undo(back, reach) == 0 && now == since, "\(how)")
        }
    }

    /// A calendar that says which reminder it gives new events gets that one, also where no card asked. "No reminder" takes it off.
    @Test func aNewEventOfAnAccountGetsTheReminderOfItsCalendar() async throws {
        for tells in [true, false] {
            DavWeb.clear(); web.tells = tells
            let cal = try #require(desk.entries.first); var into = cal.calendar; into.usual = UsualReminder(timed: 30)
            let p = try EventPlan(try args(#"{"events":[{"title":"Choir","start":"2036-12-28T18:00","end":"2036-12-28T19:00"},{"title":"Swimming","start":"2036-12-29T10:00"},{"title":"Fair","start":"2036-12-30"}]}"#))
            p.usual = try #require(into.usual); #expect(p.reminder(p.events[0]) == "30 min before")
            p.change(EventChange(event: 1, reminder: EventPlan.none))
            let written = try EventPlan(try #require(p.add())); written.usual = p.usual
            let made = try await desk.addRemote(written, in: into, account: cal.accountId, calendarName: "Work")
            func reminder(_ t: String) -> Int? { web.events.values.first { $0.contains("SUMMARY:\(t)") }.flatMap { IcalWrite.minutes(alarm: $0) } }
            #expect(web.events.count == 3 && reminder("Choir") == 30 && reminder("Swimming") == nil && reminder("Fair") == nil)
            #expect(await desk.takeOut(made).out == made, "the reminder is no change of somebody else")
        }
    }

    /// Red while a server that gives no ETag after a write made an Undo that could only fail.
    @Test func whatWasAddedWithoutATagIsTakenOutUnlessItChangedSince() async throws {
        for changed in [false, true] {
            DavWeb.clear(); web.tells = false
            let cal = try #require(desk.entries.first), call = try #require(Arguments(#"{"events":[{"title":"Müller","start":"2036-12-28T10:00","end":"2036-12-28T11:00"}]}"#))
            let made = try await desk.addRemote(EventPlan(call), in: cal.calendar, account: cal.accountId, calendarName: "Work"), path = try #require(web.events.keys.first)
            if changed { web.set(path, web.events[path]!.replacingOccurrences(of: "END:VEVENT", with: "ATTENDEE:mailto:lena@post.example\r\nEND:VEVENT")) }
            #expect(await desk.takeOut(made).out == (changed ? [] : made))
            #expect(web.events.isEmpty == !changed)
        }
    }

    /// The chat keeps the way back with the step, so the receipt has **Undo** after a restart too. Red while it was in memory only.
    @Test func whatWasAddedIsTakenOutAfterARestartUnlessItChangedSince() async throws {
        for tells in [true, false] { for tags in [true, false] { for since in ["", "ATTENDEE:mailto:lena@post.example", "RRULE:FREQ=WEEKLY", "DTSTART"] {
            DavWeb.clear(); web.tells = tells; web.mute = !tags
            var step = Step(id: "c", tool: EventPlan.name, arguments: "{}", state: .done)
            let call = try args(#"{"calendar":"Work","events":[{"title":"Müller","start":"2036-12-28T10:00","end":"2036-12-28T11:00"},{"title":"Hike","start":"2036-12-29"}]}"#)
            _ = try await desk.addEvents(call, off: [], far: { step.adds = $0 }) { step.events = $0 }
            let kept = try JSONDecoder().decode(Step.self, from: JSONEncoder().encode(step)), adds = try #require(kept.adds)
            #expect(web.events.count == 2 && adds.count == 2 && kept.events?.count == 2)
            #expect(ReceiptView.offers(kept, nil), "Undo is not offered after a restart")
            let path = try #require(web.events.first { $0.value.contains("Müller") }?.key), was = web.events[path]!
            if since == "DTSTART" { web.set(path, was.replacingOccurrences(of: "20361228T1", with: "20361227T1")) }
            else if !since.isEmpty { web.set(path, was.replacingOccurrences(of: "END:VEVENT", with: "\(since)\r\nEND:VEVENT")) }
            let anew = CalendarDesk(mail: mail, proton: ProtonCalendars(folder: .temporaryDirectory, saved: false), client: CalDavClient(protocols: [DavWeb.self]), named: { _ in "" }), name = "\(tells) \(tags) \(since)"
            #expect(await anew.takeOut(adds).out.map(\.title).sorted() == (since.isEmpty ? ["Hike", "Müller"] : ["Hike"]), "\(name)")
            #expect(web.events.count == (since.isEmpty ? 0 : 1), "what was changed since was taken out, or the other one was not: \(name)")
            // What is out already is out, where the server has tags to say so. Another account is not asked.
            #expect(await anew.takeOut(adds.filter { $0.title == "Hike" }).out.isEmpty == !(tells || tags))
            var other = adds[0]; other.account = 99
            let unasked = await anew.takeOut([other])
            #expect(unasked.out.isEmpty && !unasked.asked)
        } } }
    }

    /// 0.20.0 said "Added" of a changed event too. The way back of an account's event was in memory only, so an old receipt has none and asks no server.
    @Test func aReceiptFromBeforeTheStartTakesNothingOutOfAnAccount() async {
        web.set("/home/work/band.ics", "BEGIN:VEVENT\r\nUID:band-1\r\nEND:VEVENT\r\n")
        for name in ["band.ics", "38c274c8-067e-49da-970a-914dbd2e67ec_caboose.ics"] {
            let ids = ["caldav:1:https://imap.post.example/home/work/\(name)"]
            #expect(await !Phone.canTakeBack(ids))
            // Without a yes to the calendar it asks the person, and nobody answers in a test.
            if CalendarRead.allowed { #expect(await Phone.takeBack(ids) == nil) }
        }
        #expect(web.writes.isEmpty && web.events.count == 1)
    }

    /// Red while Undo took out an event that the person had moved to another time.
    @Test func anAddedEventThatWasMovedIsNoLongerTheOneOfTheCall() throws {
        let call = try #require(Arguments(#"{"events":[{"title":"Lunch","start":"2027-01-06T12:30","end":"2027-01-06T13:30"},{"title":"Fair","start":"2027-01-08"}]}"#))
        let berlin = TimeZone(identifier: "Europe/Berlin")!, tokyo = TimeZone(identifier: "Asia/Tokyo")!
        let noon = try #require(ISO8601DateFormatter().date(from: "2027-01-06T12:30:00+01:00"))
        #expect(!Phone.moved("Lunch", noon, berlin, call) && Phone.moved("Lunch", noon + 1_800, berlin, call) && Phone.moved("Lunch with Ada", noon, berlin, call))
        #expect(!Phone.moved("Lunch", noon - 8 * 3_600, tokyo, call), "added in Tokyo, undone in Berlin")
        #expect(!Phone.moved("Fair", try #require(When.date("2027-01-08", zone: .current)), nil, call))
    }

    /// Red while one event that the person had moved kept all the others of the card in the calendar.
    @Test(.enabled(if: CalendarRead.allowed)) func onlyTheEventThatWasMovedStays() async throws {
        let name = "Swim \(UUID().uuidString.prefix(8))", store = EKEventStore(), call = try #require(Arguments(#"{"events":[{"title":"\#(name) 1","start":"2027-01-06T12:30"},{"title":"\#(name) 2","start":"2027-01-07T12:30"},{"title":"\#(name) 3","start":"2027-01-08T12:30"}]}"#))
        var ids: [String] = []
        _ = try await Phone.addEvents(call) { ids = $0 }
        let e = try #require(store.event(withIdentifier: ids[1]))
        e.startDate += 3_600; e.endDate += 3_600
        try store.save(e, span: .thisEvent)
        let out = try #require(await Phone.takeBack(ids, call: call))
        #expect(out == [ids[0], ids[2]] && Phone.stays(ids, out, call) == ["\(name) 2"])
        store.reset()
        #expect(ids.map { store.event(withIdentifier: $0) != nil } == [false, true, false])
        try store.event(withIdentifier: ids[1]).map { try store.remove($0, span: .thisEvent) }
    }

    @Test func theReceiptNamesWhatStays() throws {
        let call = try #require(Arguments(#"{"events":[{"title":"Lunch","start":"2027-01-06T12:30"},{"title":"Fair","start":"2027-01-08"},{"title":"Müller","start":"2027-01-09"}]}"#))
        #expect(Phone.stays(["a", "b", "c"], ["b"], call) == ["Lunch", "Müller"] && Phone.stays(["a", "b"], ["b"], call).isEmpty)
        #expect(EventPlan.out(but: ["Lunch", "Müller"]) == "Taken out of your calendar again, but not Lunch or Müller. What was changed or deleted since is left alone. Ask here to take out what is left.")
        #expect(EventPlan.out(but: []) == "Taken out of your calendar again, but not all of them. What was changed or deleted since is left alone. Ask here to take out what is left.")
        #expect(EventPlan.out(1, of: 3, but: ["Lunch", "Müller"]) == "Added, but the user took 1 of 3 out of the calendar again. Left alone, maybe changed or deleted since: Lunch, Müller.")
    }

    /// The reminder that the person chose is written, and one that nobody chose is not made up. Needs the calendar of the simulator.
    @Test(.enabled(if: CalendarRead.allowed)) func anEventOfTheIPhoneGetsTheReminderOfTheCard() async throws {
        let p = try EventPlan(args(#"{"events":[{"title":"Choir","start":"2027-01-06T18:00"},{"title":"Swimming","start":"2027-01-07T10:00"},{"title":"Fair","start":"2027-01-08"},{"title":"Lunch","start":"2027-01-09T12:00","reminder":"15"},{"title":"Market","start":"2027-01-10","reminder":"08:00"}]}"#))
        p.change(EventChange(event: 1, reminder: 60)); p.change(EventChange(event: 2, reminder: EventPlan.evening))
        let call = try #require(p.add()); var ids: [String] = []
        _ = try await Phone.addEvents(call) { ids = $0 }
        let store = EKEventStore(), offsets = ids.map { store.event(withIdentifier: $0)?.alarms?.map(\.relativeOffset) ?? [] }
        #expect(offsets == [[], [-3_600], [-21_600], [-900], [28_800]])
        _ = await Phone.takeBack(ids, call: call)
    }

    /// Red while Undo on a card took out an event that repeats by now. Runs where the simulator may read the calendar.
    @Test(.enabled(if: CalendarRead.allowed)) func anEventOfTheIPhoneStaysOnceItIsMoreThanWasAdded() async throws {
        let name = "Lunch \(UUID().uuidString.prefix(8))", store = EKEventStore()
        var ids: [String] = []
        _ = try await Phone.addEvents(try #require(Arguments(#"{"events":[{"title":"\#(name)","start":"2027-01-06T12:30","end":"2027-01-06T13:30"}]}"#))) { ids = $0 }
        let e = try #require(store.event(withIdentifier: ids[0]))
        e.addRecurrenceRule(EKRecurrenceRule(recurrenceWith: .weekly, interval: 1, end: .init(occurrenceCount: 4)))
        try store.save(e, span: .futureEvents)
        let id = try #require(e.eventIdentifier)
        #expect(await Phone.takeBack([id]) == nil)
        store.reset()
        let still = try #require(store.event(withIdentifier: id))
        still.recurrenceRules?.forEach { still.removeRecurrenceRule($0) }
        try store.save(still, span: .futureEvents)
        #expect(await Phone.takeBack([try #require(still.eventIdentifier)]) != nil)
    }

    /// Runs where the simulator may read the calendar, see `CalendarReadTests`.
    @Test(.enabled(if: CalendarRead.allowed)) func theCalendarOfTheIPhoneIsAsItWasAfterUndo() async throws {
        let store = EKEventStore(), home = EKCalendar(for: .event, eventStore: store), c = Calendar.current
        home.title = "Caboose change test"; home.source = try #require(store.defaultCalendarForNewEvents?.source ?? store.sources.first { $0.sourceType == .local })
        try store.saveCalendar(home, commit: true)
        defer { try? store.removeCalendar(home, commit: true) }
        let day = c.date(byAdding: .day, value: 400, to: c.startOfDay(for: .now))!
        func add(_ title: String, _ from: Double, _ change: (EKEvent) -> Void = { _ in }) throws {
            let e = EKEvent(eventStore: store)
            e.title = title; e.startDate = day + from * 3600; e.endDate = day + (from + 1) * 3600; e.calendar = home; change(e)
            try store.save(e, span: .futureEvents)
        }
        try add("Dentist", 15) { $0.addAlarm(EKAlarm(relativeOffset: -900)) }
        try add("Choir", 19) { $0.addRecurrenceRule(EKRecurrenceRule(recurrenceWith: .weekly, interval: 1, end: .init(occurrenceCount: 4))); $0.addAlarm(EKAlarm(relativeOffset: -1800)) }
        // iOS keeps a day of its own once one was changed alone, so the whole series is another one.
        try add("Yoga", 9) { $0.addRecurrenceRule(EKRecurrenceRule(recurrenceWith: .weekly, interval: 1, end: .init(occurrenceCount: 4))); $0.addAlarm(EKAlarm(relativeOffset: -1800)) }
        // The last day is the day it ends on, to the minute.
        try add("Swim", 11) { $0.addRecurrenceRule(EKRecurrenceRule(recurrenceWith: .weekly, interval: 1, end: .init(end: day + (21 * 24 + 11) * 3600))); $0.addAlarm(EKAlarm(relativeOffset: -1800)) }
        let look = CalendarRead.there(off: []), r = CalendarChange.Reach(desk: nil, phone: { from, to in await look?(from, to)?.filter { $0.calendar == "Caboose change test" } })
        func all() async -> [String] { await r.all(day, day + 40 * 86_400).sorted { $0.begin < $1.begin }.map { "\($0.title) \($0.begin.timeIntervalSince(day) / 3600) \($0.end.timeIntervalSince(day) / 3600) \($0.place)" } }
        func id(_ title: String, _ week: Double = 0) async throws -> String { EventId.of(try #require(await r.all(day + week * 7 * 86_400, day + (week * 7 + 1) * 86_400).first { $0.title == title })) }
        let before = await all()
        #expect(before.count == 13)
        for (n, calls) in try await [
            [#"{"id":"\#(id("Dentist"))","start":"16:00","location":"Hafenstraße 3"}"#, #"{"id":"\#(id("Choir", 1))","start":"20:00"}"#],
            [#"{"id":"\#(id("Dentist"))","remove":true}"#, #"{"id":"\#(id("Choir", 2))","remove":true}"#],
            [#"{"id":"\#(id("Yoga", 1))","start":"08:00","location":"Town hall","series":"all"}"#],
            [#"{"id":"\#(id("Yoga", 1))","remove":true,"series":"all"}"#],
            [#"{"id":"\#(id("Swim", 1))","start":"13:00","series":"all"}"#],
        ].enumerated() {
            // A name from before a change and its Undo can be another one, so it is read anew.
            var fresh: [String] = []
            for s in calls {
                let j = try #require(JSON.parse(s)), at = try #require(EventId.begin(j["id"]?.text ?? ""))
                let now = EventId.of(try #require(await r.all(at, at + 60).first))
                fresh.append(s.replacingOccurrences(of: j["id"]?.text ?? "", with: now))
            }
            let steps = try await CalendarChange.steps(args("{\"changes\":[\(fresh.joined(separator: ","))]}"), r), done = try await CalendarChange.write(steps, r)
            let changed = await all()
            #expect(changed != before && changed.count == before.count - [0, 2, 0, 4, 0][n], "\(n): \(changed)")
            for (s, i) in zip(steps, done.ids) { if let now = s.now { #expect(await r.all(now.begin, now.begin + 60).contains { EventId.of($0) == i }, "\(n): the new name is the one that reading gives") } }
            #expect(await CalendarChange.undo(CalendarChange.decoded(CalendarChange.encoded(done.back)), r) == done.back.count, "\(n)")
            #expect(await all() == before, "\(n)")
        }
        #expect(store.events(matching: store.predicateForEvents(withStart: day, end: day + 86_400, calendars: [home])).allSatisfy { $0.alarms?.count == 1 }, "the alerts came back")
    }

    // MARK: Several steps about the same events

    /// A turn that adds, moves and takes out, in the calendar of an account or of this iPhone. Every step goes through its kept form, as after a restart.
    @MainActor private final class Turn {
        var steps: [Step] = []
        let reach: CalendarChange.Reach, far: Bool, tag = String(UUID().uuidString.prefix(6))
        let from = When.date("2027-01-01", zone: .current)!, to = When.date("2027-02-01", zone: .current)!
        init(_ reach: CalendarChange.Reach, far: Bool) { self.reach = reach; self.far = far }
        func events() async -> [Occurrence] { await reach.all(from, to).filter { $0.title.hasSuffix(tag) }.sorted { ($0.begin, $0.title) < ($1.begin, $1.title) } }
        func calendar() async -> [String] { await events().map { "\($0.title.dropLast(7)) \(FactCards.iso($0.begin, .current)) \($0.place)" } }
        private func keep(_ s: Step) throws { steps.append(try JSONDecoder().decode(Step.self, from: JSONEncoder().encode(s))) }
        func add(_ names: [String]) async throws {
            let l = names.enumerated().map { i, n in #"{"title":"\#(n) \#(tag)","start":"2027-01-0\#(i + 4)T15:00","location":"Room \#(i + 1)"}"# }.joined(separator: ",")
            let raw = "{" + (far ? #""calendar":"Work","# : "") + "\"events\":[\(l)]}", call = try #require(Arguments(raw))
            var s = Step(id: "c\(steps.count)", tool: EventPlan.name, arguments: raw, state: .done)
            s.result = far ? try await #require(reach.desk).addEvents(call, off: [], far: { s.adds = $0 }) { s.events = $0 } : try await Phone.addEvents(call) { s.events = $0 }
            try keep(s)
        }
        func change(_ c: (title: String, to: String)...) async throws { try await change(c) }
        func change(_ c: (title: String, to: String), day: Int) async throws { try await change([c], day) }
        private func change(_ c: [(title: String, to: String)], _ day: Int? = nil) async throws {
            var l: [String] = []
            for x in c { let e = await events().first { $0.title == "\(x.title) \(tag)" && (day == nil || Calendar.current.component(.day, from: $0.begin) == day) }; l.append("{\"id\":\"\(EventId.of(try #require(e)))\",\(x.to)}") }
            let raw = "{\"changes\":[\(l.joined(separator: ","))]}", a = try #require(Arguments(raw)), made = try await CalendarChange.steps(a, reach)
            let back = try await CalendarChange.write(made, reach).back
            try keep(Step(id: "c\(steps.count)", tool: CalendarChange.name, arguments: raw, state: .done, result: "\(CalendarChange.done(made)).\n" + made.map { "- \($0.was.title)" }.joined(separator: "\n"), undo: CalendarChange.encoded(back)))
        }
        /// One event as a call to add it says it, and the second half of the same order, which changes that one. False when it would be a second event.
        func half(_ title: String, _ start: String, place: String) async throws {
            let raw = "{" + (far ? #""calendar":"Work","# : "") + #""events":[{"title":"\#(title) \#(tag)","start":"\#(start)","location":"\#(place)"}]}"#, call = try #require(Arguments(raw))
            var s = Step(id: "c\(steps.count)", tool: EventPlan.name, arguments: raw, state: .done)
            s.result = far ? try await #require(reach.desk).addEvents(call, off: [], far: { s.adds = $0 }) { s.events = $0 } : try await Phone.addEvents(call) { s.events = $0 }
            try keep(s)
        }
        private func corrects(_ call: Arguments) async -> JSON? { await EventPlan.corrects(call, steps, ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" }, calendars: reach.desk)) }
        private func other(_ title: String, _ start: String) throws -> Arguments { try #require(Arguments(#"{"events":[{"title":"\#(title.lowercased()) \#(tag)","start":"\#(start)"}]}"#)) }
        func meansIt(_ title: String, _ start: String) async throws -> Bool { await corrects(try other(title, start)) != nil }
        func otherHalf(_ title: String, _ start: String) async throws -> Bool {
            let call = try other(title, start)
            guard let now = await corrects(call) else { return false }
            let a = try #require(Arguments(now.encoded)), made = try await CalendarChange.steps(a, reach), back = try await CalendarChange.write(made, reach).back
            try keep(Step(id: "c\(steps.count)", tool: CalendarChange.name, arguments: now.encoded, state: .done, result: "\(CalendarChange.done(made)).", undo: CalendarChange.encoded(back)))
            return true
        }
        /// Each event with its day, or its time when it has one.
        func plain() async -> [String] { await events().map { "\($0.title.dropLast(7)) \($0.allDay ? Day($0.begin, .current).iso : FactCards.iso($0.begin, .current)) \($0.place)" } }
        func out(_ t: String...) async throws { try await change(t.map { ($0, #""remove":true"#) }) }
        /// Whether the step can still be taken back.
        func offers(_ i: Int) -> Bool { steps[i].undo != nil || steps[i].events?.isEmpty == false || steps[i].adds?.isEmpty == false }
        @discardableResult func undo(_ i: Int) async throws -> Bool {
            let o = await EventChain(steps, reach).undo(i)
            for (n, s) in o.steps { steps[n] = try JSONDecoder().decode(Step.self, from: JSONEncoder().encode(s)) }
            return o.ok
        }
        /// An event that was there before the turn.
        func choir() throws {
            let begin = When.date("2027-01-08T19:00", zone: .current)!
            func stamp(_ d: Date) -> String { d.formatted(.iso8601.year().month().day().dateSeparator(.omitted).time(includingFractionalSeconds: false).timeSeparator(.omitted)) + "Z" }
            guard !far else { return DavWeb.set("/home/work/choir.ics", "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nBEGIN:VEVENT\r\nUID:choir-\(tag)\r\nSUMMARY:Choir \(tag)\r\nDTSTART:\(stamp(begin))\r\nDTEND:\(stamp(begin + 3_600))\r\nLOCATION:Old hall\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n") }
            let store = EKEventStore(), e = EKEvent(eventStore: store)
            e.title = "Choir \(tag)"; e.location = "Old hall"; e.startDate = begin; e.endDate = begin + 3_600; e.calendar = store.defaultCalendarForNewEvents
            try store.save(e, span: .thisEvent)
        }
        /// The person writes another place or time into an event by hand.
        func byHand(_ t: String, place: String? = nil, later: Double? = nil) throws {
            if far {
                let (path, ics) = try #require(DavWeb.events.first { $0.value.contains("SUMMARY:\(t) \(tag)") })
                var now = ics
                if let place { now = now.replacing(/LOCATION:[^\r\n]*/, with: "LOCATION:\(place)") }
                if later != nil { now = now.replacing("T15", with: "T17").replacing("T16", with: "T18") }
                DavWeb.set(path, now)
                return
            }
            let store = EKEventStore()
            let e = try #require(store.events(matching: store.predicateForEvents(withStart: from, end: to, calendars: nil)).first { $0.title == "\(t) \(tag)" })
            if let place { e.location = place }
            if let later { e.startDate += later; e.endDate += later }
            try store.save(e, span: .thisEvent)
        }
        func clearSeries() {
            let store = EKEventStore()
            while let e = store.events(matching: store.predicateForEvents(withStart: from, end: to, calendars: nil)).first(where: { $0.title?.hasSuffix(tag) == true }), (try? store.remove(e, span: .futureEvents)) != nil {}
        }
        func clear() {
            guard !far else { return DavWeb.clear() }
            let store = EKEventStore()
            for e in store.events(matching: store.predicateForEvents(withStart: from, end: to, calendars: nil)) where e.title?.hasSuffix(tag) == true { try? store.remove(e, span: .thisEvent) }
        }
    }
    private func turn(_ far: Bool) -> Turn { Turn(far ? reach : .init(desk: nil), far: far) }
    /// The calendar of an account, one that does not say the tag of a write, and that of the simulator where it may be read.
    private nonisolated static let places = ["account", "quiet"] + (CalendarRead.allowed ? ["iPhone"] : [])
    private func orders(_ n: Int) -> [[Int]] { n == 0 ? [[]] : orders(n - 1).flatMap { o in (0...o.count).map { var l = o; l.insert(n - 1, at: $0); return l } } }
    private static let lessons = ["Lesson 1", "Lesson 2", "Lesson 3"]

    /// Red while an event that was added and taken out again came back for good, with the words that the calendar is as it was.
    @Test(arguments: places) func anyOrderOfUndosEndsWithTheCalendarAsItWas(_ place: String) async throws {
        var turns: [(String, (Turn) async throws -> Void)] = []
        for n in 1...3 {
            let l = Array(Self.lessons.prefix(n))
            turns.append(("add \(n), one out", { try await $0.add(l); try await $0.out(l[n - 1]) }))
            turns.append(("add \(n), move, one out", { try await $0.add(l); try await $0.change((l[n - 1], #""start":"16:30""#)); try await $0.out(l[n - 1]) }))
            turns.append(("add \(n), move, place", { try await $0.add(l); try await $0.change((l[0], #""start":"16:30""#)); try await $0.change((l[0], #""location":"Studio""#)) }))
        }
        turns.append(("add 3, two out", { try await $0.add(Self.lessons); try await $0.out("Lesson 1", "Lesson 3") }))
        turns.append(("add 3, two out one by one", { try await $0.add(Self.lessons); try await $0.out("Lesson 1"); try await $0.out("Lesson 3") }))
        turns.append(("move, place, out", { try await $0.change(("Choir", #""start":"18:00""#)); try await $0.change(("Choir", #""location":"New hall""#)); try await $0.out("Choir") }))
        turns.append(("add 1, one step for it and another", { try await $0.add(["Lesson 1"]); try await $0.change(("Lesson 1", #""start":"17:00""#), ("Choir", #""location":"New hall""#)); try await $0.out("Lesson 1") }))
        for (name, act) in turns {
            for order in orders(name.contains("add") && name.split(separator: ",").count == 2 && !name.contains("one by one") ? 2 : 3) {
                let t = turn(place != "iPhone")
                t.clear(); web.tells = place != "quiet"
                defer { t.clear() }
                try t.choir()
                let was = await t.calendar()
                try await act(t)
                for i in order where t.offers(i) { #expect(try await t.undo(i), "\(name), \(order), \(i)") }
                #expect(await t.calendar() == was, "\(name), \(order): \(t.steps.map(\.result))")
                #expect(t.steps.indices.allSatisfy { !t.offers($0) } && t.steps.allSatisfy { EventPlan.isBack($0.result) }, "\(name), \(order)")
            }
        }
    }

    @Test(arguments: places) func whatThePersonChangedByHandStaysInAnyOrderOfUndos(_ place: String) async throws {
        let l = ["Lesson 1", "Lesson 2"], turns: [(String, (Turn) async throws -> Void)] = [
            ("place at the end", { try await $0.add(l); try await $0.change(("Lesson 1", #""start":"16:30""#)); try $0.byHand("Lesson 1", place: "Garden") }),
            ("place in between", { try await $0.add(l); try $0.byHand("Lesson 1", place: "Garden"); try await $0.change(("Lesson 1", #""start":"18:00""#)) }),
            ("place, then out", { try await $0.add(l); try $0.byHand("Lesson 1", place: "Garden"); try await $0.out("Lesson 1") }),
            ("time in between", { try await $0.add(l); try $0.byHand("Lesson 1", later: 7_200); try await $0.change(("Lesson 1", #""location":"Studio""#)) }),
        ]
        for (name, act) in turns { for order in orders(2) {
            let t = turn(place != "iPhone")
            t.clear(); web.tells = place != "quiet"
            defer { t.clear() }
            try await act(t)
            for i in order where t.offers(i) { try await t.undo(i) }
            let now = await t.calendar()
            #expect(now.count == 1 && now[0].hasPrefix("Lesson 1") && now[0].contains(name.hasPrefix("place") ? "Garden" : "T17:00"), "\(name), \(order): \(now)")
            #expect(t.steps[0].result.contains("but not Lesson 1"), "\(name), \(order): \(t.steps[0].result)")
        } }
    }

    /// `undo-halves.json`: the second half of an order changes the event that the first one added. The Android app runs the same.
    @Test(arguments: places) func twoHalvesOfOneOrderAreTakenBackInAnyOrder(_ place: String) async throws {
        for c in try #require(try vectors("undo-halves")["events"]?.items) { for order in orders(2) {
            func s(_ k: String) -> String { c[k]?.text ?? "" }
            func l(_ k: String) -> [String] { (c[k]?.items ?? []).compactMap(\.text) }
            let t = turn(place != "iPhone"), name = "\(s("name")), \(order)"
            t.clear(); web.tells = place != "quiet"
            defer { t.clear() }
            try await t.half(s("title"), s("first"), place: "Room 1")
            if s("when") == "between" { try t.byHand(s("title"), place: s("hand")) }
            try #require(try await t.otherHalf(s("title"), s("then")), "\(name): a second event")
            if s("when") == "after" { try t.byHand(s("title"), place: s("hand")) }
            #expect(await t.plain() == l("whole"), "\(name)")
            for (n, i) in order.enumerated() where t.offers(i) {
                try await t.undo(i)
                if n == 0, i == 1, s("when") != "after" { #expect(await t.plain() == l("half"), "\(name)") }
                // Red while the event had only its name since the change, so the half said again put a second one beside it.
                if n == 0, i == 1, s("when") != "after" { #expect(try await t.meansIt(s("title"), s("then")), "\(name): said again") }
            }
            let end = await t.plain()
            #expect(end == l("end") || place == "iPhone" && c["or"] != nil && end == l("or"), "\(name): \(end) \(t.steps.map(\.result))")
            // With nothing changed by hand every word is known. Else the first half is not told as taken back.
            if s("hand").isEmpty { #expect(t.steps.map(\.result) == [EventPlan.out, order[0] == 1 ? EventPlan.stepBack : EventPlan.before], "\(name)") } else { #expect(!EventPlan.isBack(t.steps[0].result), "\(name): \(t.steps[0].result)") }
        } }
    }

    @Test func theWordsAreTrueAfterEachUndo() async throws {
        let t = turn(true)
        try t.choir()
        try await t.add(Self.lessons); try await t.out("Lesson 2", "Lesson 3")
        #expect(EventChain.gone(t.steps).map(\.title) == ["Lesson 2 \(t.tag)", "Lesson 3 \(t.tag)"])
        try await t.undo(1); #expect(t.steps[1].result == "2 events are back in your calendar" && EventChain.gone(t.steps).isEmpty)
        try await t.undo(0); #expect(t.steps[0].result == EventPlan.out && EventChain.gone(t.steps).count == 3)
        // A step that also has an event of its own keeps that one.
        t.steps = []
        try await t.add(["Lesson 1"]); try await t.change(("Lesson 1", #""start":"17:00""#), ("Choir", #""remove":true"#))
        let o = await EventChain(t.steps, reach).undo(0)
        #expect(o.steps[1]?.result == "Took 1 event out of the calendar.\n- Choir \(t.tag)" && o.told[1]?.contains("It still holds for Choir") == true)
        try #require(o.steps[1]).undo.map { #expect(CalendarChange.decoded($0).count == 1) }
        for (n, s) in o.steps { t.steps[n] = s }
        #expect(try await t.undo(1) && t.steps[1].result == EventPlan.before)
        // One change after another: the second goes alone, and the first is the last to go.
        t.steps = []
        try await t.change(("Choir", #""start":"18:00""#)); try await t.change(("Choir", #""location":"New hall""#))
        try await t.undo(1); #expect(t.steps[1].result == "This change is taken back")
        try await t.undo(0); #expect(t.steps[0].result == EventPlan.before)
    }

    /// Two steps about one series of the iPhone: no Undo leaves a day twice or says more than it did.
    @Test(.enabled(if: CalendarRead.allowed)) func aSeriesIsNeverPutBackBesideItsOwnDays() async throws {
        let all = #","series":"all""#, move = #""start":"20:00""#, out = #""remove":true"#, moveAll = #""start":"18:00""# + all, placeAll = #""location":"New hall""# + all, outAll = out + all
        let turns: [(name: String, acts: [(day: Int, to: String)], order: [Int], ok: [Bool], said: [String], as: Bool)] = [
            ("all move, one out", [(12, moveAll), (19, out)], [1, 0], [true, false], ["The event is back in your calendar"], false),
            ("all move, one out", [(12, moveAll), (19, out)], [0, 1], [false, true], ["The event is back in your calendar"], false),
            ("all move, one moves", [(12, moveAll), (19, move)], [0, 1], [false, true], ["This change is taken back"], false),
            ("another place for all, one moves", [(12, placeAll), (19, move)], [0, 1], [false, true], ["This change is taken back"], false),
            ("one moves, all out", [(19, move), (12, outAll)], [1, 0], [true, false], [EventPlan.bare], true),
            ("one out, all out", [(19, out), (12, outAll)], [1, 0], [true, false], [EventPlan.bare], true),
            ("one out, all out", [(19, out), (12, outAll)], [0, 1], [false, true], [EventPlan.bare], true),
            ("all move", [(12, moveAll)], [0], [true], [EventPlan.before], true),
        ]
        for x in turns {
            let t = turn(false), store = EKEventStore(), e = EKEvent(eventStore: store)
            defer { t.clearSeries() }
            e.title = "Band \(t.tag)"; e.location = "Old hall"; e.startDate = When.date("2027-01-05T19:00", zone: .current)!; e.endDate = e.startDate + 3_600; e.calendar = store.defaultCalendarForNewEvents
            e.addRecurrenceRule(EKRecurrenceRule(recurrenceWith: .weekly, interval: 1, end: .init(occurrenceCount: 4)))
            try store.save(e, span: .futureEvents)
            let was = await t.calendar()
            for a in x.acts { try await t.change(("Band", a.to), day: a.day) }
            var ok: [Bool] = []
            for i in x.order { ok.append(try await t.undo(i)) }
            let now = await t.calendar(), days = now.map { $0.split(separator: "T")[0] }
            #expect(ok == x.ok, "\(x.name) \(x.order): \(now)")
            #expect(t.steps.map(\.result).filter(EventPlan.isBack) == x.said, "\(x.name) \(x.order)")
            #expect(Set(days).count == 4 && days.count == 4 && (now == was) == x.as, "\(x.name) \(x.order): \(now)")
        }
    }

    /// The first step left the event alone, so the second does not say that all is as before.
    @Test func whatWasLeftAloneIsNotToldAsBefore() async throws {
        let t = turn(true)
        try await t.add(["Lesson 1"]); try t.byHand("Lesson 1", place: "Garden"); try await t.change(("Lesson 1", #""start":"18:00""#))
        try await t.undo(0); #expect(try await t.undo(1) && t.steps[1].result == "This change is taken back")
        #expect(await t.calendar().first?.contains("Garden") == true)
    }

    /// A card of a version before this one says nothing of the tag before its change.
    @Test func aCardOfAnOlderVersionIsRead() throws {
        let old = #"[{"how":"out","id":"","title":"Choir","begin":0,"fields":[],"all":false,"account":1,"calendar":"work","href":"/a.ics","etag":"","uid":"a","ics":"x"}]"#
        #expect(CalendarChange.decoded(old).count == 1)
    }
}
