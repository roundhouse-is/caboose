import Foundation

/// Where the login of one mailbox may go: to its mail provider, and to the places the person `agreed` to. `mail` is the host of the mail
/// server, which has the login already. Without both nothing gets it. The shared cases are in `calendar-login.json`.
nonisolated struct LoginHosts: Equatable, Sendable {
    var mail = "", agreed: Set<String> = []

    /// The mail servers of `Providers` whose calendars are at another name of the same company.
    private static let providers = [
        "imap.mail.me.com": "icloud.com", "imap.fastmail.com": "fastmail.com",
        "imap.mail.yahoo.com": "yahoo.com", "mail.kagimail.com": "kagimail.com",
    ]

    /// The one question before each request with a login: may this address get it? In doubt it may not.
    /// Outside the table only the mail server's own name counts: some hosters rent out names below their mail domain, and no list knows
    /// them all.
    func may(_ url: URL) -> Bool {
        guard let host = Self.host(url) else { return false }
        #if DEBUG
        // The stand-in servers of tests. A released app has no such exception.
        if ["127.0.0.1", "localhost"].contains(host) { return true }
        #endif
        guard Self.secure(url) else { return false }
        if agreed.contains(Self.place(url)) { return true }
        // Another port can be another service of someone else.
        guard (url.port ?? 443) == 443, let own = URL(string: "https://\(mail.trimmingCharacters(in: .whitespaces))/").flatMap(Self.host) else { return false }
        return host == own || Self.providers[own].map { Self.under(host, $0) } == true
    }

    static func secure(_ url: URL) -> Bool { url.scheme?.lowercased() == "https" }
    private static func host(_ url: URL) -> String? { url.host(percentEncoded: true).flatMap { $0.isEmpty ? nil : $0.lowercased() } }
    private static func under(_ host: String, _ domain: String) -> Bool { host == domain || host.hasSuffix("." + domain) }

    /// What the person is asked about and agrees to: the host, with its port when that is not the usual one.
    static func place(_ url: URL) -> String { (host(url) ?? "") + ((url.port ?? 443) == 443 ? "" : ":\(url.port!)") }
    static func place(_ url: String) -> String { URL(string: url).map(place) ?? "" }

    /// Google opens calendars only to its own sign-in, never to an app password: https://developers.google.com/workspace/calendar/caldav/v2/guide
    static func google(_ mail: String) -> Bool {
        let h = mail.trimmingCharacters(in: .whitespaces).lowercased()
        return ["gmail.com", "googlemail.com", "google.com"].contains { under(h, $0) }
    }
}

/// The question whether the login of a mailbox may go to `place`. `names` are calendars that were read there before, never what a server
/// says that nobody agreed to.
nonisolated struct CalendarAsk: Equatable, Sendable {
    let place: String, address: String, mail: String
    var names: [String] = []
    /// The marks show where the words of the server end, so it cannot close them itself.
    private var few: String { names.prefix(3).map { "\"\($0.replacing("\"", with: "'"))\"" }.joined(separator: ", ") + (names.count > 3 ? " and \(names.count - 3) more" : "") }
    var title: String { "Send your mail password to \(place)?" }
    var line: String {
        (names.isEmpty ? "A calendar server answered there. " : "Your calendars are there: \(few). ")
            + "Your mail is at \(mail), so this may be another company. To read calendars there, Caboose has to send it the password of \(address)."
            + (names.isEmpty ? "" : " If you say no, they leave this list. Nothing is deleted there.")
    }
}
