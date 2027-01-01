import Foundation
import UIKit

/// The server has no model that looks at pictures, or the list has not said yet.
nonisolated enum VisionAvail: String, Sendable { case yes, no, unknown }

/// What a model that looks at pictures answered for one picture.
nonisolated struct PictureLook: Equatable, Sendable {
    var kind: String, say: String, detail: String
    var skip: Bool { kind.lowercased() == "skip" }
}

/// One picture that is kept in memory for the chat answer that shows it.
@MainActor struct KeptPicture {
    var address: String, host: String, kind: String, say: String, detail: String, jpeg: Data, at: Date
}

/// The own browser's one answer about a page: words (however short, or a sign-in or form page), no words after it ran, or it did not run.
nonisolated enum BrowserOutcome: Sendable {
    case words(Web.Page)
    case nothing(why: String)
    case didNotRun(why: String)
    var page: Web.Page? { if case .words(let p) = self { return p } else { return nil } }
    var why: String {
        switch self {
        case .words: return ""
        case .nothing(let w), .didNotRun(let w): return w
        }
    }
    var isDidNotRun: Bool { if case .didNotRun = self { return true } else { return false } }
}

/// Where the words of a web page come from, and where its pictures go. See docs/design/page-reading.md.
@MainActor protocol PageReadingHost: AnyObject {
    var settings: Settings { get }
    func saveRests(_ rests: [String: SearchRest], _ last: [String: Date])
    var now: Date { get }
    func caps() -> Caps
    func looker() -> String
    func look(_ model: String, _ system: String, _ user: String, _ jpeg: Data) async throws -> String
    func refusedPhoto(_ model: String)
    func image(_ url: String) async -> Data?
    func prepareImage(_ data: Data) async -> Data?
    func kagiSignedIn() -> Bool
    func kagiRead(_ url: String) async -> String?
    func freeRead(_ kind: SearchKind, _ url: String) async throws -> String?
    func freeRead(_ kind: SearchKind, _ url: String, ephemeral: Bool) async throws -> String?
    func phone(_ url: String) async throws -> Web.Page
    func phone(_ url: String, ephemeral: Bool) async throws -> Web.Page
    var allowReaderFallbacks: Bool { get }
    var ephemeral: Bool { get }
    /// The address of a point on a map, from the iPhone.
    func near(_ spot: Spot) async -> Place?
    func browser(_ url: String) async throws -> BrowserOutcome
    func isPublic(_ url: String) -> Bool
    /// Whether the text, read from the address under the title, is the article. A doubt is a yes.
    func article(_ url: String, _ title: String, _ text: String) async -> Bool
}

extension PageReadingHost {
    func saveRests(_ rests: [String: SearchRest], _ last: [String: Date]) {}
    func caps() -> Caps { Caps() }
    func near(_ spot: Spot) async -> Place? { await Position().place(spot) }
    func looker() -> String { "" }
    func refusedPhoto(_ model: String) {}
    func prepareImage(_ data: Data) async -> Data? {
        guard data.count <= PagePictures.maxBytes, let image = await Pictures.loadData(data, 1_280) else { return nil }
        return image.jpegData(compressionQuality: 0.85)
    }
    func kagiSignedIn() -> Bool { PageReading.KagiExtract.signedIn(settings) }
    func kagiRead(_ url: String) async -> String? { await PageReading.KagiExtract.read(url, settings) }
    func freeRead(_ kind: SearchKind, _ url: String) async throws -> String? {
        let l = PageReading.login(kind, settings)
        return try await PageReaders.read(kind, url: l.url, key: l.key, target: url)
    }
    func freeRead(_ kind: SearchKind, _ url: String, ephemeral: Bool) async throws -> String? {
        try await freeRead(kind, url)
    }
    func phone(_ url: String, ephemeral: Bool) async throws -> Web.Page {
        try await phone(url)
    }
    var allowReaderFallbacks: Bool { true }
    var ephemeral: Bool { false }
    func browser(_ url: String) async throws -> BrowserOutcome { .nothing(why: "") }
    func isPublic(_ url: String) -> Bool { PageReading.isPublic(url) }
    func article(_ url: String, _ title: String, _ text: String) async -> Bool { true }
}

