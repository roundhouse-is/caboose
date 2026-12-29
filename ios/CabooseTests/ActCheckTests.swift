import Foundation
import Testing
@testable import Caboose

private final class ActCheckBundle {}

/// `act-check.json`: what is about to be set, with the words it comes from. The Android app reads the same.
@MainActor struct ActCheckTests {
    private let all: JSON, today: Day
    init() throws {
        let url = try #require(Bundle(for: ActCheckBundle.self).url(forResource: "act-check", withExtension: "json"))
        all = try #require(JSON.parse(String(contentsOf: url, encoding: .utf8)))
        today = try #require(Day(all["today"]?.text ?? ""))
    }

    @Test func eachActIsHeldAgainstItsWords() throws {
        let cases = try #require(all["cases"]?.items)
        #expect(cases.count == 361)
        for c in cases {
            func s(_ k: String) -> String { c[k]?.text ?? "" }
            let tool = s("tool"), call = try #require(c["call"]), acts = ActCheck.acts(tool, try #require(Arguments(json: call))) ?? [], name = "\(s("message")) \(call.encoded)"
            let from = (c["texts"]?.items ?? []).map { ActCheck.Source(name: "The mail", text: $0.text ?? "") }
            let others = c["others"].flatMap { Arguments(json: $0) }.flatMap { ActCheck.acts(tool, $0) } ?? []
            let v = acts.isEmpty ? .fits : ActCheck.of(acts, s("message"), from, today, tool, others: others)
            guard case .wrong(let w) = v else {
                #expect(s("is") == (v == .fits ? "fits" : "unsure"), "\(name)")
                if let state = c["state"] { #expect(state.encoded == ActCheck.state(acts, s("message"), from, today, tool).encoded, "\(name)") }
                continue
            }
            #expect(s("is") == w.kind.rawValue, "\(name)")
            // What is right never goes back for what code alone finds.
            #expect(c["right"]?.flag == false, "\(name)")
            #expect(c["at"]?.count == w.at && s("start") == (w.start.map(EventWords.clock) ?? "") && s("end") == (w.end.map(EventWords.clock) ?? ""), "\(name): \(w)")
            #expect(s("told") == ActCheck.told(w, acts, tool), "\(name)")
            #expect(s("step") == ActCheck.step(w, acts), "\(name)")
            #expect(s("card") == ActCheck.card(w), "\(name)")
        }
        #expect(all["doubt"]?.text == ActCheck.told(EventPlan.name))
        let q = all["question"]?["fits"]
        #expect(q?["instructions"]?.text == ActCheck.question.words && ActCheck.question.options.allSatisfy { q?["criteria"]?[$0.0]?.text == $0.1 })
    }

    @Test func aYesToWhatTheAnswerSaidIsNoMistake() {
        let lunch = [ActCheck.Act("Lunch", today.plus(days: 2), 780)]
        #expect(!ActCheck.names("Yes, put it in") && ActCheck.names("Yes, but at 14:00") && ActCheck.names("Yes, on Friday"))
        #expect(ActCheck.agreed(lunch, "The café opens at 13:00. Shall I take 13:00?") && !ActCheck.agreed(lunch, "Shall I put it in?"))
    }

    /// What a folder takes from the subject of a calendar mail, see `Invites`, is never sent back when a chat adds it, also where another zone moves
    /// it to the next day. The day on which the mail came does not pass, also where the subject names a zone: that moves an event by one day at most.
    @Test func aCalendarMailSaysTheSameDayHereAsInAFolder() throws {
        let doc = try vectors("invites"), sent = try #require(Day(String((doc["sent"]?.text ?? "").prefix(10)))); var seen = 0
        for c in try #require(doc["cases"]?.items) where c["ics"] == nil {
            guard let e = c["event"], let start = e["start"]?.text else { continue }
            let subject = c["subject"]?.text ?? "", day = try #require(Day(String(start.prefix(10)))), clock = start.dropFirst(11).split(separator: ":").compactMap { Int($0) }, last = e["last"]?.text.flatMap { Day($0) } ?? day
            let mail = [ActCheck.Source(name: "The mail", text: "From: Mara Example <mara@post.example>\nDate: Mon, 11 Jan 2027 11:00\nSubject: \(subject)\n\nSee you then.")]
            func of(_ d: Day, _ l: Day) -> ActCheck.Verdict { ActCheck.of([.init(e["title"]?.text ?? "", d, clock.count == 2 ? clock[0] * 60 + clock[1] : nil, last: l)], "Put it in my calendar", mail, sent, EventPlan.name) }
            if case .wrong(let w) = of(day, last) { Issue.record("\(subject): \(w)") }
            seen += 1
            // Two days and a zone: the check says nothing.
            if subject.contains("- Wed") { continue }
            #expect(of(sent, sent.plus(days: EventPlan.days(day.iso, last.iso))) != .fits, "\(subject): the day of the mail fits")
        }
        #expect(seen > 20)
    }
    /// The person's own days are where a wrong time comes from, so they are no source.
    @Test func theCalendarIsNoSource() {
        func source(_ name: String, _ result: String) -> ActCheck.Source? { ActCheck.source(KeptCall(id: "1", name: name, arguments: "{}", result: result)) }
        #expect(source("calendar_read", "Lesson, Thursday 7 January, 15:30") == nil && source("email_read", "Error: no mail") == nil)
        #expect(source("email_read", "On 7 January at 16:15")?.name == "The mail")
    }
}

