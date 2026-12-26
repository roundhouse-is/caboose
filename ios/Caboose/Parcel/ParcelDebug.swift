#if DEBUG
import CoreImage
import Foundation
import UIKit

/// Debug builds only: invented parcels to pick up from `CABOOSE_SEED_PARCEL`: `last` (its last day), `waiting`, `unsure`, `money`, `link` (a code
/// that waits for a tap), `locker`, `number` (no code), `order` (the page of its order) or `shopping` (the page of Your shopping).
/// `CABOOSE_SEED_PARCEL_OPEN` opens its `page` or `code`.
enum ParcelDebug {
    static var seed: String? { Debug.env["CABOOSE_SEED_PARCEL"].flatMap { $0.isEmpty ? nil : $0 } }
    private static let id = "seed-parcel", text = "PW1|551200987705|K7F3"

    static func apply(_ app: AppModel, router: Router) {
        guard let mode = seed else { return }
        app.shop.skipAutoCheck = true
        let url = "http://127.0.0.1:1/"
        app.settings.servers = [ModelServer(id: ModelServer.first, url: url, name: "Roundhouse")]
        app.settings.out = false; app.greeting = false;
        app.states.set(url, list: ModelList(models: [ServerModel(id: "auto", tools: true)], url: url)); app.states.set(url, link: .ok)
        if let l = Settings.Look(rawValue: Debug.env["CABOOSE_SEED_THEME"]?.lowercased() ?? "") { app.settings.look = l }
        let now = Moment("\(["last", "order"].contains(mode) ? "2027-01-13" : "2027-01-08")T10:00")!.date(.current), at = Moment("2027-01-07T09:00")!.date(.current)
        app.folders.now = { now }
        var order = ""
        if mode == "order" || mode == "shopping" {
            let home = app.shop.openOrCreateShopping(), f = Folder(name: "Voltwerk: desk lamp", at: at)
            app.store.shopPage(for: home.id)?.findAsked = 1
            f.state = .kept
            app.store.context.insert(f)
            app.store.context.insert(ShopPage(folderId: f.id, role: "order", parentId: home.id, number: "VW-418833", shop: "voltwerk.example"))
            try? app.store.context.save()
            order = f.id.uuidString; router.path = [.folder(mode == "order" ? f.id : home.id)]
        }
        var base = Parcel()
        base.id = id; base.carrier = "Parcelway"; base.number = "551200987705"; base.shop = "Voltwerk"; base.order = order; base.place = "Kiosk Lindenblatt"; base.street = "Müllerstraße 12"; base.postcode = "10117"; base.town = "Musterstadt"
        base.until = ParcelUntil(day: "2027-01-13", basis: ParcelUntil.counted, words: "7 Kalendertage", days: 7); base.hours = Array(repeating: "08:00-18:30", count: 5) + ["09:00-14:00", ""]; base.bring = "Bring your identity card."
        base.mails = [ParcelMail(account: "1", box: "all", uid: 1, messageId: "<1@parcelway.example>", at: Int(at.timeIntervalSince1970 * 1000), sender: "info@parcelway.example", name: "Parcelway", subject: "Your parcel is ready to pick up")]
        var one = base, more: [Parcel] = [], code: CodePicture?
        switch mode {
        case "unsure": one.trust = Parcel.unsure; one.poses = true
        case "money": one.trust = Parcel.unsure; one.poses = true; one.asks = "money"; one.askWords = "Pay 1.95 EUR"; one.bring = ""
        case "link": one.trust = Parcel.likely; one.relay = "Firefox Relay"; one.link = "https://img.parcelway.example/q/7"
        case "locker": one.carrier = "Boxpoint"; one.kind = Parcel.locker; one.place = "Locker 214"; one.code = "482913"; one.hours = []; one.bring = ""; one.until = ParcelUntil(day: "2027-01-09", basis: ParcelUntil.stated, words: "until 9 January, 18:00")
        case "number": break
        default: code = drawn().flatMap(ParcelCode.read)
        }
        if mode == "shopping" {
            var bad = base
            bad.id = "\(id)-2"; bad.number = "660311204418"; bad.shop = ""; bad.order = ""; bad.trust = Parcel.unsure; bad.poses = true; bad.asks = "money"; bad.askWords = "Pay 1.95 EUR"; bad.bring = ""
            more = [bad]
        }
        app.parcels.change { _ in [] }
        app.parcels.keep(one, code)
        app.parcels.change { $0 + more }
        guard let open = Debug.env["CABOOSE_SEED_PARCEL_OPEN"], let p = app.parcels.all.first else { return }
        Task { app.parcels.open = .init(id: p.id, code: open == "code") }
    }
    private static func drawn() -> Data? {
        let f = CIFilter(name: "CIQRCodeGenerator", parameters: ["inputMessage": Data(text.utf8), "inputCorrectionLevel": "M"])
        guard let small = f?.outputImage?.transformed(by: CGAffineTransform(scaleX: 5, y: 5)), let c = CIContext().createCGImage(small, from: small.extent) else { return nil }
        return UIImage(cgImage: c).pngData()
    }
}
#endif
