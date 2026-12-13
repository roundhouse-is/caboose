import Foundation
import SwiftData
import Testing
@testable import Caboose

/// Finding by meaning. The cases are those of `MeaningTest` and `PastChatsTest` on Android.
struct MeaningTests {
    /// A store with as many memories as texts, and what was asked for.
    private final class Run {
        let store = try! Store.temporary()
        var ids: [Int: UUID] = [:], asked: [(model: String, texts: [String])] = []
        var rows: [Meaning] { (try? store.context.fetch(FetchDescriptor<Meaning>())) ?? [] }
        var made: Set<Int> { Set(ids.filter { i in rows.contains { $0.owner == i.value } }.keys) }
        func pass(_ texts: [Int: String], _ models: [String] = ["m"], _ answer: (String, [String]) -> Embedded = { .of($1.map { _ in [1, 0] }) }) async -> Meanings.Left {
            for i in texts.keys where ids[i] == nil { let m = Memory(text: "\(i)", learned: false); store.context.insert(m); ids[i] = m.id }
            return await Meanings.pass(store, texts.sorted { $0.key < $1.key }.map { (Subject(kind: .memory, id: ids[$0.key]!), $0.value) }, models) { m, t in asked.append((m, t)); return answer(m, t) }
        }
    }
    private func many(_ n: Int) -> [Int: String] { Dictionary(uniqueKeysWithValues: (1...n).map { ($0, "text \($0)") }) }

