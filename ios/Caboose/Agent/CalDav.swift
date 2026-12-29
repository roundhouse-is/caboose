import Foundation

/// One calendar found on a CalDAV server. [href] is its full collection URL. [writable] is false for read-only calendars.
nonisolated struct RemoteCalendar: Codable, Identifiable, Equatable, Hashable, Sendable {
    var id: String
    var name: String
    var href: String
    var writable = true
    var color = ""
    var account = ""
    /// The reminders that this calendar gives new events. Nil when the server does not say.
    var usual: UsualReminder?
}

/// One calendar object as the server holds it.
nonisolated struct CalDavItem: Equatable, Sendable {
    let href: String, etag: String, ics: String
}

nonisolated struct CalDavWritten: Equatable, Sendable {
    let href: String, etag: String, id: String
}

/// A CalDAV failure in words the screen can show, with whether the password was refused and whether the phone was offline. `ask` is the
/// place that may get the login only when the person says so. `none`: no calendar server is there, seen without a login.
nonisolated struct CalDavFault: Error, LocalizedError, Equatable, Sendable {
    let message: String
    let refused: Bool
    let offline: Bool
    let ask: String
    let none: Bool
    /// The server answered that the event is not as it was read: somebody changed it since.
    let changed: Bool
    init(_ message: String, refused: Bool = false, offline: Bool = false, ask: String = "", none: Bool = false, changed: Bool = false) {
        self.message = message; self.refused = refused; self.offline = offline; self.ask = ask; self.none = none; self.changed = changed
    }
    var errorDescription: String? { message }
}

private nonisolated final class XmlNode {
    let name: String
    var children: [XmlNode] = []
    var text = ""
    var attrs: [String: String] = [:]
    init(_ name: String) { self.name = name }
    subscript(name: String) -> XmlNode? { children.first { $0.name == name } }
    func descendants(_ name: String) -> [XmlNode] {
        var out: [XmlNode] = []
        func walk(_ n: XmlNode) {
            for c in n.children { if c.name == name { out.append(c) }; walk(c) }
        }
        walk(self); return out
    }
    var allText: String { text + children.map(\.allText).joined() }
}

private nonisolated final class XmlReader: NSObject, XMLParserDelegate {
    private var stack: [XmlNode] = []
    var root: XmlNode?
    func parse(_ xml: String) -> XmlNode? {
        guard let data = xml.data(using: .utf8) else { return nil }
        let p = XMLParser(data: data)
        p.shouldProcessNamespaces = false
        p.shouldResolveExternalEntities = false
        p.delegate = self
        guard p.parse() else { return nil }
        return root
    }
    func parser(_ parser: XMLParser, didStartElement elementName: String, namespaceURI: String?, qualifiedName qName: String?, attributes attributeDict: [String: String] = [:]) {
        let name = elementName.split(separator: ":").last.map(String.init) ?? elementName
        let n = XmlNode(name)
        n.attrs = Dictionary(uniqueKeysWithValues: attributeDict.map { ($0.key.lowercased(), $0.value) })
        if let parent = stack.last { parent.children.append(n) } else if root == nil { root = n }
        stack.append(n)
    }
    func parser(_ parser: XMLParser, foundCharacters string: String) {
        stack.last?.text += string
    }
    func parser(_ parser: XMLParser, didEndElement elementName: String, namespaceURI: String?, qualifiedName qName: String?) {
        if !stack.isEmpty { stack.removeLast() }
    }
}

