import dnssd
import Foundation

/// Where the mail of one service is, and what it calls itself.
nonisolated struct Provider: Equatable, Sendable {
    let name: String, imap: String, smtp: String
    var imapPort = 993
    var smtpPort = 465
    var starttls = false
    var domains: Set<String> = []
    /// Suffixes of MX hostnames that belong to this service.
    var takes: [String] = []
    /// Where an app password is made, and what to tap there.
    var page = "", how = ""
}

/// A service that does not allow phone mail apps in over IMAP/SMTP or public OAuth.
nonisolated struct UnsupportedService: Equatable, Sendable {
    let name: String
    let domains: Set<String>
    let takes: [String]
    let reason: String
}

nonisolated enum Providers {
    static let gmail = Provider(name: "Gmail", imap: "imap.gmail.com", smtp: "smtp.gmail.com", domains: ["gmail.com", "googlemail.com"], takes: ["google.com", "googlemail.com"])
    // Apple Account app-specific password and iCloud Mail servers: https://support.apple.com/en-us/102525
    static let iCloud = Provider(name: "iCloud", imap: "imap.mail.me.com", smtp: "smtp.mail.me.com", smtpPort: 587, starttls: true, domains: ["icloud.com", "me.com", "mac.com"], takes: ["icloud.com"],
                                 page: "https://account.apple.com", how: "Sign in, tap Sign-In and Security, then App-Specific Passwords. Make one with the name Caboose and copy it.")
    // Kagi Mail IMAP (993 TLS) and SMTP (465 implicit TLS) on mail.kagimail.com with app password:
    // https://help.kagi.com/kagi/mail/
    static let kagi = Provider(name: "Kagi Mail", imap: "mail.kagimail.com", smtp: "mail.kagimail.com", smtpPort: 465, starttls: false, domains: ["kagimail.com"], takes: ["kagimail.com"],
                               page: "https://kagimail.com", how: "Sign in, open Settings, then External Clients. Make an app-specific password with the name Caboose and copy it.")
    static let all = [
        gmail, iCloud,
        Provider(name: "Fastmail", imap: "imap.fastmail.com", smtp: "smtp.fastmail.com", domains: ["fastmail.com", "fastmail.fm"], takes: ["messagingengine.com"],
                 page: "https://app.fastmail.com/settings/security", how: "Open the app passwords under Privacy and Security. Make one for mail with the name Caboose and copy it."),
        Provider(name: "Yahoo", imap: "imap.mail.yahoo.com", smtp: "smtp.mail.yahoo.com", domains: ["yahoo.com", "ymail.com", "rocketmail.com"], takes: ["yahoodns.net"],
                 page: "https://login.yahoo.com/account/security", how: "Sign in and tap App password. Make one with the name Caboose and copy it."),
        kagi,
    ]
    /// Outlook.com and Microsoft 365 take OAuth with PKCE (no app password).
    static let microsoft: Set = ["outlook.com", "hotmail.com", "live.com", "msn.com", "outlook.de", "office365.com"]

    static let unsupported: [UnsupportedService] = [
        // Proton Mail exposes IMAP/SMTP only via Proton Bridge on desktop: https://proton.me/support/operating-systems-supported-bridge
        UnsupportedService(name: "Proton", domains: ["proton.me", "protonmail.com", "protonmail.ch", "pm.me"], takes: ["protonmail.ch", "proton.me"],
                           reason: "Proton lets other apps in only through Proton Bridge on a computer."),
        // Tuta has no IMAP or bridge for third-party mail clients: https://tuta.com/blog/desktop-clients-tutanota
        UnsupportedService(name: "Tuta", domains: ["tuta.com", "tuta.io", "tutanota.com", "tutanota.de", "tutamail.com", "keemail.me"], takes: ["tutanota.de", "tuta.com"],
                           reason: "Tuta lets no other app in."),
        // HEY has no IMAP/SMTP access for third-party clients: https://www.hey.com/faqs/
        UnsupportedService(name: "HEY", domains: ["hey.com"], takes: ["hey.com"],
                           reason: "HEY lets no other app in."),
    ]

    static func domain(_ address: String) -> String { address.lastIndex(of: "@").map { address[address.index(after: $0)...].trimmingCharacters(in: .whitespacesAndNewlines).lowercased() } ?? "" }

    private static func matchesSuffix(_ host: String, _ suffixes: [String]) -> Bool {
        let h = host.lowercased()
        return suffixes.contains { h == $0 || h.hasSuffix(".\($0)") }
    }

    enum Route: Equatable, Sendable { case known(Provider), microsoft, unsupported(UnsupportedService), other(Provider) }

    /// What the address itself says. Nil when that is nothing.
    static func route(_ address: String) -> Route? {
        let d = domain(address)
        guard !d.isEmpty else { return nil }
        if microsoft.contains(d) { return .microsoft }
        if let u = unsupported.first(where: { $0.domains.contains(d) }) { return .unsupported(u) }
        return all.first { $0.domains.contains(d) }.map(Route.known)
    }

    /// What the records and optional HTTPS autoconfig of the domain say. Without them the usual names are a guess.
    static func route(_ domain: String, mail: [String], imap: [MailLookup.Service], smtps: [MailLookup.Service], smtp: [MailLookup.Service], autoconfigXml: String? = nil) -> Route {
        for h in mail {
            if matchesSuffix(h, ["outlook.com"]) { return .microsoft }
            if let u = unsupported.first(where: { matchesSuffix(h, $0.takes) }) { return .unsupported(u) }
            if let p = all.first(where: { matchesSuffix(h, $0.takes) }) { return .known(p) }
        }
        let cfg = autoconfigXml.flatMap(MailLookup.parseAutoconfigXml)
        if let cfg, cfg.imapHost.caseInsensitiveCompare("outlook.office365.com") == .orderedSame {
            return .microsoft
        }
        let srvIn = imap.first
        let srvOut = smtps.first ?? smtp.first
        let inHost = srvIn?.host ?? cfg?.imapHost ?? "imap.\(domain)"
        let inPort = srvIn?.port ?? cfg?.imapPort ?? 993
        let outHost: String
        let outPort: Int
        let outStarttls: Bool
        if let srvOut {
            outHost = srvOut.host
            outPort = srvOut.port
            outStarttls = srvOut.port == 587
        } else if let cfg {
            outHost = cfg.smtpHost
            outPort = cfg.smtpPort
            outStarttls = cfg.smtpStarttls
        } else {
            outHost = "smtp.\(domain)"
            outPort = 465
            outStarttls = false
        }
        return .other(Provider(name: "Other", imap: inHost, smtp: outHost, imapPort: inPort, smtpPort: outPort, starttls: outStarttls))
    }

    static func find(_ address: String) async -> Route {
        if let r = route(address) { return r }
        let d = MailBuilder.host(domain(address))
        async let mail = MailLookup.hosts(d)
        async let imap = MailLookup.services("_imaps._tcp.\(d)")
        async let smtps = MailLookup.services("_submissions._tcp.\(d)")
        async let smtp = MailLookup.services("_submission._tcp.\(d)")
        let (m, i, ss, s) = await (mail, imap, smtps, smtp)
        let pre = route(d, mail: m, imap: i, smtps: ss, smtp: s)
        if case .other = pre, i.isEmpty || (ss.isEmpty && s.isEmpty) {
            let xml = await MailLookup.autoconfig(d)
            return route(d, mail: m, imap: i, smtps: ss, smtp: s, autoconfigXml: xml)
        }
        return pre
    }

    /// The same for every way to write one mailbox: case, and at Gmail also dots, a part after a plus and `googlemail.com`. Only to compare.
    static func key(_ address: String) -> String {
        let a = address.trimmingCharacters(in: .whitespaces).lowercased()
        guard gmail.domains.contains(domain(a)) else { return a }
        return a.prefix { $0 != "@" && $0 != "+" }.filter { $0 != "." } + "@gmail.com"
    }
}

