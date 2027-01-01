import CryptoKit
import Foundation
import Synchronization
import Testing
@testable import Caboose

/// What the app does with computers over the real line: two pretend computers of the desktop project, started with `--line 0`, which CI does not
/// have. Their windows stand in `.scratch/pretend-computer.json` as `line` and `line2`. Each talk needs two that nobody
/// is connected with, so it runs alone. The Android app has the same talks.
@MainActor @Suite(.serialized, .timeLimit(.minutes(10))) final class RealLineTalkTests {
    /// The window of a computer: what a person does there.
    private struct Window {
        let at: String
        private func ask(_ path: String, _ body: String? = nil) async throws -> JSON? {
            var r = URLRequest(url: try #require(URL(string: "\(at)/api/\(path)")))
            if let body { r.httpMethod = "POST"; r.httpBody = Data(body.utf8); r.setValue("application/json", forHTTPHeaderField: "Content-Type") }
            let (data, response) = try await URLSession.shared.data(for: r), code = (response as? HTTPURLResponse)?.statusCode ?? 0
            #expect((200..<300).contains(code), "\(path) \(body ?? "") gave \(code)")
            return JSON.parse(String(decoding: data, as: UTF8.self))
        }
        func intends(_ kind: String, _ more: String = "") async throws { _ = try await ask("intent", #"{"kind":"\#(kind)"\#(more)}"#) }
        func happens(_ kind: String, _ more: String = "") async throws { _ = try await ask("happen", #"{"kind":"\#(kind)"\#(more)}"#) }
        /// What somebody does with the folders, without the way through the window.
        func files(_ kind: String, _ more: String) async throws { _ = try await ask("door/folders", #"{"kind":"\#(kind)"\#(more)}"#) }
        /// A file on its way stops after its first piece, or goes on.
        func holds(_ yes: Bool) async throws { _ = try await ask("door/pace", yes ? #"{"holds":true}"# : "{}") }
        func isAtAFile() async throws { _ = try await RealLineTalkTests.soon { try await ask("door/folders") == .bool(true) ? true : nil } }
        private func step(_ name: String) async throws -> JSON? { try await ask("view")?["flow"]?["step"]?[name] }
        func square() async throws -> String {
            try await intends("addPhone")
            return try await RealLineTalkTests.soon { try await step("link")?.text.flatMap { $0.isEmpty ? nil : $0 } }
        }
        func words() async throws -> [String] { try await RealLineTalkTests.soon { try await step("words")?.items?.compactMap(\.text) } }
        func confirms() async throws { _ = try await RealLineTalkTests.soon { try await step("kind")?.text == "confirm" ? true : nil }; try await intends("yes") }
        func addsAService() async throws {
            try await intends("addService"); try await intends("moreBrands"); try await intends("pickBrand", #","id":"fernwood""#); try await intends("tryKey", #","key":"fw-example-key""#)
            try await happens("timePasses", #","seconds":10"#); _ = try await RealLineTalkTests.soon { try await step("kind")?.text == "works" ? true : nil }; try await intends("yes")
        }
        func isPriyas() async throws { try await intends("join", #","name":"Priya","firstName":null,"may":{"kind":"ownThings","fetch":false},"leaves":false"#) }
        func cannotUse() async throws -> [String] { (try await ask("view")?["phones"]?.items?.first?["cannotUse"]?.items ?? []).compactMap(\.text) }
        func phone() async throws -> Int { try #require(try await ask("view")?["phones"]?.items?.first?["id"]?.count) }
    }
    private struct Hand: PickKey {
        let key = P256.Signing.PrivateKey()
        func open(_ computer: ComputerId) async -> String? { key.publicKey.derRepresentation.base64EncodedString() }
        func kept(_ computer: ComputerId) async -> KeptPickKey? { .init(key: await open(computer)) }
        func sign(_ text: String, _ computer: ComputerId, _ reads: ComputerPageWords.Line) async -> String? { try? key.signature(for: Data(text.utf8)).derRepresentation.base64EncodedString() }
    }
    private struct Late: Error {}
    private static func soon<T>(_ look: () async throws -> T?) async throws -> T {
        let end = ContinuousClock.now + .seconds(60)
        while ContinuousClock.now < end { if let it = try await look() { return it }; try await Task.sleep(for: .milliseconds(50)) }
        throw Late()
    }

    private nonisolated final class Drawer: Sendable {
        let keys = Mutex<[String: String]>([:])
        var box: ComputerKeys {
            ComputerKeys(save: { key, id in self.keys.withLock { $0[id] = key } }, look: { id in self.keys.withLock { $0[id] }.map { .text($0) } ?? .gone },
                         all: { self.keys.withLock { Array($0.keys) } }, remove: { id in self.keys.withLock { $0[id] = nil } })
        }
    }
    private let folder = URL.temporaryDirectory.appending(path: "line-talk-\(UUID().uuidString)")
    private let lines = RealLines(model: "iPhone 18 Pro")
    private lazy var store = ComputerStore(folder, keys: Drawer().box)
    deinit { lines.away(); try? FileManager.default.removeItem(at: folder) }
    private func now() -> Int { Int(Date().timeIntervalSince1970) }
    private func says(_ what: String) { print("TALK \(what)") }

    private func pairing() -> ComputerPairing { ComputerPairing(store, lines, line: { [lines] in lines.line($0, $1) }, now: { Int(Date().timeIntervalSince1970) }) }
    private func ends(_ pairing: ComputerPairing, _ square: String, _ there: () async throws -> Void) async throws -> ComputerPairing.Step {
        let run = Task { await pairing.run(square) }
        _ = try await Self.soon { switch pairing.step { case .words, .not, .connected: true; default: nil } }
        if case .words = pairing.step { try await there() }
        await run.value
        return pairing.step
    }
    private func not(_ square: String, _ there: () async throws -> Void = {}) async throws -> NotConnected? {
        if case .not(let why) = try await ends(pairing(), square, there) { why } else { nil }
    }
    private func connects(_ w: Window, _ square: String? = nil, old: Bool = false) async throws -> ComputerId {
        let p = pairing()
        let code = if let square { square } else { try await w.square() }
        let end = try await ends(p, code) {
            guard case .words(_, let words, _) = p.step else { throw Late() }
            #expect(try await w.words() == words); try await w.intends("yes"); if old { try await w.isPriyas() }
        }
        guard case .connected(let id, _, _) = end else { Issue.record("\(end)"); throw Late() }
        return id
    }
    private func desk(_ id: ComputerId) -> ComputerDesk { ComputerDesk(store, id, line: { [lines] in lines.line($0, $1) }, now: { Int(Date().timeIntervalSince1970) }) }

    /// It counts each question that goes out.
    @MainActor private final class Known: ComputerLine, ComputerChanges {
        let line: any ComputerLine & ComputerChanges
        private(set) var asked: [String] = []
        init(_ line: any ComputerLine & ComputerChanges) { self.line = line }
        @MainActor func changed() async throws { try await line.changed() }
        @MainActor func live(_ contract: Int, after: Int, heard: @escaping @MainActor (ComputerLive) async throws -> Void) async throws { try await line.live(contract, after: after, heard: heard) }
        @MainActor func hello() async throws -> ComputerHello? { try await line.hello() }
        @MainActor func state(_ contract: Int) async throws -> ComputerState? { try await line.state(contract) }
        @MainActor func call(_ contract: Int, _ call: ComputerCall, id: String) async throws -> ComputerCallResult? { try await line.call(contract, call, id: id) }
        @MainActor func lets(_ contract: Int, _ question: ComputerId) async throws { try await line.lets(contract, question) }
        @MainActor func question(_ contract: Int, _ id: ComputerId, _ body: String?, from: Int, for use: AskFor, take: @escaping @MainActor (Data) async throws -> Void) async throws -> Bool? {
            if body != nil { asked.append(id) }
            return try await line.question(contract, id, body, from: from, for: use, take: take)
        }
    }

    /// The chat over the real line. It breaks before the first byte and in the middle, and each question is answered once.
    @Test(.enabled(if: PretendTalk.at("line2") != nil, "No pretend computers for line and line2 in .scratch/pretend-computer.json")) func aChatOverTheLine() async throws {
        let one = Window(at: try #require(PretendTalk.at("line")).window)
        lines.front(); let id = try await connects(one)
        guard case .text(let key) = try store.key(id), let real = lines.line(id, key) as? any ComputerLine & ComputerChanges, let other = lines.line(id, key) else { Issue.record("no line"); return }
        let line = Known(real), desk = ComputerDesk(store, id, line: { _, _ in line }, now: { Int(Date().timeIntervalSince1970) }), page = Task { await desk.watch() }
        defer { page.cancel() }
        let server = Server(url: ComputerAsServer.url(id), key: "", name: "Studio", desks: { _ in desk }), begun = Watched(0)
        func chat() async throws -> String {
            var out = ""
            for try await e in server.chat(ChatRequest(model: "answers", messages: [Prompt.message(.user, "Pack for three rainy days in March")], session: "chat-1", maxOut: nil, intent: "interactive")) { if case .text(let t) = e { if out.isEmpty { begun.change { $0 += 1 } }; out += t } }
            return out
        }
        func not(_ what: String) async { do { _ = try await chat(); Issue.record("\(what): it was answered") } catch { let e = error as? ServerError; #expect(e?.kind == .unreachable, "\(what): \(error)"); says("\(what): \(e?.message ?? "")") } }
        func until(_ what: String, _ fits: () -> Bool) async throws { do { _ = try await Self.soon { fits() ? true : nil } } catch { Issue.record("\(what): \(desk.view.reach) \(String(describing: desk.view.computer?.state?.ai.state))"); throw error } }
        func breaks() async throws { try await one.happens("lineBreaks"); try await until("the line is lost") { desk.view.reach == .notHere } }

        try await until("it hears the computer") { desk.view.reach == .here && desk.view.computer?.state != nil }
        await not("nobody answers there yet")

        // It gets ready, so the question waits there. The line breaks before the first byte.
        try await one.intends("setSharing", #","source":{"kind":"computer"},"on":true"#); try await until("it gets ready") { if case .gettingReady = desk.view.computer?.state?.ai.state { true } else { false } }
        let before = line.asked.count, waits = Task { try await chat() }
        let q = try await Self.soon { line.asked.count > before ? line.asked.last : nil }
        // Asked for its answer, the computer says at once that it has no such question, or it waits with it.
        _ = try await Self.soon { () async throws -> Bool? in do { return try await ComputerBound.within(.seconds(1)) { _ = try await other.question(3, q, nil, from: 0, for: .question, take: { _ in }); return nil } } catch { return error is ComputerRefused ? nil : true } }
        try await breaks(); await not("without a line"); try await one.happens("lineIsBack"); try await one.happens("timePasses", #","seconds":7200"#)
        let whole = try await waits.value; #expect(whole.count > 20); says("broken before the first byte: \(whole.count) letters")

        // In the middle of the answer, and with the app away.
        for n in 0..<3 {
            let had = begun.value; try await one.holds(true); let under = Task { try await chat() }; _ = try await begun.first { $0 > had }
            // With the app away the line rests, so nobody hears that it breaks.
            if n == 1 { lines.away(); try await one.happens("lineBreaks") } else { try await breaks() }
            try await one.holds(false); try await one.happens("lineIsBack"); if n == 1 { lines.front() }
            #expect(try await under.value == whole, "time \(n)")
        }
        says("broken in the middle three times, once with the app away: the same answer")

        try await one.intends("pause", #","length":"hour""#); try await until("a pause") { desk.view.pause(now()) != nil }; await not("in a pause")
        try await one.intends("goOn"); try await until("the pause is over") { desk.view.pause(now()) == nil }; #expect(try await chat() == whole)
        #expect(Set(line.asked).count == line.asked.count, "each question went out once"); says("\(line.asked.count) questions, each with an id of its own that went out once")
    }

    private func disconnect(_ id: ComputerId, from shelf: ComputerShelf, _ real: RealLines) {
        if case .text(let key)? = try? shelf.store.key(id) { real.line(id, key)?.close() }
        try? shelf.store.disconnect(id)
    }

    /// Where somebody signed in at the computer. With a program where the phone finds no sign-in the test ends after the empty list. The library and the club come
    /// first, and the bank, which only looks, after them: a program without its login page ends the test there.
    @Test(.enabled(if: PretendTalk.at("line") != nil && ComputerBuild.door == "line", "No pretend computer for line, or no CABOOSE_COMPUTER_DOOR=line")) func theWebsitesOfTheComputer() async throws {
        let one = Window(at: try #require(PretendTalk.at("line")).window), shelf = ComputerShelf.shared, real = try #require(ComputerBuild.real)
        real.front()
        for c in try shelf.store.book.computers { disconnect(c.id, from: shelf, real) }
        let p = ComputerPairing(shelf.store, real, line: { real.line($0, $1) }, now: { Int(Date().timeIntervalSince1970) })
        guard case .connected(let met) = try await ends(p, one.square(), { _ = try await one.words(); try await one.intends("yes") }) else { Issue.record("not connected"); return }
        let id = met.0, desk = shelf.desk(id), page = Task { await desk.watch() }
        defer { page.cancel(); disconnect(id, from: shelf, real) }
        let first = try await Self.soon { desk.view.sites }; says("sites: \(first.map(\.host)); \(ComputerWebsites.row(first))")
        if first.isEmpty { return }
        var env = ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" }), asked: [String] = [], cards: [SignInNote?] = []
        env.computer.ask = { asked.append($0.summary); self.says("asks: \($0.summary)"); return false }
        env.computer.signIn = { cards.append($1) }
        func tool(_ name: String, _ args: String, _ at: ToolContext? = nil) async throws -> String {
            let said: String
            do { said = try await #require(ComputerTools.named(name)).run(#require(JSON.parse(args).flatMap { Arguments(json: $0) }), at ?? env) } catch let f as ToolFault { said = "Error: \(f.errorDescription ?? "")" }
            says("\(name) \(args): \(said.replacing("\n", with: " "))"); return said
        }
        // The library and the club come first: the program has a login page for them at least.
        let library = try await tool(ComputerTools.site, #"{"do":"open","address":"https://library.example/login"}"#); #expect(library.contains("do=secret") && !library.contains("card under") && cards.isEmpty)
        #expect(try await tool(ComputerTools.act, #"{"do":"secret","number":1}"#).contains("can also sign in at")); #expect(asked.count == 1 && asked[0].contains("Now the page asks for a password."))
        // A run that nobody sits at is told where to sign in, and not to ask.
        var run = env; run.computer.alone = true
        let alone = try await tool(ComputerTools.site, #"{"do":"open","address":"https://library.example/login"}"#, run)
        #expect(alone.contains("sign in again at") && alone.contains("Do not ask for the password") && !alone.contains("Ask for it with"), Comment(rawValue: alone))
        let club = try await tool(ComputerTools.site, #"{"do":"open","address":"https://club.example/login"}"#); #expect(club.contains("do=secret"))
        // The bank. Only when this program has its login page.
        guard let bank = first.first(where: { $0.host == "fernwood-bank.example" }), bank.onlyLooking == true else { return }
        #expect(bank.asksAgain == nil && (1_600_000_000..<2_000_000_000).contains(bank.signedIn))
        _ = try await tool(ComputerTools.site, #"{"do":"open","address":"https://fernwood-bank.example/"}"#); #expect(cards.compactMap { $0 }.isEmpty)
        let login = try await tool(ComputerTools.site, #"{"do":"open","address":"https://fernwood-bank.example/login"}"#)
        guard login.contains("password") else { return }
        #expect(login.contains("A card under your answer")); #expect(cards.last??.website == "fernwood-bank.example"); #expect(cards.last??.signedIn == Int(bank.signedIn))
        // The news of it moves the list on the page, without a look there.
        _ = try await Self.soon { desk.view.sites?.first { $0.host == bank.host }?.asksAgain }; says("row: \(ComputerWebsites.row(desk.view.sites ?? []))")
        let before = asked.count
        #expect(try await tool(ComputerTools.act, #"{"do":"secret","number":1}"#).contains("only looks there")); #expect(asked.count == before, "no card for a password that the phone cannot take")
        // Past the refusal of the phone, sent by the test alone: the computer has to refuse it itself.
        guard case .webPage(let look)? = await desk.hear(.lookAtPage, within: .seconds(30)).result, let field = look.things.first(where: { $0.kind == .password }) else { Issue.record("no password field at the bank"); return }
        let sent = await desk.hear(.actOnPage(.init(stamp: look.stamp, number: field.number, step: .secret(.init(text: "Fern-4711")), yes: .person)), within: .seconds(30))
        says("BANK past the phone: \(String(describing: sent.result))")
        if case .fault? = sent.result {} else { Issue.record("the computer took a password at a bank: \(String(describing: sent.result))") }
    }

    /// What the model hears right after the person typed the password: that it is filled in, and never to ask for it again.
    @Test(.enabled(if: PretendTalk.at("line") != nil && ComputerBuild.door == "line", "No pretend computer for line, or no CABOOSE_COMPUTER_DOOR=line")) func theAnswerAfterThePassword() async throws {
        let one = Window(at: try #require(PretendTalk.at("line")).window), shelf = ComputerShelf.shared, real = try #require(ComputerBuild.real)
        real.front()
        for c in try shelf.store.book.computers { disconnect(c.id, from: shelf, real) }
        let p = ComputerPairing(shelf.store, real, line: { real.line($0, $1) }, now: { Int(Date().timeIntervalSince1970) })
        guard case .connected(let met) = try await ends(p, one.square(), { _ = try await one.words(); try await one.intends("yes") }) else { Issue.record("not connected"); return }
        let id = met.0, desk = shelf.desk(id), page = Task { await desk.watch() }
        defer { page.cancel(); disconnect(id, from: shelf, real) }
        _ = try await Self.soon { desk.view.sites }
        var env = ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" }), gates = 0
        env.computer.ask = { gates += 1; $0.secret?.text = "Fern-4711"; return true }
        func tool(_ name: String, _ args: String) async throws -> String {
            let said: String
            do { said = try await #require(ComputerTools.named(name)).run(#require(JSON.parse(args).flatMap { Arguments(json: $0) }), env) } catch let f as ToolFault { said = "Error: \(f.errorDescription ?? "")" }
            says("TYPED \(name) \(args): \(said.replacing("\n", with: " "))"); return said
        }
        _ = try await tool(ComputerTools.site, #"{"do":"open","address":"https://club.example/login"}"#)
        let after = try await tool(ComputerTools.act, #"{"do":"secret","number":1}"#)
        #expect(gates == 1); #expect(!after.contains("Ask for it"), "asks again right after it was typed"); #expect(after.contains(ComputerWebsites.filled), "does not say that it is filled in")
    }

    /// New files of a job: seen, put back, and never sorted in the place of another folder. The tools of a chat do it, as a model would ask for it. The
    /// app itself has to look for real computers, so the simulator gets `CABOOSE_COMPUTER_DOOR=line` before.
    @Test(.enabled(if: PretendTalk.at("line") != nil && ComputerBuild.door == "line", "No pretend computer for line, or no CABOOSE_COMPUTER_DOOR=line")) func theNewFilesOfAJob() async throws {
        let one = Window(at: try #require(PretendTalk.at("line")).window), shelf = ComputerShelf.shared, real = try #require(ComputerBuild.real)
        real.front()
        for c in try shelf.store.book.computers { disconnect(c.id, from: shelf, real) }
        // Its clock stands on a day of its own, and a card of that day would be over here.
        try await one.happens("timePasses", #","seconds":\#(now() - 1_798_047_720)"#)
        let p = ComputerPairing(shelf.store, real, line: { real.line($0, $1) }, now: { Int(Date().timeIntervalSince1970) })
        guard case .connected(let met) = try await ends(p, one.square(), { _ = try await one.words(); try await one.intends("yes") }) else { Issue.record("not connected"); return }
        let id = met.0
        defer { disconnect(id, from: shelf, real) }
        let phone = try await one.phone()
        try await one.files("folderIsAdded", #","phone":\#(phone),"name":"Holiday","photos":3"#)
        try await one.files("fileIsAdded", #","phone":\#(phone),"folder":"f-1","path":"Best/Lake.jpg""#)
        var env = ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" })
        var asked: [String] = []
        var swaps = false, notes: [JobNote] = []
        env.userText = "Sort that folder by month."
        env.computer.notes = { notes }; env.computer.post = { notes.append($0) }
        env.computer.change = { work, f in if let i = notes.firstIndex(where: { $0.work == work }) { f(&notes[i]) } }
        env.computer.ask = {
            asked.append(String($0.summary.split(separator: "\n").first ?? "")); self.says("asks: \(asked.last ?? "") \($0.other?.label ?? "")")
            guard swaps, let other = $0.other else { return true }
            other.taken = true
            return false
        }
        func tool(_ name: String, _ args: String) async throws -> String {
            let said: String
            do { said = try await #require(ComputerTools.named(name)).run(#require(JSON.parse(args).flatMap { Arguments(json: $0) }), env) } catch let f as ToolFault { said = "Error: \(f.errorDescription ?? "")" }
            says("\(name) \(args): \(said.replacing("\n", with: " "))"); #expect(!said.contains("own/") && !said.contains("\"own\""))
            return said
        }
        func has(_ said: String, _ words: String...) { for w in words { #expect(said.contains(w), "\(w) is not in: \(said)") } }

        _ = try await Self.soon { try await tool(ComputerTools.files, "{}").contains("Holiday, 4 files") ? true : nil }
        has(try await tool(ComputerTools.files, "{}"), "Caboose's folder, the new files that Caboose made: nothing yet")
        let made = try await tool(ComputerTools.job, #"{"do":"smaller","files":["Holiday"]}"#); has(made, "3 new files", "Caboose's folder/", "the one they spoke of, Holiday")
        let work = try String(#require(made.firstMatch(of: /work=([a-z0-9-]+)/)).1), new = try String(#require(made.firstMatch(of: /Caboose's folder\/([^\/\n]+)\//)).1)
        has(try await tool(ComputerTools.files, "{}"), "that Caboose made: \(new)/ (3 files)")
        has(try await tool(ComputerTools.files, #"{"folder":"Caboose's folder/\#(new)"}"#), "Caboose's folder/\(new)/")

        // The pages there know by now what this app can use. An older computer has no such list.
        let lacks: [String] = try await Self.soon { let all = try await one.cannotUse(); return all.contains { ComputerCan.uses.contains($0) } ? nil : all }
        says("cannot use: \(lacks)")

        // A folder is found by its name wherever it is, and nothing else is taken for one that is not there.
        has(try await tool(ComputerTools.files, #"{"find":"best"}"#), "Holiday/Best/ (folder, 1 file)")
        has(try await tool(ComputerTools.files, #"{"find":"holi"}"#), "Holiday/ (folder)")
        has(try await tool(ComputerTools.files, #"{"folder":"Caboose's folder","find":"best"}"#), "Not in Caboose's folder, but here:", "Holiday/Best/ (folder, 1 file)")
        has(try await tool(ComputerTools.files, #"{"find":"Summer house"}"#), "Nothing there has \"Summer house\" in its name.")

        // This computer sorts only whole folders that were added, and says no by itself as well.
        if shelf.desk(id).view.computer?.state?.can.contains("sortInside") != true {
            let before = try await tool(ComputerTools.files, #"{"folder":"Holiday"}"#)
            has(try await tool(ComputerTools.sort, #"{"folder":"Caboose's folder/\#(new)","by":"month"}"#), "can't be sorted here. I can sort Holiday, where the old ones are, or put them into one of your folders.")
            has(try await tool(ComputerTools.sort, #"{"folder":"Holiday/Best","by":"month"}"#), "sorts only a whole folder that was added to it. Best is inside Holiday, so nothing was sorted.")
            has(try await tool(ComputerTools.sort, #"{"folder":"Best","by":"month"}"#), "Best is inside Holiday, so nothing was sorted.")
            #expect(try await tool(ComputerTools.files, #"{"folder":"Holiday"}"#) == before)
            let said = await shelf.desk(id).hear(.start(.init(work: RequestId.new(), what: .sort(.init(folder: "own", by: .month)))))
            if case .fault(let f)? = said.result { #expect(f.why == .notFound) } else { Issue.record("the computer sorts its own folder: \(String(describing: said.result))") }
        } else {
            // The card names the folder before anything is moved, and the files around it stay where they are. Undo brings each back.
            func sorts(_ folder: String, _ at: String, _ says: String, _ question: String) async throws {
                let before = try await tool(ComputerTools.files, #"{"folder":"\#(at)"}"#), around = try await tool(ComputerTools.files, #"{"folder":"Holiday"}"#)
                let said = try await tool(ComputerTools.sort, #"{"folder":"\#(folder)","by":"month"}"#)
                has(said, says); #expect(asked.last == question)
                #expect(try await tool(ComputerTools.files, #"{"folder":"Holiday"}"#) == around); #expect(try await tool(ComputerTools.files, #"{"folder":"\#(at)"}"#) != before)
                let work = try String(#require(said.firstMatch(of: /It is work ([a-z0-9-]+)/)).1), done = try #require(shelf.desk(id).work(work)), undo = try #require(WorkRules.undo(done))
                let back = await shelf.desk(id).hear(.undo(.init(did: undo))).result; env.computer.change(work) { $0.undone = 0 }
                self.says("undo of \(folder): \(String(describing: back))"); #expect(try await tool(ComputerTools.files, #"{"folder":"\#(at)"}"#) == before)
            }
            // Right after the job either folder may be meant. A tap on the other one leaves the first as it was.
            swaps = true
            let old = try await tool(ComputerTools.files, #"{"folder":"Holiday"}"#), fresh = try await tool(ComputerTools.files, #"{"folder":"Caboose's folder/\#(new)"}"#)
            let other = try await tool(ComputerTools.sort, #"{"folder":"Caboose's folder/\#(new)","by":"month"}"#); swaps = false
            has(other, "3 files went into", "this is about Holiday. Nothing was done in \(new) in Caboose's folder.")
            #expect(asked.suffix(2) == ["Move 3 files into 1 folder in \(new), inside Caboose's folder?", "Move 3 files into 1 folder in Holiday?"])
            #expect(try await tool(ComputerTools.files, #"{"folder":"Caboose's folder/\#(new)"}"#) == fresh); #expect(try await tool(ComputerTools.files, #"{"folder":"Holiday"}"#) != old)
            let took = try String(#require(other.firstMatch(of: /It is work ([a-z0-9-]+)/)).1), sorted = try #require(shelf.desk(id).work(took)), did = try #require(WorkRules.undo(sorted))
            _ = await shelf.desk(id).hear(.undo(.init(did: did))); env.computer.change(took) { $0.undone = 0 }
            #expect(try await tool(ComputerTools.files, #"{"folder":"Holiday"}"#) == old)
            // No way round leads to the folder around it.
            let cards = asked.count
            for trick in ["Holiday/Best/..", "Holiday/.", "Holiday/Best/../..", "Holiday/Gone", "Holiday/Best/Gone", "Bes", "Holiday Best"] { has(try await tool(ComputerTools.sort, #"{"folder":"\#(trick)","by":"month"}"#), "Error: ") }
            #expect(try await tool(ComputerTools.files, #"{"folder":"Holiday"}"#) == old); #expect(asked.count == cards)
            try await sorts("best", "Holiday/Best", "1 file went into", "Move 1 file into 1 folder in Best, inside Holiday?")
            try await sorts("holiday/BEST", "Holiday/Best", "1 file went into", "Move 1 file into 1 folder in Best, inside Holiday?")
            try await sorts("Caboose's folder/\(new)", "Caboose's folder/\(new)", "3 files went into", "Move 3 files into 1 folder in \(new), inside Caboose's folder?")
        }
        has(try await tool(ComputerTools.job, #"{"do":"put","work":"\#(work)","folder":"Holiday"}"#), "3 files")
        has(try await tool(ComputerTools.sort, #"{"folder":"Holiday","by":"month"}"#), "went into")
    }

    @Test(.enabled(if: PretendTalk.at("line2") != nil, "No pretend computers for line and line2 in .scratch/pretend-computer.json")) func aPhoneAndTwoComputers() async throws {
        let one = Window(at: try #require(PretendTalk.at("line")).window), two = Window(at: try #require(PretendTalk.at("line2")).window)
        lines.front()

        // No. The line says that the key is over, mostly before the answer of the computer arrives. The words are true for both.
        let no = try await not(one.square()) { _ = try await one.words(); try await one.intends("no") }
        says("a no: \(String(describing: no))"); #expect(no == .saidNo || no == .notLetIn)

        // Yes, with the same three words.
        let used = try await one.square(), id = try await connects(one, used); says("three words and a yes")
        let known = folder.appending(path: "known.json"), before = try Data(contentsOf: known)
        guard case .text(let key) = try store.key(id) else { Issue.record("no key"); return }

        // A code works once, and not for ever. Real codes run out by the real clock, so an old one is played by one that was taken back: the
        // computer does not tell the two apart.
        let still = pairing(); await still.run(used); #expect(still.step == .hold(other: false), "the page asks nobody again")
        if case .not(.usedByAnother) = try await lines.meet(used) {} else { Issue.record("a used code led somewhere") }
        says("a code that was used")
        let old = try await one.square(); try await one.intends("back")
        #expect(try await not(old) == .codeOver); says("a code that is over")

        // Another key under the name of my computer.
        let mine = try await one.square(), other = try await two.square()
        func part(_ square: String) throws -> String { String(try #require(square.firstMatch(of: /&id=[^&]*/)).output) }
        let forged = try other.replacing(part(other), with: part(mine))
        #expect(other != forged); #expect(try await not(forged) == .other); says("a stranger's key with my computer's id")
        try await one.intends("back"); try await two.intends("back")
        #expect(try Data(contentsOf: known) == before)
        guard case .text(key) = try store.key(id) else { Issue.record("another key"); return }

        let desk = desk(id)
        var page = Task { await desk.watch() }
        func until(_ what: String, _ fits: () -> Bool) async throws {
            do { _ = try await Self.soon { fits() ? true : nil } } catch { Issue.record("\(what): \(desk.view.reach) \(String(describing: desk.view.computer?.access)) \(desk.view.key)"); throw error }
            says(what)
        }
        func here() -> Bool { desk.view.reach == .here && desk.view.computer?.access == .in && desk.view.folders != nil }
        func isOut() -> Bool { if case .removed = desk.view.computer?.access { true } else { false } }
        try await until("the page hears the computer", here)

        // Nothing of an AI, because nobody has chosen this computer for it.
        #expect(desk.view.can.contains(.folders)); #expect(desk.view.can.isDisjoint(with: [.chat, .services]))
        let phone = try await one.phone()
        // A folder is added at the computer, and the phone is asked nothing about it.
        try await one.intends("addFolder", #","phone":\#(phone)"#); try await one.confirms()
        try await until("a folder that was chosen there") { #expect(desk.view.computer?.state?.asks.isEmpty != false); return desk.view.folders?.isEmpty == false }
        let shared = try #require(desk.view.folders?.last)
        guard case .page(let items, _) = await desk.list(shared.id, "") else { Issue.record("no list"); return }
        #expect(!items.isEmpty); says("a look into a folder: \(items.count)")

        // A file of the folder, over the same line.
        let file = try #require(items.first { $0.files == nil && (1...5_000_000).contains($0.bytes) })
        guard case .ready(let parcel) = await desk.open(shared.id, file.path) else { Issue.record("no file"); return }
        let bytes = Watched<Int64>(0)
        #expect(await desk.bytes(parcel.parcel, from: 0) { d in bytes.change { $0 += Int64(d.count) } } == .done); #expect(bytes.value == parcel.bytes); says("a file of \(bytes.value) bytes")

        // A pause of the computer, and then one for this phone, both with a file on its way. What is listed and what came of the file stay, and
        // what was refused comes once after it.
        try await one.files("fileIsAdded", #","phone":\#(phone),"folder":"own","path":"Film.mp4","bytes":3000000"#)
        guard case .page(let own, _) = await desk.list("own", "") else { Issue.record("no list of its own folder"); return }
        let large = try #require(own.first { $0.name == "Film.mp4" }); #expect(large.bytes == 3_000_000)
        func pauses(_ what: String, _ begins: @escaping () async throws -> Void, _ isOver: () async throws -> Void) async throws {
            let listing = ComputerListing { await desk.list("own", $0, find: $1, after: $2) }
            await listing.look("", ""); let shown = listing.shown.items
            let part = ComputerPart(folder.appending(path: "fetch"))
            var opened = 0
            let fetch = ComputerFetch(large, ask: { opened += 1; return await desk.open("own", large.path) }, bytes: { await desk.bytes($0, from: $1, take: $2) }, have: { await desk.have($0) }, part: part, free: { .max / 2 }, mobile: { false }, paused: { await desk.paused() })
            try await one.holds(true); let going = Task { await fetch.go() }; try await one.isAtAFile()
            if case .going = fetch.step {} else { Issue.record("\(what): \(fetch.step)") }
            try await begins(); await going.value; try await one.holds(false)
            guard case .not(.there(.paused)) = fetch.step else { Issue.record("\(what): \(fetch.step)"); return }
            let came = await part.size; #expect(came > 0 && came < large.bytes, "\(came) of \(large.bytes) bytes stay")
            await listing.look("", ""); #expect(listing.shown.said?.isPause == true); #expect(listing.shown.items == shown)
            #expect(await desk.open("own", large.path).isPause); #expect(opened == 1)
            try await isOver(); try await until("\(what) is over") { desk.view.pause(self.now()) == nil }
            await fetch.back(); await fetch.back(); await listing.goesOn(); await listing.goesOn()
            guard case .here(_, _, let bytes) = fetch.step, case .page? = listing.shown.said else { Issue.record("\(what): \(fetch.step)"); return }
            #expect(bytes == large.bytes); #expect(opened == 1, "it goes on from there"); await fetch.close(); says("\(what), with a file of \(bytes) bytes on its way")
        }
        try await pauses("a pause of the computer", { try await one.intends("pause", #","length":"hour""#) }) { try await one.intends("goOn") }
        let calls = try #require(lines.line(id, key))
        func forMe(_ on: Bool) async throws { #expect(try await calls.call(3, .pauseForMe(.init(on: on)), id: UUID().uuidString.lowercased()) == .done) }
        try await pauses("a pause for this phone", { try await forMe(true) }) { try await forMe(false) }

        // The line breaks in the middle, and comes back by itself.
        try await one.happens("lineBreaks"); try await until("the line is lost") { desk.view.reach == .notHere }
        #expect(await desk.list(shared.id, "") == .notReached)
        try await one.happens("lineIsBack"); try await until("and is back", here)

        // Away and back. The page stays open, and does not say that the computer is gone.
        lines.away(); try await Task.sleep(for: .milliseconds(500)); #expect(here()); lines.front()
        guard case .page = await desk.list(shared.id, "") else { Issue.record("no list after the app was away"); return }
        try await until("the app was away", here)

        // So much at once as an app never asks. Each gets its answer, and nobody is removed.
        let line = try #require(lines.line(id, key))
        let asked = await withTaskGroup(of: String.self) { all in
            for _ in 0..<700 { all.addTask { do { _ = try await line.state(3); return "answered" } catch { return "\(type(of: error))" } } }
            var said: [String: Int] = [:]
            for await one in all { said[one, default: 0] += 1 }
            return said
        }
        says("700 questions at once: \(asked)")
        #expect(try store.keyIs(id) == .there); #expect(try store.book[id]?.access == .in)
        try await until("and after them", here)

        #expect(desk.view.can.isDisjoint(with: [.chat, .services])); says("nobody has chosen its AI, so nothing of it is shown")
        try await one.happens("restart"); try await until("the restart") { desk.view.reach == .notHere }
        try await until("after its restart", here)

        // A service answers there. Its name comes before the question, and nothing is sent without it.
        func who(_ d: ComputerDesk) -> WhoAnswers { d.view.computer.map(WhoAnswers.of) ?? .nobody }
        try await one.addsAService(); try await until("a service that answers") { if case .notSeen = who(desk) { true } else { false } }
        let question = try #require(JSON.parse(#"{"stream":true,"messages":[{"role":"user","content":"Hello"}]}"#)?.fields), got = Watched(0)
        guard case .notSeen(let by) = await desk.ask("q-1", question, take: { _ in Issue.record("an answer to nothing") }) else { Issue.record("it was sent"); return }
        #expect(by.mayRefuse); says("before the question: \(ComputerWords.answers(by.service, name: desk.view.computer?.name))")
        let number = by.service.service, model = "service/\(number)"
        await desk.sees(number); #expect(await desk.ask("q-1", question) { d in got.change { $0 += d.count } } == .whole); #expect(got.value > 100); says("\(model) answered with \(got.value) bytes")
        if case .not(_, let why?, _, _) = await desk.ask("q-1", question, take: { _ in }) { #expect(why.why == .expired, "a kept answer is not asked twice") } else { Issue.record("it was answered twice") }

        // "Not this one", and back.
        #expect(await desk.use(number, yes: false) == .done); #expect(desk.view.refused.map(\.service) == [number]); #expect(who(desk) != .known(model: model)); says("not this one: \(who(desk))")
        #expect(await desk.use(number, yes: true) == .done); #expect(who(desk) == .known(model: model)); says("and taken back")

        // It is removed there while it answers, and then this phone asks with what it knew before.
        let knew = self.desk(id); #expect(who(knew) == .known(model: model))
        try await one.holds(true); let first = Watched(false), under = Task { await desk.ask("q-2", question) { _ in first.change { $0 = true } } }
        // It says no word before the end, so there is nothing to begin with when its service goes.
        let wordless = Task { await desk.ask("q-4", question.filter { $0.key != "stream" } + [.init("stream", .bool(false))]) { _ in } }
        _ = try await Self.soon { first.value ? true : nil }
        _ = try await Self.soon { () async throws -> Bool? in do { _ = try await ComputerBound.within(.seconds(1)) { try await calls.question(3, "q-4", nil, from: 0, for: .question) { _ in } }; return nil } catch let e as URLError where e.code == .timedOut { return true } catch is ComputerRefused { return nil } }
        try await one.intends("removeService", #","service":\#(number)"#); try await one.intends("yes")
        let begun = await under.value, ended = await wordless.value; try await one.holds(false)
        if case .not(_, let refusal?, _, _) = begun { #expect(refusal.why == .failed) } else { Issue.record("\(begun)") }
        if case .not(let why, let refusal?, _, _) = ended { #expect(refusal.why == .serviceEnded); says(ComputerPageWords.notAnswered(why, refusal, "Home computer", now: now()).title) } else { Issue.record("\(ended)") }
        #expect(who(knew) == .known(model: model)); let then = await knew.ask("q-3", question) { _ in }
        #expect(who(knew) != .known(model: model), "the state is a new one"); says("a question for one that is gone: \(then)")

        // "All my files" is off until somebody there switches it on, and then works at once. Until then the computer looks only into the folders of
        // this phone, which hold no such file.
        let hand = Hand(), open = try #require(await hand.open(id))
        #expect(desk.view.allFiles == false); if case .found(let own) = await desk.find("contract", pickKey: open) { #expect(own.files.isEmpty) } else { Issue.record("it did not look") }
        try await one.intends("setFetch", #","phone":\#(phone),"on":true"#); try await one.intends("yes"); try await one.intends("no"); try await until("all my files is on") { desk.view.allFiles == true }
        guard case .found(let found) = await desk.find("contract", pickKey: open), found.files.count > 1 else { Issue.record("nothing was found"); return }
        says("found: \(found.files.map { ComputerPageWords.detail($0) })"); let any = found.files[0]
        let wrong = try #require(ContractRules.pickText(computer: id, list: found.list, file: found.files[1].file)), proof = try #require(await hand.sign(wrong, id, .init(title: "")))
        // The app starts anew and says what it can use. That replaces the key there, so it brings the same one, and the pick goes on.
        let read = Watched(false)
        let anew = ComputerDesk(store, id, line: { [lines] in lines.line($0, $1) }, hasKey: { read.change { $0 = true }; return await hand.kept(id) }, now: { Int(Date().timeIntervalSince1970) }); await anew.refresh()
        _ = try await Self.soon { read.value ? true : nil }
        // One more round, which ends after that word has arrived.
        await anew.refresh()
        // Its words send the person back to search again, which also tells the computer the key of now.
        #expect(await desk.take(found.list, any.file, proof: proof) == .tooOld, "a proof for another one")
        let fetch = ComputerFetch(desk, computer: id, words: "contract", list: found.list, any, key: hand, from: "Home computer"); await fetch.go()
        if case .here(_, _, let bytes) = fetch.step { #expect(bytes == any.bytes); says("a file from anywhere: \(bytes) bytes") } else { Issue.record("\(fetch.step)") }
        await fetch.close()
        try await one.intends("setFetch", #","phone":\#(phone),"on":false"#); try await until("all my files is off") { desk.view.allFiles == false }

        // A second computer.
        let second = try await connects(two); #expect(id != second); #expect(try store.book.computers.count == 2)
        let desk2 = self.desk(second); await desk2.refresh()
        #expect(desk2.view.reach == .here); #expect(desk.view.reach == .here); says("two computers")

        // Taken out, put back with the same key, and deleted for good.
        let which = #","phone":\#(phone)"#
        try await one.intends("removePhone", which); try await one.intends("yes")
        try await until("taken out", isOut); #expect(try store.keyIs(id) == .there)
        try await one.intends("putBack", which); await desk.wake(); try await until("put back", here)
        page.cancel(); await page.value; page = Task { await desk.watch() }
        try await one.intends("removePhone", which); try await one.intends("yes"); try await until("taken out again", isOut)
        try await one.intends("deleteNow", which); _ = try await Self.soon { await desk.refresh(); return try store.keyIs(id) == .gone ? true : nil }
        await page.value; says("deleted there: the key is gone")
        #expect(try store.keyIs(second) == .there)

        // Set up anew: the computer takes leave of its phones. The pretend one keeps its key, so it is the same one when it comes back.
        try await two.happens("lineStands", #","trouble":"damaged""#); try await two.intends("setUpLineAnew"); try await two.intends("yes")
        _ = try await Self.soon { await desk2.refresh(); return try store.keyIs(second) == .gone ? true : nil }
        says("set up anew: \(String(describing: desk2.view.standing(network: true, now: now())))"); #expect(try store.book.computers.count == 2)
        // It knew a phone before, so somebody there also says whose this one is.
        #expect(try await connects(two, old: true) == second); #expect(try store.keyIs(second) == .there); #expect(try store.book.computers.count == 2); says("and connected again")
        for c in try store.book.computers.map(\.id) { _ = try await self.desk(c).disconnect() }
        #expect(try store.book.computers.isEmpty)
    }
}
