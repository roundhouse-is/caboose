import Foundation

/// The addresses that a real source gave in a chat. A model may write an address of its own, so one from it counts only when it stands here.
/// Nothing is stored for the chat's own calls: the steps, the kept results and the messages hold them. A helper leaves its finds on the
/// step that sent it, see `left`. Tested on both phones against `found-links.json`.
nonisolated enum FoundLinks {
    /// Who gave an address. The first that did counts.
    enum From: String, CaseIterable, Codable, Sendable { case person, search, page, mail, paper }
    /// `priced`: the source gave it with a price of its own.
    struct Found: Codable, Equatable, Sendable { var url: String, from: From, priced = false }
    /// A file that the person attached, with the words the chat has of it.
    struct Paper: Sendable { var name: String, text: String }

    /// What was found, by the page that each address names. Built once for all addresses of a call.
    struct Known: Sendable {
        private(set) var all: [Found] = []
        private var at: [String: Int] = [:]
        init(_ found: [Found]) {
            for f in found {
                let key = FoundLinks.key(f.url)
                guard let i = at[key] else { at[key] = all.count; all.append(f); continue }
                let priced = f.priced || all[i].priced
                if Self.rank(f) < Self.rank(all[i]) { all[i] = f }
                all[i].priced = priced
            }
        }
        private static func rank(_ f: Found) -> Int { From.allCases.firstIndex(of: f.from)! }
        /// What names the same page as `link`, with the address as its source wrote it, or nil when nothing gave it.
        func pick(_ link: String) -> Found? {
            guard link.hasPrefix("https://") || link.hasPrefix("http://") else { return nil }
            return at[FoundLinks.key(link)].map { all[$0] }
        }
    }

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
        func all(_ texts: [String], _ from: From) -> [Found] { texts.flatMap(ShopLinks.all).map { Found(url: $0, from: from) } }
        var out = all(person, .person) + searched(steps, calls) + read(steps, calls)
        out += steps.filter { $0.state == .done }.flatMap { $0.finds ?? [] }
        out += opened.map { Found(url: $0, from: .page) }
        out += all(papers.map(\.text), .paper)
        let names = Set(papers.map(\.name))
        for c in calls {
            let from: From
            if pages.contains(c.name) { from = .page } else if mails.contains(c.name) { from = .mail }
            // A document that the assistant wrote is read with the same tool.
            else if c.name == DocRead.name, file.first(c.result).map({ names.contains($0.groups[1]) }) ?? false { from = .paper } else { continue }
            let own = own(c)
            // The first line of an error is the app's own and names what did not work.
            let said = c.result.hasPrefix(error) ? c.result.split(separator: "\n", maxSplits: 1, omittingEmptySubsequences: false).dropFirst().first.map(String.init) ?? "" : c.result
            out += ShopLinks.all(said).filter { !own.contains(key($0)) }.map { Found(url: $0, from: from) }
        }
        return out
    }

    private static func searched(_ steps: [Step], _ calls: [KeptCall]) -> [Found] {
        var out = steps.filter { $0.state == .done }.flatMap { $0.sources ?? [] }.map { Found(url: $0.url, from: .search) }
        for c in calls where c.name == "web_search" && !c.result.hasPrefix(error) {
            var name = "", at: Int?
            for raw in c.result.components(separatedBy: "\n") {
                let l = raw.trimmingCharacters(in: .whitespacesAndNewlines)
                if title.matches(l) { name = l; at = nil } else if let i = at {
                    if !out[i].priced, prices(l) > 0 { out[i].priced = true }
                } else if !name.isEmpty, ShopLinks.all(l) == [l] { at = out.count; out.append(Found(url: l, from: .search, priced: prices(name) > 0)) }
            }
        }
        return out
    }

    /// The pages that were opened.
    private static func read(_ steps: [Step], _ calls: [KeptCall]) -> [Found] {
        var out = steps.filter { $0.state == .done }.compactMap(\.readPage).filter { !$0.failed }.map { Found(url: $0.url, from: .page) }
        for c in calls where pages.contains(c.name) && !c.result.hasPrefix(error) {
            let gone = gone(c), priced = few.contains(prices(c.result))
            let here = head.each(c.result).map { $0.groups[1] } + fence.each(c.result).map { $0.groups[1] }.filter { $0.utf16.count < cut }
            out += here.filter { !gone.contains(key($0)) }.map { Found(url: $0, from: .page, priced: priced) }
        }
        return out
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
        return Set(asked.flatMap { ShopLinks.all($0) + [$0.trimmingCharacters(in: .whitespacesAndNewlines)] }.map(key)).union(gone(c))
    }

    /// What a helper leaves for the chat: the links that its answer `said` names, as a page gave them, the pages it opened and what its
    /// searches gave. An address that only its answer has is not among them.
    static func left(_ steps: [Step], _ calls: [KeptCall], said: String) -> [Found] {
        let known = Known(of(steps, calls, person: [], papers: []))
        return Array(Known(ShopLinks.all(said).compactMap(known.pick) + searched(steps, calls) + read(steps, calls)).all.prefix(most))
    }

    // MARK: Which addresses name the same page

    /// Marks of advertisers and newsletters. Only names that mean nothing else: `ref` alone can be the number of an article.
    private static let marks: Set<String> = ["gclid", "gclsrc", "dclid", "gbraid", "wbraid", "gad_source", "gad_campaignid", "fbclid", "msclkid", "yclid", "ttclid", "twclid", "igshid", "li_fat_id", "srsltid",
        "mc_cid", "mc_eid", "mkt_tok", "_ga", "_gl", "_hsenc", "_hsmi", "irclickid", "cjevent", "s_kwcid", "_trkparms", "_trksid", "click_key", "click_sum"]
    /// What a shop with `/dp/` and a number in its address says about the way to the page. `th` and `psc` pick a size there and stay.
    private static let way: Set<String> = ["ref_", "qid", "sr", "crid", "sprefix", "keywords", "dib", "dib_tag", "content-id"]
    private static let article = Pattern(#"/dp/[A-Z0-9]{10}(?=/|$)"#), wayPiece = Pattern(#"/ref=[a-z]{2,}_\w*$"#, .caseInsensitive)

    /// The page that `link` names: without the scheme, `www.`, a slash at the end and marks that pick no product. Everything else can pick
    /// another one, and stays.
    static func key(_ link: String) -> String {
        guard var u = URLComponents(string: link), let scheme = u.scheme?.lowercased(), ["http", "https"].contains(scheme), let host = u.host?.lowercased(), !host.isEmpty else {
            return link.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        var path = u.percentEncodedPath.replacingOccurrences(of: "%28", with: "(").replacingOccurrences(of: "%29", with: ")").replacingOccurrences(of: "%3D", with: "=", options: .caseInsensitive)
        while path.hasSuffix("/") { path.removeLast() }
        path = wayPiece.replacing(path, with: "")
        let shop = article.matches(path)
        func mark(_ name: String) -> Bool {
            let n = name.lowercased()
            return n.hasPrefix("utm_") || marks.contains(n) || shop && (way.contains(n) || n.hasPrefix("pd_rd_") || n.hasPrefix("pf_rd_"))
        }
        u.percentEncodedQuery = u.percentEncodedQuery?.replacingOccurrences(of: "+", with: "%20")
        let asked = (u.queryItems ?? []).filter { !mark($0.name) }.enumerated().sorted { ($0.element.name, $0.offset) < ($1.element.name, $1.offset) }
        // A place on the page, unless the page builds itself from it.
        let f = u.fragment ?? ""
        let place = f.hasPrefix("/") || f.hasPrefix("!") || !f.hasPrefix(":~:") && f.split(separator: "&").contains { p in p.contains("=") && !mark(String(p.prefix { $0 != "=" })) }
        let port = u.port.flatMap { $0 == (scheme == "https" ? 443 : 80) ? nil : ":\($0)" } ?? ""
        return (host.hasPrefix("www.") ? String(host.dropFirst(4)) : host) + port + path + asked.map { "\n\($0.element.name)=\($0.element.value ?? "")" }.joined() + (place ? "\n#\(f)" : "")
    }

    // MARK: What a chat has

    /// The rows of a chat as they are kept. A long chat is read and compared away from the screen.
    struct Raw: Sendable {
        var steps: [Data], kept: [Data], now: [Step], calls: [KeptCall], person: [String], papers: [(name: String, words: Data)], research: [String]

        @concurrent func known() async -> Known {
            let d = JSONDecoder()
            return Known(FoundLinks.of(steps.flatMap { (try? d.decode([Step].self, from: $0)) ?? [] } + now,
                kept.compactMap { try? d.decode(KeptTurn.self, from: $0) }.flatMap(\.rounds).flatMap(\.calls) + calls, person: person,
                papers: papers.compactMap { p in FileText(p.words).map { Paper(name: p.name, text: $0.parts.joined(separator: "\n")) } },
                opened: research.compactMap { ResearchRun($0) }.flatMap(\.opened)))
        }
    }
}

/// What one part of a job found, call by call, by the rules of what a chat may keep. One call runs at a time.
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
            calls.append(KeptCall(id: "", name: tool, arguments: Kept.arguments(tool, a.json.encoded), result: Kept.result(tool, out)))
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
    /// What this chat has, with the calls of this turn that ran before.
    func foundLinks() async -> FoundLinks.Known {
        await FoundLinks.Raw(steps: entries.compactMap(\.stepData), kept: entries.compactMap(\.keptData), now: steps, calls: rounds.flatMap(\.calls),
            person: FolderTool.lines(entries).filter(\.mine).map(\.text),
            papers: entries.filter { $0.role == .user }.flatMap(\.files).filter { !$0.gone }.map { ($0.name, $0.words) },
            research: entries.filter { $0.kind == .research }.map(\.text)).known()
    }
}