extension PageReadingHost {
    var now: Date { .now }
}

@MainActor enum PageReading {
    nonisolated static let kagiLine = "Read through Kagi · about 0.4 cents"
    nonisolated static let noVisionTail = "No model on this server looks at pictures, so only their captions are given."
    nonisolated static let morePictures = "Ask to see more of the pictures"
    nonisolated static let lookSystem = "Look at one picture from a web page. Answer in JSON: kind (chart, diagram, photo, screenshot, table, map, other, skip), say (one sentence, at most 25 words, in the language of the page, that starts by naming the kind, for a listener), detail (up to 80 words for a reader: what it shows, axis and units, the values the picture states). Give only numbers that the picture shows. skip for a picture that adds nothing to the text."
    /// Asked of the decision model before the words of a read count, as on Android.
    nonisolated static let articleQuestion = "Are these words the main content of the page at this address under this title? Answer yes for the main content of a home page, opening hours, a price list, a product page, a forecast or an article when it has real content. Answer no when the text is mostly a sign-up or newsletter form, a cookie notice, a dialog, a menu, an error page or unrelated to this address, even when some words of the main content are there too. A short main content counts as yes."
    nonisolated static let articleAt = 0.5
    nonisolated static let articleChars = 4_000
    /// So much running text is an article's length. It goes to the model with a note when the check says no: the check can be wrong, and the
    /// model sees the question.
    nonisolated static let articleLength = 1_000
    /// A page with a form and less running text than this holds only the form.
    nonisolated static let formLength = 400
    /// Said with words that the check did not take for the main part.
    nonisolated static let doubt = "Note: a check did not take these words for the main part of this page. They may be a notice, a sign-in or another page. Use them only as far as they fit what was asked, and say so when the page itself is not here."
    nonisolated static let doubtSpoken = "This may not be the main part of the page."
    /// Said when the page tells that it is not free.
    nonisolated static let paid = "Note: this page says that it is not free to read. The words above may be only its start. If they are, say so."
    nonisolated static let paidSpoken = "This page is not free to read. What follows may be only its start."
    nonisolated static let beside = "This page has more words beside its main part, such as comments or a notice. To look there, call web_fetch with this url and search."

    static var host: PageReadingHost?

    /// A Kagi person. Its MCP sign-in is not built yet (docs/design/kagi-search.md), so this hook stays closed until it is.
    nonisolated enum KagiExtract {
        static let label = "Kagi"
        static func signedIn(_ s: Settings) -> Bool { false }
        /// When the Kagi MCP sign-in exists, call its `kagi_extract` tool here with the sign-in's token.
        static func read(_ url: String, _ s: Settings) async -> String? { nil }
    }

    static func login(_ k: SearchKind, _ s: Settings) -> (url: String, key: String) {
        if let app = (host as? AppPageHost)?.app { return app.searchLogin(k) }
        return (s.searchURLs[k.rawValue] ?? "", Keychain.read(k.rawValue, in: .search) ?? "")
    }

    private static var kept: [String: KeptPicture] = [:]
    private static let keepAge: TimeInterval = 1_800

    static func picture(_ url: String) -> KeptPicture? {
        guard let p = kept[url], Date.now.timeIntervalSince(p.at) < keepAge else { return nil }
        return p
    }
    static func forgetPictures() { kept = [:] }
    static func keepPicture(_ p: KeptPicture) {
        kept[p.address] = p
        if kept.count > 60 { kept = kept.filter { Date.now.timeIntervalSince($0.value.at) < keepAge } }
    }

