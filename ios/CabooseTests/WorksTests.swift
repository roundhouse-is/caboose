import Foundation
import Testing
@testable import Caboose

private final class Here {}

/// What the phone makes of works at the computer: what it reads, what it offers, and what it keeps. The Android app reads the same cases.
@MainActor final class WorksTests {
    private let tmp = URL.temporaryDirectory.appending(path: "works-\(UUID().uuidString)")
    deinit { try? FileManager.default.removeItem(at: tmp) }

    private func cases(_ key: String, _ count: Int) throws -> [JSON] {
        let at = try #require(Bundle(for: Here.self).url(forResource: "works", withExtension: "json", subdirectory: "computer"))
        let all = try #require(JSON.parse(String(contentsOf: at, encoding: .utf8))?[key])
        let items = all.items ?? [all]
        #expect(items.count == count, "\(key)")
        return items
    }

    private func words(_ j: JSON?) -> [String] { j?.items?.compactMap(\.text) ?? [] }
    private func file(_ path: String) -> ComputerPick { .init(folder: "f-1", path: path) }
    private func work(_ state: ComputerWorkState, _ tried: ComputerTried? = nil, id: String = "w-1") -> ComputerWork {
        .init(work: id, kind: .job, place: "Holiday", started: 90, doing: nil, state: state, tried: tried)
    }
    private func state(_ j: JSON?) throws -> ComputerWorkState { try #require(ContractReading.read(ComputerWorkState.self, j?.encoded ?? "")) }

    @Test func aWorkOffersOnlyWhatFitsItsEnd() throws {
        for c in try cases("works", 18) {
            let name = Comment(rawValue: c["name"]?.text ?? "")
            let kind = try #require(ContractReading.read(ComputerJob.self, c["job"]?.encoded ?? "")), job = ComputerWhatJobInner(job: kind, from: words(c["from"]).map(file))
            let tried = try c["tried"].map { t in
                let files = try #require(t["files"]?.items).map(words).map { f in
                    let why = try #require(ComputerWhy(rawValue: f[1]))
                    return ComputerNotDone(file: file(f[0]), why: why)
                }
                return ComputerTried(asked: t["asked"]?.count ?? -1, worked: t["worked"]?.count ?? -1, failed: t["failed"]?.count ?? -1, files: files, more: t["more"]?.text)
            }
            let work = try work(state(c["state"]), tried)
            #expect(WorkRules.isOver(work) == c["over"]?.flag, name)
            #expect(WorkRules.toGoOn(work, job).map(\.path) == words(c["goOn"]), name)
            #expect(WorkRules.toTryAgain(work).map(\.path) == words(c["again"]), name)
            #expect(WorkRules.withoutThoseInTheWay(work, job).map(\.path) == words(c["without"]), name)
        }
    }

    @Test func aCardThatComesAgainIsAnsweredTwiceAndThenThePersonIsAsked() throws {
        for c in try cases("cards", 8) {
            let before = (c["cards"]?.items ?? []).map { AnsweredCard(ok: $0.items?[0].text ?? "", byItself: $0.items?[1].flag == true) }
            #expect(WorkRules.byItself(before, ok: c["ok"]?.text ?? "") == c["byItself"]?.flag, "\(c["name"]?.text ?? "")")
        }
    }

    @Test func undoIsOfferedForSevenDaysAndNotWhileAFileIsMoved() throws {
        for c in try cases("undo", 6) {
            let did = ComputerDid(did: "d-1", work: "w-1", deed: .move, thing: "photos", place: "Holiday", count: 1, afterOk: true, undoUntil: c["until"]?.count.map(Int64.init))
            let works = c["state"] == nil ? [] : [try work(state(c["state"]), id: c["work"]?.text ?? "")]
            #expect(WorkRules.mayUndo(did, works, now: c["now"]?.count ?? 0) == c["may"]?.flag, "\(c["name"]?.text ?? "")")
        }
    }

