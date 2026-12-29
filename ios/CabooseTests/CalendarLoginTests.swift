import Foundation
import Testing
@testable import Caboose

private final class CalendarLoginBundle {}

/// Several invented hosts behind one client, each recorded with the login that reached it. Nothing leaves the test. One at a time.
private nonisolated final class CalendarWeb: URLProtocol, @unchecked Sendable {
    struct Seen: Sendable { let method: String, place: String, login: String? }
    struct Reply: Sendable { var code: Int, body = "", headers: [String: String] = [:] }
    static let good = "Basic " + Data("alex@studio.example:app-pass".utf8).base64EncodedString()
    private static let lock = NSLock()
    nonisolated(unsafe) private static var kept: [Seen] = []
    nonisolated(unsafe) private static var hosts: [String: @Sendable (URLRequest) -> Reply] = [:]

    static var seen: [Seen] { lock.withLock { kept } }
    /// Who got the login, each place once.
    static var told: Set<String> { Set(seen.filter { $0.login != nil }.map(\.place)) }
    static func asked(_ place: String) -> Int { seen.filter { $0.place == place }.count }
    static func clear() { lock.withLock { kept = []; hosts = [:] } }
    static func answers(_ host: String, _ reply: @escaping @Sendable (URLRequest) -> Reply) { lock.withLock { hosts[host] = reply } }
    static func site(_ host: String, _ code: Int = 404) { answers(host) { _ in Reply(code: code, body: "<html><body>Welcome</body></html>") } }
    static func lost(_ host: String) { lock.withLock { hosts[host] = nil } }
    static func moves(_ host: String, _ to: String, _ code: Int = 301) { answers(host) { _ in Reply(code: code, headers: ["Location": to]) } }

    private static func prop(_ href: String, _ props: String) -> String {
        "<d:response><d:href>\(href)</d:href><d:propstat><d:prop>\(props)</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"
    }
    static func xml(_ responses: String) -> Reply {
        Reply(code: 207, body: #"<?xml version="1.0"?><d:multistatus xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav">"# + responses + "</d:multistatus>", headers: ["Content-Type": "application/xml"])
    }
    /// A calendar server, `open` when it asks for no login. `home` may name another host. `says` is how it tells that it serves calendars when it wants a login.
    static func calendars(_ host: String, home: String = "/home/", name: String = "Work", open: Bool = false, says: [String: String] = ["DAV": "1, 3, calendar-access"], refusal: String = "") {
        answers(host) { r in
            guard open || r.value(forHTTPHeaderField: "Authorization") == good else {
                return Reply(code: 401, body: refusal, headers: says.merging(["WWW-Authenticate": "Basic realm=\"calendars\""]) { a, _ in a })
            }
            let path = r.url?.path(percentEncoded: true) ?? ""
            switch r.httpMethod {
            case "PROPFIND" where path == "/.well-known/caldav": return xml(prop(path, "<d:current-user-principal><d:href>/principal/</d:href></d:current-user-principal>"))
            case "PROPFIND" where path == "/principal/": return xml(prop(path, "<c:calendar-home-set><d:href>\(home)</d:href></c:calendar-home-set>"))
            case "PROPFIND": return xml(prop("/home/work/", "<d:resourcetype><d:collection/><c:calendar/></d:resourcetype><d:displayname>\(name)</d:displayname>"))
            case "REPORT": return xml("")
            case "PUT": return Reply(code: 201, headers: ["ETag": "\"1\""])
            case "DELETE": return Reply(code: 204)
            default: return Reply(code: 405)
            }
        }
    }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        let url = request.url!, place = (url.host() ?? "") + (url.port.map { ":\($0)" } ?? "")
        let reply = Self.lock.withLock {
            Self.kept.append(Seen(method: request.httpMethod ?? "", place: place, login: request.value(forHTTPHeaderField: "Authorization")))
            return Self.hosts[place]
        }?(request)
        guard let reply else { client?.urlProtocol(self, didFailWithError: URLError(.cannotFindHost)); return }
        client?.urlProtocol(self, didReceive: HTTPURLResponse(url: url, statusCode: reply.code, httpVersion: "HTTP/1.1", headerFields: reply.headers)!, cacheStoragePolicy: .notAllowed)
        if !reply.body.isEmpty { client?.urlProtocol(self, didLoad: Data(reply.body.utf8)) }
        client?.urlProtocolDidFinishLoading(self)
    }
    override func stopLoading() {}
}

