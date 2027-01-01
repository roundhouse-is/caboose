import Foundation
import Testing
@testable import Caboose

/// The same JSON with the keys of each object in order, since the two apps may write them in another one.
func sorted(_ j: JSON) -> JSON {
    switch j {
    case .object(let f): .object(f.map { JSON.Field($0.key, sorted($0.value)) }.sorted { $0.key < $1.key })
    case .array(let a): .array(a.map(sorted))
    default: j
    }
}

/// The cases of `realtime.json`, which the Android app runs too.
struct RealtimeTests {
    private let cases: JSON
    init() throws { cases = try vectors("realtime") }
    private func each(_ k: String) -> [JSON] { cases[k]?.items ?? [] }

    static func config(_ c: JSON) -> RealtimeTalk.Config {
        RealtimeTalk.Config(instructions: c["instructions"]?.text ?? "", tools: c["tools"]?.items ?? [],
                            history: (c["history"]?.items ?? []).map { ($0["role"]?.text ?? "", $0["text"]?.text ?? "") },
                            rate: c["rate"]?.count ?? Realtime.rate, maxRounds: c["max_rounds"]?.count ?? 3, transcribe: c["transcribe"]?.text, interrupt: c["interrupt"]?.flag ?? true)
    }
    static func input(_ e: JSON) -> RealtimeTalk.Input? {
        if let s = e["server"] { return .server(s) }
        if let ms = e["played_ms"]?.count { return .played(ms: ms) }
        if e["played_all"] != nil { return .playedAll }
        if let on = e["owes"]?.flag { return .owes(of: e["of"]?.count ?? 0, on) }
        if let of = e["weighed"]?.count { return (e["meant"]?.text).flatMap(Meant.init).map { .weighed(of: of, $0) } }
        if let of = e["unanswered"]?.count { return .unanswered(of: of) }
        if let r = e["results"]?.items { return .results(r.map { ($0["call_id"]?.text ?? "", $0["output"]?.text ?? "") }) }
        if let t = e["tail"]?.text { return .tail(t) }
        if e["interrupt"] != nil { return .interrupt }
        if let ms = e["since_ms"]?.count { return .since(.milliseconds(ms)) }
        if let on = e["sounding"]?.flag { return .sounding(on) }
        if e["spoke"] != nil { return .spoke }
        if e["enough"] != nil { return .enough }
        if let n = e["sound"]?.count { return .sound(Data(count: n)) }
        if let real = e["ended"]?.flag { return .ended(real: real) }
        if let g = e["guard"]?.text { return g == "open" ? .loud : g == "confirm" ? .confirmed : .quiet }
        return nil
    }
    static func word(_ e: RealtimeTalk.Effect) -> String? {
        switch e {
        case .send: nil
        case .ready: "ready"
        case .tail: "tail"
        case .play(let d): "play \(d.count)"
        case .stop: "stop"
        case .duck(let on): on ? "duck" : "restore"
        case .calls(let c): "calls " + c.map(\.name).joined(separator: ",")
        case .turn: "turn"
        case .reheard(let key, let user): "reheard \(key): \(user)"
        case .failed(let why): "failed \(why)"
        case .sound(let d): "sound \(d.count)"
        case .write(let id, let d): "write \(id) \(d.count)"
        case .judge(let of, _, let answer, let claims): "judge \(of)\(claims ? " claims" : ""): \(answer)"
        case .weigh(let of, let calls, let d): "weigh \(of) \(calls.map(\.name).joined(separator: ",")) \(d.count)"
        case .halt: "halt"
        case .say(let words): "say \(words)"
        case .wait(let of): "wait \(of)"
        }
    }