/// The question before the mail password of `address` goes to `hosts`, which only the website or the DNS of its domain named. As with
/// `LoginHosts`, a name below the domain is no exception. The shared cases are in `mail-host-ask.json`.
nonisolated struct MailAsk: Equatable, Sendable {
    let address: String, hosts: [String]
    var title: String { "Send your mail password to \(hosts.joined(separator: " and "))?" }
    var line: String {
        let d = Providers.domain(address)
        return hosts.count == 1 ? "\(d) names this server for its mail. Caboose does not know it, so this may be another company. To read and send mail there, Caboose has to send it the password of \(address)."
            : "\(d) names these servers for its mail. Caboose does not know them, so this may be another company. To read and send mail there, Caboose has to send them the password of \(address)."
    }

    /// The hosts of `p` that the domain named: neither of a provider in the table nor the usual names that Caboose guesses.
    static func named(_ p: Provider, _ domain: String) -> [String] {
        once([p.imap, p.smtp]).filter { h in !h.isEmpty && h != "imap.\(domain)" && h != "smtp.\(domain)" && !Providers.all.contains { $0.imap == h || $0.smtp == h } }
    }
    /// Nil when the password goes to nobody the person did not type or agree to. `use`: the servers it is about to go to.
    static func of(_ address: String, use: [String], named: some Collection<String>, agreed: some Collection<String>) -> MailAsk? {
        let hosts = once(use.map { $0.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() }).filter { named.contains($0) && !agreed.contains($0) }
        return hosts.isEmpty ? nil : MailAsk(address: address.trimmingCharacters(in: .whitespacesAndNewlines), hosts: hosts)
    }
    private static func once(_ all: [String]) -> [String] { all.reduce(into: []) { if !$0.contains($1) { $0.append($1) } } }
}

