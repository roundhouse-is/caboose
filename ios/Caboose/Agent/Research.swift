import Foundation

/// What one run may use at most.
nonisolated struct ResearchBudget {
    var queries = ResearchPlan.most, perQuery = 2, sources = 8, atOnce = 3
    /// At work, so a pause does not count. The second is kept back for the report.
    var seconds = 300.0, writing = 90.0
    var tokens = 120_000, pageChars = 6_000, noteChars = 1_400
    var avenuesPerLine = 3
    var words: String { "Up to \(Int(seconds) / 60) min, from up to \(sources) sources." }
}

/// How far a run has come. It is kept with its card as it grows, so that a run that iOS ended goes on from here and asks for nothing twice.
nonisolated struct ResearchNotes: Codable, Equatable {
    struct Page: Codable, Equatable { var url: String, title: String }
    struct Search: Codable, Equatable { var pages: [Page] = [], wikipedia = false, failed = false }
    struct Source: Codable, Equatable {
        enum Why: String, Codable { case nothing, enough }
        var page: Page
        /// One of these three says how it ended. None: it was not read yet.
        var note: String?, why: Why?, fault: String?
        var done: Bool { note != nil || why != nil || fault != nil }
    }
    var queries: [String]
    /// In the order of `queries`. Wikipedia looks for pages and not for angles on a question, so `own` is a search for the question itself.
    var searches: [Search?], own: Search?
    var sources: [Source]?
    /// Nothing more is read: all of it was, or the time was up.
    var gathered = false, late = false
    /// What the search has to tell, and why it did not work at all.
    var told: String?, refused: String?
    var tokens = 0, seconds = 0.0
    /// The whole report, until it is in the chat.
    var report: String?, remarks: [String] = []

    init(_ queries: [String]) { self.queries = queries; searches = Array(repeating: nil, count: queries.count) }

    var read: Int { sources?.count(where: \.done) ?? 0 }
    var used: Int { sources?.count { $0.note != nil } ?? 0 }
    /// Where it is, in the words of the card and the Live Activity.
    var stage: String { gathered ? Self.writing : sources.map { "\(read) of \($0.count == 1 ? "1 source" : "\($0.count) sources") read" } ?? searching }
    var searching: String { "Searching the web, \(queries.count == 1 ? "1 question" : "\(queries.count) questions")" }
    static let writing = "Writing the report"
    /// Each search, each source and the report is one unit. Sources that were not found count as read.
    func units(_ b: ResearchBudget) -> (done: Int, all: Int) {
        (searches.count { $0 != nil } + (gathered ? b.sources : sources.map { read + b.sources - $0.count } ?? 0) + (report == nil ? 0 : 1), queries.count + b.sources + 1)
    }
}

/// One run: searches, reads, takes notes and writes the report, see docs/architecture/research-and-subagents.md. A source that fails never ends it.
final class Research {
    nonisolated static let name = "research"
    static let planned = "Nothing was searched yet. The chat now shows a plan to the user, who can change it and has to start it. The report comes later, in the chat. Tell the user in one short sentence, and do not answer the question."
    /// In auto mode, or when the tool is always allowed.
    static let starts = "Nothing was searched yet. The chat now shows a plan, which starts by itself. The report comes later, in the chat. Tell the user in one short sentence, and do not answer the question."

    /// The server cannot be reached, so what failed says nothing about a source.
    struct Away: Error {}

    /// What a run needs. `ask` calls the model that writes the report when `writes`, else the one for short jobs, and hears how much has come.
    struct Means {
        var ask: (_ writes: Bool, _ system: String, _ text: String, _ heard: @escaping (Int) -> Void) async throws -> (text: String, tokens: Int)
        var find: (String) async throws -> WebFound
        var page: (String) async throws -> Web.Page
        /// The English name of the person's language, see `PersonLanguage`.
        var language: String
        var told: () -> String? = { nil }
        var away: () async -> Bool = { false }
    }

    private static let note = "Read the page text and write notes that help answer the question: key facts, numbers, dates and claims, as short bullet points. "
        + "Use only the text. If it has nothing relevant, reply exactly: none"
    /// The question is the person's own words, so the rule of a chat holds: theirs win.
    static func write(_ language: String) -> String { writeText + " " + PersonLanguage.chat(language) }
    private static let writeText = "Write a short, plain report that answers the question using only the numbered notes. "
        + "Put the source number in square brackets after each claim, like [2]. Do not invent sources, numbers or facts. "
        + "Say what is uncertain or missing. No preamble and no list of sources."
    private static let onlyWikipedia = "The web search does not answer right now, so only Wikipedia was searched.", someWikipedia = "The web search did not answer a part of the searches, so those used only Wikipedia."
    static let nothing = "No usable sources were found, so there is no report."

