import Foundation
import SwiftData
import Testing
@testable import Caboose

/// A run or an answer that was cut goes on from what it had done, and does nothing twice.
@MainActor struct CutStepTests {
    private final class Seen {
        var now = When.date("2026-12-14T07:00")!, open = false, wake: Date?
        var posted: [(title: String, text: String)] = []
    }
    /// The files of the chats as they are in the middle of a call, which is what is left when iOS ends the app there.
    private nonisolated final class Dead: @unchecked Sendable {
        private let lock = NSLock()
        private var calls: [String] = [], cut = ""
        let from: URL, to = URL.temporaryDirectory.appending(path: UUID().uuidString)
        init(_ from: URL) { self.from = from }
        /// The names of the calls that reached the other side.
        var names: [String] { lock.withLock { calls } }
        /// The next call of this name is the last that this app makes.
        func dies(in name: String) { lock.withLock { cut = name } }
        /// True when the app dies in this call.
        func called(_ body: String) -> Bool {
            let name = JSON.parse(body)?["params"]?["name"]?.text ?? ""
            defer { NotificationCenter.default.post(name: StandIn.changed, object: nil) }
            return lock.withLock {
                calls.append(name)
                guard name == cut else { return false }
                cut = ""
                try? FileManager.default.createDirectory(at: to, withIntermediateDirectories: true)
                for f in (try? FileManager.default.contentsOfDirectory(atPath: from.path)) ?? [] where f.hasPrefix("caboose.store") {
                    try? FileManager.default.copyItem(at: from.appending(path: f), to: to.appending(path: f))
                }
                return true
            }
        }
    }
    private func app(_ s: StandIn, _ post: ToolServer, at folder: URL? = nil) throws -> (Router, Timetable, Seen) {
        let a = AppModel(store: try tempStore(at: folder), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false)), seen = Seen()
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(StandIn.models.utf8), url: s.url), chatModel: "auto")
        _ = try a.connections.add(name: "Post", url: post.url, key: "")
        a.settings.autoMode = true
        a.away = Away(beat: .milliseconds(20), open: { seen.open }, longer: { _, _, _ in nil }, tell: { _, _ in true })
        let r = Router(a)
        r.timetable.phone = RunPhone(now: { seen.now }, plan: { _, _ in }, post: { _, _, title, text, _ in seen.posted.append((title, text)) }, drop: { _, _ in }, wake: { seen.wake = $0 }, times: RunLog(file: nil))
        return (r, r.timetable, seen)
    }
    /// A server with a tool that sends and one that only reads.
    private func post(_ dead: Dead) throws -> ToolServer {
        let p = try ToolServer()
        p.tools = [#"{"name":"send","annotations":{"readOnlyHint":false}}"#, #"{"name":"look","annotations":{"readOnlyHint":true}}"#]
        p.own = { method, r in
            guard method == "tools/call" else { return nil }
            // Nobody answers an app that is gone.
            return dead.called(r.body) ? StandIn.Reply(pieces: [], silent: true) : ToolServer.reply(r, #"{"content":[{"type":"text","text":"Lunch on Friday."}]}"#)
        }
        return p
    }
    private func home() -> URL { URL.temporaryDirectory.appending(path: UUID().uuidString) }
    private func plan(_ t: Timetable) -> Automation {
        let a = t.keep(RunDraft(name: "Morning", prompt: "Look and write to Ada", times: .daily, hour: 7, minute: 0, day: nil, tools: nil))
        a.due = When.date("2026-12-14T07:00")
        return a
    }
    private static let mail = #"{"to":"ada@example.org","text":"See you."}"#
    /// What iOS leaves behind when it ends the app in the middle of the call `name`, as the next app that starts finds it.
    private func killed(in name: String, _ next: StandIn) async throws -> (Router, Timetable, Seen, Dead) {
        let first = try StandIn(.call("post__look", "{}", id: "c1"), .call("post__\(name)", name == "send" ? Self.mail : #"{"more":1}"#, id: "c2")), folder = home(), dead = Dead(folder), p = try post(dead)
        let (_, t, seen) = try app(first, p, at: folder), a = plan(t)
        if name == "send" { dead.dies(in: name) } else { p.own = { [own = p.own] m, r in if m == "tools/call", r.body.contains("more") { dead.dies(in: name) }; return own?(m, r) } }
        async let old: Void = t.serve()
        try await until { FileManager.default.fileExists(atPath: dead.to.appending(path: "caboose.store").path) || a.last.map { $0.end != .running } == true }
        a.last.flatMap { t.live[$0.id] }?.stop()
        await old
        let again = try post(dead), (r, then, later) = try app(next, again, at: dead.to)
        later.now = seen.now
        r.app.store.keepHalves(); r.app.store.keepRuns()
        Self.held.append(contentsOf: [p, again])
        return (r, then, later, dead)
    }
    /// The servers live as long as the tests.
    private static var held: [ToolServer] = []

    @Test func aRunThatIOSKilledGoesOnAndSendsNothingTwice() async throws {
        let next = try StandIn(.call("post__send", Self.mail, id: "c9"), .words("It may have gone out."))
        let (r, t, seen, dead) = try await killed(in: "send", next), a = try #require(t.all.first)
        await t.serve()
        #expect(dead.names == ["look", "send"], "what was read is there, and what may have gone out is not sent again")
        #expect(a.runs.count == 1 && r.app.store.chats == 1 && a.last?.status == "unsure" && a.state(seen.now, next: nil) == .needsYou)
        #expect(seen.posted.map(\.title) == ["Morning needs a look"])
        let body = try #require(next.chats.first?.body)
        #expect(body.contains("Lunch on Friday.") && body.contains("it may have been done already") && !body.contains("[Not run."))
        let steps = try #require(a.last?.chat.flatMap { r.app.store.chat($0.uuidString) }).ordered.flatMap(\.steps)
        #expect(steps.map(\.state.rawValue) == ["done", "unsure"] && steps.last?.result == "This may have been done already.")
    }
    @Test func aCallThatOnlyReadsIsMadeAgain() async throws {
        let next = try StandIn(.call("post__look", #"{"more":1}"#, id: "c9"), .words("Lunch is on Friday."))
        let (_, t, seen, dead) = try await killed(in: "look", next), a = try #require(t.all.first)
        await t.serve()
        #expect(dead.names == ["look", "look", "look"] && a.last?.end == .ok && a.last?.text == "Lunch is on Friday." && seen.posted.map(\.title) == ["Morning"])
    }
    /// iOS gives an app in the background little time, so what it ends in the middle of a call is the same.
    @Test func aRunThatRanOutOfTimeGetsItsNextTry() async throws {
        let s = try StandIn(.call("post__send", Self.mail), .words("It may have gone out.")), dead = Dead(home()), p = try post(dead), (r, t, seen) = try app(s, p), a = plan(t)
        p.own = { m, r in if m == "tools/call" { _ = dead.called(r.body); Thread.sleep(forTimeInterval: 0.5) }; return m == "tools/call" ? ToolServer.reply(r, #"{"content":[{"type":"text","text":"Sent."}]}"#) : nil }
        async let ios: Void = t.serve()
        try await until { !dead.names.isEmpty }
        t.timeUp(); await ios
        #expect(a.last?.end == .open && seen.posted.last?.text == "iOS stopped it before it was finished. It goes on by itself, or when you open it." && seen.wake.map { $0 <= seen.now } == true)
        #expect(a.state(seen.now, next: nil) == .waiting, "nobody has to do anything")
        await t.serve()
        #expect(a.runs.count == 1 && a.last?.status == "unsure" && dead.names == ["send"] && s.chats.count == 2 && r.app.store.chats == 1)
    }
    @Test func aServerThatWasAwayIsNoEndOfTheRun() async throws {
        let s = try StandIn(.call("post__look", "{}"), .json(503, "{}"), .words("Lunch is on Friday.")), dead = Dead(home()), p = try post(dead), (_, t, seen) = try app(s, p), a = plan(t)
        await t.serve()
        #expect(a.last?.end == .open && a.last?.asks == false && s.chats.count == 2)
        await t.serve()
        #expect(s.chats.count == 2, "it is not asked again at once")
        seen.now += 3_600
        await t.serve()
        #expect(a.last?.end == .ok && a.last?.text == "Lunch is on Friday." && a.runs.count == 1 && dead.names == ["look"])
    }
    @Test func aServerThatStaysAwayEndsTheRunWithItsThirdStart() async throws {
        let s = try StandIn(.call("post__look", "{}"), .json(503, "{}"), .json(503, "{}"), .json(503, "{}"), .words("Too late.")), dead = Dead(home()), p = try post(dead), (_, t, seen) = try app(s, p), a = plan(t)
        for _ in 0..<5 { await t.serve(); seen.now += 3_600 }
        #expect(a.last?.end == .fault && seen.posted.last?.title == "Morning did not finish" && s.chats.count == 4 && dead.names == ["look"])
    }
    @Test func aKeyThatIsRefusedEndsTheRunAtOnce() async throws {
        let s = try StandIn(.call("post__look", "{}"), .json(401, "{}")), dead = Dead(home()), p = try post(dead), (_, t, seen) = try app(s, p), a = plan(t)
        await t.serve(); seen.now += 3_600; await t.serve()
        #expect(a.last?.end == .fault && s.chats.count == 2 && seen.posted.last?.title == "Morning did not finish")
    }

    // MARK: The step in the chat

    /// A chat whose last answer was cut in the middle of sending, by the time that iOS gives.
    private func unsure(_ s: StandIn, _ dead: Dead) async throws -> (Router, ChatModel, ToolServer) {
        let p = try post(dead), (r, _, _) = try app(s, p), c = ChatModel(r.app), own = p.own
        p.own = { m, r in
            guard m == "tools/call" else { return own?(m, r) }
            // It has arrived, and no answer comes in time.
            _ = dead.called(r.body); Thread.sleep(forTimeInterval: 0.5)
            return nil
        }
        c.submit("Write to Ada")
        try await until { !dead.names.isEmpty }
        c.end(.time); await c.wait()
        p.own = own
        return (r, c, p)
    }
    @Test func goingOnDoesNotDoItAgainAndTheTapDoes() async throws {
        let s = try StandIn(.call("post__send", Self.mail), .call("post__send", Self.mail), .words("It may have gone out."), .words("Good.")), dead = Dead(home()), (_, c, p) = try await unsure(s, dead)
        let e = try #require(c.entries.last { $0.role == .assistant }), step = try #require(e.steps.first)
        #expect(step.state == .unsure && step.result == CutStep.line && c.entries.last?.cut == true && e.steps.count == 1)
        #expect(c.entries.last.map(c.onlyGoOn) == true, "asked anew, it would be sent again")
        c.goOn(); await c.wait()
        #expect(dead.names == ["send"] && c.answer?.text == "It may have gone out." && c.answer?.steps.isEmpty == true)
        c.doAgain(step, e); await c.wait()
        #expect(dead.names == ["send", "send"] && e.steps.map(\.state) == [.done] && e.steps.first?.result == "Lunch on Friday." && s.chats.count == 3, "no model is asked")
        #expect(c.entries.last?.text == "It may have gone out.", "it adds nothing to the chat")
        c.submit("Thanks"); await c.wait()
        let body = try #require(s.chats.last?.body)
        #expect(body.contains("Lunch on Friday."), "the model hears what became of it")
        withExtendedLifetime(p) {}
    }
    /// Only the turn that goes on is held back. What the person asks for anew is done.
    @Test func aNewQuestionMayDoTheSame() async throws {
        let s = try StandIn(.call("post__send", Self.mail), .call("post__send", Self.mail), .words("Sent.")), dead = Dead(home()), (_, c, p) = try await unsure(s, dead)
        c.submit("I looked, it is not there. Send it."); await c.wait()
        #expect(dead.names == ["send", "send"] && c.answer?.text == "Sent.")
        withExtendedLifetime(p) {}
    }
    @Test func openingTheChatSettlesTheRun() async throws {
        let next = try StandIn(.words("It may have gone out.")), (r, t, seen, _) = try await killed(in: "send", next), a = try #require(t.all.first)
        await t.serve()
        #expect(a.last?.end == .unsure && a.last?.needsYou == true && r.actionsBoard().sections.flatMap(\.rows).map { [$0.title, $0.button] } == [["Morning needs a look", "Look"]])
        seen.open = true
        #expect(r.open(ref: try #require(a.last?.chat).uuidString) && a.last?.end == .ok && a.state(seen.now, next: nil) == .on && next.chats.count == 1)
    }
    @Test func aRunThatIOSStopsAgainAndAgainWaitsForThePerson() throws {
        let r = AutomationRun(at: .now, .running)
        for n in 1...CutStep.starts { r.starts = n; r.end = .running; r.stopped(.now); #expect((r.goesOn != nil) == (n < CutStep.starts) && r.end == .open) }
        #expect(r.needsYou && r.text == "iOS stopped it 3 times before its end. Open it to go on.")
    }
    /// Some models give each round the same numbers, so an old step is not taken for a call that never ran.
    @Test func aCallThatNeverRanIsNotTakenForAnOldOne() {
        let call = ToolCall(id: "c1", name: "post__send", arguments: "{}")
        var one = KeptRound("", asking: [call]); one.calls[0].result = "Sent."
        let t = HalfTurn(steps: [Step(id: "c1", tool: "post__send", arguments: "{}", state: .done, result: "Sent.")], rounds: [one, KeptRound("", asking: [call])], from: 1).cut()
        #expect(t.rounds[1].calls[0].result == KeptRound.notRun)
    }
    /// The app can die between the end of a call and the moment the model hears of it.
    @Test func whatWasDoneIsKnownThoughTheModelHadNotHeardIt() {
        let call = ToolCall(id: "c1", name: "post__send", arguments: "{}")
        let t = HalfTurn(steps: [Step(id: "c1", tool: "post__send", arguments: "{}", state: .done, result: "Sent.")], rounds: [KeptRound("", asking: [call])]).cut()
        #expect(t.rounds[0].calls[0].result == "Sent." && t.steps[0].state == .done)
    }
    @Test func aReminderThatWasSetJustBeforeIsFound() async throws {
        let s = try StandIn(.words("slow"), .call("reminder_add", ##"{"title":"Water the plants"}"##), .words("It is set.")), dead = Dead(home()), p = try post(dead), (r, _, _) = try app(s, p), c = ChatModel(r.app)
        r.app.reminders = .inMemory([PlainReminder(id: "r9", title: "Water the plants", due: nil)])
        c.submit("Hi"); await c.wait()
        c.submit(ChatModel.goOn); await c.wait()
        #expect(c.answer?.steps.first?.result.contains("it was not added twice") == true)
    }
    /// The same words and the same table as on Android.
    @Test func aStepThatWasCutIsTheSameOnBothPhones() throws {
        let v = try vectors("cut-step"), name = v["name"]?.text ?? ""
        #expect(["line", "stopped", "again", "told", "look", "waits"].map { v[$0]?.text } == [CutStep.line, CutStep.stopped, CutStep.again, CutStep.told, CutStep.look, CutStep.waits])
        #expect(v["title"]?.text == CutStep.title(name) && v["unfinished"]?.text == CutStep.unfinished(name) && v["starts"] == .int(CutStep.starts))
        for c in try #require(v["calls"]?.items) {
            let args = c["op"].map { JSON.obj(("op", $0)).encoded } ?? "{}"
            #expect(CutStep.repeats(c["tool"]?.text ?? "", args, marked: c["marked"]?.flag == true, presses: c["presses"]?.flag == true) == (c["ios"]?.flag ?? (c["repeats"]?.flag == true)), "\(c.encoded)")
        }
    }
    @Test func onlyWhatMayPassIsTriedAgain() {
        for (code, yes) in [(500, true), (503, true), (429, true), (408, true), (401, false), (404, false), (400, false)] { #expect(ServerError(kind: .refused, code: code, message: "").passes == yes, "\(code)") }
        #expect(ServerError.lost.passes && ServerError(kind: .unreachable, message: "").passes && !ServerError(kind: .refused, code: 429, message: "", service: .credit).passes)
    }
    /// Stop on the way: it has arrived, and the words do not say that it was only stopped.
    @Test func whatIsStoppedOnItsWayMayHaveBeenDone() async throws {
        let s = try StandIn(.call("post__send", Self.mail)), dead = Dead(home()), p = try post(dead), (r, _, _) = try app(s, p), c = ChatModel(r.app), own = p.own
        p.own = { m, r in guard m == "tools/call" else { return own?(m, r) }; _ = dead.called(r.body); Thread.sleep(forTimeInterval: 0.5); return nil }
        c.submit("Write to Ada")
        try await until { !dead.names.isEmpty }
        c.stop(); await c.wait()
        let step = try #require(c.entries.flatMap(\.steps).first)
        #expect(step.state == .unsure && step.result == CutStep.line)
        #expect(c.entries.last { $0.role == .user }?.kept?.rounds.last?.calls.first?.result == CutStep.told)
        withExtendedLifetime(p) {}
    }
    @Test func whatOnlyReadsIsJustStopped() throws {
        for c in try #require(vectors("cut-step")["ends"]?.items) {
            func end(_ person: Bool) -> String {
                let s = HalfTurn(steps: [Step(id: "1", tool: c["tool"]?.text ?? "", arguments: "{}", state: .running, repeats: c["repeats"]?.flag)]).cut(person: person).steps[0]
                return s.state == .unsure && s.result == CutStep.line ? "unsure" : [.skipped, .failed].contains(s.state) && s.result == (person ? "Stopped." : CutStep.stopped) ? "stopped" : s.result
            }
            #expect(end(true) == c["person"]?.text && end(false) == c["closed"]?.text, "\(c.encoded)")
        }
    }
    /// The next day's run takes the place of one that never went on.
    @Test func aRunThatTheNextOneReplacesKeepsItsLook() async throws {
        let next = try StandIn(.words("Nothing to do.")), (r, t, seen, _) = try await killed(in: "send", next), a = try #require(t.all.first), old = try #require(a.last)
        seen.now += 3_600
        t.start(a, .person)
        try await until { a.last.map { $0 !== old && $0.end != .running } == true }
        #expect(old.end == .unsure && old.goesOn == nil && a.last?.end == .ok && r.app.store.chats == 2)
    }
    @Test func anAddressBreaksOnlyInItsPlaces() {
        #expect(MailCard.breaksIn("Send \"Lunch\" to ada@example.org") == "Send \"Lunch\" to ada@\u{200B}example\u{200B}.org")
    }
    @Test func aBackupKeepsThatNobodyKnows() {
        let s = [Step(id: "1", tool: "email_send", arguments: "{}", state: .unsure, result: CutStep.line)]
        #expect(BackupWords.json(s)?.contains(#""unsure""#) == true && BackupWords.steps(BackupWords.json(s)).map(\Step.state) == [.unsure])
    }
}
