import dnssd
import Foundation

/// Where the mail of one service is, and what it calls itself.
nonisolated struct Provider: Equatable, Sendable {
    let name: String, imap: String, smtp: String
    var smtpPort = 465
    var domains: Set<String> = []
    /// The end of the names of the servers that take the mail for an address of one's own at this service.
    var takes = ""
    /// Where an app password is made, and what to tap there.
    var page = "", how = ""
}

nonisolated enum Providers {
    static let gmail = Provider(name: "Gmail", imap: "imap.gmail.com", smtp: "smtp.gmail.com", domains: ["gmail.com", "googlemail.com"], takes: "google.com")
    static let iCloud = Provider(name: "iCloud", imap: "imap.mail.me.com", smtp: "smtp.mail.me.com", smtpPort: 587, domains: ["icloud.com", "me.com", "mac.com"], takes: "icloud.com",
                                 page: "https://account.apple.com", how: "Sign in, tap Sign-In and Security, then App-Specific Passwords. Make one with the name Caboose and copy it.")
    static let all = [
        gmail, iCloud,
        Provider(name: "Fastmail", imap: "imap.fastmail.com", smtp: "smtp.fastmail.com", domains: ["fastmail.com", "fastmail.fm"], takes: "messagingengine.com",
                 page: "https://app.fastmail.com/settings/security", how: "Open the app passwords under Privacy and Security. Make one for mail with the name Caboose and copy it."),
        Provider(name: "Yahoo", imap: "imap.mail.yahoo.com", smtp: "smtp.mail.yahoo.com", domains: ["yahoo.com", "ymail.com", "rocketmail.com"], takes: "yahoodns.net",
                 page: "https://login.yahoo.com/account/security", how: "Sign in and tap App password. Make one with the name Caboose and copy it."),
    ]
    /// These take no app password, and Caboose on iPhone has no sign-in with Microsoft.
    private static let microsoft: Set = ["outlook.com", "hotmail.com", "live.com", "msn.com", "outlook.de", "office365.com"]

    static func domain(_ address: String) -> String { address.lastIndex(of: "@").map { address[address.index(after: $0)...].lowercased() } ?? "" }

    enum Route: Equatable, Sendable { case known(Provider), microsoft, other(Provider) }
    /// What the address itself says. Nil when that is nothing.
    static func route(_ address: String) -> Route? {
        let d = domain(address)
        return microsoft.contains(d) ? .microsoft : all.first { $0.domains.contains(d) }.map(Route.known)
    }
    /// What the records of the domain say: who takes its mail, and where it says that its servers are. Without them the usual names are a guess.
    static func route(_ domain: String, mail: [String], imap: [MailLookup.Service], smtps: [MailLookup.Service], smtp: [MailLookup.Service]) -> Route {
        for h in mail {
            if h == "outlook.com" || h.hasSuffix(".outlook.com") { return .microsoft }
            if let p = all.first(where: { h == $0.takes || h.hasSuffix(".\($0.takes)") }) { return .known(p) }
        }
        let out = smtps.first ?? smtp.first
        return .other(Provider(name: "Other", imap: imap.first?.host ?? "imap.\(domain)", smtp: out?.host ?? "smtp.\(domain)", smtpPort: out?.port ?? 465))
    }
    static func find(_ address: String) async -> Route {
        if let r = route(address) { return r }
        let d = domain(address)
        async let mail = MailLookup.hosts(d), imap = MailLookup.services("_imaps._tcp.\(d)"), smtps = MailLookup.services("_submissions._tcp.\(d)"), smtp = MailLookup.services("_submission._tcp.\(d)")
        return await route(d, mail: mail, imap: imap, smtps: smtps, smtp: smtp)
    }

    /// The same for every way to write one mailbox: case, and at Gmail also dots, a part after a plus and `googlemail.com`. Only to compare.
    static func key(_ address: String) -> String {
        let a = address.trimmingCharacters(in: .whitespaces).lowercased()
        guard gmail.domains.contains(domain(a)) else { return a }
        return a.prefix { $0 != "@" && $0 != "+" }.filter { $0 != "." } + "@gmail.com"
    }
}

/// Google's app password as somebody copies it: sixteen letters in groups of four.
nonisolated enum AppPassword {
    static func of(_ text: String) -> String? {
        let t = String(text.map { $0.isWhitespace ? " " : $0 }).trimmingCharacters(in: .whitespaces).lowercased()
        return t.wholeMatch(of: /[a-z]{4}( ?[a-z]{4}){3}/) == nil ? nil : t.replacing(" ", with: "")
    }
}

/// Asks the name server that the iPhone uses anyway where the mail of a domain is. No other service learns of the address.
nonisolated enum MailLookup {
    struct Service: Equatable, Sendable { let host: String, port: Int }

    static func hosts(_ domain: String) async -> [String] { await records(domain, kDNSServiceType_MX).compactMap { r in r.count > 2 ? (Int(r[0]) << 8 | Int(r[1]), name(r.dropFirst(2))) : nil }.sorted { $0.0 < $1.0 }.map(\.1) }
    /// A host of "." says that there is no such service.
    static func services(_ name: String) async -> [Service] {
        await records(name, kDNSServiceType_SRV).compactMap { r in r.count > 6 ? (Int(r[0]) << 8 | Int(r[1]), Service(host: Self.name(r.dropFirst(6)), port: Int(r[4]) << 8 | Int(r[5]))) : nil }
            .sorted { $0.0 < $1.0 }.map(\.1).filter { !$0.host.isEmpty }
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
