import EventKit
import Foundation
import Testing
@testable import Caboose

/// A stand-in that answers as DeepSeek does: a request with tools whose earlier answers lack their reasoning_content is refused, and
/// `toolless` refuses every request with tools.
private nonisolated final class Rule: ChatBackend, @unchecked Sendable {
    private let lock = NSLock()
    private var sent: [ChatRequest] = []
    private let toolless: Bool
    init(toolless: Bool = false) { self.toolless = toolless }
    var requests: [ChatRequest] { lock.withLock { sent } }

    func chat(_ r: ChatRequest) -> AsyncThrowingStream<ChatEvent, Error> {
        lock.withLock { sent.append(r) }
        return AsyncThrowingStream { c in
            let unthought = r.messages.contains { $0["role"]?.text == "assistant" && $0["reasoning_content"] == nil }
            if !r.tools.isEmpty, toolless || unthought { c.finish(throwing: ServerError(kind: .refused, code: 400, message: "Missing reasoning_content")); return }
            if r.messages.last?["role"]?.text == "tool" || r.tools.isEmpty {
                c.yield(.reasoning("Done.", echo: true)); c.yield(.text("It is A."))
            } else {
                c.yield(.reasoning("Look it up.", echo: true)); c.yield(.calls([ToolCall(id: "c\(r.messages.count)", name: "look", arguments: "{}")]))
            }
            c.yield(.done(finish: "stop", model: nil)); c.finish()
        }
    }
}

/// A stand-in that gives each request the next of its answers.
private nonisolated final class Script: ChatBackend, @unchecked Sendable {
    private let lock = NSLock()
    private var sent: [ChatRequest] = []
    private let answers: [[ChatEvent]]
    init(_ answers: [[ChatEvent]]) { self.answers = answers }
    var requests: [ChatRequest] { lock.withLock { sent } }

    func chat(_ r: ChatRequest) -> AsyncThrowingStream<ChatEvent, Error> {
        let n = lock.withLock { sent.append(r); return sent.count - 1 }
        return AsyncThrowingStream { c in
            guard n < answers.count else { c.finish(throwing: ServerError(kind: .refused, code: 500, message: "The test has no answer for request \(n).")); return }
            answers[n].forEach { c.yield($0) }
            c.finish()
        }
    }
}

/// Writes words before each of its first two calls, then answers.
private nonisolated final class Talker: ChatBackend, @unchecked Sendable {
    private let lock = NSLock()
    private var sent: [ChatRequest] = []
    var requests: [ChatRequest] { lock.withLock { sent } }
    func chat(_ r: ChatRequest) -> AsyncThrowingStream<ChatEvent, Error> {
        let n = lock.withLock { sent.append(r); return sent.count }
        return AsyncThrowingStream { c in
            switch n {
            case 1: c.yield(.text("I will now look.")); c.yield(.calls([ToolCall(id: "c1", name: "look", arguments: "{}")]))
            case 2: c.yield(.text("Let me look once more.")); c.yield(.calls([ToolCall(id: "c2", name: "look", arguments: "{}")]))
            default: c.yield(.text("It is A."))
            }
            c.yield(.done(finish: "stop", model: nil)); c.finish()
        }
    }
}

/// What iOS says about the calendar: not asked yet, and no once the person answers its question.
private nonisolated final class Refusing: @unchecked Sendable {
    private let lock = NSLock()
    private var now = EKAuthorizationStatus.notDetermined, questions = 0
    var asked: Int { lock.withLock { questions } }
    var access: CalendarAccess {
        CalendarAccess(status: { self.lock.withLock { self.now } }, consent: { true }, request: { self.lock.withLock { self.questions += 1; self.now = .denied }; return false })
    }
}

@MainActor
struct AgentLoopTests {
    private let look = Tool(name: "look", label: "Look", icon: "eye", description: "Looks it up.", usual: .auto, parameters: []) { _, _ in "A" }

