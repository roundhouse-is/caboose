import Foundation

/// `web_fetch`. A page that fits is returned whole. Of a long one the start comes with the headings of the rest, and the model asks for a
/// passage or for parts. The last pages stay in memory for that, and only there. The texts and their tests are those of the Android app.
enum WebPages {
    nonisolated static let name = "web_fetch"
    static let results = "Error: this is the results page of a search site. Use web_search. If that does not answer, say so: a results page is no source."
    /// Small, so that a small window gets whole ones. The same for every model, since a chat can change its model.
    nonisolated private static let part = 1_000
    /// A passage, not a page: more would push out what people said.
    nonisolated private static let found = 6_000

    private static var seen: [(url: String, page: Web.Page, at: Date)] = []
    private static func keep(_ url: String, _ p: Web.Page) {
        seen.removeAll { $0.url == url || $0.url == p.url || $0.at < .now - 1_800 }
        // The address after a redirect is the one that the model is shown.
        for u in Set([url, p.url]) { seen.append((u, p, .now)) }
        while seen.count > 2, seen.reduce(0, { $0 + $1.page.text.utf8.count }) > 6_000_000 { seen.removeFirst() }
    }

    /// Reading on is many steps of one size, so it gets half the window. A first look at a page is not.
    static func rounds(_ c: ToolCall, _ b: Budget) -> Int {
        guard c.name == name, let a = Arguments(c.arguments), !(a.text("search") + a.text("parts")).isEmpty else { return 0 }
        return b.steps(of: b.pageChars)
    }

    static func read(_ address: String, search: String, parts: String, room: Int, host: PageReadingHost? = nil, allowReaderFallbacks: Bool? = nil, ephemeral: Bool? = nil, onRead: (String) -> Void = { _ in }, onPage: (Web.Page) -> Void = { _ in }) async throws -> String {
        // What stands after the mark is a place on the page, which on a map is all there is.
        let url = MapPlaces.isMap(address) ? address : String(address.prefix { $0 != "#" })
        // Without a place to look for, the page is wanted as it is now.
        if !(search + parts).isEmpty, let had = seen.last(where: { $0.url == url && $0.at > .now - 1_800 }) {
            if !had.page.readBy.isEmpty { onRead(PageReading.sourceLine(had.page.readBy)) }
            return await withLooks(had.page, search, parts, room, host: host)
        }
        let p = try await PageReading.read(url, host, allowReaderFallbacks: allowReaderFallbacks, ephemeral: ephemeral)
        keep(url, p)
        if !p.readBy.isEmpty { onRead(PageReading.sourceLine(p.readBy)) }
        onPage(p)
        let shown = await withLooks(p, search, parts, room, host: host)
        // The same parser as import decides; no words are matched.
        return (search + parts).isEmpty && SetUpLink.skillName(p.text) != nil ? shown + "\n\n" + SetUpLink.pageLine : shown
    }

    @MainActor private static func withLooks(_ p: Web.Page, _ search: String, _ parts: String, _ room: Int, host h: PageReadingHost?) async -> String {
        let host = h ?? PageReading.host
        let caps = host?.caps() ?? Caps()
        let avail = PageReading.visionAvail(caps)
        let selected: Set<Int>? = !search.isEmpty || !parts.isEmpty || p.cut ? selectedParts(p, search, parts) : nil
        let picks = PageReading.chosen(p.pictures, p.text, selected)
        var looks: [String: PictureLook] = [:]
        var described = Set<String>()
        if !picks.isEmpty, avail != .no, let host {
            let model = host.looker()
            let start = Date.now
            let use = Array(picks.prefix(PagePictures.limit))
            var i = 0
            while i < use.count, Date.now.timeIntervalSince(start) < PagePictures.bound {
                let batch = Array(use[i..<min(i + PagePictures.atOnce, use.count)])
                var tasks: [Task<(String, PictureLook?), Never>] = []
                for pic in batch {
                    tasks.append(Task { @MainActor in (pic.address, await PageReading.lookOne(host, p, pic, model)) })
                }
                for t in tasks {
                    let (addr, look) = await t.value
                    guard let look else { continue }
                    looks[addr] = look
                    if !look.skip { described.insert(addr) }
                }
                i += PagePictures.atOnce
            }
        }
        let effective: VisionAvail = (avail == .no || (avail == .unknown && !picks.isEmpty && described.isEmpty)) ? .no : avail
        return await show(p, search, parts, room, looks: looks, described: described, vision: effective, chosen: picks.count)
    }

