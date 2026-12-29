import Foundation

/// The websites that the person signed in to at the computer. It knows when that was and when a page asked for a password, and not whether a website
/// still knows them, so no word says that. The Android app says the same, held by `computer/websites.json`.
nonisolated enum ComputerWebsites {
    static let title = "Websites"
    static let none = "No websites yet"
    static let noneHow = "Sign in to a website at the computer, and Caboose can look there as you."
    static let add = "Add websites at the computer."
    /// The label of the app there, word for word.
    private static let way = "open Caboose there, then this phone, then Add a website."
    static let addHow = "Open Caboose there, then this phone, then Add a website."
    static let againHow = "\(addHow) Signing in again works the same way."

    struct Line: Equatable, Sendable { let host: String, signedIn: String, asks: String }

    /// The row on the page of the computer.
    static func row(_ sites: [ComputerSignIn]) -> String {
        let asked = sites.count { $0.asksAgain != nil }
        if sites.isEmpty { return "None yet" }
        if asked == 0 { return "\(sites.count)" }
        return sites.count == 1 ? "1, it asked for a password" : "\(sites.count), \(asked == 1 ? "one" : "\(asked)") asked for a password"
    }

    /// Those that asked for a password are first.
    static func lines(_ sites: [ComputerSignIn], now: Int, zone: TimeZone = .current) -> [Line] {
        sites.sorted { ($0.asksAgain ?? 0, $0.signedIn) > ($1.asksAgain ?? 0, $1.signedIn) }.map { s in
            Line(host: s.host, signedIn: "You signed in there \(day(Int(s.signedIn), now: now, zone: zone))." + (s.onlyLooking == true ? " Caboose only looks there." : ""),
                 asks: s.asksAgain.map { "It asked for a password \(day(Int($0), now: now, zone: zone)). If Caboose does not get in there, sign in again at the computer." } ?? "")
        }
    }

    private static func browsers(_ system: ComputerSystem?) -> String { "Chrome, Edge, Brave\(system == .linux ? ", Chromium or Firefox" : " or Chromium")" }
    static func noneAt(_ name: String) -> String { "\(name) has no browser that Caboose can use." }
    /// Firefox works only on Linux.
    static func worksWith(_ system: ComputerSystem?) -> String { "It works with \(browsers(system))." }
    /// The same on the page of the websites.
    static func opensWith(_ system: ComputerSystem?) -> String { "Caboose opens websites there with \(browsers(system))." }

    private static let unread = "Nothing of the page has been read, so you do not know what it says. "
    /// For the model, where the computer called `name` has no browser that works. The fact comes first: asked to say that it read the page on the phone, a model said so without a look.
    /// `tried`: this phone looked at the page too and it did not come, so web_fetch is no way for it. `signedIn`: the person signed in to the website
    /// at the computer, so web_fetch brings only its public page.
    static func noBrowser(card: Bool, at name: String, tried: Bool = false, signedIn: Bool = false) -> String {
        unread + (signedIn
            ? "The user signed in to this website, or the one it belongs to, at the computer, and what they have there shows only after that sign-in. web_fetch reads only the public page: use it only for a question about something public, and never answer from it about the user's own things. For their own things, say in one short sentence that the user has to install one of these browsers" + install(card: card, at: name)
            : tried
            ? "This phone tried to read it too and could not, so do not call web_fetch for it. Say in one short sentence that the user has to install one of these browsers" + install(card: card, at: name)
            : "Do not answer yet. Unless the page needs a sign-in, your next step is to call web_fetch with its address, and only what that brings is what the page says. " +
                "If it needs a sign-in, or web_fetch brings nothing, say in one short sentence that the user has to install one of these browsers" + install(card: card, at: name))
    }
    private static func install(card: Bool, at name: String) -> String { card ? ". A card under your answer has a button that shows the links at \(name)." : " at \(name), and can then ask again." }

    /// The first line of a page that the phone read in place of the computer `at`, where no browser works. `by` is what read it for the phone, empty when it did itself.
    static func readHere(at: String, by: String) -> String { by.isEmpty ? "Read on this phone, not at \(at), not signed in." : "Read through \(by), not on this phone and not at \(at), not signed in." }

    /// For the model, with that page: what reading cannot do, and what to say then.
    static func readOnly(card: Bool, at name: String, system: ComputerSystem?) -> String {
        "\(noneAt(name)) \(worksWith(system)) Only the words of the page came, so nothing can be pressed, filled in or signed in to. " +
            "What shows only after a sign-in is not in this text, so it does not answer a question about the user's own things there. If the user wants any of that, say in one short sentence that the user has to install one of these browsers" + install(card: card, at: name)
    }

    /// Whether a page still has the password that the person typed (`typed`) on the page at `before`: only while it is the same address and the page
    /// still has a password field. A page that moved by itself has none of it, and a model told otherwise presses or fills in again for nothing.
    static func stillFilled(_ typed: Bool, before: String?, now: String, password: Bool) -> Bool { typed && before == now && password }

    /// For the model, after the person typed the password on the phone: it is in the field, and only a press sends it.
    static let filled = "The password is filled in and not sent yet. If the page has another empty field, such as a user name, a code or a second password, fill that in first. Then press the button that signs in, with computer_act, and look at the page after it. Do not ask for the same password again."

    /// For the eye: a name stays whole on its line, and goes on to the next one whole. Only a name longer than a line breaks. A hyphen is no place for a break.
    static func whole(_ text: String) -> String { text.replacingOccurrences(of: "-", with: "-\u{2060}") }

    /// Words for the eye, and how large they are, as a part of their size.
    struct Fit: Equatable { let text: String, scale: CGFloat }
    /// Where this size is enough for a name to stay on one line, it does not break.
    static let near: CGFloat = 0.8
    /// Large text gets no smaller than this for a name.
    static let least: CGFloat = 0.5
    /// Words with the name of a website, on lines as wide as `room`. A name that is a little wider gets all of them smaller, and one that is much wider
    /// breaks after a dot. Where a part of it is wider still, all gets smaller until that part fits. Only a part that is too wide at `least` breaks
    /// inside. `width` measures words in full size.
    static func fitted(_ text: String, room: CGFloat, width: (String) -> CGFloat) -> Fit {
        let words = text.split(separator: " ", omittingEmptySubsequences: false).map(String.init)
        let names = Set(words.filter { $0.trimmingCharacters(in: ["."]).contains(".") })
        // A little less than the room, as a smaller size is rounded.
        func scale(_ wide: CGFloat) -> CGFloat { room <= 0 || wide <= room ? 1 : room / wide * 0.98 }
        let one = scale(names.map(width).max() ?? 0), breaks = one < near
        let shown = words.map { !names.contains($0) ? $0 : breaks && width($0) > room ? parts($0).map(whole).joined(separator: "\u{200B}") : whole($0) }.joined(separator: " ")
        return Fit(text: shown, scale: breaks ? max(least, scale(names.filter { width($0) > room }.flatMap(parts).map(width).max() ?? 0)) : one)
    }
    private static func parts(_ name: String) -> [String] {
        name.reduce(into: [""]) { all, c in all[all.count - 1].append(c); if c == "." { all.append("") } }.filter { !$0.isEmpty }
    }

    /// As in "You signed in there on Monday".
    static func day(_ at: Int, now: Int, zone: TimeZone = .current) -> String {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = zone
        let then = Date(timeIntervalSince1970: Double(at)), today = Date(timeIntervalSince1970: Double(now)), f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = zone
        let days = calendar.dateComponents([.day], from: calendar.startOfDay(for: then), to: calendar.startOfDay(for: today)).day ?? 0
        if days <= 0 { return "today" }
        if days == 1 { return "yesterday" }
        f.dateFormat = days < 7 ? "EEEE" : calendar.component(.year, from: then) == calendar.component(.year, from: today) ? "d MMMM" : "d MMMM yyyy"
        return "on \(f.string(from: then))"
    }

    /// The sign-in that a page belongs to: its own website, or the one above it.
    static func at(_ address: String, _ sites: [ComputerSignIn]?) -> ComputerSignIn? { sites?.filter { isAt(address, $0.host) }.max { $0.host.count < $1.host.count } }
    static func isAt(_ address: String, _ website: String) -> Bool {
        let host = JobWords.website(address).lowercased(), site = (website.hasPrefix("www.") ? String(website.dropFirst(4)) : website).lowercased()
        return host == site || host.hasSuffix(".\(site)")
    }

    /// What the person can do about a password on a page.
    enum May: String, Sendable {
        case type
        /// The card with Try again is under the answer.
        case card
        /// Nobody sees a card: only the words.
        case words
    }
    /// For the model, with the page that asks.
    static func told(_ may: May, signedIn: Int, at name: String, now: Int, zone: TimeZone = .current) -> String {
        let then = switch may {
        case .type: "Ask for it with computer_act and do=secret, and for a user name in the chat."
        case .card: "Caboose cannot type it there. A card under your answer says how to sign in again and has a button to try again. Say in one short sentence that you could not see it. Do not ask for the password."
        case .words: "Caboose cannot type it there. Say in one short sentence that the user has to sign in again at \(name): \(way) Do not ask for the password."
        }
        return "The user signed in there \(day(signedIn, now: now, zone: zone)), and now the page asks for a password. \(then)"
    }

    /// What the card with Try again shows. `ready`: the person signed in again since.
    /// `show`: the button that shows the links to browsers at the computer.
    struct Face: Equatable, Sendable { let title: String, lines: [String], again: Bool; var ready = false, show = "" }
    static func face(_ note: SignInNote, _ sites: [ComputerSignIn]?, connected: Bool, now: Int, zone: TimeZone = .current) -> Face {
        let asks = "\(note.website) asks for a password."
        if !connected { return Face(title: asks, lines: [ComputerWords.notConnected(note.name)], again: false) }
        if sites?.contains(where: { $0.host == note.website && $0.signedIn > note.signedIn }) == true {
            return Face(title: "You signed in to \(note.website) again.", lines: ["Caboose has not looked again yet."], again: true, ready: true)
        }
        return Face(title: asks, lines: ["You signed in there \(day(note.signedIn, now: now, zone: zone)). Sign in again at \(ComputerWords.name(note.name)): \(way)"], again: true)
    }

    /// The same card where no browser works there. `said` is what came of the last tap, nil before one.
    static func browserFace(_ note: SignInNote, _ said: BrowserLinks.Said?, connected: Bool) -> Face {
        let at = ComputerWords.name(note.name), works = worksWith(note.noBrowser), none = noneAt(at), show = "Show it on \(at)"
        if !connected { return Face(title: none, lines: [ComputerWords.notConnected(note.name)], again: false) }
        return switch said {
        case nil, .asking: Face(title: none, lines: [works], again: false, show: show)
        case .shown: Face(title: "\(at) shows the links now.", lines: ["Install \(browsers(note.noBrowser)) there."], again: true)
        case .there: Face(title: "A browser is there now.", lines: ["Caboose has not looked again yet."], again: true, ready: true)
        case .not(let words, let again): Face(title: none, lines: [works, words], again: false, show: again ? show : "")
        }
    }
}