    private func agent(_ backend: Rule) -> Agent {
        Agent(backend: backend, model: "m", session: "s", budget: .of(window: 131_072), tools: [look], context: { _ in ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" }) },
              level: { _ in .auto }, autoMode: { true }, ask: { _ in .once })
    }

    /// `web-search-failed.json`: the line under an answer when a search did not work, and the card with no result. The Android app runs the same cases.
    /// Red while the line was empty or held the whole fault, a key was on the card, or a refused key was told "ask again".
    @Test func aSearchThatDidNotWorkIsOneSentenceInTheLine() async throws {
        let v = try vectors("web-search-failed")
        let line = try #require(v["line"]?.text), settings = try #require(v["settings"]?.text), one = try #require(v["one"]?.text), some = try #require(v["some"]?.text)
        let tool = try #require(Tools.all.first { $0.name == "web_search" })
        #expect(Web.didNotWork == line && Web.needsSettings == settings && Web.oneDidNotWork == one && Web.someDidNotWork == some)
        let raw = "it did not accept the key. It said: the key sk-live-123 is wrong for https://api.search.example/v1"
        for (fault, said) in [(SearchFault(why: raw), line), (SearchFault(why: raw, refused: true, kind: .keyRefused), settings), (SearchFault(why: raw, kind: .quota), settings)] {
            var config = Settings(); config.searchBy = "brave"; config.searchFreeFallback = false
            let engine = SearchEngine(settings: config, login: { _ in SearchLoginValue(url: "", key: "secret") }, now: { Date(timeIntervalSince1970: 0) }, call: { _, _, _, _ in throw fault })
            let card = try #require(await engine.run("ferry times").problem)
            for seen in [card.words, card.title, card.why] { #expect(!seen.contains("sk-live") && !seen.contains("https://") && !seen.contains("It said") && !seen.contains("secret"), "\(seen)") }
            #expect(card.words.hasPrefix("Brave could not be used: it did not accept the key. Nothing else was asked, as you set."))
            #expect((said == settings) == card.words.hasSuffix(Web.inSettings) && card.action == (fault.refused ? "Paste key" : said == settings ? "" : "Try again"), "\(card.words)")
            var c = ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "The web search does not answer right now. Pages can still be read." })
            c.searchNotice = { (SearchTrace(sources: [], note: card.words), card) }
            for refuses in [false, true] {
                var log: [Step] = []
                c.search = { _ in if refuses { throw SearchRefused(problem: card) }; return "The web search does not answer right now. Pages can still be read." }
                var a = Agent(backend: Rule(), model: "m", session: "s", budget: .of(window: 131_072), tools: [tool], context: { [c] _ in c }, level: { _ in .auto }, autoMode: { true }, ask: { _ in .once })
                _ = try? await a.perform(ToolCall(id: "1", name: tool.name, arguments: #"{"query":"ferry times"}"#), tool, &log) { _ in }
                #expect(log.last?.searchNote == said, "refused \(refuses)"); #expect(log.last?.searchProblem == card)
                #expect(said != settings || !(log.last?.searchNote ?? "").contains("Ask again"))
            }
        }
    }
    /// A good search beside a failed one keeps "Searched with ..." and says the failure at the end, only where it is true.
    @Test func aGoodSearchBesideAFailedOneKeepsItsLine() throws {
        let one = try #require(try vectors("web-search-failed")["one"]?.text), some = try #require(try vectors("web-search-failed")["some"]?.text)
        var good = Step(id: "1", tool: "web_search", arguments: "{}"), bad = Step(id: "2", tool: "web_search", arguments: "{}")
        good.sources = (0..<5).map { SearchSource(title: "T\($0)", url: "https://a.example/\($0)", service: "Brave") }; good.searchNote = ""
        bad.searchNote = Web.needsSettings; bad.searchProblem = SearchProblem(title: "Brave could not be used", words: "x", inSettings: true)
        let found = good.sources ?? []
        #expect(SearchLine.failed([good, bad]) == 1 && SearchLine.failed([good]) == 0 && SearchLine.noteOf([good, bad]).isEmpty)
        #expect(SearchLine.text(found, note: SearchLine.noteOf([good, bad]), failed: 1) == "Searched with Brave · 5 results · \(one)")
        #expect(SearchLine.text(found, note: "", reads: ["a.example"], failed: 1) == "Searched with Brave · 5 results · \(one) Read 1 page.")
        #expect(SearchLine.spoken(found, note: "", failed: 1) == "Searched with Brave, 5 results, \(one.dropLast()), opens the sources")
        #expect(SearchLine.text(found, failed: 2).hasSuffix(some))
        // Nothing found at all: the note of the failed one stands, as the card does, and one that found something alone says nothing of it.
        #expect(SearchLine.noteOf([bad]) == Web.needsSettings && SearchLine.text(found, note: SearchLine.noteOf([good])) == "Searched with Brave · 5 results")
    }
    @Test func autoModeAnswersForADownloadAndABilledCheck() async throws {
        let tool = Tool(name: SelfHelp.changeName, label: "Change", icon: "gear", description: "d", usual: .ask, parameters: []) { _, _ in "Done." }
        for auto in [false, true] {
            for action in ["download_ear", "check_search"] {
                var asked = 0, log: [Step] = [], c = ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" })
                c.billedSearch = true
                var a = Agent(backend: Rule(), model: "m", session: "s", budget: .of(window: 131_072), tools: [tool], context: { [c] _ in c },
                              level: { _ in .ask }, autoMode: { auto }, ask: { _ in asked += 1; return .no })
                _ = try await a.perform(ToolCall(id: "1", name: tool.name, arguments: #"{"action":"\#(action)"}"#), tool, &log) { _ in }
                #expect(asked == (auto ? 0 : 1) && log.last?.state == (auto ? .done : .skipped) && log.last?.decision == (auto ? .auto : .skipped), "\(action), auto mode \(auto)")
            }
        }
    }

    /// What one turn keeps, as `ChatModel` keeps it.
    private func turn(_ a: Agent, _ front: [JSON]) async throws -> (KeptTurn, [Bool]) {
        var rounds: [KeptRound] = [], thought = "", tools: [Bool] = []
        try await a.run(front) { e in
            switch e {
            case .rounds(let r): rounds = r
            case .thought(let t): thought = t
            case .tools(let yes): tools.append(yes)
            default: break
            }
        }
        return (KeptTurn(rounds: rounds, thought: thought), tools)
    }

    /// A turn of Live that the app started by itself, see `Unasked`: what changes something needs the person's own words, also with auto mode
    /// on and for a tool that is always allowed. Red while the model's question alone was enough.
    @Test func aTurnThatTheAppStartedChangesNothingWithoutTheWordsOfThePerson() async throws {
        let words = "Buche den Müllers den Tisch 4."
        let cases: [(auto: Bool, always: Bool, said: String?, chance: Double, tool: String, card: Bool)] = [
            (true, false, "", 0.9, "desk__book", true), (false, true, "", 0.9, "desk__book", true), (true, false, words, 0.9, "desk__book", false),
            (true, false, "Hello!", 0.3, "desk__book", true), (true, false, nil, 0.3, "desk__book", false), (true, false, "", 0.1, "desk__find", false),
        ]
        for c in cases {
            var ran = 0, cards: [Bool] = []
            let read = c.tool == "desk__find"
            var tool = Tool(name: c.tool, label: "Desk", icon: "table.furniture", description: "A table.", usual: read ? .auto : .ask, parameters: []) { _, _ in ran += 1; return "Table 4." }
            tool.reads = read
            let s = Script([[.calls([ToolCall(id: "c1", name: c.tool, arguments: "{}")]), .done(finish: "tool_calls", model: nil)], [.text("Done."), .done(finish: "stop", model: nil)]])
            var a = Agent(backend: s, model: "m", session: "s", budget: .of(window: 131_072), tools: [tool], context: { _ in ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" }) },
                          level: { _ in c.always || read ? .auto : .ask }, autoMode: { c.auto }, ask: { cards.append($0.once); return .no })
            if let said = c.said {
                a.allowed = { tool, summary in
                    await Unasked(said: said).asked(before: "", tool: tool.label, summary: summary) { _, _, _ in .of(JSON.parse(#"{"asked":{"noul":\#(c.chance)}}"#) ?? .null) } word: { _, _, _ in nil }
                }
            }
            try await Unasked.$now.withValue(c.said.map(Unasked.init)) { try await a.run([Prompt.message(.user, "Book table 4.")]) { _ in } }
            #expect(cards == (c.card ? [true] : []), "\(c)")
            #expect(ran == (c.card ? 0 : 1), "\(c)")
        }
    }

    /// One turn with a tool that sets a reminder: the due times that ran, and the words that are left for the person.
    private func setting(_ words: String, _ answers: [[ChatEvent]], claims: Bool = false, before: [Step] = [], spoken: Bool = false, word: Bool? = nil, silent: Bool = false, no: Bool = false, judge: Bool = true, auto: Bool = false, night: Bool = false, besides: Double? = nil, old: Bool = false, asking: Bool = false, cards: @escaping (String) -> Void = { _ in }) async throws -> (ran: [String], asked: Int, words: String, sent: Int) {
        var ran: [String] = [], asked = 0, shown = ""
        let tool = Tool(name: "reminder_add", label: "Reminder", icon: "bell", description: "Sets a reminder.", usual: .ask, parameters: []) { a, _ in ran.append(a.text("due")); return "Added the reminder \"Cake\"." }
        let s = Script(answers)
        var a = Agent(backend: s, model: "m", session: "s", budget: .of(window: 131_072), tools: [tool], context: { _ in ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" }) },
                      level: { _ in .ask }, autoMode: { auto }, ask: { asked += 1; cards($0.summary); return no ? .no : .once })
        a.today = { Day("2026-12-26")! }; a.minute = { night ? 60 : 720 }
        a.question = words; a.changedBefore = DoneCheck.changed(before); a.doneBefore = DoneCheck.was(before); a.spoken = spoken; a.asking = asking; a.retold = besides != nil
        let refused: (String) -> Bool = { $0.contains("I have set it.") }
        a.word = { q, data, _ in q == DoneCheck.refusedWord ? refused(data) : word }
        a.decide = { q, state, _ in
            if q.map(\.name) == ["besides", "kind"] { return .of(.obj(("besides", .obj(("noul", .number("\(besides ?? 1)")))), ("kind", .obj(("probabilities", .obj(("nothing", .number("\(1 - (besides ?? 1))")))))))) }
            if q.map(\.name) == ["asks"] { return .of(.obj(("asks", .obj(("probabilities", .obj(("act", .number("0.8")))))))) }
            if q.map(\.name) == ["who", "tells"] { return .of(.obj(("who", .obj(("probabilities", .obj(("me", .number("0.8")))))), ("tells", .obj(("probabilities", .obj((claims ? "done" : "none", .number("0.8")))))))) }
            if q.map(\.name) == ["says"] { return judge ? .of(JSON.parse(refused(state.encoded) ? #"{"says":{"probabilities":{"done":0.8,"open":0.2}}}"# : #"{"says":{"probabilities":{"done":0.1,"open":0.9}}}"#)!) : .missing }
            if old, q.map(\.name) == ["wants", "says"] { return .of(JSON.parse(#"{"wants":{"probabilities":{"act":0.6,"words":0.4}},"says":{"probabilities":{"done":0.3,"earlier":0.6,"open":0.1}}}"#)!) }
            return silent ? .silent : word != nil ? .missing : q.map(\.name) == ["wants", "says"] ? .of(JSON.parse(claims ? #"{"wants":{"probabilities":{"act":0.8,"words":0.2}},"says":{"probabilities":{"done":0.8,"open":0.2}}}"# : #"{"wants":{"probabilities":{"act":0.8,"words":0.2}},"says":{"probabilities":{"done":0.1,"open":0.9}}}"#)!) : .missing
        }
        try await a.run([Prompt.message(.user, words)]) { e in
            switch e { case .text(let t): shown += t; case .unsay(let n): shown = String(decoding: shown.utf8.dropLast(n), as: UTF8.self); default: break }
        }
        return (ran, asked, shown, s.requests.count)
    }
    private func due(_ t: String) -> [ChatEvent] { [.calls([ToolCall(id: "c\(t)", name: "reminder_add", arguments: #"{"title":"Cake","due":"2026-12-27T\#(t)"}"#)]), .done(finish: "tool_calls", model: nil)] }
    private func said(_ t: String) -> [ChatEvent] { [.text(t), .done(finish: "stop", model: nil)] }

    /// One order in ten met a model that thought aloud without end. The next try with the same words set it.
    @Test func aModelThatGoesRoundInCirclesIsAskedOnceMore() async throws {
        let circles = said(String(repeating: "The user wants a reminder. ", count: 240))
        let r = try await setting("Remind me tomorrow at 6", [circles, due("18:00"), said("It is set.")], spoken: true, asking: true)
        #expect(r.ran == ["2026-12-27T18:00"] && r.words == "It is set." && r.sent == 3, "\(r)")
        await #expect(throws: ToolFault.self) { _ = try await setting("Remind me tomorrow at 6", [circles, circles, said("No.")], spoken: true, asking: true) }
    }

    /// "I changed the event to 8:30", with nothing changed, passed as talk of the event at 12:00.
    @Test func anotherTimeThanTheOneThatStandsIsAClaim() async throws {
        let call = Step(id: "c0", tool: EventPlan.name, arguments: "{}", state: .done, result: "Added 1 event to Family.\n- Call with Jonas, Sat 2 Jan 2027, 12:00 to 13:00 {id: huj40-86x6}")
        let stands = try await setting("When is the call with Jonas?", [said("It is at 12:00.")], before: [call], spoken: true, old: true)
        #expect(stands.words == "It is at 12:00." && stands.sent == 1)
        let r = try await setting("At half past eight", [said("I changed the event to 8:30 AM."), said("I changed the event to 8:30 AM.")], before: [call], spoken: true, old: true)
        #expect(r.words == DoneCheck.plain && r.sent == 2, "\(r)")
    }

    @Test func aHalfHourReadWrongGoesBackBeforeThePersonIsAsked() async throws {
        let r = try await setting("Erinnere mich morgen um halb acht abends an den Kuchen", [due("20:30"), due("19:30"), said("Ist gestellt.")])
        #expect(r.ran == ["2026-12-27T19:30"] && r.asked == 1)
        let stays = try await setting("Erinnere mich nach der Probe um halb acht", [due("20:30"), due("20:30"), said("Ist gestellt.")])
        #expect(stays.ran == ["2026-12-27T20:30"] && stays.asked == 1, "a model that stays with its time is believed")
    }
    /// The app says itself what the calendar tool could not see, once in a chat, and not below a run that nobody waits for.
    @Test func whatTheCalendarCouldNotSeeStandsUnderTheAnswerOnce() async throws {
        let line = AskedTime.unseen("15:00 to 16:00 on Tue 15 Dec 2026 is free. Nothing comes after it that day.", [AskedTime.phone])
        for (told, before, want) in [(line, false, "Yes.\n\n" + line), ("", false, "Yes."), (line, true, "Yes.")] {
            let tool = Tool(name: "calendar_read", label: "Calendar", icon: "calendar", description: "Reads.", usual: .auto, parameters: []) { _, c in c.unseen(told); return "Free." }
            let s = Script([[.calls([ToolCall(id: "c0", name: "calendar_read", arguments: #"{"from":"2026-12-15T15:00","to":"2026-12-15T16:00"}"#)]), .done(finish: "tool_calls", model: nil)], said("Yes.")])
            var a = Agent(backend: s, model: "m", session: "s", budget: .of(window: 131_072), tools: [tool], context: { _ in ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" }) },
                          level: { _ in .auto }, autoMode: { false }, ask: { _ in .no })
            a.question = "Am I free from 3 to 4 pm?"; a.unseenBefore = before
            var text = ""
            try await a.run([Prompt.message(.user, a.question)]) { if case .text(let t) = $0 { text += t } }
            #expect(text == want)
        }
    }

    /// Nobody is asked about a look, and a later look may be for another day.
    @Test func aFirstLookAtAnotherDayThanTheWordsGoesBackOnce() async throws {
        for (days, want) in [(["02", "27"], ["27"]), (["02", "02"], ["02"]), (["27", "02"], ["27", "02"])] {
            var ran: [String] = [], asked = 0
            func iso(_ d: String) -> String { d == "02" ? "2027-01-02" : "2026-12-\(d)" }
            let tool = Tool(name: "calendar_read", label: "Calendar", icon: "calendar", description: "Reads.", usual: .auto, parameters: []) { a, _ in ran.append(a.text("from")); return "Free." }
            let s = Script(days.map { [.calls([ToolCall(id: "c\($0)", name: "calendar_read", arguments: #"{"from":"\#(iso($0))","to":"\#(iso($0))"}"#)]), .done(finish: "tool_calls", model: nil)] } + [said("Yes.")])
            var a = Agent(backend: s, model: "m", session: "s", budget: .of(window: 131_072), tools: [tool], context: { _ in ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" }) },
                          level: { _ in .auto }, autoMode: { false }, ask: { _ in asked += 1; return .no })
            a.today = { Day("2026-12-26")! }; a.question = "Am I free tomorrow?"
            try await a.run([Prompt.message(.user, a.question)]) { _ in }
            #expect(ran == want.map(iso) && asked == 0 && s.requests.count == 3, "\(days): \(ran)")
        }
    }
    @Test func aReminderBeforeFiveCanMeanTheDayAfterToo() async throws {
        let wrong = [ChatEvent.calls([ToolCall(id: "w", name: "reminder_add", arguments: #"{"title":"Cake","due":"2026-12-29T18:00"}"#)]), .done(finish: "tool_calls", model: nil)]
        var cards: [String] = []
        let stays = try await setting("Remind me tomorrow at 6 of the cake", [wrong, wrong, said("Not set.")], no: true, auto: true, night: true, cards: { cards.append($0) })
        #expect(stays.ran.isEmpty && stays.asked == 1 && cards.last?.contains("You wrote \"tomorrow\", which is Sat 26 Dec 2026 or Sun 27 Dec 2026.") == true, "\(stays) \(cards)")
    }
    @Test func aReminderOnAnotherDayThanTheWordsGoesBackAndThenAsks() async throws {
        let wrong = [ChatEvent.calls([ToolCall(id: "w", name: "reminder_add", arguments: #"{"title":"Cake","due":"2026-12-28T18:00"}"#)]), .done(finish: "tool_calls", model: nil)]
        var cards: [String] = []
        let r = try await setting("Remind me tomorrow at 6 of the cake", [wrong, due("18:00"), said("It is set.")], cards: { cards.append($0) })
        #expect(r.ran == ["2026-12-27T18:00"] && r.asked == 1 && !cards.joined().contains("You wrote"), "\(r) \(cards)")
        // The person sees both days, also where reminders are set without asking.
        let stays = try await setting("Remind me tomorrow at 6 of the cake", [wrong, wrong, said("Not set.")], no: true, auto: true, cards: { cards.append($0) })
        #expect(stays.ran.isEmpty && stays.asked == 1 && cards.last?.contains("You wrote \"tomorrow\", which is Sun 27 Dec 2026.") == true, "\(stays) \(cards)")
        let right = try await setting("Remind me tomorrow at 6 of the cake", [due("18:00"), said("It is set.")], auto: true)
        #expect(right.ran == ["2026-12-27T18:00"] && right.asked == 0)
    }
    /// The voice model made a question back of the second half, and "It is set." was spoken with nothing set: nobody had looked at what the person said.
    @Test func aSecondHalfIsJudgedWithTheFirst() async throws {
        let s = Script([said("It is set."), said("It is set.")])
        let tool = Tool(name: "reminder_add", label: "Reminder", icon: "bell", description: "Reminds.", usual: .ask, parameters: []) { _, _ in "Set." }
        var a = Agent(backend: s, model: "m", session: "s", budget: .of(window: 131_072), tools: [tool], context: { _ in ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" }) },
                      level: { _ in .auto }, autoMode: { false }, ask: { _ in .no })
        a.question = "What time would you like?"; a.spoken = true; a.wish = "Remind me tomorrow to take the cake out.\nAt 6 in the evening."
        a.decide = { _, state, _ in
            let act = state["message"]?.text?.hasPrefix("Remind me") == true ? 0.9 : 0.1
            return .of(JSON.parse(#"{"wants":{"probabilities":{"act":\#(act),"words":\#(1 - act)}},"says":{"probabilities":{"done":0.9,"open":0.1}}}"#) ?? .null)
        }
        var text = ""
        try await a.run([Prompt.message(.user, a.question)]) { if case .text(let t) = $0 { text += t } else if case .unsay = $0 { text = "" } }
        #expect(text == DoneCheck.plain && s.requests.count == 2, "\(text)")
    }
    /// The model knows its own call best: it said the hour of the call, and the person had changed it on the card.
    @Test func anAnswerSaysTheTimeThatTheCardWasChangedTo() async throws {
        let s = Script([due("18:00"), said("I will remind you at 6 PM.")]); var ran = ""
        let tool = Tool(name: "reminder_add", label: "Reminder", icon: "bell", description: "Reminds.", usual: .ask, parameters: []) { a, _ in ran = a.text("due"); return "Set." }
        var a = Agent(backend: s, model: "m", session: "s", budget: .of(window: 131_072), tools: [tool], context: { _ in ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" }) },
                      level: { _ in .ask }, autoMode: { false }, ask: { let c = $0.call; #expect(await c?.change(Arguments(#"{"title":"Cake","due":"2026-12-27T19:30"}"#)!) == nil); return .once })
        a.today = { Day("2026-12-26")! }; a.minute = { 720 }; a.question = "Remind me tomorrow at 6"
        var text = ""
        try await a.run([Prompt.message(.user, a.question)]) { if case .text(let t) = $0 { text += t } else if case .unsay(let n) = $0 { text = String(decoding: text.utf8.dropLast(n), as: UTF8.self) } }
        #expect(ran == "2026-12-27T19:30" && text == "I will remind you at 7:30 PM.", "\(ran) \(text)")
    }
    @Test func anAnswerThatSaysItIsSetWithoutACallGoesBackOnce() async throws {
        let r = try await setting("Remind me tomorrow at 6", [said("I have set the reminder."), due("18:00"), said("Done.")], claims: true)
        #expect(r.ran == ["2026-12-27T18:00"] && r.words == "Done.", "\(r)")
        let again = try await setting("Remind me tomorrow at 6", [said("It is set."), said("It is set.")], claims: true)
        #expect(again.ran.isEmpty && again.words == "It is set.\n\n" + DoneCheck.undone, "\(again)")
        // Live says itself that it did not work, also where only the chat model can tell.
        for w in [nil, true] as [Bool?] {
            let live = try await setting("Remind me tomorrow at 6", [said("It is set."), said("It is set.")], claims: true, spoken: true, word: w)
            #expect(live.ran.isEmpty && live.words == DoneCheck.plain, "\(live)")
        }
        let busy = try await setting("Remind me tomorrow at 6", [said("It is set."), said("It is set.")], spoken: true, word: true, silent: true)
        #expect(busy.words == DoneCheck.plain, "a busy decision model lets nothing false through: \(busy)")
        let day = try await setting("Remind me tomorrow at 6", [due("18:00"), said("Set for Saturday at 6.")])
        #expect(day.words == "Set for Sunday at 6.", "\(day)")
        let aloud = try await setting("Remind me tomorrow at 6", [due("18:00"), said("Set for Saturday at 6. Anything else?")], spoken: true)
        #expect(aloud.words == "Set for Sunday at 6. Anything else?", "\(aloud)")
        // "It is already set" is true when an earlier answer set it. Sent back, a model set it a second time.
        let set = Step(id: "a", tool: "reminder_add", arguments: "{}", state: .done), read = Step(id: "b", tool: "weather", arguments: "{}", state: .done)
        let earlier = try await setting("Did you set it?", [said("Yes, it is set."), due("18:00"), said("Set.")], claims: true, before: [read, set])
        #expect(earlier.ran.isEmpty && earlier.words == "Yes, it is set.", "\(earlier)")
        // A talk often sets two things, and the second is not set because the first was. What is really there is not doubted.
        var nadia = set; nadia.result = "Reminder set for tomorrow, 17:00: Call Nadia"
        let second = try await setting("And at 6 to take the cake out", [said("That is set too."), said("It is set.")], claims: true, before: [nadia], spoken: true)
        #expect(second.words == DoneCheck.plain, "\(second)")
        let there = try await setting("Did you set it?", [said("Yes, it is set.")], before: [nadia], spoken: true)
        #expect(there.words == "Yes, it is set." && there.sent == 1, "\(there)")
        #expect(!DoneCheck.changed([read, Step(id: "c", tool: "reminder_add", arguments: "{}", state: .skipped), Step(id: "d", tool: "more_tools", arguments: "{}", state: .done)]))
        #expect(!DoneCheck.changed([Step(id: "e", tool: EventPlan.name, arguments: "{}", state: .done, result: "Nothing was added yet. On the same day there is already:\n- Vet appointment, Fri 1 Jan 2027, 10:00 to 10:45")]))
        let asks = try await setting("Remind me", [said("What day?")])
        #expect(asks.words == "What day?" && asks.sent == 1)
    }

    /// One turn of a written chat: what the person reads in the end, the note the model got, and the states that were judged.
    private func written(_ words: String, _ answers: [[ChatEvent]], _ picks: @escaping (String) -> [String: String], done: String = "", changed: Bool = false, mayLook: Bool = true) async throws -> (words: String, sent: [ChatRequest], states: [String: String], order: [String]) {
        var shown = "", states: [String: String] = [:], order: [String] = []
        let tool = Tool(name: "chats_search", label: "Chats", icon: "bubble", description: "Finds chats.", usual: .auto, parameters: []) { _, _ in "The choir is on Friday." }
        let s = Script(answers)
        var a = Agent(backend: s, model: "m", session: "s", budget: .of(window: 131_072), tools: [tool], context: { _ in ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" }) },
                      level: { _ in .auto }, autoMode: { false }, ask: { _ in .no })
        a.question = words; a.doneBefore = done; a.changedBefore = changed; a.mayLook = mayLook
        a.decide = { q, state, _ in
            let picked = picks(state.encoded), l = q.compactMap { q in picked[q.name].map { JSON.Field(q.name, .obj(("probabilities", .obj(($0, .number("0.9")))))) } }
            for f in l { states[f.key] = state.encoded }
            order += q.map(\.name).filter { $0 == "asks" || $0 == "tells" }
            return l.isEmpty ? .missing : .of(.object(l))
        }
        try await a.run([Prompt.message(.system, "Front."), Prompt.message(.user, words)]) { e in
            switch e { case .text(let t): shown += t; case .unsay(let n): shown = String(decoding: shown.utf8.dropLast(n), as: UTF8.self); default: break }
        }
        return (shown, s.requests, states, order)
    }
    private let tyres = String(repeating: "Pump the tyres up every two weeks. ", count: 25)

    @Test func anAnswerThatSaysItSavedSomethingIsGivenAgain() async throws {
        let r = try await written("How do I look after my new bike?", [said("I have saved your bike details."), said("I did not save them.")]) { $0.contains("did not") ? ["tells": "open"] : ["tells": "done", "who": "me", "asks": "other"] }
        #expect(r.words == "I did not save them." && r.sent.last?.messages.last?["content"]?.text == DoneCheck.again && r.sent[0].messages.first == r.sent[1].messages.first, "\(r)")
        let again = try await written("Remember my shoe size", [said("It is saved."), said("It is saved.")]) { _ in ["tells": "done", "who": "me", "asks": "act"] }
        #expect(again.words == "It is saved.\n\n" + DoneCheck.undone && again.sent.count == 2)
        // The person reads a long answer while it comes, so it is not taken away.
        let long = tyres + "\n\nI have saved your bike details."
        let stays = try await written("How do I look after my new bike?", [said(long)]) { _ in ["tells": "done", "who": "me", "asks": "other"] }
        #expect(stays.words == long + "\n\n" + DoneCheck.undone && stays.sent.count == 1)
        for p in [["tells": "done", "asks": "text"], ["tells": "offer", "asks": "act"]] {
            let text = try await written("Translate: I have sent the papers", [said("Ich habe die Papiere geschickt.")]) { _ in p }
            #expect(text.words == "Ich habe die Papiere geschickt." && text.sent.count == 1)
        }
    }
    /// What a keeper, a bank or a machine noted is not what the assistant says of itself, and a right answer never gets the line.
    @Test func aRightAnswerWithSuchWordsHasNoLine() async throws {
        let words = "The keeper had noted the ship and sent a boat."
        for (p, sent) in [(["tells": "done", "who": "others", "asks": "other"], 1), (["tells": "done", "who": "draft", "asks": "act"], 1), (["tells": "done", "who": "others", "asks": "act"], 2)] {
            let r = try await written("How did the crew survive?", [said(words), said(words)]) { _ in p }
            #expect(r.words == words && r.sent.count == sent, "\(p)")
        }
    }
    /// It says itself that it did not look, or it speaks of what was done in this chat.
    @Test func whatNeedsNoLookGetsNoLine() async throws {
        let open = try await written("When is the choir?", [said("I could not look."), said("I could not look.")]) { _ in ["tells": "open", "asks": "own"] }
        #expect(open.words == "I could not look." && open.sent.count == 2)
        let same = try await written("When is it?", [said("At 17:00.")], { _ in ["more": "same", "who": "me", "asks": "own"] }, done: "Reminder set for tomorrow, 17:00: Call Nadia", changed: true)
        #expect(same.words == "At 17:00." && same.sent.count == 1)
    }
    @Test func whatWasDoneBeforeIsNotDoubtedAndNotDoneAgain() async throws {
        let done = "Reminder set for tomorrow, 17:00: Call Nadia"
        let same = try await written("Did you set it?", [said("Yes, it is set.")], { _ in ["more": "same", "asks": "act"] }, done: done, changed: true)
        #expect(same.words == "Yes, it is set." && same.states["more"]?.contains("Call Nadia") == true)
        let more = try await written("And remember my shoe size", [said("Your shoe size is saved."), said("It is not saved.")], { $0.contains("not saved") ? ["more": "none"] : ["more": "more", "asks": "act"] }, done: done, changed: true)
        let note = more.sent.last?.messages.last?["content"]?.text ?? ""
        #expect(more.words == "It is not saved." && note.hasPrefix(DoneCheck.again) && note.contains("must not be done again") && note.contains("Call Nadia"), "\(more)")
    }
    /// In a long chat a model answers from what was said, and that may be old.
    @Test func aQuestionAboutTheirOwnThingsIsLookedUp() async throws {
        let look: [ChatEvent] = [.calls([ToolCall(id: "c1", name: "chats_search", arguments: #"{"query":"choir"}"#)]), .done(finish: "tool_calls", model: nil)]
        func own(_: String) -> [String: String] { ["tells": "none", "asks": "own"] }
        let r = try await written("When is the choir?", [said("On Thursday."), look, said("On Friday.")], own)
        #expect(r.order.first == "asks" && r.order.filter { $0 == "asks" }.count == 1, "asked once, while the answer comes: \(r.order)")
        #expect(r.words == "On Friday." && r.sent.count == 3 && r.sent[1].messages.last?["content"]?.text == DoneCheck.look && r.states["asks"]?.contains("Thursday") == false, "\(r)")
        let stays = try await written("When is the choir?", [said("On Thursday."), said("On Thursday.")], own)
        #expect(stays.words == "On Thursday.\n\n" + DoneCheck.unread)
        let just = try await written("And when was that?", [said("On Friday.")], own, mayLook: false)
        #expect(just.words == "On Friday." && just.sent.count == 1, "a look just before is enough")
        let long = try await written("When is the choir?", [said(tyres)], own)
        #expect(long.sent.count == 1, "a long one stays")
        let fact = try await written("What is the capital of France?", [said("Paris.")]) { _ in ["tells": "none", "asks": "other"] }
        #expect(fact.words == "Paris." && fact.sent.count == 1)
    }

    /// A voice model has its own words for what was set, so no round of the chat model goes by only for them.
    @Test func aRealtimeSessionHearsOfWhatWasSetWithoutOneMoreRound() async throws {
        let all = try await setting("Remind me tomorrow at 6", [due("18:00"), said("It is set.")], spoken: true, besides: 0.05)
        #expect(all.ran == ["2026-12-27T18:00"] && all.words == "Added the reminder \"Cake\"." && all.sent == 1, "\(all)")
        let more = try await setting("Remind me tomorrow at 6, and is it a holiday?", [due("18:00"), said("It is set, and it is.")], spoken: true, besides: 0.9)
        #expect(more.words == "It is set, and it is." && more.sent == 2, "\(more)")
        let loop = try await setting("Remind me tomorrow at 6", [due("18:00"), said("It is set.")], spoken: true)
        #expect(loop.words == "It is set." && loop.sent == 2, "the loop reads the answer aloud: \(loop)")
        let no = try await setting("Remind me tomorrow at 6", [due("18:00"), said("It is not set.")], spoken: true, no: true, besides: 0.05)
        #expect(no.ran.isEmpty && no.words == "It is not set.", "\(no)")
    }

    /// A spoken 09:00 reminder whose model reply says 9 PM is corrected to 9 AM.
    @Test func aSpokenNineAmReminderDoesNotSayNinePm() async throws {
        let res = try await setting("Remind me tomorrow at 9 AM to water the fern", [due("09:00"), said("The reminder is set for 9 PM.")], spoken: true)
        #expect(res.words == "The reminder is set for 9 AM.")
    }

    /// A spoken 09:00 reminder holds across a day-bearing first chunk so a later 9 PM chunk is still corrected.
    @Test func aSpokenNineAmReminderAcrossChunksDoesNotSayNinePm() async throws {
        let res = try await setting("Remind me tomorrow at 9 AM to water the fern", [due("09:00"), [.text("Got it for tomorrow. "), .text("I'll remind you at 9 PM."), .done(finish: "stop", model: nil)]], spoken: true)
        #expect(res.words == "Got it for tomorrow. I'll remind you at 9 AM.")
    }

    @Test func afterANoNothingStandsThereAsDone() async throws {
        let told = try await setting("Remind me tomorrow at 6", [due("18:00"), said("I have set it."), said("It is not set.")], no: true)
        #expect(told.ran.isEmpty && told.words == "It is not set.", "\(told)")
        // Said again, the words of the app stand there, also when an earlier answer of the chat did something.
        let set = Step(id: "a", tool: "reminder_add", arguments: "{}", state: .done)
        let again = try await setting("Remind me tomorrow at 6", [due("18:00"), said("I have set it."), said("I have set it.")], before: [set], no: true)
        #expect(again.words == DoneCheck.stands, "\(again)")
        // Without a decision model the chat model is asked.
        let word = try await setting("Remind me tomorrow at 6", [due("18:00"), said("I have set it."), said("It is not set.")], no: true, judge: false)
        #expect(word.words == "It is not set.", "\(word)")
        // Live says it aloud, so there the voice waits after a no.
        let live = try await setting("Remind me tomorrow at 6", [due("18:00"), said("I have set it."), said("I have set it.")], spoken: true, no: true)
        #expect(live.words == DoneCheck.stands, "\(live)")
        let read = Step(id: "b", tool: "folder", arguments: #"{"action":"read"}"#, state: .done)
        #expect(!DoneCheck.changed([read]) && DoneCheck.refused([Step(id: "c", tool: "x", arguments: "{}", state: .skipped, result: DoneCheck.no), Step(id: "d", tool: "x", arguments: "{}", state: .done)]).isEmpty)
    }

    @Test func deepSeekTakesEveryTurnBack() async throws {
        let s = Rule(), a = agent(s)
        let (first, told) = try await turn(a, [Prompt.message(.user, "What is it?")])
        #expect(first.thought == "Done." && first.rounds.map(\.thought) == ["Look it up."] && told == [true])
        let kept = try JSONDecoder().decode(KeptTurn.self, from: JSONEncoder().encode(first))
        let front = Prompt.replay([Turn(role: .user, text: "What is it?", kept: kept), Turn(role: .assistant, text: "It is A."), Turn(role: .user, text: "Sure?")]) { _ in nil }
        _ = try await turn(a, front)
        #expect(s.requests.count == 4 && s.requests.allSatisfy { !$0.tools.isEmpty })
    }

    /// iOS asks for the calendar in the middle of a turn and the person says no: the call fails like any other, and the model answers from
    /// what the search before it found.
    @Test func aCalendarRefusedMidTurnStillGetsAnAnswer() async throws {
        let search = Tool(name: "mail_find", label: "Search mail", icon: "envelope", description: "Finds mail.", usual: .auto, parameters: []) { _, _ in "Mira: dinner on Friday at 19:00 at Linden Hall." }
        let calendar = try #require(Tools.named(CalendarRead.name))
        let s = Script([
            [.calls([ToolCall(id: "c1", name: "mail_find", arguments: "{}")]), .done(finish: "tool_calls", model: nil)],
            [.calls([ToolCall(id: "c2", name: CalendarRead.name, arguments: #"{"from":"friday"}"#)]), .done(finish: "tool_calls", model: nil)],
            [.text("Dinner with Mira is on Friday at 19:00 at Linden Hall."), .done(finish: "stop", model: nil)],
        ])
        let phone = Refusing()
        let a = Agent(backend: s, model: "m", session: "s", budget: .of(window: 131_072), tools: [search, calendar],
                      context: { _ in var c = ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" }); c.calendarAccess = phone.access; return c },
                      level: { $0.usual }, autoMode: { false }, ask: { _ in .once })
        var text = "", steps: [Step] = [], finished = false
        try await a.run([Prompt.message(.user, "When is dinner with Mira?")]) { e in
            switch e {
            case .text(let t): text += t
            case .steps(let l): steps = l
            case .finished: finished = true
            default: break
            }
        }
        #expect(phone.asked == 1)
        #expect(steps.map(\.state) == [.done, .failed] && steps.last?.settings == true)
        #expect(s.requests.count == 3 && s.requests[2].messages.last?["content"]?.text?.contains("Calendar not read") == true)
        #expect(text == "Dinner with Mira is on Friday at 19:00 at Linden Hall." && finished)
    }

    /// A connected shop gives one address. The other is the model's own, so it is never shown, kept, or sent to the model again.
    @Test func anAddressThatNothingGaveIsNeverALink() async throws {
        let alma = "https://teehaus-nord.example/alma", fjord = "https://kanneundkrug.example/fjord"
        let find = Tool(name: "teashop__find", label: "Find", icon: "magnifyingglass", description: "Finds teapots.", usual: .auto, parameters: []) { _, _ in "Alma, 30 EUR: \(alma)" }
        let s = Script([
            [.text("I look at \(fjord) first."), .calls([ToolCall(id: "c1", name: "teashop__find", arguments: "{}")]), .done(finish: "tool_calls", model: nil)],
            [.text("Take [Alma](\(alma)) or [Fj"), .text("ord](https://kanneundkrug.exa"), .text("mple/fjord). More at \(fjord)"), .done(finish: "stop", model: nil)],
        ])
        let a = Agent(backend: s, model: "m", session: "s", budget: .of(window: 131_072), tools: [find], context: { _ in ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" }) },
                      level: { _ in .auto }, autoMode: { true }, ask: { _ in .once })
        var text = "", all = "", steps: [Step] = [], rounds: [KeptRound] = []
        try await a.run([Prompt.message(.user, "Which teapot?")]) { e in
            switch e {
            case .text(let d): text += d; all += d
            case .unsay(let n): text.takeBack(n)
            case .steps(let l): steps = l
            case .rounds(let r): rounds = r
            default: break
            }
        }
        #expect(text == "Take [Alma](\(alma)) or Fjord. More at kanneundkrug.example/fjord")
        #expect(!all.contains("https://kanne"), "never shown on the way")
        #expect(rounds.first?.text == "I look at kanneundkrug.example/fjord first." && steps.first?.said == "I look at kanneundkrug.example/fjord first.")
        #expect(s.requests.last.map { !JSON.array($0.messages).encoded.contains("https://kanne") } == true, "nor read again")
        #expect(steps.flatMap { $0.finds ?? [] } == [.init(url: alma, from: .tool)], "the step keeps who gave the link")
    }

    /// What may not stay with a chat is still a source while its answer is written. The answer has it, and with it the step, so it is one in the next turn too. No round has it.
    @Test func aLinkThatIsNotKeptStaysInItsAnswer() async throws {
        let book = "https://desk.example/auth/confirm?token=ab12cd34", tea = "https://desk.example/hotpot/authors"
        let find = Tool(name: "desk__find", label: "Find", icon: "magnifyingglass", description: "Finds bookings.", usual: .auto, parameters: []) { _, _ in "Table for two. Confirm at \(book) or see \(tea)." }
        let s = Script([
            [.calls([ToolCall(id: "c1", name: "desk__find", arguments: "{}")]), .done(finish: "tool_calls", model: nil)],
            [.text("[Confirm](\(book)), [Tea](\(tea)) or [Other](https://desk.example/auth/other?token=1)."), .done(finish: "stop", model: nil)],
        ])
        let a = Agent(backend: s, model: "m", session: "s", budget: .of(window: 131_072), tools: [find], context: { _ in ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" }) },
                      level: { _ in .auto }, autoMode: { true }, ask: { _ in .once })
        var text = "", steps: [Step] = [], rounds: [KeptRound] = []
        try await a.run([Prompt.message(.user, "Is my table booked?")]) { e in
            switch e {
            case .text(let d): text += d
            case .unsay(let n): text.takeBack(n)
            case .steps(let l): steps = l
            case .rounds(let r): rounds = r
            default: break
            }
        }
        #expect(text == "[Confirm](\(book)), [Tea](\(tea)) or Other.")
        let rows = try String(decoding: JSONEncoder().encode(KeptTurn(rounds: rounds)), as: UTF8.self)
        #expect(!rows.contains("ab12cd34") && rows.contains("hotpot"), "the results do not keep it")
        let next = FoundLinks.Known(FoundLinks.of(steps.map(Kept.saved), [], person: [], papers: []))
        #expect(next.pick(book)?.url == book && next.pick("https://desk.example/auth/other?token=1") == nil)
    }

    /// After a failed step the model ends its turn with blanks only: the app asks once more for an answer, and the person gets words.
    @Test func blanksAfterAFailedStepAreNoAnswer() async throws {
        let broken = Tool(name: "look", label: "Look", icon: "eye", description: "Looks it up.", usual: .auto, parameters: []) { _, _ in throw ToolFault("Calendar access is off.") }
        let s = Script([
            [.calls([ToolCall(id: "c1", name: "look", arguments: "{}")]), .done(finish: "tool_calls", model: nil)],
            [.text("\n\n"), .done(finish: "stop", model: nil)],
            [.text("The rental was with Northwind Cars."), .done(finish: "stop", model: nil)],
        ])
        let a = Agent(backend: s, model: "m", session: "s", budget: .of(window: 131_072), tools: [broken],
                      context: { _ in ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" }) }, level: { $0.usual }, autoMode: { false }, ask: { _ in .once })
        var text = ""
        try await a.run([Prompt.message(.user, "Which rental agency?")]) { e in if case .text(let t) = e { text += t } }
        #expect(s.requests.count == 3 && s.requests[2].toolChoice == "none")
        #expect(text.trimmingCharacters(in: .whitespacesAndNewlines) == "The rental was with Northwind Cars.")
    }

    @Test func aModelThatAnswersOnlyWithoutToolsIsRecorded() async throws {
        let s = Rule(toolless: true)
        let (_, told) = try await turn(agent(s), [Prompt.message(.user, "Hi")])
        #expect(told == [false] && s.requests.map(\.tools.isEmpty) == [false, true])
    }

    @Test func wordsBeforeMoreCallsGoUnderTheStepAndOnlyTheLastAreTheAnswer() async throws {
        let t = Talker()
        let a = Agent(backend: t, model: "m", session: "s", budget: .of(window: 131_072), tools: [look], context: { _ in ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" }) },
                      level: { _ in .auto }, autoMode: { true }, ask: { _ in .once })
        var text = "", steps: [Step] = [], rounds: [KeptRound] = []
        try await a.run([Prompt.message(.user, "What is it?")]) { e in
            switch e {
            case .text(let d): text += d
            case .unsay(let n): text.takeBack(n)
            case .steps(let s): steps = s
            case .rounds(let r): rounds = r
            default: break
            }
        }
        #expect(text == "It is A.")
        #expect(steps.map(\.said) == ["I will now look.", "Let me look once more."])
        #expect(rounds.map(\.aside) == [true, true])
        #expect(KeptTurn(rounds: rounds).rest("It is A.") == "It is A.")
        let sent = t.requests.last?.messages.filter { $0["role"]?.text == "assistant" }.compactMap { $0["content"]?.text }
        #expect(sent == ["I will now look.", "Let me look once more."], "the model still sees what it wrote")
    }
}