/// Google's app password as somebody copies it: sixteen letters in groups of four.
nonisolated enum AppPassword {
    static func of(_ text: String) -> String? {
        let t = String(text.map { $0.isWhitespace ? " " : $0 }).trimmingCharacters(in: .whitespaces).lowercased()
        return t.wholeMatch(of: /[a-z]{4}( ?[a-z]{4}){3}/) == nil ? nil : t.replacing(" ", with: "")
    }
}

/// Asks the name server that the iPhone uses anyway, and optionally the domain's HTTPS autoconfig file, where mail lives.
/// No third-party database learns of the address, and the email address is never sent in autoconfig URLs.
nonisolated enum MailLookup {
    struct Service: Equatable, Sendable { let host: String, port: Int }
    struct Autoconfig: Equatable, Sendable { let imapHost: String, imapPort: Int, smtpHost: String, smtpPort: Int, smtpStarttls: Bool }

    private static let maxAutoconfigBytes = 65_536
    private static let httpsSession: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.httpCookieAcceptPolicy = .never
        c.timeoutIntervalForRequest = 4
        c.timeoutIntervalForResource = 4
        return URLSession(configuration: c)
    }()

    private final class HttpsOnlyRedirect: NSObject, URLSessionTaskDelegate {
        let allowLocalHttp: Bool
        init(allowLocalHttp: Bool) { self.allowLocalHttp = allowLocalHttp }
        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
            guard let url = newRequest.url, MailLookup.isAllowed(url, allowLocalHttp: allowLocalHttp) else {
                completionHandler(nil)
                return
            }
            completionHandler(newRequest)
        }
    }

    private static func isAllowed(_ url: URL, allowLocalHttp: Bool) -> Bool {
        let scheme = url.scheme?.lowercased()
        if scheme == "https" { return true }
        if allowLocalHttp && scheme == "http" && (url.host() == "127.0.0.1" || url.host() == "localhost") { return true }
        return false
    }

    /// Fetches Thunderbird-format XML over HTTPS only (citing https://wiki.mozilla.org/Thunderbird:Autoconfiguration:ConfigFileFormat).
    static func autoconfig(_ domain: String, urls: [URL]? = nil, allowLocalHttp: Bool = false, session: URLSession = httpsSession) async -> String? {
        let candidates = urls ?? [
            URL(string: "https://autoconfig.\(domain)/mail/config-v1.1.xml"),
            URL(string: "https://\(domain)/.well-known/autoconfig/mail/config-v1.1.xml"),
        ].compactMap(\.self)
        let delegate = HttpsOnlyRedirect(allowLocalHttp: allowLocalHttp)
        for u in candidates {
            guard isAllowed(u, allowLocalHttp: allowLocalHttp) else { continue }
            var req = URLRequest(url: u)
            req.setValue("application/xml, text/xml", forHTTPHeaderField: "Accept")
            guard let (data, resp) = try? await session.data(for: req, delegate: delegate),
                  let http = resp as? HTTPURLResponse,
                  (200..<300).contains(http.statusCode),
                  let finalUrl = http.url, isAllowed(finalUrl, allowLocalHttp: allowLocalHttp),
                  data.count <= maxAutoconfigBytes else { continue }
            let xml = String(decoding: data, as: UTF8.self)
            if parseAutoconfigXml(xml) != nil { return xml }
        }
        return nil
    }

    /// Extracts encrypted IMAP (SSL) and SMTP (SSL or STARTTLS) from Thunderbird autoconfig XML. Refuses plaintext.
    static func parseAutoconfigXml(_ xml: String) -> Autoconfig? {
        let parser = AutoconfigXmlParser(xml)
        return parser.parse()
    }

    private final class AutoconfigXmlParser: NSObject, XMLParserDelegate {
        private let xml: String
        private var kind: String?
        private var element = ""
        private var text = ""
        private var host = ""
        private var portText = ""
        private var socketType = ""
        private var imap: (host: String, port: Int)?
        private var smtp: (host: String, port: Int, starttls: Bool)?

        init(_ xml: String) { self.xml = xml }

        func parse() -> Autoconfig? {
            let p = XMLParser(data: Data(xml.utf8))
            p.delegate = self
            p.shouldResolveExternalEntities = false
            guard p.parse(), let imap, let smtp else { return nil }
            return Autoconfig(imapHost: imap.host, imapPort: imap.port, smtpHost: smtp.host, smtpPort: smtp.port, smtpStarttls: smtp.starttls)
        }

        func parser(_ parser: XMLParser, didStartElement elementName: String, namespaceURI: String?, qualifiedName qName: String?, attributes: [String: String]) {
            element = elementName
            text = ""
            if elementName == "incomingServer" || elementName == "outgoingServer" {
                kind = attributes["type"]?.lowercased()
                host = ""; portText = ""; socketType = ""
            }
        }

        func parser(_ parser: XMLParser, foundCharacters string: String) { text += string }

        func parser(_ parser: XMLParser, didEndElement elementName: String, namespaceURI: String?, qualifiedName qName: String?) {
            let val = text.trimmingCharacters(in: .whitespacesAndNewlines)
            if kind != nil {
                switch elementName {
                case "hostname": host = val.lowercased()
                case "port": portText = val
                case "socketType": socketType = val.uppercased()
                case "incomingServer":
                    if kind == "imap", imap == nil, socketType == "SSL",
                       let port = Int(portText), (1...65_535).contains(port), MailLookup.validHost(host) {
                        imap = (host, port)
                    }
                    kind = nil
                case "outgoingServer":
                    if kind == "smtp", smtp == nil, socketType == "SSL" || socketType == "STARTTLS",
                       let port = Int(portText), (1...65_535).contains(port), MailLookup.validHost(host) {
                        smtp = (host, port, socketType == "STARTTLS")
                    }
                    kind = nil
                default: break
                }
            }
            element = ""
            text = ""
        }
    }

    private static let hostPattern = Finder("^[a-z0-9.-]{1,253}$")
    fileprivate static func validHost(_ h: String) -> Bool {
        !h.isEmpty && !h.hasPrefix(".") && !h.hasSuffix(".") && !h.contains("..") && hostPattern.hit(h)
    }

    static func hosts(_ domain: String) async -> [String] { await records(domain, kDNSServiceType_MX).compactMap { r in r.count > 2 ? (Int(r[0]) << 8 | Int(r[1]), name(r.dropFirst(2))) : nil }.sorted { $0.0 < $1.0 }.map(\.1) }
    /// A host of "." says that there is no such service.
    static func services(_ name: String) async -> [Service] {
        await records(name, kDNSServiceType_SRV).compactMap { r in r.count > 6 ? (Int(r[0]) << 8 | Int(r[1]), Service(host: Self.name(r.dropFirst(6)), port: Int(r[4]) << 8 | Int(r[5]))) : nil }
            .sorted { $0.0 < $1.0 }.map(\.1).filter { !$0.host.isEmpty }
    }
    /// Where a domain says its calendars are (RFC 6764, `_caldavs`), as an https address. Blank when it says nothing.
    static func calendarServer(_ domain: String) async -> String {
        guard let s = await services("_caldavs._tcp.\(domain)").first(where: { validHost($0.host) }) else { return "" }
        return "https://\(s.host)" + (s.port == 443 ? "" : ":\(s.port)")
    }
    /// The parts of a name, each after its length.
    static func name(_ d: some Collection<UInt8>) -> String {
        var rest = Array(d), parts: [String] = []
        while let n = rest.first.map(Int.init), n > 0, rest.count > n { parts.append(String(decoding: rest[1...n], as: UTF8.self)); rest.removeFirst(n + 1) }
        return parts.joined(separator: ".").lowercased()
    }

    /// One question. It is touched only on `queue`.
    private final class Asked: @unchecked Sendable {
        let queue = DispatchQueue(label: "mail-names")
        var found: [[UInt8]] = [], done: CheckedContinuation<[[UInt8]], Never>?, ref: DNSServiceRef?
        func end() {
            done?.resume(returning: found); done = nil
            if let ref { DNSServiceRefDeallocate(ref) }
            ref = nil
        }
    }
    private static func records(_ name: String, _ type: Int) async -> [[UInt8]] {
        let asked = Asked()
        return await withCheckedContinuation { done in
            asked.queue.async {
                asked.done = done
                // The timer below keeps `asked` alive for longer than an answer can take.
                let said = DNSServiceQueryRecord(&asked.ref, DNSServiceFlags(kDNSServiceFlagsReturnIntermediates), 0, name, UInt16(type), UInt16(kDNSServiceClass_IN), { _, flags, _, error, _, _, _, length, data, _, context in
                    guard let context else { return }
                    let asked = Unmanaged<Asked>.fromOpaque(context).takeUnretainedValue()
                    if error == kDNSServiceErr_NoError, let data { asked.found.append(Array(UnsafeRawBufferPointer(start: data, count: Int(length)))) }
                    if flags & UInt32(kDNSServiceFlagsMoreComing) == 0 { asked.end() }
                }, Unmanaged.passUnretained(asked).toOpaque())
                guard said == kDNSServiceErr_NoError, let ref = asked.ref else { return asked.end() }
                DNSServiceSetDispatchQueue(ref, asked.queue)
                asked.queue.asyncAfter(deadline: .now() + 4) { asked.end() }
            }
        }
    }
}
