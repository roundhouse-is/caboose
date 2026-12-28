import Foundation
import Network

/// A small CalDAV stand-in for tests: discovery, a calendar with one iCalendar fixture, PUT and DELETE, and a public link.
/// It never reaches a real server and checks only the Basic password it was given.
nonisolated final class CalDavStandIn: @unchecked Sendable {
    let user: String, password: String, ics: String
    private var listener: NWListener!
    private let queue = DispatchQueue(label: "caldav-stand-in"), lock = NSLock()
    private var kept: [String] = []
    private var put: (String, String)?
    private var removed = ""
    private var allowsPassword = true

    var port: Int { Int(listener.port!.rawValue) }
    var base: String { "http://127.0.0.1:\(port)" }
    var requests: [String] { lock.withLock { kept } }
    var lastPut: (String, String)? { lock.withLock { put } }
    var lastDelete: String { lock.withLock { removed } }
    var passwordOk: Bool { get { lock.withLock { allowsPassword } } set { lock.withLock { allowsPassword = newValue } } }

    init(user: String, password: String, ics: String, ports: NWListener.Ports = .run) throws {
        self.user = user; self.password = password; self.ics = ics
        listener = try NWListener.opened({ .loopback() }, on: queue, ports: ports) { [weak self] c in
            guard let self else { return c.cancel() }
            c.start(queue: queue); read(c, Data(), nil)
        }
    }
    deinit { listener?.cancel() }

    private final class Talk { let c: NWConnection; var head: String?; var body = Data(); var headers: [String: String] = [:]; init(_ c: NWConnection) { self.c = c } }

    private func read(_ c: NWConnection, _ had: Data, _ head: String?) {
        c.receive(minimumIncompleteLength: 1, maximumLength: 1 << 20) { [weak self] data, _, end, error in
            guard let self, error == nil else { return c.cancel() }
            var all = had
            if let data { all.append(data) }
            if let head {
                let need = Int(header(head, "content-length") ?? "0") ?? 0
                guard all.count >= need else { if !end { read(c, all, head) }; return }
                let body = String(decoding: all.prefix(need), as: UTF8.self)
                answer(head, body, c)
                return
            }
            guard let range = all.range(of: Data("\r\n\r\n".utf8)) else { if !end { read(c, all, nil) }; return }
            let h = String(decoding: all[..<range.lowerBound], as: UTF8.self)
            let rest = Data(all[range.upperBound...])
            let need = Int(header(h, "content-length") ?? "0") ?? 0
            if rest.count < need { read(c, rest, h); return }
            let body = String(decoding: rest.prefix(need), as: UTF8.self)
            answer(h, body, c)
        }
    }

    private func header(_ head: String, _ name: String) -> String? {
        let lines = head.components(separatedBy: "\r\n")
        return lines.dropFirst().first { $0.lowercased().hasPrefix(name + ":") }.map { $0.dropFirst(name.count + 1).trimmingCharacters(in: .whitespaces) }
    }

    private func xml(_ body: String) -> (Int, String, [String: String]) {
        (207, body, ["Content-Type": "application/xml; charset=utf-8"])
    }

    private func answer(_ head: String, _ body: String, _ c: NWConnection) {
        let lines = head.components(separatedBy: "\r\n")
        let first = lines.first?.split(separator: " ").map(String.init) ?? []
        let method = first.first ?? "", rawPath = first.count > 1 ? first[1] : ""
        let path = rawPath.split(separator: "?").first.map(String.init) ?? rawPath
        lock.withLock { kept.append("\(method) \(path)") }
        let auth = header(head, "authorization") ?? ""
        let expected = "Basic " + Data("\(user):\(password)".utf8).base64EncodedString()
        let isPublic = method == "GET" && path.hasPrefix("/share/")
        if !isPublic && (!passwordOk || auth != expected) {
            return send(c, 401, "Unauthorized", "text/plain", ["WWW-Authenticate": "Basic realm=\"stand-in\""])
        }
        if method == "GET" && path == "/share/family.ics" { return send(c, 200, ics, "text/calendar; charset=utf-8") }
        if method == "GET" && path == "/share/gone.ics" { return send(c, 404, "gone", "text/plain") }
        if method == "PROPFIND" && path == "/.well-known/caldav" {
            let (s, b, h) = xml(#"<?xml version="1.0"?><d:multistatus xmlns:d="DAV:"><d:response><d:href>/.well-known/caldav</d:href><d:propstat><d:prop><d:current-user-principal><d:href>/principals/alex/</d:href></d:current-user-principal></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>"#)
            return send(c, s, b, "application/xml; charset=utf-8", h)
        }
        if method == "PROPFIND" && path == "/principals/alex/" {
            let (s, b, h) = xml(#"<?xml version="1.0"?><d:multistatus xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav"><d:response><d:href>/principals/alex/</d:href><d:propstat><d:prop><c:calendar-home-set><d:href>/calendars/alex/</d:href></c:calendar-home-set></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>"#)
            return send(c, s, b, "application/xml; charset=utf-8", h)
        }
        if method == "PROPFIND" && path == "/calendars/alex/" {
            let (s, b, h) = xml(#"""
<?xml version="1.0"?>
<d:multistatus xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav" xmlns:cs="http://calendarserver.org/ns/">
 <d:response><d:href>/calendars/alex/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
 <d:response><d:href>/calendars/alex/work/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/><c:calendar/></d:resourcetype><d:displayname>Work</d:displayname><c:supported-calendar-component-set><c:comp name="VEVENT"/></c:supported-calendar-component-set><d:current-user-privilege-set><d:privilege><d:write/></d:privilege><d:privilege><d:read/></d:privilege></d:current-user-privilege-set><cs:calendar-color>#336699FF</cs:calendar-color><c:default-alarm-vevent-datetime>BEGIN:VALARM&#13;
ACTION:DISPLAY&#13;
TRIGGER:-PT30M&#13;
END:VALARM</c:default-alarm-vevent-datetime></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
 <d:response><d:href>/calendars/alex/family/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/><c:calendar/></d:resourcetype><d:displayname>Family</d:displayname><c:supported-calendar-component-set><c:comp name="VEVENT"/></c:supported-calendar-component-set><d:current-user-privilege-set><d:privilege><d:read/></d:privilege></d:current-user-privilege-set></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
 <d:response><d:href>/calendars/alex/notes/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype><d:displayname>Notes</d:displayname></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
</d:multistatus>
"""#)
            return send(c, s, b, "application/xml; charset=utf-8", h)
        }
        if method == "REPORT" {
            let escaped = ics.replacingOccurrences(of: "&", with: "&amp;").replacingOccurrences(of: "<", with: "&lt;").replacingOccurrences(of: ">", with: "&gt;")
            let (s, b, h) = xml(#"<?xml version="1.0"?><d:multistatus xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav"><d:response><d:href>/calendars/alex/work/event.ics</d:href><d:propstat><d:prop><d:getetag>"etag-1"</d:getetag><c:calendar-data>"# + escaped + #"</c:calendar-data></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>"#)
            return send(c, s, b, "application/xml; charset=utf-8", h)
        }
        if method == "PUT" {
            lock.withLock { put = (path, body) }
            return send(c, 201, "", "text/plain", ["ETag": "\"new-1\""])
        }
        if method == "DELETE" {
            lock.withLock { removed = path }
            return send(c, 204, "", "text/plain")
        }
        send(c, 404, "not found", "text/plain")
    }

    private func send(_ c: NWConnection, _ code: Int, _ body: String, _ type: String, _ headers: [String: String] = [:]) {
        let head = "HTTP/1.1 \(code) X\r\nContent-Type: \(type)\r\nContent-Length: \(body.utf8.count)\r\n" + headers.map { "\($0.key): \($0.value)\r\n" }.joined() + "Connection: close\r\n\r\n"
        c.send(content: Data((head + body).utf8), contentContext: .finalMessage, isComplete: true, completion: .contentProcessed { _ in c.cancel() })
    }
}
