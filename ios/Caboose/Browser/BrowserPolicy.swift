import Foundation

/// What an element does to the world when it is clicked. Anything here asks unless the user trusted the site.
nonisolated enum Act: String, CaseIterable, Sendable {
    case delete, buy, send, post, submit, unsure

    var tag: String {
        switch self {
        case .delete: "DELETE"
        case .buy: "BUY"
        case .send: "SEND"
        case .post: "POST"
        case .submit: "SUBMIT A FORM"
        case .unsure: "UNCLEAR CONTROL"
        }
    }
    var verb: String {
        switch self {
        case .delete: "Delete"
        case .buy: "Buy"
        case .send: "Send"
        case .post: "Post"
        case .submit: "Submit a form"
        case .unsure: "Press an unclear button"
        }
    }
    var consequence: String {
        switch self {
        case .delete: "This cannot be undone."
        case .buy: "This will place the order or take a payment."
        case .send: "This will send a message."
        case .post: "This will publish what you see on the page."
        case .submit: "This sends the form values to the site."
        case .unsure: "Caboose cannot tell what this does."
        }
    }
}

/// One non-hidden input or selection in a form, used only to explain an approval in plain words.
nonisolated struct FormField: Equatable, Sendable {
    var label: String
    var value: String
    var type = ""
    var name = ""
    var ac = ""
    var secret = false
}

/// One element of the page the agent may act on. `secret` marks a password or code field, `kind` says which where that is known.
nonisolated struct El: Equatable, Sendable {
    var i: Int
    var tag: String
    var type = ""
    var text = ""
    var name = ""
    var href = ""
    var form = false
    var formText = ""
    var secret = false
    var kind: PageSecret?
    var fields: [FormField] = []
}

nonisolated enum PageSecret: String, Sendable { case password, code, card }

/// A visible frame of the page. Its content belongs to another site, so only its title, name and address are known.
nonisolated struct PageFrame: Equatable, Sendable {
    var title = "", name = "", src = ""
}

/// Moments that are the user's to act on, in the app's own words.
nonisolated enum YourTurn: String, Sendable {
    case captcha, signIn, code, payment

    var title: String {
        switch self {
        case .captcha: "YOUR TURN: CAPTCHA"
        case .signIn: "YOUR TURN: SIGN IN"
        case .code: "YOUR TURN: CODE"
        case .payment: "YOUR TURN: PAYMENT"
        }
    }
    private var words: String {
        switch self {
        case .captcha: "This {place} wants to check you are a person. Solve it, then {back}."
        case .signIn: "Sign in yourself. Caboose will not see your password."
        case .code: "Enter the code, then {back}."
        case .payment: "Caboose does not enter card details. Enter them yourself."
        }
    }
    func copy(_ place: String, _ back: String) -> String {
        words.replacingOccurrences(of: "{place}", with: place).replacingOccurrences(of: "{back}", with: back)
    }
}

nonisolated enum Mode: String, Sendable {
    case idle, running, queued, waiting, yours, stopped

    var tag: String {
        switch self {
        case .idle: "READY"
        case .running: "WORKING"
        case .queued: "WAITS ITS TURN"
        case .waiting: "NEEDS OK"
        case .yours: "YOUR TURN"
        case .stopped: "STOPPED"
        }
    }
    var active: Bool { self != .idle && self != .stopped }
    var needsYou: Bool { self == .waiting || self == .yours }
}

nonisolated struct TraceStep: Equatable, Sendable {
    var verb: String, target: String, state: String
}

/// The card the app draws from the real call. `act` is nil when it is about opening a site.
nonisolated struct BrowserApproval: Equatable, Sendable, Identifiable {
    let id = UUID()
    var title: String, host: String, lines: [String], consequence: String, act: Act?, always: Bool
    var head: String { lines.first ?? "" }
    var rest: [String] { act != nil ? Array(lines.dropFirst()) : lines.filter { $0 != head } }
    func summary() -> String { ([head] + rest + [consequence]).joined(separator: "\n") }
}

