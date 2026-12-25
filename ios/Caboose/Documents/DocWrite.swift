import Foundation

/// `document_write`. `DocTurn` answers its calls, because nothing else has a chat to put a document in. The words for the model are those
/// of the Android app.
enum DocWrite {
    nonisolated static let name = "document_write"
    nonisolated static let most = 200_000
    /// New documents in one answer.
    static let mostNew = 3

    static let description = "Write or change a document to keep, send or print. Only when the result is one: a report, plan, letter, list or table the user will use again. "
        + "Answer questions in the chat, long answers too. Put [brackets] where a detail is missing, do not ask first. Afterwards say in one or two sentences what it holds, do not repeat it."
    static let schema: JSON = {
        func words(_ d: String) -> JSON { .obj(("type", .string("string")), ("description", .string(d))) }
        let bare = JSON.obj(("type", .string("string")))
        return .obj(("type", .string("object")), ("properties", .obj(
            ("name", words("Title, in the language of the user. The name of an existing document changes that one")),
            ("about", words("One line on what it holds")),
            ("kind", .obj(("type", .string("string")), ("description", .string("markdown if left out. text is for code. html is a page with a look of its own, such as an invitation: style inside, any width, no script, no form or button, nothing from the web. Colours of the app: var(--bg), var(--surface), var(--text), var(--accent)")), ("enum", .array(["markdown", "csv", "text", "html"].map(JSON.string))))),
            ("text", words("The whole text. Leave out to change a part. Items to tick: - [ ] item. A chart: a code block named chart with {\"kind\":\"bar\",\"x\":[names],\"series\":[{\"name\":\"\",\"y\":[numbers]}]}")),
            ("change", .obj(("type", .string("array")), ("description", .string("Changes to an existing document. put is the new text. find: the words it replaces, copied exactly. part: the heading whose text it replaces. Neither: added at the end")),
                            ("items", .obj(("type", .string("object")), ("properties", .obj(("find", bare), ("part", bare), ("put", bare))), ("required", .array([.string("put")])))))))),
            ("required", .array([.string("name")])))
    }()

    /// The call as it goes back to the server: one that was cut off is no JSON, and servers refuse a history with it.
    static func sent(_ c: ToolCall) -> ToolCall {
        guard c.name == name, JSON.parse(c.arguments)?.fields == nil, let read = DocCall.read(c.arguments) else { return c }
        return ToolCall(id: c.id, name: c.name, arguments: read.json.encoded)
    }
    /// The call without its texts, for the list of steps: the card shows them.
    nonisolated static func shown(_ arguments: String) -> String {
        guard let c = DocCall.read(arguments) else { return "{}" }
        return JSON.object([.init("name", .string(c.name))] + (c.changes.isEmpty ? [] : [.init("changes", .int(c.changes.count))])).encoded
    }
    /// A text that grows part by part is many steps of one size, like reading a page.
    static func rounds(_ tool: String, _ b: Budget) -> Int { tool == name ? b.steps(of: b.maxOut * 36 / 10) : 0 }
}

/// The card of a document in the thread, as its message keeps it.
nonisolated struct DocCard: Codable, Equatable {
    var doc: UUID, name: String, about = "", version = 1, whole = true
    static func of(_ e: Entry) -> DocCard? { e.kind == .document ? of(e.text) : nil }
    nonisolated static func of(_ text: String) -> DocCard? { try? JSONDecoder().decode(DocCard.self, from: Data(text.utf8)) }
    var kept: String { (try? JSONEncoder().encode(self)).map { String(decoding: $0, as: UTF8.self) } ?? "" }
    var line: String { [version > 1 ? "Version \(version)" : "", whole ? "" : "Not finished", about].filter { !$0.isEmpty }.joined(separator: ". ") }
}

