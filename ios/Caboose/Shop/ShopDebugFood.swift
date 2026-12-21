import Foundation

#if DEBUG
/// Debug seeds for Food and rides (`CABOOSE_SEED_SHOP`): the frames of the design, all invented. Today is taken as Mon 21 Dec 2026.
///   food_rides      Your shopping: three orders, a watch, the Food and rides part
///   food_sorted     the same, with the receipt of the once re-sort
///   food_meal       the Pad Thai Box page
///   food_ride       the Kwikride page
///   food_order      Order from Boltbox, received by I have it
@MainActor
enum ShopDebugFood {
    static let modes: Set<String> = ["food_rides", "food_sorted", "food_meal", "food_ride", "food_order"]

    private static func at(_ iso: String) -> Date { Moment(iso)!.date(.current) }

    static func apply(_ mode: String, _ app: AppModel, router: Router) -> Bool {
        guard modes.contains(mode) else { return false }
        let shopping = app.shop.openOrCreateShopping()
        if let p = app.store.shopPage(for: shopping.id) { p.findAsked = 1; p.sortedAt = .now }
        let orders = seedOrders(app, shopping.id)
        let spend = seedSpend(app, shopping.id)
        seedWatch(app, shopping.id)
        try? app.store.context.save()
        switch mode {
        case "food_sorted":
            app.shop.sortedMoved = Array(spend.prefix(4))
            router.path = [.folder(shopping.id)]
        case "food_meal": router.path = [.folder(spend[0])]
        case "food_ride": router.path = [.folder(spend[1])]
        case "food_order": router.path = [.folder(orders[1])]
        default: router.path = [.folder(shopping.id)]
        }
        app.shop.bump()
        return true
    }

    private static func mail(_ id: Int, _ sender: String, _ name: String, _ subject: String, _ when: String, _ text: String) -> FolderMail {
        var m = FolderMail(id: id, box: 1, uid: id, sender: sender, name: name, subject: subject, at: at(when), text: text)
        m.place = .inside
        m.read = true
        return m
    }

    @discardableResult
    private static func order(_ app: AppModel, _ shoppingId: UUID, shop: String, domain: String, number: String, item: String, mails: [FolderMail], entries: [FolderEntry]) -> UUID {
        app.shop.createOrderFolder(shoppingId: shoppingId, shopName: shop, shopDomain: domain, orderNumber: number, firstItem: item, mails: mails, entries: entries, foundAt: nil).id
    }

