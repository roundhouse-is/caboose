import Foundation
import Testing
@testable import Caboose

/// What an order page takes for a parcel number and shows as an order number. `parcel-numbers.json` is read by the Android app too.
@MainActor @Suite struct OrderBackTests {
    private func cases(_ k: String) throws -> [JSON] { try #require(try vectors("parcel-numbers")[k]?["cases"]?.items) }
    private func note(_ c: JSON) -> Comment { Comment(rawValue: c["name"]?.text ?? "") }

    @Test func aParcelNumberIsOneByItsShapeAndItsPlaceInTheMail() throws {
        for c in try cases("parcels") {
            #expect(ParcelNumber.good(c["number"]?.text ?? "", text: c["text"]?.text ?? "", order: c["order"]?.text ?? "") == c["expect"]?.flag, note(c))
        }
        for c in try cases("orders") { #expect(ParcelNumber.showsOrder(c["number"]?.text ?? "", c["texts"]?.items?.compactMap(\.text) ?? []) == c["expect"]?.flag, note(c)) }
        for c in try cases("shop") { #expect(OrderSummary.shopLine(named: c["named"]?.text ?? "", domain: c["domain"]?.text ?? "").replacingOccurrences(of: "\u{200B}", with: "") == c["expect"]?.text, note(c)) }
        for c in try cases("chosen") {
            let l = (c["entries"]?.items ?? []).enumerated().map { i, e in
                var x = FolderEntry(id: i + 1, kind: .number, label: "tracking", value: e["value"]?.text ?? "", quote: "", mail: 1, at: Date(timeIntervalSince1970: Double(i)))
                if e["typed"]?.flag == true { x.mail = 0 }
                return x
            }
            #expect(ShopTracking.numbers(l).map(\.value) == c["expect"]?.items?.compactMap(\.text), note(c))
        }
    }

    @Test func aReadMailKeepsOnlyAParcelNumberThatLooksLikeOne() throws {
        for c in try cases("parcels") where c["text"]?.text?.isEmpty == false {
            var a = OrderRead.Answer(); a.kind = "dispatch"; a.order = c["order"]?.text ?? ""; a.parcel = c["number"]?.text ?? ""
            let got = OrderRead.accept(text: c["text"]?.text ?? "", sender: "shop@kerzenhof.example", sentAt: .now, answer: a)
            #expect(got.kept.contains { $0.label == "tracking" } == c["expect"]?.flag, note(c))
        }
    }

    @Test func aMailCannotSayThatThePersonHasIt() {
        var a = OrderRead.Answer(); a.kind = "carrier"; a.step = "received"; a.words = "We received your parcel."
        #expect(!OrderRead.accept(text: "We received your parcel.", sender: "a@parcelway.example", sentAt: .now, answer: a).kept.contains { $0.kind == .stage })
    }

    @Test func aWrongNumberOfAnEarlierVersionIsNeitherShownNorLost() {
        var m = FolderMail(id: 1, box: 1, uid: 1, sender: "shop@kerzenhof.example", name: "Kerzenhof", subject: "Sent", at: .now, text: "Shipped: 12 x candle, white")
        m.place = .inside
        let e = FolderEntry(id: 1, kind: .number, label: "tracking", value: "12 x candle, white", quote: "12 x candle, white", mail: 1, at: .now)
        #expect(FolderPapers.counted([m], [e]).isEmpty)
        #expect(FolderState.settle([e], [m]).count == 1)
    }

    @Test func anOrderNumberThatAnEarlierVersionKeptAsTheParcelNumberIsNotShown() {
        let n = "302-1234567-1234567"
        var m = FolderMail(id: 1, box: 1, uid: 1, sender: "shop@kerzenhof.example", name: "Kerzenhof", subject: "Sent", at: .now, text: "Your parcel: \(n)")
        m.place = .inside
        let l = [FolderEntry(id: 1, kind: .number, label: "order", value: n, quote: n, mail: 1, at: .now), FolderEntry(id: 2, kind: .number, label: "tracking", value: n, quote: n, mail: 1, at: .now)]
        #expect(ShopTracking.numbers(FolderPapers.counted([m], l)).isEmpty)
    }

    @Test func aShopNamedByItsSiteBreaksAtItsDots() {
        #expect(OrderSummary.shopLine(named: "kerzenhof.example", domain: "kerzenhof.example") == "kerzenhof.\u{200B}example")
    }
}