    nonisolated static func isPublic(_ raw: String) -> Bool {
        guard let c = URLComponents(string: raw), ["http", "https"].contains(c.scheme?.lowercased()), c.user == nil, c.password == nil, let rawHost = c.host else { return false }
        let host = rawHost.lowercased().trimmingCharacters(in: CharacterSet(charactersIn: "."))
        if host.isEmpty || host.contains(":") || host.hasPrefix("[") || host.hasSuffix("]") { return false }
        if !host.contains(".") { return false }
        let labels = host.split(separator: ".").map(String.init)
        if labels.allSatisfy({ Int($0) != nil || $0.lowercased().hasPrefix("0x") }) { return false }
        if host == "localhost" || host.hasSuffix(".localhost") || host.hasSuffix(".local") || host.hasSuffix(".home") || host.hasSuffix(".lan") || host.hasSuffix(".internal") || host.hasSuffix(".home.arpa") { return false }
        guard let tld = labels.last, tld.count >= 2, !tld.allSatisfy(\.isNumber) else { return false }
        return true
    }

    nonisolated static func hasLongToken(_ raw: String) -> Bool {
        guard let c = URLComponents(string: raw) else { return false }
        return (c.queryItems ?? []).contains { ($0.value ?? "").count >= 24 }
    }

    nonisolated static func withoutQuery(_ raw: String) -> String? {
        guard hasLongToken(raw), var c = URLComponents(string: raw) else { return nil }
        c.query = nil; c.queryItems = nil
        let s = c.string ?? raw
        return s == raw ? nil : s
    }

    nonisolated static func sourceLine(_ readBy: String) -> String {
        if readBy.isEmpty { return "" }
        if readBy == KagiExtract.label { return kagiLine }
        return "Read through \(readBy)"
    }

    nonisolated static func readers() -> [SearchKind] {
        SearchTable.order.filter { $0 == .parallel || $0 == .firecrawl || $0 == .exa }
    }

    nonisolated static func restOf(_ f: SearchFault, _ now: Date) -> SearchRest {
        switch f.kind {
        case .rateLimited: return SearchRest(until: now.addingTimeInterval(Double(max(1, f.retryAfter ?? 60))), reason: "too_many")
        case .quota: return SearchRest(until: now.addingTimeInterval(900), reason: "no_more")
        case .turnedAway: return SearchRest(until: now.addingTimeInterval(900), reason: "turned_away")
        case .offline: return SearchRest(until: now, reason: "fault")
        default: return SearchRest(until: now.addingTimeInterval(900), reason: "fault")
        }
    }

    nonisolated static func titleOf(_ raw: String, _ url: String) -> String {
        let first = raw.components(separatedBy: .newlines).map { $0.trimmingCharacters(in: .whitespaces) }.first { $0.hasPrefix("# ") }
        if let first { return String(first.dropFirst(2)).trimmingCharacters(in: .whitespaces).prefix(200).description }
        return URL(string: url)?.host() ?? ""
    }

    nonisolated struct AddressSpan: Sendable {
        let range: Range<String.Index>
        let address: String
    }