    private let question: String, budget: ResearchBudget, means: Means
    private(set) var notes: ResearchNotes
    /// Called after each step.
    private let keep: (ResearchNotes) -> Void
    private let before: Double, start = ContinuousClock.now
    /// How many characters of the report are there.
    private(set) var written = 0
    private var late = false

    init(_ question: String, _ notes: ResearchNotes, _ means: Means, budget: ResearchBudget = ResearchBudget(), keep: @escaping (ResearchNotes) -> Void) {
        self.question = String(question.trimmingCharacters(in: .whitespacesAndNewlines).prefix(500)); self.notes = notes; self.means = means; self.budget = budget; self.keep = keep
        before = notes.seconds
    }

    /// Seconds at work, with those before a pause.
    var seconds: Double { before + (ContinuousClock.now - start) / .seconds(1) }
    private func save() { notes.seconds = seconds; keep(notes) }

    /// Goes on from `notes` to the report. Throws `Away`, or that it was cancelled.
    func run() async throws {
        guard notes.report == nil else { return }
        if !notes.gathered {
            let whole = try await within(budget.seconds - budget.writing - seconds) { try await self.gather() }
            notes.late = !whole; notes.gathered = true; save()
        }
        try await write()
        save()
    }
    /// False when the time was up first.
    private func within(_ left: Double, _ work: @escaping @MainActor () async throws -> Void) async throws -> Bool {
        guard left > 0 else { return false }
        late = false
        let job = Task { try await work() }, timer = Task { if (try? await Task.sleep(for: .seconds(left))) != nil { self.late = true; job.cancel() } }
        defer { timer.cancel() }
        do { try await withTaskCancellationHandler { try await job.value } onCancel: { job.cancel() }; return true } catch {
            try Task.checkCancellation()
            if late { return false }
            throw error
        }
    }
    private func each(_ all: [Int], _ work: @escaping @MainActor (Int) async throws -> Void) async throws {
        try await withThrowingTaskGroup(of: Void.self) { g in
            for i in all.prefix(budget.atOnce) { g.addTask { try await work(i) } }
            var rest = all.dropFirst(budget.atOnce)
            while try await g.next() != nil { if let i = rest.popFirst() { g.addTask { try await work(i) } } }
        }
    }
    /// What failed because the run was ended, or because the server is away, is asked for again when it goes on.
    private func settle() async throws {
        try Task.checkCancellation()
        if await means.away() { throw Away() }
        try Task.checkCancellation()
    }

    // MARK: Searching and reading

    private func gather() async throws {
        try await each(notes.queries.indices.filter { notes.searches[$0] == nil }) { i in let s = try await self.search(self.notes.queries[i]); self.notes.searches[i] = s; self.save() }
        if notes.own == nil, notes.searches.contains(where: { $0?.wikipedia == true }), !notes.queries.contains(question) { let s = try await search(question); notes.own = s; save() }
        if notes.sources == nil {
            var seen = Set<String>()
            let pages = ([notes.own] + notes.searches).flatMap { $0?.pages ?? [] }.filter { !$0.url.isBlank && seen.insert(Citations.key($0.url)).inserted }
            notes.sources = pages.prefix(budget.sources).map { .init(page: $0) }
            save()
        }
        let sources = notes.sources ?? []
        try await each(sources.indices.filter { !sources[$0].done }) { i in let s = try await self.read(sources[i]); self.notes.sources?[i] = s; self.save() }
    }
    private func search(_ query: String) async throws -> ResearchNotes.Search {
        do {
            let found = try await means.find(query)
            try Task.checkCancellation()
            notes.told = means.told() ?? notes.told
            return .init(pages: found.hits.prefix(budget.perQuery).map { .init(url: $0.url, title: $0.title) }, wikipedia: found.wikipedia)
        } catch {
            try await settle()
            notes.told = means.told() ?? notes.told
            if let e = error as? SearchRefused { notes.refused = e.told("") }
            return .init(failed: true)
        }
    }
    private func read(_ s: ResearchNotes.Source) async throws -> ResearchNotes.Source {
        var s = s
        do {
            let page = try await means.page(s.page.url).facts()
            try Task.checkCancellation()
            if notes.tokens >= budget.tokens { s.why = .enough; return s }
            let text = "\(asked)\n\n" + Web.marked("Page: \(page.title)\n\n\(page.text.prefix(budget.pageChars))")
            let said = try await means.ask(false, Self.note, text) { _ in }
            try Task.checkCancellation()
            notes.tokens += said.tokens
            let note = said.text.trimmingCharacters(in: .whitespacesAndNewlines)
            if note.isEmpty || note.lowercased().trimmingCharacters(in: CharacterSet(charactersIn: ".\"")) == "none" { s.why = .nothing } else {
                s.page = .init(url: page.url, title: page.title.isBlank ? s.page.title : page.title); s.note = ResearchPlan.shorten(note, budget.noteChars)
            }
        } catch {
            try await settle()
            s.fault = String(error.told("it did not answer").prefix(80))
        }
        return s
    }
    private var asked: String { ResearchPlan.dated("Question: \(question)") }