/// A document as an answer is writing it. `key` is that of the call, `doc` the document once there is one.
struct DocLive: Equatable {
    enum State { case writing, changing, done, cut }
    var key: String, name: String, about = "", kind = DocKind.markdown, text = "", doc: UUID?, version = 0, state = State.writing
    var busy: Bool { state == .writing || state == .changing }
    var line: String {
        switch state {
        case .writing: let p = Self.pages(kind.words(text).count); return p.isEmpty ? "Writing" : "Writing, \(p)"
        case .changing: return "Changing"
        case .done, .cut: return DocCard(doc: UUID(), name: name, about: about, version: version, whole: state == .done).line
        }
    }
    /// How long it is on paper, with about 2,500 characters on a page.
    static func pages(_ chars: Int) -> String { let n = (chars + 1_250) / 2_500; return chars < 1_875 ? "" : n < 2 ? "about 1 page" : "about \(n) pages" }
}

/// The documents of one answer. Everything one answer does to a document is one version of it.
final class DocTurn {
    /// `live` takes the place of what was shown; it has no name when nothing is to be shown.
    struct Out { var result: String, live: DocLive, ok = true }

    private let chat: Chat
    /// Those whose answer is being written a second time: a new text takes the place of one of them, also under another name.
    private let again: [UUID]
    /// The version of each document that this answer wrote.
    private var touched: [(doc: Document, number: Int)] = []
    private var made = 0, faults = 0
    /// Text that belongs in the chat, because no document came of it, by the name of the document it was for.
    private var spilled: [(name: String, text: String)] = []

    init(_ chat: Chat, again: [UUID] = []) { self.chat = chat; self.again = again }

    // MARK: Its links

    /// Writes the addresses in a text that no real source gave as plain words, see `AnswerLinks`. Those of the last text, what the document had, stay.
    var judge: (DocKind, String, String) async -> String = { _, t, _ in t }
    /// In the others nothing is a link.
    private static let linked: Set<DocKind> = [.markdown, .web]
    /// The last call had addresses that became plain words.
    private var plainLinks = false
    static let plainLinksNote = " An address in it that no search, page or message of this chat gave is written as plain text, not as a link."
    private func judged(_ c: DocCall) async -> DocCall {
        let had = find(c.name) ?? (chat.papers.count == 1 ? chat.papers[0] : nil), was = had?.newest?.text ?? ""
        var c = c
        if let t = c.text {
            if let kind = c.kind, Self.linked.contains(kind) { c.text = await judge(kind, t, was) }
            return c
        }
        guard let kind = had?.kind, Self.linked.contains(kind) else { return c }
        for i in c.changes.indices {
            switch c.changes[i] {
            // The model may look for its own words of before, which the document has without their address.
            case .find(let f, let put): c.changes[i] = .find(was.contains(f) ? f : await judge(kind, f, was), put: await judge(kind, put, was))
            case .part(let p, let put): c.changes[i] = .part(p, put: await judge(kind, put, was))
            case .end(let put): c.changes[i] = .end(put: await judge(kind, put, was))
            }
        }
        return c
    }

    // MARK: While it is written

    private struct Draft { var arguments = "", told = ContinuousClock.Instant.now - .seconds(1) }
    private var drafts: [Int: Draft] = [:], round = 0
    /// A new request. What an earlier one left unfinished was tried again or is in a call by now.
    func next() { round += 1; drafts = [:] }

    /// More of the call `index`. Returns what to show, not more often than somebody can read.
    func write(_ index: Int, _ delta: String) -> DocLive? {
        drafts[index, default: Draft()].arguments += delta
        let now = ContinuousClock.now
        guard let d = drafts[index], now - d.told >= .milliseconds(250), let c = DocCall.read(d.arguments), !c.name.isEmpty, c.text != nil || !c.changes.isEmpty else { return nil }
        drafts[index]?.told = now
        return DocLive(key: "\(round).\(index)", name: c.name, about: c.about, kind: c.kind ?? .markdown, text: settled(c.text ?? ""), doc: find(c.name)?.id, state: c.text == nil ? .changing : .writing)
    }
    /// The answer was stopped in the middle of a call. What is there of a new document is kept; one that exists stays as it was.
    private func stop() async {
        let left = drafts.sorted { $0.key < $1.key }.compactMap { DocCall.read($0.value.arguments) }
        drafts = [:]
        for c in left where c.fault == nil && !c.name.isEmpty && made < DocWrite.mostNew && find(c.name) == nil {
            // Less than this is no document yet.
            if let t = c.text, t.count >= 200 {
                let kind = c.kind ?? .markdown, kept = c.closed ? t : DocEdit.cutBack(t, kind)
                create(c, settled(Self.linked.contains(kind) ? await judge(kind, kept, "") : kept))
            }
        }
    }

