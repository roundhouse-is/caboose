import Foundation
import os
import SQLite3
import SwiftData
import Testing
@testable import Caboose

/// The rules of a gift idea's row and page, against the vectors that the Android app reads too.
@MainActor struct GiftPageTests {
    private func cases(_ key: String) throws -> [JSON] { let l = try #require(vectors("gift-idea")[key]?.items); #expect(!l.isEmpty); return l }
    private func today() throws -> Day { try #require(vectors("gift-idea")["today"]?.text.flatMap(Day.init)) }
    private func ms(_ text: String?) -> Int { text.flatMap { Moment($0) }?.date().milliseconds ?? 0 }

    private func product(_ o: JSON, _ at: Int) -> GiftProduct {
        let host = o["host"]?.text ?? "", name = o["name"]?.text ?? ""
        return GiftProduct(name: name, host: host, url: o["url"]?.text ?? "https://\(host)/\(name)", cents: o["cents"]?.count ?? 0, delivery: o["delivery"]?.count ?? 0, at: at, doubt: o["doubt"]?.flag ?? false)
    }
    private func look(_ o: JSON?) -> GiftLook {
        guard let o else { return GiftLook() }
        let at = ms(o["at"]?.text), tried = ms(o["tried"]?.text)
        return GiftLook(at: at, found: (o["found"]?.items ?? []).map { product($0, at) }, read: o["read"]?.count ?? 0, tried: tried > 0 ? tried : max(at, 1), fault: o["fault"]?.text ?? "",
            kept: o["kept"].map { product($0, at) }, keptFault: o["keptFault"]?.text ?? "", byHand: o["byHand"]?.flag ?? false)
    }
    private func gift(_ o: JSON) -> ShopGift {
        ShopGift(folderId: UUID(), occasion: o["occasion"]?.text ?? ShopGift.other, title: o["title"]?.text ?? "", day: o["day"]?.text ?? "", person: o["person"]?.text ?? "", idea: o["idea"]?.text ?? "glass teapot", price: o["price"]?.text ?? "",
            link: o["link"]?.text ?? "", state: o["state"]?.text ?? ShopGift.idea, look: o["look"].map { look($0).encode() } ?? "")
    }

    @Test func onlyTheWordsOfTheIdeaAreLeft() throws {
        for c in try cases("words") { #expect(GiftPage.words(c["idea"]?.text ?? "", c["names"]?.items?.compactMap(\.text) ?? []) == c["expect"]?.text, "\(c["name"]?.text ?? "")") }
    }
    @Test func noNameOfTheGiftIsInTheWords() throws {
        for c in try cases("asked") { #expect(GiftPage.words(c["idea"]?.text ?? "", GiftPage.names(gift(c))) == c["expect"]?.text, "\(c["name"]?.text ?? "")") }
    }
    @Test func aPriceOfAnotherDaySaysSo() throws {
        for c in try cases("ownDay") { #expect(GiftPage.ownDay(GiftProduct(cents: 100, at: ms(c["at"]?.text)), ms(c["said"]?.text), try today()) == c["expect"]?.text, "\(c["name"]?.text ?? "")") }
    }
    @Test func theSearchOfAllOrdersFindsEveryNameOfAnOrder() throws {
        for c in try #require(vectors("shopping")["orderSearch"]?["cases"]?.items) {
            let f = Folder(name: c["folder"]?.text ?? "", at: .now), p = ShopPage(folderId: f.id, role: "order")
            f.given = c["given"]?.text ?? ""; p.number = c["number"]?.text ?? ""; p.shop = c["shop"]?.text ?? ""
            #expect(ShopAllOrdersView.finds(f, p, c["words"]?.text ?? "") == c["expect"]?.flag, "\(c["name"]?.text ?? "")")
        }
    }
    @Test func aStrangersWordsAreOneShortLine() throws {
        for c in try cases("clean") { #expect(GiftPage.clean(c["text"]?.text ?? "", max: c["max"]?.count ?? 0) == c["expect"]?.text, "\(c["name"]?.text ?? "")") }
    }
    @Test func theRowSaysTheOneThingKnown() throws {
        for c in try cases("rows") {
            let row = GiftPage.row(gift(c), c["watched"].map { product($0, 1) }, try today())
            #expect([row.line.replacingOccurrences(of: "\u{A0}", with: " "), row.lamp.rawValue] == [c["expect"]?.text, c["lamp"]?.text], "\(c["name"]?.text ?? "")")
        }
    }
    @Test func thePageShowsWhatIsThere() throws {
        for c in try cases("views") {
            let want = try #require(c["expect"]), got = GiftPage.view(gift(c), c["watched"].map { product($0, 1) }, searchOn: c["searchOn"]?.flag ?? true)
            func names(_ key: String) -> [String] { want[key]?.items?.compactMap(\.text) ?? [] }
            let name = c["name"]?.text ?? ""
            #expect([got.kind.rawValue, got.firstIs.rawValue, got.first?.name ?? ""] == [want["kind"]?.text, want["first"]?.text, want["card"]?.text ?? ""], "\(name)")
            #expect(got.others.map(\.name) == names("others"), "\(name)")
            #expect(got.doubts.map(\.name) == names("doubts"), "\(name)")
        }
    }
    @Test func theLineSaysFromWhenThePricesAre() throws {
        for c in try cases("lookedUp") { #expect(GiftPage.lookedUp(look(c["look"]), try today()) == c["expect"]?.text, "\(c["name"]?.text ?? "")") }
    }
    @Test func theHeadSaysForWhomAndWhen() throws {
        for c in try cases("heads") { #expect(GiftPage.forWhom(gift(c)) == c["expect"]?.text, "\(c["name"]?.text ?? "")") }
    }
    @Test func aPageOfSearchResultsIsTold() throws {
        for c in try cases("searchPages") { #expect(ShopLinks.isSearch(c["link"]?.text ?? "", priced: c["priced"]?.flag ?? false) == c["expect"]?.flag, "\(c["link"]?.text ?? "")") }
    }
    @Test func aLinkOfTheAssistantIsAPageThatWasFound() throws {
        for c in try cases("given") {
            let found = FoundLinks.Found(url: c["found"]?.text ?? "", from: try #require(.init(rawValue: c["from"]?.text ?? "")), priced: c["priced"]?.flag ?? false)
            #expect((ShopLinks.given(c["link"]?.text ?? "", .init([found])) != nil) == c["expect"]?.flag, "\(c["name"]?.text ?? "")")
        }
    }
    @Test func anIdeaFromBeforeIsThePersonsUnlessACardNamesIt() throws {
        for c in try cases("typedBefore") {
            let cards = try #require(c["cards"]?.items).flatMap { ShopIdeasNote.named(#"{"ideas":[\#($0.encoded)]}"#) }
            #expect(GiftPage.typedBefore(id: c["id"]?.text ?? "", idea: c["idea"]?.text ?? "", link: c["link"]?.text ?? "", cards: cards) == c["expect"]?.flag, "\(c["name"]?.text ?? "")")
        }
    }
    /// Rows of 0.19.0 have no word of who gave the link. The person's own stays without a price, the assistant's goes by its name.
    @Test func ideasFromBeforeAreToldApartOnce() throws {
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!), context = a.store.context
        let lumi = "https://millstreet.example/lumi", alma = "https://teehaus-nord.example/alma", old = GiftLook(tried: 5, keptFault: "noprice")
        func idea(_ words: String, _ link: String) -> ShopGift { let g = a.shop.addGiftByHand(who: "Mia", idea: words, price: "", link: link).gift; g.look = old.encode(); return g }
        let typed = idea("Glass lamp", lumi), carded = idea("Teapot", alma), brought = idea("Milk pan", alma), none = idea("Tea", "")
        let c = Chat(title: "Gifts", system: ""); context.insert(c)
        let note = ShopIdeasNote(forWhom: "Mia", ideas: [.init(idea: "Teapot", link: alma, kept: true, giftId: carded.id.uuidString)])
        let e = Entry(order: 0, role: .system, kind: .shopIdeas, text: note.encode()); e.chat = c; context.insert(e); try context.save()
        a.shop.settleGifts([.init(idea: "Milk pan", link: alma, giftId: "7")])
        context.delete(c); try context.save(); a.shop.settleGifts()
        #expect([typed, carded, brought, none].map { GiftLook.of($0.look).byHand } == [true, false, false, nil])
        #expect(GiftPage.view(typed, nil, searchOn: false).first?.url == lumi && GiftPage.view(carded, nil, searchOn: false).first == nil)
    }
    @Test func theCardSaysWhatAPriceRestsOn() throws {
        for c in try cases("priceLines") {
            let idea = ShopIdeasNote.Idea(idea: "Teapot", price: c["price"]?.text ?? "", link: c["link"]?.text ?? "", from: c["from"]?.text)
            #expect(idea.priceLine == c["expect"]?.text && !idea.opens.isEmpty == c["opens"]?.flag, "\(c["name"]?.text ?? "")")
        }
        #expect(ShopIdeasNote.decode(#"{"kind":"ideas","forWhom":"","ideas":[{"idea":"Teapot","price":"","link":"","kept":false,"giftId":""}],"occasion":"","title":"","day":"","eventKey":"","person":"","at":0}"#)?.ideas.count == 1, "a card from before opens")
    }
    @Test func onlyWebLinksOpen() {
        for good in ["https://teehaus-nord.example/a", "http://teehaus-nord.example/a"] { #expect(GiftPage.web(good)); #expect(ShopDesk.shopLink(good) == good) }
        for bad in ["", "javascript:alert(1)", "file:///x", "caboose://shop", "teehaus-nord.example", "https://"] { #expect(ShopDesk.shopLink(bad) == nil, "\(bad)") }
    }
    /// What stands in a restored file is a stranger's text as well.
    @Test func aLookThatCannotBeReadIsNoLook() {
        #expect(GiftLook.of("") == GiftLook() && GiftLook.of("{broken") == GiftLook())
        let bad = GiftLook(tried: 5, kept: GiftProduct(name: "Lumi\u{202E}", host: "millstreet.example", url: "javascript:alert(1)", cents: 100),
            bought: GiftProduct(name: "Al\u{2066}ma", host: "teehaus-nord.example", url: "https://teehaus-nord.example/a", cents: 100))
        let read = GiftLook.of(bad.encode())
        #expect(read.kept == nil && read.bought?.name == "Alma" && read.tried == 5)
        #expect(GiftLook.of(#"{"tried":7,"later":1}"#).tried == 7, "a field of a later version is left out")
    }
}

/// A store of the last release with gift lists, opened by this one.
@MainActor struct GiftStoreTests {
    @Test func aStoreOfTheLastReleaseOpensWithAllItsGifts() throws {
        let base = URL.temporaryDirectory.appending(path: "gift-migrate-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: base) }
        let nowDir = base.appending(path: "now"), oldDir = base.appending(path: "old")
        try withShippedSchema { schema in
            // The schema of the last release: a gift had no look.
            func strip(_ value: Any, gift: Bool = false) -> Any? {
                if let dict = value as? [String: Any] {
                    if gift, dict["name"] as? String == "look" { return nil }
                    let inGift = gift || dict["name"] as? String == "ShopGift"
                    return dict.compactMapValues { strip($0, gift: inGift) }
                }
                return (value as? [Any])?.compactMap { strip($0, gift: gift) } ?? value
            }
            let raw = try JSONSerialization.jsonObject(with: JSONEncoder().encode(schema))
            let oldSchema = try JSONDecoder().decode(Schema.self, from: JSONSerialization.data(withJSONObject: try #require(strip(raw))))
            #expect(oldSchema.entities.count == schema.entities.count)
            let folder = UUID(), watch = UUID()
            let gifts = [("Glass teapot", "idea", nil), ("Teekanne für Café Straße 東京 🫖", "bought", watch), ("", "stop", nil), ("Rain cape", "given", nil)] as [(String, String, UUID?)]
            // The rows are written by the app as it is now and moved into a store that the last release made, without the new column.
            do {
                let now = try shippedContainer(schema, at: nowDir)
                for (i, g) in gifts.enumerated() {
                    now.mainContext.insert(ShopGift(folderId: folder, occasion: ShopGift.birthday, title: "Mia's birthday", day: "2027-01-16", eventKey: "cal1:mia", person: "Mia", idea: g.0, price: "30 EUR", link: "https://shop.example/\(i)", state: g.1, watchId: g.2, createdAt: Date(milliseconds: i + 1)))
                }
                try now.mainContext.save()
                try FileManager.default.createDirectory(at: oldDir, withIntermediateDirectories: true)
                _ = try ModelContainer(for: oldSchema, configurations: ModelConfiguration(schema: oldSchema, url: oldDir.appending(path: "caboose.store"), cloudKitDatabase: .none))
            }
            var db: OpaquePointer?
            #expect(sqlite3_open(oldDir.appending(path: "caboose.store").path, &db) == SQLITE_OK)
            func rows(_ sql: String) -> [[String]] {
                var stmt: OpaquePointer?, out: [[String]] = []
                #expect(sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK, "\(String(cString: sqlite3_errmsg(db)))")
                while sqlite3_step(stmt) == SQLITE_ROW { out.append((0..<sqlite3_column_count(stmt)).map { sqlite3_column_text(stmt, $0).map { String(cString: $0) } ?? "" }) }
                sqlite3_finalize(stmt)
                return out
            }
            _ = rows("ATTACH DATABASE '\(nowDir.appending(path: "caboose.store").path)' AS src")
            let columns = rows("PRAGMA main.table_info(ZSHOPGIFT)").map { $0[1] }
            #expect(!columns.contains("ZLOOK") && columns.contains("ZIDEA") && rows("PRAGMA src.table_info(ZSHOPGIFT)").contains { $0[1] == "ZLOOK" })
            let ent = "(SELECT Z_ENT FROM main.Z_PRIMARYKEY WHERE Z_NAME = 'ShopGift')"
            _ = rows("INSERT INTO main.ZSHOPGIFT (\(columns.joined(separator: ", "))) SELECT \(columns.map { $0 == "Z_ENT" ? ent : $0 }.joined(separator: ", ")) FROM src.ZSHOPGIFT")
            _ = rows("UPDATE main.Z_PRIMARYKEY SET Z_MAX = \(gifts.count) WHERE Z_NAME = 'ShopGift'")
            #expect(sqlite3_close(db) == SQLITE_OK)

            let store = Store(try shippedContainer(schema, at: oldDir), media: oldDir.appending(path: "media"), temporary: false), found = store.shopGifts(for: folder).sorted { $0.createdAt < $1.createdAt }
            #expect(found.map(\.idea) == gifts.map(\.0) && found.map(\.state) == gifts.map(\.1) && found.map(\.watchId) == gifts.map(\.2))
            #expect(found.allSatisfy { $0.look.isEmpty && GiftLook.of($0.look) == GiftLook() && $0.price == "30 EUR" && $0.person == "Mia" })
            // A look is kept from now on.
            found.first?.look = GiftLook(words: "teapot", tried: 5).encode()
            try store.context.save()
            #expect(store.shopGifts(for: folder).filter { GiftLook.of($0.look).tried == 5 }.map(\.idea) == ["Glass teapot"])
        }
    }
}

/// Looks in shops for a gift idea, from the kept row to the words that reach the web search and back to the row. All shops are invented and
/// none is asked.
@MainActor struct GiftLooksTests {
    private let s: StandIn, app: AppModel, folder: UUID
    /// How sure the model is that the words are wide. Nil: it does not answer.
    private let wide = OSAllocatedUnfairLock<Double?>(initialState: 0.1)
    /// The pages the web search finds. Nil: it does not answer.
    private let hits = OSAllocatedUnfairLock<[String]?>(initialState: [])

    init() throws {
        s = try StandIn(models: StandIn.models.replacingOccurrences(of: #""data":["#, with: #""data":[{"id":"decision","owned_by":"roundhouse-alias","modality":"decision","roundhouse":{"caps":{"decision":true}}},"#))
        app = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: "gifts-\(UUID().uuidString)")!, secrets: Secrets(saved: false))
        try app.connect(url: s.url, key: "", list: ModelList.parse(Data(StandIn.models.replacingOccurrences(of: #""data":["#, with: #""data":[{"id":"decision","owned_by":"roundhouse-alias","modality":"decision","roundhouse":{"caps":{"decision":true}}},"#).utf8), url: s.url), chatModel: "auto")
        s.on("/v1/systemone") { [wide] r in
            let p = r.body.contains(#""wide""#) ? wide.withLock { $0 } : 0.9
            guard let p else { return .json(500, "{}") }
            return .json(200, #"{"answers":{"wide":{"noul":\#(p)},"same":{"noul":\#(p)}}}"#)
        }
        s.on("/search") { [hits] _ in
            guard let found = hits.withLock({ $0 }) else { return .json(500, "{}") }
            return .json(200, #"{"results":[\#(found.map { #"{"url":"\#($0)","title":"A shop","content":"teapot"}"# }.joined(separator: ","))]}"#)
        }
        // The real search provider asks the stand-in, so a test sees the words as they leave the phone.
        let search = SearchProvider(.searxng, url: s.url)
        app.find = { WebFound(hits: try await search.hits($0)) }
        app.shop.draw = { _ in nil }
        let f = Folder(name: "Your shopping", at: Date(milliseconds: 1)); f.state = .kept
        app.store.context.insert(f); app.store.number(f); app.store.context.insert(ShopPage(folderId: f.id, role: "shopping"))
        try app.store.context.save()
        folder = f.id
    }

    private func idea(_ text: String = "Glass teapot with a warmer", link: String = "", look: GiftLook? = nil) -> UUID {
        let g = ShopGift(folderId: folder, occasion: ShopGift.birthday, title: "Mia's birthday", day: "2027-01-16", eventKey: "cal1:mia", person: "Mia Müller", idea: text, price: "30 to 70 EUR", link: link, look: look?.encode() ?? "")
        app.store.context.insert(g); try? app.store.context.save()
        return g.id
    }
    private func row(_ id: UUID) -> ShopGift { app.store.shopGift(id)! }
    private func look(_ id: UUID) -> GiftLook { GiftLook.of(row(id).look) }
    private var searched: [String] {
        s.requests.filter { $0.path.hasPrefix("/search") }.compactMap { URLComponents(string: s.url + $0.path)?.queryItems?.first { $0.name == "q" }?.value }
    }
    private var asked: [StandIn.Request] { s.requests.filter { $0.path == "/v1/systemone" && $0.body.contains(#""wide""#) } }
    private let alma = "https://teehaus-nord.example/alma", fjord = "https://kanneundkrug.example/fjord"
    private func product(_ url: String, _ name: String, _ cents: Int) -> GiftProduct { GiftProduct(name: name, host: URL(string: url)!.host!, url: url, cents: cents, delivery: 0, at: 1) }
    private var shops: ShopDesk.GiftRead {
        { [alma, fjord] url, _ in
            func page(_ name: String, _ cents: Int, _ delivery: Int) -> Result<ShopCheck.PageResult, ShopCheck.PageFault> {
                .success(.init(title: name, host: URL(string: url)!.host!, url: url, offer: .init(cents: cents, currency: "", deliveryCents: delivery, listCents: -1, title: name)))
            }
            switch url {
            case alma: return page("Teapot \u{202E}Alma\nwith a warmer", 3690, 0)
            case fjord: return page("Teapot Fjord", 3950, 490)
            default: return .failure(.failed)
            }
        }
    }

    /// Two searches for each look: the words, and the words with a shopping verb. Nothing else of the idea leaves the phone.
    @Test func onlyTheWordsOfTheIdeaReachTheWebSearch() async {
        let id = idea("Mias Teekanne für Müller, Café Straße 東京 🫖")
        await app.shop.lookForGift(id, first: true, read: shops)
        let words = "Teekanne für , Café Straße 東京 🫖"
        #expect(look(id).words == words)
        #expect(searched.count == 2 && searched.contains(words) && searched.allSatisfy { $0.hasPrefix(words) })
        let all = searched.joined(separator: "\n") + s.requests.map(\.body).joined(separator: "\n")
        for own in ["Mia", "Müller", "birthday", "2027", "16 Jan", "30 to 70"] { #expect(!all.contains(own), "\(own)") }
        // What the person types into Look again goes as typed, also a name.
        await app.shop.lookForGift(id, words: " teapot blue for Mia ", first: false, read: shops)
        #expect(look(id).words == "teapot blue for Mia" && searched.suffix(2).allSatisfy { $0.hasPrefix("teapot blue for Mia") })
        #expect(row(id).idea == "Mias Teekanne für Müller, Café Straße 東京 🫖", "the idea keeps its own name")
    }

    @Test func theFirstLookFindsShopsAndKeepsThemWithTheIdea() async {
        hits.withLock { $0 = [fjord, alma, "https://gone.example/x"] }
        let id = idea()
        await app.shop.lookForGift(id, first: true, read: shops)
        let l = look(id)
        #expect(l.fault == "" && l.read == 2 && l.at > 0 && l.tried >= l.at)
        #expect(l.found.map(\.name) == ["Teapot Alma with a warmer", "Teapot Fjord"], "a shop's words are cut to one plain line")
        #expect(l.found.map(\.cents) == [3690, 3950] && l.found.map(\.delivery) == [0, 490])
        #expect(GiftPage.row(row(id), nil, Day(.now, .current)).line.hasPrefix("From 36.90"))
        #expect(row(id).price == "30 to 70 EUR" && row(id).person == "Mia Müller")
    }

    /// Coming back, a second tap and a restart, which leaves only the row, start no second search.
    @Test func theFirstTapLooksOnce() async {
        let id = idea(), one = app.shop.openGift(id)
        #expect(one != nil && app.shop.openGift(id) == nil && app.shop.lookAgain(id) == nil, "one look at a time")
        await one?.value
        #expect(searched.count == 2 && app.shop.giftLive.isEmpty && look(id).fault == GiftLook.nothing)
        await app.shop.openGift(id)?.value
        #expect(searched.count == 2)
        await app.shop.lookAgain(id)?.value
        #expect(searched.count == 4, "only a tap looks again")
    }

    /// A look that the phone cut short says so, and does not start again by itself.
    @Test func aLookThatWasCutShortSaysSo() async throws {
        hits.withLock { $0 = [alma] }
        let id = idea(), reading = AsyncStream<Void>.makeStream()
        let work = Task { @MainActor in
            await app.shop.lookForGift(id, first: true) { _, _ in
                reading.continuation.yield()
                try? await Task.sleep(for: .seconds(600))
                return .failure(.failed)
            }
        }
        for await _ in reading.stream { break }
        work.cancel(); await work.value
        #expect(GiftPage.view(row(id), nil, searchOn: true).kind == .stopped)
        let n = searched.count
        await app.shop.lookForGift(id, first: true, read: shops)
        #expect(searched.count == n)
    }

    @Test func aWideIdeaIsAskedAboutOnceAndCanStillBeLookedUp() async throws {
        wide.withLock { $0 = 0.9 }; hits.withLock { $0 = [alma] }
        let id = idea("Something for the garden")
        await app.shop.lookForGift(id, first: true, read: shops)
        #expect(look(id).fault == GiftLook.broad && searched.isEmpty && asked.count == 1)
        let body = try #require(asked.first.flatMap { JSON.parse($0.body) })
        #expect(body["state"] == .obj(("words", .string("Something for the garden"))) && asked[0].body.contains("Do the words name only a wide kind of gift"))
        await app.shop.lookForGift(id, first: false, read: shops)
        #expect(asked.count == 1 && look(id).found.count == 1, "Look in shops anyway does not ask again")
    }

    @Test func withoutAnAnswerOfTheModelItJustLooks() async {
        wide.withLock { $0 = nil }
        await app.shop.lookForGift(idea("Something for the garden"), first: true, read: shops)
        #expect(searched.count == 2)
    }

    @Test func aSearchThatDoesNotAnswerIsNotNothingFound() async {
        hits.withLock { $0 = nil }
        let id = idea()
        await app.shop.lookForGift(id, first: true, read: shops)
        #expect(look(id).fault == GiftLook.silent)
        hits.withLock { $0 = ["https://gone.example/x"] }
        await app.shop.lookForGift(id, first: false, read: shops)
        #expect(look(id).fault == GiftLook.nothing)
    }

    /// The earlier prices stay, with their own day.
    @Test func aFailedSecondLookKeepsTheEarlierPrices() async {
        let old = GiftLook(words: "teapot", at: 1_000, found: [product(alma, "Alma", 3690)], read: 3, tried: 1_000), id = idea(look: old)
        for (h, fault) in [(nil, GiftLook.silent), ([], GiftLook.nothing)] as [([String]?, String)] {
            hits.withLock { $0 = h }
            await app.shop.lookForGift(id, words: "teapot blue", first: false, read: shops)
            let l = look(id)
            #expect(l.found == old.found && l.at == old.at && l.fault == fault && l.tried > l.at)
        }
    }

    @Test func withWebSearchOffOnlyTheKeptLinkIsRead() async {
        app.settings.searchOff = Set(SearchTable.freeOrder.map(\.id) + [SearchKind.wikipedia.id])
        let plain = idea()
        #expect(app.shop.openGift(plain) == nil && look(plain) == GiftLook(), "it looks once web search is on")
        let kept = idea(link: alma)
        await app.shop.lookForGift(kept, first: true, read: shops)
        #expect(look(kept).kept?.cents == 3690 && GiftPage.view(row(kept), nil, searchOn: false).firstIs == .kept)
        let poor = idea(link: "https://millstreet.example/lumi", look: GiftLook(byHand: true))
        await app.shop.lookForGift(poor, first: true) { _, _ in .failure(.noPrice) }
        #expect(look(poor).keptFault == "noprice" && GiftPage.view(row(poor), nil, searchOn: false).first?.url == "https://millstreet.example/lumi")
        #expect(searched.isEmpty)
    }

    /// A link the person kept is exact by itself, so nothing asks whether the words are wide.
    @Test func aKeptLinkIsReadNextToTheSearch() async {
        wide.withLock { $0 = 0.9 }; hits.withLock { $0 = [fjord] }
        let id = idea("Something for the garden", link: alma)
        await app.shop.lookForGift(id, first: true, read: shops)
        let v = GiftPage.view(row(id), nil, searchOn: true)
        #expect(v.first?.url == alma && v.others.map(\.url) == [fjord] && asked.isEmpty)
    }

    @Test func anIdeaTakenOutWhileItLooksDoesNotComeBack() async {
        hits.withLock { $0 = [alma] }
        let id = idea(), shops = shops
        await app.shop.lookForGift(id, first: true) { url, s in
            _ = app.shop.takeOutGift(id)
            return await shops(url, s)
        }
        #expect(app.store.allShopGifts.isEmpty)
    }

    /// Take it out ends the watch of the idea, and Undo brings back what was found and the watch.
    @Test func takenOutEndsTheWatchOfTheIdeaAndUndoBringsBothBack() throws {
        let id = idea(look: GiftLook(words: "teapot", at: 5, found: [product(alma, "Alma", 3690)], tried: 5))
        _ = app.shop.watchGift(id, product(alma, "Alma", 3690))
        let watch = try #require(row(id).watchId), was = look(id), out = try #require(app.shop.takeOutGift(id))
        #expect(out.said == "Idea taken out. Its price is no longer watched." && app.store.shopGift(id) == nil && !on(watch))
        out.undo()
        #expect(look(id) == was && row(id).watchId == watch && on(watch) && app.shop.watched(row(id))?.name == "Alma")
        #expect(app.shop.takeOutGift(idea("Linen apron"))?.said == "Idea taken out")
    }

    private func on(_ watch: UUID) -> Bool { app.store.shopWatch(watch)?.isOn == true }
    /// A watch the person starts from Watching.
    private func ownWatch() -> UUID {
        let offer = PriceRead.Offer(cents: 3690, currency: "EUR", deliveryCents: 0, listCents: -1, title: "Alma")
        return app.shop.addWatch(from: AddWatchSheet.Draft(title: "Alma", host: "teehaus-nord.example", url: alma, offer: offer, markCents: -1)).id
    }

    /// A price of Saturday stays one of Saturday, so the watch reads the page at its next check.
    @Test func aWatchStartsWithTheDayOfThePrice() throws {
        let saturday = Date.now.milliseconds - 5 * 86_400_000, id = idea()
        var p = product(alma, "Alma", 3690); p.at = saturday
        _ = app.shop.watchGift(id, p)
        let w = try #require(row(id).watchId.flatMap(app.store.shopWatch))
        #expect(w.checkedAt?.milliseconds == saturday && w.prices.map(\.at.milliseconds) == [saturday] && app.shop.watched(row(id))?.at == saturday)
    }

    /// Two ideas watch one page with one watch, and it ends with the last of them.
    @Test func aWatchThatAnotherIdeaUsesGoesOn() throws {
        let a = idea(), b = idea("Teapot for the office"), undoFirst = try #require(app.shop.watchGift(a, product(alma, "Alma", 3690)))
        _ = app.shop.watchGift(b, product(alma, "Alma", 3690))
        let w = try #require(row(a).watchId)
        #expect(row(b).watchId == w && app.store.allShopWatches.count == 1)
        let m = try #require(app.shop.boughtGift(a, nil))
        #expect(m.said == "Marked bought. Its price is still watched." && on(w) && app.shop.watched(row(a)) == nil && app.shop.watched(row(b))?.name == "Alma")
        m.undo()
        #expect(app.shop.watched(row(a))?.name == "Alma")
        let move = try #require(app.shop.watchGift(a, product(fjord, "Fjord", 3950)))
        #expect(on(w))
        move()
        #expect(row(a).watchId == w)
        undoFirst()
        #expect(app.shop.watched(row(a)) == nil && app.shop.watched(row(b))?.name == "Alma", "the Undo of the first leaves the second its watch")
        let stop = try #require(app.shop.stopWatchingGift(b))
        #expect(stop.said == "Its price is no longer watched" && !on(w), "the last idea ends it")
        stop.undo()
        #expect(on(w) && app.shop.watched(row(b))?.name == "Alma")
    }

    /// A watch of the person's own is only taken off the idea.
    @Test func aWatchThePersonStartedGoesOn() throws {
        let own = ownWatch(), id = idea()
        _ = app.shop.watchGift(id, product(alma, "Alma", 3690))
        #expect(row(id).watchId == own)
        let stop = try #require(app.shop.stopWatchingGift(id))
        #expect(stop.said == "Taken off this idea. Its price is still watched." && on(own) && app.shop.watched(row(id)) == nil)
        stop.undo()
        #expect(row(id).watchId == own)
        for way in [{ app.shop.givenGift(id) }, { app.shop.boughtGift(id, nil) }, { app.shop.takeOutGift(id) }] as [() -> ShopDesk.GiftMarked?] {
            let done = try #require(way())
            #expect(on(own))
            done.undo()
            #expect(row(id).watchId == own)
        }
        app.shop.watchGift(id, product(fjord, "Fjord", 3950))?()
        #expect(on(own) && row(id).watchId == own)
    }

    /// An idea of an earlier release may hold a watch, and nothing says who started it.
    @Test func aWatchOfAnEarlierReleaseGoesOn() {
        let own = ownWatch(), id = idea()
        row(id).watchId = own
        #expect(app.shop.givenGift(id)?.said == "Marked given. Its price is still watched." && on(own))
    }

    /// The kept page does not answer on the second look: its earlier price keeps its own day next to the new ones.
    @Test func theKeptPriceKeepsItsDayNextToNewOnes() async {
        let lumi = "https://millstreet.example/lumi", saturday = Date.now.milliseconds - 5 * 86_400_000, today = Day(.now, .current)
        hits.withLock { $0 = [alma] }
        var kept = product(lumi, "Lumi", 4800); kept.at = saturday
        let id = idea(link: lumi, look: GiftLook(words: "teapot", at: saturday, tried: saturday, kept: kept))
        await app.shop.lookForGift(id, first: false, read: shops)
        let l = look(id)
        #expect(l.at > saturday && l.kept.map { GiftPage.ownDay($0, l.at, today) } == "Price from \(GiftPage.time(saturday, today))")
        #expect(l.found.map { GiftPage.ownDay($0, l.at, today) } == [""])
        // The other way round: only the kept page answers, and the page says its day.
        kept = product(alma, "Alma", 4800); kept.at = saturday
        let only = idea(link: alma, look: GiftLook(words: "teapot", at: saturday, tried: saturday, kept: kept))
        hits.withLock { $0 = nil }
        await app.shop.lookForGift(only, first: false, read: shops)
        #expect(look(only).kept?.at == look(only).at)
    }

    /// One product for each idea: another moves the watch, and Undo brings back the first with its open deal.
    @Test func watchingAnotherProductMovesTheWatchAndUndoBringsItBack() throws {
        let id = idea()
        _ = app.shop.watchGift(id, product(alma, "Alma", 3690))
        let first = try #require(row(id).watchId)
        #expect(app.shop.watched(row(id))?.cents == 3690)
        let deal = ShopDeal(watchId: first, priceId: 1, cents: 3000); app.store.context.insert(deal)
        let undo = try #require(app.shop.watchGift(id, product(fjord, "Fjord", 3950))), second = try #require(row(id).watchId)
        #expect(app.shop.watched(row(id))?.name == "Fjord" && app.store.shopWatch(first)?.state == "stopped" && deal.gone)
        #expect(app.store.allShopWatches.filter(\.isOn).count == 1)
        undo()
        #expect(row(id).watchId == first && app.store.shopWatch(first)?.isOn == true && app.store.shopWatch(second) == nil && !deal.gone)
        #expect(app.shop.watchGift(id, product(alma, "Alma", 3690)) == nil, "the same page again is no change")
        app.shop.stopWatchingGift(id)?.undo()
        #expect(app.shop.watched(row(id))?.name == "Alma")
        #expect(app.shop.watchGift(id, product(fjord, "Fjord", -1)) == nil, "nothing without a price")
    }

    @Test func boughtEndsTheWatchAndUndoBringsBackExactlyWhatWas() throws {
        let id = idea(look: GiftLook(words: "teapot", at: 5, found: [product(alma, "Alma", 3690)], tried: 5))
        _ = app.shop.watchGift(id, product(alma, "Alma", 3690))
        let was = look(id), watch = row(id).watchId, m = try #require(app.shop.boughtGift(id, product(fjord, "Fjord", 3950)))
        #expect(m.said == "Marked bought. Its price is no longer watched." && row(id).state == ShopGift.bought && look(id).bought?.name == "Fjord")
        #expect(app.shop.watched(row(id)) == nil && GiftPage.view(row(id), nil, searchOn: true).kind == .done)
        m.undo()
        #expect(row(id).state == ShopGift.idea && look(id) == was && row(id).watchId == watch && app.shop.watched(row(id))?.name == "Alma")
        // Not bought, later: the shops are back, and the watch stays ended until the person starts one.
        _ = app.shop.boughtGift(id, nil); app.shop.unmarkGift(id)
        #expect(row(id).state == ShopGift.idea && look(id).found == was.found && look(id).boughtAt == 0 && app.shop.watched(row(id)) == nil)
    }

    @Test func boughtWithoutAWatchAndGivenAfterIt() throws {
        let id = idea(), m = try #require(app.shop.boughtGift(id, nil))
        #expect(m.said == "Marked bought" && look(id).bought == nil && look(id).boughtAt > 0)
        m.undo()
        #expect(row(id).state == ShopGift.idea && look(id).boughtAt == 0)
        _ = app.shop.boughtGift(id, product(alma, "Alma", 3690))
        let bought = look(id), g = try #require(app.shop.givenGift(id))
        #expect(row(id).state == ShopGift.given && look(id) == bought && g.said == "Marked given")
        g.undo()
        #expect(row(id).state == ShopGift.bought && look(id) == bought)
        _ = app.shop.givenGift(id); app.shop.unmarkGift(id)
        #expect(row(id).state == ShopGift.bought && look(id) == bought, "Not given goes back to bought")
    }

    /// The locked backup carries the look both ways, and a backup from before it still opens.
    @Test func theLookIsInTheLockedBackupAndAnOldBackupHasNone() throws {
        let was = GiftLook(words: "teapot 東京", at: 5, found: [product(alma, "Alma", 3690)], tried: 5); _ = idea(look: was)
        let copy = try #require(ShopCopy.of(app.store)), text = String(decoding: try JSONEncoder().encode(copy), as: UTF8.self)
        let folders = app.store.folders
        try JSONDecoder().decode(ShopCopy.self, from: Data(text.utf8)).restore(into: app.store, folders: folders)
        #expect(app.store.allShopGifts.map { GiftLook.of($0.look) } == [was])
        var old = copy; old.gifts = old.gifts?.map { var g = $0; g.look = nil; return g }
        let bare = String(decoding: try JSONEncoder().encode(old), as: UTF8.self)
        #expect(!bare.contains(#""look""#))
        try JSONDecoder().decode(ShopCopy.self, from: Data(bare.utf8)).restore(into: app.store, folders: folders)
        #expect(app.store.allShopGifts.map(\.look) == [""] && app.store.allShopGifts.first?.idea == "Glass teapot with a warmer")
    }
}
