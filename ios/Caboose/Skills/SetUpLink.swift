import Foundation

/// What `set_up_from_link` offers: the skill and the service of one page, as a card. Kept on its step, so a chat opened later shows the card.
nonisolated struct SetUpOffer: Codable, Equatable {
    struct SkillPart: Codable, Equatable {
        var name: String
        var description: String
        /// The page as it was read, and the files it links in its folder, as they passed the import check.
        var text = ""
        var files: [SkillFile] = []
    }
    struct ServicePart: Codable, Equatable {
        var name: String
        var url: String
        var about = ""
        var tools = 0
        var signIn = false
    }
    /// The address of the page, and the name the card goes by.
    var page = ""
    var name: String
    var skill: SkillPart? = nil
    var service: ServicePart? = nil
    /// The page names a service that only a newer Caboose can use.
    var newer = false
    /// Auto mode set it up at once, so the card is a receipt from the start.
    var auto = false
    /// The person tapped Not now.
    var dismissed = false
    /// What the card itself stored. Nil on a card of an older version, which cannot tell.
    var made: Made? = nil
    /// The ids of what was added. A part that was there already is nil.
    struct Made: Codable, Equatable {
        var service: UUID?
        var skill: String?
    }
}

/// The rules of set up from a link that both phones share, see docs/design/set-up-from-link.md. Their cases are in
/// android/app/src/test/resources/set-up-from-link.json.
nonisolated enum SetUpLink {
    static let pageLine = "This page is an Agent Skill. set_up_from_link can offer it."
    /// One yes-or-no question for the link under `links.<key>` of the state, as Android asks it.
    static func serviceAsk(_ key: String) -> String { "Is the address under links.\(key) a service that an app connects to, such as an MCP server, and not a page to read?" }
    /// From this chance on, the decision model's yes counts.
    static let enough = 0.5
    static let mostFiles = 20, mostLinks = 8, mostProbes = 3, aboutMost = 120

    // MARK: The page

    /// The name of the skill on a page, nil when the page does not pass the import check.
    static func skillName(_ text: String) -> String? { SkillPack.files([("SKILL.md", Data(text.utf8))]).first?.text?.name }

    /// The skill of a page with the files it links, checked as an import of one folder. Without the files when they make it fail.
    static func skill(_ text: String, files: [SkillFile]) -> SkillText? {
        guard let name = skillName(text) else { return nil }
        let all = [("\(name)/SKILL.md", Data(text.utf8))] + files.map { ("\(name)/\($0.path)", Data($0.text.utf8)) }
        return SkillPack.files(all).first?.text ?? SkillPack.files([("SKILL.md", Data(text.utf8))]).first?.text
    }

    struct Linked: Equatable { var path: String, url: String }

    /// The files a page links in its own folder, and the other web addresses it links, in page order. Code blocks and pictures do not count.
    static func links(page: String, text: String) -> (files: [Linked], links: [String]) {
        guard let base = URL(string: page), base.host != nil else { return ([], []) }
        let me = base.absoluteString.split(separator: "#", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? page
        let folder = base.path.hasSuffix("/") ? base.path : String(base.path[...(base.path.lastIndex(of: "/") ?? base.path.startIndex)])
        var files: [Linked] = [], links: [String] = [], seen: Set<String> = [me]
        for target in targets(prose(text)) {
            let bare = target.split(separator: "#", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? ""
            guard !bare.isEmpty, let u = URL(string: bare, relativeTo: base)?.absoluteURL.standardized, ["http", "https"].contains(u.scheme?.lowercased()), u.host != nil else { continue }
            let at = u.absoluteString
            guard seen.insert(at).inserted else { continue }
            if let path = file(u, base, folder) {
                if files.count < mostFiles { files.append(Linked(path: path, url: at)) }
            } else if links.count < mostLinks { links.append(at) }
        }
        return (files, links)
    }

    /// The path under the page's folder, when the address is a file a skill import takes.
    private static func file(_ u: URL, _ base: URL, _ folder: String) -> String? {
        guard u.scheme?.lowercased() == base.scheme?.lowercased(), u.host?.lowercased() == base.host?.lowercased(), u.port == base.port, u.query == nil, u.path.hasPrefix(folder) else { return nil }
        let path = String(u.path.dropFirst(folder.count))
        guard !path.isEmpty, let dot = path.split(separator: "/").last?.split(separator: ".").last, path.split(separator: "/").last?.contains(".") == true,
              SkillLimits.types.contains(dot.lowercased()), path.count(where: { $0 == "/" }) <= SkillLimits.depth else { return nil }
        return path
    }

    /// The text outside fenced code blocks.
    private static func prose(_ text: String) -> String {
        var inside = false, out: [Substring] = []
        for line in text.split(separator: "\n", omittingEmptySubsequences: false) {
            let t = line.drop { $0 == " " }
            if t.hasPrefix("```") || t.hasPrefix("~~~") { inside.toggle(); continue }
            if !inside { out.append(line) }
        }
        return out.joined(separator: "\n")
    }

    private static let linkPattern = try! NSRegularExpression(pattern: #"(!?)\[(?:[^\]\\]|\\.)*\]\(\s*<?([^\s<>()]+)>?(?:\s+(?:"[^"]*"|'[^']*'))?\s*\)|<(https?://[^\s<>]+)>"#)
    /// Targets of markdown links and autolinks, without pictures.
    private static func targets(_ text: String) -> [String] {
        let ns = text as NSString
        return linkPattern.matches(in: text, range: NSRange(location: 0, length: ns.length)).compactMap { m in
            if m.range(at: 3).location != NSNotFound { return ns.substring(with: m.range(at: 3)) }
            guard m.range(at: 1).length == 0, m.range(at: 2).location != NSNotFound else { return nil }
            return ns.substring(with: m.range(at: 2))
        }
    }

    // MARK: A service

    /// Its title, else the last part of its name, else the main part of the host.
    static func name(title: String, name: String, url: String) -> String {
        let t = title.trimmingCharacters(in: .whitespacesAndNewlines)
        if !t.isEmpty { return t }
        let n = name.split(separator: "/").last.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) } ?? ""
        if !n.isEmpty { return capital(n) }
        let host = (URLComponents(string: url)?.host ?? url).lowercased()
        if host.contains(":") || host.allSatisfy({ $0.isNumber || $0 == "." }) { return host }
        let labels = host.split(separator: ".")
        return capital(String(labels.count > 1 ? labels[labels.count - 2] : labels.first ?? ""))
    }
    private static func capital(_ s: String) -> String { s.prefix(1).uppercased() + s.dropFirst() }

    /// The first line of its description, else the first sentence of its instructions, cut at a word.
    static func about(description: String, instructions: String) -> String {
        let line = description.split(separator: "\n").map { $0.trimmingCharacters(in: .whitespaces) }.first { !$0.isEmpty } ?? sentence(instructions)
        return cut(line, aboutMost)
    }

    /// Up to the first `.`, `!` or `?` that ends a sentence, else the whole text with a full stop.
    static func sentence(_ text: String) -> String {
        let t = text.split(whereSeparator: \.isWhitespace).joined(separator: " ")
        guard !t.isEmpty else { return "" }
        var i = t.startIndex
        while i < t.endIndex {
            let next = t.index(after: i)
            if ".!?".contains(t[i]), next == t.endIndex || t[next].isWhitespace { return String(t[...i]) }
            i = next
        }
        return t + "."
    }

    static func cut(_ s: String, _ most: Int) -> String {
        guard s.count > most else { return s }
        var head = String(s.prefix(most - 1))
        if let space = head.lastIndex(of: " ") { head = String(head[..<space]) }
        while let last = head.last, ",;: ".contains(last) { head.removeLast() }
        return head + "\u{2026}"
    }

    // MARK: Words

    struct Words: Equatable {
        var title: String, note: String, button: String
        var serviceLine: String?, skillLine: String?, skillLineLarge: String?
        var serviceDone: String?, serviceDoneLine: String?, serviceDoneLineAuto: String?
        var skillDone: String?, skillDoneLine: String?
        var result: String, resultAuto: String
    }
    static let wait = "Wait for the person: they decide on the card, so do not list what it says."
    static let goOn = "Go on with what the person asked."

    static func words(_ o: SetUpOffer) -> Words {
        let skillOnly = o.service == nil
        let note = skillOnly && o.newer ? "The page also names a \(o.name) service. This version of Caboose cannot use it yet." : "From the page you sent. Nothing is added before you say so."
        func tools(_ n: Int) -> String { n == 1 ? "1 tool" : "\(n) tools" }
        let s = o.service, k = o.skill
        var shown: [String] = [], done: [String] = []
        if let s {
            shown.append("service \(s.name) (\(s.signIn ? "needs sign-in" : "\(tools(s.tools)), no account needed"))")
            done.append("service \(s.name) added (\(s.signIn ? "needs sign-in" : tools(s.tools)))")
        }
        if let k { shown.append("skill \(k.name)"); done.append("skill \(k.name) saved and off until the person reads it") }
        let signIn = "Sign in to it under Tools, Services."
        return Words(
            title: skillOnly ? "Add the \(o.name) skill?" : "Set up \(o.name)?", note: note, button: skillOnly ? "Add skill" : "Set up",
            serviceLine: s.map { s in [s.about, s.signIn ? "Needs you to sign in." : "Works without an account."].filter { !$0.isEmpty }.joined(separator: " ") },
            skillLine: k.map { "\(sentence($0.description)) Stays off until you read it." }, skillLineLarge: k.map { _ in "Off until you read it." },
            serviceDone: s.map { "\($0.name) added" }, serviceDoneLine: s.map { $0.signIn ? signIn : "\(tools($0.tools)). Changes ask first." },
            serviceDoneLineAuto: s.map { $0.signIn ? signIn : "\(tools($0.tools))." },
            skillDone: k.map { "\($0.name) is off" }, skillDoneLine: k.map { _ in "Read it to turn it on." },
            result: "Card shown: \(shown.joined(separator: ", "))." + (skillOnly && o.newer ? " The service on the page needs a newer version of Caboose, so it is not offered." : "") + " \(wait)",
            resultAuto: "Set up: \(done.joined(separator: ", ")). \(goOn)")
    }

    /// The result when nothing is offered.
    static func nothing(newer: Bool, already: [String]) -> String {
        if !already.isEmpty { return "Already set up: \(already.joined(separator: " and ")). \(goOn)" }
        return newer ? "Nothing to set up on this page. Its service needs a newer version of Caboose. Say so in words."
            : "Nothing to set up on this page: no skill and no service Caboose can use. Caboose cannot run install commands from a page. Answer in words."
    }

    // MARK: The card

    /// What Undo takes out: only what the card added and the person left as it was. `stays` names the rest that is there, "" when nothing is.
    struct TakeOut: Equatable { var service: Bool, skill: Bool, stays: String }

    /// The stored service of the card: the one it added, else another one with the same address.
    static func service(_ all: [Connection], _ o: SetUpOffer) -> Connection? {
        let l = all.filter { $0.url == o.service?.url }
        return l.first { $0.id == o.made?.service } ?? l.first
    }

    /// `service` and `skill` are the ids of what is stored now, nil when it is not there. A skill at version 1 was never edited.
    static func takeOut(_ o: SetUpOffer, service: UUID?, skill: String?, head: Int) -> TakeOut {
        let s = service != nil && service == o.made?.service, k = skill != nil && skill == o.made?.skill && head == 1
        let tool = service != nil && !s ? o.service?.name : nil, text = skill != nil && !k ? o.skill?.name : nil
        let said = switch (tool, text) {
        case (let a?, let b?): "\(a) and \(b) stay as they are. You can remove them under Tools and Skills."
        case (let a?, nil): "\(a) stays as it is. You can remove it under Tools."
        case (nil, let b?): "\(b) stays as it is. You can remove it under Skills."
        case (nil, nil): ""
        }
        return TakeOut(service: s, skill: k, stays: said)
    }

    enum State: String { case offer, receipt, dismissed }
    /// A receipt once every part it offered is stored, so Undo brings the offer back and a chat opened later shows what is true now.
    static func state(service: Bool, skill: Bool, serviceAdded: Bool, skillSaved: Bool, dismissed: Bool) -> State {
        if (!service || serviceAdded) && (!skill || skillSaved) { return .receipt }
        return dismissed ? .dismissed : .offer
    }
}