    // MARK: A call

    func handle(_ index: Int, _ arguments: String) async -> Out {
        let key = "\(round).\(index)"
        drafts[index] = nil
        guard let sent = DocCall.read(arguments) else { return fault("the arguments were not valid JSON.", nil, nil, key) }
        let c = await judged(sent)
        plainLinks = c.text != sent.text || c.changes != sent.changes
        let o = take(c, key)
        if o.ok { spilled.removeAll { Self.same($0.name, c.name) } }
        return o
    }
    private func take(_ c: DocCall, _ key: String) -> Out {
        if let f = c.fault { return fault("\(f).", c, nil, key) }
        let old = find(c.name)
        if let given = c.text {
            if c.name.isEmpty { return fault("name is needed.", c, nil, key) }
            let kind = c.kind ?? .markdown, text = settled(c.closed ? given : DocEdit.cutBack(given, kind))
            if let why = refusal(kind, text, c.closed, was: old?.newest) { return fault(why, c, nil, key) }
            guard let doc = old ?? chat.papers.last(where: { d in again.contains(d.id) && !touched.contains { $0.doc === d } }) else {
                if made >= DocWrite.mostNew { return fault("an answer can make \(DocWrite.mostNew) documents.", c, nil, key) }
                return done(key, create(c, text), "Saved", c.closed)
            }
            doc.name = c.name; doc.kindName = kind.rawValue
            if !c.about.isEmpty { doc.about = c.about }
            return done(key, change(doc, text, c.closed), "Changed", c.closed)
        }
        let all = chat.papers
        guard let doc = old ?? (all.count == 1 ? all[0] : nil) else {
            return fault("no document \"\(c.name)\" in this chat." + (all.isEmpty ? " Give its whole text to make it." : " There are: \(all.map { "\"\($0.name)\"" }.joined(separator: ", "))."), c, nil, key)
        }
        guard let was = doc.newest else { return fault("\"\(doc.name)\" has no text. Give the whole text.", c, doc, key) }
        // The last change of a call that was cut off may have half of its words.
        var changes = c.changes
        if !c.closed, let last = changes.popLast(), case .end(let put) = last { changes.append(.end(put: DocEdit.cutBack(put, doc.kind))) }
        if changes.isEmpty { return fault("the call was cut off before its end. Send a smaller change.", c, doc, key) }
        switch DocEdit.apply(was.text, doc.kind, changes) {
        case .fault(let line): return fault("\(line) Nothing was changed.", c, doc, key)
        case .done(was.text): return Out(result: "\"\(doc.name)\" already says this. Nothing was changed.", live: live(key, doc, was))
        case .done(let new):
            let text = settled(new)
            if let why = refusal(doc.kind, text, c.closed, was: was) { return fault("\(why) Nothing was changed.", c, doc, key) }
            if !c.about.isEmpty { doc.about = c.about }
            return done(key, change(doc, text, c.closed), "Changed", c.closed)
        }
    }
    /// Why a web page cannot be shown. Nil for one that can and for every other kind.
    private func refusal(_ kind: DocKind, _ text: String, _ closed: Bool, was: DocVersion?) -> String? {
        guard kind == .web, closed else { return nil }
        // One that it showed before may be deleted by now, which is no fault of this change.
        let known = Set(DocPictures.of(chat) + DocPictures.used(was?.text ?? ""))
        return PageSource(html: text, title: "", pictures: Dictionary(uniqueKeysWithValues: known.map { ($0, PagePicture(mime: "", bytes: Data())) })).refusal
    }
    private func settled(_ text: String) -> String { text.contains(DocPictures.scheme) ? DocPictures.settle(text, DocPictures.of(chat)) : text }
    private func live(_ key: String, _ d: Document, _ v: DocVersion) -> DocLive {
        DocLive(key: key, name: d.name, about: d.about, kind: d.kind, text: v.text, doc: d.id, version: v.number, state: v.whole ? .done : .cut)
    }
    private func done(_ key: String, _ d: Document, _ did: String, _ closed: Bool) -> Out {
        let v = d.newest!
        let end = closed ? "The user sees it as a card. Say in one or two sentences \(v.number == 1 ? "what it holds" : "what changed"), do not repeat the text."
            : "The call was too long and was cut off. The text now ends with: \"\(DocRead.end(v.text))\". Write the rest from there with change and only put, in shorter calls."
        return Out(result: "\(did) \"\(d.name)\", version \(v.number), \(v.text.count) characters.\(d.kind == .web && closed ? DocWeb.missing(v.text) : "")\(plainLinks ? Self.plainLinksNote : "") \(end)", live: live(key, d, v))
    }
    /// The model gets one more try. After that the text it wrote stands in the chat, so that nothing is lost.
    private func fault(_ why: String, _ c: DocCall?, _ doc: Document?, _ key: String) -> Out {
        func out(_ more: String = "") -> Out { Out(result: "Error: \(why)\(more)", live: DocLive(key: key, name: "", doc: doc?.id, state: .cut), ok: false) }
        faults += 1
        guard faults > 1, let c else { return out() }
        // The document is still there, so nothing is lost and another try costs nothing.
        if c.text == nil, doc != nil { return out(" Or write the whole part again with part and put.") }
        let text = (c.text ?? c.changes.map(\.put).joined(separator: "\n\n")).trimmingCharacters(in: .whitespacesAndNewlines)
        if text.isEmpty { return out() }
        spilled.removeAll { Self.same($0.name, c.name) }
        spilled.append((c.name, text))
        return out(" The text stands in the chat instead. Do not repeat it.")
    }