    nonisolated private static func selectedParts(_ p: Web.Page, _ search: String, _ parts: String) -> Set<Int> {
        let t = LongText(p.text, more: p.cut, size: part)
        if !search.isEmpty {
            let hits = WordSearch.find(t.parts, search, 12).map(\.part).reduce(into: [Int]()) { if !$0.contains($1) { $0.append($1) } }
            if hits.isEmpty { return [] }
            return Set(([hits[0], hits[0] + 1] + hits.dropFirst()).filter { t.parts.indices.contains($0) })
        }
        if !parts.isEmpty { return Set(t.numbers(parts).map { $0 - 1 }) }
        return []
    }

    @concurrent nonisolated static func show(_ p: Web.Page, _ search: String, _ parts: String, _ room: Int, looks: [String: PictureLook] = [:], described: Set<String> = [], vision: VisionAvail = .unknown, chosen: Int? = nil) async -> String {
        let chosenCount = chosen ?? p.pictures.count
        let shownText = p.text.contains("![") ? PagePictures.modelText(p.text, p.pictures, looks, described) : p.text
        let page = Web.Page(url: p.url, title: p.title, text: Web.withContact(shownText, p.contact), links: p.links, cut: p.cut, why: p.why, pictures: p.pictures, readBy: p.readBy)
        var note: String
        if p.pictures.isEmpty { note = "" }
        else if vision == .no { note = "\n\n" + PageReading.noVisionLine(chosenCount > 0 ? chosenCount : p.pictures.count) }
        else if p.pictures.count > PagePictures.limit || (chosenCount > 0 && p.pictures.count > chosenCount) { note = "\n\n\(PageReading.morePictures)." }
        else { note = "" }
        if p.doubt { note += "\n\n" + PageReading.doubt }
        if p.paid { note += "\n\n" + PageReading.paid }
        let more = beside(p, search, room / 5)
        if page.text.isEmpty, !page.cut { return Web.render(page) + whyEmpty(page) + "\n\nThis page has no text of its own." + note }
        let whole = Web.render(page)
        if !page.cut, whole.utf16.count <= room { return whole + more + note }
        let t = LongText(page.text, more: page.cut, size: part)
        let head = (page.title.isEmpty ? "" : "Title: \(page.title.prefix(200))\n") + "URL: \(page.url)\n\n", left = room - head.utf16.count
        if !search.isEmpty {
            let hits = WordSearch.find(t.parts, search, 12).map(\.part).reduce(into: [Int]()) { if !$0.contains($1) { $0.append($1) } }
            if hits.isEmpty, !more.isEmpty { return head + more.trimmingCharacters(in: .whitespacesAndNewlines) + note }
            guard let best = hits.first else { return head + "Nothing found for these words. Try other words in the language of the page, or read parts of it. It has \(t.total)." + headings(t, 0, room / 2) + note }
            // What follows the best place belongs to it more often than the next best place does.
            return head + fill(t, [best, best + 1] + hits.dropFirst(), min(room, found) - head.utf16.count) + note
        }
        if !parts.isEmpty {
            let want = t.numbers(parts)
            return want.isEmpty ? "Error: this page has parts 1 to \(t.parts.count)." : head + fill(t, want.map { $0 - 1 }, left) + note
        }
        let links = Web.links(page), extra = links.utf16.count <= room / 5 ? links : ""
        return head + fill(t, Array(t.parts.indices), left - extra.utf16.count, ahead: room / 5) + extra + more + note
    }

