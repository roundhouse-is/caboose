import Foundation
import Testing
@testable import Caboose

/// Orders that an earlier version kept under the payment service that sent the mail are read once more, by themselves. The same cases on Android.
@MainActor struct ShopSellersTests {
    private let app: AppModel, shopping: UUID
    init() throws {
        app = AppModel(store: try Store.temporary(), defaults: UserDefaults(suiteName: "sellers-\(UUID().uuidString)")!, secrets: Secrets(saved: false))
        let f = Folder(name: "Your shopping", at: Date(milliseconds: 1)); f.state = .kept
        app.store.context.insert(f); app.store.number(f); app.store.context.insert(ShopPage(folderId: f.id, role: "shopping"))
        try app.store.context.save()
        shopping = f.id
    }
    private func order(_ name: String, _ text: String, sender: String = "service@pay.example", from: String = "Payfold", shop: String = "pay.example", given: String = "") -> Folder {
        let f = Folder(name: name, at: Date(milliseconds: 2)); f.state = .kept; f.given = given
        app.store.context.insert(f); app.store.number(f)
        var m = FolderMail(id: f.numbered(), box: 1, uid: 1, messageId: "<\(f.id)@x.example>", sender: sender, name: from, subject: "Receipt", at: Date(milliseconds: 5), text: text); m.place = .inside; m.read = true
        f.mails = [m]
        app.store.context.insert(ShopPage(folderId: f.id, role: "order", parentId: shopping, number: "N-1", shop: shop))
        try? app.store.context.save()
        return f
    }
    private func read(_ shop: String, _ paid: String) -> OrderRead.Answer { var a = OrderRead.Answer(); a.kind = "payment"; a.shop = shop; a.paidWith = paid; return a }
    private func domain(_ f: Folder) -> String? { app.store.shopPage(for: f.id)?.shop }

    @Test func aPaymentServiceIsNoLongerTheShop() async {
        let named = order("Payfold: Kettle", "You paid Kornhaus for a Kettle"), nameless = order("service@pay.example: Lamp", "You paid 20.00 EUR for a Lamp")
        let mine = order("Payfold: Rug", "You paid Webhof for a Rug", given: "Rug for the hall")
        let real = order("Kornhaus: Beans", "Kornhaus: thank you for your order of Beans", sender: "orders@kornhaus.example", from: "Kornhaus", shop: "kornhaus.example")
        let other = order("Tuchmacher: Scarf", "You paid Tuchmacher for a Scarf")
        var asked = 0
        let answer: (FolderMail) async -> OrderRead.Answer? = { m in
            asked += 1
            return m.text.contains("Kettle") ? read("Kornhaus", "Payfold") : m.text.contains("Lamp") ? read("", "Payfold") : m.text.contains("Rug") ? read("Webhof", "Payfold") : read("", "")
        }
        await app.shop.sellersAgain(answer)
        #expect(named.name == "Kornhaus: Kettle"); #expect(domain(named) == ""); #expect(nameless.name == "Order: Lamp"); #expect(domain(nameless) == "")
        #expect(mine.shown == "Rug for the hall", "the name that the person gave stays")
        #expect(real.name == "Kornhaus: Beans" && domain(real) == "kornhaus.example", "a shop that sent its own mail stays")
        #expect(other.name == "Tuchmacher: Scarf"); #expect(asked == 4, "a shop that is not the sender is not read again")
        await app.shop.sellersAgain(answer)
        #expect(asked == 4, "once")
    }

    /// A card that the order was paid with did not send the mail.
    @Test func aShopStaysWhenTheMailNamesOnlyACard() async {
        let f = order("Kornhaus: Tea", "Kornhaus: your order of Tea", sender: "orders@kornhaus.example", from: "Kornhaus", shop: "kornhaus.example")
        await app.shop.sellersAgain { _ in read("", "Silverline card") }
        #expect(f.name == "Kornhaus: Tea" && domain(f) == "kornhaus.example" && f.told.sellerRead)
    }