    private static func seedOrders(_ app: AppModel, _ shoppingId: UUID) -> [UUID] {
        let kestrel = order(app, shoppingId, shop: "", domain: "", number: "KS-77120", item: "",
            mails: [mail(1, "service@mcard.example", "MCARD", "Your payment", "2026-12-15T10:02", "Paid with MCARD x-4417: 89.90 EUR\nKestrel 2 TB SSD"),
                    mail(2, "service@mcard.example", "MCARD", "Delivered", "2026-12-18T12:00", "Your parcel was delivered.")],
            entries: [
                FolderEntry(id: 1, kind: .item, label: "1", words: "Kestrel 2 TB SSD", value: "89.90 EUR", quote: "Kestrel 2 TB SSD", mail: 1, at: at("2026-12-15T10:02")),
                FolderEntry(id: 2, kind: .money, label: "paid", words: "MCARD x-4417", value: "89.90 EUR", quote: "89.90 EUR", mail: 1, at: at("2026-12-15T10:02")),
                FolderEntry(id: 3, kind: .stage, value: "delivered", quote: "Your parcel was delivered.", mail: 2, at: at("2026-12-18T12:00")),
                FolderEntry(id: 4, kind: .spend, value: Spend.parcel, quote: Spend.parcel, mail: 2, at: at("2026-12-18T12:00")),
            ])
        let boltbox = order(app, shoppingId, shop: "Boltbox", domain: "boltbox.example", number: "01a297a3c9e4f7b2", item: "01a297a3c9e4f7b2",
            mails: [mail(1, "orders@boltbox.example", "Boltbox", "Order 01a297a3c9e4f7b2", "2026-12-10T09:30", "Order 01a297a3c9e4f7b2\nTotal 64.80 EUR, MCARD x-4417")],
            entries: [
                FolderEntry(id: 1, kind: .number, label: "order", value: "01a297a3c9e4f7b2", quote: "01a297a3c9e4f7b2", mail: 1, at: at("2026-12-10T09:30")),
                FolderEntry(id: 2, kind: .stage, value: "ordered", quote: "Order 01a297a3c9e4f7b2", mail: 1, at: at("2026-12-10T09:30")),
                FolderEntry(id: 3, kind: .money, label: "paid", words: "MCARD x-4417, as the mail prints it", value: "64.80 EUR", quote: "64.80 EUR", mail: 1, at: at("2026-12-10T09:30")),
                FolderEntry(id: 4, kind: .spend, value: Spend.order, quote: Spend.order, mail: 1, at: at("2026-12-10T09:30")),
            ])
        if let p = app.store.shopPage(for: boltbox) { p.receivedAt = at("2026-12-17T16:00") }
        let nimbus = order(app, shoppingId, shop: "Voltwerk", domain: "voltwerk.example", number: "VW-420017", item: "Nimbus mini PC N5",
            mails: [mail(1, "orders@voltwerk.example", "Voltwerk", "Order VW-420017", "2026-12-20T11:15", "Thank you for your order at Voltwerk.\nNimbus mini PC N5, 1 x 349.00 EUR\nExpected delivery: Wed 23 Dec")],
            entries: [
                FolderEntry(id: 1, kind: .number, label: "order", value: "VW-420017", quote: "VW-420017", mail: 1, at: at("2026-12-20T11:15")),
                FolderEntry(id: 2, kind: .stage, value: "ordered", quote: "Thank you for your order at Voltwerk.", mail: 1, at: at("2026-12-20T11:15")),
                FolderEntry(id: 3, kind: .item, label: "1", words: "Nimbus mini PC N5", value: "349.00 EUR", quote: "Nimbus mini PC N5", mail: 1, at: at("2026-12-20T11:15")),
                FolderEntry(id: 4, kind: .expect, value: "2026-12-23", due: "2026-12-23", quote: "Expected delivery: Wed 23 Dec", mail: 1, at: at("2026-12-20T11:15")),
                FolderEntry(id: 5, kind: .spend, value: Spend.order, quote: Spend.order, mail: 1, at: at("2026-12-20T11:15")),
            ])
        return [nimbus, boltbox, kestrel]
    }

    private struct Buy { var kind: String; var shop: String; var app: String; var sender: String; var when: String; var end: String? = nil
        var items: [(String, Int, String)]; var paid: String; var method: String; var from = ""; var to = ""; var number = "" }