    /// What of the words outside the main part speaks of `search`, or, without one, that there are such words.
    nonisolated private static func beside(_ p: Web.Page, _ search: String, _ room: Int) -> String {
        if search.isEmpty { return RunningText.of(p.beside) >= besideLeast ? "\n\n" + PageReading.beside : "" }
        let t = LongText(p.beside, more: false, size: part)
        let hits = WordSearch.find(t.parts, search, 12).map(\.part).reduce(into: [Int]()) { if !$0.contains($1) { $0.append($1) } }.prefix(2)
        return hits.isEmpty ? "" : "\n\nBeside the main part of the page:\n" + hits.sorted().map { t.parts[$0] }.joined(separator: "\n").prefix(room)
    }
    /// Shorter than this it is a line of a footer.
    nonisolated private static let besideLeast = 400

    /// The page could not be read, and no reader could get it. One line for the model: search results are not this page.
    nonisolated static func couldNot(_ url: String, why: String = "") -> String {
        "Could not read the page at \(url)" + (why.isEmpty ? "" : ": \(why.trimmingCharacters(in: CharacterSet(charactersIn: ".")))") +
            ". Search results are not this page and must not be presented as it. Say one short sentence; the card offers Open in browser."
    }

    /// Only a debug build tells the model why a page drawn by its scripts gave nothing, so that a test that fails names it.
    nonisolated private static func whyEmpty(_ p: Web.Page) -> String {
        #if DEBUG
        p.why.isEmpty ? "" : "\n\nNot drawn: \(p.why)"
        #else
        ""
        #endif
    }

    nonisolated private static let goOn = " The rest is left out. To go on, call \(name) with this url and search (words to find) or parts (like 5 or 3-9)."

    /// As many of the parts `want`, the first ones first, as fit in `room`, in the order of the page. `ahead` is the room for the headings of
    /// what comes after them.
    nonisolated private static func fill(_ t: LongText, _ want: [Int], _ room: Int, ahead: Int = 0) -> String {
        let left = room - goOn.utf16.count - 80 - ahead
        var got: [Int: String] = [:], used = 0
        for i in want where t.parts.indices.contains(i) && got[i] == nil {
            let one = "[part \(i + 1)]\n\(t.parts[i])", n = one.utf16.count
            if used + n + 1 > left { if got.isEmpty { got[i] = one.prefix(max(left, 200)) + "…" }; break }
            got[i] = one; used += n + 1
        }
        let at = got.keys.sorted()
        return "\(LongText.names(at.map { $0 + 1 }, "Part")) of \(t.total)." + (got.count < t.total ? goOn : "") + (ahead > 0 ? headings(t, (at.last ?? 0) + 1, ahead) : "") + "\n\n" + at.map { got[$0]! }.joined(separator: "\n")
    }

    /// The headings from part `from` on, with their parts. The small ones are left out first, then every second one, and so on.
    nonisolated private static func headings(_ t: LongText, _ from: Int, _ most: Int) -> String {
        let all = t.parts.enumerated().dropFirst(from).flatMap { i, p in p.split(separator: "\n").filter { $0.hasPrefix("#") }.map { (i + 1, $0) } }
        let some = all.filter { !$0.1.hasPrefix("###") }, big = some.isEmpty ? all : some
        func list(_ l: [(Int, Substring)]) -> String { l.map { "\n\($0.0): " + $0.1.drop { $0 == "#" || $0 == " " }.prefix(60) }.joined() }
        let tries = [all, big] + (2...41).map { n in big.enumerated().filter { $0.offset % n == 0 }.map(\.element) }
        guard let fits = tries.lazy.map(list).first(where: { $0.utf16.count + 30 <= most }), !fits.isEmpty else { return "" }
        return "\n\nHeadings, with their part:" + fits
    }
}