    @Test func anOrderThatCannotBeReadHoldsUpNoOtherAndIsLeftAfterThreeTries() async {
        let bad = order("Payfold: Kettle", "You paid Kornhaus for a Kettle"), good = order("Payfold: Lamp", "You paid Webhof for a Lamp")
        var asked = 0
        let answer: (FolderMail) async throws -> OrderRead.Answer? = { m in asked += 1; return m.text.contains("Kettle") ? nil : read("Webhof", "Payfold") }
        await app.shop.sellersAgain(answer)
        #expect(good.name == "Webhof: Lamp"); #expect(bad.name == "Payfold: Kettle"); #expect(asked == 2)
        for _ in 0..<4 { await app.shop.sellersAgain(answer) }
        #expect(asked == 4, "three tries, then it is left")
    }

    /// Many bad moments of a server drop no order, and a mail at which it always fails holds up no other.
    @Test func aServerThatFailsIsNoTryOfTheOrder() async {
        let all = ["Kettle", "Lamp", "Rug"].map { order("Payfold: \($0)", "You paid Kornhaus for a \($0)") }
        var asked: [String] = [], well = false, bad = ""
        let answer: (FolderMail) async throws -> OrderRead.Answer? = { m in
            asked.append(m.text)
            if !well || m.text == bad { throw URLError(.badServerResponse) }
            return read("Kornhaus", "Payfold")
        }
        for _ in 0..<5 { await app.shop.sellersAgain(answer) }
        #expect(asked.count == 10, "after two in a row the rest waits")
        bad = asked[0]; well = true
        await app.shop.sellersAgain(answer)
        for f in all { #expect(f.name.hasPrefix(f.mails[0].text == bad ? "Payfold: " : "Kornhaus: "), "\(f.name)") }
        bad = ""; await app.shop.sellersAgain(answer)
        #expect(all.allSatisfy { $0.name.hasPrefix("Kornhaus: ") }, "it is read when the server is well")
    }

    /// The two at the head go behind the third the next time, and are still read when the server can.
    @Test func twoOrdersAtWhichTheServerAlwaysFailsHoldUpNoThird() async throws {
        _ = ["Kettle", "Lamp", "Rug"].map { order("Payfold: \($0)", "You paid Kornhaus for a \($0)") }
        let all = app.store.orderPages(parent: shopping).map(\.0), bad = all.prefix(2).map { $0.mails[0].text }, good = try #require(all.last)
        var asked = 0, well = false
        let answer: (FolderMail) async throws -> OrderRead.Answer? = { m in
            asked += 1
            if !well, bad.contains(m.text) { throw URLError(.badServerResponse) }
            return read("Kornhaus", "Payfold")
        }
        await app.shop.sellersAgain(answer)
        #expect(all.count == 3 && good.name.hasPrefix("Payfold: ") && asked == 2, "after two in a row the rest waits")
        await app.shop.sellersAgain(answer)
        #expect(good.name.hasPrefix("Kornhaus: "))
        for _ in 0..<4 { await app.shop.sellersAgain(answer) }
        well = true; await app.shop.sellersAgain(answer)
        #expect(all.allSatisfy { $0.name.hasPrefix("Kornhaus: ") }, "no failure was a try")
    }

    @Test func withoutAServerItWaitsAndGoesOnWhereItStopped() async {
        let kettle = order("Payfold: Kettle", "You paid Kornhaus for a Kettle"), lamp = order("Payfold: Lamp", "You paid Webhof for a Lamp")
        var asked = 0, left = 1
        let answer: (FolderMail) async -> OrderRead.Answer? = { m in
            asked += 1
            if left == 0 { return nil }
            left -= 1
            return m.text.contains("Kettle") ? read("Kornhaus", "Payfold") : read("Webhof", "Payfold")
        }
        await app.shop.sellersAgain(answer)
        #expect(asked == 2); #expect([kettle.name, lamp.name].filter { $0.hasPrefix("Payfold") }.count == 1)
        left = 9; await app.shop.sellersAgain(answer)
        #expect(asked == 3, "only the one that is left"); #expect(kettle.name == "Kornhaus: Kettle"); #expect(lamp.name == "Webhof: Lamp")
    }
}
