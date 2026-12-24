import CryptoKit
import Foundation
import Synchronization
import Testing
@testable import Caboose

/// The talks with the pretend computers, see `PretendTalk`. The Android app has the same talks.
@MainActor @Suite(.serialized, .timeLimit(.minutes(3))) struct PretendComputerTests {
    private nonisolated static func has(_ name: String) -> ConditionTrait { .enabled(if: PretendTalk.at(name) != nil, "No pretend computer for \(name) in .scratch/pretend-computer.json") }
    private func sha256(_ d: Data) -> String { SHA256.hash(data: d).map { String(format: "%02x", $0) }.joined() }
    private func keep(_ name: String) -> URL {
        let file = FileManager.default.temporaryDirectory.appending(path: "talk-\(name).json")
        try? FileManager.default.removeItem(at: file)
        return file
    }

    @Test(has("connect")) func connecting() async throws {
        let t = try PretendTalk("connect"), code = try await t.code()
        t.expect("connect with a wrong letter", .typeAgain, await t.meet((code.first == "A" ? "B" : "A") + code.dropFirst()))
        t.expect("connect with the code", nil, await t.meet(code))
        t.expect("the words to compare", 3, try t.met.words.count)
        let met = try t.met
        t.expect("the code once more", .lookForNew, await t.meet(code))
        t.known = met
        t.expect("hello before the yes", .waiting, try await t.hello().standing)
        t.book.meets(met.computer, "p-1", typed: true); t.book.connected(met.computer, "p-1", try await t.hello(), now: t.now)
        t.expect("computers before the yes", 0, t.book.computers.count)
        async let waits = t.hello(wait: 30)
        try await t.intends("yes")
        let hello = try await waits
        t.expect("hello after the yes", .in, hello.standing)
        t.expect("the common contract", .use(3), ContractRules.common(phone: ContractRules.speaks, computer: hello.contract))
        t.expect("what it can", [.chat, .folders, .fetch, .jobs, .sort, .lookInto], ComputerCan.read(hello.can))
        t.book.connected(met.computer, "p-1", hello, now: t.now)
        t.expect("computers before the words were compared", 0, t.book.computers.count)
        t.book.theyMatch(met.computer, "p-1", now: t.now)
        t.expect("computers after both", 1, t.book.computers.count)
        t.expect("introduce, with what the phone lacks", .done, try await t.introduces())
        t.expect("the AI before somebody switched it on", .notTurnedOn, try await t.state().ai.state)
        try await t.switches(true)
        t.expect("who answers", .computer, try await t.state().ai.answers)
        let live = try await t.live()
        try await live.until("getting ready") { if case .gettingReady = try t.stands() { true } else { nil } }
        async let waiting = t.ask("q-1")
        try await t.comes("q-1")
        t.expect("the same question while it waits", .wait, try await t.ask("q-1").refusal?.repeat)
        try await t.happens("timePasses", ["seconds": 7200])
        try await live.until(.ready)
        let answer = try await waiting
        t.expect("the question that waited", all: [true, true, "computer"], [answer.whole, !answer.text.isEmpty, answer.by])

        t.expect("pause for me", .done, try await t.call(.pauseForMe(.init(on: true))))
        try await live.until(.paused(until: nil))
        let paused = try await t.ask("q-2")
        t.expect("a question during the pause", all: [503, ComputerWhy.paused], [paused.status, paused.refusal?.why])
        t.expect("did it come", .sendAgain, try await t.takeUp("q-2").refusal?.repeat)
        t.expect("go on", .done, try await t.call(.pauseForMe(.init(on: false))))
        try await live.until(.ready)
        t.expect("the same question afterwards", true, try await t.ask("q-2").whole)

        try await t.happens("lineBreaks"); try await live.untilItEnds()
        t.expect("a broken line", true, { if case .away = try? t.stands(connected: false) { true } else { false } }())
        t.expect("hello without a line", false, await (try? t.hello()) != nil)
        try await t.happens("lineIsBack")
        t.book.hears(met.computer, try await t.soon("the line") { try? await t.hello() }, now: t.now)
        let again = try await t.live(); try await again.until(.ready)

        try await t.intends("removePhone", ["phone": t.met.phone]); try await t.intends("yes"); try await again.untilItEnds()
        var until: Int?
        if case .removed(let r) = try await t.hello().standing { until = Int(r.until) }
        t.expect("removed at the computer", .removed(until: until), try t.stands())
        t.expect("a question of a removed phone", .removed, try await t.ask("q-6").refusal?.why)
        try await t.intends("putBack", ["phone": t.met.phone])
        let back = try await t.live(); try await back.until(.ready)
        t.expect("put back", .in, try await t.hello().standing)
        t.expect("disconnect", .done, try await t.call(.disconnect))
        try await back.until(.removed(until: nil))
        t.expect("hello afterwards", .unknown, try await t.hello().standing)
    }

    @Test(has("answers")) func answersWithoutTheLine() async throws {
        let t = try PretendTalk("answers")
        try await t.connects(); try await t.pace(holds: false)
        let whole = try await t.ask("q-0"), size = whole.bytes.count
        t.expect("a whole answer", true, whole.whole)
        for (n, cut) in [0, 1, 200, size / 2, size - 1, size].enumerated() {
            try await t.cut(after: cut)
            let part = try await t.ask("c-\(n)"), all = part + (try await t.takeUp("c-\(n)", from: part.bytes.count))
            t.expect("cut after \(cut) bytes and taken up", all: [true, true, "computer", 1], [part.bytes.count <= cut, all.bytes == whole.bytes, all.by, try await t.arrived("c-\(n)")])
        }
        var wrong = 0
        for from in stride(from: 0, through: size, by: 97) where try await t.takeUp("c-5", from: from).bytes != whole.bytes.dropFirst(from) { wrong += 1 }
        t.expect("taken up from each 97th byte", 0, wrong)
        let none = try await t.takeUp("c-5", from: size)
        t.expect("nothing is missing", all: [200, 0], [none.status, none.bytes.count])
        t.expect("more than there is", .changed, try await t.takeUp("c-5", from: size + 1).refusal?.why)
        t.expect("asked again", .tell, try await t.ask("c-5").refusal?.repeat)
        t.expect("the sixth last one", .tell, try await t.takeUp("c-0").refusal?.repeat)
        t.expect("the phone has it all", 204, try await t.drop("c-5"))
        t.expect("taken up after that", .tell, try await t.takeUp("c-5").refusal?.repeat)
        t.expect("one that never came", .sendAgain, try await t.takeUp("c-9").refusal?.repeat)

        // A slow line: each try brings only a piece.
        try await t.cut(after: 100)
        var here = try await t.ask("f-1"), asked: [Int] = []
        func taken(_ id: String, _ cut: Int?) async throws -> KeptAnswer.End {
            try await KeptAnswer.takeUp(here.bytes.count) { from in
                asked.append(from)
                if let cut { try await t.cut(after: cut) }
                let piece = try await t.takeUp(id, from: from)
                if let status = piece.status, status != 200 { return .init(bytes: 0, end: .refused(piece.refusal)) }
                here = here + piece
                return .init(bytes: piece.bytes.count, end: here.whole ? .whole : .brokeOff)
            }
        }
        let step = size / 6, end = try await taken("f-1", step)
        t.expect("taken up in pieces", all: [true, true], [end == .whole, here.bytes == whole.bytes])
        t.expect("where each try began", true, asked.count > 1 && zip(asked, asked.dropFirst()).allSatisfy(<))
        try await t.cut(after: 100); here = try await t.ask("f-2"); asked = []
        // When a line ends before the first byte, URLSession asks again by itself, so this try is a whole one.
        t.expect("a line that ends before its first byte", all: [true, true, 1], [try await taken("f-2", 0) == .whole, here.bytes == whole.bytes, asked.count])
        _ = try await t.drop("f-2")
        if case .refused(let r) = try await taken("f-2", nil) { t.expect("a try that is refused", .tell, r?.repeat) } else { t.expect("a try that is refused", true, false) }

        // While it still grows.
        try await t.pace(holds: true); try await t.cut(after: 100)
        let begun = try await t.ask("g-1")
        t.expect("the same while it grows", .wait, try await t.ask("g-1").refusal?.repeat)
        try await t.pace(holds: false)
        t.expect("taken up while it grew", true, try await (begun + t.takeUp("g-1", from: begun.bytes.count)).bytes == whole.bytes)
        try await t.cut(after: 200)
        t.expect("cut without the wish to keep it", false, try await t.ask("n-1", keep: false).whole)
        t.expect("taken up", .tell, try await t.takeUp("n-1").refusal?.repeat)

        // Stop, on the phone and at the computer.
        try await t.pace(holds: true)
        async let first = t.ask("s-1"); try await t.comes("s-1")
        t.expect("Stop on the phone", 204, try await t.drop("s-1"))
        t.expect("the answer that was stopped", false, try await first.whole)
        t.expect("taken up after Stop", .tell, try await t.takeUp("s-1").refusal?.repeat)
        async let second = t.ask("s-2"); try await t.stopThere()
        let got = try await second
        var why = got.refusal?.why
        if why == nil { why = try await t.takeUp("s-2", from: got.bytes.count).refusal?.why }
        t.expect("stopped at the computer", .stoppedThere, why)
    }

    @Test(has("side")) func sideCalls() async throws {
        let t = try PretendTalk("side")
        try await t.comesIn(); try await t.introduces(); try await t.switches(true)
        for purpose in ["small", "warm"] {
            let r = try await t.ask("e-\(purpose)", purpose: purpose)
            t.expect("\(purpose) while the AI gets ready", all: [503, ComputerWhy.gettingReady], [r.status, r.refusal?.why])
        }
        try await t.getsAnAi()
        let live = try await t.live(); try await live.until(.ready)
        let title = try await t.ask("t-1", purpose: "small")
        t.expect("a title", all: [200, true, true], [title.status, title.whole, title.text.lowercased().contains("title")])
        t.expect("read ahead", 200, try await t.ask("t-2", purpose: "warm").status)
        t.expect("a planned task", true, try await t.ask("t-3", purpose: "task").whole)
        try await t.pace(holds: true)
        async let works = t.ask("t-4"); try await t.comes("t-4")
        async let warm = t.ask("t-5", purpose: "warm")
        try await live.until("the turn of the reading ahead") { live.turns.contains { $0.request == "t-5" } ? true : nil }
        async let waits = t.ask("t-6")
        let ahead = try await warm
        t.expect("read ahead when a question has to wait", all: [429, ComputerWhy.tooMany], [ahead.status, ahead.refusal?.why])
        try await t.pace(holds: false)
        t.expect("the two questions", [true, true], [try await works.whole, try await waits.whole])
        t.expect("an id in capitals", 400, try await t.ask("T-7").status)
    }

    @Test(has("folders")) func folders() async throws {
        let t = try PretendTalk("folders")
        try await t.connects()
        let live = try await t.live()
        t.expect("add a folder", .atTheComputer, try await t.call(.addFolder))
        // The page of the new phone is still open there. One thing after the other.
        try await t.intends("yes"); try await t.stepIs("confirm"); try await t.intends("yes")
        let folder = try await live.until("the folder") { try t.computer().state?.folders.first }
        t.expect("the folder", all: ["House papers", 214], [folder.name, folder.files])
        func page(_ after: String?) async throws -> ComputerPage {
            guard case .page(let p) = try await t.call(.list(.init(folder: folder.folder, path: "", find: "bill", after: after))) else { throw PretendTalk.Stuck(description: "no page") }
            return p
        }
        let first = try await page(nil), rest = try await page(first.more)
        t.expect("bills, two pages", all: [200, 11, nil, 211], [first.items.count, rest.items.count, rest.more, Set((first.items + rest.items).map(\.path)).count])
        func open(_ path: String) async throws -> ComputerCallResult { try await t.call(.open(.init(folder: folder.folder, path: path))) }
        func opened(_ path: String) async throws -> ComputerParcel {
            guard case .parcel(let p) = try await open(path) else { throw PretendTalk.Stuck(description: "no parcel") }
            return p
        }
        let file = try await opened("Meter readings.txt"), bytes = try await t.parcel(file.parcel).bytes
        t.expect("a file", all: [Int(file.bytes), file.sha256], [bytes.count, sha256(bytes)])
        t.expect("the same file in two parts", file.sha256, sha256(try await t.parcel(file.parcel, range: "0-99").bytes + t.parcel(file.parcel, range: "100-").bytes))
        t.expect("the phone has it", 204, try await t.parcel(file.parcel, method: "DELETE").status)
        t.expect("the parcel after that", 404, try await t.parcel(file.parcel).status)
        let zip = try await opened("2025")
        t.expect("a folder as a zip", ["2025.zip", zip.sha256], [zip.name, sha256(try await t.parcel(zip.parcel).bytes)])
        for path in ["../a", "/etc/hosts", "No such.pdf"] { t.expect("open \(path)", .notFound, t.why(try await open(path))) }

        let held = (0...200).map { String(format: "Open/%03d.txt", $0) }
        for p in held { try await t.folders("fileIsAdded", ["folder": "own", "path": p, "bytes": 100]) }
        for p in held { try await t.folders("fileIsHeld", ["path": p, "yes": true]) }
        func left(_ r: ComputerCallResult) -> ComputerPage? { if case .page(let p) = r { p } else { nil } }
        let empty = left(try await t.call(.emptyOwnFolder))
        t.expect("empty the own folder, 201 are held", all: [200, true], [empty?.items.count, empty?.more != nil])
        for p in held.dropLast() { try await t.folders("fileIsHeld", ["path": p, "yes": false]) }
        t.expect("delete them, one is held", ["Open/200.txt"], left(try await t.call(.deleteOwn(.init(paths: ["Open"]))))?.items.map(\.path))
        try await t.folders("fileIsHeld", ["path": held[200], "yes": false])
        t.expect("delete the rest", .done, try await t.call(.deleteOwn(.init(paths: ["Open"]))))
        t.expect("remove the folder", .done, try await t.call(.removeFolder(.init(folder: folder.folder))))
        try await live.until("no folder") { try t.computer().state?.folders.isEmpty == true ? true : nil }
        t.expect("its zip", 404, try await t.parcel(zip.parcel).status)
    }

    /// The key is one of the Secure Enclave. It asks for no face here, because nobody is there.
    @Test(has("fetch")) func fetching() async throws {
        let t = try PretendTalk("fetch"), key = try SecureEnclave.P256.Signing.PrivateKey(), otherKey = try SecureEnclave.P256.Signing.PrivateKey()
        try await t.connects()
        t.expect("introduce the key", .done, try await t.introduces(pickKey: key.publicKey.derRepresentation.base64EncodedString()))
        let live = try await t.live()
        func find() async throws -> ComputerCallResult { try await t.call(.find(.init(words: ["contract"], from: nil, to: nil))) }
        guard case .found(let found) = try await find() else { throw PretendTalk.Stuck(description: "nothing found") }
        t.expect("find the contract", ["Rent increase.pdf", "Rental contract 2024.pdf"], found.files.map(\.name))
        func proof(_ file: String, _ key: SecureEnclave.P256.Signing.PrivateKey) throws -> String {
            let text = try #require(ContractRules.pickText(computer: t.met.computer, list: found.list, file: file))
            return try key.signature(for: Data(text.utf8)).derRepresentation.base64EncodedString()
        }
        func take(_ file: String, _ proof: String, list: String? = nil) async throws -> ComputerCallResult { try await t.call(.take(.init(list: list ?? found.list, file: file, proof: proof))) }
        let file = found.files[0].file, other = found.files[1].file
        t.expect("a signature for another file", .pickNotProved, t.why(try await take(file, proof(other, key))))
        t.expect("a signature of another key", .pickNotProved, t.why(try await take(file, proof(file, otherKey))))
        t.expect("no signature", .pickNotProved, t.why(try await take(file, "")))
        t.expect("a list that never was", .expired, t.why(try await take(file, proof(file, key), list: "l-1-999")))
        let signed = try proof(file, key)
        guard case .parcel(let parcel) = try await take(file, signed) else { throw PretendTalk.Stuck(description: "no parcel") }
        t.expect("the picked file", "Rent increase.pdf", parcel.name)
        t.expect("its bytes", parcel.sha256, sha256(try await t.parcel(parcel.parcel).bytes))
        t.expect("the same signature again", .pickNotProved, t.why(try await take(file, signed)))
        try await t.intends("setFetch", ["phone": t.met.phone, "on": false])
        try await live.until("no fetching") { if case .ownThings(let o) = try t.computer().state?.you.may, !o.fetch { true } else { nil } }
        t.expect("the file after fetching was switched off", 404, try await t.parcel(parcel.parcel).status)
        t.expect("find after that", .notAllowed, t.why(try await find()))
    }

    private func moves(_ r: ComputerCallResult) -> ComputerMoves? { if case .moves(let m) = r { m } else { nil } }

    @Test(has("cards")) func cardsAndUndo() async throws {
        let t = try PretendTalk("cards"), file = keep("cards"), keep = ComputerKeep(file)
        defer { try? FileManager.default.removeItem(at: file) }
        try await t.hasPhotos(5)
        let live = try await t.live(), me = try t.met.computer
        try await t.sort("w-1")
        var card = try await live.card("w-1")
        t.expect("the card of a sort", all: [ComputerDeed.move, 5, 5], [card.deed, card.count, card.items.count])
        let behind = moves(try await t.list("w-1"))
        t.expect("everything behind the card", all: [5, "IMG_0001.jpg"], [behind?.count, behind?.moves.first?.from])
        // Auto mode. The folder changes each time between the card and the work.
        var cards = [card]
        while WorkRules.byItself(try keep[me, "w-1"]?.cards ?? [], ok: card.ok) {
            try await t.adds("New \(cards.count).jpg")
            try keep.change(me, "w-1", now: t.now) { $0.cards.append(AnsweredCard(ok: card.ok, byItself: true)) }
            t.expect("yes by itself to card \(cards.count)", .done, try await t.allow("w-1", card.ok, yes: true, rule: true))
            card = try await live.card("w-1", not: Set(cards.map(\.ok))); cards.append(card)
        }
        t.expect("cards of the same work until the person is asked", all: [4, [5, 6, 7, 8], 1], [cards.count, cards.map(\.count), try await t.state().works.count])
        t.expect("the same yes to the card before", .done, try await t.allow("w-1", cards[2].ok, yes: true, rule: true))
        // The computer knows the last 50 answers.
        t.expect("the same yes to the first card", .done, try await t.allow("w-1", cards[0].ok, yes: true, rule: true))
        t.expect("a no to the first card", .changed, t.why(try await t.allow("w-1", cards[0].ok, yes: false)))
        t.expect("the yes of the person", .done, try await t.allow("w-1", card.ok, yes: true))
        let end = try await live.over("w-1").ended, did = try await live.did("w-1")
        t.expect("the end", 8, end?.moved)
        t.expect("its line in the record", all: [8, true, end?.undo], [did.count, did.afterOk, did.did])
        t.expect("Undo is offered", true, WorkRules.mayUndo(did, try await t.state().works, now: Int(did.undoUntil ?? 0) - 1))
        t.expect("Undo", .done, try await t.undo(did.did))
        t.expect("Undo once more", .done, try await t.undo(did.did))

        try await t.sort("w-2"); card = try await live.card("w-2")
        let to = try #require(moves(await t.list("w-2"))?.moves.first?.to)
        try await t.allow("w-2", card.ok, yes: true); try await live.over("w-2")
        try await t.takesAway(to)
        let left = moves(try await t.undo(live.did("w-2").did))
        t.expect("Undo when one is gone", all: [1, to], [left?.count, left?.moves.first?.from])
        try await t.sort("w-3"); try await t.allow("w-3", live.card("w-3").ok, yes: false)
        t.expect("a no", 0, try await live.over("w-3").ended?.moved)
        try await t.sort("w-4"); try await t.allow("w-4", live.card("w-4").ok, yes: true); try await live.over("w-4")
        let late = try await live.did("w-4").did
        try await t.happens("timePasses", ["seconds": 604_800])
        t.expect("Undo after seven days", .expired, t.why(try await t.undo(late)))
        t.expect("what came of the first Undo", .done, try await t.undo(did.did))
    }

    private func reasons(_ w: ComputerWork) -> [String]? { w.tried?.files.map { "\($0.file.path) \($0.why)" } }

    @Test(has("jobs")) func jobs() async throws {
        let t = try PretendTalk("jobs")
        try await t.hasPhotos(48)
        let live = try await t.live()
        try await t.breaks("IMG_0007.jpg", "damaged"); try await t.breaks("IMG_0009.jpg", "tookTooLong")
        try await t.start("w-1", t.smaller(t.photos(1...48)))
        var work = try await live.over("w-1")
        t.expect("48 photos, one damaged and one too slow", all: [46, 48, 46, 2], [work.ended?.count, work.tried?.asked, work.tried?.worked, work.tried?.failed])
        t.expect("which, and why", ["IMG_0007.jpg The file is damaged.", "IMG_0009.jpg It took too long."], work.tried?.files.map { "\($0.file.path) \(ComputerWords.notDone($0.why))" })
        t.expect("the record", 46, try await live.did("w-1").count)
        let again = WorkRules.toTryAgain(work)
        t.expect("Try these again", t.photos(9...9), again)
        try await t.breaks("IMG_0009.jpg", nil); try await t.start("w-2", t.smaller(again)); work = try await live.over("w-2")
        t.expect("the second try", all: [1, 0], [work.tried?.worked, work.tried?.failed])
        var none: ComputerTried?
        if case .tried(let l) = try await t.list("w-2") { none = l }
        t.expect("the list when all worked", ComputerTried(asked: 1, worked: 1, failed: 0, files: [], more: nil), none)

        try await t.adds("Film.mov"); try await t.takesAway("IMG_0002.jpg")
        try await t.start("w-3", t.smaller(t.photos(1...3) + t.picks("Film.mov") + t.photos(1...1))); work = try await live.over("w-3")
        t.expect("a film, a photo that is gone, one twice", all: [4, ["IMG_0002.jpg changed", "Film.mov notThisKind"]], [work.tried?.asked, reasons(work)])

        try await t.breaks("IMG_0005.jpg", "failed")
        try await t.start("w-4", .init(job: .zip(.init(name: "All")), from: t.photos(4...7))); work = try await live.over("w-4")
        t.expect("a zip without a file that cannot be read", all: [1, 3, ["IMG_0005.jpg failed"]], [work.ended?.count, work.tried?.worked, reasons(work)])

        try await t.start("w-5", what: .put(.init(work: "w-2", folder: "f-1", inside: "Small")))
        let card = try await live.card("w-5")
        var inside: String?
        if case .folder(let f) = card.place { inside = f.inside }
        t.expect("the card for putting it into the folder", all: [ComputerDeed.put, 1, "Small"], [card.deed, card.count, inside])
        try await t.folders("diskIsFull", ["yes": true]); try await t.allow("w-5", card.ok, yes: true); work = try await live.over("w-5")
        t.expect("a full disk", all: [ComputerWhy.diskFull, "There is no room at the computer."], [work.failed, work.failed.map(ComputerWords.notDone)])
    }

    /// None of 450 works, and the app ends between two pages. What it knew is gone but for its file, and the computer still has the list.
    @Test(has("lists")) func aLongListAndAnAppThatEnds() async throws {
        let t = try PretendTalk("lists"), file = keep("lists"), all = t.photos(1...450)
        defer { try? FileManager.default.removeItem(at: file) }
        try await t.hasPhotos(450)
        for p in all { try await t.breaks(p.path, "locked") }
        var live = try await t.live()
        let me = try t.met.computer
        try await t.start("w-1", t.smaller(all))
        let shown = try await live.over("w-1")
        t.expect("a job of which none works", all: [ComputerWhy.locked, 0, 450, 200], [shown.failed, shown.tried?.worked, shown.tried?.failed, shown.tried?.files.count])
        try await live.workEnded()
        let newest = try #require(t.computer().ends.keys.max())
        t.book.shown(me, news: newest)
        func ends(_ list: @escaping (String, String?) async throws -> ComputerCallResult) -> WorkEnds { WorkEnds(works: ComputerKeep(file).of(me), now: { t.now }, state: { try await t.state().works }, showList: list) }
        var died = false, pages = 0
        do { _ = try await ends { work, after in pages += 1; if pages == 2 { throw CancellationError() }; return try await t.list(work, after: after) }.fetch("w-1", t.work("w-1")) } catch is CancellationError { died = true }
        var kept = try ComputerKeep(file)[me, "w-1"]
        t.expect("the app ends after the second page", all: [true, 400, false], [died, kept?.tried?.files.count, kept?.whole])
        t.expect("may it say seen", true, try t.computer().seen < newest)
        t.expect("seen, as far as it may", .done, try await t.seen(t.computer().seen))
        var again: Int?
        if case .tried(let page) = try await t.list("w-1") { again = page.files.count }
        t.expect("the list after that", 200, again)

        let third = kept?.tried?.more
        // The app starts again.
        t.book = ComputerBook()
        try await t.paired(t.hello())
        live = try await t.live()
        try await live.workEnded()
        t.book.shown(me, news: newest)
        var asked: [String?] = []
        if try await ends({ work, after in asked.append(after); return try await t.list(work, after: after) }).fetch("w-1", t.work("w-1")) == .here { t.book.stored(me, work: "w-1") }
        kept = try ComputerKeep(file)[me, "w-1"]
        t.expect("only the last page was asked for", [third], asked)
        t.expect("all pages are on the phone", all, kept?.end?.tried?.files.map(\.file))
        t.expect("now it may", newest, try t.computer().seen)
        t.expect("seen", .done, try await t.seen(t.computer().seen))
        t.expect("the state has no such work any more", 0, try await t.state().works.count)
        t.expect("the live line says so too", true, await (try? live.until("a new state") { try t.work("w-1") == nil ? true : nil }) != nil)
        t.expect("the list is gone there", .notFound, t.why(try await t.list("w-1")))
        t.expect("the same work again", .expired, t.why(try await t.start("w-1", t.smaller(all))))
    }

    /// The files behind a card come in pages, and the card changes while the person reads.
    @Test(has("pages")) func aListThatChangesWhileItIsRead() async throws {
        let t = try PretendTalk("pages"), file = keep("pages")
        defer { try? FileManager.default.removeItem(at: file) }
        try await t.hasPhotos(450)
        let live = try await t.live(), me = try t.met.computer
        try await t.sort("w-1")
        let card = try await live.card("w-1"), lists = CardLists { try await t.list($0, after: $1) }
        func next(_ shown: CardList?) async throws -> CardList { try #require(await lists.next("w-1", card, shown)) }
        func answer(_ list: CardList?, _ yes: Bool) async throws -> ComputerCallResult? {
            try await CardAnswers(works: ComputerKeep(file).of(me), now: { t.now }) { try await t.call($0) }.answer("w-1", card, list, yes: yes, byItself: false)
        }
        let first = try await next(nil)
        t.expect("the first page", all: [card.ok, 200, 450, true], [first.ok, first.moves.count, first.count, first.more != nil])
        let whole = try await next(next(first))
        t.expect("all pages", all: [card.ok, 450, nil], [whole.ok, Set(whole.moves.map(\.from)).count, whole.more])
        // A file comes, so the yes makes a new card.
        try await t.adds("New.jpg")
        t.expect("a yes to what was read", .done, try await answer(whole, true))
        let newer = try await live.card("w-1", not: [card.ok])
        t.expect("the next page of the old list", .changed, t.why(try await t.list("w-1", after: first.more)))
        let anew = try await next(first)
        t.expect("the list begins anew", all: [newer.ok, 200, 451], [anew.ok, anew.moves.count, anew.count])
        t.expect("a no with the list of the old card", .changed, try await answer(first, false).flatMap(t.why))
        t.expect("the old card and the list of the new one", .done, try await answer(next(next(anew)), true))
        t.expect("the end", 451, try await live.over("w-1").ended?.moved)
        t.expect("the list after the end", nil, try await lists.next("w-1", card))

        // A job of which the list is read while it goes on.
        try await t.folders("folderIsAdded", ["name": "Party", "photos": 450])
        let party = try #require(await t.state().folders.first { $0.name == "Party" }).folder
        let all = t.photos(1...450).map { ComputerPick(folder: party, path: $0.path) }
        for p in all { try await t.folders("fileIsBroken", ["folder": party, "path": p.path, "why": "locked"]) }
        try await t.pace(holds: true); try await t.start("w-2", t.smaller(all)); try await t.atAFile()
        let early = moves(try await t.list("w-2"))
        t.expect("the list while it goes on", all: [200, 450, true, nil], [early?.moves.count, early?.count, early?.more != nil, early?.ok])
        try await t.pace(holds: false)
        let over = try await live.over("w-2")
        t.expect("its next page after the end", .changed, t.why(try await t.list("w-2", after: early?.more)))
        try ComputerKeep(file).change(me, "w-2", now: t.now) { $0.shown = over; $0.tried = .init(asked: 450, worked: 0, failed: 450, files: [], more: early?.more) }
        var asked: [String?] = []
        let came = try await WorkEnds(works: ComputerKeep(file).of(me), now: { t.now }, state: { try await t.state().works }) { asked.append($1); return try await t.list($0, after: $1) }.fetch("w-2", nil)
        t.expect("the end begins its list anew", all: [true, 4, early?.more, nil], [came == .here, asked.count] + asked.prefix(2).map { $0 as AnyHashable? })
        t.expect("all of it", all, try ComputerKeep(file)[me, "w-2"]?.tried?.files.map(\.file))
    }

    /// A stopped put or sort goes on as the same again.
    @Test(has("again")) func theSameAgainAfterAStop() async throws {
        let t = try PretendTalk("again")
        try await t.hasPhotos(5)
        let live = try await t.live()
        try await t.start("w-1", t.smaller(t.photos(1...5)))
        let made = try #require(await live.over("w-1").ended).files
        func put(_ inside: String) -> ComputerWhat { .put(.init(work: "w-1", folder: "f-1", inside: inside)) }
        func yes(_ work: String) async throws -> Int { let c = try await live.card(work); try await t.allow(work, c.ok, yes: true); return c.count }
        func text(_ w: ComputerWhat?) throws -> String { let e = JSONEncoder(); e.outputFormatting = .sortedKeys; return String(decoding: try e.encode(w), as: UTF8.self) }
        for (name, what) in [("put", put("Small")), ("sort", .sort(.init(folder: "f-1", by: .day)))] {
            let puts = name == "put"
            try await t.pace(holds: true); try await t.start("\(name)-1", what: what); _ = try await yes("\(name)-1"); try await t.atAFile()
            try await t.endsOneFile(); try await t.goesOnToTheNext()
            try await t.stop("\(name)-1")
            let ending = try await live.until("the stop") { try t.work("\(name)-1").flatMap { $0.stopped == nil ? nil : $0 } }
            if ending.stopped?.ending == true { t.expect("\(name): Undo while it is ending", all: [nil, nil], [ending.stopped?.undo, WorkRules.undo(ending)]) }
            try await t.pace(holds: false)
            let work = try await live.over("\(name)-1"), stopped = try #require(work.stopped)
            t.expect("\(name): stopped in the middle", all: [5, true, stopped.undo], [stopped.count + stopped.open, stopped.count > 0 && stopped.open > 0, try await live.did("\(name)-1").did])
            let next = try #require(WorkRules.next(work, what))
            t.expect("\(name): Go on is the same again", try text(what), try text(next))
            try await t.start("\(name)-2", what: next)
            t.expect("\(name): its card has only the rest", stopped.open, try await yes("\(name)-2"))
            let rest = try await live.over("\(name)-2")
            t.expect("\(name): the rest", all: [stopped.open, puts ? stopped.count : nil], [puts ? rest.ended?.count : rest.ended?.moved, rest.ended?.alreadyThere])
            try await t.start("\(name)-3", what: what)
            let end = try await live.over("\(name)-3").ended
            t.expect("\(name): once more", all: [0, puts ? 5 : nil, nil], [puts ? end?.count : end?.moved, end?.alreadyThere, end?.undo])
            if puts { t.expect("in words", "5 files are there already.", end.map(ComputerWords.put)) }
            t.expect("\(name): Undo of the stopped one", .done, try await t.undo(#require(WorkRules.undo(work))))
            t.expect("\(name): Undo of the other", .done, try await t.undo(#require(WorkRules.undo(rest))))
        }
        // One is gone from the own folder, and then all.
        func goes(_ path: String) async throws { try await t.folders("fileIsTakenAway", ["folder": "own", "path": path]) }
        try await goes(made[0].path); try await t.start("w-2", what: put("Two"))
        t.expect("one is gone: the card", 4, try await yes("w-2"))
        try await live.over("w-2"); try await t.start("w-3", what: put("Two"))
        let three = try await live.over("w-3")
        t.expect("the others are there already", all: [0, 4], [three.ended?.count, three.ended?.alreadyThere])
        t.expect("the one that is gone", ["\(made[0].path) changed"], reasons(three))
        for m in made.dropFirst() { try await goes(m.path) }
        try await t.start("w-4", what: put("Four"))
        let four = try await live.over("w-4")
        t.expect("none is there any more", all: [ComputerWhy.changed, 5], [four.failed, reasons(four)?.count])
    }

    private nonisolated final class Watched: ComputerLine {
        let line: any ComputerLine, calls = Mutex<[(String, String)]>([])
        init(_ line: any ComputerLine) { self.line = line }
        func hello() async throws -> ComputerHello? { try await line.hello() }
        func state(_ contract: Int) async throws -> ComputerState? { try await line.state(contract) }
        func call(_ contract: Int, _ call: ComputerCall, id: String) async throws -> ComputerCallResult? {
            let name = switch call { case .start: "start"; case .seen: "seen"; default: "" }
            if !name.isEmpty { calls.withLock { $0.append((name, id)) } }
            return try await line.call(contract, call, id: id)
        }
    }

    /// The computer takes no work before the phone has seen the ends of 20.
    @Test(has("twenty")) func twentyEndsThatWereNotSeen() async throws {
        let t = try PretendTalk("twenty"), folder = keep("twenty")
        defer { try? FileManager.default.removeItem(at: folder) }
        try await t.hasPhotos(30)
        let store = try await t.stored(folder), live = try await t.live(), me = try t.met.computer
        defer { try? store.disconnect(me) }
        for n in 1...19 { try await t.start("e-\(n)", t.smaller(t.photos(n...n))); try await live.over("e-\(n)") }
        try await t.pace(holds: true)
        for n in 20...24 { t.expect("work \(n)", nil, t.why(try await t.start("e-\(n)", t.smaller(t.photos(n...n))))) }
        t.expect("a sixth open one", .tooMany, t.why(try await t.start("e-25", t.smaller(t.photos(25...25)))))
        t.expect("the state has all, open ones first", (Array(20...24) + Array(1...19)).map { "e-\($0)" }, try await t.state().works.map(\.work))
        try await t.pace(holds: false); for n in 20...24 { try await live.over("e-\(n)") }
        try await live.workEnded(24)
        let newest = try #require(t.computer().ends.keys.max()), pairing = try #require(store.book[me]).pairing
        let line = Watched(try #require(PlainLine(door: t.door).with(try t.met.key)))
        let starts = WorkStarts(store: store, computer: me, pairing: pairing, contract: t.contract, line: line, now: { Int(Date().timeIntervalSince1970) })
        let one = ComputerStart(work: "w-1", what: .job(t.smaller(t.photos(26...26))))
        try t.heard(store, live, shown: 0)
        t.expect("a start before the ends were shown", .endsNotSeen, try await starts.start(one).flatMap(t.why))
        try t.heard(store, live, shown: newest); line.calls.withLock { $0 = [] }
        var taken = false
        if case .work = try await starts.start(one) { taken = true }
        t.expect("a start after that", true, taken)
        let calls = line.calls.withLock { $0 }
        t.expect("what went out", all: [["start", "seen", "start"], 1], [calls.map(\.0), Set(calls.filter { $0.0 == "start" }.map(\.1)).count])
        t.expect("the ends are on the phone", 24, try (1...24).filter { try store.works(me, pairing)["e-\($0)"]?.whole == true }.count)
        t.expect("and gone there", ["w-1"], try await t.state().works.map(\.work))
    }

    /// The look at the start of the app, over the plain line and with the key of the store.
    @Test(has("wakes")) func theAppStartsAgain() async throws {
        let t = try PretendTalk("wakes"), folder = keep("wakes"), all = t.photos(1...250)
        defer { try? FileManager.default.removeItem(at: folder) }
        try await t.hasPhotos(250)
        for p in all { try await t.breaks(p.path, "locked") }
        let live = try await t.live(), me = try t.met.computer
        _ = try await t.stored(folder)
        try await t.start("w-1", t.smaller(all)); try await live.over("w-1")
        try await t.breaks("IMG_0001.jpg", nil); try await t.start("w-2", t.smaller(t.photos(1...1))); try await live.over("w-2")
        try await live.workEnded(2)
        let newest = try #require(t.computer().ends.keys.max())
        try t.heard(ComputerStore(folder), live, shown: newest)
        let store = ComputerStore(folder), door = t.door
        defer { try? store.disconnect(me) }
        t.expect("before the look", all: [true, 2], [try #require(store.book[me]).seen < newest, try await t.state().works.count])
        try await ComputerCatchUp.run(store, now: { Int(Date().timeIntervalSince1970) }, line: { PlainLine(door: door).with($1) })
        let known = try #require(ComputerStore(folder).book[me])
        t.expect("seen and confirmed, on the disk", [newest, newest, 0], [known.seen, known.confirmed, known.ends.count])
        let disk = ComputerStore(folder), works = disk.works(me, known.pairing)
        t.expect("the end that did not work, on the disk", all, try works["w-1"]?.end?.tried?.files.map(\.file))
        t.expect("and the other", 1, try works["w-2"]?.end?.tried?.worked)
        t.expect("they are gone there", 0, try await t.state().works.count)
    }

    @Test(has("joins")) func joining() async throws {
        let t = try PretendTalk("joins")
        try await t.hasPhotos(1)
        let live = try await t.live()
        func join(_ from: [ComputerPick]) -> ComputerWhatJobInner { .init(job: .joinPdfs(.init(name: "All")), from: from) }
        for path in ["One.pdf", "Two.pdf", "Three.pdf"] { try await t.adds(path) }
        try await t.breaks("Two.pdf", "locked")
        let job = join(t.picks("One.pdf", "Two.pdf", "IMG_0001.jpg", "Three.pdf"))
        try await t.start("w-1", job)
        var work = try await live.over("w-1")
        t.expect("four files, two in the way", all: [true, 4, 0, 2], [work.failed != nil, work.tried?.asked, work.tried?.worked, work.tried?.failed])
        t.expect("which", ["Two.pdf locked", "IMG_0001.jpg notThisKind"], reasons(work))
        t.expect("nothing was made", [], try await t.own().map(\.path))
        let fine = WorkRules.withoutThoseInTheWay(work, job)
        t.expect("Start without them", t.picks("One.pdf", "Three.pdf"), fine)
        try await t.start("w-2", join(fine)); work = try await live.over("w-2")
        t.expect("one PDF of the others", all: [1, 2, ["All.pdf"]], [work.ended?.count, work.tried?.worked, try await t.own().map(\.path)])
        t.expect("what it has lost", [.chapters, .formFields], LeftBehind.read(work.ended?.leftBehind))
        try await t.start("w-3", join(t.picks("One.pdf", "One.pdf")))
        t.expect("one PDF twice", 2, try await live.over("w-3").tried?.asked)
        try await t.breaks("Three.pdf", "hiddenLayers"); try await t.start("w-4", join(t.picks("One.pdf", "Three.pdf")))
        t.expect("switched off layers", .hiddenLayers, try await live.over("w-4").failed)
    }

    @Test(has("looks")) func looking() async throws {
        let t = try PretendTalk("looks")
        try await t.hasPhotos(1)
        let join = ComputerJob.joinPdfs(.init(name: "All"))
        var answers: [ComputerCallResult] = []
        let ahead = LookAhead { let a = try await t.call($0); answers.append(a); return a }
        func look(_ paths: String..., job: ComputerJob? = nil) async throws -> [BeforeStart]? {
            try await ahead.into(.init(job: job ?? join, from: paths.map { ComputerPick(folder: "f-1", path: $0) }), can: t.state().can)
        }
        func has(_ path: String, _ parts: [String]) async throws { try await t.folders("fileHas", ["folder": "f-1", "path": path, "parts": parts]) }
        for path in ["Plain.pdf", "Usual.pdf", "Signed.pdf", "Locked.pdf"] { try await t.adds(path) }
        try await has("Plain.pdf", []); try await has("Signed.pdf", ["signatures"]); try await t.breaks("Locked.pdf", "locked")
        let usual = BeforeStart.willLose([.chapters, .formFields]), signed = BeforeStart.willLose([.signatures])
        t.expect("three PDFs that can be read", [usual, .nothingIsLost, signed], try await look("Usual.pdf", "Plain.pdf", "Signed.pdf"))
        t.expect("three in the way", [.inTheWay(.locked), .inTheWay(.notThisKind), .inTheWay(.changed)], try await look("Locked.pdf", "IMG_0001.jpg", "Gone.pdf"))
        try await t.folders("fileIsAdded", ["folder": "f-1", "path": "Large.pdf", "bytes": 2_000_000_000])
        t.expect("no time for a large one and those behind it", [usual, .notKnown, .notKnown], try await look("Usual.pdf", "Large.pdf", "Locked.pdf"))
        t.expect("the same PDF twice, to split", [usual, usual], try await look("Usual.pdf", "Usual.pdf", job: .splitPdf(.init(pages: ["1"]))))
        try await t.adds("Burst.heic"); try await has("Burst.heic", ["otherPictures"])
        for (name, job) in [("smaller", .smallerPhotos(.init(side: 1600))), ("turned", .turnPhotos(.init(degrees: 90))), ("as JPEG", .photosTo(.init(format: "jpeg")))] as [(String, ComputerJob)] {
            t.expect("a burst, a photo and a PDF, \(name)", [.willLose([.otherPictures]), .nothingIsLost, .inTheWay(.notThisKind)], try await look("Burst.heic", "IMG_0001.jpg", "Plain.pdf", job: job))
        }
        t.expect("a look changes and keeps nothing", [0, 0], [try await t.state().works.count, try await t.own().count])
        try await t.pace(holds: true, look: 50)
        t.expect("the time for a look is up", [.notKnown, .notKnown], try await look("Usual.pdf", "Plain.pdf"))
        try await t.pace(holds: false)
        func raw(_ folder: String, _ count: Int) async throws -> ComputerCallResult {
            try await t.call(.lookInto(.init(job: join, from: Array(repeating: ComputerPick(folder: folder, path: "Plain.pdf"), count: count))))
        }
        t.expect("a folder that is not there", .notFound, t.why(try await raw("f-99", 1)))
        t.expect("501 files", .tooMany, t.why(try await raw("f-1", 501)))

        // A second look while the first one runs.
        try await t.pace(holds: true)
        answers = []
        async let first = look("Usual.pdf"); try await t.atAFile()
        async let second = look("Signed.pdf")
        t.expect("the first of two looks", nil, try await first)
        t.expect("what the computer said to it", .expired, answers.first.flatMap(t.why))
        try await t.pace(holds: false)
        t.expect("the second of two looks", [signed], try await second)

        // A slow look, and a start that does not wait for it.
        try await t.pace(holds: true)
        answers = []
        async let slow = look("Plain.pdf"); try await t.atAFile()
        let live = try await t.live()
        t.expect("a start beside a look", nil, t.why(try await t.start("w-1", .init(job: join, from: t.picks("Signed.pdf")))))
        t.expect("the slow look is still open", 0, answers.count)
        try await t.pace(holds: false)
        t.expect("a slow look", [.nothingIsLost], try await slow)
        t.expect("the work says the same as the look", [.signatures], LeftBehind.read(try await live.over("w-1").ended?.leftBehind))
        try await t.pace(holds: true)
        async let paused = look("Plain.pdf"); try await t.atAFile(); try await t.intends("pause", ["length": "hour"])
        t.expect("a pause during a look", [.notKnown], try await paused)
        try await t.intends("goOn"); try await t.pace(holds: false)

        // The new reasons, in a work.
        try await t.adds("Empty.zip"); try await t.adds("Full.zip"); try await t.breaks("Empty.zip", "nothingInside"); try await t.breaks("Full.zip", "tooMany")
        try await t.start("w-2", .init(job: .unzip, from: t.picks("Empty.zip", "Full.zip")))
        let work = try await live.over("w-2")
        t.expect("two zips that give nothing", ["There is no file in it.", "There are too many files in it."], work.tried?.files.map { ComputerWords.notDone($0.why) })
        try await t.breaks("Plain.pdf", "noSuchPages"); try await t.start("w-3", .init(job: .splitPdf(.init(pages: ["9"])), from: t.picks("Plain.pdf")))
        let split = try await live.over("w-3")
        t.expect("pages that are not there", ["It does not have all of these pages."], split.tried?.files.map { ComputerWords.notDone($0.why) })
        t.expect("Try these again", [], WorkRules.toTryAgain(work) + WorkRules.toTryAgain(split))
        func left(_ work: String, _ paths: [ComputerPick]) async throws -> [LeftBehind] { try await t.start(work, t.smaller(paths)); return LeftBehind.read(try await live.over(work).ended?.leftBehind) }
        let burst = try await left("w-4", t.picks("IMG_0001.jpg", "Burst.heic")), usually = try await left("w-5", t.picks("IMG_0001.jpg"))
        t.expect("what new photos have lost, with a burst and without", [[.otherPictures], []], [burst, usually])
    }

    @Test(has("stops")) func stopping() async throws {
        let t = try PretendTalk("stops")
        try await t.hasPhotos(5)
        let live = try await t.live()
        try await t.sort("w-1")
        let card = try await live.card("w-1")
        try await t.pace(holds: true); try await t.allow("w-1", card.ok, yes: true); try await t.atAFile()
        t.expect("stop in the middle of a move", .done, try await t.stop("w-1"))
        var stopped = try await live.until("the stop") { try t.work("w-1")?.stopped }
        t.expect("it is ending", all: [true, 0, 5, false, nil], [stopped.ending, stopped.count, stopped.open, try t.work("w-1").map(WorkRules.isOver), stopped.undo])
        t.expect("the same folder while it is ending", .busy, t.why(try await t.sort("w-2")))
        try await t.pace(holds: false)
        stopped = try #require(await live.over("w-1").stopped)
        t.expect("the last file has arrived", all: [nil, 1, 4], [stopped.ending, stopped.count, stopped.open])
        let did = try await live.did("w-1")
        t.expect("Undo is offered", true, WorkRules.mayUndo(did, try t.computer().state?.works ?? [], now: Int(did.undoUntil ?? 0) - 1))
        t.expect("the state says the same Undo", did.did, try t.work("w-1").flatMap(WorkRules.undo))
        t.expect("Undo", .done, try await t.undo(did.did))
        t.expect("the refused work once more", nil, t.why(try await t.sort("w-2")))
        try await t.allow("w-2", live.card("w-2").ok, yes: false); try await live.over("w-2")

        // One did not work, one is done, one is under way.
        try await t.breaks("IMG_0001.jpg", "damaged"); try await t.pace(holds: true)
        let job = t.smaller(t.photos(1...5))
        try await t.start("w-3", job); try await t.atAFile()
        for _ in 1...2 { try await t.endsOneFile(); try await t.goesOnToTheNext() }
        try await t.stop("w-3")
        let work = try await live.over("w-3")
        stopped = try #require(work.stopped)
        t.expect("a job stopped in its third photo", all: [1, 3, 5, 1, 1], [stopped.count, stopped.open, work.tried?.asked, work.tried?.worked, work.tried?.failed])
        let open = WorkRules.toGoOn(work, job)
        t.expect("Go on takes only what was never tried", t.photos(3...5), open)
        try await t.pace(holds: false); try await t.start("w-4", t.smaller(open))
        t.expect("the rest", 3, try await live.over("w-4").ended?.count)
        t.expect("no photo was made twice", 4, try await t.ownFiles())

        // A PDF of which one part is there, stopped at the computer.
        try await t.adds("Book.pdf"); try await t.pace(holds: true)
        let split = ComputerWhatJobInner(job: .splitPdf(.init(pages: (1...8).map { "\($0)" })), from: t.picks("Book.pdf"))
        try await t.start("w-5", split); try await t.atAFile()
        try await t.endsOneFile()
        t.expect("one part is there", 5, try await t.ownFiles())
        try await t.goesOnToTheNext()
        try await t.stopThere()
        let half = try await live.over("w-5")
        stopped = try #require(half.stopped)
        t.expect("a split stopped at the computer", all: [true, 0, 1], [stopped.there, stopped.count, stopped.open])
        t.expect("no part of it stays", 4, try await t.ownFiles())
        t.expect("Go on takes the whole PDF", t.picks("Book.pdf"), WorkRules.toGoOn(half, split))
    }

    @Test(has("codes")) func wrongCodes() async throws {
        let t = try PretendTalk("codes"), right = try await t.code()
        var came: [Refusal.Code?] = []
        for _ in 1...5 { came.append(await t.meet("222222222222")) }
        t.expect("five wrong codes", Array(repeating: .typeAgain, count: 5), came)
        t.expect("the right one after that", .askForNew, await t.meet(right))
        try await t.stepIs("tooManyTries"); try await t.intends("yes")
        let new = try await t.shownCode()
        t.expect("the old one", .lookForNew, await t.meet(right))
        t.expect("the new one", nil, await t.meet(new))
    }

    /// This phone in the words of the older contracts, at a computer of today.
    @Test(has("older")) func anOlderPhone() async throws {
        let t = try PretendTalk("older")
        try await t.hasPhotos(5)
        try await t.breaks("IMG_0002.jpg", "damaged")
        for older in 1...2 {
            t.contract = older
            let live = try await t.live(), job = "j-\(older)", sort = "s-\(older)"
            try await t.start(job, t.smaller(t.photos(1...5)))
            let work = try await live.over(job)
            t.expect("contract \(older): one of 5 damaged", all: [ComputerWhy.failed, nil], [work.failed, work.tried])
            t.expect("contract \(older): the list", .notFound, t.why(try await t.list(job)))
            t.expect("contract \(older): how much was done", 4, try await live.did(job).count)
            let file = keep("older-\(older)"), ends = WorkEnds(works: ComputerKeep(file).of(try t.met.computer), now: { t.now }, state: { throw PretendTalk.Stuck(description: "asked") }) { _, _ in throw PretendTalk.Stuck(description: "asked") }
            t.expect("contract \(older): the end is whole at once", .here, try await ends.fetch(job, work))
            try FileManager.default.removeItem(at: file)
            try await t.sort(sort)
            let card = try await live.card(sort)
            try await t.pace(holds: true); try await t.allow(sort, card.ok, yes: true); try await t.atAFile(); try await t.stop(sort)
            let stopped = try await live.until("the stop") { try t.work(sort)?.stopped }
            t.expect("contract \(older): stopped", nil, stopped.ending)
            t.expect("contract \(older): the same folder at once", .changed, t.why(try await t.sort("a-\(older)")))
            try await t.pace(holds: false)
            t.expect("contract \(older): Undo", .done, try await t.undo(live.did(sort).did))
        }
    }

    @Test(has("nobody")) func nobodyTurnedItsAiOn() async throws {
        let t = try PretendTalk("nobody")
        try await t.happens("hotspot"); try await t.comesIn(); try await t.introduces()
        t.expect("the AI", .notTurnedOn, try await t.state().ai.state)
        let live = try await t.live(); try await live.until(.noAi)
        t.expect("who answers instead", .ownAi, try t.stands().question)
        let r = try await t.ask("q-1")
        t.expect("a question all the same", all: [409, ComputerWhy.nobody], [r.status, r.refusal?.why])
        t.contract = 1
        t.expect("the AI in contract 1", .nobody, try await t.state().ai.state)
    }

    /// Somebody at the computer switches an AI off for this phone, and on again.
    @Test(has("switches")) func anAiIsSwitchedOff() async throws {
        let t = try PretendTalk("switches")
        try await t.comesIn(); try await t.introduces(); try await t.switches(true)
        var live = try await t.live()
        func getsReady() throws -> Bool? { if case .gettingReady = try t.stands() { true } else { nil } }
        try await live.until("getting ready", getsReady)
        func said(_ got: PretendTalk.Got) -> [AnyHashable?] { [got.status, got.refusal?.why, got.refusal?.repeat] }
        let off: [AnyHashable?] = [409, ComputerWhy.switchedOff, Refusal.Repeat.tell]
        // Nobody had it, so it does not count.
        async let waited = t.ask("w-1"); try await t.comes("w-1"); try await t.switches(false)
        t.expect("a question that waited until the AI is ready", all: off, said(try await waited))
        try await live.until(.switchedOff)
        t.expect("who answers instead", .ownAi, try t.stands().question)
        t.expect("did it come", .sendAgain, try await t.takeUp("w-1").refusal?.repeat)
        t.expect("the same question while it is off", all: off, said(try await t.ask("w-1")))
        let news = try await live.switchedOff(nil)
        try await live.until("the state after it") { try (t.computer().state?.news ?? 0) >= news.n ? true : nil }
        t.expect("is it still news", true, ContractRules.isStillNews(news, try t.computer().state))
        for older in 1...2 { t.contract = older; t.expect("the AI in contract \(older)", .nobody, try await t.state().ai.state) }
        t.contract = 3; try await t.switches(true)
        try await live.until("getting ready again", getsReady)
        t.expect("is it news when it is on again", false, ContractRules.isStillNews(news, try t.computer().state))
        // The phone was away, and it was off and on again. Whatever else there is comes before the pause.
        live = try await t.live(); try await t.call(.pauseForMe(.init(on: true))); try await live.until(.paused(until: nil))
        t.expect("news for a phone that comes back", 0, live.news.count)
        try await t.call(.pauseForMe(.init(on: false))); try await t.getsAnAi(); try await live.until(.ready)
        t.expect("the same question when it is on again", true, try await t.ask("w-1").whole)
        t.expect("a question without an id", all: [400, ComputerWhy.idMissing, nil], said(try await t.ask(nil)))

        // One is in the middle of its answer, and one waits for its turn.
        try await t.pace(holds: true); try await t.cut(after: 100)
        let begun = try await t.ask("m-1")
        async let next = t.ask("m-2"); try await t.comes("m-2")
        try await live.until("its turn") { live.turns.contains { $0.request == "m-2" } ? true : nil }
        try await t.switches(false)
        t.expect("the one that waited for its turn", all: off, said(try await next))
        let rest = try await t.takeUp("m-1", from: begun.bytes.count)
        t.expect("what came of the other one", all: [100, 200, true, false], [begun.bytes.count, rest.status, !rest.bytes.isEmpty, (begun + rest).whole])
        t.expect("and then", all: off, said(try await t.takeUp("m-1", from: begun.bytes.count + rest.bytes.count)))
        t.expect("the same id after a part of the answer", .tell, try await t.ask("m-1").refusal?.repeat)
        let came = try await t.takeUp("m-2").refusal?.repeat
        try await t.pace(holds: false); try await t.switches(true); try await live.until(.ready)
        t.expect("the one that waited for its turn: did it come, and the same id again", all: [Refusal.Repeat.sendAgain, true], [came, try await t.ask("m-2").whole])
        t.expect("asked again with a new id", true, try await t.ask("m-3").whole)

        // A service beside it.
        try await t.addsAService()
        let service = try await live.until("the service") { try t.computer().state?.services.first }.service, named = "service/\(service)"
        var by: [String?] = []
        for (n, of) in ["answers", named, "computer"].enumerated() { by.append(try await t.ask("s-\(n)", of: of).by) }
        t.expect("who answers", [named, named, "computer"], by)
        try await t.switches(false); let own = try await live.switchedOff(nil)
        t.expect("the AI of the computer is off", all: off, said(try await t.ask("s-3", of: "computer")))
        t.expect("and the service answers", named, try await t.ask("s-3").by)
        try await t.switches(false, service: service); try await live.until(.switchedOff)
        let gone = try await live.switchedOff(service)
        t.expect("its name", "Fernwood AI", { () -> String? in if case .switchedOff(let it) = gone.news { it.name } else { nil } }())
        t.expect("a question that names it", all: off, said(try await t.ask("s-4", of: named)))
        try await t.switches(true, service: service); try await live.until(.ready)
        t.expect("which is still news", [true, false], try [own, gone].map { ContractRules.isStillNews($0, try t.computer().state) })
        // Nothing else in the state changes with it, because the service answers all the time.
        try await t.switches(true); try await live.until("its own AI is on again") { try t.computer().state?.ai.computerSwitchedOff == nil ? true : nil }
        t.expect("is it still news when it is on again beside a service", false, ContractRules.isStillNews(own, try t.computer().state))
        t.expect("who answers all the time", .service(.init(service: service)), try t.computer().state?.ai.answers)
        try await t.switches(false); try await live.until("its own AI is off again") { try t.computer().state?.ai.computerSwitchedOff }
        let number = try #require(Int(service))
        try await t.happens("serviceStops", ["service": number, "why": "noCredit"]); try await live.until(.noAi)
        t.expect("a service that has stopped", all: [502, ComputerWhy.serviceEnded, Refusal.Repeat.tell], said(try await t.ask("s-4", of: named)))
        try await t.intends("removeService", ["service": number]); try await t.intends("yes")
        try await live.until("no service") { try t.computer().state?.services.isEmpty == true ? true : nil }
        t.expect("a service that was removed", all: [409, ComputerWhy.changed, Refusal.Repeat.takeState], said(try await t.ask("s-4", of: named)))
        t.expect("none of them counted", .sendAgain, try await t.takeUp("s-4").refusal?.repeat)
    }

    /// Real older programs, and this phone as it is.
    @Test(has("contract1")) func aComputerWithContract1() async throws { _ = try await anOlderComputer("contract1", 1) }
    @Test(has("contract2")) func aComputerWithContract2() async throws {
        let t = try await anOlderComputer("contract2", 2)
        try await t.pace(holds: false); try await t.folders("folderIsAdded", ["name": "Holiday", "photos": 5])
        let live = try await t.live(), job = t.smaller(t.photos(1...5))
        let looks = try await LookAhead { _ in throw CancellationError() }.into(.init(job: .joinPdfs(.init(name: "All")), from: t.picks("One.pdf")), can: t.state().can)
        t.expect("a look, without asking", [.notKnown], looks)
        try await t.start("w-1", job)
        var work = try await live.over("w-1")
        t.expect("five photos", all: [5, nil], [work.ended?.count, work.tried])
        try await t.pace(holds: true); try await t.start("w-2", job)
        try await live.until("the work") { try t.work("w-2")?.state == .going ? true : nil }
        try await t.stop("w-2"); try await t.pace(holds: false)
        work = try await live.over("w-2")
        t.expect("Go on only when nothing was tried", work.stopped?.open == 5 ? 5 : 0, WorkRules.toGoOn(work, job).count)
        try await t.sort("w-3"); try await t.allow("w-3", live.card("w-3").ok, yes: true)
        t.expect("a sort", 5, try await live.over("w-3").ended?.moved)
        t.expect("Undo", .done, try await t.undo(live.did("w-3").did))
    }

    private func anOlderComputer(_ name: String, _ number: Int) async throws -> PretendTalk {
        let t = try PretendTalk(name)
        try await t.comesIn()
        t.expect("the common contract", .use(number), ContractRules.common(phone: ContractRules.speaks, computer: try await t.hello().contract))
        t.contract = number
        t.expect("introduce with words it may not know", .done, try await t.introduces())
        try await t.getsAnAi()
        let live = try await t.live(); try await live.until(.ready)
        let answer = try await t.ask("q-1")
        t.expect("a question", all: [true, "computer"], [answer.whole, answer.by])
        t.expect("the same question again", .tell, try await t.ask("q-1").refusal?.repeat)
        t.expect("pause for me", .done, try await t.call(.pauseForMe(.init(on: true)))); try await live.until(.paused(until: nil))
        t.expect("go on", .done, try await t.call(.pauseForMe(.init(on: false)))); try await live.until(.ready)
        return t
    }
}
