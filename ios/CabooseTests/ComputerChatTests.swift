import Foundation
import Synchronization
import Testing
@testable import Caboose

private final class Here {}

/// A chat with a computer of the person: one id for each question, and nobody answers it twice, wherever the line breaks. The Android app has the
/// same tests.
@MainActor final class ComputerChatTests {
    private let home = URL.temporaryDirectory.appending(path: "chat-\(UUID().uuidString)")
    deinit { try? FileManager.default.removeItem(at: home) }
    private nonisolated static let now = 1_798_051_320, whole = Data([#"{"model":"home","choices":[{"delta":{"content":"Grüße "}}]}"#, #"{"choices":[{"delta":{"content":"von zu Hause"},"finish_reason":"stop"}]}"#, "[DONE]"].map { "data: \($0)\n\n" }.joined().utf8)

    private func vector(_ name: String) throws -> JSON {
        let at = try #require(Bundle(for: Here.self).url(forResource: name, withExtension: "json", subdirectory: "computer"))
        return try #require(JSON.parse(String(contentsOf: at, encoding: .utf8)))
    }
    private func laid(_ under: JSON?, _ over: JSON) -> JSON {
        guard case .object(let old)? = under, case .object(let new) = over, over["type"] == nil else { return over }
        return .object(old.filter { o in !new.contains { $0.key == o.key } } + new.map { n in .init(n.key, laid(under?[n.key], n.value)) })
    }
    private func state(_ over: String = #"{"can":["chat","services"]}"#) throws -> ComputerState { try state(#require(JSON.parse(over))) }
    private func state(_ over: JSON) throws -> ComputerState { let all = laid(try vector("standing")["state"], over); return try #require(ContractReading.read(ComputerState.self, all.encoded)) }

    /// It keeps answers as the contract says, and counts who was answered. `cuts` are the places where the line breaks, one for each try: -1 is
    /// before the question arrives, 0 after that and before the first byte.
    @MainActor private final class Keeping: ComputerLine, ComputerChanges {
        private var cuts: [Int]
        var its: ComputerHello
        let answer: Data, refuses: (() -> (any Error)?)?
        var onDone: (@MainActor () async -> Void)?
        var now: ComputerState, stays = false, deaf = false
        /// What it says of an answer that it did not keep.
        var lost: ComputerWhy?
        private(set) var answered: [String] = [], bodies: [String] = [], uses: [AskFor] = []
        let letGo = Watched(""), begun = Watched(false)
        init(_ hello: ComputerHello, _ state: ComputerState, _ cuts: [Int] = [], answer: Data = ComputerChatTests.whole, refuses: (() -> (any Error)?)? = nil) { its = hello; now = state; self.cuts = cuts; self.answer = answer; self.refuses = refuses }
        @MainActor func changed() async throws {}
        @MainActor func live(_ contract: Int, after: Int, heard: @escaping @MainActor (ComputerLive) async throws -> Void) async throws {}
        @MainActor func hello() async throws -> ComputerHello? { its }
        @MainActor func state(_ contract: Int) async throws -> ComputerState? { now }
        @MainActor func call(_ contract: Int, _ call: ComputerCall, id: String) async throws -> ComputerCallResult? { .done }
        @MainActor func lets(_ contract: Int, _ question: ComputerId) async throws { letGo.change { $0 = question } }
        @MainActor func question(_ contract: Int, _ id: ComputerId, _ body: String?, from: Int, for use: AskFor, take: @escaping @MainActor (Data) async throws -> Void) async throws -> Bool? {
            let cut = deaf ? -1 : cuts.isEmpty ? nil : cuts.removeFirst()
            if let body {
                bodies.append(body); uses.append(use)
                if cut == -1 { throw URLError(.networkConnectionLost) }
                if let no = refuses?() { throw no }
                if answered.contains(id) { throw ComputerRefused(refusal: Refusal(why: .alreadyAsked)) }
                answered.append(id)
            } else if cut == -1 { throw URLError(.networkConnectionLost) } else if let lost { throw ComputerRefused(refusal: Refusal(why: lost)) } else if !answered.contains(id) { throw ComputerRefused(refusal: Refusal(why: .notFound)) }
            begun.change { $0 = true }
            if stays { try await Task.sleep(for: .seconds(600)) }
            // In small pieces, as a line brings them, also in the middle of a letter.
            var rest = Data(answer.dropFirst(from)); if let cut { rest = Data(rest.prefix(cut)) }
            while !rest.isEmpty { try await take(Data(rest.prefix(7))); rest = Data(rest.dropFirst(7)) }
            if cut != nil { throw URLError(.networkConnectionLost) }
            await onDone?()
            return true
        }
    }
    private func line(_ cuts: [Int] = [], answer: Data = ComputerChatTests.whole, named: String? = nil, refuses: (() -> (any Error)?)? = nil) throws -> Keeping {
        let over: JSON = named.map { .obj(("computer", .string("c-1")), ("name", .string($0))) } ?? .obj(("computer", .string("c-1")))
        let hello = laid(try vector("standing")["hello"], over)
        let stateOver: JSON = named.map { .obj(("can", .array([.string("chat"), .string("services")])), ("computer", .obj(("name", .string($0))))) } ?? .obj(("can", .array([.string("chat"), .string("services")])))
        return Keeping(try #require(ContractReading.read(ComputerHello.self, hello.encoded)), try state(stateOver), cuts, answer: answer, refuses: refuses)
    }
    private nonisolated final class Drawer: Sendable {
        let keys = Mutex<[String: String]>([:])
        var box: ComputerKeys {
            ComputerKeys(save: { key, id in self.keys.withLock { $0[id] = key } }, look: { id in self.keys.withLock { $0[id] }.map { .text($0) } ?? .gone },
                         all: { self.keys.withLock { Array($0.keys) } }, remove: { id in self.keys.withLock { $0[id] = nil } })
        }
    }
    private var desk: ComputerDesk?
    private func server(_ line: Keeping) throws -> Server {
        let store = ComputerStore(home.appending(path: UUID().uuidString), keys: Drawer().box)
        try store.connected("c-1", store.meets("c-1", key: "key-1", typed: false), line.its, now: Self.now)
        let desk = ComputerDesk(store, "c-1", line: { _, _ in line }, kept: .milliseconds(200), now: { Self.now })
        self.desk = desk
        return Server(url: ComputerAsServer.url("c-1"), key: "", name: "Studio", desks: { _ in desk })
    }
    private let hallo = [Prompt.message(.user, "Hallo")]
    private func said(_ server: Server, _ intent: String = "interactive", _ messages: [JSON]? = nil) async throws -> String {
        var out = ""
        for try await e in server.chat(ChatRequest(model: "answers", messages: messages ?? hallo, session: "chat-1", maxOut: nil, intent: intent)) { if case .text(let t) = e { out += t } }
        return out
    }
    private func fault(_ line: Keeping) async throws -> ServerError? { do { _ = try await said(server(line)); return nil } catch { return error as? ServerError } }

    @Test(.timeLimit(.minutes(2))) func aCutAtAnyByteAsksNobodyTwice() async throws {
        for cut in -1...Self.whole.count { for then in [[], [-1], [0]] {
            let line = try line([cut] + then), name = Comment(rawValue: "cut at \(cut), then \(then)")
            #expect(try await said(server(line)) == "Grüße von zu Hause", name); #expect(line.answered.count == 1, name)
            let gone = try await line.letGo.first { !$0.isEmpty }; #expect(gone == line.answered.first, name)
        } }
    }

    @Test func everyQuestionHasAnIdOfItsOwn() async throws {
        let line = try line(), server = try server(line)
        for intent in ["interactive", "batch", "background", ChatRequest.warm] { _ = try await said(server, intent) }
        #expect(Set(line.answered).count == 4); #expect(line.uses == [.question, .task, .small, .warm])
    }

    /// The line is lost for good: nobody knows whether it was answered, so only the person asks again.
    @Test func whatMayHaveArrivedIsNeverSentAgainByItself() async throws {
        let line = try line(); line.deaf = true
        let e = try #require(try await fault(line))
        #expect(e.kind == .cutOff && e.again); #expect(line.bodies.count == 1)
        #expect(e.message == "The line to Studio broke. It may have the question already. You can ask again.")
    }

    /// Then the message goes back into the queue.
    @Test func whatNobodyHadCanGoOutLater() async throws {
        for why in [ComputerWhy.paused, .noRoom, .switchedOff, .busy] {
            let line = try line { ComputerRefused(refusal: Refusal(why: why)) }, e = try await fault(line)
            #expect(e?.kind == .unreachable, "\(why)"); #expect(line.bodies.count == 1 && line.answered.isEmpty, "\(why)")
        }
        let never = try line { ComputerNeverLeft(why: URLError(.cannotConnectToHost)) }
        #expect(try await fault(never) == ServerError(kind: .unreachable, message: "Studio cannot be reached.")); #expect(never.bodies.count == 1)
        let none = try line(); none.now = try state(#"{"can":["folders"]}"#)
        #expect(try await fault(none) == ServerError(kind: .unreachable, message: "No AI answers at Studio now.")); #expect(none.bodies.isEmpty)
    }

    /// What a service says reaches the chat as from any server, and is no reason to ask again by itself.
    @Test func aFaultOfWhoeverAnswersIsReadAsFromAnyServer() async throws {
        let long = try await fault(try line { ComputerServiceFault(status: 400, body: #"{"error":{"message":"maximum context length is 4096 tokens"}}"#) })
        #expect(long?.tooLong == true && long?.window == 4096)
        let busy = try line { ComputerServiceFault(status: 503, body: #"{"error":{"message":"overloaded"}}"#) }, e = try await fault(busy)
        #expect(e?.kind == .refused && e?.code == 503 && e?.again == true); #expect(busy.bodies.count == 1)
        let broken = try line(answer: Data("data: {\"error\":{\"message\":\"overloaded\",\"code\":503}}\n\n".utf8)), b = try await fault(broken)
        #expect(b?.code == 503 && b?.again == true); #expect(broken.answered.count == 1)
    }

    @Test(.timeLimit(.minutes(1))) func stopReachesTheComputer() async throws {
        let line = try line(); line.stays = true
        let server = try server(line), work = Task { try await said(server) }
        _ = try await line.begun.first { $0 }; work.cancel(); _ = try? await work.value
        #expect(try await line.letGo.first { !$0.isEmpty } == line.answered.first)
    }

    /// The beginning can be used again only when it is the same to the byte, whoever answers.
    @Test func theBeginningOfAChatStaysTheSame() async throws {
        let line = try line(), server = try server(line)
        _ = try await said(server); _ = try await said(server, "interactive", hallo + [Prompt.message(.assistant, "Grüße"), Prompt.message(.user, "Und?")])
        let front = String(line.bodies[0].prefix(upTo: try #require(line.bodies[0].range(of: "}],\"stream\"")).lowerBound))
        #expect(front.hasPrefix(#"{"model":"computer","messages":["#)); #expect(line.bodies[1].hasPrefix(front))
    }

    @Test func whetherAQuestionGoesOutIsSaidInItsWords() throws {
        let cases = try #require(vector("server")["stands"]?.items); #expect(cases.count == 10)
        for c in cases {
            let name = Comment(rawValue: c["name"]?.text ?? ""), over = try #require(c["state"])
            var known = KnownComputer(id: "c-1", pairing: "p-1", name: nil); known.state = over == .null ? nil : try state(over)
            var view = ComputerDesk.View(); view.computer = known; view.key = .there; view.reach = c["reach"]?.text == "here" ? .here : .notHere
            var lists: [String]?, says: String?
            switch ComputerAsServer.stands(view, ComputerAsServer.url("c-1"), "Studio", now: Self.now) { case .listed(let l): lists = l.models.map(\.id); case .waits(let s): says = s; default: Issue.record(name) }
            #expect(lists == c["lists"]?.items?.compactMap(\.text), name); #expect(says == c["says"]?.text, name)
        }
    }

    /// The answer carries the name that the person knows, and the row that was asked.
    @Test func anAnswerNamesItsComputer() async throws {
        let cases = try #require(vector("server")["signed"]?.items); #expect(cases.count == 5)
        for c in cases {
            let name = Comment(rawValue: c["name"]?.text ?? ""), kept = c["kept"]?.text
            if c["old"] == nil {
                let computer = c["computer"]?.text ?? "Studio"
                let says = c["served"]?.text.map { "\"model\":\"\($0)\"," } ?? "", body = "data: {\(says)\"choices\":[{\"delta\":{\"content\":\"Yes.\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"
                let keptLine = try line(answer: Data(body.utf8), named: computer.isEmpty ? nil : computer)
                _ = try server(keptLine); let desk = try #require(self.desk)
                // Disconnect mid-answer when unnamed so currentName exercises its fallback path through Server.chat.
                if computer.isEmpty { keptLine.onDone = { _ = try? await desk.disconnect() } }
                let server = Server(url: ComputerAsServer.url("c-1"), key: "", name: computer, desks: { _ in desk }); var by: String?
                for try await e in server.chat(ChatRequest(model: "answers", messages: hallo, session: "chat-1", maxOut: nil, intent: "interactive")) { if case .done(_, let m) = e { by = m } }
                #expect(by == kept, name)
            }
            let e = Entry(order: 0, role: .assistant, text: "Yes."); e.asked = "answers"; e.model = kept
            #expect(e.foot == c["shows"]?.text ?? "", name)
            #expect(e.about == nil, "the line under it says it all: \(name)")
            e.another = "answers"; #expect(e.foot == "", "its name stands above it: \(name)")
            if let wrote = c["wrote"]?.text, kept == "Studio" { #expect(e.about?.hasPrefix(wrote) == true, name) }
        }
    }

    /// When a computer is renamed, new answers carry its current name while older answers keep theirs.
    @Test func aRenamedComputerSignsNewAnswersWithItsNewName() async throws {
        let answer = Data(#"data: {"model":"answers","choices":[{"delta":{"content":"Yes."},"finish_reason":"stop"}]}"#.utf8) + Data("\n\ndata: [DONE]\n\n".utf8)
        let line = try line(answer: answer, named: "Studio")
        let store = ComputerStore(home.appending(path: UUID().uuidString), keys: Drawer().box)
        let pairing = try store.meets("c-1", key: "key-1", typed: false)
        try store.connected("c-1", pairing, line.its, now: Self.now)
        let desk = ComputerDesk(store, "c-1", line: { _, _ in line }, kept: .milliseconds(200), now: { Self.now })
        let stale = Server(url: ComputerAsServer.url("c-1"), key: "", name: "Studio", desks: { _ in desk })
        func signed() async throws -> String? {
            var by: String?
            for try await e in stale.chat(ChatRequest(model: "answers", messages: hallo, session: "chat-1", maxOut: nil, intent: "interactive")) { if case .done(_, let m) = e { by = m } }
            return by
        }
        let old = Entry(order: 0, role: .assistant, text: "Yes."); old.asked = "answers"; old.model = try await signed()
        #expect(old.model == "Studio")
        line.its = ComputerHello(contract: line.its.contract, app: line.its.app, computer: "c-1", name: "Workshop", language: line.its.language, standing: .in, can: line.its.can)
        try store.change("c-1", pairing) { $0.hears("c-1", line.its, now: Self.now + 1) }
        #expect(try await signed() == "Workshop")
        #expect(old.model == "Studio")
        line.its = ComputerHello(contract: line.its.contract, app: line.its.app, computer: "c-1", name: nil, language: line.its.language, standing: .in, can: line.its.can)
        try store.change("c-1", pairing) { $0.hears("c-1", line.its, now: Self.now + 2) }
        #expect(try await signed() == "Home computer")
        #expect(old.model == "Studio")
    }

    /// A rename received in line.hello() updates the stored name, view, server label, and answer signing without watch() or refresh().
    @Test func aRenameHeardOnHelloSignsNewAnswersAndUpdatesStore() async throws {
        let answer = Data(#"data: {"model":"answers","choices":[{"delta":{"content":"Yes."},"finish_reason":"stop"}]}"#.utf8) + Data("\n\ndata: [DONE]\n\n".utf8)
        let line = try line(answer: answer, named: "Studio")
        let store = ComputerStore(home.appending(path: UUID().uuidString), keys: Drawer().box)
        let pairing = try store.meets("c-1", key: "key-1", typed: false)
        try store.connected("c-1", pairing, line.its, now: Self.now)
        let shelf = ComputerShelf(store, line: { _, _ in line }); shelf.load()
        let desk = shelf.desk("c-1")
        let app = try fresh()
        var gateway = Settings(); gateway.servers = [ModelServer(url: "https://gateway.example", name: "Gateway")]; gateway = gateway.choosing(.chat, "coder", on: ModelServer.first)
        app.settings = ComputerAsServer.chosen(gateway, "c-1", "Studio")
        let stale = Server(url: ComputerAsServer.url("c-1"), key: "", name: "Studio", desks: { _ in desk })
        func signed() async throws -> String? {
            var by: String?
            for try await e in stale.chat(ChatRequest(model: "answers", messages: hallo, session: "chat-1", maxOut: nil, intent: "interactive")) { if case .done(_, let m) = e { by = m } }
            return by
        }
        let old = Entry(order: 0, role: .assistant, text: "Yes."); old.asked = "answers"; old.model = try await signed()
        #expect(old.model == "Studio")
        line.its = ComputerHello(contract: line.its.contract, app: line.its.app, computer: "c-1", name: "Workshop", language: line.its.language, standing: .in, can: line.its.can)
        #expect(try await signed() == "Workshop")
        #expect((try store.book["c-1"])?.name == "Workshop")
        #expect(desk.view.computer?.name == "Workshop")
        app.settleComputers(shelf, on: true)
        #expect(app.settings.of(.chat).name == "Workshop")
        #expect(old.model == "Studio")
        line.its = ComputerHello(contract: line.its.contract, app: line.its.app, computer: "c-1", name: nil, language: line.its.language, standing: .in, can: line.its.can)
        #expect(try await signed() == "Home computer")
        #expect((try store.book["c-1"])?.name == nil)
        #expect(desk.view.computer?.name == nil)
        app.settleComputers(shelf, on: true)
        #expect(app.settings.of(.chat).name == "Home computer")
        #expect(old.model == "Studio")
    }

    /// Syncing connected computer names updates the stored server label without changing other fields.
    @Test func settledUpdatesRenamedComputerServerName() {
        var gateway = Settings(); gateway.servers = [ModelServer(url: "https://gateway.example", name: "Gateway")]; gateway = gateway.choosing(.chat, "coder", on: ModelServer.first)
        let there = ComputerAsServer.chosen(gateway, "c-1", "Studio")
        let renamed = ComputerAsServer.settled(there, ["c-1"], names: ["c-1": "Workshop"])
        #expect(renamed.of(.chat).name == "Workshop")
        #expect(ComputerAsServer.settled(there, ["c-1"]) == there)
        #expect(ComputerAsServer.settled(renamed, [], names: ["c-1": "Workshop"]) == gateway)
    }

    /// What was asked stays the row, so the same computer is not offered for a second opinion. Moved and disconnected the answer keeps its name.
    @Test func aSecondOpinionIsNotAskedOfTheSameComputer() throws {
        var s = Settings(); s.servers = [ModelServer(url: "https://gateway.example", name: "Gateway")]; s = s.choosing(.chat, "coder", on: ModelServer.first)
        let there = ComputerAsServer.chosen(s, "c-1", "Studio"), app = try fresh(), chat = ChatModel(app); app.settings = there
        let q = Entry(order: 0, role: .user, text: "Is it warm?"), e = Entry(order: 1, role: .assistant, text: "Yes."); e.asked = "answers"; e.model = "Studio"
        chat.add(q); chat.add(e)
        #expect(chat.offer?.by.contains(JobPick(server: there.of(.chat).id, model: "answers")) == true)
        for moved in [there.choosing(.chat, "coder", on: ModelServer.first), ComputerAsServer.left(there, "c-1")] { app.settings = moved; #expect(e.foot == "Studio") }
    }

    /// Its row has a name for the machine only. No list and no sentence shows it, and a report has no name that the person gave.
    @Test func nobodyReadsTheNameOfItsRow() async throws {
        let cases = try #require(vector("server")["called"]?.items); #expect(cases.count == 2)
        var gateway = Settings(); gateway.servers = [ModelServer(url: "https://gateway.example", name: "Orla's box")]; gateway = gateway.choosing(.chat, "coder", on: ModelServer.first)
        for c in cases {
            let name = Comment(rawValue: c["name"]?.text ?? ""), called = c["computer"]?.text ?? "", app = try fresh(), chat = ChatModel(app)
            app.settings = ComputerAsServer.chosen(gateway, "c-1", called)
            let there = app.settings.of(.chat), pick = JobPick(server: there.id, model: "answers"), list = ComputerAsServer.list(try state(), there.url, called)
            #expect(list.models.first?.id == "answers" && list.models.first?.shown == (called.isEmpty ? "answers" : called), name)
            #expect(ChatModel.named("answers", there) == c["list"]?.text && chat.who("answers", there) == c["list"]?.text, name)
            app.settings = app.settings.choosing(.second, "answers", on: there.id); app.states.set(there.url, list: list)
            #expect(chat.second(.init(by: [pick], photo: false, failed: false)).why == c["asked"]?.text, name)
            let told = try #require(await app.selfHelpStatus("models"))
            #expect(told.contains("Chat: \(c["list"]?.text ?? "")") && !told.contains("answers"), "\(told)")
            var blind = list; blind.models[0].vision = false; app.states.set(there.url, list: blind)
            #expect(chat.second(.init(by: [], photo: true, failed: false)).why == c["photo"]?.text, name)
            #expect("\(ChatModel.first(ChatModel.named("answers", there))) did not answer. The connection was lost. Your first answer stands." == c["failed"]?.text, name)
            let q = Entry(order: 0, role: .user, text: "Is it warm?"), e = Entry(order: 1, role: .assistant, text: "Yes."); e.asked = "answers"; e.model = ComputerAsServer.signed("answers", called)
            chat.add(q); chat.add(e); e.another = "answers"; e.place = there.id
            #expect(chat.heads(e) == c["list"]?.text, name)
            #expect(chat.next == c["next"]?.text, name)
            chat.ask(another: "answers", on: "gone"); #expect(chat.hint == "That computer is not connected any more.", name)
            #expect(Report.server(app, wrote: e.model, asked: e.asked) == c["report"]?.text && Report.server(app, wrote: "answers") == c["report"]?.text && Report.server(app, wrote: nil) == c["report"]?.text, name)
        }
        // The name of any other server stays on the phone too.
        let app = try fresh(); app.settings = gateway
        #expect(Report.server(app, wrote: "coder") == "coder" && Report.server(app, wrote: nil) == "coder")
    }

    @Test func theListSaysWhatTheComputerCan() async throws {
        let line = try line(), server = try server(line)
        guard case .listed(let list) = await server.look() else { Issue.record("no list"); return }
        #expect(list.models.map(\.id) == ["answers"]); #expect(list.models.first?.window == line.now.ai.room); #expect(!list.roundhouse)
        line.now = try state(#"{"can":["folders"]}"#); #expect(await server.look() == .waits("No AI answers at Studio now."))
        #expect(ComputerAsServer.does(.chat) && ComputerAsServer.does(.research)); #expect(!ComputerAsServer.does(.hear) && !ComputerAsServer.does(.images))
        await #expect(throws: ServerError.self) { try await server.transcribe(wav: Data(count: 2), model: "x") }
    }

    /// Only the person chooses it, and what they had before comes back.
    @Test func theChatsGoThereAndBack() {
        var before = Settings(); before.servers = [ModelServer(url: "https://gateway.example", name: "Gateway")]; before = before.choosing(.chat, "coder", on: ModelServer.first)
        let there = ComputerAsServer.chosen(before, "c-1", "Studio")
        #expect(ComputerAsServer.answersChats(there, "c-1")); #expect(there.pick(.chat).model == "answers"); #expect(there.of(.hear).id == ModelServer.first, "nothing else moves")
        #expect(ComputerAsServer.left(there, "c-1") == before); #expect(ComputerAsServer.settled(there, ["c-1"]) == there); #expect(ComputerAsServer.settled(there, []) == before, "disconnected")
        let second = ComputerAsServer.chosen(there, "c-2", "Laptop"); #expect(ComputerAsServer.left(second, "c-2").pick(.chat).model == "coder")
        #expect(there.withoutComputers == before)
        let alone = ComputerAsServer.chosen(Settings(), "c-1", "Studio"); #expect(ComputerAsServer.answersChats(alone, "c-1")); #expect(ComputerAsServer.left(alone, "c-1").servers.isEmpty)
    }

    private func at(_ runs: String?) throws -> ComputerState {
        try state(#"{"can":["chat","services"],"ai":{"answers":{"type":"service","content":{"service":"4"}}},"services":[{"service":"4","name":"Fernwood AI","whose":{"type":"yours"},"signedIn":true,"used":true,"addedAtComputer":true\#(runs.map { #","runs":"\#($0)""# } ?? "")}]}"#)
    }

    /// What goes along with a chat would take words of it to the server that had the chats before. While a computer has them, it answers or nobody does.
    @Test func nothingOfAChatGoesToTheServerOfBefore() async throws {
        let old = try StandIn()
        let a = AppModel(store: try Store.temporary(), defaults: UserDefaults(suiteName: "computer-\(UUID().uuidString)")!, secrets: Secrets(saved: false))
        let rows = ["coder": "text", "flux": "image_generation", "small-embed": "embedding"].map { #"{"id":"\#($0)","modality":"\#($1)"}"# } + [#"{"id":"decision","owned_by":"roundhouse-alias","modality":"decision","roundhouse":{"caps":{"decision":true}}}"#]
        try a.connect(url: old.url, key: "", list: ModelList.parse(Data(#"{"data":[\#(rows.joined(separator: ","))]}"#.utf8), url: old.url), chatModel: "coder")
        let ask = Question(name: "answer", words: "Is it?"), words = JSON.obj(("message", .string("A private word.")))
        #expect(a.model(.images) == "flux" && a.does(.images)); _ = await a.decide([ask], words, seconds: 2); #expect(!old.requests.isEmpty, "it did before"); let before = old.requests.count
        a.settings = ComputerAsServer.chosen(a.settings, "c-1", "Studio")
        #expect(await a.decide([ask], words, seconds: 2) == .missing)
        let maker = ImageMaker(app: a, store: a.store), drawn = Entry(order: 0, role: .assistant, kind: .picture, text: "a cat with a blue hat")
        drawn.file = "cat.png"; drawn.model = "flux"; let cat = try #require(PictureSource(drawn))
        for ask in [PictureAsk("a cat"), PictureAsk("make the hat red", source: cat, sure: true)] { _ = try? await maker.plan(ask) }
        #expect(await a.near("A private word.") == nil)
        // The name of a chat, a summary, memory work and what could be asked next all go out here.
        let e = await #expect(throws: ServerError.self) { for try await _ in a.server.chat(ChatRequest(model: a.model(.chat), messages: self.hallo, session: "chat-1", maxOut: nil, intent: "background")) {} }
        #expect(e?.kind == .unreachable, "it goes to the computer, which this test does not have")
        let went = old.requests.dropFirst(before).map(\.path); #expect(went.allSatisfy { $0.contains("images") }, "only pictures: \(went)"); #expect(a.model(.images) == "flux" && a.does(.images), "who drew before still draws")
    }

    /// Pictures are the exception that the person makes by hand, and it ends with the chats.
    @Test func aServerThatWasGivenThePicturesKeepsThem() {
        var before = Settings(); before.servers = [ModelServer(url: "https://gateway.example", name: "Gateway"), ModelServer(id: "draw", url: "https://draw.example", name: "Draw")]; before = before.choosing(.chat, "coder", on: ModelServer.first)
        let there = ComputerAsServer.chosen(before, "c-1", "Studio"); #expect(there.of(.images).id == ModelServer.first)
        for id in [ModelServer.first, "draw"] { let s = there.choosing(.images, "flux", on: id); #expect(PictureServer.question(s, draws: true) == nil, "\(id)"); #expect(s.of(.images).id == id) }
        #expect(PictureServer.question(ComputerAsServer.chosen(before.choosing(.images, "flux", on: "draw"), "c-1", "Studio"), draws: true) == nil, "given before")
    }

    /// The one that drew before is named once before it hears words of a chat with a computer.
    @Test func whoDrawsIsNamedBeforeTheFirstPicture() throws {
        for r in try #require(vector("server")["pictures"]?.items) {
            let name = r["name"]?.text ?? ""; func yes(_ k: String) -> Bool { r[k] == .bool(true) }
            var s = Settings(); s.servers = [ModelServer(url: "https://gateway.example", name: r["server"]?.text ?? "Gateway")]; s = s.choosing(.chat, "coder", on: ModelServer.first); s.autoMode = yes("auto")
            if yes("computer") { s = ComputerAsServer.chosen(s, "c-1", "Studio") }
            if yes("chosen") { s = s.choosing(.images, "flux", on: ModelServer.first) }
            #expect(PictureServer.question(s, draws: !yes("none")) == r["asks"]?.text, "\(name)")
            let after = PictureServer.agreed(s); #expect(PictureServer.question(after, draws: true) == nil && after.of(.images).id == s.of(.images).id, "\(name)")
        }
    }

    /// The pause cut off a question that nobody goes on with. At home it goes out again by itself, unless a word of an answer was there.
    @Test func aPauseGivesAQuestionBackWhereItCostsNothing() async throws {
        func ends(_ now: ComputerState) async throws -> ServerError? {
            let line = try line { ComputerRefused(refusal: Refusal(why: .paused)) }; line.now = now; line.lost = .expired
            let server = try server(line); await desk?.sees("4"); do { _ = try await said(server); return nil } catch { return error as? ServerError }
        }
        for now in [try state(), try at("thisComputer"), try at("homeNetwork")] { #expect(try await ends(now)?.kind == .unreachable) }
        let e = try await ends(at("outside")); #expect(e?.kind == .cutOff && e?.again == true); #expect(e?.message == "Studio is paused. It may have the question already. You can ask again.")
        let half = try line([Self.whole.count / 2]); half.lost = .paused
        let h = try await fault(half); #expect(h?.kind == .cutOff && h?.again == true, "words came"); #expect(half.bodies.count == 1)
    }

    @Test func onlyAComputerAndAServiceAtHomeCostNothing() throws {
        func home(_ now: ComputerState?, _ shown: Set<ComputerId> = []) -> Bool { var c = KnownComputer(id: "c-1", pairing: "p-1", name: nil); c.state = now; c.services = shown; return WhoAnswers.atHome(c) }
        #expect(try home(state()) && home(at("thisComputer")) && home(at("homeNetwork"), ["4"]))
        for runs in ["outside", nil] { for shown: Set<ComputerId> in [[], ["4"]] { #expect(try !home(at(runs), shown)) } }
        #expect(!home(nil)); #expect(try !home(state(#"{"can":["folders"]}"#)))
    }

    @Test func settingsNameWhoReallyAnswers() throws {
        let a = AppModel(store: try Store.temporary(), defaults: UserDefaults(suiteName: "computer-\(UUID().uuidString)")!, secrets: Secrets(saved: false))
        var before = Settings(); before.servers = [ModelServer(url: "https://gateway.example", name: "Gateway")]; before = before.choosing(.chat, "coder", on: ModelServer.first)
        let there = ComputerAsServer.chosen(before, "c-1", "Studio"); a.settings = there
        #expect(a.place(.images) == "Gateway", "it does draw"); for job in [Job.research, .second] { #expect(a.place(job).isEmpty, "\(job)") }
        #expect(JobRow.value(.chat, a) == "Studio" && JobRow.value(.research, a) == "Same as chat")
        #expect(a.place(.speak) == "Gateway", "it does speak"); #expect(a.now(.chat) == "Now: Studio"); #expect(a.status(a.settings.of(.chat)).words == "Checking")
        a.settings = there.choosing(.research, "coder", on: ModelServer.first); #expect(a.place(.research) == "Gateway")
        #expect(ComputerAsServer.after(there, "c-1") == "Gateway"); #expect(ComputerAsServer.after(ComputerAsServer.chosen(Settings(), "c-1", "Studio"), "c-1").isEmpty)
        #expect(ComputerPageWords.chats(true, "Studio", after: "Gateway").rest == "A question waits here while Studio cannot answer. When you stop, your chats go to Gateway, and so does a question that waits.")
        #expect(ComputerPageWords.chatsGo("Gateway") == "Your chats go to Gateway, and so does a question that waits.")
    }

    /// It cannot be read now, or was damaged. That says nothing about who is connected, so the chats stay where they are.
    @Test func aFileThatDoesNotOpenMovesNoChats() throws {
        func connected() -> Set<ComputerId>? { let shelf = ComputerShelf(ComputerStore(home, keys: Drawer().box)); shelf.load(); return shelf.connected }
        #expect(ComputerShelf(ComputerStore(home, keys: Drawer().box)).connected == nil, "not read yet"); #expect(connected() == [])
        let store = ComputerStore(home, keys: Drawer().box); try store.connected("c-1", store.meets("c-1", key: "key-1", typed: false), line().its, now: Self.now); #expect(connected() == ["c-1"])
        let known = try #require(FileManager.default.contentsOfDirectory(at: home, includingPropertiesForKeys: nil).first { $0.lastPathComponent.hasPrefix("known") }), was = try Data(contentsOf: known)
        try FileManager.default.removeItem(at: known); try FileManager.default.createDirectory(at: known, withIntermediateDirectories: false); #expect(connected() == nil, "not readable"); try FileManager.default.removeItem(at: known)
        try Data("[{".utf8).write(to: known); #expect(connected() == nil, "damaged"); try was.write(to: known); #expect(connected() == ["c-1"])
    }
}
