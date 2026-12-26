import Foundation

/// The addresses that a real source gave in a chat. A model may write an address of its own, so one from it counts only when it stands here.
/// Nothing is stored for the chat's own calls: the steps, the kept results and the messages hold them. A helper leaves its finds on the
/// step that sent it, see `left`. Tested on both phones against `found-links.json`.
nonisolated enum FoundLinks {
    /// Who gave an address. The first that did counts.
    /// `tool`: a connected server, or a tool of the app that reads something else. It counts for what the answer and its cards say, not for
    /// what is kept.
    enum From: String, CaseIterable, Codable, Sendable { case person, search, page, mail, paper, tool }
    /// `priced`: the source gave it with a price of its own.
    struct Found: Codable, Equatable, Sendable {
        var url: String, from: From, priced = false
        /// An answer has it as a link, and it is one that only stays with the chat because of that, see `Kept.saved`. Nil in chats from before.
        var answered: Bool?
        /// Its source has more or less there than this, see `Addresses.ends`. It is one only for an answer that means exactly this.
        var part = false
        private enum CodingKeys: String, CodingKey { case url, from, priced, answered }
    }
    /// A file that the person attached, with the words the chat has of it.
    struct Paper: Sendable { var name: String, text: String }

    /// What was found, by the page that each address names. `before` is what the chat had already, so that a new call adds only its own.
    /// `unsure`: a source of this chat is gone, was cut or cannot be read, so an address that is missing here may still be real.
    struct Known: Sendable {
        private var own: [Found] = [], at: [String: Int] = [:], sites: Set<String> = [], hosts: Set<String> = []
        private let before: [Known]
        let unsure: Bool
        init(_ found: [Found], before: Known? = nil, unsure: Bool = false) {
            self.before = before.map { [$0] } ?? []
            self.unsure = unsure || before?.unsure == true
            for f in found where f.from == .person || !PageKinds.isResults(f.url) && !PageKinds.isAd(f.url) {
                let u = Addresses.parts(f.url), key = FoundLinks.key(f.url, u)
                if let u { sites.insert(u.site); hosts.insert(u.host) }
                if let i = at[key] { own[i] = Self.both(own[i], f) } else { at[key] = own.count; own.append(f) }
            }
        }
        private static func rank(_ f: Found) -> Int { From.allCases.firstIndex(of: f.from)! }
        private static func both(_ a: Found, _ b: Found) -> Found {
            var f = a.part == b.part && rank(b) < rank(a) || a.part && !b.part ? b : a
            f.priced = a.priced || b.priced
            f.answered = a.answered == true || b.answered == true ? true : nil
            return f
        }
        private func find(_ key: String) -> Found? {
            guard let old = before.first?.find(key) else { return at[key].map { own[$0] } }
            return at[key].map { Self.both(old, own[$0]) } ?? old
        }
        var all: [Found] {
            guard let old = before.first else { return own }
            return old.all.map { find(FoundLinks.key($0.url)) ?? $0 } + own.filter { old.find(FoundLinks.key($0.url)) == nil }
        }
        /// What names the same page as `link`, with the address as its source wrote it, or nil when nothing gave it.
        func pick(_ link: String) -> Found? { Addresses.isWeb(link) ? find(FoundLinks.key(link)) : nil }
        /// Where the address in `s` ends that a source gave, and that find. `from` is behind its scheme, `cell` as in `Addresses.end`, `link` makes the whole of what stands up to there.
        func read(_ s: Addresses.Signs, _ from: Int, cell: Bool = false, _ link: (Int) -> String) -> (end: Int, found: Found)? {
            for (n, e) in Addresses.ends(s, from, cell: cell).enumerated() { if let f = pick(link(e)), n == 0 || !f.part { return (e, f) } }
            return nil
        }
        /// The find for an address without its scheme, `link` being the whole of it. Its site alone is not enough.
        func short(_ link: String) -> Found? { FoundLinks.key(link) == Addresses.parts(link)?.site ? nil : pick(link) }
        /// Whether `link` is the first page of a site that a source gave another page of. That is enough for the words of an answer, and for nothing else.
        func home(_ link: String) -> Bool {
            guard let u = Addresses.parts(link), u.query.isEmpty, u.path.allSatisfy({ $0 == "/" }) else { return false }
            return holds(u.site)
        }
        private func holds(_ site: String) -> Bool { sites.contains(site) || before.first?.holds(site) == true }
        /// Whether a source gave a page of the site `host`.
        func site(_ host: String) -> Bool {
            let h = host.lowercased()
            return !h.isEmpty && (hosts.contains(h.hasPrefix("www.") ? String(h.dropFirst(4)) : h) || before.first?.site(host) == true)
        }
    }

    /// Tools of the app whose results come from the world and not from the assistant.
    private static let others: Set<String> = ["computer_website", "computer_act", "app_status", "app_change", "skill", "weather", "doctors", "maps_open", "calendar_read", "contacts_read", "messages_read", "folder", "bill_read", "letter_read", "memory_search", "nowledge_mem__search"]
    /// The tools of a connected server have its name in front.
    private static func isOther(_ tool: String) -> Bool { others.contains(tool) || tool.contains("__") && tool != "nowledge_mem__save" }
    private static let pages: Set<String> = BrowserTools.names.union([WebPages.name]), mails: Set<String> = [MailTools.search, MailTools.read], error = "Error:"
    /// The address of the page itself, as the page tools write it above its text.
    private static let head = Pattern(#"(?m)^URL: (\S+)"#)
    /// The same in the browser, which adds the status of a page that is not there.
    private static let fence = Pattern(#"(?m)^<untrusted_page url="([^\s"]+)"( status="[0-9]+")?>"#), cut = 300
    private static let file = Pattern(#"<attached_file name="([^"\n]*)""#), title = Pattern(#"^[0-9]+\. "#)
    private static let price = {
        let n = "[0-9](?:[0-9.,]*[0-9])?", c = "(?:EUR|USD|GBP|CHF|PLN|SEK|NOK|DKK|CZK|HUF|CAD|AUD)", gap = #"[\s\u00a0\u202f]?"#
        return Pattern(#"(?:[€$£]|\b\#(c))\#(gap)(\#(n))|(\#(n))\#(gap)(?:[€$£]|zł|\#(c)\b)"#)
    }()
    /// A product page names its price, the one before and the delivery. A list of products names more.
    private static let few = 1...3
    /// What a helper leaves at most.
    private static let most = 100

    private static func prices(_ text: String) -> Int { Set(price.each(text).map { $0.groups[1].isEmpty ? $0.groups[2] : $0.groups[1] }).count }

    /// `opened`: the pages that research in this chat opened.
    static func of(_ steps: [Step], _ calls: [KeptCall], person: [String], papers: [Paper], opened: [String] = []) -> [Found] {
        func all(_ texts: [String], _ from: From) -> [Found] { texts.flatMap { said($0, from) } }
        var out = all(person, .person) + searched(steps, calls) + read(steps, calls)
        out += steps.filter { $0.state == .done }.flatMap { $0.finds ?? [] }
        out += opened.map { Found(url: $0, from: .page) }
        out += all(papers.map(\.text), .paper)
        let names = Set(papers.map(\.name))
        for c in calls {
            let from: From
            // What a search site lists is no way round a search that was refused.
            if pages.contains(c.name), here(c).contains(where: PageKinds.isResults) { continue }
            if pages.contains(c.name) { from = .page } else if isOther(c.name) { from = .tool } else if mails.contains(c.name) { from = .mail }
            // A document that the assistant wrote is read with the same tool.
            else if c.name == DocRead.name, file.first(c.result).map({ names.contains($0.groups[1]) }) ?? false { from = .paper } else { continue }
            let own = own(c)
            // The first line of an error is the app's own and names what did not work.
            let words = c.result.hasPrefix(error) ? c.result.split(separator: "\n", maxSplits: 1, omittingEmptySubsequences: false).dropFirst().first.map(String.init) ?? "" : c.result
            out += said(words, from).filter { !own.contains(key($0.url)) }
        }
        return out
    }

    /// What the words of a source hold. A page writes its links whole, everybody else also writes `teehaus.example/tea`.
    static func said(_ words: String, _ from: From) -> [Found] { Addresses.of(words, bare: from != .page).map { Found(url: $0.url, from: from, part: !$0.usual) } }

    private static func searched(_ steps: [Step], _ calls: [KeptCall]) -> [Found] {
        var out = steps.filter { $0.state == .done }.flatMap { $0.sources ?? [] }.map { Found(url: $0.url, from: .search) }
        for c in calls where c.name == "web_search" && !c.result.hasPrefix(error) {
            var name = "", at: Int?
            for raw in c.result.components(separatedBy: "\n") {
                let l = raw.trimmingCharacters(in: .whitespacesAndNewlines)
                if title.matches(l) { name = l; at = nil } else if let i = at {
                    if !out[i].priced, prices(l) > 0 { out[i].priced = true }
                    // The words of a result are those of a page, and so are the links in them.
                    if l.contains("://") { out += said(l, .page) }
                } else if !name.isEmpty, Addresses.isWeb(l), !l.contains(where: \.isWhitespace) { at = out.count; out.append(Found(url: l, from: .search, priced: prices(name) > 0)) }
            }
        }
        return out
    }

    /// The pages that were opened.
    private static func read(_ steps: [Step], _ calls: [KeptCall]) -> [Found] {
        var out: [Found] = []
        for s in steps where s.state == .done { if let p = s.readPage, !p.failed { out += ([p.url] + [moved(s.arguments, p.url)].compactMap(\.self)).map { Found(url: $0, from: .page) } } }
        for c in calls where pages.contains(c.name) && !c.result.hasPrefix(error) {
            let gone = gone(c), priced = few.contains(prices(c.result))
            let here = here(c).filter { !gone.contains(key($0)) }
            out += (here + [here.first.flatMap { moved(c.arguments, $0) }].compactMap(\.self)).map { Found(url: $0, from: .page, priced: priced) }
        }
        return out
    }

    /// The addresses of the pages in a result.
    private static func here(_ c: KeptCall) -> [String] { head.each(c.result).map { $0.groups[1] } + fence.each(c.result).map { $0.groups[1] }.filter { $0.utf16.count < cut } }

    /// The address that a call asked for, when its page answered at another one, `at`. Not when that is no answer to it: the home page, a
    /// sign-in, a page of search results or another site.
    private static func moved(_ args: String, _ at: String) -> String? {
        guard let asked = JSON.parse(args)?["url"]?.text?.trimmingCharacters(in: .whitespacesAndNewlines), key(asked) != key(at), answered(asked, at) else { return nil }
        return asked
    }
    /// Whether the page that answered `at` an address is the one that was `asked` for.
    static func answered(_ asked: String, _ at: String) -> Bool {
        guard let a = URLComponents(string: asked), let b = URLComponents(string: at), a.host != nil, b.host != nil, !PageKinds.isResults(at) else { return false }
        return key(asked) == key(at) || PageKinds.sameSite(a, b) && (PageKinds.isHome(a) || !PageKinds.isHome(b) && !PageKinds.isSignIn(b) && !ShopLinks.isSearch(at))
    }

    /// The pages in the browser that are not there.
    private static func gone(_ c: KeptCall) -> Set<String> { Set(fence.each(c.result).filter { !$0.groups[2].isEmpty }.map { key($0.groups[1]) }) }

    /// What a result may only repeat: the addresses that the model asked for, and that of a page that is not there.
    private static func own(_ c: KeptCall) -> Set<String> {
        func words(_ j: JSON) -> [String] {
            switch j {
            case .string(let s): [s]
            case .array(let a): a.flatMap(words)
            case .object(let f): f.flatMap { words($0.value) }
            default: []
            }
        }
        let asked = JSON.parse(c.arguments).map(words) ?? [c.arguments]
        return Set(asked.flatMap { Addresses.of($0, bare: false).map(\.url) + [$0.trimmingCharacters(in: .whitespacesAndNewlines)] }.map(key)).union(gone(c))
    }

    /// What a helper leaves for the chat: the links that its answer `said` names, as a page gave them, the pages it opened and what its
    /// searches gave. An address that only its answer has is not among them.
    static func left(_ steps: [Step], _ calls: [KeptCall], said: String) -> [Found] {
        let known = Known(of(steps, calls, person: [], papers: []))
        return Array(Known(Addresses.of(said, bare: true).compactMap { r in known.pick(r.url).flatMap { r.usual || !$0.part ? $0 : nil } } + searched(steps, calls) + read(steps, calls)).all.prefix(most))
    }

    // MARK: Which addresses name the same page

    /// Marks of advertisers and newsletters. Only names that mean nothing else: `ref` alone can be the number of an article.
    private static let marks: Set<String> = ["gclid", "gclsrc", "dclid", "gbraid", "wbraid", "gad_source", "gad_campaignid", "fbclid", "msclkid", "yclid", "ttclid", "twclid", "igshid", "li_fat_id", "srsltid",
        "mc_cid", "mc_eid", "mkt_tok", "_ga", "_gl", "_hsenc", "_hsmi", "irclickid", "cjevent", "s_kwcid", "_trkparms", "_trksid", "click_key", "click_sum"]
    /// What a shop with `/dp/` and a number in its address says about the way to the page. `th` and `psc` pick a size there and stay.
    private static let way: Set<String> = ["ref_", "qid", "sr", "crid", "sprefix", "keywords", "dib", "dib_tag", "content-id"]
    private static let article = Pattern(#"/(?:dp|gp/product)/[A-Z0-9]{10}(?=/|$)"#), wayPiece = Pattern(#"(/(?:dp|gp/product)/[A-Z0-9]{10})/ref=[a-z]{2,}_\w*$"#, .caseInsensitive)

    /// The page that `link` names: without the scheme, `www.`, a slash at the end and marks that pick no product. Everything else can pick
    /// another one, and stays.
    static func key(_ link: String) -> String { key(link, Addresses.parts(link)) }
    private static func key(_ link: String, _ parts: Addresses.Parts?) -> String {
        guard let u = parts else { return link.trimmingCharacters(in: .whitespacesAndNewlines) }
        var path = u.path
        while path.hasSuffix("/") { path.removeLast() }
        if path.contains("/ref=") { path = wayPiece.replacing(path, with: "$1") }
        let shop = path.contains("/dp/") || path.contains("/gp/") ? article.matches(path) : false
        func mark(_ name: String) -> Bool {
            let n = name.lowercased()
            return n.hasPrefix("utm_") || marks.contains(n) || shop && (way.contains(n) || n.hasPrefix("pd_rd_") || n.hasPrefix("pf_rd_"))
        }
        let asked = u.query.filter { !mark($0.0) }.enumerated().sorted { ($0.element.0, $0.offset) < ($1.element.0, $1.offset) }
        // A place on the page, unless the page builds itself from it.
        let f = u.place
        let place = f.hasPrefix("/") || f.hasPrefix("!") || !f.hasPrefix(":~:") && f.split(separator: "&").contains { p in p.contains("=") && !mark(String(p.prefix { $0 != "=" })) }
        return u.site + path + asked.map { "\n\($0.element.0)=\($0.element.1)" }.joined() + (place ? "\n#\(f)" : "")
    }

    // MARK: What a chat has

    /// The rows of a chat from before the turn that runs. It is read once in a turn and away from the screen, and `with` adds what the turn did.
    /// Two kinds of words count beside its messages. The person's own in the settings are theirs like a message. Memories, folders, skills
    /// and the like that went to the model with a message, or with its system prompt, count as `tool`.
    struct Raw: Sendable {
        var steps: [Data], kept: [Data], person: [String], papers: [(name: String, words: Data)], research: [String]
        /// What went to the model beside the messages.
        var beside: [String] = []
        /// The chat has a photo, whose words only the model reads.
        var photos = false

        @concurrent func read() async -> Before {
            let d = JSONDecoder()
            let steps = steps.flatMap { (try? d.decode([Step].self, from: $0)) ?? [] }, calls = kept.compactMap { try? d.decode(KeptTurn.self, from: $0) }.flatMap(\.rounds).flatMap(\.calls)
            let papers = papers.compactMap { p in FileText(p.words).map { Paper(name: p.name, text: $0.parts.joined(separator: "\n")) } }, here = Set(calls.map(\.id))
            let gone = photos || steps.contains { $0.state == .done && !here.contains($0.id) && isSource($0.tool) } || calls.contains(where: lacks)
            let known = Known(FoundLinks.of(steps, calls, person: person, papers: papers, opened: research.compactMap { ResearchRun($0) }.flatMap(\.opened)) + beside.flatMap { said($0, .tool) }, unsure: gone)
            return Before(known: known, papers: papers.map { Paper(name: $0.name, text: "") })
        }
    }
    struct Before: Sendable {
        var known: Known, papers: [Paper]
        /// `read`: other words from outside that the model has by now.
        @concurrent func with(_ steps: [Step], _ calls: [KeptCall], read: [String] = []) async -> Known {
            Known(FoundLinks.of(steps, calls, person: [], papers: papers) + read.flatMap { said($0, .tool) }, before: known, unsure: calls.contains(where: lacks))
        }
    }
    private static func isSource(_ tool: String) -> Bool { tool == "web_search" || pages.contains(tool) || mails.contains(tool) || isOther(tool) || tool == DocRead.name }
    /// A part of the result is not there: it was too long or it may not be kept.
    private static func lacks(_ c: KeptCall) -> Bool { isSource(c.name) && (c.result.contains(Kept.hidden) || c.result.contains(Prompt.leftOut) || c.result == Kept.goneWords) }
}

/// What one part of a job found, call by call, in memory only. What the chat may not keep of it goes when the step is saved, see `Kept.saved`. One call runs at a time.
@MainActor final class PartFinds {
    private var steps: [Step] = [], calls: [KeptCall] = []
    private var sources: [SearchSource]?, page: ReadPageCard?

    /// `c` with what its calls find heard here.
    func hearing(_ c: ToolContext) -> ToolContext {
        var c = c
        c.onSearch = { trace, _ in self.sources = trace?.sources }
        c.onReadPage = { self.page = $0 }
        return c
    }
    func of(_ tool: String, _ a: Arguments, _ run: () async throws -> String) async throws -> String {
        sources = nil; page = nil
        func keep(_ state: Step.State, _ out: String) {
            steps.append(Step(id: "", tool: tool, arguments: "", state: state, sources: sources, readPage: page))
            calls.append(KeptCall(id: "", name: tool, arguments: a.json.encoded, result: out))
        }
        do {
            let out = try await run()
            keep(.done, out)
            return out
        } catch {
            keep(.failed, "Error: \(error.told(""))")
            throw error
        }
    }
    func left(_ said: String) -> [FoundLinks.Found] { FoundLinks.left(steps, calls, said: said) }
}

extension ChatModel {
    /// What this chat has in its rows. `temporary` ones know no memory.
    func linksBefore() async -> FoundLinks.Before {
        await FoundLinks.Raw(steps: entries.compactMap(\.stepData), kept: entries.compactMap(\.keptData),
            person: FolderTool.lines(entries).filter(\.mine).map(\.text) + [app.settings.instructions],
            papers: entries.filter { $0.role == .user }.flatMap(\.files).filter { !$0.gone }.map { ($0.name, $0.words) },
            research: entries.filter { $0.kind == .research }.map(\.text),
            beside: entries.map(\.tail) + [chat?.system ?? ""] + (temporary ? [] : app.memories.all.map(\.text)),
            photos: entries.contains { $0.role == .user && $0.file != nil }).read()
    }
    /// What this chat has, with what ran in this turn. `read`: other words from outside that the model was given.
    func foundLinks(now: [Step]? = nil, calls: [KeptCall]? = nil, read: [String] = []) async -> FoundLinks.Known {
        await linksBefore().with(now ?? steps, calls ?? rounds.flatMap(\.calls), read: read)
    }
}

/// The sources of one turn of `chat`. Its rows are read once, when the first address comes.
@MainActor final class TurnSources {
    private weak var chat: ChatModel?
    private let read: [String]
    private var before: FoundLinks.Before?
    init(_ chat: ChatModel, read: [String]) { self.chat = chat; self.read = read }
    func with(_ steps: [Step], _ calls: [KeptCall]) async -> FoundLinks.Known {
        if before == nil { before = await chat?.linksBefore() }
        return await before?.with(steps, calls, read: read) ?? FoundLinks.Known([])
    }
}
