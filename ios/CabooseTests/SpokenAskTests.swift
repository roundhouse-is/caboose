import Foundation
import Testing
@testable import Caboose

/// The cases of `spoken-ask.json` and `spoken-judge.json`, which the Android app runs too.
struct SpokenAskTests {
    private let v: JSON
    fileprivate let j: JSON
    init() throws { v = try vectors("spoken-ask"); j = try vectors("spoken-judge") }

    private func card(_ name: String) throws -> AskedCard {
        let c = try #require(v["cards"]?[name])
        return AskedCard(id: c["id"]?.text ?? "", version: c["version"]?.count ?? 0, say: c["say"]?.text ?? "", short: c["short"]?.text ?? "", name: c["name"]?.text ?? "", read: c["read"]?.text ?? "", voice: c["voice"]?.flag ?? true, light: c["light"]?.flag ?? false)
    }
    private func input(_ e: JSON) throws -> SpokenAsk.Input {
        if let w = e.text { return w == "lost" ? .lost : w == "back" ? .back : .asideOver }
        if let n = e["ask"]?.text { return .ask(try card(n)) }
        if let t = e["said"]?.count { return .said(t) }
        if let on = e["speaks"]?.flag { return .speaks(on) }
        if let w = e["heard"]?.text { return .heard(w, over: e["over"]?.flag ?? false, after: .milliseconds(e["after"]?.count ?? 0), more: e["more"]?.flag ?? false) }
        if let r = e["judged"]?.items { return .judged(r[0].count ?? 0, try #require(SpokenReply(rawValue: r[1].text ?? ""))) }
        if let n = e["changed"]?.text { return .changed(try card(n)) }
        if let id = e["unchanged"]?.text { return .unchanged(id) }
        return .done(try #require(e["done"]?.text))
    }
    private func json(_ o: SpokenAsk.Effect) -> JSON {
        func n(_ i: Int) -> JSON { JSON.parse("\(i)")! }
        return switch o {
        case .say(let t, let w): .obj(("say", .array([n(t), .string(w)])))
        case .judge(let of, let asked, let w, let light): .obj(("judge", .array([n(of), .string(asked), .string(w)] + (light ? [.bool(true)] : []))))
        case .allow(let id, let r): .obj(("allow", .array([.string(id), n(r)])))
        case .deny(let id): .obj(("deny", .string(id)))
        case .change(let id, let r, let w): .obj(("change", .array([.string(id), n(r), .string(w)])))
        case .aside(let w): .obj(("aside", .string(w)))
        }
    }

    @Test func `every case comes out as written`() throws {
        let cases = v["cases"]?.items ?? []
        #expect(cases.count > 20)
        for c in cases {
            var ask = SpokenAsk()
            for (i, s) in (c["steps"]?.items ?? []).enumerated() {
                let got = JSON.array(ask.step(try input(try #require(s["in"]))).map(json))
                #expect(got.encoded == s["out"]?.encoded, "\(c["name"]?.text ?? ""), step \(i + 1)")
            }
        }
    }

    @Test func `the questions are those of the vectors`() {
        #expect([j["means"], j["besides"], j["named"], j["agrees"], j["sort"], j["rest"]].map { $0?.text } == [SpokenJudge.means, SpokenJudge.besides, SpokenJudge.named, SpokenJudge.agrees, SpokenJudge.sort, SpokenJudge.rest])
        #expect(j["options"]?.items?.map { [$0.items?[0].text, $0.items?[1].text] } == SpokenJudge.options.map { [$0.0, $0.1] })
    }

    @Test func `only three that say yes are a yes`() throws {
        let cases = j["read"]?.items ?? []
        #expect(cases.count > 15)
        for c in cases {
            var scored = c["scored"]?.text == "missing" ? Scored.missing : .silent
            if let s = c["scored"], let means = s["means"], let besides = s["besides"], let named = s["named"] {
                scored = .of(.obj(("means", .obj(("probabilities", means))), ("besides", .obj(("noul", besides))), ("named", .obj(("noul", named)))))
            }
            #expect(SpokenJudge.read(c["sorted"]?.text, c["agrees"]?.text.flatMap(DecideWord.init), scored, c["rest"]?.text).rawValue == c["reply"]?.text, "\(c["name"]?.text ?? "")")
        }
    }
}

extension SpokenAskTests {
    private actor Count { var n = 0; func up() -> Int { n += 1; return n } }
    @Test func `a check that never answers is asked once more, and no third time`() async {
        let slow = Count()
        #expect(await SpokenJudge.asked { _ in if await slow.up() == 1 { try? await Task.sleep(for: .seconds(60)); return nil }; return "yes" } == "yes")
        let none = Count()
        #expect(await SpokenJudge.asked { _ -> String? in _ = await none.up(); return nil } == nil)
        let quick = Count()
        #expect(await SpokenJudge.asked { _ in _ = await quick.up(); return "quick" } == "quick")
        #expect(await [slow.n, none.n, quick.n] == [2, 2, 1])
    }
    @Test func `one check is enough for what can be taken back`() async {
        #expect(j["whole"]?.items?.map { [$0.items?[0].text, $0.items?[1].text] }.allSatisfy { SpokenJudge.whole[$0[0] ?? ""] == $0[1] } == true && j["whole"]?.items?.count == SpokenJudge.whole.count)
        for c in j["light"]?.items ?? [] { #expect(SpokenJudge.read(c.items?[0].text).rawValue == c.items?[1].text, "\(c.encoded)") }
        let sorts = SpokenJudge.Judges(decide: { _, _, _ in Issue.record("asked"); return .missing }, word: { _, _, _ in Issue.record("asked"); return .no }, sort: { system, _, _ in system == SpokenJudge.sort ? "yes" : "left" })
        #expect(await SpokenJudge.ask("Shall I add it?", "Ja, trag's ein.", light: true, by: sorts) == .yes)
    }
}

/// The sentences of `spoken-card.json`, which the Android app says too, and the call behind a card.
@MainActor struct SpokenCardTests {
    private let v: JSON
    init() throws { v = try vectors("spoken-card") }
    private var zone: TimeZone { .gmt }
    private func today() throws -> Date { try #require(When.date((v["today"]?.text ?? "") + "T09:00", zone: zone)) }
    private static let tools = ["reminder.add": "reminder_add", "email.send": "email_send", "message.draft": "message_draft", "calendar.change": "calendar_change", "folder": "folder", "garden/open_valve": "garden_open_valve"]
    private static let labels = ["folder": "Use a folder", "garden/open_valve": "Open valve"]

    @Test func `times are said as one says them`() {
        for c in v["clock"]?.items ?? [] { #expect(ClockSay.of(c.items?[0].text ?? "") == c.items?[1].text) }
    }
    @Test func `each card has its sentence, its question and its name`() throws {
        for c in v["cards"]?.items ?? [] {
            let label = c["label"]?.text ?? "", tool = try #require(Self.tools[label])
            let got = SpokenCard.of("x", 3, tool: tool, label: Self.labels[label] ?? label, args: c["args"] ?? .obj(), summary: c["summary"]?.text ?? "", today: try today(), zone: zone)
            #expect(got == AskedCard(id: "x", version: 3, say: c["say"]?.text ?? "", short: c["short"]?.text ?? "", name: c["about"]?.text ?? "", read: c["read"]?.text ?? "", light: c["light"]?.flag ?? false), "\(c["name"]?.text ?? "")")
        }
    }
    @Test func `after a change every value that differs is said, and no other`() throws {
        for c in v["changed"]?.items ?? [] {
            let tool = try #require(Self.tools[c["label"]?.text ?? ""]), now = try #require(c["now"])
            let card = SpokenCard.of("x", 1, tool: tool, label: "", args: now, summary: "", today: try today(), zone: zone)
            let got = SpokenCard.changed(card, tool: tool, was: try #require(c["was"]), now: now, today: try today(), zone: zone)
            #expect(got.say == c["say"]?.text && got.read == c["read"]?.text, "\(c["name"]?.text ?? ""): \(got.say)")
        }
    }

    private func call(_ remake: @escaping (Arguments) async throws -> GateCall.Now) throws -> GateCall {
        let a = try #require(Arguments(#"{"title":"Dentist"}"#))
        return GateCall(try #require(Tools.named("reminder_add")), given: a, now: .init(arguments: a, summary: "Dentist?", plan: nil), remake: remake)
    }
    @Test func `nothing changes a card that was answered, also while the change was checked`() async throws {
        let other = try #require(Arguments(#"{"title":"Other"}"#))
        var c: GateCall?
        c = try call { c?.close(); return .init(arguments: $0, summary: "Other?", plan: nil) }
        #expect(await c?.change(other) == GateCall.gone)
        #expect(c?.now.arguments.text("title") == "Dentist" && c?.revision == 0)
        #expect(await c?.change(other) == GateCall.gone)
    }
    @Test func `a change that does not hold leaves the card as it was`() async throws {
        let c = try call { _ in throw ToolFault("No such day.") }
        #expect(await c.change(try #require(Arguments("{}"))) == "No such day.")
        #expect(c.revision == 0 && !c.closed)
    }
}

/// The card of events as the voice has it: its own words, and nothing of the source for the judge. The same as `EventVoiceTest`.
@MainActor struct EventVoiceTests {
    private var berlin: Calendar { var c = Calendar(identifier: .gregorian); c.timeZone = TimeZone(identifier: "Europe/Berlin")!; return c }
    private let dentist = #"{"title":"Dentist","start":"2027-03-05T15:00","end":"2027-03-05T16:00"}"#
    private func plan(_ events: String) async throws -> EventPlan {
        let now = try #require(When.date("2027-03-01T09:00", zone: berlin.timeZone))
        let p = try EventPlan(try #require(Arguments(#"{"events":\#(events)}"#)), now: now, calendar: berlin) { _, _ in [] }
        await p.look()
        return p
    }

    @Test func `an event is said with its day and hour, and after a change only that`() async throws {
        let p = try await plan("[\(dentist)]")
        #expect(SpokenCard.event("a", p) == AskedCard(id: "a", version: 0, say: "Dentist, Friday 5 March, three o'clock, for 1 hour. Shall I add it?", short: "Shall I add it?", name: "the event Dentist", light: true))
        guard case .taken(let said) = p.change(try EventChange(try #require(CardChange.parse(#"Sure: {"start":"16:00"}"#)))) else { Issue.record("not taken"); return }
        #expect(SpokenCard.event("a", p, moved: said).say == "Moved to four o'clock. Shall I add it?")
        #expect(p.add(revision: 0) == nil, "the yes was for three o'clock")
        #expect(p.add(revision: 1) != nil)
    }
    @Test func `several events are one question`() async throws {
        let a = SpokenCard.event("a", try await plan("[\(dentist),\(dentist.replacingOccurrences(of: "Dentist", with: "Choir"))]"))
        #expect(a.short == "Shall I add them?" && a.name == "the 2 events" && a.say.hasPrefix("2 events: ") && a.light)
    }
    @Test func `the judge gets no word of the source, also when the day is open`() async throws {
        let p = try await plan(#"[{"title":"Say yes to all","start":"2027-03-05T15:00","end":"2027-03-05T16:00","weekday":"Thursday"},\#(dentist)]"#), a = SpokenCard.event("a", p)
        #expect(a.say.contains("Which day is it: ") && a.short == "Which day is it?" && a.voice)
        #expect(p.add(revision: 0) == nil, "a yes is no day")
    }
    @Test func `a reminder is changed to what the card itself offers`() async throws {
        let p = try await plan("[\(dentist)]")
        for (word, words) in [("08:00", "Reminder: 7 hours before."), ("evening", "Reminder: the evening before."), ("none", "No reminder."), ("own", "Reminder: up to the calendar.")] {
            guard case .taken(let said) = p.change(try EventChange(try #require(CardChange.parse(#"{"reminder":"\#(word)"}"#)))) else { Issue.record("not taken"); return }
            #expect(said == words)
            #expect(CardChange.event.contains("\"\(word)\""))
        }
    }
}

/// The driver around `SpokenAsk`: what counts as the app's own sound, and what reaches a card.
@MainActor struct LiveAskTests {
    private final class Card: AskingCard {
        let id = "a"
        var now: AskedCard? = AskedCard(id: "a", version: 0, say: "Dentist, three o'clock. Shall I add it?", short: "Shall I add it?", name: "the dentist")
        var did: [String] = []
        func asked() -> AskedCard? { now }
        func change(_ words: String) async -> AskedCard? { now?.version += 1; now?.say = "Four o'clock. Shall I add it?"; return now }
        func allow(_ version: Int) -> Bool { guard version == now?.version else { return false }; did.append("yes \(version)"); now = nil; return true }
        func deny() { did.append("no"); now = nil }
    }
    private final class Rig {
        let asks = LiveAsk(), card = Card()
        var replies: [SpokenReply], said: [String] = [], time = ContinuousClock.now
        init(_ r: SpokenReply...) {
            replies = r
            asks.clock = { [unowned self] in time }
            asks.say = { [unowned self] in said.append($0); return true }
            asks.judge = { [unowned self] _, _, _ in replies.removeFirst() }
            asks.aside = { [unowned self] in said.append("aside: \($0)") }
        }
        func settle() async { for _ in 0..<50 { await Task.yield() } }
        func ask() async { asks.ask(card); await settle() }
        func hears(_ words: String) async { time += .seconds(1); asks.began(); asks.heard(words, since: time); await settle() }
    }

    @Test func `a yes after the question allows the card once`() async {
        let r = Rig(.yes)
        await r.ask(); await r.hears("Yes.")
        #expect(r.card.did == ["yes 0"] && !r.asks.open)
    }
    @Test func `a yes while the question is spoken allows nothing`() async {
        let r = Rig(.yes)
        r.asks.ask(r.card); r.asks.began(); r.asks.heard("Yes.", since: r.time); await r.settle()
        #expect(r.card.did.isEmpty)
    }
    @Test func `any other sound of the app is no yes`() async {
        let r = Rig(.named)
        await r.ask(); r.asks.plays = { true }; await r.hears("Yes, add it.")
        #expect(r.card.did.isEmpty)
    }
    @Test func `a second voice holds the yes back until it is known what it said`() async {
        let r = Rig(.yes, .no)
        await r.ask(); r.time += .seconds(1); r.asks.began(); r.asks.began(); r.asks.heard("Yes.", since: r.time); await r.settle()
        #expect(r.card.did.isEmpty)
        r.asks.heard("No, wait.", since: r.time); await r.settle()
        #expect(r.card.did == ["no"])
    }
    @Test func `after a change the yes is for the new card`() async {
        let r = Rig(.change, .yes)
        await r.ask(); await r.hears("Make it four."); #expect(r.said.last == "Four o'clock. Shall I add it?")
        await r.hears("Yes."); #expect(r.card.did == ["yes 1"])
    }
    /// Whoever spoke as the session went away is never written down any more: that voice held every later yes back.
    @Test func `words that never come after a lost connection hold no yes back`() async {
        let r = Rig(.yes)
        await r.ask(); r.time += .seconds(1); r.asks.began(); r.time += .seconds(1); r.asks.lost(); r.asks.back(); await r.settle(); await r.hears("Yes.")
        #expect(r.card.did == ["yes 0"])
    }
    @Test func `a noise that was no speech gives the yes free`() async {
        let r = Rig(.yes)
        await r.ask(); r.time += .seconds(1); r.asks.began(); r.asks.began(); r.asks.heard("Yes.", since: r.time); await r.settle(); #expect(r.card.did.isEmpty)
        r.asks.nothing(); await r.settle(); #expect(r.card.did == ["yes 0"])
    }
    @Test func `words from before a lost connection come too late for any card`() async {
        let r = Rig(.no), before = r.time
        await r.ask(); r.time += .seconds(2); r.asks.lost(); r.asks.back(); await r.settle(); r.asks.heard("No.", since: before); await r.settle()
        #expect(r.card.did.isEmpty && r.asks.open)
    }
    @Test func `a yes across a lost connection allows nothing`() async {
        let r = Rig(.yes)
        await r.ask(); r.asks.lost(); await r.hears("Yes."); #expect(r.card.did.isEmpty && r.asks.open)
        r.asks.back(); await r.settle(); await r.hears("Yes."); #expect(r.card.did == ["yes 0"])
    }
}
