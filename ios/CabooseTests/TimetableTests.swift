import Foundation
import SwiftData
import Testing
import UserNotifications
@testable import Caboose

/// The cases of ScheduleTest, RunDraftTest, RunToolsTest, RunsTest and AfterRunTest on Android.
@MainActor struct TimetableRuleTests {
    private static let berlin: Calendar = { var c = Calendar(identifier: .gregorian); c.timeZone = TimeZone(identifier: "Europe/Berlin")!; return c }()
    private func at(_ s: String) -> Date { When.date(s)! }
    private func next(_ kind: String, _ h: Int, _ m: Int, _ now: String, once: Date? = nil) -> Date? { Repeat(kind)?.next(h, m, once: once, after: at(now), calendar: Self.berlin) }

    @Test func dailyAndWeekdays() {
        #expect(next("daily", 7, 30, "2026-12-11T06:00:00+01:00") == at("2026-12-11T07:30:00+01:00"))
        for now in ["2026-12-11T07:30:00+01:00", "2026-12-11T07:31:00+01:00"] { #expect(next("daily", 7, 30, now) == at("2026-12-12T07:30:00+01:00")) }
        for now in ["2026-12-11T09:00:00+01:00", "2026-12-12T01:00:00+01:00"] { #expect(next("weekdays", 7, 30, now) == at("2026-12-14T07:30:00+01:00")) }
        #expect(next("weekdays", 7, 30, "2026-12-10T20:00:00+01:00") == at("2026-12-11T07:30:00+01:00"))
    }
    @Test func weeklyAndOnce() {
        #expect(next("weekly:7", 9, 0, "2026-12-11T09:00:00+01:00") == at("2026-12-13T09:00:00+01:00"))
        #expect(next("weekly:5", 10, 0, "2026-12-11T09:00:00+01:00") == at("2026-12-11T10:00:00+01:00"))
        #expect(next("weekly:5", 10, 0, "2026-12-11T10:00:00+01:00") == at("2026-12-18T10:00:00+01:00"))
        #expect(next("weekly:9", 7, 0, "2026-12-11T06:00:00+01:00") == nil && next("weekly:x", 7, 0, "2026-12-11T06:00:00+01:00") == nil)
        #expect(next("once", 8, 0, "2026-12-11T06:00:00+01:00", once: at("2026-12-11T08:00:00+01:00")) == at("2026-12-11T08:00:00+01:00"))
        #expect(next("once", 8, 0, "2026-12-11T06:00:00+01:00", once: at("2026-12-11T05:00:00+01:00")) == nil)
    }
    @Test func aChangeOfTheClockKeepsTheTimeOnTheWall() {
        #expect(next("daily", 7, 30, "2026-03-28T08:00:00+01:00") == at("2026-03-29T05:30:00Z"))
        #expect(next("daily", 2, 30, "2026-03-28T03:00:00+01:00") == at("2026-03-29T01:30:00Z"))
        #expect(next("daily", 7, 30, "2026-10-24T08:00:00+02:00") == at("2026-10-25T06:30:00Z"))
        #expect(next("weekly:6", 7, 30, "2026-03-22T12:00:00+01:00") == at("2026-03-28T07:30:00+01:00"))
        #expect(next("weekly:7", 7, 30, "2026-03-22T12:00:00+01:00") == at("2026-03-29T05:30:00Z"))
    }
    @Test func kindsAndStates() {
        #expect(Repeat("weekly:0") == nil && Repeat("fortnightly") == nil && Repeat("weekly:3")?.kind == "weekly:3" && Repeat("weekly:3")?.label == "Weekly, Wednesday")
        func state(_ on: Bool, _ last: RunEnd?, _ done: Bool, _ next: Bool, late: Bool = false) -> RunState { .of(on: on, done: done, last: last, late: late, isNext: next) }
        #expect(state(true, nil, false, true) == .next && state(true, .ok, false, false) == .on && state(true, .fault, false, true) == .failed)
        #expect(state(false, .ok, false, false) == .paused && state(false, .ok, true, false) == .done)
        // What the iPhone has besides.
        #expect(state(true, .open, false, true) == .needsYou && state(true, .fault, false, true, late: true) == .waiting && state(true, .running, false, true) == .running)
    }
    @Test func aRunSaysWhenAndHowItEnded() {
        let at = Date(milliseconds: 1_765_524_600_000), utc = TimeZone(identifier: "UTC")!
        #expect([RunEnd.ok, .fault, .missed, .open].map { AutomationRun(at: at, $0).line(utc) } == ["Fri 12 Dec 07:30 · done", "Fri 12 Dec 07:30 · failed", "Fri 12 Dec 07:30 · did not run", "Fri 12 Dec 07:30 · needs you"])
        let many = AutomationRun(at: at, .missed); many.times = 3
        #expect(many.line(utc) == "3 times until Fri 12 Dec 07:30 · did not run")
    }

    // MARK: The draft

    private let known: Set = ["web_search", "web_fetch", "calendar_read"], words = "every monday at 8 tell me what is on this week"
    private let good = #"{"name":"Week ahead","prompt":"List my week.","kind":"weekly","weekday":1,"hour":8,"minute":0,"tools":["calendar_read","made_up"],"needs_place":false}"#
    private func parse(_ raw: String) -> RunDraft? { .parse(raw, words, known) }

    @Test func aPlanIsReadAlsoFromAmongOtherWords() {
        #expect(parse("Sure, here it is:\n```json\n\(good)\n```") == RunDraft(name: "Week ahead", prompt: "List my week.", times: .weekly(1), hour: 8, minute: 0, tools: ["calendar_read"]))
    }
    @Test func whatAPlanLeavesOutHasAPlainDefault() throws {
        let d = try #require(parse(#"{"kind":"hourly","hour":"31","minute":null,"weekday":9,"date":"soon","name":" ","tools":"web_search"}"#))
        #expect(d.times == .daily && d.hour == 23 && d.minute == 0 && d.day == nil && d.prompt == words && !d.name.isEmpty && d.name.count <= 31 && d.tools == [])
        #expect(parse(#"{"kind":"once","date":"2026-12-24"}"#)?.day == When.date("2026-12-24"))
    }
    @Test(arguments: ["", "I can do that!", "{", "}{", "[]", "{not json}", #"{"error":"busy"}"#, #"{"name":{"a":1}}"#]) func anythingElseIsNoPlan(_ raw: String) { #expect(parse(raw) == nil) }

    private func ask(_ replies: String...) async throws -> (RunDraft?, [[JSON]]) {
        var asked: [[JSON]] = []
        let d = try await RunDraft.of("system", words, known) { asked.append($0); return replies[asked.count - 1] }
        return (d, asked)
    }
    @Test func aBadAnswerIsSentBackOnce() async throws {
        let (d, asked) = try await ask("I will tell you every Monday.", good)
        #expect(d?.name == "Week ahead" && asked.count == 2 && asked[1].map { $0["role"]?.text } == ["system", "user", "assistant", "user"] && asked[1][2]["content"]?.text == "I will tell you every Monday.")
        #expect(try await ask("", good).1[1].count == 2, "some servers refuse a message without words")
        #expect(try await ask(good).1.count == 1)
        let (none, twice) = try await ask("no", #"{"hour""#)
        #expect(none == nil && twice.count == 2)
    }

    // MARK: Its tools

    @Test func aRunGetsOnlyTheToolsItsDraftShowed() {
        #expect(RunTools.hold(Tools.all, ["web_search"]).map(\.name) == ["web_search"] && RunTools.hold(Tools.all, []).isEmpty)
        let any = RunTools.hold(Tools.all + MailTools.all, nil).map(\.name)
        #expect(any.contains("alarm_set") && any.contains("email_search") && !any.contains { ["ui_show", "location_read", "maps_open", "email_draft", "email_send"].contains($0) })
    }
    @Test func aDraftThatSearchesMayAlsoReadThePagesItFinds() {
        let all: Set = ["web_search", "web_fetch", "alarm_set"]
        #expect(RunTools.drafted(["web_search", "made_up"], all) == ["web_search", "web_fetch"] && RunTools.drafted(["alarm_set"], all) == ["alarm_set"] && RunTools.drafted(["web_search"], all.subtracting(["web_fetch"])) == ["web_search"])
    }
    @Test func theTextSaysWhatWillHappen() {
        func access(_ n: [String], auto: Bool = false, _ level: Permission? = nil) -> String { RunTools.access(n.compactMap(Tools.named), { level ?? $0.usual }, auto: auto) }
        #expect(access([]) == "Read only. No sending." && access(["web_search"], auto: true) == "Read only. No sending." && access(["web_search", "memory_save"]) == "Reads, and saves to this iPhone.")
        #expect(access(["alarm_set"]).hasSuffix("Each action asks first.") && access(["alarm_set"], auto: true).hasSuffix("Auto mode is on, so nothing asks first.") && access(["alarm_set"], .auto).hasSuffix("Runs without asking: \(Tools.named("alarm_set")!.label)."))
        #expect(access(["alarm_set", "image_generate"]).hasSuffix("Runs without asking: \(Tools.named("image_generate")!.label). Everything else asks first."))
        #expect(RunTools.access(nil, { $0.usual }, auto: false).hasPrefix("Any tool"))
    }
}

/// What starts a run and how it ends. iOS is a stand-in here, because it starts nothing in the background on a simulator.
@MainActor struct TimetableTests {
    private final class Seen {
        var now = When.date("2026-12-14T06:00")!, open = true
        var planned: [RunPhone.Timed] = [], keep: Set<String> = [], posted: [(id: String, title: String, text: String, reply: Bool)] = [], dropped: [String] = [], wake: Date?
        let log = RunLog(file: nil)
    }
    private func table(_ s: StandIn, lock: AppLock? = nil) throws -> (Router, Timetable, Seen) {
        let (a, _) = try saved(s, lock: lock), r = Router(a), seen = Seen()
        a.away = Away(beat: .milliseconds(20), open: { seen.open }, longer: { _, _, _ in nil }, tell: { n, _ in Issue.record("a run has its own notices, not \(n)"); return true })
        r.timetable.phone = RunPhone(now: { seen.now }, plan: { seen.planned = $0; seen.keep = $1 }, post: { id, _, title, text, reply in seen.posted.append((id, title, text, reply)) }, drop: { id, _ in seen.dropped.append(id) }, wake: { seen.wake = $0 }, times: seen.log)
        return (r, r.timetable, seen)
    }
    private func draft(_ times: Repeat = .daily, _ hour: Int = 7, day: Date? = nil, tools: Set<String>? = []) -> RunDraft { RunDraft(name: "Morning", prompt: "Brief me", times: times, hour: hour, minute: 0, day: day, tools: tools) }
    private func at(_ s: String) -> Date { When.date(s)! }
    private func id(_ s: String) -> String { "run:1:\(Int(at(s).timeIntervalSince1970))" }

    @Test func aDueRunIsAnsweredAndTold() async throws {
        let s = try StandIn(.words("**Sunny**, two meetings.")), (r, t, seen) = try table(s)
        let a = t.keep(draft())
        #expect(a.due == at("2026-12-14T07:00") && a.state(seen.now, next: t.next) == .next)
        await t.serve()
        #expect(seen.planned.count == 60 && seen.planned[0] == .init(id: id("2026-12-14T07:00"), thread: RunBell.stack, title: "Morning", at: at("2026-12-14T07:00")) && seen.wake == at("2026-12-14T07:00") && s.chats.isEmpty)
        seen.now = at("2026-12-14T07:20"); seen.open = false
        await t.serve()
        #expect(a.runs.map(\.end) == [.ok] && a.last?.text == "Sunny, two meetings." && a.due == at("2026-12-15T07:00"))
        #expect(seen.posted.map(\.id) == [id("2026-12-14T07:00")] && seen.posted[0].title == "Morning" && seen.posted[0].text == "Sunny, two meetings." && seen.posted[0].reply, "the result has the name of the notice that said it is time")
        #expect(seen.planned.first?.at == at("2026-12-15T07:00") && seen.keep.contains(id("2026-12-14T07:00")) && seen.wake == a.due)
        let chat = try #require(r.app.store.chat(a.last?.chat?.uuidString ?? ""))
        #expect(chat.title == "Morning" && chat.ordered.map(\.text) == ["Brief me", "**Sunny**, two meetings."])
        #expect(s.chats.count == 1)
    }

    /// The chat may use what is under the lock, and a notice can be read on a locked phone.
    /// More goes to the model than the card shows: an entry that does not fit the words of the search is told as well.
    @Test(arguments: [#"{"from":"2026-12-15"}"#, #"{"from":"2026-12-15","words":"appointment"}"#]) func aRunThatReadYourHealthIsToldWithoutItsWords(_ args: String) async throws {
        let s = try StandIn(.call("calendar_read", args), .words("Your blood test is at 08:00."))
        let (r, t, seen) = try table(s, lock: AppLock(evaluate: { _ in false }, canEvaluate: { true }))
        r.app.calendarAccess = CalendarAccess(status: { .fullAccess }, consent: { true }, request: { true })
        _ = r.app.folders.work.addTyped(r.app.folders.work.startHealth(), FolderEntry(kind: .appointment, words: "Blood test", value: "2026-12-15T08:00", quote: "Added by you", mail: 0, at: .now)); try r.app.store.context.save()
        let a = t.keep(draft(tools: nil))
        seen.now = at("2026-12-14T07:20"); seen.open = false
        await t.serve()
        #expect(s.chats.last?.body.contains("Blood test") == true, "the run may use it")
        #expect(a.last?.text == "Your blood test is at 08:00.", "the run keeps its answer")
        #expect(seen.posted.map(\.text) == [HealthWords.runReady])
    }

    /// The server refuses after the run read what is under the lock. It has no result, so the notice does not say that one is ready.
    @Test func aRunThatBrokeOffAfterYourHealthIsToldWithoutItsWords() async throws {
        let s = try StandIn(.call("calendar_read", #"{"from":"2026-12-15"}"#), .json(403, #"{"error":{"message":"no with your blood test"}}"#))
        let (r, t, seen) = try table(s, lock: AppLock(evaluate: { _ in false }, canEvaluate: { true }))
        r.app.calendarAccess = CalendarAccess(status: { .fullAccess }, consent: { true }, request: { true })
        _ = r.app.folders.work.addTyped(r.app.folders.work.startHealth(), FolderEntry(kind: .appointment, words: "Blood test", value: "2026-12-15T08:00", quote: "Added by you", mail: 0, at: .now)); try r.app.store.context.save()
        let a = t.keep(draft(tools: nil))
        seen.now = at("2026-12-14T07:20"); seen.open = false
        await t.serve()
        #expect(a.last?.end == .fault && seen.posted.map(\.title) == ["Morning broke off"] && seen.posted.map(\.text) == [HealthWords.runBroke])
    }

    @Test func resultsOfSeveralSchedulesStandInOneStackWithASummary() {
        let a = UNMutableNotificationContent(), b = UNMutableNotificationContent()
        RunBell.stacked(a, "Morning"); RunBell.stacked(b, "Evening")
        #expect(a.threadIdentifier == b.threadIdentifier && a.threadIdentifier == RunBell.stack)
        #expect(a.summaryArgument == "Morning" && b.summaryArgument == "Evening" && a.summaryArgumentCount == 1)
        for k in [RunBell.category, RunBell.waitingCategory] { #expect(k.categorySummaryFormat == "%u more from %@" && !k.hiddenPreviewsBodyPlaceholder.isEmpty) }
        #expect(RunBell.category.actions.map(\.identifier) == [RunBell.reply] && RunBell.waitingCategory.actions.isEmpty)
        #expect(RunBell.category.identifier == RunBell.answered && RunBell.waitingCategory.identifier == RunBell.waiting)
    }

    @Test func aReplyGoesOnInTheChatOfTheRun() async throws {
        let s = try StandIn(.words("**Sunny**, two meetings."), .words("Take a coat.")), (r, t, seen) = try table(s), a = t.keep(draft())
        seen.now = at("2026-12-14T07:00"); seen.open = false; await t.serve()
        // Reply opens the app.
        seen.open = true
        #expect(t.reply(id("2026-12-14T07:00"), "And tomorrow?"))
        let c = try #require(r.now)
        await c.wait()
        #expect(c.chat?.id == a.last?.chat && c.entries.map(\.text) == ["Brief me", "**Sunny**, two meetings.", "And tomorrow?", "Take a coat."] && s.chats.count == 2)
    }
    @Test func aReplyToARunWithoutItsChatMakesOneWithTheResult() async throws {
        let s = try StandIn(.words("**Sunny**, two meetings."), .words("Take a coat.")), (r, t, seen) = try table(s), a = t.keep(draft())
        seen.now = at("2026-12-14T07:00"); seen.open = false; await t.serve()
        a.last?.chat = nil
        // Reply opens the app.
        seen.open = true
        #expect(t.reply(id("2026-12-14T07:00"), "And tomorrow?"))
        let c = try #require(r.now)
        await c.wait()
        #expect(c.chat?.title == "Morning" && c.entries.map(\.text) == ["Brief me", "Sunny, two meetings.", "And tomorrow?", "Take a coat."])
        let asked = try #require(s.chats.last?.body)
        #expect(asked.contains("Sunny, two meetings.") && asked.contains("And tomorrow?"))
    }

    /// The tap on the notice, a start by iOS, the opened app and Shortcuts, all for the same time.
    @Test func startsAtTheSameMomentAreOneRun() async throws {
        let s = try StandIn(.words("Yes.", gap: 0.1), .words("Again.")), (r, t, seen) = try table(s), a = t.keep(draft()), name = id("2026-12-14T07:00")
        seen.now = at("2026-12-14T07:00"); seen.open = false
        async let ios: Void = t.serve()
        async let opened: Void = t.wake()
        async let shortcut: Void = t.exact(1)
        #expect(t.tapped(name) && t.tapped(name) && r.now?.chat?.id == a.last?.chat)
        _ = try await (ios, opened, shortcut)
        #expect(a.runs.count == 1 && a.last?.end == .ok && s.chats.count == 1)
        #expect(t.tapped(name) && a.runs.count == 1, "a late tap shows what it wrote")
        await t.serve(); try await t.exact(a.number)
        #expect(a.runs.count == 1 && s.chats.count == 1 && seen.dropped.contains(name))
    }
    @Test func aStartByHandTakesTheNoticeOfItsTimeBack() async throws {
        let s = try StandIn(.words("Early."), .words("On time.")), (_, t, seen) = try table(s), a = t.keep(draft()), name = id("2026-12-14T07:00")
        // Before its time it is one more run, and the time stays.
        await t.start(a, .person)?.wait(); await t.serve()
        #expect(a.due == at("2026-12-14T07:00") && a.last?.slot == nil && !seen.dropped.contains(name) && seen.planned.first?.id == name)
        seen.now = at("2026-12-14T07:00")
        await t.start(a, .person)?.wait(); await t.serve()
        #expect(a.due == at("2026-12-15T07:00") && a.runs.count == 2 && seen.dropped.contains(name) && seen.planned.first?.id == id("2026-12-15T07:00") && s.chats.count == 2)
    }
    /// Then the notice comes a minute later, and only when Shortcuts did not start the run.
    @Test func shortcutsStartsAtTheTimeWithoutANotice() async throws {
        let s = try StandIn(.words("Yes.")), (_, t, seen) = try table(s), a = t.keep(draft())
        seen.now = at("2026-12-14T06:59")
        try await t.exact(a.number); await t.serve()
        #expect(a.last?.slot == at("2026-12-14T07:00") && a.due == at("2026-12-15T07:00"), "a moment early is its time")
        #expect(seen.planned.first?.at == at("2026-12-15T07:01") && seen.planned.first?.id == id("2026-12-15T07:00"))
        seen.now = at("2026-12-15T07:00") + 30; t.plan(); await t.serve()
        #expect(a.runs.count == 2 && s.chats.count == 2)
    }
    @Test func missedTimesAreOneLineAndOneRun() async throws {
        let s = try StandIn(.words("Yes.")), (r, t, seen) = try table(s), a = t.keep(draft())
        s.sleep(true)
        seen.now = at("2026-12-17T08:00"); await t.serve()
        #expect(r.app.link == .down && a.state(seen.now, next: t.next) == .waiting && a.due == at("2026-12-17T07:00") && s.chats.isEmpty)
        #expect(a.runs.map(\.end) == [.missed] && a.runs[0].times == 3 && a.runs[0].at == at("2026-12-16T07:00"))
        seen.now = at("2026-12-19T08:00"); await t.serve()
        #expect(a.runs.count == 1 && a.runs[0].times == 5 && a.due == at("2026-12-19T07:00"))
        s.sleep(false)
        await t.serve()
        #expect(Set(a.runs.map(\.end)) == [.missed, .ok] && a.due == at("2026-12-20T07:00") && s.chats.count == 1)
    }
    /// For the timing record: when each time was due, when its run began, what began it and how it ended. Numbers only.
    @Test func eachTimeKeepsWhenItWasDueAndHowItBegan() async throws {
        // The 14th is late from the background, the 15th and 16th are missed, the 17th begins in the open app, and a start by hand has no time.
        let s = try StandIn(.words("Yes."), .words("Again."), .words("Early.")), (_, t, seen) = try table(s), a = t.keep(draft())
        seen.now = at("2026-12-14T07:20"); seen.open = false; await t.serve()
        seen.now = at("2026-12-17T09:00"); seen.open = true; await t.wake()
        try await until { t.running(a) == nil && seen.log.runs.last?.end != nil }
        await t.start(a, .person)?.wait()
        let got = seen.log.runs.map { [$0.planned, $0.started, $0.way?.rawValue, $0.end?.rawValue] as [AnyHashable?] }
        #expect(got == [[at("2026-12-14T07:00"), at("2026-12-14T07:20"), "background", "done"], [at("2026-12-15T07:00"), nil, nil, nil], [at("2026-12-16T07:00"), nil, nil, nil],
                        [at("2026-12-17T07:00"), at("2026-12-17T09:00"), "app", "done"]], "a start between the times has no time to be late for")
        #expect(Set(seen.log.runs.map(\.kind)) == [.timetable] && Set(seen.log.runs.map(\.n)).count == 4)
    }
    @Test func aPausedRunMissesNothing() async throws {
        let s = try StandIn(.words("Yes.")), (_, t, seen) = try table(s), a = t.keep(draft())
        t.turn(a, on: false); seen.now = at("2026-12-20T08:00"); await t.serve()
        #expect(a.runs.isEmpty && seen.planned.isEmpty && seen.wake == nil && a.state(seen.now, next: nil) == .paused)
        t.turn(a, on: true)
        #expect(a.due == at("2026-12-21T07:00") && s.chats.isEmpty)
    }

    // MARK: What needs a person

    @Test func whatNeedsAnOKWaitsAndGoesOnWhenOpened() async throws {
        let s = try StandIn(.call("reminder_add", #"{"title":"Water the plants"}"#), .call("reminder_add", #"{"title":"Water the plants"}"#), .words("It is in your list.")), (r, t, seen) = try table(s)
        let a = t.keep(draft(tools: ["reminder_add"]))
        seen.now = at("2026-12-14T07:00"); seen.open = false
        await t.serve()
        #expect(a.last?.end == .open && a.state(seen.now, next: nil) == .needsYou && s.chats.count == 1)
        #expect(seen.posted.map(\.text) == ["It needs your OK. Open it to answer."] && seen.posted[0].id == id("2026-12-14T07:00") && !seen.posted[0].reply)
        await t.serve()
        #expect(a.runs.count == 1 && s.chats.count == 1, "nothing goes on before somebody opens it")
        seen.open = true
        #expect(t.tapped(id("2026-12-14T07:00")))
        let c = try #require(r.now)
        try await until { c.approval != nil }
        #expect(a.runs.count == 1 && a.last?.end == .running && c.entries.contains { $0.text == ChatModel.goOn })
        let first = try #require(s.chats.last?.body)
        #expect(first.contains("[Not run. The answer was stopped before this.]") && first.contains("Brief me"))
        c.resolve(.no); await c.wait(); await t.serve()
        #expect(a.last?.end == .ok && seen.posted.count == 1 && s.chats.count == 3, "the chat is on the screen, so no second notice")
    }
    /// The card of a job keeps its question at the computer, so the run says that it waits and does not start the job a second time.
    @Test func aQuestionOfAJobAtTheComputerStaysOnItsCard() async throws {
        let s = try StandIn(.words(String(repeating: "The photos wait for you. ", count: 20), gap: 0.02)), (r, t, seen) = try table(s), a = t.keep(draft())
        seen.now = at("2026-12-14T07:00"); seen.open = false
        async let run: Void = t.serve()
        try await until { r.app.store.chats == 1 && t.running(a) != nil }
        let c = try #require(t.running(a)?.chat)
        var asked = Approval(step: Step(id: "s-1", tool: ComputerTools.sort, arguments: "{}"), summary: "Move 48 files into 5 folders?")
        asked.work = "w-1"
        #expect(await c.ask(asked) == .stopped)
        await run
        #expect(a.last?.end == .open && a.last?.asks == true && s.chats.count == 1)
        #expect(seen.posted.count == 1 && seen.posted[0].title == RunCheck.title("Morning"))
    }
    @Test func whatIOSEndsGoesOnWhenOpened() async throws {
        let s = try StandIn(.words(String(repeating: "slow ", count: 100), gap: 0.05), .words("And so on.")), (r, t, seen) = try table(s), a = t.keep(draft())
        seen.now = at("2026-12-14T07:00"); seen.open = false
        async let ios: Void = t.serve()
        try await until { r.app.store.chats == 1 && t.running(a)?.chat.chat?.half?.hasPrefix("slow") == true }
        t.timeUp(); await ios
        #expect(a.last?.end == .open && seen.posted.map(\.text) == ["iOS stopped it before it was finished. It goes on by itself, or when you open it."])
        #expect(seen.log.runs.map(\.end) == [.cut] && seen.log.runs[0].way == .background)
        seen.open = true
        #expect(t.tapped(id("2026-12-14T07:00")))
        await r.now?.wait(); await t.serve()
        #expect(a.last?.end == .ok && a.last?.text == "And so on." && a.runs.count == 1 && s.chats.count == 2)
        #expect(seen.log.runs.count == 1, "going on is no new start")
    }
    @Test func oneThatStillWaitsEndsWithTheNextTime() async throws {
        let s = try StandIn(.call("reminder_add", #"{"title":"Water the plants"}"#), .words("Yes.")), (_, t, seen) = try table(s), a = t.keep(draft(tools: ["reminder_add"]))
        seen.open = false
        for d in ["2026-12-14T07:00", "2026-12-15T07:00"] { seen.now = at(d); await t.serve() }
        #expect(a.history.map(\.end) == [.ok, .fault] && a.history[1].text == "It was not finished when the next run began." && s.chats.count == 2)
    }
    @Test func aRunHasOnlyItsTools() async throws {
        let s = try StandIn(.words("Yes.")), (_, t, seen) = try table(s)
        _ = t.keep(draft(tools: ["web_search"]))
        seen.now = at("2026-12-14T07:00"); await t.serve()
        let body = try #require(s.chats.first?.body)
        #expect(body.contains(#""name":"web_search""#) && !body.contains(#""name":"alarm_set""#) && !body.contains(#""name":"web_fetch""#) && s.chats.count == 1)
    }
    @Test func aFaultIsSaid() async throws {
        let s = try StandIn(.json(403, #"{"error":{"message":"no"}}"#)), (_, t, seen) = try table(s), a = t.keep(draft())
        seen.now = at("2026-12-14T07:00"); seen.open = false; await t.serve()
        #expect(a.last?.end == .fault && seen.posted.first?.title == "Morning did not run" && a.state(seen.now, next: a) == .failed && !s.chats.isEmpty)
    }

    // MARK: What a run is told, and a run that only asks

    private static let morning = "Every morning list the articles I saved yesterday", asks = "Shall I set this up for every morning at 7:30?"
    private nonisolated static let deciding = StandIn.models.replacingOccurrences(of: #""data":["#, with: #""data":[{"id":"decision","owned_by":"roundhouse-alias","modality":"decision","roundhouse":{"caps":{"decision":true}}},"#)
    /// A run of `morning` with the decision model of `deciding`, which says how sure it is that an answer only asks. Nil: it is busy.
    private func morning(_ s: StandIn, tools: Set<String> = [], chance: @escaping @Sendable (String) -> Double? = { $0.hasPrefix("Shall I") || $0.hasPrefix("Please confirm") ? 0.95 : 0.05 }) throws -> (Router, Timetable, Seen, Automation) {
        s.on("/v1/systemone") { r in
            let body = JSON.parse(r.body)
            guard body?["questions"]?[RunCheck.name] != nil, let p = chance(body?["state"]?["answer"]?.text ?? "") else { return .json(503, "{}") }
            return .json(200, #"{"answers":{"asks":{"probabilities":{"asks":\#(p),"result":\#(1 - p)}}}}"#)
        }
        let (r, t, seen) = try table(s)
        var d = draft(tools: tools); d.prompt = Self.morning
        let a = t.keep(d)
        seen.now = at("2026-12-14T07:00"); seen.open = false
        return (r, t, seen, a)
    }
    private func messages(_ s: StandIn, _ n: Int) throws -> [JSON] { try #require(s.chats.count > n ? JSON.parse(s.chats[n].body)?["messages"]?.items : nil) }
    /// `DoneCheck` has a question of the same name about a message of the person.
    private func judged(_ s: StandIn) -> [JSON] { s.requests.filter { $0.path == "/v1/systemone" }.compactMap { JSON.parse($0.body) }.filter { $0["questions"]?[RunCheck.name] != nil && $0["state"]?["task"] != nil } }

    @Test func theRequestOfARunCarriesTheLineAndALaterMessageDoesNot() async throws {
        let s = try StandIn(.words("Two articles were saved."), .words("You are welcome."), models: Self.deciding), (r, t, seen, a) = try morning(s)
        await t.serve()
        let sent = try messages(s, 0), line = try #require(try vectors("run-told")["line"]?.text), text = try #require(sent.last?["content"]?.text)
        #expect(text.hasPrefix(Self.morning) && text.contains(line) && a.last?.end == .ok)
        #expect(sent.first?["role"]?.text == "system" && sent.first?["content"]?.text?.contains("Scheduled run") == false)
        seen.open = true
        #expect(t.tapped(id("2026-12-14T07:00")))
        let c = try #require(r.now)
        #expect(c.entries.map(\.text) == [Self.morning, "Two articles were saved."], "the person sees the task only")
        c.submit("Thank you"); await c.wait()
        let later = try messages(s, 1)
        #expect(Array(later.prefix(sent.count)).map(\.encoded) == sent.map(\.encoded), "what was sent is sent again byte for byte")
        #expect(later.count { $0["content"]?.text?.contains(line) == true } == 1 && later.last?["content"]?.text?.hasPrefix("Thank you") == true)
        #expect(judged(s).count == 1, "a message of the person is not judged")
    }
    @Test func anAnswerThatOnlyAsksTriesOnceMoreAndCanDoTheTask() async throws {
        let s = try StandIn(.words(Self.asks), .call("memory_search", #"{"query":"articles"}"#), .words("Nothing was saved yesterday."), models: Self.deciding), (r, t, seen, a) = try morning(s, tools: ["memory_search"])
        await t.serve()
        #expect(a.last?.end == .ok && a.last?.text == "Nothing was saved yesterday." && s.chats.count == 3)
        #expect(try messages(s, 1).suffix(2).map { $0["content"]?.text } == [Self.asks, RunCheck.again])
        let chat = try #require(r.app.store.chat(a.last?.chat?.uuidString ?? ""))
        #expect(chat.ordered.map(\.text) == [Self.morning, "Nothing was saved yesterday."], "nothing of the first try is kept in the chat")
        #expect(seen.posted.map(\.title) == ["Morning"])
        #expect(judged(s).first?["state"] == RunCheck.state(Self.morning, Self.asks))
    }
    @Test func aRunThatAsksTwiceNeedsThePersonUntilTheyAnswer() async throws {
        let s = try StandIn(.words(Self.asks), .call("memory_search", #"{"query":"articles"}"#), .words("Please confirm the list first."), .words("Here is the list."), models: Self.deciding), (r, t, seen, a) = try morning(s, tools: ["memory_search"])
        await t.serve()
        #expect(a.last?.end == .open && a.state(seen.now, next: nil) == .needsYou && s.chats.count == 3)
        #expect(seen.posted.count == 1 && seen.posted.first?.title == "Morning needs you" && seen.posted.first?.text == "Please confirm the list first." && seen.posted.first?.reply == true, "the notice says what is asked and can be answered")
        seen.open = true
        #expect(t.tapped(id("2026-12-14T07:00")))
        let c = try #require(r.now)
        #expect(!c.busy && s.chats.count == 3 && a.last?.end == .open, "opening it answers nothing")
        #expect(t.reply(id("2026-12-14T07:00"), "Yes, that list")); await c.wait(); await t.serve()
        #expect(a.last?.end == .ok && a.runs.count == 1 && s.chats.count == 4 && seen.posted.count == 1)
        #expect(try messages(s, 3).last?["content"]?.text?.contains(RunCheck.line) == false)
    }
    @Test func aRunThatChangedSomethingAndThenAsksIsNotTriedAgain() async throws {
        let s = try StandIn(.call("memory_save", #"{"text":"The library opens at ten."}"#), .words(Self.asks), models: Self.deciding), (r, t, _, a) = try morning(s, tools: ["memory_save"])
        await t.serve()
        #expect(a.last?.end == .open && s.chats.count == 2 && r.app.memories.all.count == 1)
    }
    @Test func aRunThatWroteADocumentAndThenAsksIsDoneAndWritesNoSecondOne() async throws {
        let write = #"{"name":"List","text":"Two articles"}"#
        let s = try StandIn(.call("document_write", write), .words(Self.asks), .call("document_write", write), .words("Written."), models: Self.deciding), (r, t, _, a) = try morning(s, tools: ["document_write"])
        await t.serve()
        let chat = try #require(r.app.store.chat(a.last?.chat?.uuidString ?? ""))
        #expect(s.chats.count == 2 && chat.ordered.count { $0.kind == .document } == 1)
        #expect(a.last?.end == .ok && a.last?.text == Self.asks && judged(s).isEmpty, "a question under something to look at is an offer")
    }
    @Test func aRunThatDrewAPictureAndThenAsksIsDone() async throws {
        let s = try StandIn(.call("image_generate", #"{"prompt":"A slow train"}"#), .words(Self.asks), .words("Again."), models: Self.deciding), (r, t, _, a) = try morning(s, tools: ["image_generate"])
        s.on("/v1/images/generations") { _ in .json(200, #"{"data":[{"b64_json":"iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJRU5ErkJggg=="}]}"#) }
        await t.serve()
        let chat = try #require(r.app.store.chat(a.last?.chat?.uuidString ?? ""))
        #expect(chat.ordered.contains { $0.kind == .picture } && s.chats.count == 2 && a.last?.end == .ok && judged(s).isEmpty)
    }
    @Test func aRunWhoseDocumentFailedIsNotTriedAgain() async throws {
        let s = try StandIn(.call("document_write", #"{"name":"List","kind":"docx","text":"Two articles"}"#), .words(Self.asks), .words("Again."), models: Self.deciding), (_, t, _, a) = try morning(s, tools: ["document_write"])
        await t.serve()
        #expect(a.last?.end == .open && a.last?.asks == true && s.chats.count == 2)
    }
    @Test func aSecondTryThatFailsAtTheServerLeavesTheFirstQuestion() async throws {
        let s = try StandIn(.words(Self.asks), .call("memory_search", #"{"query":"articles"}"#), .json(400, #"{"error":{"message":"broken"}}"#), models: Self.deciding), (r, t, seen, a) = try morning(s, tools: ["memory_search"])
        await t.serve()
        #expect(a.last?.end == .open && a.last?.asks == true && a.last?.text == Self.asks && s.chats.count == 3)
        #expect(seen.posted.map(\.title) == ["Morning needs you"] && seen.posted.first?.text == Self.asks)
        let chat = try #require(r.app.store.chat(a.last?.chat?.uuidString ?? ""))
        #expect(chat.ordered.map(\.text) == [Self.morning, Self.asks])
    }
    @Test(arguments: [0, 1, 2]) func aSecondTryThatSaysNothingLeavesTheFirstQuestion(_ n: Int) async throws {
        let step = StandIn.Reply.call("memory_search", #"{"query":"articles"}"#), broken = StandIn.Reply.json(503, #"{"error":{"message":"busy"}}"#)
        // No words and no step; a step, and the closing request fails; a step, and the closing request says nothing.
        let s = switch n {
        case 0: try StandIn(.words(Self.asks), .words(""), models: Self.deciding)
        case 1: try StandIn(.words(Self.asks), step, .words(""), broken, broken, broken, models: Self.deciding)
        default: try StandIn(.words(Self.asks), step, .words(""), .words(""), models: Self.deciding)
        }
        let (r, t, seen, a) = try morning(s, tools: ["memory_search"])
        await t.serve()
        #expect(a.last?.end == .open && a.last?.asks == true && a.last?.text == Self.asks)
        #expect(seen.posted.map(\.title) == ["Morning needs you"] && seen.posted.first?.text == Self.asks && seen.posted.first?.reply == true)
        let chat = try #require(r.app.store.chat(a.last?.chat?.uuidString ?? ""))
        #expect(chat.ordered.map(\.text) == [Self.morning, Self.asks])
    }
    @Test func theQuestionOfARunStaysWhenTheNextOneBegins() async throws {
        let s = try StandIn(.words(Self.asks), .words("Two articles were saved."), .words("You are welcome."), models: Self.deciding), (r, t, seen, a) = try morning(s)
        await t.serve()
        seen.now = at("2026-12-15T07:00"); await t.serve()
        #expect(a.history.map(\.end) == [.ok, .open] && a.history.last?.text == Self.asks && a.history.last?.asks == true)
        let old = try #require(a.history.last?.chat)
        seen.open = true
        #expect(r.open(ref: old.uuidString))
        let c = try #require(r.now)
        c.submit("Yes"); await c.wait()
        #expect(a.history.map(\.end) == [.ok, .ok])
    }
    @Test func yourTurnAndAppStatusSayThatItAskedAndReplyLeadsToItsChat() async throws {
        let s = try StandIn(.words(Self.asks), .words("Here is the list."), models: Self.deciding), (r, t, seen, a) = try morning(s)
        await t.serve()
        seen.open = true
        func row() -> ActionRow? { r.actionsBoard().rows.first { $0.kind == .run } }
        let asking = try #require(row())
        #expect(asking.title == "Morning needs you" && asking.button == "Reply")
        let status = try #require(await r.app.selfHelpStatus("runs"))
        #expect(status.contains("needs you. It asked you something and waits for your answer.") && !status.contains("your OK"))
        r.actions.goOnRun(asking, router: r)
        #expect(r.now?.chat?.id == a.last?.chat && r.now?.startsTyping == true && s.chats.count == 1 && row() != nil, "opening it settles nothing")
        // Its chat was deleted: a new one holds the question, and words there settle the run.
        r.path = []
        a.last?.chat = UUID()
        r.actions.goOnRun(asking, router: r)
        let c = try #require(r.now)
        #expect(c.entries.map(\.text) == [Self.morning, Self.asks] && s.chats.count == 1 && a.runs.count == 1)
        c.submit("Yes"); await c.wait()
        #expect(a.last?.end == .ok && row() == nil && s.chats.count == 2)
    }
    @Test func oneHeadingHoldsAMissedOKAndAQuestionAndEachRowSaysWhich() async throws {
        let s = try StandIn(.call("reminder_add", #"{"title":"Water the plants"}"#), .words(Self.asks), models: Self.deciding), (r, t, seen, _) = try morning(s, tools: ["reminder_add"])
        await t.serve()
        var d = draft(.daily, 8); d.name = "Week ahead"; d.prompt = Self.morning
        t.keep(d)
        seen.now = at("2026-12-14T08:00"); await t.serve()
        let group = try #require(r.actionsBoard().sections.first)
        #expect(group.group.title == "Waiting for you")
        #expect(Dictionary(uniqueKeysWithValues: group.rows.map { ($0.title, $0.button) }) == ["Morning stopped for your OK": "Go on", "Week ahead needs you": "Reply"])
    }
    @Test func aRunThatGoesOnAfterIOSEndedItGetsNoOtherTry() async throws {
        let s = try StandIn(.words(String(repeating: "slow ", count: 100), gap: 0.05), .words(Self.asks), models: Self.deciding), (r, t, seen, a) = try morning(s, tools: ["memory_search"])
        async let ios: Void = t.serve()
        try await until { r.app.store.chats == 1 && t.running(a)?.chat.chat?.half?.hasPrefix("slow") == true }
        t.timeUp(); await ios
        #expect(a.last?.end == .open && a.last?.asks == false)
        let status = try #require(await r.app.selfHelpStatus("runs"))
        #expect(status.contains("stopped. iOS stopped it before it was finished.") && !status.contains("your OK"))
        seen.open = true
        #expect(t.tapped(id("2026-12-14T07:00")))
        await r.now?.wait(); await t.serve()
        #expect(a.last?.end == .open && a.last?.asks == true && s.chats.count == 2)
    }
    @Test func aToolThatAsksStillAsksAndANoIsNotTriedAgain() async throws {
        let s = try StandIn(.call("reminder_add", #"{"title":"Water the plants"}"#), .words(Self.asks), models: Self.deciding), (r, t, seen, a) = try morning(s, tools: ["reminder_add"])
        seen.open = true
        // The list of the server, with its decision model.
        await r.app.refresh(quiet: true)
        let c = try #require(t.start(a, .person))
        try await until { c.approval != nil }
        c.resolve(.no); await c.wait(); await t.serve()
        #expect(a.last?.end == .ok && judged(s).isEmpty && s.chats.count == 2, "the run keeps the end that a no gives it")
    }
    @Test(arguments: [nil, 0.4]) func withoutASureAnswerTheRunCountsAsToday(_ p: Double?) async throws {
        let s = try StandIn(.words(Self.asks), models: Self.deciding), (_, t, seen, a) = try morning(s, chance: { _ in p })
        await t.serve()
        #expect(a.last?.end == .ok && s.chats.count == 1 && seen.posted.map(\.title) == ["Morning"] && judged(s).count == 1)
    }
    @Test func theWordsAndLimitsAreTheSameOnBothPhones() throws {
        let v = try vectors("run-told")
        #expect(v["line"]?.text == RunCheck.line && v["question"]?.text == RunCheck.question.words && v["again"]?.text == RunCheck.again)
        #expect(v["options"] == .object(RunCheck.question.options.map { JSON.Field($0.0, .string($0.1)) }))
        #expect(v["title"]?.text == RunCheck.title(v["name"]?.text ?? "") && v["waits"]?.text == RunCheck.waits)
        for c in try #require(v["scores"]?.items) {
            let scored: Scored = c["odds"]?.fields.map { _ in .of(.obj((RunCheck.name, .obj(("probabilities", c["odds"]!))))) } ?? .of(.obj())
            #expect(RunCheck.asks(scored) == c["asks"]?.flag, "\(c.encoded)")
        }
        #expect(!RunCheck.asks(.missing) && !RunCheck.asks(.silent))
        for c in try #require(v["states"]?.items) { #expect(RunCheck.state(c["task"]?.text ?? "", c["answer"]?.text ?? "") == c["state"]) }
        for c in try #require(v["calls"]?.items) {
            #expect(RunCheck.reads(c["tool"]?.text ?? "", op: c["op"]?.text ?? "", marked: c["marked"]?.flag == true, billed: c["billed"]?.flag == true) == c["reads"]?.flag, "\(c.encoded)")
        }
    }
    @Test func theDraftOfARunAsksForNoWordAboutWhen() {
        #expect(RunDraft.system(["web_search"], language: "en").contains("in any language, no word about when or how often it runs"))
        let d = RunDraft.parse(#"{"name":"Saved yesterday","prompt":"Tell me what I saved yesterday.","kind":"daily","weekday":"","hour":7,"minute":0,"date":"","tools":[],"needs_place":false}"#, "every day at 7 tell me what I saved yesterday", [])
        #expect(d?.prompt == "Tell me what I saved yesterday." && d?.times == .daily && d?.hour == 7)
    }

    // MARK: What a run may change on its schedule

    @Test func aOneOffEndsWhenItsTimeCame() async throws {
        let s = try StandIn(.words("Now."), .words("Then.")), (_, t, seen) = try table(s), a = t.keep(draft(.once, 9, day: at("2026-12-15")))
        await t.start(a, .person)?.wait(); await t.serve()
        #expect(a.on && a.due == at("2026-12-15T09:00"), "to run it now leaves a coming one on")
        seen.now = at("2026-12-15T09:05"); await t.serve()
        #expect(!a.on && a.due == nil && a.state(seen.now, next: nil) == .done && a.runs.count == 2 && s.chats.count == 2)
    }
    @Test func anEditMadeWhileItRanStays() async throws {
        let s = try StandIn(.words("Then.", gap: 0.2)), (_, t, seen) = try table(s), a = t.keep(draft(.once, 9, day: at("2026-12-15")))
        seen.now = at("2026-12-15T09:05")
        let c = try #require(t.start(a, .person))
        _ = t.keep(RunDraft(name: "Later", prompt: "Weather", times: .once, hour: 9, minute: 0, day: at("2026-12-16"), tools: []), in: a)
        await c.wait(); await t.serve()
        #expect(a.on && a.name == "Later" && a.due == at("2026-12-16T09:00") && a.last?.end == .ok && s.chats.count == 1)
    }
    @Test func aDeletedRunLeavesNothing() async throws {
        let s = try StandIn(.words("slow slow slow", gap: 0.2)), (r, t, seen) = try table(s), a = t.keep(draft())
        seen.now = at("2026-12-14T07:00")
        let c = try #require(t.start(a, .person))
        t.delete(a); await c.wait(); await t.serve()
        #expect(t.all.isEmpty && seen.planned.isEmpty && seen.posted.isEmpty && seen.wake == nil && !r.answers && !t.tapped(id("2026-12-14T07:00")))
        #expect(s.chats.count <= 1)
    }
    @Test func undoBringsADeletedRunBackWithItsPast() async throws {
        let s = try StandIn(.words("Sunny.")), (_, t, seen) = try table(s), a = t.keep(draft(tools: ["web_search"]))
        seen.now = at("2026-12-14T07:20"); await t.serve()
        let was = (a.number, a.name, a.prompt, a.hour, a.due, a.tools), past = a.history.map(\.id)
        t.delete(a); #expect(t.all.isEmpty && !past.isEmpty)
        let back = try #require(t.deleted); #expect(back.message == "Deleted: Morning")
        back.undo()
        let b = try #require(t.all.first)
        #expect(t.all.count == 1 && (b.number, b.name, b.prompt, b.hour, b.due, b.tools) == was && b.history.map(\.id) == past && b.last?.text == "Sunny.")
    }
    @Test func onlyTwentyAreKept() async throws {
        let s = try StandIn(), (r, t, _) = try table(s), a = t.keep(draft())
        for i in 0..<25 { let old = AutomationRun(at: at("2026-11-01T07:00") + Double(i) * 86_400, .ok, "r\(i)"); r.app.store.context.insert(old); old.automation = a }
        await t.start(a, .person)?.wait(); await t.serve()
        #expect(a.history.count == 20 && a.history.last?.text == "r6")
    }
    @Test func whatRanWhenTheAppWasClosedGoesOn() async throws {
        let s = try StandIn(), (r, t, _) = try table(s), a = t.keep(draft()), one = AutomationRun(at: .now, .running)
        r.app.store.context.insert(one); one.automation = a; try r.app.store.context.save()
        r.app.store.keepRuns()
        #expect(one.end == .open && one.goesOn != nil && !one.needsYou && one.text == AutomationRun.unfinished && t.next === a)
    }
    @Test func activeRunWithoutDueRepairsNextRunOnWake() async throws {
        let s = try StandIn(), (r, t, _) = try table(s)
        let a = Automation(number: 1)
        a.name = "What is on today?"
        a.prompt = "Tell me what is on my calendar today."
        a.kind = Repeat.daily.kind
        a.hour = 7
        a.minute = 30
        a.on = true
        a.due = nil
        r.app.store.context.insert(a)
        try r.app.store.context.save()
        await t.wake()
        #expect(a.due == at("2026-12-14T07:30") && t.next === a)
    }
    @Test func runFaceNeverShowsDanglingNextOrPausedWhenOn() throws {
        let s = try StandIn(), (r, t, _) = try table(s)
        let a = Automation(number: 1)
        a.name = "What is on today?"
        a.kind = Repeat.daily.kind
        a.hour = 7
        a.minute = 30
        a.on = true
        a.due = nil
        r.app.store.context.insert(a)
        let unscheduled = RunFace(a, t, r.app)
        #expect(!unscheduled.line.hasSuffix("next") && !unscheduled.line.hasSuffix("next "))
        #expect(unscheduled.line == "Daily")
        #expect(RunFace.nextRun(a, done: false) == "Not scheduled.")

        let nextDue = at("2026-12-14T07:30")
        a.due = nextDue
        let scheduled = RunFace(a, t, r.app)
        #expect(scheduled.line == "Daily · next \(When.stamp(nextDue))")
        #expect(RunFace.nextRun(a, done: false) == When.stamp(nextDue))

        a.on = false
        a.due = nil
        #expect(RunFace.nextRun(a, done: false) == "None while paused.")
    }
}