/// The links to browsers, shown at the computer. Its window comes to the front there, also while somebody types in another program. So only a tap on the
/// card asks for it: it is no tool of the model, and what got no answer is not sent again. Each tap has an id of its own.
@MainActor @Observable final class BrowserLinks {
    static let shared = BrowserLinks()
    enum Said: Equatable, Sendable {
        case asking
        /// The links show there, or come after what somebody there is in the middle of.
        case shown
        /// A browser is there by now, and nothing opened.
        case there
        /// `again`: another tap may do it.
        case not(_ words: String, again: Bool)
    }
    /// What came of the last tap on the card of each note, as long as the app runs.
    private(set) var said: [SignInNote: Said] = [:]

    func tap(_ note: SignInNote, _ desk: ComputerDesk, now: Int) async {
        if said[note] == .asking { return }
        said[note] = .asking
        said[note] = Self.read(await desk.hear(.showBrowsers), ComputerWords.name(note.name), now)
    }

    private static func read(_ heard: ComputerDesk.Heard, _ at: String, _ now: Int) -> Said {
        switch heard.result {
        case .done?: .there
        case .atTheComputer?: .shown
        case .fault(let f)?: .not(JobWords.why(f.why, at), again: f.why != .notAllowed && f.why != .callNotKnown)
        default: .not(ComputerPageWords.said(heard.said, at, now: now).map { "\($0.title) \($0.rest)".trimmingCharacters(in: .whitespaces) } ?? ComputerPageWords.failed, again: true)
        }
    }
}

/// A website that asked for a password where the phone types nothing, or one that no browser there could open. Its card stands under the answer.
nonisolated struct SignInNote: Codable, Hashable, Sendable {
    let computer: ComputerId, name: String, website: String
    /// When the person had signed in there, by the list of that moment. With `noBrowser` when it was asked for.
    let signedIn: Int
    /// What the computer runs on, where it had no browser that works.
    var noBrowser: ComputerSystem?
    func encode() -> String { (try? JSONEncoder().encode(self)).map { String(decoding: $0, as: UTF8.self) } ?? "" }
    static func of(_ text: String) -> SignInNote? { try? JSONDecoder().decode(Self.self, from: Data(text.utf8)) }
}