    private nonisolated static let addressScan = try! NSRegularExpression(pattern: #"(?i)(?:https?://|(?<![A-Za-z0-9])www\.)[^\s<>"'`]+"#)

    /// Every http or https address in the text, also inside quotes, markdown links or after a colon.
    nonisolated static func addressSpans(_ text: String) -> [AddressSpan] {
        let ns = text as NSString
        var out: [AddressSpan] = []
        for m in addressScan.matches(in: text, range: NSRange(location: 0, length: ns.length)) {
            var s = ns.substring(with: m.range)
            var length = m.range.length
            while let c = s.last {
                if ".,;:!?'\"`\u{201c}\u{201d}\u{201e}\u{2018}\u{2019}".contains(c) { s.removeLast(); length -= 1; continue }
                let open: Character? = switch c { case ")": "("; case "]": "["; case "}": "{"; case ">": "<"; default: nil }
                if let open, s.count { $0 == c } > s.count { $0 == open } { s.removeLast(); length -= 1; continue }
                break
            }
            guard !s.isEmpty else { continue }
            let url = s.lowercased().hasPrefix("www.") ? "https://" + s : s
            if let u = URL(string: url), let scheme = u.scheme?.lowercased(), (scheme == "http" || scheme == "https"), let host = u.host, !host.isEmpty,
               let r = Range(NSRange(location: m.range.location, length: length), in: text) {
                out.append(AddressSpan(range: r, address: url))
            }
        }
        return out
    }

    /// Whether both addresses name the same page: host case and a final slash do not change it.
    nonisolated static func samePage(_ a: String, _ b: String) -> Bool {
        func key(_ raw: String) -> String? {
            let head = raw.trimmingCharacters(in: .whitespacesAndNewlines).components(separatedBy: "#").first ?? raw
            guard let c = URLComponents(string: head), let scheme = c.scheme?.lowercased(), let host = c.host?.lowercased() else { return nil }
            var path = c.percentEncodedPath
            while path.count > 1 && path.hasSuffix("/") { path.removeLast() }
            if path.isEmpty { path = "/" }
            var out = URLComponents(); out.scheme = scheme; out.host = host; out.port = c.port; out.percentEncodedPath = path; out.percentEncodedQuery = c.percentEncodedQuery
            return out.string
        }
        return key(a).flatMap { x in key(b).map { x == $0 } } ?? false
    }

    /// The address a question names: the first web address. Empty when it names none.
    nonisolated static func address(_ text: String) -> String { addressSpans(text).first?.address ?? "" }

    /// Up to three distinct http or https addresses in the text, in the order they appear.
    nonisolated static func addresses(_ text: String) -> [String] {
        var seen = Set<String>(), out: [String] = []
        for span in addressSpans(text) {
            if seen.insert(Citations.key(span.address)).inserted { out.append(span.address) }
            if out.count >= 3 { break }
        }
        return out
    }

    /// The text with every web address removed, also one joined to other characters.
    nonisolated static func withoutAddresses(_ text: String) -> String {
        let spans = addressSpans(text)
        if spans.isEmpty { return text.trimmingCharacters(in: .whitespacesAndNewlines) }
        var out = text
        for span in spans.reversed() { out.removeSubrange(span.range) }
        return out.split(separator: "\n", omittingEmptySubsequences: false)
            .map { $0.split(whereSeparator: \.isWhitespace).joined(separator: " ") }
            .filter { !$0.isEmpty }.joined(separator: "\n")
    }

    /// Cuts the text at most characters, or before an address that would cross the cut, so no address is cut in two.
    nonisolated static func cutWithoutSplit(_ text: String, _ most: Int) -> String {
        guard most >= 0 else { return "" }
        if text.count <= most { return text }
        let end = text.index(text.startIndex, offsetBy: most)
        if let crossing = addressSpans(text).first(where: { $0.range.lowerBound < end && $0.range.upperBound > end }) {
            return String(text[..<crossing.range.lowerBound]).trimmingCharacters(in: .whitespacesAndNewlines)
        }
        return String(text[..<end])
    }

    /// Whether the decision model says the words are the article, and a yes when it gave no answer.
    nonisolated static func article(_ said: Scored) -> Bool { (said.chance("article") ?? 1) >= articleAt }

    static func read(_ url: String, _ h: PageReadingHost? = nil, judge: Bool = true, allowReaderFallbacks: Bool? = nil, ephemeral: Bool? = nil) async throws -> Web.Page {
        if let p = await MapPlaces.page(url, near: { await (h ?? host)?.near($0) }) { return p }
        guard let host = h ?? host else { return try await Web.page(url, ephemeral: ephemeral ?? false) }
        let allowFallbacks = allowReaderFallbacks ?? host.allowReaderFallbacks
        let isEphemeral = ephemeral ?? host.ephemeral
        var refusal: PageAnswered?
        var emptyPage: Web.Page?
        var rejected = false
        var signInSeen = false, formSeen = false, judgeCalls = 0
        var wordsSeen = false, browserDidNotRun = false
        // Long running text that the check said no to.
        var held: Web.Page?, heldLength = articleLength - 1
        func note(_ p: Web.Page) {
            if p.signIn { signInSeen = true }
            if p.form, RunningText.of(p.text) < formLength { formSeen = true }
        }
        func unread() -> PageUnread {
            let why = refusal?.status == 401 ? PageUnread.signIn : refusal != nil ? PageUnread.refused : signInSeen ? PageUnread.signIn : formSeen && !(rejected && browserDidNotRun) ? PageUnread.form : browserDidNotRun ? PageUnread.noBrowser : rejected ? PageUnread.notArticle : PageUnread.nothing
            return PageUnread(url: url, why: why)
        }
        func end() throws -> Web.Page {
            guard let held else { throw unread() }
            return held
        }
        func judged(_ p: Web.Page) async -> Bool {
            guard judge else { return true }
            guard judgeCalls < 2 else { return false }
            judgeCalls += 1
            let ok = await host.article(url, p.title, p.text)
            if !ok {
                rejected = true
                let length = RunningText.of(p.text)
                if length > heldLength { held = p; held?.doubt = true; heldLength = length }
            }
            return ok
        }
        func spent() -> Bool { judge && judgeCalls >= 2 }
        do {
            let p = try await host.phone(url, ephemeral: isEphemeral)
            note(p)
            if Web.hasWords(p.text) || p.cut {
                wordsSeen = true
                if await judged(p) { return p }
            } else { emptyPage = p }
        } catch let e as PageAnswered where [401, 403, 429, 503].contains(e.status) {
            refusal = e
        } catch let e as PageAnswered {
            throw e
        } catch let e as ToolFault where (e.errorDescription ?? "").contains("could not be reached") {
            throw ToolFault("There is no site at this address, or the phone has no connection.")
        }
        if refusal == nil {
            let tried: BrowserOutcome
            do { tried = try await host.browser(url) }
            catch is CancellationError { throw CancellationError() }
            catch { tried = .didNotRun(why: "the browser could not open the page") }
            switch tried {
            case .words(let drawn):
                note(drawn)
                if Web.hasWords(drawn.text) || drawn.cut {
                    wordsSeen = true
                    if await judged(drawn) { return drawn }
                } else if drawn.signIn || drawn.form {
                    wordsSeen = true
                    return try end()
                } else if emptyPage == nil { emptyPage = drawn }
            case .nothing: break
            case .didNotRun: browserDidNotRun = true
            }
        }
        if refusal == nil, let emptyPage, signInSeen, !wordsSeen { return emptyPage }
        if refusal == nil, formSeen, !signInSeen, !wordsSeen, emptyPage != nil { throw unread() }
        if !host.isPublic(url) {
            if let refusal { throw refusal }
            if rejected { return try end() }
            if browserDidNotRun { throw unread() }
            return emptyPage ?? Web.Page(url: url, text: "")
        }
        if wordsSeen { return try end() }
        if refusal == nil && browserDidNotRun { throw unread() }
        if spent() { return try end() }
        if let clean = withoutQuery(url) {
            do {
                let p = try await host.phone(clean, ephemeral: isEphemeral)
                note(p)
                if Web.hasWords(p.text) || p.cut, await judged(p) { return p }
            } catch is CancellationError { throw CancellationError() }
            catch { }
            return try end()
        }
        guard allowFallbacks else { return try end() }
        let s = host.settings, now = host.now
        var rests = s.searchRests.filter { $0.value.until > now }
        var last = s.searchLast
        if host.kagiSignedIn() {
            if let text = await host.kagiRead(url), !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                let p = Web.Page(url: url, title: titleOf(text, url), text: text.trimmingCharacters(in: .whitespacesAndNewlines), readBy: KagiExtract.label)
                if await judged(p) { return p }
                if spent() { return try end() }
            }
        }
        for kind in readers() {
            if s.searchOff.contains(kind.id) { continue }
            if let r = rests[kind.id], r.until > now { continue }
            do {
                guard let text = try await host.freeRead(kind, url, ephemeral: isEphemeral), !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
                    throw SearchFault(why: "its answer had no words", kind: .fault)
                }
                rests[kind.id] = nil; last[kind.id] = .now
                host.saveRests(rests, last)
                let p = Web.Page(url: url, title: titleOf(text, url), text: text.trimmingCharacters(in: .whitespacesAndNewlines), readBy: kind.label)
                if await judged(p) { return p }
                if spent() { return try end() }
            } catch is CancellationError { throw CancellationError()
            } catch let e as PageUnread { throw e
            } catch {
                let f = (error as? SearchFault) ?? SearchFault(why: "it gave an error", kind: .fault)
                if f.offline { throw ToolFault("The web cannot be reached from this iPhone right now. Check the connection.") }
                rests[kind.id] = restOf(f, now)
                host.saveRests(rests, last)
            }
        }
        return try end()
    }

    // MARK: Pictures

    nonisolated static func visionAvail(_ caps: Caps) -> VisionAvail {
        if caps.visionKnown && !caps.vision { return .no }
        if caps.visionKnown && caps.vision { return .yes }
        return .unknown
    }

    nonisolated static func parseLook(_ raw: String) -> PictureLook? {
        var text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if text.hasPrefix("```json") { text.removeFirst(7) }
        if text.hasPrefix("```") { text.removeFirst(3) }
        if text.hasSuffix("```") { text.removeLast(3) }
        guard let a = text.firstIndex(of: "{"), let b = text.lastIndex(of: "}"), a < b else { return nil }
        guard let o = JSON.parse(String(text[a...b])) else { return nil }
        let kind = (o["kind"]?.text ?? "").trimmingCharacters(in: .whitespaces).lowercased()
        return PictureLook(kind: kind.isEmpty ? "other" : kind, say: o["say"]?.text ?? "", detail: o["detail"]?.text ?? "")
    }

    nonisolated static func lookPrompt(_ title: String, _ picture: Web.Picture, _ before: String) -> String {
        let t = title.trimmingCharacters(in: .whitespaces)
        let words = before.replacingOccurrences(of: #"\s+"#, with: " ", options: .regularExpression).trimmingCharacters(in: .whitespaces)
        return "Page: \(t.isEmpty ? "Untitled" : t)\nCaption: \(picture.caption.isEmpty ? "none" : picture.caption)\nAlt text: \(picture.alt.isEmpty ? "none" : picture.alt)\nText before it: \(String(words.suffix(300)))"
    }

    nonisolated static func toolLine(_ index: Int, _ picture: Web.Picture, _ look: PictureLook?) -> String {
        if let look, look.skip { return "" }
        let cap = picture.caption.isEmpty ? "none" : picture.caption
        if let look, !look.skip {
            var d = (look.detail.isEmpty ? look.say : look.detail).trimmingCharacters(in: .whitespaces)
            if !d.hasSuffix(".") && !d.hasSuffix("!") && !d.hasSuffix("?") { d += "." }
            return "[Picture \(index), a \(look.kind), described by your server: \(d) Caption on the page: \(cap). Address: \(picture.address)]"
        }
        let words = picture.words.isEmpty ? "a picture" : picture.words
        return "[Picture \(index), \(words). Address: \(picture.address)]"
    }

    nonisolated static func cardLine(_ kinds: [String], _ total: Int, _ avail: VisionAvail, _ looked: Int) -> String {
        if total <= 0 { return "" }
        if avail == .no { return "\(total) \(total == 1 ? "picture" : "pictures") not described: your server has no model that looks at pictures" }
        if looked <= 0 { return "" }
        if !kinds.isEmpty && kinds.allSatisfy({ $0 == "chart" }) { return "\(looked) \(looked == 1 ? "chart" : "charts") described by your server" }
        return "\(looked) \(looked == 1 ? "picture" : "pictures") described by your server"
    }

    nonisolated static func noVisionLine(_ count: Int) -> String {
        "This page has \(count) \(count == 1 ? "picture" : "pictures"). \(noVisionTail)"
    }

    nonisolated static func chosen(_ pictures: [Web.Picture], _ text: String, _ parts: Set<Int>?) -> [Web.Picture] {
        if pictures.isEmpty { return [] }
        func rank(_ p: Web.Picture) -> Int { p.figure ? 2 : (!p.caption.isEmpty ? 1 : 0) }
        func ordered(_ list: [Web.Picture]) -> [Web.Picture] {
            list.enumerated().sorted { a, b in rank(a.element) == rank(b.element) ? a.offset < b.offset : rank(a.element) > rank(b.element) }.map(\.element)
        }
        if parts == nil || parts!.isEmpty || (parts!.count == 1 && parts!.first == 0) { return Array(ordered(pictures).prefix(PagePictures.limit)) }
        let pages = LongText(text, size: 1_000).parts
        var out: [Web.Picture] = []
        for part in parts!.sorted() {
            if part < 0 || part >= pages.count { continue }
            let partText = pages[part].replacingOccurrences(of: " ", with: "")
            let inPart = pictures.filter { partText.contains("](\($0.address.replacingOccurrences(of: " ", with: "")))") }
            let use = (inPart.isEmpty && part == parts!.min()) ? pictures : inPart
            for p in ordered(use).prefix(PagePictures.limit) where !out.contains(where: { $0.address == p.address }) { out.append(p) }
        }
        return out
    }

    private nonisolated static func textBefore(_ text: String, _ address: String) -> String {
        guard let r = text.range(of: "](\(address))") else { return "" }
        let prefix = String(text[..<r.lowerBound])
        return String(prefix.suffix(300))
    }

    static func lookOne(_ host: PageReadingHost, _ page: Web.Page, _ pic: Web.Picture, _ model: String) async -> PictureLook? {
        if let c = picture(pic.address) { return PictureLook(kind: c.kind, say: c.say, detail: c.detail) }
        guard let bytes = await host.image(pic.address), let jpeg = await host.prepareImage(bytes) else { return nil }
        let prompt = lookPrompt(page.title, pic, textBefore(page.text, pic.address))
        let raw: String
        do { raw = try await host.look(model, lookSystem, prompt, jpeg) } catch is CancellationError { return nil } catch let e as ServerError where PhotoRefusal.told(e) {
            host.refusedPhoto(model); return nil
        } catch { return nil }
        guard let look = parseLook(raw) else { return nil }
        if !look.skip {
            let h = URL(string: pic.address)?.host()?.replacingOccurrences(of: "www.", with: "") ?? ""
            keepPicture(KeptPicture(address: pic.address, host: h, kind: look.kind, say: look.say, detail: look.detail, jpeg: jpeg, at: .now))
        }
        return look
    }
}

