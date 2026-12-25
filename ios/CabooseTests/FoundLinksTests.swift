import Foundation
import Testing
@testable import Caboose

/// The cases of `found-links.json`, which the Android app reads too.
@MainActor struct FoundLinksTests {
    @Test func anAddressCountsOnlyWhenARealSourceGaveIt() throws {
        let v = try vectors("found-links")
        func list(_ key: String) throws -> [JSON] { let l = try #require(v[key]?.items); #expect(!l.isEmpty); return l }
        let steps = try list("steps").enumerated().map { i, s in
            Step(id: "\(i)", tool: "web", arguments: "", state: try #require(.init(rawValue: s["state"]?.text ?? "")), sources: s["sources"]?.items?.compactMap(\.text).map { SearchSource(title: "A page", url: $0) },
                readPage: s["read"]?.text.map { ReadPageCard(url: $0, host: "", title: "", words: 0, failed: s["readFailed"]?.flag ?? false) })
        }
        let calls = try list("calls").enumerated().map { i, c in KeptCall(id: "\(i)", name: c["name"]?.text ?? "", arguments: c["args"]?.text ?? "", result: c["result"]?.text ?? "") }
        let found = FoundLinks.of(steps, calls, person: try list("person").compactMap(\.text), papers: try list("papers").map { .init(name: $0["name"]?.text ?? "", text: $0["text"]?.text ?? "") })
        for c in try list("cases") {
            let got = FoundLinks.pick(c["link"]?.text ?? "", found)
            #expect([got?.url ?? "", got?.from.rawValue ?? ""] == [c["expect"]?.text ?? "", c["from"]?.text ?? ""], "\(c["name"]?.text ?? "")")
        }
        #expect(FoundLinks.pick("https://teehaus-nord.example/alma", []) == nil, "nothing remembered")
    }

    private let alma = "https://teehaus-nord.example/alma", fjord = "https://kanneundkrug.example/fjord", madeUp = "https://findall.example/search?q=teapot"
    private func search(_ url: String) -> Step { Step(id: UUID().uuidString, tool: "web_search", arguments: "", state: .done, sources: [SearchSource(title: "A shop", url: url)]) }
    /// A chat with one earlier answer whose search gave `alma`, and one search of this turn that gave `fjord`. No web search is set up.
    private func chat(found: Bool = true) throws -> ChatModel {
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        a.settings.searchOff = Set(SearchTable.freeOrder.map(\.id) + [SearchKind.wikipedia.id])
        let c = Chat(title: "Gifts", system: ""); a.store.context.insert(c)
        let e = Entry(order: 0, role: .assistant, text: "Two teapots."); e.chat = c; a.store.context.insert(e)
        if found { e.steps = [search(alma)] }
        try a.store.context.save()
        let m = ChatModel(a, chat: c)
        if found { m.steps = [search(fjord)] }
        return m
    }
    private func ideas(_ links: [String]) throws -> Arguments {
        let l = links.map { #"{"idea":"Teapot","price":"30 EUR"\#($0.isEmpty ? "" : #","link":"\#($0)""#)}"# }
        return try #require(Arguments(#"{"action":"ideas","for":"Mia","ideas":[\#(l.joined(separator: ","))]}"#))
    }
    private func shown(_ m: ChatModel) -> [String]? { m.readShopCards.last.flatMap { ShopIdeasNote.decode($0.1) }?.ideas.map(\.link) }

    @Test func anIdeaKeepsOnlyALinkThatTheChatFound() async throws {
        let m = try chat()
        let said = try await m.shopAction(ideas([alma, fjord, madeUp, "https://teehaus-nord.example/none", ""]))
        #expect(shown(m) == [alma, fjord, "", "", ""])
        #expect(said.contains("2 links were left out"), "\(said)")
        #expect(try await !m.shopAction(ideas([alma, ""])).contains("left out"))
        let none = try chat(found: false), told = try await none.shopAction(ideas([alma]))
        #expect(shown(none) == [""] && told.contains("1 link was left out"), "\(told)")
    }

    @Test func aWatchOnAMadeUpPageGoesByTheName() async throws {
        let m = try chat()
        #expect(try await m.shopAction(try #require(Arguments(#"{"action":"watch","link":"\#(madeUp)","name":"Teapot Alma"}"#))) == "No web search is set up, so a watch needs the product's link. Ask the user for it.")
        #expect(try await m.shopAction(try #require(Arguments(#"{"action":"watch","link":"\#(madeUp)"}"#))) == "Ask the user for the product's link or its name.")
    }

    /// The search page of an older idea is never opened, and the idea is looked up by its name. The person's own page is read.
    @Test func aSearchPageFromTheAssistantIsNotRead() async throws {
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        a.settings.searchOff = Set(SearchTable.freeOrder.map(\.id) + [SearchKind.wikipedia.id])
        let old = a.shop.addGiftIdea(target: GiftTarget(), forWhom: "Jonas", idea: "Teapot", price: "", link: madeUp).gift
        let own = a.shop.addGiftByHand(who: "Jonas", idea: "Teapot", price: "", link: madeUp).gift
        var read: [String] = []
        for g in [old, own] { await a.shop.lookForGift(g.id, first: true) { url, _ in read.append(url); return .failure(.noPrice) } }
        #expect(read == [madeUp] && !GiftLook.of(old.look).byHand && GiftLook.of(own.look).byHand)
        #expect(GiftPage.view(old, nil, searchOn: false).kind == .off && GiftPage.view(own, nil, searchOn: false).first?.url == madeUp)
    }
}