    @Test func everyTalkSendsAndSavesAsWritten() throws {
        #expect(each("talks").count == 92)
        for c in each("talks") { try holds(c) }
    }
    @Test func whatTheAppSaysForALostAnswerIsTheSameOnBothPhones() {
        #expect(cases["lost"]?["words"]?.text == Realtime.lost && cases["lost"]?["ms"]?.count == Int(Realtime.lostWait * 1_000))
    }
    @Test func severalQuestionsAreAskedInOneCall() {
        #expect(Realtime.together(["Time in Tokyo?", "And \"Lima\"?"]) == #"{"question":"Time in Tokyo? And \"Lima\"?"}"#)
    }
    /// Red while a session that states no turn detection was refused.
    @Test func aTalkWithAServerThatHearsNoTurnsSendsAndSavesAsWritten() throws {
        try turnless("own", 28)
    }
    /// Red while an answer that only promised to look was the end of the turn.
    @Test func aPromiseWithoutACallGetsTheCall() async throws {
        try turnless("owes", 16)
        #expect(cases["owes"]?["question"]?.text == RealtimeOwes.question.words)
        #expect(cases["owes"]?["waits"]?.text == RealtimeOwes.waits.words)
        #expect(cases["owes"]?["claims"]?.text == RealtimeOwes.claims.words)
        if let reasoning = cases["owes"]?["reasoning"]?.text {
            #expect(reasoning == RealtimeOwes.reasoning.words)
        }
        if let reasoningAt = cases["owes"]?["reasoning_at"]?.double {
            #expect(reasoningAt == RealtimeOwes.reasoningAt)
        }
        for c in cases["owes"]?["cases"]?.items ?? [] {
            let onlyClaims = c["only_claims"]?.flag ?? false
            let person = c["person"]?.text ?? ""
            let assistant = c["assistant"]?.text ?? ""
            let want = c["owes"]?.flag ?? false
            let label = c["name"]?.text ?? ""
            let got: Bool
            if let odds = c["odds"]?.fields {
                let scored: JSON = .object(odds.map { JSON.Field($0.key, .obj(("noul", $0.value))) })
                got = await RealtimeOwes.ask(person, assistant, claims: onlyClaims, decide: { _, _, _ in .of(scored) }, word: { _, _, _ in nil })
            } else {
                var words = (c["words"]?.items ?? []).compactMap { $0.text.flatMap(DecideWord.init(rawValue:)) }
                got = await RealtimeOwes.ask(person, assistant, claims: onlyClaims, decide: { _, _, _ in .missing }, word: { _, _, _ in words.isEmpty ? nil : words.removeFirst() })
            }
            #expect(got == want, "\(label)")
        }
    }
    /// What an answer is judged by, and what a call of the app carries, where the server writes the person's words down after the answer.
    @Test func aPromiseIsJudgedWithWhatThePersonSaidAndAYesToAQuestionRunsItsCall() throws {
        let c = try #require(each("talks").first { $0["name"]?.text == "one word after a question of the answer runs its call" }), events = c["events"]?.items ?? []
        var talk = RealtimeTalk(Self.config(try #require(c["config"])))
        func take(_ s: String) throws -> [RealtimeTalk.Effect] { talk.take(.server(try #require(JSON.parse(s)))) }
        // The question "Shall I look it up?", heard, and what the person says to it, up to the answer.
        let said = try #require(events.lastIndex { $0["server"]?["type"]?.text == "input_audio_buffer.committed" })
        for e in events[...said] { _ = talk.take(try #require(Self.input(e))) }
        var early: [RealtimeTalk.Effect] = []
        for s in [#"{"type":"response.created","response":{"id":"r1"}}"#, #"{"type":"response.output_item.added","response_id":"r1","item":{"id":"i1","type":"message"}}"#,
                  #"{"type":"response.output_audio.delta","response_id":"r1","item_id":"i1","delta":"AAAA"}"#, #"{"type":"response.output_audio_transcript.delta","response_id":"r1","item_id":"i1","delta":"Let me look."}"#,
                  #"{"type":"response.done","response":{"id":"r1","status":"completed","output":[{"type":"message","id":"i1"}]}}"#] { early += try take(s) }
        #expect(!early.contains { if case .judge = $0 { true } else { false } })
        let out = try take(#"{"type":"conversation.item.input_audio_transcription.completed","item_id":"u1","content_index":0,"transcript":"Yes."}"#)
        guard case .judge(let of, let person, let answer, _)? = out.last else { Issue.record("not judged"); return }
        #expect(person == "Yes." && answer == "Let me look.")
        _ = talk.take(.owes(of: of, true)); _ = try take(#"{"type":"response.created","response":{"id":"r2"}}"#)
        let calls = try take(#"{"type":"response.done","response":{"id":"r2","status":"completed","output":[{"type":"function_call","call_id":"c1","name":"ask","arguments":"{}"}]}}"#)
        guard case .calls(let made)? = calls.first else { Issue.record("Red while the promise took the place of the question"); return }
        #expect(made.map(\.person) == ["Yes."])
    }
    /// End, or a dropped line, while an answer is judged or its call is made keeps the turn, whole where it was heard whole.
    @Test func endingLiveWhileAnAnswerIsJudgedKeepsTheTurn() throws {
        let own = try #require(cases["owes"]), c = try #require(own["talks"]?.items?.first), events = c["events"]?.items ?? []
        let done = try #require(events.firstIndex { $0["server"]?["type"]?.text == "response.done" })
        for after in [[], [JSON.parse(#"{"owes":true,"of":1}"#)], [JSON.parse(#"{"owes":true,"of":1}"#), JSON.parse(#"{"server":{"type":"response.created","response":{"id":"r2"}}}"#)]] {
            var talk = RealtimeTalk(Self.config(try #require(own["config"])))
            for e in (own["open"]?.items ?? []) + events[...done] + [try #require(JSON.parse(#"{"played_all":true}"#))] + after.compactMap({ $0 }) { _ = talk.take(try #require(Self.input(e))) }
            let kept = talk.close().compactMap { if case .turn(let t) = $0 { t } else { nil } }
            #expect(kept.map(\.assistant) == ["Let me check, Müller."] && kept.map(\.cut) == [false], "\(after.count)")
        }
    }
    /// The question, its options and what follows from each answer. Words nobody understood are one more question.
    @Test func wordsDuringALookUpAreCalledOffMoreOrNothing() async throws {
        let m = try #require(cases["meant"]), all = m["cases"]?.items ?? []
        #expect(m["question"]?.text == RealtimeMeant.question.words)
        #expect((m["options"]?.items ?? []).map { ($0.items ?? []).compactMap(\.text) } == RealtimeMeant.question.options.map { [$0.0, $0.1] })
        #expect(m["is_off"]?.text == RealtimeMeant.isOff && m["is_instead"]?.text == RealtimeMeant.isInstead && m["is_nothing"]?.text == RealtimeMeant.isNothing)
        #expect(all.count == 14)
        for c in all {
            var words = (c["words"]?.items ?? []).compactMap(\.text)
            let got = await RealtimeMeant.ask("Get my phone location.", c["said"]?.text ?? "") { q, state, _ in
                #expect(state["asked"] != nil && state["said"] != nil)
                if let odds = c["odds"] { return .of(.obj((q[0].name, .obj(("probabilities", odds))))) }
                return c["silent"] == nil ? .missing : .silent
            } word: { q, _, _ in
                #expect([RealtimeMeant.isOff, RealtimeMeant.isInstead, RealtimeMeant.isNothing].contains(q))
                return DecideWord(rawValue: words.removeFirst())
            }
            #expect(got.rawValue == c["meant"]?.text, "\(c["name"]?.text ?? "")")
            #expect(words.isEmpty, "\(c["name"]?.text ?? "")")
        }
    }
    @Test func wordsOfALookUpStayOnTheIPhoneFromTheirBeginningToTheirEnd() {
        #expect(each("hold").count == 6)
        for c in each("hold") {
            var hold = HoldEar()
            let kept = (c["parts"]?.items ?? []).map { p -> String in
                let pcm = TurnEar.Out.sound(Data(count: 2)), heard: [TurnEar.Out]
                switch p.items?[0].text { case "start": heard = [.start, pcm, pcm]; case "end": heard = [pcm, .end(real: true)]; default: heard = [] }
                return hold.keeps(heard, holds: p.items?[1].flag == true, stirs: p.items?[0].text == "stir") ? "1" : "0"
            }
            #expect(kept.joined() == c["kept"]?.text, "\(c["name"]?.text ?? "")")
        }
    }

    @Test func onlyTheSameWordsSayNothingNew() {
        #expect(each("same").count == 8)
        for c in each("same") { #expect(Realtime.same(c["result"]?.text ?? "", c["said"]?.text ?? "") == c["same"]?.flag, "\(c["name"]?.text ?? "")") }
    }
    private func turnless(_ set: String, _ n: Int) throws {
        let own = try #require(cases[set]), opened = try #require(own["opened"]), talks = own["talks"]?.items ?? []
        #expect(talks.count == n)
        for c in talks {
            func all(_ k: String) -> JSON { .array((c["open"] == nil ? opened[k]?.items ?? [] : []) + (c[k]?.items ?? [])) }
            let events = ((c["open"] ?? own["open"])?.items ?? []) + (c["events"]?.items ?? [])
            try holds(.obj(("name", c["name"] ?? .null), ("config", own["config"] ?? .null), ("events", .array(events)), ("sent", all("sent")), ("effects", all("effects")), ("turns", c["turns"] ?? .null), ("lost", c["lost"] ?? .null)))
        }
    }
    @Test func aLostAnswerIsToldInTheWordsOfAChat() {
        #expect(each("lost_lines").count == 4)
        for c in each("lost_lines") { #expect(RealtimeProbeRules.lostLine(c["code"]?.text ?? "") ?? "" == c["line"]?.text) }
    }
    @Test func theEarOfTheIPhoneHearsWhatItsCaseSays() {
        #expect(each("ear").count == 13)
        for c in each("ear") {
            var g = EchoGuard(), ear = TurnEar(soft: c["soft"] != nil), heard: [String] = [], sounds = 0, part = 0
            for f in c["frames"]?.items ?? [] {
                for _ in 0..<(f["n"]?.count ?? 1) {
                    let mic = f["mic"]?.double ?? 0
                    let go = g.hear(Data([1, 0]), mic: mic, out: f["out"]?.double ?? 0, headset: f["headset"]?.flag ?? false), sig = g.signal()
                    for o in f["muted"] != nil ? ear.mute() : ear.hear(go, db: mic, whose: g.whose, sig: sig) {
                        switch o {
                        case .start: heard.append("start \(part)")
                        case .sound(let p): sounds += 1; #expect(p.first == 1, "never silence in place of the answer's sound")
                        case .end(let real): heard.append((real ? "end " : "nobody ") + "\(part)")
                        }
                    }
                    part += 1
                }
            }
            #expect(heard == (c["heard"]?.items ?? []).compactMap(\.text), "\(c["name"]?.text ?? "")")
            #expect(sounds == c["sounds"]?.count, "\(c["name"]?.text ?? "")")
        }
    }
    @Test func earlierTurnsGoInTheInstructionsCutToALength() {
        #expect(each("earlier").count == 2)
        for c in each("earlier") {
            #expect(LiveText.earlier((c["history"]?.items ?? []).map { ($0["role"]?.text ?? "", $0["text"]?.text ?? "") }) == c["text"]?.text, "\(c["name"]?.text ?? "")")
        }
        #expect(LiveText.earlier([("user", String(repeating: "🙂", count: 801))]).hasSuffix("\nUser: " + String(repeating: "🙂", count: 800) + "…"))
        // The newest that fit: 800 letters and "User: " each.
        let many = LiveText.earlier((0..<10).map { ("user", String(repeating: "\($0)", count: 800)) }).split(separator: "\n").filter { $0.hasPrefix("User: ") }
        #expect(many.compactMap(\.last) == ["3", "4", "5", "6", "7", "8", "9"])
    }
    private func holds(_ c: JSON) throws {
        let name = c["name"]?.text ?? ""
        var talk = RealtimeTalk(Self.config(try #require(c["config"])))
        var sent: [JSON] = [], effects: [String] = [], turns: [RealtimeTalk.Turn] = []
        for e in c["events"]?.items ?? [] {
            for out in talk.take(try #require(Self.input(e), "\(name)")) {
                if case .send(let j) = out { sent.append(j) }
                if case .turn(let t) = out { turns.append(t) }
                if let w = Self.word(out) { effects.append(w) }
            }
        }
        if let lost = c["lost"]?.text { #expect(talk.lost == lost, "\(name)") }
        #expect(sent.map { sorted($0).encoded } == (c["sent"]?.items ?? []).map { sorted($0).encoded }, "\(name)")
        #expect(effects == (c["effects"]?.items ?? []).compactMap(\.text), "\(name)")
        let want = (c["turns"]?.items ?? []).map { t in
            RealtimeTalk.Turn(user: t["user"]?.text ?? "", assistant: t["assistant"]?.text ?? "", calls: (t["calls"]?.items ?? []).map {
                RealtimeTalk.Call(id: $0["call_id"]?.text ?? "", name: $0["name"]?.text ?? "", arguments: $0["arguments"]?.text ?? "", output: $0["output"]?.text, written: $0["written"]?.flag ?? false)
            }, cut: t["cut"]?.flag ?? false, key: t["key"]?.text ?? "", app: t["app"]?.flag ?? false)
        }
        // The key of a turn is held to the case only where the case states it.
        let keyed = (c["turns"]?.items ?? []).map { $0["key"] != nil }
        #expect(turns.enumerated().map { i, t in var t = t; if i < keyed.count, !keyed[i] { t.key = "" }; return t } == want, "\(name)")
    }
    /// While a call runs the screen shows the question it runs for, and the person's next line only once it is answered too.
    @Test func theNextLineIsNotShownAsTheQuestionThatIsWorkedOn() throws {
        let all = each("talks").filter { $0["name"]?.text?.hasPrefix("words the server heard while a call waits") == true }
        #expect(all.count == 2)
        for c in all {
            let name = c["name"]?.text ?? ""
            var talk = RealtimeTalk(Self.config(try #require(c["config"]))), during: [String] = []
            for e in c["events"]?.items ?? [] {
                _ = talk.take(try #require(Self.input(e)))
                if talk.asking, !talk.question.isEmpty { during.append(talk.question) }
                if e["results"] != nil { #expect(talk.question == "Time in Tokyo? And in Lima?", "\(name)") }
            }
            #expect(Set(during) == ["Time in Tokyo?"], "\(name)")
        }
    }
    @Test func whatTheModelSaysToItsOwnEchoIsNeverShown() throws {
        let c = try #require(each("talks").first { $0["name"]?.text?.hasPrefix("an echo the server answered by itself") == true })
        var talk = RealtimeTalk(Self.config(try #require(c["config"])))
        for e in c["events"]?.items ?? [] { _ = talk.take(try #require(Self.input(e))); #expect(!talk.said.contains("look that up")) }
    }
    @Test func wordsCloseToTheAnswerNearWhereItsSoundWasAreItsEcho() {
        #expect(each("echo").count == 14)
        for c in each("echo") {
            #expect(Realtime.isEcho(c["heard"]?.text ?? "", said: c["said"]?.text ?? "", at: c["at"]?.count ?? 0) == (c["echo"]?.flag ?? false), "\(c["name"]?.text ?? "")")
        }
    }
    @Test func wordsOverAnAnswerTheGuardLetThroughAreHeldWhenShortOrWeaklyClose() {
        #expect(each("heard").count == 6)
        for c in each("heard") {
            let v = Realtime.heard(c["heard"]?.text ?? "", said: c["said"]?.text ?? "", at: c["at"]?.count ?? 0, over: c["over"]?.flag ?? false)
            #expect(v.rawValue == c["heard_as"]?.text, "\(c["name"]?.text ?? "")")
        }
    }
    @Test func theGuardSendsWhatItsCaseSays() {
        #expect(each("guard").count == 11)
        for c in each("guard") {
            var g = EchoGuard(), sent = "", signals: [String] = [], part = 0
            for f in c["frames"]?.items ?? [] {
                for _ in 0..<(f["n"]?.count ?? 1) {
                    let pcm = Data([1, 0])
                    for p in g.hear(pcm, mic: f["mic"]?.double ?? 0, out: f["out"]?.double ?? 0, headset: f["headset"]?.flag ?? false) { sent += p.first == 1 ? "r" : "s" }
                    sent += "|"
                    if let s = g.signal() { signals.append("\(s.rawValue) \(part)") }
                    part += 1
                }
            }
            if let want = c["sent"]?.text { #expect(sent == want, "\(c["name"]?.text ?? "")") }
            #expect(signals == (c["signals"]?.items ?? []).compactMap(\.text), "\(c["name"]?.text ?? "")")
            #expect(g.turns == (c["turns"]?.flag ?? false), "\(c["name"]?.text ?? "")")
        }
    }
    @Test func theLevelOfAPartIsItsLoudnessInDbfs() {
        #expect(EchoGuard.db(Data(count: 1_920)) == -100)
        let half = Data((0..<1_920).map { i in i % 2 == 0 ? 0 : (i / 2 % 2 == 0 ? 0x40 : 0xC0) })
        #expect(abs(EchoGuard.db(half) + 6.02) < 0.01)
    }
    @Test func aCallRunsOnARequestOrOnAWordAfterAQuestion() {
        #expect(each("acts").count == 16)
        for c in each("acts") { #expect(Realtime.acts(c["heard"]?.text ?? "", before: c["before"]?.text ?? "") == c["acts"]?.flag, "\(c["name"]?.text ?? "")") }
    }
    @Test func aRefusalCountsAsLongAsItsCauseLasts() {
        #expect(each("loads").count == 8)
        for c in each("loads") { #expect(RealtimeProbeRules.loads(c["list"]?.encoded ?? "", c["model"]?.text ?? "") == c["loads"]?.flag, "\(c["name"]?.text ?? "")") }
        #expect(!each("refusals").isEmpty)
        for c in each("refusals") { #expect(RealtimeProbeRules.no(c["status"]?.count ?? -1, c["code"]?.text ?? "").rawValue == c["lasts"]?.text, "\(c["name"]?.text ?? "")") }
    }
    /// Red while only the code of an error counted.
    @Test func anErrorIsJudgedByItsCodeAndItsType() {
        #expect(each("errors").count == 10)
        for c in each("errors") {
            #expect(RealtimeProbeRules.no(0, RealtimeProbeRules.code(.obj(("error", c["error"] ?? .null)))).rawValue == c["lasts"]?.text, "\(c["name"]?.text ?? "")")
        }
    }
    /// The talk "one word after a question of the answer runs its call", with what the phone tells before the word is heard and with another
    /// word. Red while a question waited for ever, and while "up" after "look it up?" was an answer.
    @Test func aWordAnswersAQuestionOnlySoonAndNotWithItsOwnWords() throws {
        let talks = each("talks"), all = each("answers")
        let c = try #require(talks.first { $0["name"]?.text == "one word after a question of the answer runs its call" })
        #expect(all.count == 8)
        func run(_ before: [JSON], _ word: String, over: Bool = false) throws -> Bool {
            var talk = RealtimeTalk(Self.config(try #require(c["config"]))), ran = false
            for e in c["events"]?.items ?? [] {
                if over, e["played_all"] != nil { continue }
                var now = e
                if let s = e["server"], s["item_id"]?.text == "u1" {
                    if s["transcript"] != nil { now = .obj(("server", .object((s.fields ?? []).map { $0.key == "transcript" ? JSON.Field($0.key, .string(word)) : $0 }))) }
                    if s["type"]?.text == "input_audio_buffer.speech_started" { for b in before { _ = talk.take(try #require(Self.input(b))) } }
                }
                for out in talk.take(try #require(Self.input(now))) { if case .calls = out { ran = true } }
            }
            return ran
        }
        for a in all { #expect(try run(a["before"]?.items ?? [], a["word"]?.text ?? "") == a["runs"]?.flag, "\(a["name"]?.text ?? "")") }
        #expect(try !run([.obj(("sounding", .bool(true)))], "Yes.", over: true), "a word that began while the question still sounded")
    }
    /// Red while only the same letters were an echo, and while a letter off counted at any time.
    @Test func aWordLikeTheQuestionsLastIsItsEchoOnlyJustAfterIt() {
        #expect(each("repeats").count == 8)
        for c in each("repeats") {
            #expect(Realtime.repeats(c["heard"]?.text ?? "", said: c["said"]?.text ?? "", after: .milliseconds(c["after_ms"]?.count ?? -1)) == c["repeats"]?.flag, "\(c["name"]?.text ?? "")")
        }
    }
    @Test func theProbeRulesMatchTheirSharedCases() throws {
        let probe = try #require(cases["probe"])
        for c in probe["endpoint"]?.items ?? [] {
            let got = RealtimeProbeRules.endpoint(upgraded: c["upgraded"]?.flag ?? false, status: c["status"]?.count ?? 0,
                                                  said: c["said"]?.text ?? "", timedOut: c["timed_out"]?.flag ?? false)
            #expect(got.rawValue == c["answer"]?.text, "\(c["name"]?.text ?? "")")
        }
        for c in probe["model"]?.items ?? [] {
            let got = RealtimeProbeRules.model(sessionCreated: c["session_created"]?.flag ?? false, status: c["status"]?.count ?? 0,
                                               timedOut: c["timed_out"]?.flag ?? false, code: c["code"]?.text ?? "")
            #expect(got.rawValue == c["answer"]?.text, "\(c["name"]?.text ?? "")")
        }
        for c in probe["order"]?.items ?? [] {
            let models = (c["models"]?.items ?? []).map { m in
                ServerModel(id: m["id"]?.text ?? "", kind: m["kind"]?.text ?? "text", audio: (m["audio"]?.flag ?? false) ? true : nil)
            }
            #expect(RealtimeProbeRules.order(models).map(\.id) == (c["order"]?.items ?? []).compactMap(\.text), "\(c["name"]?.text ?? "")")
        }
        for c in probe["paths"]?.items ?? [] {
            #expect(RealtimeProbeRules.realtimePath(c["chat"]?.text ?? "") == c["realtime"]?.text)
        }
    }
    @Test func onlyStatedFactsMakeACandidate() {
        #expect(each("lists").count == 6)
        for c in each("lists") {
            #expect(Realtime.candidates(c["body"]?["data"]?.items ?? []) == (c["candidates"]?.items ?? []).compactMap(\.text), "\(c["name"]?.text ?? "")")
        }
    }
    @Test func theListMarksItsRealtimeModels() throws {
        let body = try #require(each("lists").first?["body"]).encoded
        let list = try #require(ModelList.parse(Data(body.utf8)))
        #expect(list.models.filter { $0.realtime == true }.map(\.id) == ["lfm3-audio-2b"])
        #expect(list.models.first { $0.id == "lfm3-audio-2b" }?.vision != true)
    }
    @Test func aChatToolBecomesFlat() {
        for c in each("tools") {
            #expect(Realtime.tool(c["chat"] ?? .null).map { sorted($0).encoded } == c["realtime"].map { sorted($0).encoded })
        }
    }
    @Test func callsWrittenIntoTheWordsAreTakenOut() {
        #expect(each("written").count == 11)
        for c in each("written") {
            let lifted = TextCalls.lift(c["text"]?.text ?? "")
            if let s = c["text"]?.text, !s.hasPrefix(">"), !s.hasPrefix("ask>") {
                var u = TextCalls.Unmarked(), out = "", rest = s[...]
                while !rest.isEmpty { out += u.add(String(rest.prefix(3))); rest = rest.dropFirst(3); #expect(!out.contains("<tool") && !out.contains("<func") && !out.contains("<par"), "\(out)") }
                out += u.end()
                #expect(out.replacingOccurrences(of: "</func", with: "").replacingOccurrences(of: "<tool_ca", with: "").filter { !$0.isWhitespace } == lifted.text.filter { !$0.isWhitespace })
            }
            #expect(lifted.text == c["shown"]?.text, "\(c["name"]?.text ?? "")")
            #expect(lifted.calls.map { JSON.obj(("name", .string($0.name)), ("arguments", $0.arguments)).encoded } == (c["calls"]?.items ?? []).map(\.encoded), "\(c["name"]?.text ?? "")")
        }
    }
    @Test func aModelIsShownWithoutTheDetailsInBracketsAtItsEnd() {
        #expect(each("names").count == 6)
        for c in each("names") { #expect(Realtime.shownName(c["name"]?.text ?? "") == c["shown"]?.text, "\(c["name"]?.text ?? "")") }
    }
    @Test func theTailIsTheSameBytesApartFromTheTime() throws {
        #expect(each("tails").count == 2)
        for c in each("tails") {
            let zone = try #require(TimeZone(identifier: c["zone"]?.text ?? "")), read = DateFormatter()
            read.locale = Locale(identifier: "en_US_POSIX"); read.timeZone = zone; read.dateFormat = "yyyy-MM-dd'T'HH:mm:ss"
            let now = try #require(read.date(from: c["now"]?.text ?? ""))
            #expect(Realtime.tail(now: now, zone: zone) == c["tail"]?.text)
        }
    }
    @Test func theSessionAsksForHalfASecondOfSilenceAndForItsAnswers() {
        let td = RealtimeTalk(.init(instructions: "", tools: [], history: [])).update["session"]?["audio"]?["input"]?["turn_detection"]
        #expect(td?["silence_duration_ms"]?.count == 500)
        #expect(td?["create_response"]?.flag == false)
    }
    @Test func theAskToolIsTheSameInBothApps() throws {
        #expect(Realtime.askTool.encoded == (try #require(cases["ask"])).encoded)
    }
    @Test func anAskCallHasItsQuestion() {
        #expect(Realtime.question(#"{"question":" What is on today? "}"#) == "What is on today?")
        #expect(Realtime.question("{}") == nil)
        #expect(Realtime.question("not json") == nil)
    }
    @Test func theCutKeepsWholeWords() {
        #expect(each("cut").count == 5)
        for c in each("cut") {
            #expect(Realtime.kept(c["text"]?.text ?? "", played: c["played_ms"]?.count ?? 0, received: c["received_ms"]?.count ?? 0) == c["kept"]?.text)
        }
    }
    @Test func theSessionOpensWhereTheServerIs() {
        #expect(Realtime.url("https://rh.example/", model: "lfm3-audio-2b")?.absoluteString == "wss://rh.example/v1/realtime?model=lfm3-audio-2b")
        #expect(Realtime.url("http://127.0.0.1:8080", model: "a b")?.absoluteString == "ws://127.0.0.1:8080/v1/realtime?model=a%20b")
    }
    @Test func thePickerRulesMatchTheirSharedCases() throws {
        let picker = try #require(cases["picker"])
        for c in picker["sources"]?.items ?? [] {
            #expect(RealtimePicker.from(c["probed"]?.flag ?? false) == c["label"]?.text)
        }
        func parse(_ items: [JSON]) -> [ServerModel] {
            items.map { m in
                let name = m["name"]?.text ?? ""
                return ServerModel(
                    id: m["id"]?.text ?? "",
                    kind: "text",
                    realtime: (m["realtime"]?.flag ?? false) ? true : nil,
                    realtimeProbed: (m["probed"]?.flag ?? false) ? true : nil,
                    named: name.isEmpty ? nil : name
                )
            }
        }
        for c in picker["options"]?.items ?? [] {
            let got = RealtimePicker.options(parse(c["models"]?.items ?? [])).map(\.id)
            #expect(got == (c["ids"]?.items ?? []).compactMap(\.text), "\(c["name"]?.text ?? "")")
        }
        for c in picker["resolve"]?.items ?? [] {
            let models = parse(c["models"]?.items ?? [])
            let picked = c["picked"]?.text ?? ""
            let refused = Set((c["refused"]?.items ?? []).compactMap(\.text))
            let got = RealtimePicker.resolve(models, picked: picked, refused: refused)
            let name = c["name"]?.text ?? ""
            #expect(got.model?.id == c["model"]?.text, "\(name) model")
            #expect(got.gone == (c["gone"]?.text ?? ""), "\(name) gone")
            #expect(got.note == (c["note"]?.text ?? ""), "\(name) note")
            #expect(RealtimePicker.rowValue(models, picked: picked, resolved: got) == c["row"]?.text, "\(name) row")
        }
        #expect(picker["refused_line"]?.items?.count == 6)
        for c in picker["refused_line"]?.items ?? [] {
            let line = RealtimePicker.refusedLine(parse(c["models"]?.items ?? []), picked: c["picked"]?.text ?? "", refused: Set((c["refused"]?.items ?? []).compactMap(\.text)), turns: c["turns"] != nil)
            #expect(line == c["line"]?.text, "\(c["name"]?.text ?? "")")
        }
    }

    /// A server that hangs keeps its socket open: only quiet that it got, without a word from it, says that it is gone.
    @Test func onlyQuietWithoutAWordFromTheServerCounts() {
        let n = Realtime.goneMs / 40
        func gone(_ parts: Int, _ part: (Int) -> (Bool, Int, Bool)) -> Bool { var g = GoneEar(); return (0...parts).contains { let p = part($0); return g.hear(listens: p.0, events: p.1, quiet: p.2) } }
        #expect(!gone(3 * n) { _ in (true, 1, false) }, "somebody speaks on")
        #expect(!gone(3 * n) { _ in (false, 1, true) }, "the server heard nobody")
        #expect(!gone(3 * n) { (true, $0 / (n / 2), true) }, "the server still talks")
        #expect(gone(n + 1) { _ in (true, 1, true) }, "gone")
    }

    @Test func aSentenceOrTwoOfKeptSoundWaitsForNothing() {
        var p = KeptPace()
        #expect((1...250).reduce(0.0) { sum, _ in sum + p.wait(0.04, at: 5) } < 0.001)
        #expect(abs(p.wait(1, at: 5) - 0.25) < 0.001, "the next second at four times its pace")
        #expect(p.wait(5, at: 8) == 0, "room again after a while")
    }

    /// On a server-VAD Talk anytime session, an unknown truncate error stops retries silently without emitting wait.
    @Test func serverVadIgnoresUnknownTruncateAfterOneTry() throws {
        var talk = RealtimeTalk(.init(instructions: "You are Caboose.", tools: [Realtime.askTool], history: [], maxRounds: 3, transcribe: "stt"))
        func send(_ s: String) throws -> [RealtimeTalk.Effect] { talk.take(.server(try #require(JSON.parse(s)))) }
        _ = try send(#"{"type":"session.created"}"#)
        _ = try send(#"{"type":"session.updated","session":{"audio":{"input":{"turn_detection":{"type":"server_vad","create_response":false}}}}}"#)
        func turn(_ u: String, _ r: String, _ i: String) throws {
            _ = try send(#"{"type":"input_audio_buffer.speech_started","item_id":"\#(u)"}"#)
            _ = try send(#"{"type":"input_audio_buffer.speech_stopped","item_id":"\#(u)"}"#)
            _ = try send(#"{"type":"input_audio_buffer.committed","item_id":"\#(u)"}"#)
            _ = talk.take(.tail(""))
            _ = try send(#"{"type":"response.created","response":{"id":"\#(r)"}}"#)
            _ = try send(#"{"type":"response.output_item.added","response_id":"\#(r)","item":{"id":"\#(i)","type":"message"}}"#)
            _ = try send(#"{"type":"response.output_audio.delta","response_id":"\#(r)","item_id":"\#(i)","delta":"AAAA"}"#)
            _ = try send(#"{"type":"response.output_audio_transcript.delta","response_id":"\#(r)","item_id":"\#(i)","delta":"One two three four."}"#)
        }
        try turn("u1", "r1", "i1")
        _ = talk.take(.played(ms: 10))
        let firstCut = talk.take(.interrupt)
        let firstCuts = firstCut.filter { if case .send(let j) = $0 { j["type"]?.text == "conversation.item.truncate" } else { false } }.count
        #expect(firstCuts == 1)
        _ = try send(#"{"type":"response.done","response":{"id":"r1","status":"cancelled","output":[]}}"#)
        _ = try send(#"{"type":"input_audio_buffer.speech_started","item_id":"u2"}"#)
        _ = try send(#"{"type":"input_audio_buffer.speech_stopped","item_id":"u2"}"#)
        _ = try send(#"{"type":"input_audio_buffer.committed","item_id":"u2"}"#)
        _ = talk.take(.tail(""))
        _ = try send(#"{"type":"response.created","response":{"id":"r2"}}"#)
        let errOut = try send(#"{"type":"error","error":{"type":"invalid_request_error","code":null,"message":"unknown event type: conversation.item.truncate"}}"#)
        #expect(!errOut.contains { switch $0 { case .wait, .failed: true; default: false } })
        _ = try send(#"{"type":"response.output_item.added","response_id":"r2","item":{"id":"i2","type":"message"}}"#)
        _ = try send(#"{"type":"response.output_audio.delta","response_id":"r2","item_id":"i2","delta":"AAAA"}"#)
        _ = try send(#"{"type":"response.output_audio_transcript.delta","response_id":"r2","item_id":"i2","delta":"One two three four."}"#)
        _ = talk.take(.played(ms: 10))
        let secondCut = talk.take(.interrupt)
        let secondCutsEmpty = secondCut.filter { if case .send(let j) = $0 { j["type"]?.text == "conversation.item.truncate" } else { false } }.isEmpty
        #expect(secondCutsEmpty)
    }

    /// Two simultaneous ask calls in one response run within mostCalls; a third call is still stopped.
    @Test func aTimerAndReminderAskedTogetherAreNotBothRefused() throws {
        var talk = RealtimeTalk(.init(instructions: "You are Caboose.", tools: [Realtime.askTool], history: [], maxRounds: 3, transcribe: "stt"))
        func send(_ s: String) throws -> [RealtimeTalk.Effect] { talk.take(.server(try #require(JSON.parse(s)))) }
        _ = try send(#"{"type":"session.created"}"#)
        _ = try send(#"{"type":"session.updated","session":{"audio":{"input":{"turn_detection":{"type":"server_vad","create_response":false}}}}}"#)
        _ = try send(#"{"type":"input_audio_buffer.speech_started","item_id":"u1"}"#)
        _ = try send(#"{"type":"input_audio_buffer.speech_stopped","item_id":"u1"}"#)
        _ = try send(#"{"type":"input_audio_buffer.committed","item_id":"u1"}"#)
        _ = talk.take(.tail(""))
        _ = try send(#"{"type":"conversation.item.input_audio_transcription.completed","item_id":"u1","content_index":0,"transcript":"Set a timer for nine minutes and remind me to water the fern at 17:00."}"#)
        _ = try send(#"{"type":"response.created","response":{"id":"r1"}}"#)
        let out = try send(#"{"type":"response.done","response":{"id":"r1","status":"completed","output":[{"type":"function_call","call_id":"c1","name":"ask","arguments":"{\"question\":\"set a timer for nine minutes\"}"},{"type":"function_call","call_id":"c2","name":"ask","arguments":"{\"question\":\"remind me to water the fern at 17:00\"}"}]}}"#)
        let calls = out.compactMap { if case .calls(let list) = $0 { list } else { nil } }.flatMap { $0 }
        #expect(calls.map(\.id) == ["c1", "c2"])
        #expect(!out.contains { if case .send(let j) = $0 { j.encoded.contains(Realtime.notRun) } else { false } })
        _ = talk.take(.results([("c1", "Error: temporary"), ("c2", "Error: temporary")]))
        _ = try send(#"{"type":"response.created","response":{"id":"r2"}}"#)
        _ = try send(#"{"type":"response.output_audio_transcript.delta","response_id":"r2","item_id":"i2","delta":"Trying again."}"#)
        let third = try send(#"{"type":"response.done","response":{"id":"r2","status":"completed","output":[{"type":"function_call","call_id":"c3","name":"ask","arguments":"{\"question\":\"retry\"}"}]}}"#)
        #expect(!third.contains { if case .calls = $0 { true } else { false } })
        #expect(third.contains { if case .send(let j) = $0 { j.encoded.contains(Realtime.notRun) } else { false } })
    }

    /// Two Talk anytime turns separated by a pause stay on one session and emit both turns without failing.
    @Test func twoTurnsAfterPauseStayOnOneSession() throws {
        var talk = RealtimeTalk(.init(instructions: "You are Caboose.", tools: [Realtime.askTool], history: [], maxRounds: 3, transcribe: "stt"))
        func send(_ s: String) throws -> [RealtimeTalk.Effect] { talk.take(.server(try #require(JSON.parse(s)))) }
        _ = try send(#"{"type":"session.created"}"#)
        _ = try send(#"{"type":"session.updated","session":{"audio":{"input":{"turn_detection":{"type":"server_vad","create_response":false}}}}}"#)
        func round(_ u: String, _ r: String, _ i: String, _ heard: String, _ answer: String) throws -> [RealtimeTalk.Turn] {
            var out: [RealtimeTalk.Effect] = []
            out += try send(#"{"type":"input_audio_buffer.speech_started","item_id":"\#(u)"}"#)
            out += try send(#"{"type":"input_audio_buffer.speech_stopped","item_id":"\#(u)"}"#)
            out += try send(#"{"type":"input_audio_buffer.committed","item_id":"\#(u)"}"#)
            out += talk.take(.tail(""))
            out += try send(#"{"type":"conversation.item.input_audio_transcription.completed","item_id":"\#(u)","content_index":0,"transcript":"\#(heard)"}"#)
            out += try send(#"{"type":"response.created","response":{"id":"\#(r)"}}"#)
            out += try send(#"{"type":"response.output_item.added","response_id":"\#(r)","item":{"id":"\#(i)","type":"message"}}"#)
            out += try send(#"{"type":"response.output_audio.delta","response_id":"\#(r)","item_id":"\#(i)","delta":"AAAA"}"#)
            out += try send(#"{"type":"response.output_audio_transcript.delta","response_id":"\#(r)","item_id":"\#(i)","delta":"\#(answer)"}"#)
            out += try send(#"{"type":"response.done","response":{"id":"\#(r)","status":"completed","output":[{"type":"message","id":"\#(i)"}]}}"#)
            out += talk.take(.playedAll)
            for case .judge(let of, _, _, _) in out { out += talk.take(.owes(of: of, false)) }
            #expect(!out.contains { if case .failed = $0 { true } else { false } })
            return out.compactMap { if case .turn(let t) = $0 { t } else { nil } }
        }
        let first = try round("u1", "r1", "i1", "Set a timer for nine minutes", "Sure.")
        _ = talk.take(.since(.milliseconds(2500)))
        let second = try round("u2", "r2", "i2", "and label it pasta.", "Done.")
        #expect(first.count == 1 && first[0].user == "Set a timer for nine minutes" && first[0].assistant == "Sure.")
        #expect(second.count == 1 && second[0].user == "and label it pasta." && second[0].assistant == "Done.")
    }
}
