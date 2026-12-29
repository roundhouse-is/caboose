import CryptoKit
import Foundation
import Observation
import Synchronization
import Testing
@testable import Caboose

private final class Here {}

/// Who answers a question to a computer is shown before the first one goes there, held by `computer/answers.json`. The Android app has the same tests.
@MainActor final class ComputerQuestionTests {
    private let home = URL.temporaryDirectory.appending(path: "question-\(UUID().uuidString)")
    deinit { try? FileManager.default.removeItem(at: home) }
    private nonisolated static let now = 1_798_051_320
    private let question = [JSON.Field("ask", .string("hello"))]

    private func vector(_ name: String) throws -> JSON {
        let at = try #require(Bundle(for: Here.self).url(forResource: name, withExtension: "json", subdirectory: "computer"))
        return try #require(JSON.parse(String(contentsOf: at, encoding: .utf8)))
    }
    private func laid(_ under: JSON?, _ over: JSON) -> JSON {
        guard case .object(let old)? = under, case .object(let new) = over, over["type"] == nil else { return over }
        return .object(old.filter { o in !new.contains { $0.key == o.key } } + new.map { n in .init(n.key, laid(under?[n.key], n.value)) })
    }
    private func state(_ over: JSON?) throws -> ComputerState { let over = try #require(over), all = laid(try vector("standing")["state"], over); return try #require(ContractReading.read(ComputerState.self, all.encoded)) }
    private func words(_ j: JSON?) -> [String] { j?.items?.compactMap(\.text) ?? [] }
    private func who() throws -> [JSON] { try #require(vector("answers")["who"]?.items) }

    @Test func aNameIsShownBeforeTheFirstQuestionGoesThere() throws {
        let cases = try who()
        #expect(cases.count == 16)
        for c in cases {
            let name = Comment(rawValue: c["name"]?.text ?? "")
            var known = KnownComputer(id: "c-1", pairing: "p-1", name: nil)
            known.state = try state(c["state"]); known.services = Set(words(c["shown"])); known.told = Set(words(c["told"]))
            var model: String?, not: WhoAnswers.NotSeen?, quietly: WhoAnswers.NotSeen?, nobody = false
            switch WhoAnswers.of(known) { case .known(let m, let q): model = m; quietly = q; case .notSeen(let n): not = n; case .nobody: nobody = true; case .notKnown: Issue.record("it has a state") }
            #expect(model == c["model"]?.text, name); #expect(not?.service.service == c["notSeen"]?.text, name)
            #expect(quietly?.service.service == c["quietly"]?.text, name)
            let shown = not ?? quietly
            #expect(shown?.mayRefuse == c["mayRefuse"]?.flag, name); #expect(nobody == (c["nobody"] != nil), name)
            if let shown { let l = ComputerWords.answers(shown.service, name: nil); #expect([l.title, l.rest] == words(c["line"]), name) }
            #expect(WhoAnswers.refused(known.state).map(ComputerWords.refused) == words(c["refused"]), name)
        }
    }

    /// A computer that says what stands in the case.
    @MainActor private final class Scripted: ComputerLine, ComputerChanges {
        let states: [ComputerState?], replies: [JSON], hello: ComputerHello, calls: (ComputerCall) -> ComputerCallResult
        private(set) var sent: [String] = [], ids: Set<String> = [], uses: Set<AskFor> = [], asked: [ComputerCall] = []
        private var looks = 0
        init(_ hello: ComputerHello, _ states: [ComputerState?], _ replies: [JSON] = [], backs: Int = 0, calls: @escaping (ComputerCall) -> ComputerCallResult = { _ in .done }) { self.backs = backs; self.hello = hello; self.states = states; self.replies = replies; self.calls = calls }
        /// A computer that was away can be reached again.
        let (gate, back) = AsyncStream.makeStream(of: Void.self)
        private var backs: Int
        let letGo = Watched("")
        @MainActor func lets(_ contract: Int, _ question: ComputerId) async throws { letGo.change { $0 = question } }
        @MainActor func changed() async throws { backs -= 1; if backs >= 0 { return }; for await _ in gate { return }; try Task.checkCancellation() }
        /// What comes over the live line. Without it that ends at once.
        var news: AsyncStream<ComputerLive>?
        @MainActor func live(_ contract: Int, after: Int, heard: @escaping @MainActor (ComputerLive) async throws -> Void) async throws { if let news { for await n in news { try await heard(n) } } }
        /// It says that this phone is out. The line is over then, and waits for nothing.
        var out = false, refused = 0
        var onCut: () async -> Void = {}
        @MainActor func hello() async throws -> ComputerHello? { if out { refused += 1; back.finish(); throw ComputerRevoked() }; return hello }
        @MainActor func state(_ contract: Int) async throws -> ComputerState? { looks += 1; guard let s = states[min(looks, states.count) - 1] else { throw URLError(.cannotConnectToHost) }; return s }
        @MainActor func call(_ contract: Int, _ call: ComputerCall, id: String) async throws -> ComputerCallResult? { asked.append(call); return calls(call) }
        @MainActor func question(_ contract: Int, _ id: ComputerId, _ body: String?, from: Int, for use: AskFor, take: @escaping @MainActor (Data) async throws -> Void) async throws -> Bool? {
            let r = try #require(sent.count < replies.count ? replies[sent.count] : nil)
            ids.insert(id); uses.insert(use)
            if let body { let j = JSON.parse(body); #expect(j?["ask"]?.text == "hello"); sent.append(j?["model"]?.text ?? "") } else { sent.append("from \(from)") }
            if let text = r["text"]?.text { try await take(Data(text.utf8)) }
            if r["cut"] != nil { await onCut(); throw URLError(.networkConnectionLost) }
            if let status = r["status"]?.count { throw ComputerServiceFault(status: status, body: r["fault"]?.text ?? "") }
            if let why = r["why"]?.text { throw ComputerRefused(refusal: try #require(Refusal.read(#"{"error":{"type":"caboose","code":"\#(why)"}}"#))) }
            return true
        }
    }
    private nonisolated final class Drawer: Sendable {
        let keys = Mutex<[String: String]>([:])
        var box: ComputerKeys {
            ComputerKeys(save: { key, id in self.keys.withLock { $0[id] = key } }, look: { id in self.keys.withLock { $0[id] }.map { .text($0) } ?? .gone },
                         all: { self.keys.withLock { Array($0.keys) } }, remove: { id in self.keys.withLock { $0[id] = nil } })
        }
    }
    private func line(_ states: [ComputerState?], _ replies: [JSON] = [], backs: Int = 0, calls: @escaping (ComputerCall) -> ComputerCallResult = { _ in .done }) throws -> Scripted {
        let hello = laid(try vector("standing")["hello"], .obj(("computer", .string("c-1")), ("contract", .obj(("oldest", .int(1)), ("newest", .int(3))))))
        return Scripted(try #require(ContractReading.read(ComputerHello.self, hello.encoded)), states, replies, backs: backs, calls: calls)
    }
    private func desk(_ line: Scripted, hasKey: (() async -> KeptPickKey?)? = nil, says: (() -> PhoneSays)? = nil) throws -> ComputerDesk {
        let store = ComputerStore(home.appending(path: UUID().uuidString), keys: Drawer().box)
        try store.connected("c-1", store.meets("c-1", key: "key-1", typed: false), line.hello, now: Self.now)
        return ComputerDesk(store, "c-1", line: { _, _ in line }, kept: .milliseconds(100), hasKey: hasKey, says: says, now: { Self.now })
    }

    @Test func aQuestionGoesOnlyToWhoWasShownAndKeepsItsId() async throws {
        let cases = try #require(vector("answers")["asks"]?.items)
        #expect(cases.count == 24)
        for c in cases {
            let name = Comment(rawValue: c["name"]?.text ?? ""), line = try line((c["states"]?.items ?? []).map { $0 == .null ? nil : try state($0) }, c["replies"]?.items ?? [], backs: c["back"]?.count ?? 0), desk = try desk(line), got = Watched("")
            for s in words(c["shown"]) { await desk.sees(s) }
            let end = await desk.ask("q-1", question) { d in got.change { $0 += String(decoding: d, as: UTF8.self) } }
            #expect(line.sent == words(c["sent"]), name); #expect(line.ids.isSubset(of: ["q-1"]), name); #expect(got.value == c["got"]?.text ?? "", name)
            let said = switch end { case .whole: "whole"; case .nobody: "nobody"; case .notSeen(let by): "notSeen \(by.service.service)"; case .not: "not"; case .fault(let status, let body): "fault \(status) \(body)" }
            #expect(said == c["end"]?.text, name)
            if end == .whole { let it = try await line.letGo.first { !$0.isEmpty }; #expect(it == "q-1", name) }
            guard case .not(let why, let refusal, let had, _) = end else { #expect(c["had"] == nil, name); continue }
            let says = ComputerPageWords.notAnswered(why, refusal, had: had, "Home computer", now: Self.now)
            #expect(had == c["had"]?.flag, name); #expect(Array([says.title, says.rest].prefix(words(c["says"]).count)) == words(c["says"]), name)
        }
    }

    private func fernwood() throws -> ComputerState { try state(who()[1]["state"]) }
    private func birch() throws -> ComputerState { try state(who()[13]["state"]) }
    private let abc = JSON.obj(("text", .string("abc")))
    private func by(_ end: Asked) -> String? { if case .notSeen(let by) = end { by.service.service } else { nil } }
    private func by(_ desk: ComputerDesk) -> String? { if case .notSeen(let by)? = desk.view.computer.map(WhoAnswers.of) { by.service.service } else { nil } }

    @Test func goingOnSendsItThere() async throws {
        let line = try line([fernwood()], [abc]), desk = try desk(line)
        #expect(by(await desk.ask("q-1", question) { _ in Issue.record("an answer to nothing") }) == "4")
        await desk.sees("4"); #expect(await desk.ask("q-1", question) { _ in } == .whole); #expect(line.sent == ["service/4"])
    }

    @Test(.timeLimit(.minutes(1))) func workInTheBackgroundWaitsUntilTheNameWasSeen() async throws {
        let line = try line([fernwood()], [abc]), desk = try desk(line), over = Watched(false)
        await desk.refresh()
        let work = Task { let end = await desk.ask("q-1", question, for: .task) { _ in }; over.change { $0 = true }; return end }
        for _ in 0..<50 { await Task.yield() }
        #expect(!over.value); #expect(line.sent == [])
        await desk.sees("4"); #expect(await work.value == .whole); #expect(line.sent == ["service/4"])
    }

    /// The app was started again, and the computer is off until later.
    @Test(.timeLimit(.minutes(1))) func workInTheBackgroundWaitsForAComputerThatIsAway() async throws {
        let line = try line([nil, state(vector("answers")["asks"]?.items?[6]["states"]?.items?[0])], [abc]), desk = try desk(line), over = Watched(false)
        let work = Task { let end = await desk.ask("q-1", question, for: .task) { _ in }; over.change { $0 = true }; return end }
        while desk.view.reach != .notHere { await Task.yield() }
        for _ in 0..<50 { await Task.yield() }
        #expect(!over.value && line.sent == [])
        line.back.yield(); #expect(await work.value == .whole); #expect(line.sent == ["computer"]); #expect(line.uses == [.task], "nobody is kept waiting by it")
    }

    /// Nothing brings that back, so the work ends and says it.
    @Test(.timeLimit(.minutes(1)), arguments: [(AskFor.question, false), (.task, false), (.task, true)]) func aPhoneThatIsOutIsToldSoAndDoesNotAskOn(_ use: AskFor, _ later: Bool) async throws {
        let line = try line([nil]), desk = try desk(line)
        line.out = !later
        let work = Task { await desk.ask("q-1", question, for: use) { _ in Issue.record("an answer to nothing") } }
        if later { while desk.view.reach != .notHere { await Task.yield() }; line.out = true; line.back.yield() }
        // Where it asks on, only this ends it, and the answer is another one.
        let late = Task { try await Task.sleep(for: .seconds(5)); work.cancel(); line.out = false }
        #expect(await work.value == .not(.removed)); late.cancel(); #expect(line.sent == [])
    }

    /// The page hears it while an answer is on its way, and the line that broke is not waited for any more.
    @Test(.timeLimit(.minutes(1))) func anAnswerToAPhoneThatIsOutEnds() async throws {
        let line = try line([state(vector("answers")["asks"]?.items?[6]["states"]?.items?[0])], [.obj(("text", .string("ab")), ("cut", .bool(true)))]), desk = try desk(line), got = Watched("")
        line.onCut = { line.out = true; await desk.refresh() }
        let work = Task { await desk.ask("q-1", question) { d in got.change { $0 += String(decoding: d, as: UTF8.self) } } }
        let late = Task { try await Task.sleep(for: .seconds(5)); work.cancel(); line.out = false }
        #expect(await work.value == .not(.removed, had: true)); late.cancel(); #expect(got.value == "ab"); #expect(line.sent == ["computer"]); #expect(line.refused == 1, "nobody asks on")
    }

    /// Nobody has to say yes for it, and its line is there once.
    @Test func aServiceAtHomeAnswersAtOnce() async throws {
        let home = try #require(vector("answers")["asks"]?.items?.first { $0["name"]?.text == "one at home gets it at once" }?["states"]?.items?[0])
        let line = try line([state(home)], [abc]), desk = try desk(line)
        #expect(await desk.ask("q-1", question, for: .task) { _ in } == .whole, "not even for work that nobody looks at"); #expect(line.sent == ["service/4"])
        func quietly() -> String? { if case .known(_, let q)? = desk.view.computer.map(WhoAnswers.of) { q?.service.service } else { "nobody" } }
        #expect(quietly() == "4"); await desk.told("4"); #expect(quietly() == nil); #expect(desk.view.computer?.services == [])
    }

    @Test func notThisOneBringsTheNextNameAndCanBeTakenBack() async throws {
        let line = try line([fernwood(), birch(), fernwood()]), desk = try desk(line)
        #expect(by(await desk.ask("q-1", question) { _ in }) == "4")
        #expect(await desk.use("4", yes: false) == .done); #expect(line.asked == [.useService(.init(service: "4", yes: false))])
        #expect(by(await desk.ask("q-1", question) { _ in }) == "5"); #expect(desk.view.refused.map(\.service) == ["4"])
        #expect(await desk.use("4", yes: true) == .done); #expect(desk.view.refused == [])
        #expect(desk.view.computer.map(WhoAnswers.of) == .known(model: "service/4"), "who takes it back has read its name"); #expect(line.sent == [])
    }

    /// It was removed at the computer in the meantime, so the state is taken anew. Any other refusal leaves all as it is.
    @Test func aServiceThatIsGoneIsAsGoodAsRefused() async throws {
        func says(_ why: ComputerWhy) throws -> ComputerDesk { try desk(line([fernwood(), birch()]) { _ in .fault(.init(why: why, seconds: nil, until: nil)) }) }
        let gone = try says(.changed); await gone.refresh(); #expect(await gone.use("4", yes: false) == .done); #expect(by(gone) == "5")
        let busy = try says(.busy); await busy.refresh(); #expect(await busy.use("4", yes: false) == .later(seconds: nil)); #expect(by(busy) == "4")
    }

    @Test func allMyFilesWorksOnceItIsSwitchedOnThere() async throws {
        let on = try #require(JSON.parse(#"{"can":["folders","fetch"],"you":{"may":{"type":"ownThings","content":{"fetch":true}}}}"#)), off = try #require(JSON.parse(#"{"can":["folders","fetch"]}"#))
        let may = Watched(false), found = ComputerFound(list: "l-1", files: [.init(file: "l-1-0", name: "Plan.txt", place: ["Documents"], bytes: 6, changed: Int64(Self.now))], notAll: .time)
        let line = try line([state(off), state(on)]) { call in
            switch call {
            case .introduce: .done
            case .find: may.value ? .found(found) : .fault(.init(why: .notAllowed, seconds: nil, until: nil))
            default: .fault(.init(why: .expired, seconds: nil, until: nil))
            }
        }
        let desk = try desk(line)
        #expect(desk.view.allFiles == nil); await desk.refresh(); #expect(desk.view.allFiles == false)
        #expect(await desk.find("plan", pickKey: "key") == .notSwitchedOn)
        may.change { $0 = true }; await desk.refresh(); #expect(desk.view.allFiles == true)
        #expect(await desk.find(" the  plan ", pickKey: "key") == .found(found))
        #expect(line.asked.suffix(2) == [.introduce(.init(contract: ContractRules.speaks, pickKey: "key", uses: ComputerCan.uses)), .find(.init(words: ["the", "plan"]))])
        #expect(await desk.take("l-1", "l-1-0", proof: "proof") == .tooOld); #expect(line.asked.last == .take(.init(list: "l-1", file: "l-1-0", proof: "proof")))
    }

    /// The list was let go of, or brought all that it may, or the file is another one or gone since then. The person has tapped a file, and hears nothing of that.
    @Test(arguments: [ComputerWhy.expired, .tooMany, .changed], [true, false]) func aListThatIsOverIsSearchedAgainQuietly(_ over: ComputerWhy, _ there: Bool) async throws {
        func found(_ list: String, _ places: String...) -> ComputerFound { .init(list: list, files: places.enumerated().map { .init(file: "\(list)-\($0)", name: "Plan.txt", place: [$1], bytes: 6, changed: Int64(Self.now)) }, notAll: nil) }
        let again = there ? found("l-2", "House", "Documents") : found("l-2", "House"), parcel = ComputerParcel(parcel: "p-1", name: "Plan.txt", bytes: 6, sha256: "00", until: Int64(Self.now)), old = found("l-1", "Documents")
        let on = try #require(JSON.parse(#"{"can":["folders","fetch"],"you":{"may":{"type":"ownThings","content":{"fetch":true}}}}"#))
        let line = try line([state(on)]) { call in
            switch call {
            case .find: .found(again)
            case .take(let t): t.list == "l-1" ? .fault(.init(why: over, seconds: nil, until: nil)) : .parcel(parcel)
            default: .done
            }
        }
        let desk = try desk(line); await desk.refresh()
        var signed: [String] = []
        let pick = ComputerDesk.Pick(desk, words: "the plan", list: old.list, old.files[0], key: { "key" }) { signed.append($0); return "proof \(signed.count)" }
        #expect(await pick.take() == (there ? .ready(parcel) : .notThere)); #expect(desk.missing == (there ? 0 : 1))
        #expect(line.asked.filter { if case .find = $0 { true } else { false } }.count == 1)
        if there { #expect(signed == [ContractRules.pickText(computer: "c-1", list: "l-1", file: "l-1-0"), ContractRules.pickText(computer: "c-1", list: "l-2", file: "l-2-1")].compactMap { $0 }) }
    }

    private func may() throws -> ComputerState { try state(JSON.parse(#"{"can":["folders","fetch"],"you":{"may":{"type":"ownThings","content":{"fetch":true}}}}"#)) }
    private let parcel = ComputerParcel(parcel: "p-1", name: "Plan.txt", bytes: 6, sha256: "00", until: Int64(ComputerQuestionTests.now))

    /// The computer has the key of before a new code. The search that brings the new one is quiet as well.
    @Test(arguments: ["not proved", "dead here", "the person said no"]) func aKeyThatIsOverIsReplacedQuietly(_ how: String) async throws {
        var known: String?, mine = "old", lists = 0
        let line = try line([may()]) { call in
            switch call {
            case .introduce(let i): known = i.pickKey; return .done
            case .find: lists += 1; return .found(.init(list: "l-\(lists)", files: [.init(file: "f-\(lists)", name: "Plan.txt", place: ["Documents"], bytes: 6, changed: Int64(Self.now))], notAll: nil))
            case .take(let t): return t.proof == "by \(known ?? "")" ? .parcel(self.parcel) : .fault(.init(why: .pickNotProved, seconds: nil, until: nil))
            default: return .done
            }
        }
        let desk = try desk(line); await desk.refresh()
        guard case .found(let old) = await desk.find("the plan", pickKey: mine) else { Issue.record("nothing was found"); return }
        var dead = how == "dead here"
        if how == "not proved" { mine = "new" }
        let pick = ComputerDesk.Pick(desk, words: "the plan", list: old.list, old.files[0], key: { if dead { dead = false; mine = "new" }; return mine }) { _ in dead || how == "the person said no" ? nil : "by \(mine)" }
        let no = how == "the person said no"
        #expect(await pick.take() == (no ? .notConfirmed : .ready(parcel))); #expect(lists == (no ? 1 : 2))
    }

    @Observable final class Phone { var says = PhoneSays(lacks: nil, ownVoice: true, language: "de-AT") }
    /// The computer gets ready what this phone has no service for, so it hears of it with each greeting that is new to it, and once after each change.
    @Test(.timeLimit(.minutes(1))) func theComputerHearsWhatThisPhoneLacks() async throws {
        let told = Watched([ComputerIntroduce]()), phone = Phone()
        var breaks = false
        let line = try line([may()]) { call in
            switch call {
            case .introduce(let i): told.change { $0.append(i) }; return breaks ? .fault(.init(why: .busy, seconds: nil, until: nil)) : .done
            case .find: return .found(.init(list: "l-1", files: [], notAll: nil))
            default: return .done
            }
        }
        func heard(_ n: Int) async throws -> ComputerIntroduce { try #require(await told.first { $0.count >= n }.last) }
        func says(_ i: ComputerIntroduce) -> PhoneSays { PhoneSays(lacks: i.lacks, ownVoice: i.ownVoice, language: i.language) }
        let all = PhoneSays(lacks: PhoneLacks.all, ownVoice: true, language: "de-AT"), desk = try desk(line, hasKey: { .init(key: "mine") }, says: { phone.says })
        for _ in 0..<50 { await Task.yield() }
        #expect(line.asked.isEmpty, "nothing before it was reached")
        await desk.refresh(); #expect(says(try await heard(1)).lacks == nil, "the list has not loaded, so the field is left out")
        phone.says = all; let second = try await heard(2)
        #expect(says(second) == all); #expect(second.pickKey == "mine", "the key goes along"); #expect(second.uses.map(Set.init) == Set(ComputerCan.uses))
        await desk.refresh(); await desk.refresh(); phone.says = all
        _ = await desk.find("plan", pickKey: "new"); #expect(says(try await heard(3)) == all, "a search keeps the list")
        var less = all; less.lacks?.removeFirst(); breaks = true
        phone.says = less; #expect(says(try await heard(4)) == less, "a service was added")
        // It was lost, so the next greeting brings it.
        breaks = false; await desk.refresh(); #expect(says(try await heard(5)) == less)
        await desk.refresh(); await desk.refresh(); _ = await desk.find("plan", pickKey: "new")
        #expect(says(try await heard(6)) == less); #expect(told.value.count == 6, "nothing twice")
    }

    /// What the person changes in the app reaches the computer by itself.
    @Test(.timeLimit(.minutes(1))) func aChangeInTheAppIsToldByItself() async throws {
        let told = Watched([ComputerIntroduce]()), url = "https://home.example"
        let app = AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        let line = try line([may()]) { call in if case .introduce(let i) = call { told.change { $0.append(i) } }; return .done }
        let desk = try desk(line, hasKey: { .init(key: "mine") }, says: { app.says([]) })
        await desk.refresh(); #expect(try await told.first { $0.last?.lacks != nil }.last?.lacks == PhoneLacks.all)
        app.settings.servers = [ModelServer(id: "a", url: url)]; app.settings = app.settings.choosing(.chat, "m", on: "a")
        app.states.set(url, list: ModelList(models: [ServerModel(id: "m", vision: true)], roundhouse: false, url: url))
        _ = try await told.first { $0.last?.lacks == ["hearing", "speaking", "decisions", "search"] }
        app.settings.language = "fr"; _ = try await told.first { $0.last?.language == "fr" }
    }

    /// The pages of the computer offer only what this app can use. Each such call replaces the key as well, so one without it would end a search.
    @Test(.timeLimit(.minutes(1))) func theComputerHearsOnceWhatTheAppCanUse() async throws {
        let told = Watched([ComputerIntroduce]()), looked = Watched(0)
        var known: String? = "of before", away = 1, kept: KeptPickKey?
        let line = try line([may()]) { call in
            switch call {
            case .introduce(let i):
                told.change { $0.append(i) }
                away -= 1
                if away >= 0 { return .fault(.init(why: .busy, seconds: nil, until: nil)) }
                known = i.pickKey
                return .done
            case .find: return .found(.init(list: "l-1", files: [], notAll: nil))
            default: return .done
            }
        }
        let desk = try desk(line, hasKey: { looked.change { $0 += 1 }; return kept })
        await desk.refresh(); _ = try await looked.first { $0 == 1 }
        kept = .init(key: "mine")
        let all = ["chat", "services", "folders", "fetch", "jobs", "sort", "sortInside", "lookInto", "websites", "actOnWebsites", "signIns", "showBrowsers"]
        await desk.refresh(); #expect(try await told.first { $0.count == 1 }.first?.pickKey == "mine", "a key that cannot be read now is not replaced by none")
        await desk.refresh(); let said = try await told.first { $0.count == 2 }
        #expect(said.last?.pickKey == "mine"); #expect(said.last?.uses.map(Set.init) == Set(all))
        _ = await desk.find("plan", pickKey: "new")
        await desk.refresh(); await desk.refresh(); _ = await desk.find("plan", pickKey: "new")
        #expect(known == "new"); #expect(told.value.count == 4, "once, and with each search"); #expect(told.value.last?.uses.map(Set.init) == Set(all))
    }

    /// Two of one name in one place, such as on two disks. Size and time tell them apart, and where they do not, they are the same to the person too.
    @Test(arguments: [([9, 6], "n-1"), ([6, 6], "n-0"), ([8, 9], nil)] as [([Int64], String?)]) func twoOfOneNameInOnePlaceAreToldApart(_ sizes: [Int64], _ taken: String?) async throws {
        let line = try line([may()]) { call in
            switch call {
            case .find: .found(.init(list: "l-2", files: sizes.enumerated().map { .init(file: "n-\($0)", name: "Plan.txt", place: ["Documents"], bytes: $1, changed: Int64(Self.now)) }, notAll: nil))
            case .take(let t): t.list == "l-2" ? .parcel(self.parcel) : .fault(.init(why: .expired, seconds: nil, until: nil))
            default: .done
            }
        }
        let desk = try desk(line); await desk.refresh()
        let said = await ComputerDesk.Pick(desk, words: "the plan", list: "l-1", .init(file: "l-1-0", name: "Plan.txt", place: ["Documents"], bytes: 6, changed: Int64(Self.now)), key: { "key" }) { _ in "proof" }.take()
        #expect(said == (taken == nil ? .tooOld : .ready(parcel)))
        #expect(line.asked.compactMap { if case .take(let t) = $0, t.list == "l-2" { t.file } else { nil } } == [taken].compactMap { $0 })
    }

    /// iOS lets go of what the person opened, and says nothing of it. What is kept asks nobody, so the same tap asks, and once.
    @Test func whatTheSystemLetsGoOfIsAskedForOnTheSameTap() async {
        let asked = Mutex(0), gone = Mutex(false), yes = Mutex(true), unlock = PickUnlock<Int> { 1_000 }
        func sign() async -> String? {
            await unlock.sign(new: { 0 }) { _, quiet in
                if quiet { return gone.withLock { $0 } ? nil : "quietly" }
                asked.withLock { $0 += 1 }; return yes.withLock { $0 } ? "asked" : nil
            }
        }
        #expect(await sign() == "asked"); #expect(await sign() == "quietly")
        gone.withLock { $0 = true }; #expect(await sign() == "asked"); #expect(asked.withLock { $0 } == 2)
        yes.withLock { $0 = false }; #expect(await sign() == nil); #expect(asked.withLock { $0 } == 3, "a no is not asked again")
    }

    @Test func oneUnlockHoldsForFiveMinutes() async {
        let now = Mutex<Int64>(1_000), asked = Mutex(0), yes = Mutex(true), unlock = PickUnlock<Int> { now.withLock { $0 } }
        // What the person opened has a number, and it signs without asking again.
        func sign() async -> String? { await unlock.sign(new: { asked.withLock { $0 += 1; return $0 } }) { n, _ in yes.withLock { $0 } ? "signed \(n)" : nil } }
        #expect(await sign() == "signed 1"); now.withLock { $0 += pickHolds - 1 }; #expect(await sign() == "signed 1")
        now.withLock { $0 += 1 }; #expect(await sign() == "signed 2", "it does not go on by being used")
        yes.withLock { $0 = false }; #expect(await sign() == nil); yes.withLock { $0 = true }; #expect(await sign() == "signed 4", "a no holds for nothing")
    }

    /// The computer takes each signature once, so the same file again needs other bytes.
    @Test func noSignatureComesTwice() async throws {
        let hand = PretendComputers(""), reads = ComputerPageWords.noLock
        var all: [String?] = []
        for _ in 0..<20 { all.append(await hand.sign("the same", PretendComputers.first, reads)) }
        // The chip of the phone, without the hand, which no test has.
        if SecureEnclave.isAvailable { let key = try SecureEnclave.P256.Signing.PrivateKey(); for _ in 0..<20 { all.append(try key.signature(for: Data("the same".utf8)).derRepresentation.base64EncodedString()) } }
        #expect(!all.contains(nil) && Set(all).count == all.count)
    }

    private func can(_ words: String...) throws -> ComputerState { try state(.obj(("can", .array(words.map { .string($0) })))) }
    private func asked(_ line: Scripted) -> Int { line.asked.count { $0 == .showWebsites } }

    /// The list of the websites comes by asking alone, once after each greeting and once after each news of a change.
    @Test(.timeLimit(.minutes(1))) func theWebsitesAreAskedForWhenTheyChange() async throws {
        let on = try can("websites", "signIns"), there = Watched([ComputerSignIn(host: "library.example", signedIn: Int64(Self.now - 5))]), (news, tell) = AsyncStream.makeStream(of: ComputerLive.self)
        let line = try line([on]) { $0 == .showWebsites ? .websites(.init(sites: there.value)) : .done }, desk = try desk(line)
        line.news = news
        #expect(desk.view.sites == nil, "not known is not the same as none")
        let page = Task { await desk.watch() }
        tell.yield(.state(on)); #expect(await desk.until { desk.view.sites == there.value })
        tell.yield(.state(on)); there.change { $0 = [ComputerSignIn(host: "library.example", signedIn: Int64(Self.now - 5), asksAgain: Int64(Self.now))] }
        tell.yield(.news(.init(n: 9, at: Int64(Self.now), news: .websitesChanged)))
        #expect(await desk.until { desk.view.sites?.first?.asksAgain == Int64(Self.now) })
        there.change { $0 = [] }; #expect(await desk.askSites() == .done); #expect(desk.view.sites == [], "none is said too")
        #expect(asked(line) == 3, "a state brings no new question"); page.cancel(); tell.finish()
    }

    @Test func aComputerThatCannotSayItIsNotAsked() async throws {
        let line = try line([can("websites")]), desk = try desk(line)
        await desk.refresh(); await desk.refresh(); for _ in 0..<50 { await Task.yield() }
        #expect(desk.view.sites == nil && asked(line) == 0)
    }

    /// What is known stays when no answer comes, and the page hears why.
    @Test func withoutAnAnswerTheListOfBeforeStays() async throws {
        let there = [ComputerSignIn(host: "library.example", signedIn: Int64(Self.now))], line = try line([can("signIns")]) { $0 == .showWebsites ? .websites(.init(sites: there)) : .done }, desk = try desk(line)
        await desk.refresh(); #expect(await desk.askSites() == .done)
        line.out = true; #expect(await desk.askSites() == .removed); #expect(desk.view.sites == there)
    }
}