    @Test func onlyWhatIsNewIsSent() async {
        let r = Run()
        #expect(await r.pass([1: "a", 2: "b"]) == .nothing); r.asked = []
        _ = await r.pass([1: "a", 2: "b changed", 3: "c"])
        #expect(r.asked.map(\.texts) == [["b changed", "c"]] && r.rows.count == 3); r.asked = []
        _ = await r.pass([1: "a", 2: "b changed", 3: "c"])
        #expect(r.asked.isEmpty, "nothing new, so nobody is asked")
        _ = await r.pass([1: "a"], [])
        #expect(r.made == [1], "what is gone leaves also without a model")
    }
    @Test func aRunIsShortAndSaysThatMoreIsLeft() async {
        let r = Run()
        #expect(await r.pass(many(200)) == .more && r.asked.count == 10 && r.asked.allSatisfy { $0.texts.count <= 16 })
        #expect(await r.pass(many(200)) == .nothing && r.made.count == 200)
    }
    @Test func aBusyServerIsLeftAlone() async {
        let r = Run()
        #expect(await r.pass(many(40)) { _, _ in .busy } == .later && r.asked.count == 1)
    }
    @Test func aModelThatRefusesMakesRoomForTheNext() async {
        let r = Run()
        _ = await r.pass([1: "a"], ["rates", "m"]) { m, t in m == "rates" ? .refused : .of(t.map { _ in [1, 0] }) }
        #expect(r.rows.map(\.model) == ["m"])
        _ = await r.pass([1: "a", 2: "b"], ["rates", "m"])
        #expect(r.asked.last?.model == "m", "one that worked stays")
        _ = await r.pass([1: "a"], ["other"])
        #expect(r.rows.map(\.model) == ["other"])
    }
    @Test func oneTextThatIsRefusedDoesNotStopTheRest() async {
        let r = Run()
        _ = await r.pass(many(48)) { _, t in t.contains("text 20") ? .refused : .of(t.map { _ in [1, 0] }) }
        #expect(r.made == Set(1...16).union(33...48))
    }
    @Test func eachKindHasItsOrderAndAChatIsNamedOnce() {
        let id = (0..<9).map { _ in UUID() }
        let r = Meanings.rank([1, 0], [(Subject(kind: .talk, id: UUID(), chat: id[0]), [0, 1]), (Subject(kind: .talk, id: UUID(), chat: id[1]), [1, 0]), (Subject(kind: .talk, id: UUID(), chat: id[1]), [0.8, 0.6]),
                                       (Subject(kind: .file, id: id[2], chat: id[1]), [0.6, 0.8]), (Subject(kind: .document, id: id[3]), [1, 0]), (Subject(kind: .memory, id: id[4]), [0, 1]), (Subject(kind: .memory, id: id[5]), [0.8, 0.6])])
        #expect(r == .init(chats: [id[1], id[0]], files: [id[3], id[2]], memories: [id[5], id[4]]))
        #expect(Meanings.rank([1, 0], [(Subject(kind: .document, id: id[3]), [0, 1])]).files == [id[3]] && Meanings.rank([1], [(Subject(kind: .document, id: id[3]), [0, 1])]).files.isEmpty)
        struct One: Identifiable { let id: UUID }
        let l = [0, 2, 3, 4].map { One(id: id[$0]) }
        #expect(Meanings.similar([id[0], id[1], id[2], id[3], id[4]], l, found: [l[0]]).map(\.id) == [id[2], id[3]], "what the words found is not shown twice")
    }
    @Test func onlyAModelThatTheListCallsOneIsTaken() {
        func m(_ id: String, _ kind: String, _ window: Int = 0) -> ServerModel { ServerModel(id: id, kind: kind, window: window) }
        var l = ModelList(models: [m("chat", "text"), m("tiny", "embedding", 128), m("b", "embedding", 8192), m("a", "embedding")], url: "http://127.0.0.1")
        #expect(l.embedders == ["a", "b"])
        l.kinds = false; #expect(l.embedders.isEmpty, "names alone say nothing")
        l.kinds = true; l.url = "https://openrouter.ai/api"; #expect(l.service != nil && l.embedders.isEmpty, "a paid service")
    }
    @Test func numbersAreReadInOrderAndComparedByDirection() throws {
        func read(_ s: String) -> [[Float]]? { Vector.read(Data(s.utf8), 2) }
        let v = try #require(read(#"{"data":[{"index":1,"embedding":[0,2]},{"index":0,"embedding":[3,4]}]}"#))
        #expect(abs(v[0][0] - 0.6) < 1e-6 && abs(Vector.alike(v[1], Vector.of(Vector.data(v[0])))! - 0.8) < 1e-6 && Vector.alike([1, 0, 0], v[0]) == nil)
        for bad in ["{}", "<html>", #"{"data":[{"embedding":[1,2]}]}"#, #"{"data":[{"embedding":[1]},{"embedding":[2]}]}"#, #"{"data":[{"embedding":[0,0]},{"embedding":[1,2]}]}"#] { #expect(read(bad) == nil, "\(bad)") }
    }

    // MARK: Past chats

    private static let day = Date(timeIntervalSince1970: 1_796_800_000)
    private func find(_ words: String, _ like: [String: Double]? = nil, papers: [PastChat.Paper] = []) -> String {
        func chat(_ id: String, _ title: String, _ asked: String, _ answer: String, _ p: [PastChat.Paper] = []) -> PastChat { PastChat(id: id, title: title, lines: [.init(user: true, text: asked, at: Self.day), .init(user: false, text: answer, at: Self.day)], papers: p) }
        let chats = [chat("bbbbbbbb-2", "Bread", "How long does bread need to rise?", "About two hours.", papers), chat("aaaaaaaa-1", "Flat hunting", "Which flat should we take?", "You decided on the flat in Linden Street."), chat("cccccccc-3", "Old flat", "My flat has a broken heater", "Call the landlord.")]
        return PastChats.search(chats, words, all: true, now: Self.day, room: 4_000, like: like.map { l in { texts in texts.compactMapValues { t in l.first { t.contains($0.key) }?.value } } })
    }
    @Test func aChatWithOtherWordsIsFoundByItsMeaning() {
        let r = find("boiler", ["broken heater": 0.5, "bread": 0.2])
        #expect(r.hasPrefix("Nearest in meaning: [Old flat](chat:cccccccc), [Bread](chat:bbbbbbbb)\nNo chat has these words. These may be") && r.contains("Call the landlord."))
        let s = Step(id: "1", tool: PastChats.name, arguments: "{}", state: .done, result: r), one = Step(id: "1", tool: PastChats.name, arguments: "{}", state: .done, result: find("boiler", ["broken heater": 0.5]))
        #expect(PastChats.ways(s).count == 2 && PastChats.unlinked("I found nothing.", [s]).isEmpty && PastChats.unlinked("I found nothing.", [one]).isEmpty && PastChats.unlinked("In Old flat.", [s]).count == 1)
    }
    @Test func wordsAndMeaningTogetherComeFirst() {
        #expect(find("flat", ["broken heater": 0.5, "bread": 0.4]).split(separator: "\n")[0] == "Found in: [Old flat](chat:cccccccc), [Flat hunting](chat:aaaaaaaa), [Bread](chat:bbbbbbbb)")
        #expect(find("flat") == find("flat", [:]))
    }
    @Test func aDocumentIsFoundByItsWordsWithItsChat() {
        let plan = PastChat.Paper(name: "Baking plan", text: String(repeating: "Line.\n", count: 200) + "The rye loaf stays in for fifty minutes.", at: Self.day)
        let r = find("rye loaf", papers: [plan])
        #expect(r.hasPrefix("Found in: [Bread](chat:bbbbbbbb)") && r.contains("Document \"Baking plan\": ") && r.contains("fifty minutes"))
        #expect(find("baking", papers: [plan]).contains("Baking plan") && !find("", papers: [plan]).contains("Baking plan"), "a list of a time is of what was said")
        #expect(!find("hours rise", papers: [.init(name: "Rising", text: "About two hours.", at: Self.day)]).contains("Document"), "made of an answer, so it is found once")
    }

    /// From the chat to the rows, the tool and the search, and away with what is deleted.
    @Test func whatIsKeptIsLearnedFoundAndForgotten() async throws {
        let s = try StandIn(.words("Call the landlord."), .words("Two hours."), .call(PastChats.name, #"{"words":"boiler"}"#), .words("It was the heater."))
        // Anything warm is one direction, all else the other.
        s.on("/v1/embeddings") { r in
            let texts = JSON.parse(r.body)?["input"]?.items?.compactMap(\.text) ?? []
            return .json(200, "{\"data\":[\(texts.map { "{\"embedding\":\($0.contains("heater") || $0.contains("boiler") ? "[1,0.1]" : "[0.1,1]")}" }.joined(separator: ","))]}")
        }
        let a = AppModel(store: try .saved(at: .temporaryDirectory.appending(path: UUID().uuidString)), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        var list = try #require(ModelList.parse(Data(StandIn.models.utf8), url: s.url))
        list.models.append(ServerModel(id: "embed", kind: "embedding"))
        try a.connect(url: s.url, key: "", list: list, chatModel: "auto")
        let heater = ChatModel(a); heater.submit("My heater is broken"); await heater.wait()
        let bread = ChatModel(a); bread.submit("How long does bread rise?"); await bread.wait()
        a.memories.save("Prefers trains", learned: false)
        func rows() -> Int { (try? a.store.context.fetchCount(FetchDescriptor<Meaning>())) ?? 0 }
        #expect(await a.near("boiler") == nil && !s.paths.contains("/v1/embeddings"), "nothing to compare with yet")
        #expect(await a.learnMeanings() == .nothing && rows() == 3)
        #expect(await a.near("boiler")?.chats.first == heater.chat?.id)
        let third = ChatModel(a); third.submit("What was wrong with the boiler?"); await third.wait()
        #expect(s.chats.last?.body.contains("Nearest in meaning: [") == true && s.chats.last?.body.contains("Call the landlord.") == true)

        let quiet = ChatModel(a, store: try .temporary()); quiet.submit("My heater is a secret"); await quiet.wait()
        _ = await a.learnMeanings()
        #expect(!s.requests.contains { $0.path == "/v1/embeddings" && $0.body.contains("secret") })
        let before = rows()
        a.store.delete(try #require(heater.chat))
        #expect(rows() == before - 1)
        a.store.delete([try #require(bread.entries.last)])
        try a.store.context.save()
        #expect(rows() == before - 2, "the row of a question goes with its answer")

        a.settings.levels[PastChats.name] = .off
        let asked = s.paths.filter { $0 == "/v1/embeddings" }.count
        #expect(await a.near("boiler") == nil); _ = await a.learnMeanings()
        #expect(s.paths.filter { $0 == "/v1/embeddings" }.count == asked, "nobody can search, so nothing is sent")
    }
}