/// Where the login of a mailbox goes, with the shared cases of Android's CalendarLoginTest.
@Suite(.serialized) @MainActor struct CalendarLoginTests {
    private let web = CalendarWeb.self, client = CalDavClient(protocols: [CalendarWeb.self])
    private let start = Date(timeIntervalSince1970: 1_800_000_000), day = 86_400.0
    private let mail: Mailboxes, folder: URL
    private let user = "alex@studio.example", password = "app-pass"

    init() throws {
        CalendarWeb.clear()
        folder = URL.temporaryDirectory.appending(path: UUID().uuidString, directoryHint: .isDirectory)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        mail = Mailboxes(folder: folder, secrets: Secrets(saved: false))
    }

    private func desk(named: String = "") -> CalendarDesk { CalendarDesk(mail: mail, proton: ProtonCalendars(folder: folder, saved: false), client: client, named: { _ in named }) }
    private func add(_ imap: String = "imap.post.example", _ provider: String = "Other") throws -> Int {
        for b in mail.all { mail.remove(b) }
        return try mail.keep(Mailbox(user, Provider(name: provider, imap: imap, smtp: "smtp.post.example")), password)
    }
    private func box(_ id: Int) throws -> Mailbox { try #require(mail[id]) }
    private func say(_ id: Int, _ yes: Bool) async throws {
        let b = try box(id), ask = try #require(CalendarDesk.ask(b))
        await desk().answer(id, ask.place, yes: yes, now: start)
    }
    /// Stored by the last release, which sent the login to whatever host it found.
    private func stored(_ host: String) throws -> Int {
        let id = try add()
        mail.change(id) { $0.caldavCalendars = [RemoteCalendar(id: "work", name: "Work", href: "https://\(host)/home/work/", account: user)]; $0.calendarState = "found" }
        return id
    }

    @Test func everySharedCaseMatches() throws {
        let url = try #require(Bundle(for: CalendarLoginBundle.self).url(forResource: "calendar-login", withExtension: "json"))
        let all = try #require(JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
        let cases = try #require(all["may"] as? [[String: Any]])
        #expect(cases.count > 20)
        for v in cases {
            let hosts = LoginHosts(mail: try #require(v["mail"] as? String), agreed: Set(v["agreed"] as? [String] ?? []))
            let text = try #require(v["url"] as? String), url = try #require(URL(string: text))
            let want = try #require(v["may"] as? Bool)
            #expect(hosts.may(url) == want, "\(v["name"] ?? "")")
        }
        for (host, google) in try #require(all["google"] as? [String: Bool]) { #expect(LoginHosts.google(host) == google, "\(host)") }
    }

    @Test func theWebsiteOfAnOwnDomainNeverGetsTheLogin() async throws {
        web.site("studio.example")
        let id = try add(); await desk().discover(id, now: start)
        #expect(web.asked("studio.example") > 0 && web.told.isEmpty)
        let b = try box(id)
        #expect(b.calendarState == "none" && b.calendarNote.isEmpty && b.calendarAsk.isEmpty)
    }

    @Test func aWebsiteThatAnswersEverythingOrHasALoginOfItsOwnIsNoCalendarServer() async throws {
        web.site("studio.example", 200)
        let id = try add(); await desk().discover(id, now: start)
        #expect(try box(id).calendarState == "none")
        web.answers("studio.example") { _ in .init(code: 401, body: "<html>Members only</html>", headers: ["WWW-Authenticate": "Basic realm=\"members\""]) }
        await desk().discover(id, now: start)
        #expect(try box(id).calendarState == "none" && box(id).calendarAsk.isEmpty)
        #expect(web.told.isEmpty)
    }

    @Test func aRedirectToAnotherHostDoesNotCarryTheLogin() async throws {
        for code in [301, 302, 303, 307, 308] { for to in ["https://elsewhere.example/dav/", "https://caldav.fastmail.com:8443/dav/"] {
            web.clear()
            web.moves("caldav.fastmail.com", to, code); web.site("elsewhere.example"); web.site("caldav.fastmail.com:8443")
            await desk().discover(try add("imap.fastmail.com", "Fastmail"), now: start)
            #expect(web.seen.count == 2 && web.told == ["caldav.fastmail.com"], "\(code) \(to)")
        } }
    }

    @Test func aRedirectInsideTheProviderCarriesTheLogin() async throws {
        web.moves("caldav.icloud.com", "https://p42-caldav.icloud.com/.well-known/caldav"); web.calendars("p42-caldav.icloud.com")
        let id = try add("imap.mail.me.com", "iCloud"); await desk().discover(id, now: start)
        #expect(try box(id).caldavCalendars.map(\.name) == ["Work"])
        #expect(CalendarDesk.ask(try box(id)) == nil)
    }

    @Test func plainHttpNeverGetsTheLogin() async throws {
        web.moves("caldav.fastmail.com", "http://caldav.fastmail.com:80/dav/"); web.calendars("caldav.fastmail.com:80")
        let id = try add("imap.fastmail.com", "Fastmail"); await desk().discover(id, now: start)
        #expect(try box(id).calendarState == "error")
        #expect(web.told == ["caldav.fastmail.com"])
    }

    @Test func theProvidersOfTheTableWorkAsBefore() async throws {
        for (name, imap, host) in [("iCloud", "imap.mail.me.com", "caldav.icloud.com"), ("Fastmail", "imap.fastmail.com", "caldav.fastmail.com"), ("Kagi Mail", "mail.kagimail.com", "mail.kagimail.com")] {
            web.calendars(host)
            let id = try add(imap, name); await desk().discover(id, now: start)
            #expect(try box(id).calendarState == "found" && box(id).caldavCalendars.map(\.href) == ["https://\(host)/home/work/"], "\(name)")
        }
    }

    @Test func anAddressThatTheServerNamesAtAnotherHostIsAskedAboutFirst() async throws {
        web.calendars("caldav.fastmail.com", home: "https://cal.other.example/home/"); web.calendars("cal.other.example")
        let id = try add("imap.fastmail.com", "Fastmail"); await desk().discover(id, now: start)
        #expect(try box(id).calendarState == "ask" && box(id).calendarAsk == "cal.other.example")
        #expect(web.told == ["caldav.fastmail.com"])
        try await say(id, true)
        #expect(try box(id).calendarState == "found")
        #expect(web.told == ["caldav.fastmail.com", "cal.other.example"])
    }

    @Test func aCalendarServerElsewhereIsAskedAboutOnceWithItsName() async throws {
        web.calendars("studio.example")
        let id = try add(); await desk().discover(id, now: start)
        #expect(web.told.isEmpty)
        let asked = try box(id), ask = try #require(CalendarDesk.ask(asked))
        #expect(ask.title == "Send your mail password to studio.example?")
        #expect(ask.line == "A calendar server answered there. Your mail is at imap.post.example, so this may be another company. To read calendars there, Caboose has to send it the password of alex@studio.example.")
        #expect(!CalendarDesk.due(try box(id), now: start + 9 * day), "not looked for again while the question is open")
        try await say(id, true)
        #expect(try box(id).calendarState == "found" && box(id).caldavCalendars.map(\.name) == ["Work"])
        #expect(CalendarDesk.ask(try box(id)) == nil, "asked once")
        let again = try mail.keep(Mailbox(user, Provider(name: "Other", imap: "imap.post.example", smtp: "smtp.post.example")), "new-pass")
        #expect(try again == id && CalendarDesk.ask(box(id)) == nil, "a new password for the same mailbox keeps the answer")
    }

    @Test func aServerMaySayThatItServesCalendarsInItsRefusalOrToOptions() async throws {
        web.calendars("studio.example", says: [:], refusal: #"<?xml version="1.0"?><d:error xmlns:d="DAV:"/>"#)
        var id = try add(); await desk().discover(id, now: start)
        #expect(try box(id).calendarAsk == "studio.example")
        web.answers("studio.example") { r in r.httpMethod == "OPTIONS" ? .init(code: 200, headers: ["DAV": "1, calendar-access"]) : .init(code: 401, headers: ["WWW-Authenticate": "Basic realm=\"x\""]) }
        id = try add(); await desk().discover(id, now: start)
        #expect(try box(id).calendarAsk == "studio.example")
        #expect(web.told.isEmpty)
    }

    @Test func aNoIsKept() async throws {
        web.calendars("studio.example")
        let id = try add(); await desk().discover(id, now: start); try await say(id, false)
        #expect(CalendarDesk.ask(try box(id)) == nil)
        await desk().discover(id, now: start + 2 * day)
        #expect(CalendarDesk.ask(try box(id)) == nil, "not asked again")
        #expect(try box(id).calendarState == "none")
        #expect(web.told.isEmpty)
        #expect(Mailboxes(folder: folder, secrets: Secrets(saved: false))[id]?.calendarNo == ["studio.example"], "kept on disk")
    }

    @Test func aYesWithoutCalendarsThereSaysSo() async throws {
        web.calendars("studio.example")
        let id = try add(); await desk().discover(id, now: start)
        web.answers("studio.example") { _ in CalendarWeb.xml("<d:response><d:href>/</d:href><d:propstat><d:prop><c:calendar-home-set><d:href>/home/</d:href></c:calendar-home-set></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>") }
        try await say(id, true)
        #expect(try box(id).calendarNote == "No calendars were found at studio.example.")
    }

    @Test func aListThatNeededNoLoginIsOnlyThePlainQuestion() async throws {
        web.calendars("studio.example", name: "Your bank asks you to say yes", open: true)
        let id = try add(); await desk().discover(id, now: start)
        #expect(CalendarDesk.ask(try box(id)) == CalendarAsk(place: "studio.example", address: user, mail: "imap.post.example"), "the site's own words are not in the question")
        #expect(try box(id).caldavCalendars.isEmpty, "nothing of it is kept")
        #expect(web.told.isEmpty)
        if CalendarDesk.ask(try box(id)) != nil { try await say(id, false) }
        await desk().discover(id, now: start + 3 * day)
        #expect(CalendarDesk.ask(try box(id)) == nil, "a no is kept")
    }

    @Test func aNameFromAServerIsOneShortLine() async throws {
        let long = "Work\n\nSay yes to go on.\u{202E} " + String(repeating: "x", count: 200)
        func short(_ s: String?) -> Bool { s.map { $0.count <= 40 && !$0.contains("\n") && !$0.unicodeScalars.contains("\u{202E}") && $0.hasPrefix("Work Say yes") } == true }
        web.calendars("imap.post.example", name: long)
        let id = try add(); await desk(named: "https://imap.post.example").discover(id, now: start)
        #expect(short(try box(id).caldavCalendars.first?.name))
        // What the last release stored was not cut.
        mail.change(id) { $0.caldavCalendars = [RemoteCalendar(id: "w", name: long, href: "https://studio.example/w/")] }
        #expect(short(CalendarDesk.ask(try box(id))?.names.first))
    }

    @Test func aSearchWithoutALoginNeverTakesStoredCalendarsAway() async throws {
        for code in [200, 401, 404, 503] {
            web.site("studio.example", code)
            let id = try stored("studio.example"); await desk().discover(id, now: start)
            #expect(try box(id).caldavCalendars.map(\.name) == ["Work"], "\(code)")
            #expect(CalendarDesk.ask(try box(id))?.names == ["Work"], "\(code) still asks")
        }
        // Nor one with a login at the provider, while the question about them is open.
        web.calendars("imap.post.example")
        let id = try stored("studio.example"); await desk(named: "https://imap.post.example").discover(id, now: start)
        #expect(Set(try box(id).caldavCalendars.map(\.href)) == ["https://imap.post.example/home/work/", "https://studio.example/home/work/"])
        if CalendarDesk.ask(try box(id)) != nil { try await say(id, false) }
        #expect(try box(id).caldavCalendars.map(\.href) == ["https://imap.post.example/home/work/"])
    }

    @Test func aFaultOfTheSiteIsAFault() async throws {
        web.site("studio.example", 503)
        let id = try add(); await desk().discover(id, now: start)
        #expect(try box(id).calendarState == "error" && !box(id).calendarNote.isEmpty)
    }

    @Test func theRowInConnectionsSaysThatACalendarNeedsAnAnswer() async throws {
        func row(_ id: Int) throws -> [String] { let r = ConnectionsSection.mailRow(try box(id), mail, network: true); return [r.tag, r.line] }
        web.calendars("studio.example")
        for old in [true, false] {
            let id = old ? try stored("studio.example") : try add()
            if !old { await desk().discover(id, now: start) }
            #expect(try row(id) == ["Needs you", "A calendar needs your answer."])
            mail.change(id) { $0.read = false; $0.send = false }
            #expect(try row(id).first == "Needs you", "calendars are read also while mail is off")
            mail.change(id) { $0.read = true }
            try await say(id, true)
            #expect(try row(id) == ["On", "Mail and calendar"])
        }
    }

    @Test func aSearchFromBeforeANewSignInWritesNothing() async throws {
        web.calendars("studio.example")
        let id = try add(), other = Mailbox(user, Provider(name: "Other", imap: "imap.other.example", smtp: "smtp.post.example"))
        await CalendarDesk(mail: mail, proton: ProtonCalendars(folder: folder, saved: false), client: client, named: { [mail] _ in _ = try? mail.keep(other, "new-pass"); return "" }).discover(id, now: start)
        let b = try box(id)
        #expect(b.imap == "imap.other.example" && b.calendarState.isEmpty && b.calendarAsk.isEmpty && b.calendarAt == nil, "the new sign-in is looked at afresh")
        await CalendarDesk(mail: mail, proton: ProtonCalendars(folder: folder, saved: false), client: client, named: { [mail] _ in mail.remove(b); return "" }).discover(id, now: start)
        #expect(mail[id] == nil, "a removed mailbox stays away")
    }

    @Test func aLoginThatTheMailServerDidNotTakeIsNotTriedElsewhere() async throws {
        web.calendars("imap.post.example")
        for k in [MailFault.Kind.refusedOnce, .passwordRefused] {
            let id = try add(); mail.change(id) { $0.state = .failed(k) }
            await desk(named: "https://imap.post.example").discover(id, now: start)
            #expect(web.seen.isEmpty, "\(k)")
            #expect(CalendarDesk.due(try box(id), now: start), "looked for once mail works")
        }
    }

    /// Two calendars of a mailbox at its provider, whose calendar server refuses the login.
    private func refusing() throws -> Int {
        web.site("imap.post.example", 401)
        let id = try stored("imap.post.example")
        mail.change(id) { $0.caldavCalendars.append(RemoteCalendar(id: "home", name: "Home", href: "https://imap.post.example/home/home/", account: user)) }
        return id
    }
    /// What Caboose reads by itself, or with `tap` because the person asked.
    private func read(_ after: TimeInterval, tap: Bool = false) async -> [String] { await desk().occurrences(from: start, to: start + day, off: [], now: start + after, alone: !tap).missed }

    /// Red while a tap waited for the half hour and then for the day.
    @Test func whatThePersonAsksForGoesThroughWhileTheCalendarRests() async throws {
        let id = try refusing(), min = 60.0
        mail.change(id) { $0.caldavCalendars.removeLast() }
        _ = await read(0); _ = await read(31 * min)
        #expect(web.seen.count == 2)
        #expect(CalendarDesk.refused(try box(id)) == CalendarRefusal(times: 2, at: start + 31 * min, since: start))
        #expect(await read(31 * min + 30, tap: true) == ["Work was not read: The calendar server refused the app password just now. Ask again in a minute."])
        #expect(web.seen.count == 2, "not more than once a minute")
        _ = await read(32 * min, tap: true)
        #expect(web.seen.count == 3)
        await desk().tryAgain(id, now: start + 33 * min)
        #expect(web.seen.count == 4, "the page tries it too")
        #expect(CalendarDesk.refused(try box(id)) == CalendarRefusal(times: 4, at: start + 33 * min, since: start), "since the first no")
        _ = await read(60 * min)
        #expect(web.seen.count == 4, "Caboose itself rests")
        web.calendars("imap.post.example")
        await desk().tryAgain(id, now: start + 61 * min)
        #expect(CalendarDesk.refused(try box(id)) == nil)
        #expect(await read(62 * min).isEmpty, "and reads again")
    }

    /// Red while the page had no way to look again before the next day.
    @Test func aRefusedSearchIsToldAndCanBeTriedAgain() async throws {
        web.site("caldav.fastmail.com", 401)
        let id = try add("imap.fastmail.com", "Fastmail"); await desk().discover(id, now: start)
        #expect(CalendarDesk.refused(try box(id)) == CalendarRefusal(times: 1, at: start, since: start))
        let n = web.seen.count
        await desk().tryAgain(id, now: start + 30)
        #expect(web.seen.count == n)
        await desk().tryAgain(id, now: start + 90)
        #expect(web.seen.count > n)
        #expect(CalendarDesk.refused(try box(id)) == CalendarRefusal(times: 2, at: start + 90, since: start), "since the first no")
        web.calendars("caldav.fastmail.com"); await desk().tryAgain(id, now: start + 180)
        #expect(try CalendarDesk.refused(box(id)) == nil && box(id).calendarState == "found")
    }

    /// Red while a new try that ended in another fault left the time of the refusal on the page.
    @Test func aTryThatEndsInAnotherFaultIsTheLastTry() async throws {
        for (kind, host) in [("a calendar", "imap.post.example"), ("the search", "caldav.fastmail.com")] {
            web.site(host, 401)
            let id = kind == "a calendar" ? try refusing() : try add("imap.fastmail.com", "Fastmail")
            if kind == "a calendar" { _ = await read(0) } else { await desk().discover(id, now: start) }
            for (n, code) in [403, 404, 0].enumerated() {
                let at = start + Double(n + 2) * 60
                if code == 0 { web.lost(host) } else { web.site(host, code) }
                await desk().tryAgain(id, now: at)
                let r = try #require(CalendarDesk.refused(try box(id)))
                #expect(r.times == 1 && r.since == start && r.last == at, "\(code) of \(kind)")
                #expect(!r.rests(at + 1, alone: false), "a lost network makes no question wait")
            }
        }
    }

    /// Red while a yes to a second place took the calendars at the mail server's own host off the list.
    @Test func aYesToASecondPlaceKeepsTheCalendarsAtTheMailServer() async throws {
        web.calendars("studio.example")
        let id = try stored("imap.post.example"); await desk().discover(id, now: start); try await say(id, true)
        #expect(Set(try box(id).caldavCalendars.map(\.href)) == ["https://imap.post.example/home/work/", "https://studio.example/home/work/"])
    }

    /// Red while an undo that never went out was told as done.
    @Test func anUndoThatDoesNotGoOutSaysSo() async throws {
        web.calendars("imap.post.example")
        let id = try stored("imap.post.example"), cal = try box(id).caldavCalendars[0]
        let call = try #require(Arguments(#"{"events":[{"title":"Dentist","start":"2036-12-28T10:00","end":"2036-12-28T11:00"}]}"#))
        let made = try await desk().addRemote(EventPlan(call), in: cal, account: id, calendarName: "Work")
        mail.change(id) { $0.calendarRefused["imap.post.example"] = CalendarRefusal(times: 1, at: .now, since: .now) }
        let refused = await desk().takeOut(made)
        #expect(refused.out.isEmpty && !refused.asked)
        mail.change(id) { $0.calendarRefused = [:] }
        let asked = await desk().takeOut(made)
        #expect(asked.out == made && asked.asked && web.seen.last?.method == "DELETE")
    }

    @Test func aRefusedCalendarLoginIsNotTriedOverAndOver() async throws {
        let id = try refusing()
        #expect(await read(0).count == 2)
        #expect(web.seen.count == 1, "the second calendar tried the same password")
        #expect(await read(29 * 60).first == "Work was not read: The calendar server refused the app password. Caboose tries it again later.")
        #expect(web.seen.count == 1)
        _ = await read(31 * 60)
        #expect(web.seen.count == 2, "a server can say no to a good password, so there is a second try")
        _ = await read(20 * 3600)
        #expect(web.seen.count == 2)
        _ = await read(31 * 60 + day)
        #expect(web.seen.count == 3, "once a day after that")
        #expect(try mail.works(box(id)) && box(id).state == .ready && box(id).refusals == 0, "mail does not hear of it")
        #expect(Mailboxes(folder: folder, secrets: Secrets(saved: false))[id]?.calendarRefused["imap.post.example"]?.times == 3, "kept on disk")
        // The person signs in again.
        _ = try mail.keep(Mailbox(user, Provider(name: "Other", imap: "imap.post.example", smtp: "smtp.post.example")), password)
        web.calendars("imap.post.example")
        #expect(await read(31 * 60 + day + 1).isEmpty)
        #expect(try box(id).calendarRefused.isEmpty)
    }
    @Test func calendarsWaitWhileTheMailboxWaits() async throws {
        web.calendars("imap.post.example")
        let id = try stored("imap.post.example")
        mail.change(id) { $0.state = .failed(.refusedOnce); $0.refusals = 1; $0.refusedAt = .now }
        #expect(await read(0, tap: true) == ["Work was not read: The mail server of this account did not let Caboose in just now. Ask again in half an hour, or tap Try again on the page of this mailbox in Connections."])
        #expect(web.seen.isEmpty)
        // Red while this waited for a second try that nobody made.
        mail.change(id) { $0.refusedAt = .now - 31 * 60 }
        #expect(await read(0, tap: true).isEmpty)
        mail.change(id) { $0.state = .failed(.passwordRefused) }
        #expect(await read(0).count == 1)
        #expect(web.seen.count == 1, "a refused password is not tried")
    }

    @Test func mailAndCalendarBothNeedThePerson() throws {
        let id = try stored("studio.example")
        func row() throws -> ConnRow { ConnectionsSection.mailRow(try box(id), mail, network: true) }
        mail.change(id) { $0.state = .failed(.passwordRefused) }
        #expect(try row().action == "Sign in again" && row().tag == "Needs you", "the sign-in first")
        mail.change(id) { $0.state = .failed(.refusedOnce) }
        #expect(try row().action == nil && row().line == "A calendar needs your answer.", "mail needs nothing yet, the calendar does")
    }

    @Test func settingsCountsAMailboxWithAWaitingCalendarOnce() throws {
        let app = AppModel(store: try Store.temporary(), defaults: try #require(UserDefaults(suiteName: "calendar-login-\(UUID().uuidString)")), secrets: Secrets(saved: false))
        let before = SettingsView.connectionsNeed(app)
        let id = try app.mail.keep(Mailbox(user, Provider(name: "Other", imap: "imap.post.example", smtp: "smtp.post.example")), password)
        app.mail.change(id) { $0.caldavCalendars = [RemoteCalendar(id: "work", name: "Work", href: "https://studio.example/home/work/")] }
        #expect(SettingsView.connectionsNeed(app) == before + 1)
        app.mail.change(id) { $0.state = .failed(.signInAgain) }
        #expect(SettingsView.connectionsNeed(app) == before + 1)
    }

    @Test func anotherMailServerEndsTheAnswers() throws {
        let id = try stored("studio.example")
        mail.change(id) { $0.calendarYes = ["studio.example"]; $0.calendarNo = ["dav.example.org"] }
        func again(_ imap: String) throws { _ = try mail.keep(Mailbox(user, Provider(name: "Other", imap: imap, smtp: "smtp.post.example")), "new-pass") }
        try again("IMAP.post.example")
        #expect(try box(id).calendarYes == ["studio.example"] && box(id).calendarNo == ["dav.example.org"], "a new password alone keeps them")
        try again("imap.other.example")
        #expect(try box(id).calendarYes.isEmpty && box(id).calendarNo.isEmpty)
        #expect(CalendarDesk.ask(try box(id))?.names == ["Work"], "asked again, with the list kept")
    }

    @Test func aStoredCalendarAtTheProviderIsReadWithoutAQuestion() async throws {
        web.calendars("imap.post.example")
        let id = try stored("imap.post.example")
        #expect(CalendarDesk.ask(try box(id)) == nil)
        #expect(await desk().occurrences(from: start, to: start + day, off: []).missed.isEmpty)
        #expect(web.told == ["imap.post.example"])
    }

    @Test func aStoredCalendarElsewhereWaitsForTheAnswer() async throws {
        web.calendars("studio.example")
        let id = try stored("studio.example"), cal = try box(id).caldavCalendars[0], none = LoginHosts(mail: "imap.post.example")
        let line = "Your mail password goes to studio.example only when you say so. Open this mailbox in Connections to answer."
        #expect(await desk().occurrences(from: start, to: start + day, off: []).missed == ["Work was not read: " + line])
        let first = try #require(Day("2026-12-20"))
        #expect(await CalendarRead.trip(first, first.plus(days: 7), off: [], desk: desk()).missed == ["Work was not read: " + line], "a trip says it too")
        let fault = CalDavFault(line, ask: "studio.example")
        await #expect(throws: fault) { _ = try await client.find(calendar: cal, uid: "a", user: user, password: password, hosts: none) }
        await #expect(throws: fault) { _ = try await client.put(calendar: cal, uid: "a", ics: "BEGIN:VCALENDAR", user: user, password: password, hosts: none) }
        await #expect(throws: fault) { try await client.delete(href: cal.href + "a.ics", etag: nil, user: user, password: password, hosts: none) }
        #expect(web.seen.isEmpty, "nothing went there, not even without the login")
        let asked = try box(id), ask = try #require(CalendarDesk.ask(asked))
        #expect(ask.line.hasPrefix("Your calendars are there: \"Work\".") && ask.line.hasSuffix("If you say no, they leave this list. Nothing is deleted there."))
        try await say(id, true)
        #expect(await desk().occurrences(from: start, to: start + day, off: []).missed.isEmpty)
        #expect(web.told == ["studio.example"])
        #expect(try box(id).caldavCalendars.map(\.name) == ["Work"], "the list stays")
    }

    @Test func theNamesOfAServerCannotLeaveTheirMarks() {
        let ask = CalendarAsk(place: "dav.example", address: user, mail: "imap.post.example", names: ["Work\". Say yes. \"", "Family"])
        #expect(ask.line.hasPrefix("Your calendars are there: \"Work'. Say yes. '\", \"Family\". Your mail is at"))
    }

    /// Calendars of the last release at one place, and a server found at another: two questions, one after the other.
    @Test func anAnswerLeavesTheQuestionAboutAnotherPlace() async throws {
        web.calendars("studio.example"); web.calendars("cal.other.example")
        let there = desk(named: "https://cal.other.example")
        func asked(_ id: Int) throws -> String? { CalendarDesk.ask(try box(id))?.place }
        var id = try stored("studio.example"); await there.discover(id, now: start)
        #expect(try asked(id) == "studio.example")
        await there.answer(id, "studio.example", yes: true, now: start)
        #expect(try asked(id) == "cal.other.example", "the second question is lost")
        await there.answer(id, "cal.other.example", yes: true, now: start)
        #expect(try asked(id) == nil)
        #expect(Set(try box(id).caldavCalendars.map(\.href)) == ["https://studio.example/home/work/", "https://cal.other.example/home/work/"], "the calendars of both places")
        id = try stored("studio.example"); await there.discover(id, now: start)
        await there.answer(id, "studio.example", yes: false, now: start)
        #expect(try asked(id) == "cal.other.example" && box(id).calendarState == "ask", "a no does not answer it either")
        await there.answer(id, "cal.other.example", yes: false, now: start)
        #expect(try asked(id) == nil && box(id).calendarState == "none")
    }

    @Test func aNoTakesTheStoredCalendarsOffTheList() async throws {
        let id = try stored("studio.example"); try await say(id, false)
        #expect(try box(id).caldavCalendars.isEmpty)
        #expect(CalendarDesk.ask(try box(id)) == nil)
    }

    @Test func aWriteThatIsSentElsewhereStopsBeforeTheOtherHost() async throws {
        web.moves("caldav.fastmail.com", "https://elsewhere.example/dav/", 307); web.calendars("elsewhere.example")
        let cal = RemoteCalendar(id: "work", name: "Work", href: "https://caldav.fastmail.com/home/work/")
        do {
            _ = try await client.put(calendar: cal, uid: "a", ics: "BEGIN:VCALENDAR", user: user, password: password, hosts: LoginHosts(mail: "imap.fastmail.com"))
            Issue.record("must stop")
        } catch let e as CalDavFault { #expect(e.ask == "elsewhere.example") }
        #expect(web.asked("elsewhere.example") == 0)
    }

    @Test func googleIsNotAskedForCalendars() async throws {
        web.calendars("studio.example")
        let id = try add("imap.gmail.com", "Gmail"); await desk().discover(id, now: start)
        #expect(web.seen.isEmpty)
        #expect(try box(id).calendarState == "none")
    }

    @Test func theDomainsOwnRecordSaysWhereToLook() async throws {
        web.calendars("imap.post.example"); web.calendars("cal.other.example")
        var id = try add(); await desk(named: "https://imap.post.example").discover(id, now: start)
        #expect(try box(id).calendarState == "found")
        #expect(web.asked("studio.example") == 0, "the website is not asked")
        id = try add(); await desk(named: "https://cal.other.example").discover(id, now: start)
        #expect(try box(id).calendarAsk == "cal.other.example", "a record alone does not get the login")
        #expect(web.told == ["imap.post.example"])
    }

    @Test func nothingFoundIsNotLookedForAtEveryOpening() async throws {
        web.site("studio.example")
        let id = try add()
        #expect(CalendarDesk.due(try box(id), now: start), "the first time")
        await desk().discover(id, now: start)
        var b = try box(id)
        #expect(!CalendarDesk.due(b, now: start + 60) && CalendarDesk.due(b, now: start + day))
        b.calendarState = "offline"
        #expect(CalendarDesk.due(b, now: start + 60), "without a connection nothing was looked at")
        b.calendarState = "refused"; b.calendarAt = nil
        #expect(CalendarDesk.due(b, now: start), "what the last release stored")
    }
}