/// Gives each request the next of its calls, then answers.
private nonisolated final class Calls: ChatBackend, @unchecked Sendable {
    private let lock = NSLock(), calls: [[String]]
    private var sent: [ChatRequest] = []
    /// One list for each round: the calls that the model makes together.
    init(_ calls: [[String]]) { self.calls = calls }
    convenience init(_ calls: [String]) { self.init(calls.map { [$0] }) }
    var requests: [ChatRequest] { lock.withLock { sent } }
    func chat(_ r: ChatRequest) -> AsyncThrowingStream<ChatEvent, Error> {
        let n = lock.withLock { sent.append(r); return sent.count - 1 }
        return AsyncThrowingStream { c in
            if n < calls.count { c.yield(.calls(calls[n].enumerated().map { ToolCall(id: "c\(n)-\($0.offset)", name: EventPlan.name, arguments: $0.element) })) } else { c.yield(.text("Done.")) }
            c.yield(.done(finish: "stop", model: nil)); c.finish()
        }
    }
}

/// Whole turns in which the model reads a paper about a lesson and takes the time of another one. The paper is invented.
@MainActor struct CheckedTurnTests {
    private let day = Day(.now, .current).plus(days: 12)
    private final class Seen { var misfit: [ActCheck.Wrong?] = [], asked: [String] = [], judged = 0, steps: [Step] = [], told = "", rounds = 0, args: [String] = [] }

    private func add(_ at: String..., on: Day? = nil, title: String = "Cello lesson") -> String {
        "{\"events\":[" + at.map { let p = $0.split(separator: "-"); return "{\"title\":\"\(title)\",\"start\":\"\((on ?? day).iso)T\(p[0])\"" + (p.count > 1 ? ",\"end\":\"\((on ?? day).iso)T\(p[1])\"" : "") + ",\"location\":\"Room 2\"}" }.joined(separator: ",") + "]}"
    }
    private var said: String { "\(day.day) \(["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"][day.month - 1]) \(day.year)" }
    private var lesson: String { "Hello, there is an extra cello lesson on \(said), 16:15 to 17:00, room 2.\nMs Adler" }