nonisolated enum BrowserPolicy {
    private static let delete = Pattern("(?i)\\b(delete|erase|remove|deactivate|close (my )?account|cancel (my )?(subscription|order|account)|unsubscribe)\\b")
    private static let buy = Pattern("(?i)\\b(buy|purchase|pay|place (your |my |the )?order|order now|checkout|check out|complete (your |my )?order)\\b")
    private static let send = Pattern("(?i)\\b(send|email|invite|reply|message)\\b")
    private static let post = Pattern("(?i)\\b(post|publish|tweet|share|comment)\\b")
    private static let submit = Pattern("(?i)\\b(submit|confirm|save|apply|register|sign ?up|sign ?in|log ?in|continue|next|finish|done|agree|accept)\\b")
    private static let search = Pattern("(?i)\\b(search|find|go|look ?up|filter)\\b")
    private static let password = Pattern("(?i)password")

    /// The word list: the last fallback of `ControlJudge`, when no model answers.
    /// Null when a click only reads or navigates. A button inside a form always counts as a submit unless it is a search.
    static func classify(_ e: El) -> Act? {
        let label = [e.text, e.name].joined(separator: " ")
        if delete.matches(label) { return .delete }
        if buy.matches(label) { return .buy }
        if send.matches(label), e.tag != "a" { return .send }
        if post.matches(label), e.tag != "a" { return .post }
        if e.tag == "a" { return nil }
        if ["input", "textarea", "select"].contains(e.tag), !["submit", "button", "image"].contains(e.type) { return nil }
        if search.matches(label), !submit.matches(label), !password.matches(e.formText) { return nil }
        if e.type == "submit" || submit.matches(label) { return .submit }
        if e.form && e.tag == "button" { return .submit }
        return nil
    }

    /// Passwords, codes and card fields are not typed by the agent.
    static func mayType(_ e: El) -> Bool {
        !e.secret && ["input", "textarea", "select", "div", "span"].contains(e.tag)
            && !["password", "submit", "button", "checkbox", "radio", "file", "hidden"].contains(e.type)
    }

    /// A one-time code from the user's mail may go into a field the page marks as a code field, never into a password field.
    static func mayTypeCode(_ e: El) -> Bool {
        let banned = Pattern("(?i)(password|pwd|card|cvv|cvc)")
        return e.type != "password" && !banned.matches(e.name) && ["input", "textarea"].contains(e.tag)
            && !["submit", "button", "checkbox", "radio", "file", "hidden"].contains(e.type)
    }

    /// Values that change between the approval card and the tap cancel the approval.
    static func fingerprint(_ e: El) -> String {
        [e.tag, e.type, e.text, e.name, e.href, String(e.form), e.formText].joined(separator: "\u{1}")
    }
}

/// Sites the agent may drive. An entry covers the host and its subdomains.
nonisolated enum SiteList {
    static func host(_ raw: String) -> String? {
        let t = raw.trimmingCharacters(in: .whitespaces).lowercased()
        if t.isEmpty { return nil }
        let full = t.contains("://") ? t : "https://\(t)"
        guard let c = URLComponents(string: full), ["http", "https"].contains(c.scheme?.lowercased()), let raw = c.host else { return nil }
        let host = raw.lowercased().trimmingCharacters(in: CharacterSet(charactersIn: "."))
        return host.isEmpty || !host.contains(".") ? nil : host
    }

    static func allows(_ entries: Set<String>, _ host: String) -> Bool {
        let h = host.lowercased().trimmingCharacters(in: CharacterSet(charactersIn: "."))
        return entries.contains { e in h == e || h.hasSuffix(".\(e)") }
    }
}

/// Address rules: only http and https pages. Private, LAN and tailnet addresses are allowed; the site list is the gate.
nonisolated enum BrowserUrl {
    static func check(_ raw: String) throws -> URL {
        let t = raw.trimmingCharacters(in: .whitespaces)
        guard let c = URLComponents(string: t), let scheme = c.scheme?.lowercased(), ["http", "https"].contains(scheme),
              let host = c.host, !host.isEmpty, let url = c.url else {
            throw ToolFault("Only http and https web addresses can be opened.")
        }
        return url
    }
}

/// What kind of secret a field holds, judged by what the field is called.
nonisolated enum PageSecrets {
    private static let code = Pattern("(?i)(passcode|\\botp\\b|one.?time|verification|\\b2fa\\b|two.?factor|security code|auth(entication)? code|\\bpin( ?code)?\\b|sms code|\\b\\d.?digit code)")
    private static let card = Pattern("(?i)(\\bcvv\\b|\\bcvc\\b|card.?(num|no\\b)|credit card|debit card|\\biban\\b)")
    private static let date = Pattern("(?i)(expir(y|ation) date|\\bmm ?/ ?yy)")
    private static let pass = Pattern("(?i)(passw|pass ?phrase|\\bpwd\\b)")

    /// An id or a field name as words: `cardNumber` and `card_number` read the same.
    static func words(_ id: String) -> String {
        let tail = id.components(separatedBy: "/").last ?? id
        let spaced = tail.replacingOccurrences(of: "([a-z])([A-Z])", with: "$1 $2", options: .regularExpression)
        return spaced.replacingOccurrences(of: "[^A-Za-z0-9]+", with: " ", options: .regularExpression)
            .trimmingCharacters(in: .whitespaces)
    }

    static func of(_ name: String, password: Bool, dates: Bool = true) -> PageSecret? {
        if isCard(name) || (dates && date.matches(name)) { return .card }
        if code.matches(name) { return .code }
        if password || pass.matches(name) { return .password }
        return nil
    }
    static func isCard(_ name: String) -> Bool { card.matches(name) }
}