    @discardableResult private func create(_ c: DocCall, _ text: String) -> Document {
        made += 1
        let d = Document(name: c.name, about: c.about, kind: c.kind ?? .markdown)
        chat.modelContext?.insert(d)
        d.chat = chat
        return change(d, text, c.closed)
    }
    @discardableResult private func change(_ d: Document, _ text: String, _ whole: Bool) -> Document {
        // The second call of one answer goes on with the version of the first.
        if let top = d.newest, touched.contains(where: { $0.doc === d && $0.number == top.number }) {
            top.text = text; top.whole = whole; top.created = .now; d.changed = .now
        } else {
            let v = d.add(text, whole: whole)
            touched.removeAll { $0.doc === d }
            touched.append((d, v.number))
        }
        try? chat.modelContext?.save()
        return d
    }

    static func same(_ a: String, _ b: String) -> Bool {
        func plain(_ s: String) -> String { s.split(whereSeparator: \.isWhitespace).joined(separator: " ").trimmingCharacters(in: CharacterSet(charactersIn: "\"'")).lowercased() }
        return plain(a) == plain(b)
    }
    private func find(_ name: String) -> Document? { Self.find(name, chat.papers) }
    static func find(_ name: String, _ all: [Document]) -> Document? { all.last { same($0.name, name) } }

    /// However the answer ended: one card for each document it wrote or changed, and the texts that could not be stored.
    func close() async -> (cards: [DocCard], text: String) {
        await stop()
        // In the chat they are words of an answer, whatever they were in the document.
        var left: [String] = []
        for s in spilled { left.append(await judge(.markdown, s.text, "")) }
        return (touched.compactMap { t in t.doc.newest.map { DocCard(doc: t.doc.id, name: t.doc.name, about: t.doc.about, version: $0.number, whole: $0.whole) } }, left.joined(separator: "\n\n"))
    }
}
