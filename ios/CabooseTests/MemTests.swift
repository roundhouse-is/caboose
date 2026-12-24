import Foundation
import SwiftData
import Testing
@testable import Caboose

/// Nowledge Mem in a chat and on its page, against a small one on this computer. The rules are those of the Android app.
@MainActor struct MemTests {
    private let mem: StandMem, model: StandIn, app: AppModel
    init() throws {
        mem = try StandMem(); model = try StandIn()
        app = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        try app.connect(url: model.url, key: "", list: ModelList.parse(Data(StandIn.models.utf8), url: model.url), chatModel: "auto")
    }
    private func connect() async { #expect(await app.mem.connect(mem.url, key: "nmem_test") == nil) }
    private func ask(_ words: String, _ c: ChatModel) async { c.submit(words); await c.wait() }
    private func system(_ r: StandIn.Request?) -> String { JSON.parse(r?.body ?? "")?["messages"]?.items?.first?["content"]?.text ?? "" }
    private func question(_ r: StandIn.Request?) -> String { JSON.parse(r?.body ?? "")?["messages"]?.items?.last { $0["role"]?.text == "user" }?["content"]?.text ?? "" }

    @Test func aWrongKeyChangesNothingAndIsNotSaid() async {
        let why = await app.mem.connect(mem.url, key: "wrong_key")
        #expect(why == "Mem refused the key." && !app.settings.mem.active && app.mem.key(for: mem.url).isEmpty)
        #expect(await app.mem.connect("https://mem. example", key: "k") != nil)
        await connect()
        #expect(app.mem.status == .connected && app.mem.skills.map(\.name) == ["harbour-report", "two"])
        #expect(app.mem.key(for: "http://other.invalid").isEmpty, "the key is for this address only")
        #expect(!String(decoding: (try? JSONEncoder().encode(app.settings)) ?? Data(), as: UTF8.self).contains("nmem_test"), "the settings never hold it")
        app.mem.remove()
        #expect(app.mem.key(for: mem.url).isEmpty && app.settings.mem == MemSettings() && app.mem.skills.isEmpty)
    }

    /// Working Memory is written into the prompt once, what fits a message goes at its end, and nothing in front of it changes after that.
    @Test func theFrontOfTheChatStaysTheSame() async throws {
        app.memories.save("Likes tea", learned: false)
        await connect()
        model.add(.words("The rope is 40 m long."), .words("On Friday."))
        let c = ChatModel(app)
        await ask("How long is the rope?", c)
        let first = model.chats.last, prompt = system(first)
        #expect(prompt.contains("Working memory from the user's Nowledge Mem:\n# Working Memory") && prompt.contains("Harbour crane") && !prompt.contains("nowledgemem://") && !prompt.contains("4bf92e1a") && !prompt.contains("Likes tea"))
        #expect(question(first).contains("Also known: Harbour crane: The rope of the harbour crane is 40 m long"))
        mem.set(working: "Something else")
        await ask("And when is it due?", c)
        let before = JSON.parse(first?.body ?? ""), now = JSON.parse(model.chats.last?.body ?? "")
        #expect(now?["tools"]?.encoded == before?["tools"]?.encoded && Array(now?["messages"]?.items?.prefix(2) ?? []) == before?["messages"]?.items)
        #expect(mem.asked("/agent/working-memory").count { $0.method == "GET" } == 2, "once for the check and once for the chat")
        let names = now?["tools"]?.items?.compactMap { $0["function"]?["name"]?.text } ?? []
        #expect(names.suffix(2) == [MemTools.search, MemTools.save] && names.contains("memory_save"))
    }
    /// The second answer to a first message starts from the same prompt.
    @Test func regenerateReadsNothingAgain() async {
        await connect()
        model.add(.words("One."), .words("Two."))
        let c = ChatModel(app)
        await ask("Hello there", c)
        let n = mem.asked("/agent/working-memory").count, was = system(model.chats.last)
        c.regenerate(); await c.wait()
        #expect(mem.asked("/agent/working-memory").count == n && system(model.chats.last) == was)
    }
    @Test func aMemThatDoesNotAnswerLeavesTheMemoryOfThePhone() async throws {
        app.memories.save("The rope is in the shed", learned: false)
        await connect()
        mem.server.sleep(true)
        model.add(.words("In the shed."), .words("Yes."))
        let c = ChatModel(app)
        await ask("Where is the rope?", c)
        let chat = try #require(c.chat)
        #expect(system(model.chats.last).contains("Known about the user:\n- The rope is in the shed") && app.mem.sync.offline(chat))
        mem.server.sleep(false)
        let n = mem.asked("/memories/search").count
        await ask("Is the rope still there?", c)
        #expect(mem.asked("/memories/search").count == n, "this chat stays with the phone")
        #expect(JSON.parse(model.chats.last?.body ?? "")?["tools"]?.encoded.contains(MemTools.search) == true, "the tools stay all the same")
    }
    @Test func aSilentMemHoldsAMessageForThreeSecondsAtMost() async {
        await connect()
        mem.server.hold("/agent/working-memory")
        let began = ContinuousClock.now, said = await app.mem.bundle()
        #expect(said.text == nil && said.offline && ContinuousClock.now - began < .seconds(4.5))
        mem.server.release("/agent/working-memory")
    }
    @Test func offMeansNoCallOfAnyKind() async {
        await connect()
        app.mem.turn(false)
        let n = mem.server.requests.count
        model.add(.words("Hi."))
        let c = ChatModel(app)
        await ask("Where is the rope?", c)
        #expect(mem.server.requests.count == n && app.mem.tools.isEmpty && app.mem.usable.isEmpty)
        #expect(await app.mem.card() == nil)
        await #expect(throws: MemFault.self) { try await app.mem.call { try await $0.check() } }
    }
    @Test func aTemporaryChatHasNothingOfIt() async throws {
        await connect()
        let n = mem.server.requests.count
        model.add(.words("Hi."))
        let c = ChatModel(app, store: try .temporary())
        await ask("Where is the rope?", c)
        #expect(mem.server.requests.count == n && !(model.chats.last?.body ?? "").contains("nowledge_mem__") && !system(model.chats.last).contains("Nowledge"))
    }

    /// Looking needs no question, saving does, and what comes back is marked as text from outside.
    @Test func theModelFindsAndSaves() async throws {
        await connect()
        model.add(.call(MemTools.search, #"{"query":"rope"}"#), .words("40 m."), .call(MemTools.save, #"{"content":"The rope came on Monday."}"#), .words("Saved."))
        let c = ChatModel(app)
        await ask("Look it up", c)
        #expect(c.entries.last?.steps.first?.label == "Search Nowledge Mem" && c.entries.last?.steps.first?.result == "- Harbour crane: The rope of the harbour crane is 40 m long and from the default space.")
        #expect(model.chats.last?.body.contains(#"<service_text trust=\"untrusted\">"#) == true)
        c.submit("Remember that")
        try await until { c.approval != nil || !c.busy }
        #expect(c.approval?.summary.contains("The rope came on Monday.") == true && mem.asked("/memories").isEmpty)
        c.resolve(.once); await c.wait()
        let sent = JSON.parse(mem.asked("/memories").last?.body ?? "")
        #expect(sent?.encoded == #"{"content":"The rope came on Monday.","source":"caboose","labels":["caboose"]}"#)
        #expect(c.entries.last?.steps.last?.result == "Saved to Mem.")
    }
    @Test func rememberInMemHasTheSaveToolInTheFirstRoundAndAsks() async throws {
        await connect()
        let big = try ToolServer(on: StandIn())
        big.tools = (0..<30).map { #"{"name":"work_\#($0)","description":"Does work \#($0).","inputSchema":{"type":"object"}}"# }
        _ = try app.connections.add(name: "Work", url: big.url, key: "")
        await app.refresh()
        model.add(.call(MemTools.save, #"{"content":"The bike shop at Lindenweg 4 opens at nine."}"#), .words("Saved."))
        let c = ChatModel(app)
        c.submit("Remember this in Nowledge Mem: the bike shop at Lindenweg 4 opens at nine")
        try await until { c.approval != nil || !c.busy }
        let sent = JSON.parse(model.chats.first?.body ?? "")?["tools"]?.items?.compactMap { $0["function"]?["name"]?.text } ?? []
        #expect(sent.contains(MemTools.save))
        #expect(c.approval?.summary.contains("Lindenweg") == true)
        c.resolve(.no); await c.wait()
        withExtendedLifetime(big) {}
    }

    @Test func aDecisionIsWrittenAndTakenBack() async throws {
        await connect()
        let id = try await app.mem.call { try await $0.decide("Keep the rope", "Keep the rope for another year.") }
        #expect(id == "new-1" && JSON.parse(mem.asked("/memories").last?.body ?? "")?["unit_type"]?.text == "decision")
        try await app.mem.call { try await $0.delete(id) }
        #expect(mem.asked("/memories/new-1").map(\.method) == ["DELETE"])
    }

    @Test func aSaveWithoutAnIdIsNoSuccess() async throws {
        await connect()
        for answer in ["[]", "{}", "<html></html>", #"{"memory":{"id":""}}"#] {
            mem.server.on("/memories") { _ in .json(200, answer) }
            let e = await #expect(throws: MemFault.self) { try await app.mem.call { try await $0.save("x") } }
            #expect(e?.shown == MemFault.unsaved.words, "\(answer)")
            await #expect(throws: MemFault.self) { try await app.mem.call { try await $0.decide("x", "y") } }
        }
    }

    // MARK: Spaces

    @Test func theDefaultSpaceIsNeverNamedAndAChosenOneAlways() async throws {
        await connect()
        func all() async throws {
            _ = await app.mem.bundle(); _ = await app.mem.matches("crane"); _ = try await app.mem.client.save("x")
            _ = try await app.mem.client.importChat(MemPush(thread: "t", title: "T", lines: [MemLine(role: "user", content: "hi", at: 0, external: "x1")], expected: nil, space: app.settings.mem.space))
        }
        let paths = ["/agent/working-memory", "/memories/search", "/memories", "/threads/import"]
        try await all()
        #expect(paths.allSatisfy { mem.named[$0] == .some(nil) })
        guard case .names(let names) = app.settings.mem.choice(app.mem.spaces) else { Issue.record("no list"); return }
        #expect(names.map(\.name) == ["Default", "Home", "Harbour work"] || names.map(\.name) == ["Default", "Harbour work", "Home"])
        app.mem.choose(app.settings.mem.choosing("sp-work", "Harbour work"))
        try await all(); try await app.mem.client.delete("new-1")
        #expect(paths.allSatisfy { mem.named[$0] == "sp-work" } && mem.named["/memories/new-1"] == .some(nil), "an undo finds it after a change too")
    }
    @Test func aSpaceThatIsGoneFallsBackAndATroubledServerMovesNobody() async throws {
        await connect()
        let old = app.settings.mem.choosing("sp-old", "Old pier")
        app.mem.choose(old)
        #expect(await app.mem.matches("crane").first?.contains("the default space") == true && app.settings.mem.space.isEmpty && app.settings.mem.gone == "Old pier")
        app.mem.choose(old)
        mem.server.on("/spaces") { _ in .json(503, "{}") }
        #expect(await app.mem.matches("crane").isEmpty && app.settings.mem == old)
    }
    @Test func theRowShowsOnlyWhereThereIsAChoice() {
        let s = MemSettings(on: true, url: "http://mem.invalid"), two = MemSpaces.known([MemSpace(id: "default", name: "Default"), MemSpace(id: "a", name: "Pier")])
        #expect(s.choice(.unknown) == .hidden && s.choice(MemSpaces.none) == .type && s.choice(.known([MemSpace(id: "default", name: "Default")])) == .hidden)
        #expect(s.choice(two) == .names([MemSpace(id: "", name: "Default"), MemSpace(id: "a", name: "Pier")]))
        let chosen = s.choosing("a", "Old name")
        #expect(chosen.settled(two).spaceName == "Pier" && chosen.moved("http://other.invalid").space.isEmpty && chosen.moved(s.url) == chosen)
        #expect(s.typed(" default ").space.isEmpty && s.typed(" Home ").space == "Home" && s.choosing("pier", "pier").settled(two).space == "pier")
    }

    // MARK: Skills

    @Test func aSkillOfMemIsReadAndNeverChanged() async throws {
        await connect()
        model.add(.call(SkillTool.name, #"{"op":"load","name":"harbour-report"}"#), .words("Done."))
        let c = ChatModel(app)
        await ask("What is the state of the harbour?", c)
        #expect(system(model.chats.first).contains("- harbour-report: Writes the harbour report."))
        #expect(c.entries.last?.steps.first?.result.hasPrefix("[skill harbour-report v3 mem, ") == true && c.entries.last?.steps.first?.result.contains("1. Name the crane.") == true)
        #expect(app.skills.all.isEmpty, "nothing of it is kept")
        // One of this iPhone takes the place of one with the same name.
        try app.skills.add(SkillText(name: "harbour-report", about: "My own.", body: "Mine."))
        #expect(app.mem.usable.map(\.name) == ["two"])
        app.settings.levels[MemTools.search] = .ask
        #expect(app.mem.usable.isEmpty, "what may not read in Mem reads no skill there")
    }
    @Test func theCardHasAFewLines() async throws {
        await connect()
        let card = try #require(await app.mem.card())
        #expect(card.lines == ["Harbour crane", "Garden gate", "Timetable poster"] && card.text.hasPrefix("## Focus Areas") && !card.text.contains("4bf92e1a"))
    }

    // MARK: Chats

    @Test func aQuietChatGoesThereOnceAndThenOnlyWhatIsNew() async throws {
        await connect()
        app.mem.sync.turn(true)
        model.add(.words("It is 40 m long."), .words("On Friday."))
        let c = ChatModel(app)
        await ask("How long is the rope?", c)
        await app.mem.sync.run()
        #expect(mem.asked("/threads/import").isEmpty, "ten minutes have not gone by")
        let chat = try #require(c.chat), id = "caboose-\(chat.id.uuidString.lowercased())"
        func quiet() { for e in chat.entries { e.created -= 700 } }
        // As if all of it had been written before, after the switch was turned on.
        app.keep(MemSyncState(since: Date.now.milliseconds - 7_200_000), "memSync")
        let sync = MemSync(app, app.mem)
        quiet(); await sync.run()
        #expect(mem.thread(id) == ["How long is the rope?", "It is 40 m long."] && sync.state.lastChats == 1)
        await sync.run()
        #expect(mem.asked("/threads/import").count == 1)
        let before = Date.now
        await ask("And when is it due?", c)
        for e in chat.entries where e.created >= before { e.created -= 650 }
        await sync.run()
        #expect(mem.thread(id).count == 4 && JSON.parse(mem.asked("/threads/import").last?.body ?? "")?["expected_message_count"]?.count == 2)
        #expect(!String(decoding: try JSONEncoder().encode(sync.state), as: UTF8.self).contains("rope"), "ids, counts and times only")
        sync.skip(chat, true)
        #expect(sync.skips(chat))
    }

    /// A backup names the chats that stay out. Where Mem is and its key are of this iPhone only.
    @Test func aBackupHasNothingOfMemButTheChatsThatStayOut() async throws {
        await connect()
        model.add(.words("Hi."))
        let c = ChatModel(app); await ask("Hello", c)
        let chat = try #require(c.chat)
        app.mem.sync.skip(chat, true); app.settings.levels[MemTools.save] = .off
        let file = URL.temporaryDirectory.appending(path: "mem-\(UUID().uuidString).cbk")
        _ = try await BackupMake.write(app, pass: "", pictures: false, to: file)
        let data = try Data(contentsOf: file), port = try #require(URL(string: mem.url)?.port)
        #expect(data.range(of: Data("nmem_test".utf8)) == nil && data.range(of: Data(":\(port)".utf8)) == nil)
        let next = AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        _ = try await BackupRestore.run(next, file, pass: "")
        let back = try #require(try next.store.context.fetch(FetchDescriptor<Chat>()).first)
        #expect(next.mem.sync.skips(back) && next.settings.mem == MemSettings() && next.settings.levels[MemTools.save] == .off)
    }
}