/// Finds the moments on a web page. It goes by markup: field types, names and the frames captcha and card services use, never by the prose.
nonisolated enum PageTurns {
    private static let notTyped: Set<String> = ["submit", "button", "image", "reset", "checkbox", "radio", "file", "hidden", "range", "color", "search", "email"]
    private static let cardFrame = Pattern("(?i)((card|payment)[a-z ]*input|hosted field (number|cvv))")
    private static let captchaHosts = ["hcaptcha.com", "challenges.cloudflare.com", "arkoselabs.com", "funcaptcha.com", "captcha-delivery.com"]

    static func secret(_ tag: String, _ type: String, _ name: String, _ words: String, _ auto: String) -> PageSecret? {
        if !["input", "textarea"].contains(tag) || notTyped.contains(type) { return nil }
        let a = auto.lowercased().split(separator: " ").map(String.init)
        if a.contains("postal-code") { return nil }
        if a.contains("cc-number") || a.contains("cc-csc") || a.contains { $0.hasPrefix("cc-exp") } { return .card }
        if a.contains("one-time-code") { return .code }
        return PageSecrets.of(words + " " + PageSecrets.words(name), password: type == "password", dates: false)
    }

    static func isCaptcha(_ f: PageFrame) -> Bool {
        guard let c = URLComponents(string: f.src), let raw = c.host?.lowercased() else { return false }
        let host = raw.hasPrefix("www.") ? String(raw.dropFirst(4)) : raw
        let ours = captchaHosts.contains { host == $0 || host.hasSuffix("." + $0) } || (["google.com", "recaptcha.net"].contains(host) && c.path.hasPrefix("/recaptcha/"))
        let puzzle = c.path.contains("/bframe") || f.src.contains("frame=challenge")
        return ours && (puzzle || !f.src.contains("size=invisible"))
    }

    static func isCard(_ f: PageFrame) -> Bool {
        let words = f.title + " " + PageSecrets.words(f.name)
        return PageSecrets.isCard(words) || cardFrame.matches(words)
    }

    /// Fields come before a captcha: a sign-in form often has both, and the user does them in one go.
    static func of(_ els: [El], _ frames: [PageFrame], captcha: Bool) -> YourTurn? {
        if els.contains(where: { $0.kind == .card }) || frames.contains(where: isCard) { return .payment }
        if els.contains(where: { $0.kind == .code }) { return .code }
        if els.contains(where: { $0.kind == .password }) { return .signIn }
        if captcha { return .captcha }
        return nil
    }
}

/// What to do about a page. Mail: the code may be in the user's mail, so the agent gets one chance to use that first.
nonisolated enum Meet { case go, mail, stop }

/// Remembers which moment the user already handed back from, so a page that still shows it does not ask in a loop.
final class HandOver {
    private var handled: (YourTurn, String)?
    private var mailed: String?

    func reset() { handled = nil; mailed = nil }
    func done(_ t: YourTurn, _ host: String) { handled = (t, host) }

    func meet(_ t: YourTurn?, host: String, mail: Bool) -> Meet {
        guard let t else { reset(); return .go }
        if let handled, handled.0 == t, handled.1 == host { return .go }
        if t == .code && mail && mailed != host { mailed = host; return .mail }
        return .stop
    }

    static let mail = "The page asks for a one-time code. If it was sent by e-mail, get it with email_verification_code. Otherwise call browser_read and the user will be asked to enter it.\n"
    static func after(_ t: YourTurn) -> String {
        "The page needed the user (\(t.title.components(separatedBy: ": ").last!.lowercased())). They tapped Continue. This is the page now.\n"
    }
    static func still(_ t: YourTurn) -> String {
        "The page still shows something only the user can do (\(t.title.components(separatedBy: ": ").last!.lowercased())). Work around it, or tell them what is left to do.\n"
    }
    static let kept = "The user took the page over and has not handed it back. Tell them what is left to do, and stop."
    static func waiting(_ t: YourTurn) -> String {
        "The user has not done their part yet (\(t.title.components(separatedBy: ": ").last!.lowercased())). Tell them what is left to do, and stop."
    }
}