private nonisolated final class CalDavNoRedirect: NSObject, URLSessionTaskDelegate, Sendable {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

/// A small CalDAV (WebDAV) client: RFC 6764 discovery through /.well-known/caldav, the principal and the calendar home,
/// a calendar-query REPORT for events in a range, PUT for adding or changing one, and DELETE for Undo. Each request with a login asks
/// `LoginHosts.may` first, also after a redirect and for an address that the server named.
nonisolated final class CalDavClient: @unchecked Sendable {
    static let shared = CalDavClient()
    private let session: URLSession

    /// `protocols` answer in place of the network, for tests.
    init(protocols: [AnyClass] = []) {
        let c = URLSessionConfiguration.ephemeral
        if !protocols.isEmpty { c.protocolClasses = protocols }
        c.timeoutIntervalForRequest = 25
        c.timeoutIntervalForResource = 25
        c.httpCookieAcceptPolicy = .never
        session = URLSession(configuration: c)
    }

    private func parse(_ xml: String) -> XmlNode? { XmlReader().parse(xml) }

    private func auth(_ user: String, _ password: String) -> String {
        "Basic " + Data("\(user):\(password)".utf8).base64EncodedString()
    }

    /// `login`: whether the request carried one.
    private struct Answer {
        let status: Int, body: String, etag: String, location: String?, dav: String, challenge: String, login: Bool, url: URL
        var ok: Bool { (200...299).contains(status) }
        var calendars: Bool { dav.localizedCaseInsensitiveContains("calendar-access") }
    }

    private func once(_ url: URL, method: String, login: String? = nil, body: String? = nil, contentType: String? = nil, headers: [String: String] = [:]) async throws -> Answer {
        var req = URLRequest(url: url)
        req.httpMethod = method
        req.timeoutInterval = 25
        if let login { req.setValue(login, forHTTPHeaderField: "Authorization") }
        req.setValue("Caboose (iPhone)", forHTTPHeaderField: "User-Agent")
        req.setValue("application/xml, text/calendar;q=0.9, */*;q=0.1", forHTTPHeaderField: "Accept")
        if let body { req.httpBody = Data(body.utf8); req.setValue(contentType ?? "application/xml; charset=utf-8", forHTTPHeaderField: "Content-Type") }
        if method == "PROPFIND" || method == "REPORT" { req.setValue("0", forHTTPHeaderField: "Depth") }
        for (k, v) in headers { req.setValue(v, forHTTPHeaderField: k) }
        do {
            let (data, resp) = try await session.data(for: req, delegate: CalDavNoRedirect())
            guard let http = resp as? HTTPURLResponse else { throw CalDavFault("The calendar server did not answer.") }
            return Answer(status: http.statusCode, body: String(decoding: data, as: UTF8.self), etag: http.value(forHTTPHeaderField: "ETag") ?? "", location: http.value(forHTTPHeaderField: "Location"),
                          dav: http.value(forHTTPHeaderField: "DAV") ?? "", challenge: http.value(forHTTPHeaderField: "WWW-Authenticate") ?? "", login: login != nil, url: http.url ?? url)
        } catch let e as CalDavFault { throw e
        } catch {
            throw CalDavFault("Cannot reach the calendar server. Check the connection.", offline: true)
        }
    }

    private func unasked(_ place: String) -> CalDavFault {
        CalDavFault("Your mail password goes to \(place) only when you say so. Open this mailbox in Connections to answer.", ask: place)
    }

    /// A 401 is a calendar server's when it says so itself, there or to OPTIONS. Any website can have a login.
    private func wantsLogin(_ a: Answer, _ url: URL) async throws -> Bool {
        guard a.status == 401, a.challenge.localizedCaseInsensitiveContains("Basic") else { return false }
        if a.calendars || (a.body.contains("\"DAV:\"") && parse(a.body) != nil) { return true }
        return try await once(url, method: "OPTIONS").calendars
    }

    /// `search`: a place that may not get the login is asked without one. Else nothing goes there, because an event would go with it.
    private func follow(_ start: URL, method: String, user: String, password: String, hosts: LoginHosts, body: String? = nil, contentType: String? = nil, depth: String? = nil, headers: [String: String] = [:], search: Bool = false) async throws -> Answer {
        var url = start
        var extra = headers
        if let depth { extra["Depth"] = depth }
        for _ in 0..<6 {
            let may = hosts.may(url)
            if !may, !LoginHosts.secure(url) { throw CalDavFault("The calendar server sent a plain http address. Caboose will not use it.") }
            if !may, !search { throw unasked(LoginHosts.place(url)) }
            let r = try await once(url, method: method, login: may ? auth(user, password) : nil, body: body, contentType: contentType, headers: extra)
            if [301, 302, 303, 307, 308].contains(r.status) {
                guard let loc = r.location, let next = URL(string: loc, relativeTo: url)?.absoluteURL else { throw CalDavFault("Calendar discovery redirected without an address.") }
                let there = next
                let here = url
                if here.scheme == "https" && there.scheme == "http" && !["127.0.0.1", "localhost"].contains(there.host() ?? "") {
                    throw CalDavFault("The calendar server sent a plain http address. Caboose will not use it.")
                }
                url = next
                continue
            }
            if !may, try await wantsLogin(r, url) { throw unasked(LoginHosts.place(url)) }
            return r
        }
        throw CalDavFault("Calendar discovery redirected too often.")
    }

    private func fail(_ status: Int, _ what: String) -> CalDavFault {
        if status == 401 { return CalDavFault("The calendar server refused the app password.", refused: true) }
        if status == 403 { return CalDavFault("This calendar does not allow that.") }
        return CalDavFault("\(what) did not answer as a calendar server (\(status)).")
    }

    private func propfindBody(_ props: [String]) -> String {
        let body = props.map { p in
            switch p {
            case "current-user-principal": "<d:current-user-principal/>"
            case "calendar-home-set": "<c:calendar-home-set/>"
            default: "<d:\(p)/>"
            }
        }.joined()
        return #"<?xml version="1.0" encoding="utf-8" ?><d:propfind xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav"><d:prop>"# + body + "</d:prop></d:propfind>"
    }

    /// Discovery in three steps: well-known, principal, calendar home. A place that may not get the login is asked without it: a website
    /// there ends in a fault with `CalDavFault.none`, and a calendar server in one with `CalDavFault.ask`. What such a place says is never a
    /// result. `guessed`: nobody named `base`, so a website there is no fault either when it got the login.
    func discover(base: String, user: String, password: String, hosts: LoginHosts = LoginHosts(), guessed: Bool = false) async throws -> [RemoteCalendar] {
        let first = base.contains("/.well-known/caldav") ? base : base.trimmingCharacters(in: CharacterSet(charactersIn: "/")) + "/.well-known/caldav"
        guard let firstUrl = URL(string: first) else { throw CalDavFault("The calendar address is not valid.") }
        func look(_ url: URL, _ body: String, _ depth: String) async throws -> Answer {
            try await follow(url, method: "PROPFIND", user: user, password: password, hosts: hosts, body: body, depth: depth, search: true)
        }
        // Without a login the answer of a website is no fault of a calendar: there is none at that place. A site that is down is one, and so
        // is a refused login or a "no" of a calendar server.
        func nothing(_ a: Answer, _ what: String) -> CalDavFault {
            let fault = a.status >= 500 || [408, 429].contains(a.status) || a.login && (!guessed || a.status == 401 || a.calendars && !a.ok)
            return fault ? fail(a.status, what) : CalDavFault("No calendar server answered there.", none: true)
        }
        let p = try await look(firstUrl, propfindBody(["current-user-principal"]), "0")
        if !p.ok { throw nothing(p, "Calendar discovery") }
        let principalHref = hrefNear(p.body, "current-user-principal") ?? responseHrefs(p.body).first
        let principal = principalHref.flatMap { URL(string: $0, relativeTo: p.url)?.absoluteURL } ?? p.url
        let home: URL
        if let direct = hrefNear(p.body, "calendar-home-set"), let u = URL(string: direct, relativeTo: p.url)?.absoluteURL {
            home = u
        } else {
            let h = try await look(principal, propfindBody(["calendar-home-set"]), "0")
            if !h.ok { throw nothing(h, "Calendar discovery") }
            guard let href = hrefNear(h.body, "calendar-home-set"), let u = URL(string: href, relativeTo: h.url)?.absoluteURL else {
                if !h.login || guessed { throw nothing(h, "Calendar discovery") }
                throw CalDavFault("This server has no calendar home for this account.")
            }
            home = u
        }
        let homeXml = #"""
        <?xml version="1.0" encoding="utf-8" ?>
        <d:propfind xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav" xmlns:cs="http://calendarserver.org/ns/">
          <d:prop>
            <d:resourcetype/><d:displayname/><c:supported-calendar-component-set/><d:current-user-privilege-set/>
            <cs:calendar-color/><d:getetag/><c:default-alarm-vevent-datetime/><c:default-alarm-vevent-date/>
          </d:prop>
        </d:propfind>
        """#
        let list = try await look(home, homeXml, "1")
        if !list.ok { throw nothing(list, "Calendar list") }
        let all = parseCalendars(list.body, base: list.url, homePath: home.path.trimmingCharacters(in: CharacterSet(charactersIn: "/")))
        if list.login { return all }
        throw all.isEmpty ? nothing(list, "Calendar list") : unasked(LoginHosts.place(list.url))
    }

    private func hrefNear(_ xml: String, _ prop: String) -> String? {
        guard let root = parse(xml) else { return nil }
        let holders = root.descendants(prop)
        for h in holders {
            if let href = h.descendants("href").first?.allText.trimmingCharacters(in: .whitespacesAndNewlines), !href.isEmpty { return href }
            if h.name == "href" { let t = h.allText.trimmingCharacters(in: .whitespacesAndNewlines); if !t.isEmpty { return t } }
        }
        return nil
    }
    private func responseHrefs(_ xml: String) -> [String] {
        guard let root = parse(xml) else { return [] }
        return root.descendants("response").compactMap { $0.children.first { $0.name == "href" }?.allText.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
    }

    func events(calendar: RemoteCalendar, from: Date, to: Date, user: String, password: String, zone: TimeZone = .current, hosts: LoginHosts = LoginHosts()) async throws -> [Occurrence] {
        let items = try await items(calendar: calendar, from: from, to: to, user: user, password: password, hosts: hosts)
        return items.flatMap { i in
            let all = Ical.occurrences(i.ics, from: from, to: to, calendar: calendar.name, zone: zone)
            let facts = all.isEmpty || !calendar.writable ? nil : IcalEdit.facts(i.ics, own: [calendar.account])
            return all.map { var o = $0; o.event.facts = facts; return o }
        }
    }

    func items(calendar: RemoteCalendar, from: Date, to: Date, user: String, password: String, hosts: LoginHosts = LoginHosts()) async throws -> [CalDavItem] {
        guard let url = URL(string: calendar.href) else { throw CalDavFault("The calendar address is not valid.") }
        func stamp(_ d: Date) -> String {
            var c = Calendar(identifier: .gregorian); c.timeZone = TimeZone(secondsFromGMT: 0)!
            let p = c.dateComponents([.year, .month, .day, .hour, .minute, .second], from: d)
            return String(format: "%04d%02d%02dT%02d%02d%02dZ", p.year!, p.month!, p.day!, p.hour!, p.minute!, p.second!)
        }
        let body = #"""
        <?xml version="1.0" encoding="utf-8" ?>
        <c:calendar-query xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav">
          <d:prop><d:getetag/><c:calendar-data/></d:prop>
          <c:filter><c:comp-filter name="VCALENDAR"><c:comp-filter name="VEVENT">
            <c:time-range start="\#(stamp(from))" end="\#(stamp(to))"/>
          </c:comp-filter></c:comp-filter></c:filter>
        </c:calendar-query>
        """#
        let r = try await follow(url, method: "REPORT", user: user, password: password, hosts: hosts, body: body, depth: "1")
        if (200...299).contains(r.status) == false { throw fail(r.status, "Calendar events") }
        return parseItems(r.body, base: r.url)
    }

    func find(calendar: RemoteCalendar, uid: String, user: String, password: String, hosts: LoginHosts = LoginHosts()) async throws -> CalDavItem? {
        guard let url = URL(string: calendar.href) else { throw CalDavFault("The calendar address is not valid.") }
        let esc = uid.replacingOccurrences(of: "&", with: "&amp;").replacingOccurrences(of: "<", with: "&lt;").replacingOccurrences(of: ">", with: "&gt;")
        let body = #"""
        <?xml version="1.0" encoding="utf-8" ?>
        <c:calendar-query xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav">
          <d:prop><d:getetag/><c:calendar-data/></d:prop>
          <c:filter><c:comp-filter name="VCALENDAR"><c:comp-filter name="VEVENT">
            <c:prop-filter name="UID"><c:text-match collation="i;octet">\#(esc)</c:text-match></c:prop-filter>
          </c:comp-filter></c:comp-filter></c:filter>
        </c:calendar-query>
        """#
        let r = try await follow(url, method: "REPORT", user: user, password: password, hosts: hosts, body: body, depth: "1")
        if (200...299).contains(r.status) == false { throw fail(r.status, "Calendar event") }
        let all = parseItems(r.body, base: r.url)
        return all.first { Ical.uidOf($0.ics) == uid } ?? all.first
    }

    func put(calendar: RemoteCalendar, uid: String, ics: String, user: String, password: String, href: String? = nil, etag: String? = nil, hosts: LoginHosts = LoginHosts(), fresh: Bool = false) async throws -> CalDavWritten {
        let target: URL
        if let href, let u = URL(string: href) { target = u }
        else {
            let clean = uid.map { c in c.isLetter || c.isNumber || c == "." || c == "_" || c == "-" ? String(c) : "_" }.joined()
            guard let u = URL(string: calendar.href.trimmingCharacters(in: CharacterSet(charactersIn: "/")) + "/" + clean + ".ics") else { throw CalDavFault("The calendar address is not valid.") }
            target = u
        }
        var headers: [String: String] = [:]
        if let etag { headers["If-Match"] = etag } else if fresh || href == nil { headers["If-None-Match"] = "*" }
        // An event that was read has lost the ends of its lines in the XML around it.
        let body = ics.replacingOccurrences(of: "\r\n", with: "\n").replacingOccurrences(of: "\n", with: "\r\n")
        let r = try await follow(target, method: "PUT", user: user, password: password, hosts: hosts, body: body, contentType: "text/calendar; charset=utf-8", headers: headers)
        if (200...299).contains(r.status) == false {
            if r.status == 412 { throw CalDavFault("This event changed in the calendar. Ask again.", changed: true) }
            throw fail(r.status, "Calendar write")
        }
        return CalDavWritten(href: target.absoluteString, etag: r.etag, id: uid)
    }

    func delete(href: String, etag: String?, user: String, password: String, hosts: LoginHosts = LoginHosts()) async throws {
        guard let url = URL(string: href) else { return }
        var headers: [String: String] = [:]
        if let etag { headers["If-Match"] = etag }
        let r = try await follow(url, method: "DELETE", user: user, password: password, hosts: hosts, headers: headers)
        if (200...299).contains(r.status) == false && r.status != 404 { throw fail(r.status, "Calendar delete") }
    }

    /// The raw bytes of a Proton share link, or any plain iCalendar address.
    func fetchIcs(url: String) async throws -> String {
        guard let u = URL(string: url) else { throw CalDavFault("That link is not a valid address.") }
        let r = try await once(u, method: "GET")
        if [404, 410].contains(r.status) { throw CalDavFault("Proton no longer shares this calendar.", refused: true) }
        if [401, 403].contains(r.status) { throw CalDavFault("This calendar link does not let Caboose in.") }
        if (200...299).contains(r.status) == false { throw CalDavFault("The calendar link did not answer.") }
        return r.body
    }

    private func parseItems(_ xml: String, base: URL) -> [CalDavItem] {
        guard let root = parse(xml) else { return [] }
        if xml.contains("BEGIN:VCALENDAR") && !xml.contains("<") { return [CalDavItem(href: base.absoluteString, etag: "", ics: xml)] }
        var out: [CalDavItem] = []
        for r in root.descendants("response") {
            guard let hrefText = r.children.first(where: { $0.name == "href" })?.allText.trimmingCharacters(in: .whitespacesAndNewlines),
                  let href = URL(string: hrefText, relativeTo: base)?.absoluteURL.absoluteString else { continue }
            let props = r.descendants("prop").flatMap(\.children)
            guard let data = props.first(where: { $0.name == "calendar-data" })?.allText, data.contains("BEGIN:VCALENDAR") else { continue }
            let etag = props.first(where: { $0.name == "getetag" })?.allText.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            out.append(CalDavItem(href: href, etag: etag, ics: data))
        }
        return out
    }

    private func parseCalendars(_ xml: String, base: URL, homePath: String) -> [RemoteCalendar] {
        guard let root = parse(xml) else { return [] }
        var out: [RemoteCalendar] = []
        for r in root.descendants("response") {
            guard let hrefText = r.children.first(where: { $0.name == "href" })?.allText.trimmingCharacters(in: .whitespacesAndNewlines), !hrefText.isEmpty,
                  let abs = URL(string: hrefText, relativeTo: base)?.absoluteURL else { continue }
            let path = abs.path.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            if !homePath.isEmpty && path == homePath { continue }
            let propstats = r.descendants("propstat").filter { ps in ps.children.first { $0.name == "status" }?.allText.contains(" 200 ") == true }
            var props = propstats.flatMap { ps in ps.children.first { $0.name == "prop" }?.children ?? [] }
            if props.isEmpty { props = r.descendants("prop").flatMap(\.children) }
            guard let rt = props.first(where: { $0.name == "resourcetype" }), !rt.descendants("calendar").isEmpty else { continue }
            if let comps = props.first(where: { $0.name == "supported-calendar-component-set" }) {
                let list = comps.children.filter { $0.name == "comp" }
                if !list.isEmpty && !list.contains(where: { $0.attrs["name"]?.uppercased() == "VEVENT" }) { continue }
            }
            let privilege = props.first(where: { $0.name == "current-user-privilege-set" })
            let writable: Bool
            if let privilege {
                let names = Set(["write", "write-content", "all", "bind"])
                writable = privilege.descendants("privilege").contains { p in
                    p.children.contains { names.contains($0.name) } || p.descendants("privilege").isEmpty && names.contains(p.name)
                }
            } else { writable = true }
            let name = props.first(where: { $0.name == "displayname" }).map { CalendarLabels.name($0.allText) }
            let color = props.first(where: { $0.name == "calendar-color" })?.allText.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            let alarm = { (n: String) in props.first { $0.name == n }.flatMap { IcalWrite.usual(alarm: $0.allText) } }
            let told = UsualReminder(timed: alarm("default-alarm-vevent-datetime"), allDay: alarm("default-alarm-vevent-date"))
            let usual = told == UsualReminder() ? nil : told
            let finalName = (name?.isEmpty == false ? name! : abs.lastPathComponent.isEmpty ? "Calendar" : CalendarLabels.name(abs.lastPathComponent))
            out.append(RemoteCalendar(id: abs.absoluteString, name: finalName, href: abs.absoluteString, writable: writable, color: color, usual: usual))
        }
        return out
    }
}
