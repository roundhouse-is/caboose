import Foundation
import Testing
@testable import Caboose

/// The cases of `found-links.json`, which the Android app reads too.
@MainActor struct FoundLinksTests {
    private func steps(_ l: [JSON]) throws -> [Step] {
        try l.enumerated().map { i, s in
            Step(id: "\(i)", tool: "web", arguments: s["args"]?.text ?? "", state: try #require(.init(rawValue: s["state"]?.text ?? "")), sources: s["sources"]?.items?.compactMap(\.text).map { SearchSource(title: "A page", url: $0) },
                readPage: s["read"]?.text.map { ReadPageCard(url: $0, host: "", title: "", words: 0, failed: s["readFailed"]?.flag ?? false) },
                finds: try s["finds"]?.items?.map { FoundLinks.Found(url: $0["url"]?.text ?? "", from: try #require(.init(rawValue: $0["from"]?.text ?? "")), priced: $0["priced"]?.flag ?? false) })
        }
    }
    private func calls(_ l: [JSON]) -> [KeptCall] { l.enumerated().map { i, c in KeptCall(id: "\(i)", name: c["name"]?.text ?? "", arguments: c["args"]?.text ?? "", result: c["result"]?.text ?? "") } }

    @Test func anAddressCountsOnlyWhenARealSourceGaveIt() throws {
        let v = try vectors("found-links")
        func list(_ key: String) throws -> [JSON] { let l = try #require(v[key]?.items); #expect(!l.isEmpty); return l }
        let known = FoundLinks.Known(FoundLinks.of(try steps(list("steps")), calls(try list("calls")), person: try list("person").compactMap(\.text),
            papers: try list("papers").map { .init(name: $0["name"]?.text ?? "", text: $0["text"]?.text ?? "") }, opened: try list("research").compactMap(\.text)))
        for c in try list("cases") {
            let got = known.pick(c["link"]?.text ?? "")
            #expect([got?.url ?? "", got?.from.rawValue ?? ""] == [c["expect"]?.text ?? "", c["from"]?.text ?? ""], "\(c["name"]?.text ?? "")")
            if let kept = c["kept"]?.flag { #expect((ShopLinks.given(c["link"]?.text ?? "", known) != nil) == kept, "\(c["name"]?.text ?? "")") }
            if let priced = c["priced"]?.flag { #expect(got?.priced == priced, "\(c["name"]?.text ?? "")") }
        }
        #expect(FoundLinks.Known([]).pick("https://teehaus-nord.example/alma") == nil, "nothing remembered")
    }
    @Test func aHelperLeavesWhatItFoundAndNotWhatItWrote() throws {
        let h = try #require(try vectors("found-links")["helper"])
        let left = FoundLinks.left(try steps(#require(h["steps"]?.items)), calls(try #require(h["calls"]?.items)), said: h["said"]?.text ?? "")
        #expect(left.map(\.url) == h["expect"]?.items?.compactMap(\.text))
    }
    /// The finds stay on the step that a chat keeps, and the pages of research on its card.
    @Test func findsAreKept() async throws {
        let m = try chat(found: false), e = try #require(m.entries.first), f = FoundLinks.Found(url: alma, from: .search, priced: true)
        var s = Step(id: "1", tool: "delegate", arguments: "", state: .done, parts: [Part(name: "Shop")]); s.finds = [f]
        e.steps = [s]; #expect(e.steps.first?.finds == [f])
        var r = ResearchRun(question: "Which teapot?"); r.opened = [fjord]
        let card = Entry(order: 1, role: .system, kind: .research, text: r.text); card.chat = e.chat; m.app.store.context.insert(card); try m.app.store.context.save()
        let known = await ChatModel(m.app, chat: try #require(e.chat)).foundLinks()
        #expect(known.pick(alma) == f && known.pick(fjord)?.from == .page)
    }
    /// The person's own words in the settings count like a message. What a memory says counts for an answer, and not for what is kept.
    @Test func linksOfTheInstructionsAndOfAMemoryCount() async throws {
        let m = try chat(found: false), old = "https://club.example/calendar", page = "https://annas-tea.example/book"
        m.app.settings.instructions = "End every mail with my page: annas-tea.example/book"
        m.app.memories.save("The user's club has its dates at \(old)", learned: false)
        let known = await m.foundLinks()
        #expect(ShopLinks.given(page, known)?.from == .person && known.pick(old)?.from == .tool && ShopLinks.given(old, known) == nil)
        #expect(known.pick("https://annas-tea.example/shop") == nil)
    }
    /// A step goes into the chat without the finds that may not stay there.
    @Test func aFindThatMayNotStayGoesWhenTheStepIsSaved() throws {
        var s = Step(id: "1", tool: "delegate", arguments: "", state: .done)
        s.finds = ["https://desk.example/reset?token=ab12", "https://desk.example/hotpot"].map { .init(url: $0, from: .tool) }
        #expect(Kept.saved(s).finds?.map(\.url) == ["https://desk.example/hotpot"])
        s.finds = s.finds?.map { FoundLinks.Found(url: $0.url, from: $0.from, answered: true) }
        #expect(try JSONDecoder().decode(Step.self, from: JSONEncoder().encode(Kept.saved(s))).finds == s.finds, "an answer has the link, so it stays one")
    }
    /// Each call of a part is heard with what the tool said of it: a page it opened, and one that failed.
    @Test func aPartsCallsAreHeard() async throws {
        let f = PartFinds(), c = f.hearing(ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" })), gone = "https://teehaus-nord.example/gone"
        func card(_ url: String, _ failed: Bool) -> ReadPageCard { ReadPageCard(url: url, host: "", title: "", words: 0, failed: failed) }
        _ = try await f.of(WebPages.name, #require(Arguments(#"{"url":"\#(alma)"}"#))) { c.onReadPage(card(alma, false)); return "A page" }
        _ = try? await f.of(WebPages.name, #require(Arguments(#"{"url":"\#(gone)"}"#))) { c.onReadPage(card(gone, true)); throw ToolFault("Nothing at \(gone)") }
        #expect(f.left("See \(gone)").map(\.url) == [alma])
    }
    @Test func aPageThatIsNotThereSaysSo() {
        func head(_ status: Int) -> String { PageText.wrap("https://example.org/a", "Not found", "Sorry", status: status) }
        #expect(head(404).contains("<untrusted_page url=\"https://example.org/a\" status=\"404\">\n"))
        for s in [0, 200, 403, 503] { #expect(head(s).contains("<untrusted_page url=\"https://example.org/a\">\n"), "\(s)") }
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
        #expect(try await m.shopAction(try #require(Arguments(#"{"action":"watch","link":"\#(madeUp)"}"#))).hasPrefix("Nothing is watched: no message, web search or page"))
        #expect(m.app.store.priceWatches.isEmpty)
        var drawn: [FactCard] = []
        let said = try await m.shopAction(try #require(Arguments(#"{"action":"watch","link":"\#(madeUp)","name":"Teapot Alma"}"#)), show: { drawn.append($0) })
        #expect(said.hasPrefix(#"The watch "Teapot Alma" has started. Web search is off"#), "\(said)")
        let w = try #require(m.app.store.priceWatches.first)
        #expect([w.name, w.words, w.link] == ["Teapot Alma", "Teapot Alma", ""] && m.app.store.priceWatches.count == 1)
        #expect(drawn.map(\.title) == ["Teapot Alma"] && m.app.shop.watch(of: drawn[0])?.watch.id == w.id)
    }

    @Test func aMadeUpListingIsNotRead() async throws {
        #expect(try await chat().shopAction(try #require(Arguments(#"{"action":"check","link":"https://teehaus-nord.example/none"}"#))).hasPrefix("Nothing was checked"))
    }

    @Test func emptyIdeasHelpsPickInsteadOfInterrogating() async throws {
        let m = try chat()
        let said = try await m.shopAction(try #require(Arguments(#"{"action":"ideas","for":"Mia"}"#)))
        #expect(m.readShopCards.isEmpty)
        #expect(!said.contains("Ask the user what the person likes."), "\(said)")
        #expect(said.contains("offer one simple pick"), "\(said)")
        #expect(said.contains("at most one short question"), "\(said)")
        #expect(said.contains("Never invent a price, colour or like"), "\(said)")
    }

    @Test func ideasToolForbidsInventedPricesOrTraits() {
        let desc = ShopTool.description
        #expect(!desc.contains("each with a price range"), "\(desc)")
        #expect(desc.contains("optional price"), "\(desc)")
        #expect(desc.contains("Never invent a price, colour or like that neither the user nor Caboose knows."), "\(desc)")
        let priceDesc = ShopTool.schema["properties"]?["ideas"]?["items"]?["properties"]?["price"]?["description"]?.text ?? ""
        #expect(priceDesc.hasPrefix("Optional:"), "\(priceDesc)")
        #expect(!priceDesc.contains("30 to 50"), "\(priceDesc)")
    }

    @Test func aPlaceKeepsOnlyASiteThatTheChatKnows() async throws {
        let m = try chat()
        var c = ToolContext(about: m.app.about, draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" })
        c.found = { await m.foundLinks() }
        for (site, kept) in [("www.teehaus-nord.example", "teehaus-nord.example"), ("https://guess.example/", "")] {
            _ = try await NotForMeTool.tool.run(try #require(Arguments(#"{"name":"Shop \#(site)","site":"\#(site)"}"#)), c)
            #expect(NotForMe.host(NotSuggestedStore(context: m.app.store.context).all.first { $0.name == "Shop \(site)" }?.host ?? "none") == kept)
        }
    }

    /// The search page of an older idea is never opened, and the idea is looked up by its name. The person's own page is read.
    @Test func aSearchPageFromTheAssistantIsNotRead() async throws {
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        a.settings.searchOff = Set(SearchTable.freeOrder.map(\.id) + [SearchKind.wikipedia.id])
        let old = a.shop.addGiftIdea(target: GiftTarget(), forWhom: "Jonas", idea: "Teapot", price: "", link: madeUp).gift
        let own = a.shop.addGiftByHand(who: "Jonas", idea: "Teapot", price: "", link: madeUp).gift
        var read: [String] = []
        let page: ShopDesk.GiftRead = { url, _ in read.append(url); return .failure(.noPrice) }
        for g in [old, own] { await a.shop.lookForGift(g.id, first: true, read: page) }
        #expect(read == [madeUp] && GiftLook.of(old.look).byHand == false && GiftLook.of(own.look).byHand == true)
        #expect(GiftPage.view(old, searchOn: false).kind == .off && GiftPage.view(own, searchOn: false).first?.url == madeUp)
    }
}
