import Foundation
import Testing
@testable import Caboose

/// In a window of 64k with all tools of the phone, a mailbox and folders, "No room in this chat" was the answer to an ordinary request. The
/// requests are in give-way.json, for both phones.
@MainActor struct GiveWayTests {
    private var all: [Tool] { Tools.all + MemTools.all }
    private func requests() throws -> [(say: String, tools: [String])] {
        // Some tools are only on Android.
        let here = Set(all.map(\.name))
        return try #require(try vectors("give-way")["requests"]?.items).map { ($0["say"]?.text ?? "", ($0["tools"]?.items?.compactMap(\.text) ?? []).filter(here.contains)) }
    }
    private func ask(_ n: String) -> String { JSON.obj(("names", .array([.string(n)]))).encoded }
    private func bytes(_ k: ToolKit) -> String { k.next().map(\.encoded).joined() }
    private func cost(_ k: ToolKit) -> Int { k.next().reduce(0) { $0 + Budget.tokens($1.encoded) } }
    private func kit(_ b: Budget, _ order: [String] = [], marked: Set<String> = [], needed: Set<String> = []) -> ToolKit { let k = ToolKit(all, b, extra: order, marked: marked, needed: needed); _ = k.next(); return k }
    /// Gets `n` as a model does and calls it.
    @discardableResult private func use(_ k: ToolKit, _ n: String) -> String? {
        let said = k.find(n) == nil ? k.answer(MoreTools.name, ask(n)) : nil
        _ = k.next(); k.called(n)
        return said
    }

    @Test func anOrdinaryRequestFindsRoomForAllItsTools() throws {
        let requests = try requests()
        #expect(requests.count == 10)
        for w in [61_440, 65_536, 100_000] {
            for r in requests {
                let b = Budget.of(window: w), k = kit(b)
                var used: [String] = []
                for n in r.tools {
                    let said = use(k, n) ?? ""
                    used.append(n)
                    #expect(!said.contains("No room"), "\(w) \(r.say): \(said)")
                    #expect(Set(k.tools.map(\.name)).isSuperset(of: used), "\(w) \(r.say): \(n)")
                }
                #expect(cost(k) <= b.toolTokens, "\(w) \(r.say)")
                #expect(Set(k.tools.map(\.name)).isSuperset(of: ToolShape.safeCore.intersection(ToolShape.of(all, b).core.map(\.name))), "\(w): what every chat needs stays")
            }
        }
    }

    @Test func whatEveryChatIsGivenHasItsRoomFromTheStart() {
        for w in [61_440, 65_536] {
            let b = Budget.of(window: w), k = kit(b)
            #expect(Set(k.tools.map(\.name)).isSuperset(of: GaveWay.given.filter { n in all.contains { $0.name == n } }) && cost(k) <= b.toolTokens, "\(w)")
        }
    }

    /// The head of the prompt is the same in the next turn, and a tool that gave way can be asked for again.
    @Test func theNextTurnStartsWithTheSameBytes() throws {
        let b = Budget.of(window: 61_440), k = kit(b), said = try requests().flatMap(\.tools).compactMap { use(k, $0) }
        let gone = all.map(\.name).filter { n in !k.tools.contains { $0.name == n } }, next = kit(b, k.order, marked: k.markedNames)
        #expect(bytes(k) == bytes(next) && k.order == next.order)
        let more = try #require(k.next().last).encoded
        #expect(gone.allSatisfy(more.contains) && said.contains { $0.contains("Ask for one again") }, "\(said)")
        let base = try #require(ToolShape.of(all, b).core.map(\.name).first(where: gone.contains))
        use(next, base)
        #expect(next.tools.contains { $0.name == base })
        #expect(bytes(next) == bytes(kit(b, next.order, marked: next.markedNames)))
    }

    /// Without the names the model has to ask for the group first. A few more tokens in the text of a tool took them away at 61,440 and 65,536.
    @Test func whatIsOffIsNamedInEveryWindow() throws {
        let named = try #require(try vectors("give-way")["named"]), stays = Set(try #require(named["stays"]?.items).compactMap(\.text) + ["calendar_add", "reminder_add"])
        for w in try #require(named["windows"]?.items).compactMap(\.count) + Array(stride(from: 40_000, to: 128_000, by: 160)) {
            let b = Budget.of(window: w), k = kit(b), there = Set(k.tools.map(\.name)), more = k.next().last?.encoded ?? ""
            // A tool of a server is named only where it could be added.
            let off = all.filter { $0.server.isEmpty }.map(\.name).filter { !there.contains($0) }
            #expect(off.allSatisfy(more.contains), "\(w): \(off)")
            #expect(w < 60_000 || there.isSuperset(of: stays), "\(w): \(stays.subtracting(there))")
        }
    }

    @Test func aToolInUseOrOfAnOpenCardOrAskedForWithItNeverGivesWay() throws {
        let b = Budget.of(window: 61_440), k = kit(b, needed: ["shop"]), every = all.map(\.name)
        use(k, "document_write"); use(k, "shop")
        for n in every {
            _ = k.answer(MoreTools.name, ask(n))
            #expect(Set(k.tools.map(\.name)).isSuperset(of: ["shop", "document_write"] + k.added.filter { $0 != n }) && cost(k) <= b.toolTokens, "\(n)")
        }
        let left = try #require(every.first { n in !k.tools.contains { $0.name == n } })
        #expect(k.answer(MoreTools.name, ask(left)).contains("No room in this chat"))
    }

    @Test func aLargeWindowAndWordsInThePromptAreAsTheyWere() throws {
        let words = ToolKit(all, Budget.of(window: 61_440), gives: false), large = kit(Budget.of(window: 131_072))
        _ = words.next()
        for r in try requests() { for n in r.tools { use(words, n); use(large, n) } }
        #expect(!(words.order + large.order).contains { $0.hasPrefix("-") })
    }
}
