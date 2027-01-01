import Foundation
import Synchronization
import Testing
@testable import Caboose

private final class Here {}

/// Jobs at the computer: their card, the words of a model, the tools of a chat, and one from its start to its end. The Android app reads the same cases.
@MainActor final class ComputerJobsTests {
    private let home = URL.temporaryDirectory.appending(path: "jobs-\(UUID().uuidString)")
    deinit { try? FileManager.default.removeItem(at: home) }

    private func vector(_ name: String) throws -> JSON {
        let at = try #require(Bundle(for: Here.self).url(forResource: name, withExtension: "json", subdirectory: "computer"))
        return try #require(JSON.parse(String(contentsOf: at, encoding: .utf8)))
    }
    private func cases(_ key: String, _ count: Int) throws -> [JSON] {
        let all = try #require(vector("jobs")[key]?.items)
        #expect(all.count == count, "\(key)")
        return all
    }
    private func words(_ j: JSON?) -> [String] { j?.items?.compactMap(\.text) ?? [] }
    private func name(_ c: JSON) -> Comment { Comment(rawValue: c["name"]?.text ?? "") }
    private let now = 1_000_000

    @Test func theCardSaysHowItStandsAndOffersOnlyWhatWorks() throws {
        #expect(try vector("jobs")["now"]?.count == now)
        for c in try cases("faces", 52) {
            let note = try #require(JobNote.of(c["note"]?.encoded ?? ""), name(c))
            #expect(JobNote.of(note.encode()) == note, name(c))
            let work = try c["work"].map { try #require(ContractReading.read(ComputerWork.self, $0.encoded), name(c)) }
            let face = JobFace.of(note, work, here: c["here"]?.flag ?? true, paired: c["paired"]?.flag ?? true, now: now, loaded: c["loaded"]?.flag ?? false)
            #expect(face.title == c["title"]?.text, name(c)); #expect(face.tone.rawValue == c["tone"]?.text, name(c)); #expect(face.lines == words(c["lines"]), name(c))
            #expect(face.taps.map(\.rawValue) == words(c["taps"]), name(c)); #expect(face.rows == words(c["rows"]), name(c))
        }
    }

    @Test func theWordsOfAModelBecomeAJobOrSayWhatIsMissing() async throws {
        let given = try #require(vector("jobs")["folders"]?.fields), folders = given.map { SharedFolder(id: $0.key, name: $0.value["name"]?.text ?? "", files: 1) }
        func list(_ at: ComputerPick) -> [ComputerItem]? {
            given.first { $0.key == at.folder }?.value["files"]?.items?.map { .init(name: $0.items?[0].text ?? "", path: $0.items?[0].text ?? "", files: $0.items?[1].count.map { .init($0) }, bytes: 1, changed: 1) }
        }
        for c in try cases("args", 32) {
            let a = try #require(c["args"].flatMap { Arguments(json: $0) })
            let read: JobArgs.Read = switch c["tool"]?.text { case "job": await JobArgs.job(a, folders) { list($0) }; case "sort": JobArgs.sort(a, folders, inside: c["inside"]?.flag ?? false, at: "Work PC", made: c["old"]?.items.map { .init(old: pick($0[0]), new: pick($0[1])) }); default: JobArgs.step(a) }
            let want: JobArgs.Read = if let not = c["not"]?.text { .not(not, said: c["said"]?.text ?? "") } else if let n = c["secret"]?.count { .secret(n) } else if let s = c["step"] { try .step(s["number"]?.count ?? -1, #require(ContractReading.read(ComputerStep.self, s["step"]?.encoded ?? ""))) }
                else { try .what(#require(ContractReading.read(ComputerWhat.self, c["what"]?.encoded ?? "")), folder: c["folder"]?.text ?? "") }
            #expect(read == want, name(c))
        }
        for w in try cases("websites", 4) { let r = JobArgs.website(w.items?[0].text ?? ""); #expect(r.website == w.items?[1].text && r.page == w.items?[2].text) }
        for w in try cases("yes", 3) { #expect(try JobWords.yes(card(#require(ComputerDeed(rawValue: w.items?[0].text ?? "")))) == w.items?[1].text) }
    }

    private func pick(_ p: JSON) -> ComputerPick { ComputerPick(folder: p.items?[0].text ?? "", path: p.items?[1].text ?? "") }

    /// After a job "that folder" can be two, and the card offers the other. Never when the person named one, and never a third.
    @Test func theCardOffersTheOtherFolderOfTheJob() throws {
        let folders = try #require(vector("jobs")["folders"]?.fields).map { SharedFolder(id: $0.key, name: $0.value["name"]?.text ?? "", files: 1) }
        for c in try cases("others", 10) {
            let files = (c["files"]?.items ?? []).compactMap(\.text).map { ComputerItem(name: $0, path: $0, files: nil, bytes: 1, changed: 1) }
            var note = JobNote(computer: "c-1", work: "w-1", what: .job(.init(job: .unzip, from: (c["from"]?.items ?? []).map(pick))))
            note.last = ComputerWork(work: "w-1", kind: .job, place: "", started: 1, doing: nil, state: .ended(.init(files: files, count: files.count, parcels: [])), tried: nil)
            let at = try pick(#require(c["sorts"])), said = c["said"]?.text ?? "", want = c["other"]?.items?.map(\.text)
            let sort = JobArgs.Read.what(.sort(.init(folder: at.folder, inside: at.path.isEmpty ? nil : at.path, by: .month)), folder: "")
            let other = JobArgs.other(sort, JobArgs.made([note]), said: said, folders)
            #expect(other?.what == want.map { .sort(.init(folder: $0[0] ?? "", inside: $0[1], by: .month)) }, name(c))
            #expect(other?.folder == want?[2] && other.map(JobArgs.instead) == want?[3], name(c))
            // Something else came after the job, so "that folder" is not one of its.
            #expect(JobArgs.other(sort, JobArgs.made([note, JobNote(computer: "c-1", work: "w-2", what: .sort(.init(folder: "f-1", by: .month)))]), said: said, folders) == nil, name(c))
        }
    }

    /// The own folder has the name that a person knows, with what is in it, and no word of the contract gets out.
    @Test func theLookNamesTheNewFilesAndWhereTheyLie() throws {
        for c in try cases("looks", 5) {
            let folders = (c["folders"]?.items ?? []).map { f in SharedFolder(id: f.items?[0].text ?? "", name: f.items?[0].text ?? "", files: f.items?[1].count ?? 0, away: f.items?[2].flag == true ? .init(since: nil) : nil) }
            let own = try #require(ContractReading.read(ComputerOwnFolder.self, c["own"]?.encoded ?? ""), name(c))
            let inOwn = try c["inOwn"].map { try #require(ContractReading.read([ComputerItem].self, $0.encoded), name(c)) }
            #expect(JobTold.look("Work PC", here: c["here"]?.flag ?? true, folders, own, inOwn) == c["says"]?.text, name(c))
        }
        let folders = try #require(vector("jobs")["folders"]?.fields).map { SharedFolder(id: $0.key, name: $0.value["name"]?.text ?? "", files: 1) }
        for c in try cases("sources", 4) {
            let from = (c.items?[1].items ?? []).map { ComputerPick(folder: $0.items?[0].text ?? "", path: $0.items?[1].text ?? "") }, source = JobArgs.source(from, folders)
            #expect(source == c.items?[0].text)
            #expect(JobTold.made("w-1", source).contains(source.map { "the one they spoke of, \($0), and only then Caboose's folder" } ?? "the one they spoke of, and only then Caboose's folder"))
        }
        let twins = [SharedFolder(id: "f-1", name: "Photos", files: 1), SharedFolder(id: "f-2", name: "photos", files: 1)]
        #expect(["Photos/a.jpg", "photos/a.jpg", "photos"].map { JobArgs.pick($0, twins)?.folder } == ["f-1", "f-2", "f-2"])
        let best = ["Best", "a", "A"].map { ComputerItem(name: $0, path: $0, files: 1, bytes: 1, changed: 1) }
        #expect(["best", "a", "A", "other"].map { JobArgs.spelled($0, best) } == ["Best", "a", "A", "other"])
        for c in try cases("within", 6) {
            let places = (c.items?[1].items ?? []).map { p in
                (p.items?[0].text ?? "", (p.items?[1].items ?? []).map { ComputerItem(name: $0.text ?? "", path: $0.text ?? "", files: 1, bytes: 1, changed: 1) } + [ComputerItem(name: "a.jpg", path: "a.jpg", files: nil, bytes: 1, changed: 1)])
            }
            #expect(JobArgs.within(c.items?[0].text ?? "", places) == c.items?[2].text, name(c))
        }
        #expect(StepWords.say("computer_files", #"{"folder":"own/Smaller photos"}"#, done: true) == "Looked into Caboose's folder/Smaller photos on your computer")
    }

    /// Two folders of one name: the first is not taken without a word. One short question shows both, and the id of one is the answer.
    @Test func twoFoldersOfOneNameLeadToOneQuestion() async throws {
        for c in try cases("twice", 11) {
            let folders = (c["folders"]?.items ?? []).map { f in SharedFolder(id: f.items?[0].text ?? "", name: f.items?[1].text ?? "", files: f.items?[2].count ?? 0, away: f.items?[3].flag == true ? .init(since: nil) : nil) }
            var names: [ComputerId: [String]] = [:]
            for f in c["names"]?.fields ?? [] { names[f.key] = (f.value.items ?? []).compactMap(\.text) }
            if let alike = c["alike"]?.items?.compactMap(\.text) { #expect(JobArgs.alike(c["ref"]?.text ?? "", folders).map(\.id) == alike, name(c)) }
            let asked = JobArgs.twice(c["ref"]?.text ?? "", folders, names)
            if let says = c["says"]?.text { #expect(asked == .not(c["why"]?.text ?? "", said: says), name(c)) } else { #expect(asked == nil, name(c)) }
            if let looks = c["looks"]?.text { #expect(JobTold.look("Work PC", here: true, folders, nil, nil) == looks, name(c)) }
        }
        let folders = [SharedFolder(id: "f-1", name: "Photos", files: 120), SharedFolder(id: "f-2", name: "Photos", files: 8)]
        func call(_ json: String) throws -> Arguments { try #require(Arguments(json)) }
        guard case .not(let why, let said)? = JobArgs.twice("Photos", folders) else { Issue.record("It took one."); return }
        let smaller = try call(#"{"do":"smaller","files":["Photos/a.jpg"]}"#), put = try call(#"{"do":"put","folder":"Photos","work":"w-1"}"#), month = try call(#"{"folder":"Photos","by":"month"}"#)
        #expect(await JobArgs.job(smaller, folders, list: { _ in [] }) == .not(why, said: said), "a job")
        #expect(await JobArgs.job(put, folders, list: { _ in [] }) == .not(why, said: said), "a put")
        #expect(JobArgs.sort(month, folders, inside: true, at: "Work PC") == .not(why, said: said), "a sort")
        let second = try call(#"{"do":"smaller","files":["f-2/a.jpg"]}"#), first = try call(#"{"folder":"f-1","by":"month"}"#)
        guard case .what(.job(let job), _) = await JobArgs.job(second, folders, list: { _ in [] }) else { Issue.record("The id did not pick."); return }
        #expect(job.from == [ComputerPick(folder: "f-2", path: "a.jpg")], "the id of the second")
        guard case .what(.sort(let sort), _) = JobArgs.sort(first, folders, inside: true, at: "Work PC") else { Issue.record("The id did not pick."); return }
        #expect(sort.folder == "f-1", "the id of the first")
    }

    /// A person reads the name of a folder in the title of a step, never its id. Where nobody can name it, it is "a folder".
    @Test func theTitleOfAStepSaysTheNameOfAFolderAndNeverItsId() {
        let id = "f-3a9c1d5e7b2f4a6c8e0d1b3a5c7e9f20", unknown = "f-0123456789abcdef0123456789abcdef"
        JobArgs.remember([SharedFolder(id: id, name: "Holiday", files: 12)])
        #expect(StepWords.say("computer_files", #"{"folder":"\#(id)"}"#, done: true) == "Looked into Holiday on your computer")
        #expect(StepWords.say("computer_files", #"{"folder":"\#(id)/Lake"}"#, done: true) == "Looked into Holiday/Lake on your computer")
        #expect(StepWords.say("computer_sort", #"{"folder":"\#(id)","by":"month"}"#, done: true, acted: true) == "Sorted Holiday on your computer by month")
        #expect(StepWords.say("computer_job", #"{"do":"put","folder":"\#(id)","work":"w-1"}"#, done: true, acted: true) == "Put files into Holiday on your computer")
        #expect(StepWords.say("computer_files", #"{"folder":"\#(unknown)"}"#, done: true) == "Looked into a folder on your computer")
        #expect(StepWords.say("computer_files", #"{"folder":"f-two"}"#, done: true) == "Looked into f-two on your computer", "a name is a name")
    }

    /// A press that went out is no password that waits any more, also when its end is not known here. One that was said no to is.
    @Test func aPressThatWentOutForgetsThePassword() {
        let note = JobNote(computer: "c-1", work: "w-1", press: PressNote(label: "Sign in", website: "library.example", means: "Signs in"))
        func over(_ s: ComputerWorkState) -> JobRun.End { .over(note, ComputerWork(work: "w-1", kind: .act, place: "library.example", started: Int64(now), state: s)) }
        #expect(JobRun.wentOut(over(Self.ended)), "it ended")
        #expect(JobRun.wentOut(over(.failed(.init(why: .unclear)))), "nobody knows what came of it")
        #expect(JobRun.wentOut(.goesOn(note, here: true)), "it goes on")
        #expect(JobRun.wentOut(.waits(note, lost: false)), "it waits for a yes")
        #expect(JobRun.wentOut(.waits(note, lost: true)), "a yes got no answer")
        var unreachable = note; unreachable.refused = .unreachable
        var unclear = note; unclear.refused = .unclear
        #expect(!JobRun.wentOut(.refused(note)), "it never began")
        #expect(!JobRun.wentOut(.refused(unreachable)), "unreachable may not have begun")
        #expect(JobRun.wentOut(.refused(unclear)), "unclear refusal may have run")
        #expect(!JobRun.wentOut(over(.failed(.init(why: .notAllowed)))), "it was said no to")
    }

    /// A run that is stopped in the middle of a press never comes back to its line, so the mark of a typed password is forgotten before the press begins.
    @Test func aPasswordIsForgottenBeforeAPressBegins() async throws {
        let note = JobNote(computer: "c-1", work: "w-1", press: PressNote(label: "Sign in", website: "library.example", means: "Signs in"))
        final class Held: @unchecked Sendable { var seen: [Bool] = [] }
        let held = Held()
        let stopped = Task { try await JobRun.forgetting(true, hold: { held.seen.append($0) }) { try await Task.sleep(for: .seconds(60)); return .refused(note) } }
        while held.seen.isEmpty { await Task.yield() }
        stopped.cancel(); _ = try? await stopped.value
        #expect(held.seen == [false], "stopped in the middle")
        held.seen = []; _ = try await JobRun.forgetting(true, hold: { held.seen.append($0) }) { .refused(note) }; #expect(held.seen == [false, true], "it never began: back as it was")
        held.seen = []; _ = try await JobRun.forgetting(true, hold: { held.seen.append($0) }) { .waits(note, lost: false) }; #expect(held.seen == [false], "it waits for a yes")
        held.seen = []; _ = try await JobRun.forgetting(false, hold: { held.seen.append($0) }) { .refused(note) }; #expect(held.seen == [false, false], "nothing was typed, nothing comes back")
    }

    /// An older computer leaves out what it does not know, so nothing new goes out for a whole folder.
    @Test func aSortOfAWholeFolderGoesOutAsBefore() throws {
        func out(_ inside: String?) throws -> JSON? { try JSON.parse(String(decoding: JSONEncoder().encode(ComputerWhat.sort(.init(folder: "f-1", inside: inside, by: .month))), as: UTF8.self)) }
        #expect(try out(nil)?["content"]?["folder"]?.text == "f-1" && out(nil)?["content"]?.fields?.count == 2)
        #expect(try out("Best")?["content"]?["inside"]?.text == "Best")
        func asks(_ id: String, _ name: String, _ inside: String?, _ named: String = "") -> String {
            JobWords.question(.init(ok: "o-1", deed: .move, thing: "photos", place: .folder(.init(folder: id, name: name, inside: inside)), count: 3, folders: 2, items: [], until: 1), named: named).title
        }
        #expect(asks("f-1", "Holiday", nil) == "Move 3 files into 2 folders in Holiday?"); #expect(asks("f-1", "Holiday", "Best") == "Move 3 files into 2 folders in Best, inside Holiday?")
        #expect(asks("own", "own", "Smaller photos") == "Move 3 files into 2 folders in Smaller photos, inside Caboose's folder?")
        #expect(asks("f-1", "Best", "Best", "Best in Holiday") == "Move 3 files into 2 folders in Best, inside Holiday?", "a computer names the one that it sorts")
        #expect(asks("f-1", "Best", "Best", "best in Holiday") == "Move 3 files into 2 folders in Best, inside Holiday?", "other capitals")
        #expect(asks("f-1", "Best", "2026/Best") == "Move 3 files into 2 folders in 2026/Best?", "never a folder twice")
        #expect(JobWords.question(.init(ok: "o-1", deed: .move, thing: "photos", place: .folder(.init(folder: "f-1", name: "Best", inside: "Best")), count: 3, folders: 2, items: [], until: 1), named: "Best in Holiday").at == "In Best, inside Holiday")
        #expect(asks("own", "", nil) == "Move 3 files into 2 folders in Caboose's folder?", "the own one has no name")
    }

    /// A small model writes any word there. It counts only where there is something to choose.
    @Test func aWrongNameOfAComputerIsNoQuestionWhereOneIsMeant() throws {
        for c in try cases("which", 13) {
            let all = words(c["computers"])
            #expect(JobArgs.which(c["asked"]?.text ?? "", all, said: c["words"]?.text ?? "").map { all[$0] } == words(c["means"]), name(c))
        }
    }

    @Test func aWebsiteThatIsNotOpenYetSaysWhereItIsAdded() throws {
        for c in try cases("closed", 3) { #expect(try JobWords.why(#require(ComputerWhy(rawValue: c.items?[0].text ?? "")), "Work PC", website: true) == c.items?[1].text) }
    }

    @Test func aChatKeepsTheToolsOfItsFirstMessage() throws {
        for c in try cases("offers", 6) {
            let computers = (c["can"]?.items ?? []).enumerated().map { i, can in KnownComputer(id: "c-\(i)", pairing: "p-\(i + 1)", can: words(can)) }
            let (keep, tools) = ComputerTools.offered(computers, c["saved"]?.text)
            #expect(tools == words(c["tools"]), name(c))
            // What was kept gives the same again, also when the computer has learned something since.
            #expect(ComputerTools.offered(computers.map { var k = $0; k.can = ["folders", "jobs", "sort", "websites"]; return k }, keep).tools == tools, name(c))
        }
        #expect(ComputerTools.all.map(\.name) == ComputerTools.names)
    }

    /// The lists of the app know each of them, as they know the built-in ones.
    @Test func everyToolStandsInTheListsOfTheApp() throws {
        for t in ComputerTools.all {
            #expect(LinkFields.all[t.name] != nil || LinkFields.none.contains(t.name)); #expect(Kept.blanked.contains(t.name) && PartTools.closed.contains(t.name))
            #expect(ToolShort.of(t.name) != nil && StepWords.known(t.name) && Tools.named(t.name)?.label == t.label); #expect(ToolGroups.builtin.contains { $0.names.contains(t.name) })
        }
        #expect(StepWords.say("computer_job", #"{"do":"put","folder":"Holiday"}"#, done: true, acted: false) == "Asked to put files into Holiday on your computer")
        #expect(StepWords.say("computer_sort", #"{"folder":"Holiday","by":"month"}"#, done: true, acted: true) == "Sorted Holiday on your computer by month")
    }

    private func card(_ deed: ComputerDeed, _ ok: String = "o-1") -> ComputerOkCard { .init(ok: ok, deed: deed, thing: "photos", place: .folder(.init(folder: "f-1", name: "Holiday", inside: nil)), count: 3, folders: 2, items: [], until: Int64(now + 500)) }
    private let job = ComputerWhat.job(.init(job: .unzip, from: [.init(folder: "f-1", path: "a.zip")])), sort = ComputerWhat.sort(.init(folder: "f-1", by: .month))
    private nonisolated static let ended = ComputerWorkState.ended(.init(files: [], count: 1, parcels: [], bytesBefore: nil, moved: nil, folders: nil, undo: nil, leftBehind: nil, alreadyThere: nil))

    /// A computer that does what a real one does with one work at a time.
    @MainActor private final class Computer: ComputerLine, ComputerChanges {
        private let its: ComputerHello, base: ComputerState, ruleIsEnough: Bool, asksAgain: Int, card: (String) -> ComputerOkCard
        private(set) var asked: [ComputerCall] = []
        var works: [ComputerWork] = [], news = 0, away = false
        /// It does these, and the line breaks before its answer. `quiet`: nor does it tell of the end.
        var deaf: (ComputerCall) -> Bool = { _ in false }, quiet = false
        /// The news of an end come when nobody is on the line any more.
        var late = false
        var allowFault: ComputerWhy?
        private var shown: [ComputerWork] = []
        private var cards = 0, live: AsyncStream<ComputerLive>.Continuation?
        init(_ hello: ComputerHello, _ state: ComputerState, ruleIsEnough: Bool = true, asksAgain: Int = 0, card: @escaping (String) -> ComputerOkCard) { its = hello; base = state; self.ruleIsEnough = ruleIsEnough; self.asksAgain = asksAgain; self.card = card }
        @discardableResult private func set(_ work: String, _ s: ComputerWorkState) -> ComputerWork {
            let w = ComputerWork(work: work, kind: .job, place: "Holiday", started: 1_000_000, doing: nil, state: s, tried: nil)
            works = works.filter { $0.work != work } + [w]
            if case .needsOk = s { shown = works; live?.yield(.work(w)) } else if !quiet { live?.yield(.work(w)) }
            return w
        }
        func end(_ work: String) { set(work, ComputerJobsTests.ended); if quiet { return }; news += 1; if late { return }; live?.yield(.news(.init(n: .init(news), at: 1_000_000, news: .workEnded(.init(work: work))))) }
        private func ask(_ work: String) -> ComputerWork { cards += 1; return set(work, .needsOk(card("o-\(cards)"))) }
        private var now: ComputerState { let b = base; return .init(news: Int64(news), computer: b.computer, you: b.you, others: [], ai: b.ai, can: b.can, services: [], folders: b.folders, ownFolder: b.ownFolder, works: quiet ? shown : works, asks: []) }
        @MainActor func hello() async throws -> ComputerHello? { if away { throw URLError(.networkConnectionLost) }; return its }
        @MainActor func state(_ contract: Int) async throws -> ComputerState? { now }
        @MainActor func changed() async throws { try await Task.sleep(for: .seconds(600)) }
        @MainActor func live(_ contract: Int, after: Int, heard: @escaping @MainActor (ComputerLive) async throws -> Void) async throws {
            let (stream, tell) = AsyncStream.makeStream(of: ComputerLive.self); live = tell
            try await heard(.state(now))
            for await m in stream { try await heard(m) }
        }
        @MainActor func call(_ contract: Int, _ call: ComputerCall, id: String) async throws -> ComputerCallResult? {
            asked.append(call)
            let said = answer(call)
            if deaf(call) { throw URLError(.networkConnectionLost) }
            return said
        }
        private func answer(_ call: ComputerCall) -> ComputerCallResult? {
            func no(_ why: ComputerWhy) -> ComputerCallResult { .fault(.init(why: why, seconds: nil, until: nil)) }
            switch call {
            case .start(let s):
                if let there = works.first(where: { $0.work == s.work }) { return .work(there) }
                if works.count(where: WorkRules.isOver) >= 20 { return no(.endsNotSeen) }
                if case .sort = s.what { return .work(ask(s.work)) }
                return .work(set(s.work, .going))
            case .allow(let a):
                if a.yes, let why = allowFault { works = []; return no(why) }
                guard case .needsOk(let open)? = works.first(where: { $0.work == a.work })?.state, open.ok == a.ok else { return no(.changed) }
                if a.rule, !ruleIsEnough { return no(.notAllowed) }
                if !a.yes { set(a.work, .stopped(.init(there: false, done: [], count: 0, open: 3, leftBehind: nil, ending: nil))) } else if cards <= asksAgain { _ = ask(a.work) } else { end(a.work) }
                return .done
            case .showList: return .tried(.init(asked: 1, worked: 1, failed: 0, files: [], more: nil))
            case .seen: works = works.filter { !WorkRules.isOver($0) }; return .done
            default: return .done
            }
        }
        var allows: [[Bool]] { asked.compactMap { if case .allow(let a) = $0 { [a.yes, a.rule] } else { nil } } }
    }

    private func computer(ruleIsEnough: Bool = true, asksAgain: Int = 0) throws -> Computer {
        let all = try vector("standing")
        var hello = try #require(all["hello"]?.fields).filter { !["computer", "contract"].contains($0.key) }, state = try #require(all["state"]?.fields).filter { $0.key != "can" }
        hello += [.init("computer", .string("c-1")), .init("contract", .obj(("oldest", .int(1)), ("newest", .int(3))))]; state.append(.init("can", .array(["folders", "jobs", "sort"].map(JSON.string))))
        return Computer(try #require(ContractReading.read(ComputerHello.self, JSON.object(hello).encoded)), try #require(ContractReading.read(ComputerState.self, JSON.object(state).encoded)), ruleIsEnough: ruleIsEnough, asksAgain: asksAgain) { [self] in card(.move, $0) }
    }
    private nonisolated final class Drawer: Sendable {
        let keys = Mutex<[String: String]>([:])
        var box: ComputerKeys {
            ComputerKeys(save: { key, id in self.keys.withLock { $0[id] = key } }, look: { id in self.keys.withLock { $0[id] }.map { .text($0) } ?? .gone },
                         all: { self.keys.withLock { Array($0.keys) } }, remove: { id in self.keys.withLock { $0[id] = nil } })
        }
    }
    private var heard: [String] = []
    private let drawer = Drawer()
    /// Another `at` is another phone. The same is the app after a restart.
    private func desk(_ pc: Computer, _ at: String = "a") async throws -> (ComputerStore, ComputerDesk) {
        let store = ComputerStore(home.appending(path: at), keys: drawer.box)
        if try store.book["c-1"] == nil { let hello = try #require(await pc.hello()); try store.connected("c-1", store.meets("c-1", key: "key-1", typed: false), hello, now: now) }
        return (store, ComputerDesk(store, "c-1", line: { _, _ in pc }, ended: { [weak self] in self?.heard.append($1.work) }) { [now] in now })
    }
    private var note: JobNote?
    private func run(_ desk: ComputerDesk, auto: Bool = false, wait: Duration = JobRun.patience, changed: @escaping (JobNote) -> Void = { _ in }, ask: @escaping () -> Bool? = { Issue.record("Nobody is asked."); return nil }) -> JobRun {
        JobRun(desk: desk, auto: { auto }, post: { self.note = $0 }, change: { _, f in f(&self.note!); changed(self.note!) }, ask: { _, _ in ask() }, now: { [now] in now }, patience: wait)
    }
    private func over(_ end: JobRun.End) throws -> ComputerWork { if case .over(_, let w) = end { return w }; throw ToolFault("It is not over.") }
    private func soon(_ so: () throws -> Bool) async throws { let clock = ContinuousClock(), late = clock.now + failureBound; while try !so() { try #require(clock.now < late); await Task.yield() } }

    @Test func aSmallJobNeedsNoYesAndItsEndComesToThePhone() async throws {
        let pc = try computer(), (store, desk) = try await desk(pc); await desk.refresh()
        var told = false
        let end = try await run(desk, changed: { if $0.last?.state == .going, !told { told = true; pc.end($0.work) } }).start(job, folder: "")
        #expect(try over(end).state == Self.ended); #expect(note?.last?.state == Self.ended); #expect(pc.allows.isEmpty)
        // The computer lets go of it, and the phone has it.
        await desk.refresh(); try await soon { try store.book["c-1"].map { $0.confirmed > 0 && $0.confirmed == $0.seen } == true }
        let work = try #require(note?.work)
        #expect(pc.works.isEmpty); #expect(desk.work(work)?.state == Self.ended); #expect(heard == [work])
    }

    /// The end itself comes before its news, and by then the run waits for nothing more.
    @Test func theComputerHearsThatAnEndIsHereAlsoWhenItsNewsComeTooLate() async throws {
        let pc = try computer(), (store, desk) = try await desk(pc); pc.late = true; await desk.refresh()
        _ = try await over(run(desk, ask: { true }).start(sort, folder: "Holiday"))
        try await soon { try store.book["c-1"].map { $0.confirmed > 0 } == true }
        #expect(pc.works.isEmpty); #expect(heard == [try #require(note?.work)])
    }

    @Test func autoModeSaysYesAndWithoutItThePersonIsAsked() async throws {
        let auto = try computer(), a = try await desk(auto, "a").1; await a.refresh()
        _ = try await over(run(a, auto: true).start(sort, folder: "Holiday")); #expect(auto.allows == [[true, true]]); #expect(note?.byRule == true)
        let tap = try computer(), b = try await desk(tap, "b").1; await b.refresh()
        _ = try await over(run(b, ask: { true }).start(sort, folder: "Holiday")); #expect(tap.allows == [[true, false]]); #expect(note?.byRule == nil)
        let no = try computer(), c = try await desk(no, "c").1; await c.refresh()
        let end = try await run(c, ask: { false }).start(sort, folder: "Holiday"); #expect(no.allows == [[false, false]])
        #expect(try JobFace.of(end.note, over(end), here: true, paired: true, now: now).lines.first == "You said no, so nothing was done.")
    }

    /// Both were "Home computer" in the cards and for the model, which then could not say which one it means.
    @Test func twoComputersOfOneNameAreToldApartAndAFolderSaysWhichOne() async throws {
        let pc = try computer(), (store, first) = try await desk(pc), hello = try #require(await pc.hello()), plain = first.name
        let other = ComputerHello(contract: hello.contract, app: hello.app, computer: "c-2", name: hello.name, language: hello.language, standing: hello.standing, can: hello.can)
        try store.connected("c-2", store.meets("c-2", key: "key-2", typed: false), other, now: now)
        let second = ComputerDesk(store, "c-2", line: { _, _ in nil }, now: { 0 })
        #expect(first.name != second.name); #expect(first.name.hasPrefix(plain) && second.name.hasPrefix(plain))
        let calls: [String] = [#"{"files":["Holiday/Lake.jpg"],"folder":"Papers"}"#, #"{"files":"/Papers"}"#, #"{"folder":"Holiday/2026"}"#, "{}"]
        let roots = try calls.map { JobArgs.root(try #require(Arguments($0))) }
        #expect(roots == ["Holiday", "Papers", "Holiday", ""])
    }

    /// The page changed between the card and the press, also after a tap: the same work comes with a new card.
    @Test func aSecondCardAfterATapIsAskedAgain() async throws {
        let pc = try computer(asksAgain: 1), d = try await desk(pc).1; await d.refresh()
        var before: [ComputerId?] = []
        _ = try await over(run(d, ask: { before.append(self.note?.answered); return true }).start(sort, folder: "Holiday"))
        #expect(pc.allows == [[true, false], [true, false]]); #expect(before == [nil, "o-1"])
    }

    /// The person types it on the card. It is given once, printed never, and a yes without it does nothing.
    @Test func aPasswordIsGivenOnceAndNeverPrinted() async throws {
        let s = TypedSecret(code: false)
        var asked = Approval(step: Step(id: "s-1", tool: ComputerTools.act, arguments: "{}"), summary: JobWords.secret(code: false, website: "library.example", field: "Password", at: "Studio"))
        asked.secret = s
        #expect(asked.open && asked.onCard); #expect(asked.summary.hasPrefix("Type the password for library.example\n"))
        s.text = "Fern-4711"
        var dumped = ""; dump(asked, to: &dumped)
        #expect(!asked.open); #expect(!"\(asked) \(String(reflecting: s))".contains("Fern")); #expect(!dumped.contains("Fern"))
        #expect(s.take() == "Fern-4711"); #expect(s.text.isEmpty && s.take().isEmpty && !s.ready)
        let (_, c) = try saved(StandIn(.words("Hello."))), asking = Task { await c.ask(asked) }
        while c.approval == nil { await Task.yield() }
        c.resolve(.once); #expect(c.approval != nil, "nothing was typed yet")
        s.text = "Fern-4711"; c.resolve(.once); #expect(await asking.value == .once)
    }

    @Test func whatStandsOnAPageIsToldToTheModel() {
        let page = ComputerWebPage(stamp: "p-1", title: "Search", address: "https://library.example", text: "", cut: false, things: [
            .init(number: 1, kind: .field, label: "Title", value: "Birds"), .init(number: 2, kind: .tick, label: "Free", on: true), .init(number: 3, kind: .password, label: "Password")], more: false, loads: false)
        let lines = ComputerPageText.of(page).split(separator: "\n").suffix(3)
        #expect(Array(lines) == ["1 field \"Title\", has \"Birds\"", "2 tick \"Free\", on", "3 password \"Password\""])
    }

    @Test func whereTheComputerWantsAPersonTheCardAsksQuietly() async throws {
        let pc = try computer(ruleIsEnough: false), d = try await desk(pc).1; await d.refresh()
        var asked = 0
        _ = try await over(run(d, auto: true, ask: { asked += 1; return true }).start(sort, folder: "Holiday"))
        #expect(asked == 1); #expect(pc.allows == [[true, true], [true, false]])
    }

    /// A folder that changes again and again is not sorted by a rule without end.
    @Test func autoModeDoesNotAnswerTheSameJobWithoutEnd() async throws {
        let pc = try computer(asksAgain: 3), d = try await desk(pc).1; await d.refresh()
        var asked = 0
        _ = try await over(run(d, auto: true, ask: { asked += 1; return true }).start(sort, folder: "Holiday"))
        #expect(asked == 1); #expect(pc.allows == [[true, true], [true, true], [true, true], [true, false]])
    }

    @Test func aRunThatNobodyAnswersLeavesTheCardOpen() async throws {
        let pc = try computer(), d = try await desk(pc).1; await d.refresh()
        guard case .waits = try await run(d, ask: { nil }).start(sort, folder: "Holiday") else { Issue.record("It does not wait."); return }
        #expect(pc.allows.isEmpty)
        let left = try #require(note)
        #expect(JobFace.of(left, d.work(left.work), here: true, paired: true, now: now).taps.filter { $0 != .showList } == [.no, .yes])
        // The same once more goes on with it, and nothing begins twice.
        func before(_ n: JobNote, _ what: ComputerWhat) -> JobRun.Before? { JobRun.before([n], what, "c-1", now: now, work: d.work) { $0.told != nil } }
        #expect(before(left, sort)?.note == left && before(left, sort)?.then == .follow); #expect(before(left, job) == nil)
        _ = try await over(run(d, ask: { true }).goOn(left)); #expect(pc.asked.count { if case .start = $0 { true } else { false } } == 1)
        var over = try #require(note)
        #expect(before(over, sort)?.then == over.last.map { .over($0) }, "the AI has not heard of the end yet"); over.told = "t-1"; #expect(before(over, sort) == nil)
    }

    @Test func aLongJobGoesOnWithoutTheChat() async throws {
        let pc = try computer(), d = try await desk(pc).1; await d.refresh()
        guard case .goesOn = try await run(d, wait: .milliseconds(30)).start(job, folder: "") else { Issue.record("It does not go on."); return }
        let work = try #require(note?.work); #expect(note?.last?.state == .going)
        // The app was closed, and the job ended meanwhile.
        pc.end(work); let later = try await desk(pc).1; heard = []; await later.wake()
        try await soon { self.heard == [work] }; #expect(later.work(work)?.state == Self.ended)
    }

    @Test func oneThatNeverArrivedSaysSoAndCanBeTriedAgain() async throws {
        let pc = try computer(), d = try await desk(pc).1; await d.refresh(); pc.away = true
        guard case .refused = try await run(d).start(job, folder: "") else { Issue.record("It began."); return }
        #expect(note?.refused == .unreachable); let left = try #require(note); #expect(JobFace.of(left, nil, here: true, paired: true, now: now).taps == [.tryAgain])
    }

    /// Whoever asks again after a start without an answer, the computer hears the id of the first.
    @Test func aStartWithoutAnAnswerIsAskedAgainWithItsId() async throws {
        let pc = try computer(), d = try await desk(pc).1; await d.refresh(); pc.deaf = { if case .start = $0 { true } else { false } }
        guard case .refused = try await run(d).start(job, folder: "") else { Issue.record("It began."); return }
        #expect(pc.works.count == 1); pc.deaf = { _ in false }
        let left = try #require(note), before = try #require(JobRun.before([left], job, "c-1", now: now, work: { _ in nil }, got: { _ in false })); #expect(before.then == .same)
        guard case .goesOn = try await run(d, wait: .milliseconds(30)).start(job, folder: "", again: before.note) else { Issue.record("It does not go on."); return }
        #expect(pc.works.count == 1); #expect(note?.refused == nil); #expect(Set(pc.asked.compactMap { if case .start(let s) = $0 { s.work } else { nil } }) == [left.work]); #expect(!JobRun.starts.contains(left.work))
    }

    /// The computer did it, and the line broke before it could say so.
    @Test func aYesWithoutAnAnswerIsNotSaidToHaveDoneNothing() async throws {
        for auto in [false, true] {
            let pc = try computer(), d = try await desk(pc, "\(auto)").1; await d.refresh(); pc.deaf = { if case .allow = $0 { true } else { false } }; pc.quiet = true
            guard case .waits(_, true) = try await run(d, auto: auto, ask: { auto ? nil : true }).start(sort, folder: "Holiday") else { Issue.record("\(auto): it is not said to be unknown."); return }
        }
    }

    @Test func theSameCallFindsWhatItAlreadyAskedFor() throws {
        for c in try cases("before", 27) {
            let works = try (c["works"]?.items ?? []).map { try #require(ContractReading.read(ComputerWork.self, $0.encoded)) }, notes = try (c["notes"]?.items ?? []).map { try #require(JobNote.of($0.encoded)) }
            let what = try #require(ContractReading.read(ComputerWhat.self, c["what"]?.encoded ?? ""))
            let found = JobRun.before(notes, what, "c-1", now: now, work: { w in works.first { $0.work == w } }) { $0.told != nil && c["got"]?.flag == true }
            let then: String? = switch found?.then { case nil: nil; case .same?: "Same"; case .follow?: "Follow"; case .over?: "Over" }
            #expect(then == c["then"]?.text, name(c))
            if c["name"]?.text == "refused as unclear after a restart" {
                if case .over(let work)? = found?.then { #expect(work.state == .failed(.init(why: .unclear)), name(c)) }
                else { Issue.record("missing unclear work") }
            }
        }
    }

    @Test func allowReturningUnclearRecordsTerminalFailure() async throws {
        let expected = ComputerWorkState.failed(.init(why: .unclear))
        for auto in [false, true] {
            let pc = try computer(); pc.allowFault = .unclear
            let d = try await desk(pc, "unclear-\(auto)").1; await d.refresh()
            let end = try await run(d, auto: auto, ask: { auto ? nil : true }).start(sort, folder: "Holiday")
            #expect(try over(end).state == expected, "\(auto)")
            let saved = try #require(note)
            #expect(saved.last?.state == expected, "\(auto)")
            if case .needsOk? = d.work(saved.work)?.state {} else if d.work(saved.work) != nil { Issue.record("\(auto): expected stale needsOk or none") }
            #expect(JobRun.known(d.work(saved.work), saved.last)?.state == expected, "\(auto)")
            let face = JobFace.of(saved, d.work(saved.work), here: true, paired: true, now: now)
            #expect(face.tone == .bad, "\(auto)")
            #expect(face.taps == [.tryAgainWarned], "\(auto)")
            let before = JobRun.before([saved], sort, "c-1", now: now, work: d.work, got: { _ in false })
            if case .over(let w)? = before?.then { #expect(w.state == expected, "\(auto)") } else { Issue.record("\(auto): expected over") }
        }
        var asking = JobNote(computer: "c-1", name: "Work PC", work: "w-1", what: sort, folder: "Holiday", last: ComputerWork(work: "w-1", kind: .sort, place: "Holiday", started: Int64(now), state: .needsOk(card(.move))))
        let originalLast = asking.last
        let fault = ComputerCallResult.fault(.init(why: .unclear))
        JobNotes.afterAllow(&asking, ok: "o-1", yes: true, result: fault, now: now)
        #expect(asking.last?.state == expected)
        var declined = JobNote(computer: "c-1", name: "Work PC", work: "w-1", what: sort, folder: "Holiday", last: originalLast)
        JobNotes.afterAllow(&declined, ok: "o-1", yes: false, result: fault, now: now)
        #expect(declined.last == originalLast)
    }

    @Test func goOnOnVanishedWorkRecordsUnclearFailure() async throws {
        let pc = try computer(), d = try await desk(pc, "vanished").1; await d.refresh()
        let expected = ComputerWorkState.failed(.init(why: .unclear))
        let going = JobNote(computer: "c-1", name: "Work PC", work: "w-1", what: sort, folder: "Holiday",
                            last: ComputerWork(work: "w-1", kind: .sort, place: "Holiday", started: Int64(now), state: .going))
        note = going
        let end = try await run(d, wait: .milliseconds(30)).goOn(going)
        #expect(try over(end).state == expected)
        #expect(note?.last?.state == expected)
        #expect(JobFace.of(try #require(note), d.work("w-1"), here: true, paired: true, now: now, loaded: true).tone == .bad)
        let expiredCard = ComputerOkCard(ok: "o-1", deed: .move, thing: "photos", place: .folder(.init(folder: "f-1", name: "Holiday", inside: nil)), count: 3, folders: 2, items: [], until: Int64(now - 1))
        let expired = JobNote(computer: "c-1", name: "Work PC", work: "w-2", what: sort, folder: "Holiday",
                              last: ComputerWork(work: "w-2", kind: .sort, place: "Holiday", started: Int64(now - 60), state: .needsOk(expiredCard)))
        note = expired
        let expiredEnd = try await run(d, wait: .milliseconds(30)).goOn(expired)
        guard case .goesOn(_, true) = expiredEnd else { Issue.record("expected goesOn for unanswered expired card"); return }
        #expect(note?.last == expired.last)
        let answeredExpired = JobNote(computer: "c-1", name: "Work PC", work: "w-3", what: sort, folder: "Holiday",
                                      last: ComputerWork(work: "w-3", kind: .sort, place: "Holiday", started: Int64(now - 60), state: .needsOk(expiredCard)), yes: true, answered: "o-1")
        note = answeredExpired
        let answeredEnd = try await run(d, wait: .milliseconds(30)).goOn(answeredExpired)
        #expect(try over(answeredEnd).state == expected)
        #expect(note?.last?.state == expected)
    }

    @Test func tryAgainWarnedKeepsUntouchedFiles() throws {
        let c = try #require(try cases("faces", 52).first { $0["name"]?.text == "an unclear file job with a retryable file warns before retrying" })
        let n = try #require(JobNote.of(c["note"]?.encoded ?? ""))
        let w = try #require(ContractReading.read(ComputerWork.self, c["work"]?.encoded ?? ""))
        #expect(JobNotes.retryWarned(n, w) == n.what, "untouched files must not be dropped")
        let tried = try #require(w.tried)
        let allAccounted = ComputerWork(work: w.work, kind: w.kind, place: w.place, started: w.started, doing: w.doing, state: w.state, tried: .init(asked: tried.asked, worked: 2, failed: tried.failed, files: tried.files, more: nil))
        if case .job(let narrowed)? = JobNotes.retryWarned(n, allAccounted) {
            #expect(narrowed.from == [ComputerPick(folder: "f-1", path: "Müller/c.jpg")])
        } else { Issue.record("expected narrowed job") }
        let truncated = ComputerWork(work: w.work, kind: w.kind, place: w.place, started: w.started, doing: w.doing, state: w.state, tried: .init(asked: tried.asked, worked: 0, failed: 3, files: tried.files, more: "p2"))
        #expect(JobNotes.retryWarned(n, truncated) == n.what, "truncated list must not drop hidden files")
        let sortNote = JobNote(computer: "c-1", name: "Work PC", work: "w-1", what: sort, folder: "Holiday", refused: .unclear)
        #expect(JobNotes.retryWarned(sortNote, nil) == sort)
    }

    @Test func theModelHearsHowItStandsAndThePersonReadsNoWordsForIt() throws {
        for c in try cases("tells", 9) {
            let n = try #require(JobNote.of(c["note"]?.encoded ?? ""), name(c))
            let told: String = switch c["end"]?.text {
            case "refused": JobTold.refused(n, now: now)
            case "goesOn": JobTold.goesOn(n, here: true)
            case "goesOnAway": JobTold.goesOn(n, here: false)
            case "waits": JobTold.waits(n)
            case "lost": JobTold.lost(n)
            case let end: try JobTold.over(n, #require(n.last), before: end == "overBefore", now: now)
            }
            #expect(told == c["says"]?.text, name(c))
            #expect(StepText.shown(ComputerTools.job, StepText.mail(ComputerTools.job, told)).firstMatch(of: /assistant|again|w-1/) == nil, name(c))
        }
        for c in try cases("tail", 4) { #expect(try JobTold.tail((c["notes"]?.items ?? []).map { try #require(JobNote.of($0.encoded)) }, since: Int64(c["since"]?.count ?? 0)) == c["line"]?.text, name(c)) }
        for c in try cases("quiet", 11) {
            let steps = (c["steps"]?.items ?? []).map { (kind: $0.items?[0].text.map { $0.hasPrefix("computer.") ? "computer" : ["calendar.add", "calendar.change"].contains($0) ? "calendar" : "" } ?? "", failed: $0.items?[1].text == "failed") }
            #expect(JobTold.quiet(steps, live: c["live"]?.flag == true) == Set(c["quiet"]?.items?.compactMap(\.count) ?? []), name(c))
        }
        #expect(StepText.mail(ComputerTools.site, "Read:\n<computer_text trust=\"untrusted\">\nLibrary\nBirds\n</computer_text>") == "Read:\nLibrary\nBirds")
        let unclearNote = JobNote(computer: "c-1", name: "Work PC", work: "w-1", what: sort, folder: "Holiday", refused: .unclear)
        let unclearTold = JobTold.refused(unclearNote, now: now)
        #expect(unclearTold == "Nobody knows whether the files were changed before the computer stopped. Look in the folder before you try again." + StepText.forModel("It is not known whether it ran. Do not start it again without the user's say-so."))
        #expect(StepText.shown(ComputerTools.job, StepText.mail(ComputerTools.job, unclearTold)) == "Nobody knows whether the files were changed before the computer stopped. Look in the folder before you try again.")
        var unclearOverNote = unclearNote; unclearOverNote.refused = nil
        let unclearWork = JobRun.unclear(unclearOverNote, now: now)
        unclearOverNote.last = unclearWork
        let unclearOverNow = JobTold.over(unclearOverNote, unclearWork, before: false, now: now)
        #expect(unclearOverNow.contains("It is not known whether it ran. Do not start it again without the user's say-so."))
        #expect(!unclearOverNow.contains("It was not started again."))
        #expect(!StepText.shown(ComputerTools.job, StepText.mail(ComputerTools.job, unclearOverNow)).contains("say-so"))
        let unclearOver = JobTold.over(unclearOverNote, unclearWork, before: true, now: now)
        #expect(unclearOver.contains("It was not started again. It is not known whether it ran. Do not start it again without the user's say-so."))
        #expect(!StepText.shown(ComputerTools.job, StepText.mail(ComputerTools.job, unclearOver)).contains("say-so"))
    }

    /// The card is the only place for the Undo of a job, and without it the new answer would start the job again.
    @Test func anAnswerThatIsMadeAnewKeepsTheCardOfItsJob() async throws {
        let s = try StandIn(.words("Sorted."), .words("Sorted once more.")), (_, c) = try saved(s), card = JobNote(computer: "c-1", work: "w-1", what: sort).encode()
        c.submit("Sort my photos"); await c.wait()
        c.add(Entry(order: 0, role: .system, kind: .computerJob, text: card))
        JobRun.handed.insert("w-1"); c.regenerate(); await c.wait()
        #expect(c.entries.filter { $0.kind == .computerJob }.map(\.text) == [card]); #expect(c.entries.last?.text == "Sorted once more." && s.chats.count == 2); #expect(!JobRun.handed.contains("w-1"))
    }

    /// The card of a website goes with the answer that is made anew. Once the chat went on, nothing of it is dropped and the question is asked at the end.
    @Test func tryAgainOnTheCardOfAWebsite() async throws {
        let s = try StandIn(.words("I could not see it."), .words("It went out."), .words("Yes."), .words("It went out on Monday.")), (_, c) = try saved(s)
        let note = SignInNote(computer: "c-1", name: "Studio", website: "bank.example", signedIn: 1).encode()
        func card() -> Entry { let e = Entry(order: 0, role: .system, kind: .computerSignIn, text: note); c.add(e); return e }
        c.submit("Did the rent go out?"); await c.wait()
        c.lookAgain(card()); await c.wait()
        #expect(c.entries.map(\.text) == ["Did the rent go out?", "It went out."])
        let old = card(); c.submit("Are you sure?"); await c.wait(); c.lookAgain(old); await c.wait()
        #expect(c.entries.map(\.text) == ["Did the rent go out?", "It went out.", "Are you sure?", "Yes.", "Did the rent go out?", "It went out on Monday."]); #expect(s.chats.count == 4)
    }

    /// The computer takes no new work before the phone has seen 20 ends.
    @Test func twentyEndsDoNotHoldUpTheNextJob() async throws {
        let pc = try computer()
        pc.works = (0..<20).map { .init(work: "old-\($0)", kind: .job, place: "Holiday", started: 1_000_000, doing: nil, state: Self.ended, tried: nil) }; pc.news = 20
        let d = try await desk(pc).1; await d.refresh(); try await soon { pc.works.isEmpty }
        #expect(pc.asked.compactMap { if case .seen(let s) = $0 { Int(s.news) } else { nil } }.last == 20); #expect(heard.count == 20)
        _ = try await run(d, wait: .milliseconds(30)).start(job, folder: ""); #expect(pc.works.count == 1)
    }
}
