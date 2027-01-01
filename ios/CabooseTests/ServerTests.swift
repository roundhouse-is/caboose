import CoreData
import Foundation
import SwiftData
import Testing
@testable import Caboose

/// An answer that stops early is a fault, never a short answer.
struct StreamTests {
    private let hel = "data: {\"choices\":[{\"delta\":{\"content\":\"Hel\"}}]}\n\n"
    private func ask(_ replies: StandIn.Reply...) async throws -> (events: [ChatEvent], fault: ServerError?, tries: Int) {
        let s = try StandIn(); replies.forEach { s.add($0) }
        var got: [ChatEvent] = []
        do {
            for try await e in Server(url: s.url, key: "k").chat(ChatRequest(model: "m", messages: [], session: "s", maxOut: nil)) { got.append(e) }
        } catch { return (got, try #require(error as? ServerError), s.chats.count) }
        return (got, nil, s.chats.count)
    }

    @Test func anErrorInsideTheStreamIsToldInTheWordsOfTheServer() async throws {
        let r = try await ask(.raw(hel + "data: {\"error\":{\"message\":\"The engine ran out of memory.\",\"code\":500}}\n\ndata: [DONE]\n\n"))
        #expect(r.events == [.text("Hel")] && r.fault?.message == "The server has a fault of its own (500). Try again later. It said: The engine ran out of memory." && r.fault?.code == 500)
        #expect(try await ask(.raw("data: {\"error\":\"overloaded\"}\n\n")).fault?.message == "The server stopped with an error. Try again. It said: overloaded.")
    }
    @Test func aStreamWithNoEndIsCutOff() async throws {
        let r = try await ask(.raw(hel))
        #expect(r.events == [.text("Hel")] && r.fault?.kind == .cutOff)
        #expect(try await ask(.raw(String(repeating: hel, count: 200), drops: true)).fault?.kind == .cutOff)
    }
    /// Half a tool call must never run.
    @Test func aToolCallThatWasCutIsNotPassedOn() async throws {
        let r = try await ask(.raw(hel + #"data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c","function":{"name":"alarm_set","arguments":"{\"hour_n\":"}}]}}]}"# + "\n\n"))
        #expect(r.fault?.kind == .cutOff && !r.events.contains { if case .calls = $0 { true } else { false } })
    }
    @Test func aServerThatSkipsTheDoneLineIsFine() async throws {
        let r = try await ask(.raw(hel + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n"))
        #expect(r.fault == nil && r.events.last == .done(finish: "stop", model: nil))
    }
    @Test func aStreamThatEndsBeforeItStartsIsTriedAgain() async throws {
        let r = try await ask(.raw(""), .raw(hel + "data: [DONE]\n\n"))
        #expect(r.fault == nil && r.events.first == .text("Hel") && r.tries == 2)
    }
    @Test func piecesOfACallAreJoined() async throws {
        let r = try await ask(.raw(#"data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c","function":{"name":"web_search","arguments":"{\"query\":"}}]}}]}"# + "\n\n"
            + #"data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"x\"}"}}]}}]}"# + "\n\ndata: [DONE]\n\n"))
        #expect(r.events.first == .calls([ToolCall(id: "c", name: "web_search", arguments: #"{"query":"x"}"#)]))
    }
    @Test func refusals() async throws {
        #expect(try await ask(.json(401, "{}")).fault?.message == "The server refused this key. Check it in Settings.")
        #expect(try await ask(.json(503, #"{"error":{"message":"No capacity."}}"#)).fault?.message == "The server has a fault of its own (503). Try again later. It said: No capacity.")
        #expect(try await ask(.json(500, "<html><body>Bad gateway</body></html>")).fault?.message == "The server has a fault of its own (500). Try again later.")
    }
}

struct LookTests {
    @Test func theCheckTellsWhatItFound() async throws {
        let s = try StandIn()
        guard case .listed(let l) = await Server(url: s.url, key: "").look() else { Issue.record("no list"); return }
        #expect(l.models.count == 5 && l.url == s.url && l.kinds)
        #expect(await Server(url: s.url, key: "").voices().map(\.id) == ["anna", "ben"])
        let page = try StandIn(models: "<html>"), bare = try StandIn(models: #"{"data":[]}"#)
        #expect(await Server(url: page.url, key: "").look() == .notAServer)
        #expect(await Server(url: bare.url, key: "").look() == .empty)
        #expect(await Server(url: "http://127.0.0.1:1", key: "").look() == .shut)
    }
}

/// The turn loop against a stand-in, with the screen's side of it played by the test.
@MainActor struct AgentTests {

    /// The words of PhotoRefusalTest on Android and of the recorded answers in `servers/*/error-photo.json`.
    @Test func aRefusalOfAPhotoIsToldFromOtherFaults() {
        for (code, said) in [(500, "image input is not supported - hint: if this is unexpected, you may need to provide the mmproj"), (400, "this model does not support image input"), (404, "No endpoints found that support image input")] {
            #expect(PhotoRefusal.told(.refused(code, said)))
        }
        for said in ["Unsupported image format: webp is not supported", "The image is too large and not supported", "invalid image input", "tools are not supported by this model", "Server error 500"] { #expect(!PhotoRefusal.told(.refused(400, said))) }
        #expect(!PhotoRefusal.told(.refused(429, "image input is not supported")), "a limit is not about the model")
    }
    @Test func aModelThatTakesNoPhotosIsRememberedAndTheChatGoesOn() async throws {
        let no = StandIn.Reply.json(400, #"{"error":{"message":"this model does not support image input"}}"#)
        let s = try StandIn(no, .words("Without it."), no, .words("Again without.")), defaults = UserDefaults(suiteName: UUID().uuidString)!
        let a = AppModel(store: try tempStore(), defaults: defaults)
        try a.connect(url: s.url, key: "", list: ModelList(models: [ServerModel(id: "m"), ServerModel(id: "other")], url: s.url), chatModel: "m")
        #expect(a.caps.vision, "the list does not say")
        let c = ChatModel(a)
        let tinyPng = Data(base64Encoded: "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJRU5ErkJggg==")!
        c.photos = [tinyPng]; c.send(); await c.wait()
        #expect(s.chats.count == 1 && s.chats[0].body.contains("image_url") && c.entries.last?.kind == .fault && c.entries.last?.text.hasPrefix("This model could not read the photo.") == true)
        #expect(!a.caps.vision && AppModel(store: a.store, defaults: defaults).caps.vision == false, "also after a restart")
        c.submit("Then without it."); await c.wait()
        #expect(s.chats.count == 2 && !s.chats[1].body.contains("image_url") && c.entries.last?.text == "Without it.")
        // Another model is asked anew. The photo is an older one now, so the turn goes on without it.
        a.settings.jobs["chat"] = JobPick(model: "other")
        #expect(a.caps.vision)
        c.submit("And you?"); await c.wait()
        #expect(s.chats.count == 4 && s.chats[2].body.contains("image_url") && !s.chats[3].body.contains("image_url") && c.entries.last?.text == "Again without." && !a.caps.vision)
    }

    @Test func theFrontOfThePromptStaysTheSameFromTurnToTurn() async throws {
        let s = try StandIn(.words("First answer."), .words("Second answer."), .words("Third answer."))
        let (a, c) = try saved(s)
        a.memories.save("Likes trains", learned: false)
        c.submit("What time is it?"); await c.wait()
        // What changes in between must not reach the front of an open chat.
        a.memories.save("Lives by the sea", learned: true); a.settings.instructions = "Shout."; a.settings.autoMode = true
        c.submit("Tell me more"); await c.wait()
        c.mode = .search; c.submit("And the sea?", mode: .text); await c.wait()
        let b = s.chats.map(\.body)
        #expect(b.count == 3)
        func tools(_ x: String) -> Substring { x[x.range(of: #""tools":["#)!.lowerBound...] }
        func system(_ x: String) -> Substring { x[..<x.range(of: #"{"role":"user""#)!.lowerBound] }
        #expect(system(b[0]) == system(b[1]) && system(b[1]) == system(b[2]))
        #expect(tools(b[0]) == tools(b[1]) && tools(b[1]) == tools(b[2]))
        #expect(b[0].contains("Likes trains") && b[0].contains("Now: ") && !system(b[1]).contains("Lives by the sea") && !b[1].contains("Shout"))
        // From the second request on, all but the newest message is what the next one starts with.
        let open = b[1].range(of: #"{"role":"user","content":"Tell me more"#)!.lowerBound
        #expect(b[2].hasPrefix(b[1][..<open]))
        #expect(b[1].contains(#"{"role":"assistant","content":"First answer."}"#))
        #expect(b[1].contains("Now: "), "the message with the clock goes out again as it was")
        #expect(Set(s.chats.compactMap { $0.headers["x-roundhouse-session"] }).count == 1)
        // The count of tools is whatever the request carried, so a new tool does not change this test.
        #expect(a.last == LastTurn(model: "auto", usage: Usage(prompt: 1200, cached: 900, completion: 40), tools: JSON.parse(b[2])?["tools"]?.items?.count ?? -1))
    }

    @Test func notNowStopsTheToolAndTheModelIsTold() async throws {
        let s = try StandIn(.call("reminder_add", #"{"title":"Water the plants"}"#), .words("Fine, I left it."))
        let (_, c) = try saved(s)
        c.submit("Remind me to water the plants")
        try await until { c.approval != nil }
        #expect(c.approval?.summary == "Remind you: Water the plants\nCaboose shows a notice then.")
        c.resolve(.no); await c.wait()
        let e = try #require(c.entries.last)
        #expect(e.text == "Fine, I left it." && e.steps.first?.state == .skipped && e.steps.first?.decision == .skipped)
        #expect(s.chats[1].body.contains("The user said no."))
    }

    /// `memory_save` asks here, because it can run in a test without touching the phone.
    @Test func onceAsksAgainAndAlwaysDoesNot() async throws {
        let call = StandIn.Reply.call("memory_save", #"{"text":"Likes tea"}"#)
        let s = try StandIn(call, .words("a"), call, .words("b"), call, .words("c"))
        let (a, c) = try saved(s)
        a.settings.levels["memory_save"] = .ask
        c.submit("one"); try await until { c.approval != nil }; c.resolve(.once); await c.wait()
        #expect(a.memories.all.map(\.text) == ["Likes tea"] && c.entries.contains { $0.kind == .memory })
        c.submit("two"); try await until { c.approval != nil }; c.resolve(.always); await c.wait()
        #expect(a.settings.levels["memory_save"] == .auto)
        c.submit("three"); await c.wait()
        #expect(c.approval == nil && c.entries.filter { $0.role == .assistant }.compactMap { $0.steps.first?.decision } == [.once, .always])
    }

    @Test func autoModeGrantsAndAToolThatIsOffIsNotOffered() async throws {
        let s = try StandIn(.call("memory_save", #"{"text":"Likes tea"}"#), .words("Saved."))
        let (a, c) = try saved(s)
        a.settings.levels = ["memory_save": .ask, "alarm_set": .off]; a.settings.autoMode = true
        c.submit("Remember it"); await c.wait()
        #expect(c.entries.compactMap { $0.steps.first?.decision } == [.auto])
        #expect(!s.chats[0].body.contains("alarm_set") && s.chats[0].body.contains("timer_set"))
    }

    @Test func aCallWithArgumentsThatCannotRunNeverAsksAndTheModelIsTold() async throws {
        let s = try StandIn(.call("timer_set", #"{"minutes_n":20}"#), .words("No timer was set."))
        let (_, c) = try saved(s)
        c.submit("Set a 20 minute timer")
        try await done("the turn ends") { await c.wait() }
        #expect(c.approval == nil)
        let step = try #require(c.entries.flatMap(\.steps).first { $0.tool == "timer_set" })
        #expect(step.state == .failed)
        #expect(s.chats.count == 2)
        #expect(s.chats[1].body.contains("A timer takes 1 second to 24 hours."))
        #expect(c.entries.last?.text == "No timer was set.")
    }

    @Test func stopEndsAnApprovalAndAnAnswer() async throws {
        let s = try StandIn(.call("timer_set", #"{"seconds_n":300}"#), .words(String(repeating: "slow ", count: 200), gap: 0.05))
        let (_, c) = try saved(s)
        c.submit("Timer"); try await until { c.approval != nil }
        c.stop(); await c.wait()
        #expect(c.approval == nil && c.entries.last?.steps.first?.state == .skipped && s.chats.count == 1)
        c.submit("Talk"); try await until { !c.streaming.isEmpty }
        c.stop(); await c.wait()
        let last = try #require(c.entries.last)
        #expect(last.kind == .text && last.text.hasPrefix("slow") && last.text.count < 900, "what was written stays")
        #expect(c.answer == nil, "a stopped answer is not read aloud")
    }

    @Test func searchModeSearchesEvenWhenTheModelDoesNot() async throws {
        let s = try StandIn(.words("From memory."), .words("From the web."))
        let (a, c) = try saved(s)
        a.search = { "Found for \($0)" }
        c.submit("platform length", mode: .search); await c.wait()
        let e = try #require(c.entries.last)
        #expect(e.text == "From the web." && e.steps.first?.tool == "web_search" && e.steps.first?.result == "Found for platform length")
        #expect(s.chats[1].body.contains(#"{\"query\":\"platform length\"}"#))
    }

    @Test func aFaultIsKeptWithWhatWasWritten() async throws {
        let s = try StandIn(.raw("data: {\"choices\":[{\"delta\":{\"content\":\"Half\"}}]}\n\n"), .words("Whole."))
        let (_, c) = try saved(s)
        c.submit("Go"); await c.wait()
        #expect(c.entries.map(\.kind) == [.text, .text, .fault] && c.entries.last?.cut == true && c.entries.last?.text == "The connection to the server was lost.")
        c.regenerate(); await c.wait()
        #expect(c.entries.map(\.text) == ["Go", "Whole."])
    }

    @Test func aModelThatCannotTakeToolsIsAskedWithoutThem() async throws {
        let s = try StandIn(.json(400, #"{"error":{"message":"tools are not supported"}}"#), .words("Plain."))
        let (_, c) = try saved(s)
        c.submit("Hi"); await c.wait()
        #expect(c.entries.last?.text == "Plain." && !s.chats[1].body.contains("\"tools\""))
    }

    @Test func aTurnWithNoWordsIsClosedWithSome() async throws {
        let s = try StandIn(.call("memory_search", #"{"query":"tea"}"#), .raw("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n"), .words("Nothing is known."))
        let (_, c) = try saved(s)
        c.submit("Tea?"); await c.wait()
        #expect(c.entries.last?.text == "Nothing is known." && s.chats[2].body.contains(#""tool_choice":"none""#))
    }

    @Test func aTemporaryChatLeavesNothing() async throws {
        let s = try StandIn(.words("Hello."))
        let (a, _) = try saved(s)
        a.memories.save("Likes trains", learned: false)
        let c = ChatModel(a, store: try .temporary())
        let tinyPng = Data(base64Encoded: "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJRU5ErkJggg==")!
        c.photos = [tinyPng]; c.draft = "Tell me about trains"; c.send(); await c.wait()
        #expect(a.store.search("").isEmpty && a.last == nil)
        #expect(!s.chats[0].body.contains("Likes trains") && !s.chats[0].body.contains("memory_save") && s.chats[0].body.contains("This chat is temporary"))
        let media = c.store.media
        #expect(try !FileManager.default.contentsOfDirectory(atPath: media.path()).isEmpty)
        c.close()
        #expect(!FileManager.default.fileExists(atPath: media.path()))
    }

    @Test func drawingKeepsThePicture() async throws {
        let s = try StandIn()
        let (a, c) = try saved(s)
        c.submit("A red train", mode: .image); await c.wait()
        let e = try #require(c.entries.last)
        let file = try #require(e.file)
        #expect(e.kind == .picture && a.store.data(file) != nil && s.chats.isEmpty)
    }
}

@MainActor struct StoreTests {
    /// A value with the name of one that the system keeps about the same object is mixed up with it.
    @Test func noNameIsOneOfTheSystem() {
        let taken = Store.schema.entities.flatMap { e in e.storedProperties.map(\.name).filter { n in
            [n, "is" + n.prefix(1).uppercased() + n.dropFirst()].contains { NSManagedObject.instancesRespond(to: Selector($0)) }
        }.map { "\(e.name).\($0)" } }
        #expect(taken.isEmpty)
        #expect(NSManagedObject.instancesRespond(to: Selector(("isUpdated"))), "what clashed once")
    }
    @Test func datesComeBackFromTheStore() throws {
        let at = URL.temporaryDirectory.appending(path: UUID().uuidString), began = Date.now, s = try tempStore(at: at)
        let c = Chat(title: "a", system: ""), d = Document(name: "b", about: "", kind: .markdown), e = Entry(order: 0, role: .user, text: "c")
        s.context.insert(c); s.context.insert(d); s.context.insert(e); d.chat = c; e.chat = c
        d.add("text", whole: true); c.changed = .now
        func right(_ c: Chat) -> Bool {
            let d = c.documents[0]
            return [c.created, c.changed, d.created, d.changed, d.newest?.created, c.entries[0].created].allSatisfy { $0.map { $0 > began - 1 && $0 < .now + 1 } == true }
        }
        #expect(right(c))
        try s.context.save()
        #expect(right(c), "after it was saved")
        // The context does not keep its container alive.
        let next = try tempStore(at: at)
        #expect(right(try #require(next.search("").first)), "after the next start")
    }
    @Test func chatsAreFoundPinnedAndDeleted() throws {
        let at = URL.temporaryDirectory.appending(path: UUID().uuidString), s = try tempStore(at: at)
        let a = Chat(title: "Platforms", system: "sys"), b = Chat(title: "Tea", system: "")
        for c in [a, b] { s.context.insert(c) }
        let file = try s.keep(Data([1]), as: "png")
        for e in [Entry(order: 1, role: .assistant, text: "The turntable is 23 m long."), Entry(order: 0, role: .user, text: "How long?", file: file)] { s.context.insert(e); e.chat = a }
        b.changed = .now + 5; a.pinned = true
        try s.context.save()
        #expect(a.ordered.map(\.text) == ["How long?", "The turntable is 23 m long."])
        #expect(s.search("turntable").map(\.title) == ["Platforms"] && s.search("TEA").map(\.title) == ["Tea"] && s.search(" ").map(\.title) == ["Tea", "Platforms"] && s.search("nothing").isEmpty)
        s.delete(a)
        #expect(s.search("").map(\.title) == ["Tea"] && s.data(file) == nil)
        #expect(try s.context.fetch(.init(predicate: #Predicate<Entry> { _ in true })).isEmpty, "its messages go with it")
        #expect(try at.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup == true)
    }
    @Test func aStoreIsThereAfterARestart() throws {
        let at = URL.temporaryDirectory.appending(path: UUID().uuidString)
        let first = try tempStore(at: at)
        MemoryStore(context: first.context).save("Likes trains", learned: true)
        let second = try tempStore(at: at)
        #expect(MemoryStore(context: second.context).all.map(\.text) == ["Likes trains"])
    }
    @Test func aLargeAttachmentComesBackFromTheShippedStore() throws {
        let at = URL.temporaryDirectory.appending(path: "shipped-store-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: at) }
        let words = Data(repeating: 7, count: 1_000_000) + Data(repeating: 9, count: 1_000_000)
        try withShippedSchema { schema in
            do {
                let first = try shippedContainer(schema, at: at)
                let context = first.mainContext
                let chat = Chat(title: "a", system: "")
                let entry = Entry(order: 0, role: .user, text: "q")
                let file = Attached(order: 0, name: "a.pdf", text: FileText(pages: ["words"]))
                file.words = words
                context.insert(chat)
                context.insert(entry)
                context.insert(file)
                entry.chat = chat
                file.entry = entry
                try context.save()
            }
            #expect(FileManager.default.fileExists(atPath: at.appending(path: ".caboose_SUPPORT").path), "the shipped schema stored the attachment outside SQLite")
            let second = try shippedContainer(schema, at: at)
            let files = (try? second.mainContext.fetch(FetchDescriptor<Attached>())) ?? []
            let file = try #require(files.first)
            #expect(file.name == "a.pdf")
            #expect(file.words == words)
        }
    }
    @Test func memoryHoldsAThingOnce() throws {
        // The context does not keep its container alive.
        let store = try Store.temporary(), m = MemoryStore(context: store.context)
        #expect(m.save(" Likes trains ", learned: false) && !m.save("likes TRAINS", learned: true) && !m.save("  ", learned: true))
        #expect(m.matching("red trains") == ["Likes trains"] && m.matching("tea").isEmpty)
        try m.forget(try #require(m.all.first))
        #expect(m.all.isEmpty)
    }
    @Test func groups() {
        let now = Date(timeIntervalSince1970: 1_796_983_200)
        #expect(historyGroup(now - 60, pinned: false, now: now) == "Today" && historyGroup(now - 3 * 86_400, pinned: false, now: now) == "This week" && historyGroup(now - 9 * 86_400, pinned: false, now: now) == "Earlier" && historyGroup(now - 9 * 86_400, pinned: true, now: now) == "Pinned")
    }
    @Test func theKeyIsKeptInTheKeychainOnly() throws {
        let at = "https://\(UUID().uuidString).example"
        defer { Keychain.remove(at) }
        try Keychain.save("rh_test", for: at)
        #expect(Keychain.read(at) == "rh_test")
        let name = UUID().uuidString, d = UserDefaults(suiteName: name)!
        let a = AppModel(store: try .temporary(), defaults: d, secrets: Secrets())
        try a.connect(url: at, key: "rh_test", list: nil, chatModel: "auto")
        #expect(!String(describing: d.dictionaryRepresentation()).contains("rh_test"))
        #expect(AppModel(store: try .temporary(), defaults: d, secrets: Secrets()).key == "rh_test")
        a.signOut()
        #expect(Keychain.read(at) == nil && !a.ready)
    }
}