    /// Each message has a number: without one, a start that is the minute of the clock counts as a guess, and the test would fail at that time of day.
    private func turn(_ words: String, _ paper: String, _ calls: [String], right: Double = 0.9, before: String = "", came: [String] = [], minute: Int? = nil, touch: EventChange? = nil, together: [[String]]? = nil, reads: [String] = []) async throws -> Seen {
        let seen = Seen(), b = Calls(together ?? calls.map { [$0] })
        // Stands in for the calendar: it keeps what would be written.
        var tool = Tool(name: EventPlan.name, label: "Add", icon: "calendar", description: "d", usual: .ask, parameters: []) { a, c in seen.args.append(a.json.encoded); seen.misfit.append(c.misfit); return "Added." }
        if touch != nil { tool.settle = { a, _ in Settled(arguments: a, question: "Add?", plan: try EventPlan(a)) } }
        var a = Agent(backend: b, model: "m", session: "s", budget: .of(window: 131_072), tools: [tool], context: { _ in ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" }) },
                      level: { _ in .ask }, autoMode: { touch == nil }, ask: { if let touch { _ = $0.plan?.change(touch) }; seen.asked.append($0.summary); return .once })
        a.question = words; a.answerBefore = before; a.came = came
        if let minute { a.minute = { minute } }
        a.sources = { _, _ in [ActCheck.Source(name: "The paper", text: paper)] }
        if !reads.isEmpty { a.reads = { _ in reads.map { ActCheck.Source(name: "The mail", text: $0) } } }
        a.decide = { _, _, _ in seen.judged += 1; return .of(.obj(("fits", .obj(("probabilities", .obj(("fits", .of(right)), ("not", .of(1 - right)))))))) }
        try await a.run([.object([.init("role", .string("user")), .init("content", .string(words))])]) { if case .steps(let s) = $0 { seen.steps = s } }
        seen.rounds = b.requests.count; seen.told = b.requests.dropFirst().first?.messages.last?["content"]?.text ?? ""
        return seen
    }

    @Test func threeTimesForOneLessonGoBackAndOneIsAdded() async throws {
        let s = try await turn("Put lesson 2 in my calendar", lesson, [add("15:30-17:00", "15:30-16:15", "16:15-17:00"), add("16:15-17:00")])
        #expect(s.misfit == [nil] && s.asked.isEmpty && s.judged == 0 && s.told.contains("Add it once"), "\(s.told)")
        #expect(s.steps.map(\.corrected) == ["3 times for one event, \"Cello lesson\". The paper says 16:15 to 17:00.", nil])
        #expect(!DoneCheck.changed(Array(s.steps.prefix(1))) && DoneCheck.changed(s.steps), "a step that went back is no act")
    }
    /// "Put the choir in, but at 19:00": what an earlier turn read still has the weekday of the choir, whatever the message names. Red while only what
    /// `sources` gave counted, which has nothing of an earlier turn for a message that names a time: the weekday was dropped and nobody was asked.
    @Test func aMailOfAnEarlierTurnStillHasTheWeekdayWhenTheMessageNamesATime() async throws {
        let other = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"][day.weekday % 7]
        let call = "{\"events\":[{\"title\":\"Choir\",\"start\":\"\(day.iso)T19:00\",\"weekday\":\"\(other)\"}]}"
        let mail = "Hello, the choir sings on \(other) \(said) at 20:00.\nMs Adler"
        let with = try await turn("Put the choir in, but at 19:00", "", [call], reads: [mail])
        #expect(with.args.count == 1 && with.args[0].contains("weekday"), "\(with.args)")
        let without = try await turn("Put the choir in, but at 19:00", "", [call])
        #expect(without.args.count == 1 && !without.args[0].contains("weekday"), "\(without.args)")
    }
    @Test func aModelThatStaysWithItIsNotHeldUpAndTheCardSaysWhatTheSourceHas() async throws {
        let s = try await turn("Put lesson 2 in my calendar", lesson, [add("15:30-16:15"), add("15:30-16:15")])
        #expect(s.rounds == 3 && s.misfit.count == 1 && s.asked.isEmpty)
        #expect(s.misfit.first??.start == 975 && s.misfit.first??.end == 1_020)
    }
    /// The card asks, and the person sets the time themselves: then nothing is left to say about it. A new title alone settles no time.
    @Test func theNoteGoesWhenThePersonSetsTheTime() async throws {
        let calls = [add("15:30-16:15"), add("15:30-16:15")]
        let time = try await turn("Put lesson 2 in my calendar", lesson, calls, touch: EventChange(start: 975))
        #expect(time.asked.count == 1 && time.misfit == [nil], "\(time.misfit)")
        // The card that asks tells of the start too, not only of a day. Red while only a day was told.
        #expect(time.asked[0].contains("The paper says 16:15."), "\(time.asked)")
        let title = try await turn("Put lesson 2 in my calendar", lesson, calls, touch: EventChange(title: "Cello, room 2"))
        #expect(title.asked.count == 1 && title.misfit.first??.start == 975)
    }
    @Test func aDayThatStaysWrongIsAskedAlsoInAutoMode() async throws {
        let s = try await turn("Put lesson 2 in my calendar", lesson, [add("16:15-17:00", on: day.plus(days: 1)), add("16:15-17:00", on: day.plus(days: 1))])
        #expect(s.asked.count == 1 && s.asked[0].contains("The paper says") && s.misfit.count == 1, "\(s.asked)")
    }
    @Test func onlyWhatCodeCannotReadIsAskedAndARightOneIsAddedAtOnce() async throws {
        let one = try await turn("Put lesson 2 in my calendar", lesson, [add("16:15-17:00")])
        #expect(one.judged == 0 && one.rounds == 2 && one.misfit == [nil])
        let other = "Hello, choir sings on \(said) at 19:30. Singers come well before it.\nMs Adler"
        let two = try await turn("Add the choir evening for 1 singer", other, [add("18:40", title: "Choir evening")])
        #expect(two.judged == 1 && two.rounds == 2 && two.misfit == [nil], "\(two.judged) \(two.rounds) \(two.misfit) \(two.told)")
        // It doubts: once more, and then the person has it.
        let three = try await turn("Add the practice for 1 singer", other, Array(repeating: add("17:40", title: "Choir practice"), count: 2), right: 0.1)
        #expect(three.judged == 1 && three.misfit.count == 1 && three.steps.map { $0.corrected != nil } == [true, false])
    }
    /// Two lessons on two days, a call for each in one round, both with the old time: both go back, and the model has only the right ones to add.
    @Test func twoLessonsOnTwoDaysInOneRoundBothGoBackOnce() async throws {
        let next = day.plus(days: 1), months = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"]
        func on(_ d: Day) -> String { "\(d.day) \(months[d.month - 1]) \(d.year)" }
        let paper = "Hello, the cello lesson is on \(on(day)), 16:15 to 17:00, room 2.\nThe next cello lesson is on \(on(next)), 16:15 to 17:00, room 2.\nMs Adler"
        let s = try await turn("Put both lessons in my calendar", paper, [], together: [[add("15:30-16:15"), add("15:30-16:15", on: next)], [add("16:15-17:00"), add("16:15-17:00", on: next)]])
        #expect(s.rounds == 3 && s.misfit == [nil, nil] && s.asked.isEmpty && s.judged == 0, "\(s.rounds) \(s.misfit) \(s.told)")
    }
    /// A model that names the event a little otherwise each time is held up once, not at every name.
    @Test func aRenamedEventGoesBackOnlyOnce() async throws {
        let s = try await turn("Put lesson 2 in my calendar", lesson, [add("15:30-16:15"), add("15:30-16:15", title: "Extra cello lesson")])
        #expect(s.rounds == 3 && s.misfit.count == 1 && s.asked.isEmpty && s.judged == 0, "\(s.rounds) \(s.misfit)")
    }
    /// The minute of the clock is a guess only where neither the paper nor the answer that the person said yes to has it.
    @Test func aStartNearNowThatThePaperOrTheAnswerNamesIsNoGuess() async throws {
        func now(_ words: String, _ paper: String, before: String = "") async throws -> Seen { try await turn(words, paper, [add("13:47")], before: before, minute: 13 * 60 + 50) }
        let named = try await now("Put the lesson in my calendar", "Hello, there is an extra cello lesson on \(said) at 13:47.\nMs Adler")
        #expect(named.rounds == 2 && named.misfit == [nil], "\(named.told)")
        let yes = try await now("Yes please", "", before: "It is at 13:47. Shall I put it in?")
        #expect(yes.rounds == 2 && yes.misfit == [nil], "\(yes.told)")
        let guess = try await now("Put the lesson in my calendar", "Hello, there is an extra cello lesson on \(said).\nMs Adler")
        #expect(guess.misfit.isEmpty && guess.told == EventDay.noTime)
    }
    /// The photo of a letter counts for the check as long as it counts for the weekday, see `EventDay`. Red while only a photo of the newest message did.
    @Test func aPhotoOfTheMessageBeforeCanHaveTheDay() async throws {
        let s = try await turn("Put trip 2 in my calendar", "My dentist is on \(said) at 09:00. What is on photo 1?", [add("14:30-15:30", title: "Swimming trip")], came: ["ask", "photo", "ask"])
        #expect(s.rounds == 2 && s.judged == 0 && s.steps.map(\.corrected) == [nil], "\(s.steps.map(\.corrected))")
    }
    /// Whoever says yes to a time in the answer before has settled it, whatever the paper says.
    @Test func aYesSettlesTheTime() async throws {
        let s = try await turn("Yes please", lesson, [add("16:00-17:00")], before: "It is at 16:15. You wanted to be there early, so shall I put in 16:00?")
        #expect(s.rounds == 2 && s.misfit == [nil])
    }
}