    // MARK: The report

    private func write() async throws {
        let sources = Citations.numbered((notes.sources ?? []).compactMap { s in s.note.map { (s.page.url, s.page.title, $0) } })
        var remarks = remarks, body = "No usable sources were found, so there is nothing to report."
        if !sources.isEmpty {
            let input = "\(asked)\n\nNotes:\n" + Web.marked(sources.map { "[\($0.n)] \($0.title.prefix(100)) (\(Citations.host($0.url)))\n\($0.note)" }.joined(separator: "\n\n"))
            var why = "gave no text", text = ""
            do {
                if try await !within(max(budget.seconds - seconds, 30), {
                    let said = try await self.means.ask(true, Self.write(self.means.language), input) { self.written = $0 }
                    self.notes.tokens += said.tokens; text = said.text
                }) { why = "ran out of time"; text = "" }
            } catch { try await settle(); why = "did not work" }
            if text.isBlank {
                remarks.append("The writing step \(why), so these are the notes it would have used.")
                text = sources.map { "[\($0.n)] \($0.note)" }.joined(separator: "\n\n")
            }
            let known = FoundLinks.Known(sources.map { .init(url: $0.url, from: .page) } + FoundLinks.said(asked, .person))
            body = await AnswerLinks.of(text) { known }
        }
        notes.remarks = remarks; notes.report = Citations.report(question, body, sources, remarks)
    }
    /// What the report says about what is missing, each once.
    private var remarks: [String] {
        let searches = [notes.own] + notes.searches, all = notes.sources ?? []
        var out = [notes.told].compactMap(\.self)
        if searches.contains(where: { $0?.wikipedia == true }) { out.append(searches.contains { $0?.wikipedia == false && !$0!.pages.isEmpty } ? Self.someWikipedia : Self.onlyWikipedia) }
        out += zip(notes.queries, notes.searches).filter { $0.1?.failed == true }.map { "Search failed for \"\($0.0.prefix(60))\"." }
        for s in all { if let f = s.fault { out.append("Could not read \(Citations.host(s.page.url)): \(f)") } else if s.why == .enough { out.append("Skipped \(Citations.host(s.page.url)): enough was read.") } }
        var empty: [(String, Int)] = []
        for h in all.filter({ $0.why == .nothing }).map({ Citations.host($0.page.url) }) { if let i = empty.firstIndex(where: { $0.0 == h }) { empty[i].1 += 1 } else { empty.append((h, 1)) } }
        out += empty.map { $0.1 == 1 ? "A page from \($0.0) had nothing relevant." : "\($0.1) pages from \($0.0) had nothing relevant." }
        if notes.late { out.append("Stopped when the time was up. The sources read by then are used.") }
        if notes.tokens >= budget.tokens { out.append("Stopped because enough was read.") }
        if notes.queries == [question] { out.append("Searched with your question as written.") }
        return out.reduce(into: []) { if !$0.contains($1) { $0.append($1) } }
    }
}

extension Server {
    /// One question to a model whose answer is read when it is whole, and how many tokens it took. `heard` gets how much is there.
    func once(_ model: String, _ system: String, _ text: String, session: String, maxOut: Int?, intent: String, heard: (Int) -> Void = { _ in }) async throws -> (text: String, tokens: Int) {
        var said = "", used: Usage?
        for try await e in chat(ChatRequest(model: model, messages: [Prompt.message(.system, system), Prompt.message(.user, text)], session: session, maxOut: maxOut, intent: intent, aside: true)) {
            if case .usage(let u) = e { used = u }
            said.collect(e); heard(said.count)
        }
        try Task.checkCancellation()
        return (said, used.map { $0.prompt + $0.completion } ?? Budget.tokens(system + text + said))
    }
}