/// A page whose words are only a form or a dialog, or that turned the phone away, and no reader gave its main content.
nonisolated struct PageUnread: Error, Told {
    static let refused = "The page turned the phone away."
    static let signIn = "It needs a sign-in."
    static let nothing = "The page had no readable text."
    static let form = "The page holds only a form, not the article."
    static let notArticle = "The page had words, but they did not look like its main content."
    static let noBrowser = "The page needs a browser, and the phone could not open it just now."
    let url: String
    let why: String
    init(url: String = "", why: String = PageUnread.nothing) { self.url = url; self.why = why }
    var errorDescription: String? { url.isEmpty ? "Could not read the page. \(why)" : WebPages.couldNot(url, why: why) }
}

@MainActor enum PagePictures {
    nonisolated static let limit = 6, atOnce = 3, longEdge = 1_280
    nonisolated static let maxBytes = 8_000_000, bound: TimeInterval = 30

    nonisolated private static let md = try! NSRegularExpression(pattern: #"(?m)^\s*!\[[^\]]*\]\(([^\s)]+)\)\s*$"#)

    nonisolated static func modelText(_ text: String, _ pictures: [Web.Picture], _ looks: [String: PictureLook], _ described: Set<String>) -> String {
        let ns = text as NSString
        let ms = md.matches(in: text, range: NSRange(location: 0, length: ns.length))
        var edits: [(NSRange, String)] = []
        for (idx, m) in ms.enumerated() {
            let addr = ns.substring(with: m.range(at: 1))
            guard let pic = pictures.first(where: { $0.address == addr }) else { continue }
            let look = looks[addr]
            let line: String
            if let look, look.skip { line = "" }
            else { line = PageReading.toolLine(idx + 1, pic, described.contains(addr) ? look : nil) }
            edits.append((m.range, line))
        }
        var out = text
        for (range, line) in edits.reversed() { out = (out as NSString).replacingCharacters(in: range, with: line) }
        return out.replacingOccurrences(of: #"\n{3,}"#, with: "\n\n", options: .regularExpression).trimmingCharacters(in: .whitespacesAndNewlines)
    }

    nonisolated static func speech(_ picture: Web.Picture, _ look: PictureLook?) -> String {
        if let look {
            if look.skip { return "" }
            if !look.say.isEmpty { return look.say }
            if !look.detail.isEmpty { return look.detail }
        }
        let words = picture.words
        if words.isEmpty { return "" }
        return "A picture, with the caption: \(words.hasSuffix(".") ? String(words.dropLast()) : words)."
    }
}

/// The app's host for page reading. Installed once by AppModel.
@MainActor final class AppPageHost: PageReadingHost {
    weak var app: AppModel?
    init(_ app: AppModel) { self.app = app }
    var settings: Settings { app?.settings ?? Settings() }
    func saveRests(_ rests: [String: SearchRest], _ last: [String: Date]) { app?.settings.searchRests = rests; app?.settings.searchLast = last }
    func caps() -> Caps {
        guard let app else { return Caps() }
        var c = app.caps
        if !c.vision, let v = app.list?.models.first(where: { $0.id == "vision" && $0.kind == Job.chat.kind && $0.vision != false }) { _ = v; c.vision = true; c.visionKnown = true }
        return c
    }
    func looker() -> String {
        guard let app else { return "" }
        let chat = app.model(.chat)
        if app.caps.vision { return chat }
        if let l = app.list, l.models.contains(where: { $0.id == "vision" && $0.kind == Job.chat.kind && $0.vision != false }) { return "vision" }
        return chat
    }
    func look(_ model: String, _ system: String, _ user: String, _ jpeg: Data) async throws -> String {
        guard let app else { return "" }
        let msgs = [Prompt.message(.system, system), Prompt.userPhotos(user, [jpeg.base64EncodedString()])]
        var said = ""
        for try await e in app.server.chat(ChatRequest(model: model, messages: msgs, session: "page-picture", maxOut: 600, aside: true)) { said.collect(e) }
        return said.trimmingCharacters(in: .whitespacesAndNewlines)
    }
    func refusedPhoto(_ model: String) { app?.refusedPhoto(model) }
    func image(_ url: String) async -> Data? { try? await WebPicture.fetch(url, most: PagePictures.maxBytes) }
    func freeRead(_ kind: SearchKind, _ url: String, ephemeral: Bool) async throws -> String? {
        let l = PageReading.login(kind, settings)
        return try await PageReaders.read(kind, url: l.url, key: l.key, target: url, ephemeral: ephemeral)
    }
    func phone(_ url: String) async throws -> Web.Page { try await Web.page(url) }
    func phone(_ url: String, ephemeral: Bool) async throws -> Web.Page { try await Web.page(url, ephemeral: ephemeral) }
    /// The page as the app's own browser draws it, after its scripts run. Tests put their own here.
    var draw: @MainActor (String) async throws -> BrowserOutcome = { url in
        guard let u = URL(string: url) else { return .didNotRun(why: "bad address") }
        return try await DrawnPage.shared.read(u, most: Web.most)
    }
    func browser(_ url: String) async throws -> BrowserOutcome { try await draw(url) }
    func article(_ url: String, _ title: String, _ text: String) async -> Bool {
        guard let app else { return true }
        let state = JSON.object([.init("url", .string(url)), .init("title", .string(title)), .init("text", .string(RunningText.best(text, PageReading.articleChars)))])
        let said = await app.decide([Question(name: "article", words: PageReading.articleQuestion)], state, seconds: 1.5)
        return PageReading.article(said)
    }
}

/// A loaded picture as an image at most this many pixels on its long side.
nonisolated extension Pictures {
    static func loadData(_ data: Data, _ most: CGFloat) async -> UIImage? { small(data, most) }
}