    @Test func goOnAndUndoAfterAnyWork() throws {
        func what(_ j: JSON?) -> ComputerWhat? { j.flatMap { ContractReading.read(ComputerWhat.self, $0.encoded) } }
        func same(_ a: ComputerWhat?, _ b: ComputerWhat?) throws -> Bool { let e = JSONEncoder(); e.outputFormatting = .sortedKeys; return try e.encode(a) == e.encode(b) }
        for c in try cases("next", 10) {
            let name = Comment(rawValue: c["name"]?.text ?? "")
            let work = try work(state(c["state"]), c["tried"].flatMap { ContractReading.read(ComputerTried.self, $0.encoded) })
            #expect(try same(WorkRules.next(work, #require(what(c["what"]))), what(c["next"])), name)
            #expect(WorkRules.undo(work) == c["undo"]?.text, name)
        }
    }

    @Test func filesThatWereThereAlreadyAreNotNothing() throws {
        for c in try cases("puts", 8) {
            let n = c.items ?? []
            #expect(ComputerWords.put(.init(files: [], count: n[0].count ?? -1, parcels: [], bytesBefore: nil, moved: nil, folders: nil, undo: nil, leftBehind: nil, alreadyThere: n[1].count)) == n[2].text)
        }
    }

    @Test func aKeptAnswerIsTakenUpAsLongAsThereIsSomethingNew() async throws {
        func end(_ word: String?) throws -> KeptAnswer.End {
            switch word { case "whole": .whole; case "brokeOff": .brokeOff; default: .refused(Refusal(why: try #require(word.flatMap(ComputerWhy.init)))) }
        }
        for c in try cases("takenUp", 6) {
            let name = Comment(rawValue: c["name"]?.text ?? "")
            var tries = (c["tries"]?.items ?? [])[...], asked: [Int] = []
            let came = try await KeptAnswer.takeUp(c["here"]?.count ?? -1) { from in
                asked.append(from)
                let t = try #require(tries.popFirst()?.items)
                return .init(bytes: t[0].count ?? -1, end: try end(t[1].text))
            }
            #expect(asked == c["asked"]?.items?.compactMap(\.count), name)
            #expect(try came == end(c["end"]?.text), name)
        }
    }

    private func card(_ ok: String) -> ComputerOkCard { .init(ok: ok, deed: .move, thing: "photos", place: .folder(.init(folder: "f-1", name: "Holiday", inside: nil)), count: 3, folders: nil, items: [], until: 0) }

    /// From the timetable as from a chat: auto mode counts as it is when the job starts. What it may not say yes to waits for the person.
    @Test func autoModeStartsAJobWithoutATap() async throws {
        for c in try cases("byRule", 9) {
            let name = Comment(rawValue: c["name"]?.text ?? ""), said: ComputerCallResult = c["why"]?.text.flatMap(ComputerWhy.init(rawValue:)).map { fault($0) } ?? .done
            var sent: [ComputerAllow] = [], auto = c["auto"]?.flag == true
            let deed = try #require(ComputerDeed(rawValue: c["deed"]?.text ?? "")), items = (c["items"]?.items ?? []).map { ComputerOkItem(title: $0.items?[0].text ?? "", note: $0.items?[1].text) }
            let card = ComputerOkCard(ok: "o-1", deed: deed, thing: c["thing"]?.text ?? "Renew all", place: .website(.init(website: "library.example", address: "library.example/loans")), count: 1, folders: nil, items: items, until: 0)
            let answers = CardAnswers(works: ComputerKeep(.temporaryDirectory.appending(path: UUID().uuidString)).of("c-1"), now: { 100 }) { if case .allow(let a) = $0 { sent.append(a) }; return said }
            let yes = JobYes(auto: { auto }, answers); auto.toggle()
            var lost = false
            let answer = try await yes.to("w-1", card, lost: &lost)
            #expect((answer == nil) == c["person"]?.flag, name)
            #expect(sent == (c["sent"]?.flag == true ? [ComputerAllow(work: "w-1", ok: "o-1", yes: true, rule: true)] : []), name)
            // A tap still counts after that.
            #expect(try await answers.answer("w-1", card, nil, yes: true, byItself: false) == said, name); #expect(sent.last?.rule == false, name)
        }
    }

    @Test func theRealTerminalKeepsItsTap() {
        func yes(_ auto: Bool) -> JobYes { JobYes(auto: { auto }, CardAnswers(works: ComputerKeep(.temporaryDirectory.appending(path: UUID().uuidString)).of("c-1"), now: { 100 }) { _ in nil }) }
        for auto in [true, false] { #expect(yes(auto).command(on: .thisComputer, tapped: false) == nil && yes(auto).command(on: .thisComputer, tapped: true) == .person) }
        #expect(yes(true).command(on: .smallComputer, tapped: false) == .rule && yes(false).command(on: .smallComputer, tapped: false) == nil)
    }

    /// Files are added while the person reads, so the second page belongs to another card.
    @Test func aYesGoesOutOnlyForTheListThatWasRead() async throws {
        var asked: [String?] = [], now = "o-1"
        func move(_ n: Int) -> ComputerMove { .init(from: "\(n).jpg", to: "June/\(n).jpg") }
        let lists = CardLists { _, after in
            asked.append(after)
            switch after {
            case nil: return .moves(.init(moves: [move(1), move(2)], count: 3, more: "\(now):2", ok: now))
            case "\(now):2": return .moves(.init(moves: [move(3)], count: 3, more: nil, ok: now))
            default: return self.fault(.changed)
            }
        }
        let first = try await lists.next("w-1", card("o-1")), whole = try #require(await lists.next("w-1", card("o-1"), first))
        #expect(whole == CardList(ok: "o-1", moves: (1...3).map(move), count: 3, more: nil))
        #expect(try await lists.next("w-1", card("o-1"), whole) == whole)
        #expect(asked == [nil, "o-1:2"])
        now = "o-2"; asked = []
        #expect(try await lists.next("w-1", card("o-1"), first) == CardList(ok: "o-2", moves: [move(1), move(2)], count: 3, more: "o-2:2"))
        #expect(asked == ["o-1:2", nil])
        // A page of another card is never put behind the ones of before.
        let mixed = CardLists { _, after in .moves(.init(moves: [move(4)], count: 1, more: nil, ok: after == nil ? "o-3" : "o-2")) }
        #expect(try await mixed.next("w-1", card("o-1"), first) == CardList(ok: "o-3", moves: [move(4)], count: 1, more: nil))
        // The newest card is not the one whose files were read.
        var sent: [String] = []
        let cards = CardAnswers(works: ComputerKeep(store).of("c-1"), now: { 100 }) { if case .allow(let a) = $0 { sent.append(a.ok) }; return .done }
        _ = try await cards.answer("w-1", card("o-2"), first, yes: true, byItself: false); _ = try await cards.answer("w-1", card("o-2"), nil, yes: true, byItself: false)
        #expect(sent == ["o-1", "o-2"])
        // An older computer does not say whose list it is, and after the end there is none.
        #expect(try await CardLists { _, _ in .moves(.init(moves: [move(1)], count: 1, more: nil, ok: nil)) }.next("w-1", card("o-7"))?.ok == "o-7")
        for none in [nil, .tried(.init(asked: 1, worked: 1, failed: 0, files: [], more: nil)), fault(.changed)] as [ComputerCallResult?] {
            #expect(try await CardLists { _, _ in none }.next("w-1", card("o-7")) == nil)
        }
    }

    @Test func aWordThatIsNotKnownBreaksNothing() throws {
        for c in try cases("reasons", 14).map(words) {
            let text = #"{"id":"k-1","result":{"type":"tried","content":{"asked":2,"worked":0,"failed":2,"files":[{"file":{"folder":"f-1","path":"why"},"why":"locked"},{"file":{"folder":"f-1","path":"b"},"why":"\#(c[0])"}],"more":null}}}"#
            guard case .tried(let t) = ContractReading.read(ComputerAnswered.self, text)?.result else { Issue.record("\(c[0]) is not read"); continue }
            #expect(t.files.map(\.file.path) == ["why", "b"] && t.files[0].why == .locked)
            #expect(ComputerWords.notDone(t.files[1].why) == c[1], "\(c[0])")
        }
        // The end of a service has other reasons. One that is not known is an end all the same.
        for c in try cases("ended", 3) {
            let news = ContractReading.read(ComputerNews.self, #"{"type":"serviceEnded","content":{"service":"s-1","name":"Chat","why":"\#(c.items?[0].text ?? "")"}}"#)
            guard case .serviceEnded(let end) = news else { Issue.record("\(c) is not read"); continue }
            #expect(end.why.rawValue == c.items?[1].text, "\(c)")
        }
        #expect(ContractReading.read(ComputerLive.self, #"{"type":"later"}"#) == nil && ContractReading.read(ComputerLive.self, #"{"type":"#) == nil)
        let left = try cases("leftBehind", 1)[0], can = try cases("can", 1)[0]
        #expect(LeftBehind.read(words(left["words"])).map(\.rawValue) == words(left["known"]) && LeftBehind.read(nil).isEmpty)
        #expect(left["aPhoto"]?.text == ComputerWords.beforeAPhoto)
        #expect(ComputerCan.read(words(can["words"])) == Set(words(can["known"]).compactMap(ComputerCan.init)))
    }

    // MARK: What the phone keeps

    private struct Ends: Error {}
    private final class Asked { var after: [String?] = [] }
    private let asked = Asked()
    private let names = (1...450).map { "IMG_" + String(repeating: "0", count: 4 - "\($0)".count) + "\($0).jpg" }
    private let failed = ComputerWorkState.failed(.init(why: .locked, seconds: nil, until: nil))
    private let now = 1_798_000_000
    private var store: URL { tmp.appending(path: "computer/works.json") }

    /// 450 files that did not work, 200 a page, as the computer gives them.
    private func page(_ after: String?) -> ComputerTried {
        let from = after.flatMap { Int($0) } ?? 0, to = min(from + 200, names.count)
        return .init(asked: 500, worked: 50, failed: 450, files: names[from..<to].map { .init(file: file($0), why: .locked) }, more: to < names.count ? "\(to)" : nil)
    }
    private func fault(_ why: ComputerWhy) -> ComputerCallResult { .fault(.init(why: why, seconds: nil, until: nil)) }
    private func ends(_ keep: ComputerKeep, state: [ComputerWork]? = [], _ list: @escaping (String, String?) async throws -> ComputerCallResult?) -> WorkEnds {
        WorkEnds(works: keep.of("c-1"), now: { self.now }, state: { state }, showList: list)
    }
    private func answers(_ after: String?) -> ComputerCallResult { asked.after.append(after); return .tried(page(after)) }
    /// What the phone would know after the app was closed and opened again.
    private func onDisk(_ work: String = "w-1") throws -> KeptWork? { try ComputerKeep(store)["c-1", work] }

    /// The app that ends takes everything with it but its files, and the computer keeps the list until it hears `seen`.
    @Test func anAppThatEndsBetweenTwoPagesGoesOnWithTheNextAndSaysSeenOnlyThen() async throws {
        let hello = ComputerHello(contract: .init(oldest: 1, newest: 3), app: "0.1.0", computer: "c-1", name: nil, language: "en", standing: .in, can: [])
        let shown = work(failed, page(nil))
        func opened() -> ComputerBook {
            var book = ComputerBook()
            book.meets("c-1", "p-1", typed: false)
            book.connected("c-1", "p-1", hello, now: 100)
            _ = book.hears("c-1", .news(.init(n: 5, at: 100, news: .workEnded(.init(work: "w-1")))), now: 100)
            book.shown("c-1", news: 5)
            return book
        }
        var book = opened()
        #expect(book["c-1"]?.seen == 4)
        await #expect(throws: Ends.self) {
            _ = try await self.ends(ComputerKeep(self.store)) { _, after in if after == "400" { throw Ends() }; return self.answers(after) }.fetch("w-1", shown)
        }
        #expect(try onDisk()?.tried?.files.count == 400 && onDisk()?.whole == false)
        #expect(book["c-1"]?.seen == 4)

        // The next start knows only the file. The news comes again, because it was not seen.
        asked.after = []
        book = opened()
        #expect(book["c-1"]?.seen == 4)
        if try await ends(ComputerKeep(store), { _, after in self.answers(after) }).fetch("w-1", shown) == .here { book.stored("c-1", work: "w-1") }
        #expect(asked.after == ["400"])
        #expect(book["c-1"]?.seen == 5)
        #expect(try onDisk()?.end?.tried?.files.map(\.file.path) == names && onDisk()?.end?.state == failed)
        // What is whole is not asked for again.
        #expect(try await ends(ComputerKeep(store)) { _, _ in self.fault(.failed) }.fetch("w-1", nil) == .here)
    }

    @Test func anEndIsWholeOnlyWhenTheComputerHasNoMoreOfIt() async throws {
        let keep = ComputerKeep(store)
        // No answer, or one that may be another tomorrow.
        await #expect(throws: URLError.self) { _ = try await self.ends(keep) { _, _ in throw URLError(.timedOut) }.fetch("w-1", self.work(self.failed, self.page(nil))) }
        #expect(try await ends(keep) { _, _ in self.fault(.paused) }.fetch("w-1", nil) == .notYet)
        #expect(try await ends(keep) { _, _ in nil }.fetch("w-1", nil) == .notYet)
        #expect(try onDisk()?.whole == false)
        // The rest is gone there: what is here stays, and its number says that some are missing.
        #expect(try await ends(keep) { _, _ in self.fault(.notFound) }.fetch("w-1", nil) == .here)
        let part = try #require(onDisk()?.tried)
        #expect(try part.files.count == 200 && part.failed == 450 && part.more != nil && onDisk()?.unnamed == 250)
        // The state does not show it any more, but the list is there.
        #expect(try await ends(keep) { _, after in self.answers(after) }.fetch("w-2", nil) == .here)
        #expect(try onDisk("w-2")?.tried?.files.count == names.count)
        // A state with many works leaves the files out, and says where they are.
        #expect(try await ends(keep) { _, after in self.answers(after) }.fetch("w-7", work(failed, .init(asked: 500, worked: 50, failed: 450, files: [], more: "0"), id: "w-7")) == .here)
        #expect(try onDisk("w-7")?.tried?.files.map(\.file.path) == names)
        // Nothing failed, and an older computer has no list at all.
        let done = ComputerWorkState.ended(.init(files: [], count: 3, parcels: [], bytesBefore: nil, moved: nil, folders: nil, undo: nil, leftBehind: nil, alreadyThere: nil))
        for (id, tried) in [("w-3", ComputerTried(asked: 3, worked: 3, failed: 0, files: [], more: nil)), ("w-4", nil)] {
            #expect(try await ends(keep) { _, _ in self.fault(.failed) }.fetch(id, work(done, tried, id: id)) == .here)
            #expect(try onDisk(id)?.end?.state == done)
        }
        // The last file is being finished: nothing is kept yet.
        let ending = ComputerWorkState.stopped(.init(there: false, done: [], count: 1, open: 2, leftBehind: nil, ending: true, undo: nil))
        #expect(try await ends(keep) { _, after in self.answers(after) }.fetch("w-6", work(ending, id: "w-6")) == .notYet)
        #expect(try onDisk("w-6") == nil)
    }

    @Test func anEndThatTheComputerDoesNotHaveIsNotKnownInsteadOfWhole() async throws {
        let keep = ComputerKeep(store)
        let done = ComputerWorkState.ended(.init(files: [], count: 3, parcels: [], bytesBefore: nil, moved: nil, folders: nil, undo: nil, leftBehind: nil, alreadyThere: nil))
        // The last state did not show the work, and there is no list. The state is taken again and has it.
        #expect(try await ends(keep, state: [work(done)]) { _, _ in self.fault(.notFound) }.fetch("w-1", nil) == .here)
        #expect(try onDisk()?.end?.state == done)
        #expect(try await ends(keep, state: [work(.going, id: "w-2")]) { _, after in self.answers(after) }.fetch("w-2", nil) == .notYet)
        #expect(try await ends(keep, state: nil) { _, after in self.answers(after) }.fetch("w-2", nil) == .notYet)
        #expect(try onDisk("w-2") == nil)
        for why in [ComputerWhy.notFound, .expired, .callNotKnown] {
            #expect(try await ends(keep) { _, _ in self.fault(why) }.fetch("w-3", nil) == .notKnown)
            #expect(try onDisk("w-3") == nil)
        }
    }

    @Test func pagesComeToAnEndWhateverTheComputerSays() async throws {
        let keep = ComputerKeep(store)
        var asked = 0
        func list(_ page: @escaping (Int) -> ComputerTried) -> WorkEnds { ends(keep) { _, _ in asked += 1; if asked > 20 { throw Ends() }; return .tried(page(asked)) } }
        func one(_ n: Int, _ more: String?, failed: Int = 1000) -> ComputerTried {
            .init(asked: 1000, worked: 1000 - failed, failed: failed, files: [.init(file: file("\(n).jpg"), why: .locked)], more: more)
        }
        // The next page is always the same one, or two lead to each other: then the files of the page seen before are here once.
        #expect(try await list { _ in one(1, "a") }.fetch("w-1", nil) == .here)
        #expect(try asked == 2 && onDisk("w-1")?.tried?.files.count == 1)
        asked = 0
        #expect(try await list { one($0 % 2, $0 % 2 == 1 ? "a" : "b") }.fetch("w-2", nil) == .here)
        #expect(try asked == 3 && onDisk("w-2")?.tried?.files.count == 2)
        // A page with nothing in it.
        asked = 0
        #expect(try await list { .init(asked: 1000, worked: 0, failed: 1000, files: [], more: "\($0)") }.fetch("w-3", nil) == .here)
        #expect(asked == 1)
        // As many as failed are here.
        asked = 0
        #expect(try await list { one($0, "\($0)", failed: 3) }.fetch("w-4", nil) == .here)
        #expect(try asked == 3 && onDisk("w-4")?.tried?.more == nil)
        // More than one go takes: the next look goes on from there.
        asked = 0
        let slow = ends(keep) { _, _ in asked += 1; return .tried(one(asked, "\(asked)", failed: 300)) }
        #expect(try await slow.fetch("w-7", nil) == .notYet && asked == 200)
        #expect(try await slow.fetch("w-7", nil) == .here && onDisk("w-7")?.tried?.files.count == 300)
        // A sort takes a whole folder. Always something new ends far above that, and says how many are not named.
        func full(_ n: Int, _ failed: Int, _ more: String?) -> ComputerTried {
            .init(asked: failed, worked: 0, failed: failed, files: (1...200).map { .init(file: file("\(n)-\($0).jpg"), why: .locked) }, more: more)
        }
        asked = 0
        #expect(try await list { full($0, 800, $0 < 4 ? "\($0)" : nil) }.fetch("w-8", nil) == .here)
        #expect(try onDisk("w-8")?.tried?.files.count == 800 && onDisk("w-8")?.unnamed == 0)
        asked = 0
        #expect(try await ends(keep) { _, _ in asked += 1; return .tried(full(asked, 10_300, "\(asked)")) }.fetch("w-6", nil) == .here)
        #expect(try asked == 50 && onDisk("w-6")?.tried?.files.count == 10_000 && onDisk("w-6")?.unnamed == 300)
        asked = 0
        #expect(try await list { one($0, "\($0)") }.fetch("w-5", work(failed, one(0, "0", failed: 1), id: "w-5")) == .here)
        #expect(asked == 0)
    }

    /// Such as after an update of the computer. Without it the end would hold back `seen` for days.
    @Test func aMarkOfAnotherListBeginsAnewOnce() async throws {
        let keep = ComputerKeep(store), old = page(nil)
        try keep.change("c-1", "w-1", now: now) {
            $0.shown = self.work(self.failed); $0.tried = .init(asked: old.asked, worked: old.worked, failed: old.failed, files: old.files, more: "old")
        }
        let list = ends(keep) { _, after in if after == "old" { self.asked.after.append(after); return self.fault(.changed) }; return self.answers(after) }
        #expect(try await list.fetch("w-1", nil) == .here)
        #expect(try asked.after == ["old", nil, "200", "400"] && onDisk()?.tried?.files.map(\.file.path) == names)
        // One that says so again and again is asked another time.
        var count = 0
        let never = ends(keep) { _, after in count += 1; return after == nil ? .tried(self.page(nil)) : self.fault(.changed) }
        #expect(try await never.fetch("w-2", work(failed, page(nil))) == .notYet)
        #expect(count == 3)
    }

    /// The pages of before are no list without failed files, whatever comes between them and the new ones.
    @Test func oldPagesStayUntilANewOneIsHere() async throws {
        for (n, c) in try cases("anew", 6).enumerated() {
            let id = "w-\(n)", name = Comment(rawValue: c["name"]?.text ?? "")
            var marks: [String?] = [], came: EndOf?
            func page(_ files: [String], _ more: String?) -> ComputerTried {
                .init(asked: 3, worked: 0, failed: 3, files: files.map { .init(file: file($0), why: .locked) }, more: more)
            }
            try ComputerKeep(store).change("c-1", id, now: now) { $0.shown = self.work(self.failed, id: id); $0.tried = page(["a", "b"], "old") }
            for look in try #require(c["looks"]?.items) {
                var answers = (look.items ?? [])[...]
                came = try await ends(ComputerKeep(store)) { _, after in
                    marks.append(after)
                    let next = answers.popFirst(), a = try #require(next)
                    if let files = a["files"]?.items { return .tried(page(files.compactMap(\.text), a["more"]?.text)) }
                    let why = a.text.flatMap { ComputerWhy(rawValue: $0) }
                    return self.fault(try #require(why))
                }.fetch(id, nil)
            }
            let there = try onDisk(id), kept = try #require(there)
            #expect(marks == c["asked"]?.items?.map(\.text), name)
            #expect(kept.tried?.files.map(\.file.path) == c["files"]?.items?.compactMap(\.text), name)
            #expect(kept.whole == c["whole"]?.flag && kept.restIsGone == c["restIsGone"]?.flag, name)
            #expect(came == (kept.whole ? .here : .notYet), name)
            #expect(kept.unnamed == 3 - (kept.tried?.files.count ?? 0), name)
        }
    }

    /// With contract 3 a list that is not there means that the work is gone, and an empty one that every file worked.
    @Test func anEmptyListIsAWholeEnd() async throws {
        let none = ComputerTried(asked: 5, worked: 5, failed: 0, files: [], more: nil), keep = ComputerKeep(store)
        #expect(try await ends(keep) { _, _ in .tried(none) }.fetch("w-1", nil) == .here)
        #expect(try onDisk()?.tried == none && onDisk()?.unnamed == 0)
        #expect(try await ends(keep) { _, _ in self.fault(.notFound) }.fetch("w-2", nil) == .notKnown)
    }

    @Test func aPageThatCameTwiceIsKeptOnce() async throws {
        let keep = ComputerKeep(store)
        // The same work is fetched a second time in the middle of the first, which brings one page and then breaks off.
        let other = ends(keep) { _, after in if after == "400" { throw Ends() }; return self.answers(after) }
        var again = true
        let ends = ends(keep) { _, after in
            if again { again = false; await #expect(throws: Ends.self) { _ = try await other.fetch("w-1", nil) } }
            return self.answers(after)
        }
        #expect(try await ends.fetch("w-1", work(failed, page(nil))) == .here)
        #expect(try onDisk()?.tried?.files.map(\.file.path) == names)
        #expect(asked.after == ["200", "200", "400"])
    }

    @Test func whatIsKeptLastsAWeekAndGoesWithItsComputer() throws {
        let keep = ComputerKeep(store)
        try keep.change("c-1", "w-1", now: now) { $0.whole = true; $0.cards.append(.init(ok: "o-1", byItself: true)) }
        #expect(try onDisk()?.cards == [.init(ok: "o-1", byItself: true)])
        try keep.change("c-2", "w-1", now: now + 604_799) { $0.whole = true }
        #expect(try onDisk() != nil)
        try keep.change("c-2", "w-2", now: now + 604_800) { $0.whole = true }
        #expect(try onDisk() != nil)
        // The start of the app looks too, when no other work is written.
        try keep.tidy(now: now + 604_800 + 86_400)
        #expect(try onDisk() != nil)
        try ComputerKeep(store).tidy(now: now + 604_800 + 2 * 86_400)
        #expect(try onDisk() == nil && ComputerKeep(store)["c-2", "w-2"] != nil)
        try keep.change("c-1", "w-1", now: now + 604_800) { $0.whole = true }
        try keep.without("c-2")
        #expect(try onDisk() != nil && ComputerKeep(store)["c-2", "w-2"] == nil)
        // A damaged file counts as empty, and one that cannot be read is an error and is not written over.
        try Data("[{".utf8).write(to: store)
        #expect(try onDisk() == nil)
        try FileManager.default.removeItem(at: store)
        try FileManager.default.createDirectory(at: store, withIntermediateDirectories: true)
        #expect(throws: (any Error).self) { try self.onDisk() }
        #expect(throws: (any Error).self) { try ComputerKeep(self.store).change("c-1", "w-1", now: self.now) { $0.whole = true } }
    }

    @Test func aClockFarAheadTakesNothingAwayThatIsStillOpen() throws {
        let keep = ComputerKeep(store)
        try keep.change("c-1", "w-1", now: now) { $0.shown = self.work(self.failed); $0.tried = self.page(nil) }
        try keep.change("c-1", "w-2", now: now) { $0.cards = [.init(ok: "o-1", byItself: true)] }
        try keep.change("c-1", "w-3", now: now) { $0.whole = true }
        try keep.change("c-1", "w-4", now: now + 1_000_000_000) { $0.whole = true }
        #expect(try onDisk("w-1")?.tried?.files.count == 200 && onDisk("w-2")?.cards.count == 1 && onDisk("w-3") != nil)
        // Right again, and ahead once more: still one look each.
        try keep.change("c-1", "w-5", now: now) { $0.whole = true }
        try keep.change("c-1", "w-6", now: now + 1_000_000_000) { $0.whole = true }
        #expect(try onDisk("w-3") != nil)
        // What was written while the clock was ahead counts from when it is right.
        try keep.change("c-1", "w-7", now: now + 100) { $0.whole = true }
        #expect(try onDisk("w-4")?.noted == Since(at: now, before: now + 1_000_000_000) && onDisk("w-6")?.noted == Since(at: now + 100, before: now + 1_000_000_000))
    }

    /// An app that ends after the yes went out must still know the card.
    @Test func anAnsweredCardIsOnTheDiskBeforeTheComputerHearsIt() async throws {
        var sent: [ComputerAllow] = [], known: [[String]] = []
        func cards() -> CardAnswers {
            CardAnswers(works: ComputerKeep(store).of("c-1"), now: { self.now }) { call in
                if case .allow(let a) = call { sent.append(a); known.append(try self.onDisk()?.cards.map(\.ok) ?? []) }
                throw Ends()
            }
        }
        for ok in ["o-1", "o-2", "o-2", "o-3"] { await #expect(throws: Ends.self) { _ = try await cards().answer("w-1", self.card(ok), nil, yes: true, byItself: true) } }
        #expect(known == [["o-1"], ["o-1", "o-2"], ["o-1", "o-2"], ["o-1", "o-2", "o-3"]])
        // Auto mode has said yes to it twice again, so the person is asked. Their own yes always goes out.
        #expect(try await cards().answer("w-1", card("o-4"), nil, yes: true, byItself: true) == nil)
        #expect(try sent.count == 4 && onDisk()?.cards.count == 3)
        await #expect(throws: Ends.self) { _ = try await cards().answer("w-1", self.card("o-4"), nil, yes: true, byItself: false) }
        #expect(sent.last == ComputerAllow(work: "w-1", ok: "o-4", yes: true, rule: false))
        #expect(try onDisk()?.cards.last == .init(ok: "o-4", byItself: false))
    }

    @Test func whatIsKeptIsInNoBackup() throws {
        try ComputerKeep(store).change("c-1", "w-1", now: now) { $0.whole = true }
        #expect(try store.deletingLastPathComponent().resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup == true)
        #expect(try FileManager.default.contentsOfDirectory(atPath: store.deletingLastPathComponent().path) == ["works.json"])
    }
}