    private static let buys: [Buy] = [
        Buy(kind: Spend.food, shop: "Lotus Kitchen", app: "Dashly", sender: "orders@dashly.example", when: "2026-12-21T17:32", end: "2026-12-21T18:00",
            items: [("Pad Thai Box", 1, "13.90 EUR")], paid: "19.13 EUR", method: "Google Pay", number: "4"),
        Buy(kind: Spend.ride, shop: "Kwikride", app: "Kwikride", sender: "receipts@kwikride.example", when: "2026-12-21T08:12", end: "2026-12-21T08:31",
            items: [("Ride", 1, "11.40 EUR")], paid: "11.40 EUR", method: "card ending 4417", from: "Lindenplatz 4", to: "Westpark Station", number: "KR-5521"),
        Buy(kind: Spend.ride, shop: "Zipp", app: "Zipp", sender: "hello@zipp.example", when: "2026-12-19T12:04", items: [("Scooter, 14 min", 1, "3.85 EUR")], paid: "3.85 EUR", method: "Apple Pay"),
        Buy(kind: Spend.food, shop: "Lotus Kitchen", app: "Dashly", sender: "orders@dashly.example", when: "2026-12-18T19:10",
            items: [("Green curry", 1, "14.20 EUR"), ("spring rolls", 2, "6.40 EUR")], paid: "24.60 EUR", method: "Google Pay"),
        Buy(kind: Spend.food, shop: "Kornkiste", app: "Kornkiste", sender: "order@kornkiste.example", when: "2026-12-16T10:02", items: [("Groceries, 11 items", 1, "38.72 EUR")], paid: "38.72 EUR", method: "card ending 4417"),
        Buy(kind: Spend.ride, shop: "Velmora Transit", app: "Velmora Transit", sender: "tickets@velmora.example", when: "2026-12-15T07:50", items: [("Day ticket, zone A", 1, "7.90 EUR")], paid: "7.90 EUR", method: "Apple Pay"),
        Buy(kind: Spend.food, shop: "Lotus Kitchen", app: "Dashly", sender: "orders@dashly.example", when: "2026-12-12T20:05", items: [("Red curry", 1, "15.90 EUR")], paid: "15.90 EUR", method: "Google Pay"),
        Buy(kind: Spend.food, shop: "Kornkiste", app: "Kornkiste", sender: "order@kornkiste.example", when: "2026-12-08T09:40", items: [("Groceries, 6 items", 1, "21.30 EUR")], paid: "21.30 EUR", method: "card ending 4417"),
        Buy(kind: Spend.ride, shop: "Zipp", app: "Zipp", sender: "hello@zipp.example", when: "2026-12-04T18:22", items: [("Bike, 22 min", 1, "4.80 EUR")], paid: "4.80 EUR", method: "Apple Pay"),
        Buy(kind: Spend.food, shop: "Lotus Kitchen", app: "Dashly", sender: "orders@dashly.example", when: "2026-11-27T19:30", items: [("Pad Thai Box", 1, "13.90 EUR")], paid: "17.63 EUR", method: "Google Pay"),
        Buy(kind: Spend.ride, shop: "Kwikride", app: "Kwikride", sender: "receipts@kwikride.example", when: "2026-11-14T23:05", items: [("Ride", 1, "18.20 EUR")], paid: "18.20 EUR", method: "card ending 4417", to: "Hafenstrasse 12"),
    ]

    private static func seedSpend(_ app: AppModel, _ shoppingId: UUID) -> [UUID] {
        buys.map { b in
            let start = at(b.when)
            var mails = [mail(1, b.sender, b.app, "Your receipt", b.when, "Receipt from \(b.app)\n" + b.items.map { "\($0.0) \($0.2)" }.joined(separator: "\n") + "\nTotal \(b.paid)")]
            if let end = b.end { mails.append(mail(2, b.sender, b.app, "Thank you", end, "Thanks for using \(b.app). Total \(b.paid)")) }
            var entries: [FolderEntry] = []
            func add(_ e: FolderEntry) { var e = e; e.id = entries.count + 1; entries.append(e) }
            for i in b.items { add(FolderEntry(kind: .item, label: "\(i.1)", words: i.0, value: i.2, quote: i.2, mail: 1, at: start)) }
            add(FolderEntry(kind: .money, label: "paid", words: b.method, value: b.paid, quote: b.paid, mail: 1, at: start))
            if !b.number.isEmpty { add(FolderEntry(kind: .number, label: "order", value: b.number, quote: b.number, mail: 1, at: start)) }
            if !b.from.isEmpty { add(FolderEntry(kind: .route, label: "from", value: b.from, quote: b.from, mail: 1, at: start)) }
            if !b.to.isEmpty { add(FolderEntry(kind: .route, label: "to", value: b.to, quote: b.to, mail: 1, at: start)) }
            for m in mails { add(FolderEntry(kind: .spend, value: b.kind, quote: b.kind, mail: m.id, at: m.at)) }
            let firstItem = b.items.first?.0 ?? ""
            return order(app, shoppingId, shop: b.shop, domain: b.shop == b.app ? Providers.domain(b.sender) : "", number: b.number, item: firstItem, mails: mails, entries: entries)
        }
    }

    private static func seedWatch(_ app: AppModel, _ shoppingId: UUID) {
        let watch = ShopWatch(folderId: shoppingId, url: "https://voltwerk.example/halden-arc-7700", host: "voltwerk.example", title: "Halden Arc 7700 16 GB",
                              currency: "EUR", markCents: -1, state: "on", createdAt: at("2026-12-01T10:00"), checkedAt: at("2026-12-21T09:00"))
        watch.prices = [ShopPrice(id: 1, at: at("2026-12-19T09:00"), cents: 52900, deliveryCents: 0, listCents: -1, currency: "EUR", source: "page")]
        app.store.context.insert(watch)
    }
}
#endif
