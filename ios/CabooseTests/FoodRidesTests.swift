import Foundation
import Testing
@testable import Caboose

/// Food and rides: the marks, the kind of a page, the person's word, the titles, the months, the trip line and the re-sort receipt,
/// all from shopping.json, and the pages and rows that come of them.
@MainActor @Suite struct FoodRidesTests {
    private func makeApp() throws -> AppModel {
        AppModel(store: try Store.temporary(), defaults: UserDefaults(suiteName: "food-\(UUID().uuidString)")!, secrets: Secrets(saved: false))
    }

    private func cases(_ key: String) throws -> [JSON] { try #require(try vectors("shopping")[key]?["cases"]?.items) }

    private func items(_ c: JSON) -> [FoodRides.Item] {
        (c["items"]?.items ?? []).map { i in
            FoodRides.Item(kind: i["kind"]?.text ?? "", day: Day(i["day"]?.text ?? "")!, cents: i["cents"]?.count ?? -1, currency: i["currency"]?.text ?? "")
        }
    }

    // MARK: Vectors

    @Test func spendMarks() throws {
        for c in try cases("spendMarks") {
            var a = OrderRead.Answer()
            a.kind = c["answer"]?["kind"]?.text ?? "none"
            a.booking = c["answer"]?["booking"]?.text ?? "none"
            a.carrier = c["answer"]?["carrier"]?.text ?? ""
            a.parcel = c["answer"]?["parcel"]?.text ?? ""
            #expect(OrderRead.mark(a) == c["expect"]?["mark"]?.text, Comment(rawValue: c["name"]?.text ?? ""))
        }
    }

    @Test func spendKinds() throws {
        for c in try cases("spendKinds") {
            let r = Spend.of(
                marks: (c["marks"]?.items ?? []).compactMap(\.text),
                times: (c["times"]?.items ?? []).compactMap { $0.text.flatMap(Moment.init) },
                expected: Day(c["expected"]?.text ?? ""),
                returnDays: c["returnDays"]?.count ?? 0,
                word: c["word"]?.text ?? ""
            )
            let name = c["name"]?.text ?? ""
            #expect(r.kind == c["expect"]?["kind"]?.text, Comment(rawValue: "\(name): kind \(r.kind)"))
            #expect(r.why == c["expect"]?["why"]?.text, Comment(rawValue: "\(name): why \(r.why)"))
        }
    }

    @Test func spendWord() throws {
        for c in try cases("spendWord") {
            let pages = (c["pages"]?.items ?? []).map { p in
                Spend.Page(sender: p["sender"]?.text ?? "", kind: p["kind"]?.text ?? "", by: p["by"]?.text ?? "", at: Int64(p["at"]?.count ?? 0))
            }
            #expect(Spend.word(pages: pages, sender: c["sender"]?.text ?? "") == c["expect"]?["word"]?.text, Comment(rawValue: c["name"]?.text ?? ""))
        }
    }

    @Test func orderTitle() throws {
        for c in try cases("orderTitle") {
            let got = OrderSummary.title(item: c["item"]?.text ?? "", number: c["number"]?.text ?? "", shop: c["shop"]?.text ?? "", day: Day(c["day"]?.text ?? ""))
            #expect(got == c["expect"]?["title"]?.text, Comment(rawValue: "\(c["name"]?.text ?? ""): \(got)"))
        }
    }

    @Test func spendTitle() throws {
        for c in try cases("spendTitle") {
            let its = (c["items"]?.items ?? []).map { (name: $0["name"]?.text ?? "", qty: $0["qty"]?.count ?? 1) }
            let got = FoodRides.title(kind: c["kind"]?.text ?? "", items: its, to: c["to"]?.text ?? "", shop: c["shop"]?.text ?? "")
            #expect(got == c["expect"]?["title"]?.text, Comment(rawValue: "\(c["name"]?.text ?? ""): \(got)"))
        }
    }

    @Test func spendMonths() throws {
        for c in try cases("spendMonths") {
            let name = c["name"]?.text ?? ""
            let today = try #require(Day(c["today"]?.text ?? ""))
            let months = FoodRides.months(items(c), today: today)
            let want = c["expect"]?["months"]?.items ?? []
            #expect(months.count == want.count, Comment(rawValue: "\(name): months"))
            for (m, w) in zip(months, want) {
                #expect(m.label == w["label"]?.text, Comment(rawValue: "\(name): label \(m.label)"))
                #expect(m.counts == w["counts"]?.text, Comment(rawValue: "\(name): counts \(m.counts)"))
                #expect(m.total.replacingOccurrences(of: ShopMoney.nbsp, with: " ") == w["total"]?.text, Comment(rawValue: "\(name): total \(m.total)"))
            }
            let row = FoodRides.row(items(c), today: today)
            if let w = c["expect"]?["row"], w["title"] != nil {
                #expect(row?.title.replacingOccurrences(of: ShopMoney.nbsp, with: " ") == w["title"]?.text, Comment(rawValue: "\(name): row \(row?.title ?? "none")"))
                #expect(row?.line.replacingOccurrences(of: ShopMoney.nbsp, with: " ") == w["line"]?.text, Comment(rawValue: "\(name): line \(row?.line ?? "none")"))
            } else {
                #expect(row == nil, Comment(rawValue: "\(name): no row"))
            }
        }
    }

    @Test func spendTrip() throws {
        for c in try cases("spendTrip") {
            let got = FoodRides.trip(items(c), from: Day(c["from"]?.text ?? "")!, to: Day(c["to"]?.text ?? "")!)
            #expect(got?.replacingOccurrences(of: ShopMoney.nbsp, with: " ") == c["expect"]?["line"]?.text, Comment(rawValue: "\(c["name"]?.text ?? ""): \(got ?? "none")"))
        }
    }

    @Test func spendMoved() throws {
        for c in try cases("spendMoved") {
            #expect(FoodRides.moved(c["n"]?.count ?? 0) == c["expect"]?["line"]?.text)
        }
    }

    // MARK: Pages and rows

    private func spendFolder(_ app: AppModel, marks: [String], number: String = "", extra: [FolderEntry] = [], sender: String = "orders@dashly.example") -> Folder {
        let shopping = app.shop.openOrCreateShopping()
        let at = Moment("2026-12-21T17:32")!.date(.current)
        var m = FolderMail(id: 1, box: 1, uid: 1, sender: sender, name: "Dashly", subject: "Your receipt", at: at, text: "Pad Thai Box 13.90 EUR")
        m.place = .inside
        var entries = [FolderEntry(id: 1, kind: .item, label: "1", words: "Pad Thai Box", value: "13.90 EUR", quote: "Pad Thai Box", mail: 1, at: at)]
        for (i, mark) in marks.enumerated() { entries.append(FolderEntry(id: 2 + i, kind: .spend, value: mark, quote: mark, mail: 1, at: at)) }
        for e in extra { var e = e; e.id = entries.count + 1; entries.append(e) }
        return app.shop.createOrderFolder(shoppingId: shopping.id, shopName: "Lotus Kitchen", shopDomain: "", orderNumber: number, firstItem: "Pad Thai Box", mails: [m], entries: entries, foundAt: nil)
    }

    @Test func titleIsNeverTheOrderNumber() {
        #expect(OrderSummary.title(item: "01a297a3c9e4f7b2", number: "01a297a3c9e4f7b2", shop: "Boltbox", day: nil) == "Order from Boltbox")
        #expect(OrderSummary.title(item: "", number: "VW-420017", shop: "", day: Day("2026-12-10")) == "Order of Thu 10 Dec")
    }

    @Test func foodNeverGetsReturnOrSteps() throws {
        let app = try makeApp()
        let f = spendFolder(app, marks: [Spend.food, Spend.food])
        let page = try #require(app.store.shopPage(for: f.id))
        #expect(page.kind == Spend.food)
        #expect(page.isSpend && !page.isParcel)
        #expect(app.store.parcelPages().isEmpty)
        let laterStore = LaterStore(defaults: UserDefaults(suiteName: "food-later-\(UUID().uuidString)")!)
        let rows = ActionsDesk.collect(store: app.store, remind: { FolderDesk(app).work.remind($0) }, looked: { _, _ in false }, busy: { _ in false },
                                       timetable: nil, chats: [], laterStore: laterStore, today: Day("2026-12-21")!, zone: .current, region: "DE")
        #expect(!rows.contains { $0.id.contains(f.id.uuidString) })
    }

    @Test func parcelNumberMakesItAnOrder() throws {
        let app = try makeApp()
        let f = spendFolder(app, marks: [Spend.food, Spend.parcel])
        let page = try #require(app.store.shopPage(for: f.id))
        #expect(page.kind == Spend.order)
        #expect(page.isParcel)
    }

    @Test func personsWordFollowsSender() throws {
        let app = try makeApp()
        let first = spendFolder(app, marks: [Spend.food])
        #expect(app.store.shopPage(for: first.id)?.kind == Spend.food)
        let undo = app.shop.setKind(first, to: Spend.order)
        #expect(undo != nil)
        #expect(app.store.shopPage(for: first.id)?.kindBy == Spend.person)
        let second = spendFolder(app, marks: [Spend.food])
        #expect(app.store.shopPage(for: second.id)?.kind == Spend.order)
        let other = spendFolder(app, marks: [Spend.food], sender: "receipts@kwikride.example")
        #expect(app.store.shopPage(for: other.id)?.kind == Spend.food)
    }

    @Test func clearingParcelRowIsNotReceived() throws {
        let app = try makeApp()
        let shopping = app.shop.openOrCreateShopping()
        let at = Moment("2026-12-20T11:15")!.date(.current)
        var m = FolderMail(id: 1, box: 1, uid: 1, sender: "orders@voltwerk.example", name: "Voltwerk", subject: "Order VW-420017", at: at, text: "Expected delivery: Mon 21 Dec")
        m.place = .inside
        let f = app.shop.createOrderFolder(shoppingId: shopping.id, shopName: "Voltwerk", shopDomain: "voltwerk.example", orderNumber: "VW-420017", firstItem: "Nimbus mini PC N5", mails: [m], entries: [
            FolderEntry(id: 1, kind: .stage, value: "ordered", quote: "Order VW-420017", mail: 1, at: at),
            FolderEntry(id: 2, kind: .expect, value: "2026-12-21", due: "2026-12-21", quote: "Expected delivery: Mon 21 Dec", mail: 1, at: at),
            FolderEntry(id: 3, kind: .spend, value: Spend.order, quote: Spend.order, mail: 1, at: at),
        ], foundAt: nil)
        let today = try #require(Day("2026-12-21"))
        let laterStore = LaterStore(defaults: UserDefaults(suiteName: "parcel-later-\(UUID().uuidString)")!)
        let desk = FolderDesk(app)
        func board() -> [ActionRow] {
            ActionRules.build(ActionsDesk.collect(store: app.store, remind: { desk.work.remind($0) }, looked: { _, _ in false }, busy: { _ in false },
                                                  timetable: nil, chats: [], laterStore: laterStore, today: today, zone: .current, region: "DE"), today: today).rows
        }
        let row = try #require(board().first { $0.id == "shop:parcel:\(f.id.uuidString)" })
        let actions = ActionsDesk(laterStore: laterStore)
        let undo = actions.done(row, store: app.store, folders: desk, today: today)
        #expect(undo != nil)
        #expect(app.store.shopPage(for: f.id)?.receivedAt == nil)
        #expect(!board().contains { $0.id == row.id })
        // It stays ended on the last expected day too, and Undo brings it back.
        undo?()
        #expect(board().contains { $0.id == row.id })
    }
}
