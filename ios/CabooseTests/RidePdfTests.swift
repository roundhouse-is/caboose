import Foundation
import Testing
@testable import Caboose

/// Tests for Slice 3 (#464): expanded ShopLook terms, numberless food/ride mail routing, multi-page taxi PDF
/// splitting/linking by Tour/Fahrt ID (HopRide invented worked example), cent-exact sum verification,
/// inherited payment method, Check states for page-1-alone and sum mismatch, and OrderRead breakdown fields.
@MainActor struct RidePdfTests {
    private let page1 = """
    Vermittler im Namen von Leistungserbringer: Linden Taxi GmbH
    Beförderungsrechnung
    Rechnungs-Nr.: 2026-88412-A
    Fahrt ID: T4M9R-2
    Von: Birkenallee 18, 10249 Auenfeld
    Nach: Uferweg 7, 10557 Auenfeld
    Fahrpreis (inkl. 7% MwSt): 26,00 €
    Trinkgeld: 2,00 €
    Fälliger Gesamtbetrag: 28,00 €
    """

    private let page2 = """
    UrbanLift GmbH
    Rechnung für die Gebühren
    Rechnungs-Nr.: 2026-88412-F
    Bezogen auf Tour ID: T4M9R-2
    Servicegebühr (inkl. 19% MwSt): 1,50 €
    Zahlung mit Google Pay: 1,50 €
    """

    @Test func hopRideMultiPagePdfSplitsLinksVerifiesAndInheritsGooglePay() throws {
        let linked = try #require(RidePdf.analyze(
            pages: [page1, page2],
            mailTotalCents: 2950,
            mailCurrency: "EUR",
            mailMethod: "Google Pay"
        ))
        #expect(linked.status == .verified)
        #expect(linked.checkReason.isEmpty)
        #expect(linked.matchedById == true)
        #expect(linked.tourId == "T4M9R-2")
        #expect(linked.invoices.count == 2)
        #expect(linked.invoices[0].issuer == "Linden Taxi GmbH")
        #expect(linked.invoices[0].number == "2026-88412-A")
        #expect(linked.invoices[0].vatRate == "7%")
        #expect(linked.invoices[0].totalCents == 2800)
        #expect(linked.invoices[0].paymentMethod == "Google Pay")
        #expect(linked.invoices[1].issuer == "UrbanLift GmbH")
        #expect(linked.invoices[1].number == "2026-88412-F")
        #expect(linked.invoices[1].vatRate == "19%")
        #expect(linked.invoices[1].totalCents == 150)
        #expect(linked.fareCents == 2600)
        #expect(linked.tipCents == 200)
        #expect(linked.feeCents == 150)
        #expect(linked.totalCents == 2950)
        #expect(linked.paymentMethod == "Google Pay")

        let entries = RidePdf.entries(from: linked, mailId: 1, at: Date(timeIntervalSince1970: 1000))
        #expect(entries.allSatisfy { $0.kind != .bill })
        #expect(RidePdf.parseInvoices(entries).count == 2)
        #expect(RidePdf.parseMeta(entries)?.status == .verified)
    }

    @Test func pageOneAloneStaysCheckPaidAndSumMismatchStaysCheck() throws {
        // Page 1 arrives alone without mail receipt or payment method.
        let alone = try #require(RidePdf.analyze(pages: [page1]))
        #expect(alone.status == .checkUnpaid)
        #expect(alone.checkReason == "Check: paid?")
        #expect(alone.totalCents == 2800)
        #expect(alone.paymentMethod.isEmpty)

        // Mail receipt claims 30.50 EUR while PDF pages total 29.50 EUR -> Check: sums differ.
        let mismatch = try #require(RidePdf.analyze(pages: [page1, page2], mailTotalCents: 3050, mailCurrency: "EUR", mailMethod: "Google Pay"))
        #expect(mismatch.status == .checkSumMismatch)
        #expect(mismatch.checkReason == "Check: sums differ")
    }

    @Test func standaloneServiceFeeHeaderClassifiesHopRideVectorPageTwo() throws {
        let vecPage1 = """
        Linden Taxi GmbH
        Invoice No. 2026-88412-A
        Personenbeförderung
        Tour ID: T4M9R-2
        From: Birkenallee 18, 10249 Auenfeld
        To: Uferweg 7, 10557 Auenfeld
        7% VAT
        Total 28.00 EUR
        """
        let vecPage2 = """
        UrbanLift GmbH
        Invoice No. 2026-88412-F
        Service fee
        Tour ID: T4M9R-2
        19% VAT
        Total 1.50 EUR
        Paid via Google Pay
        """
        let linked = try #require(RidePdf.analyze(
            pages: [vecPage1, vecPage2],
            mailTotalCents: 2950,
            mailCurrency: "EUR",
            mailMethod: "Google Pay"
        ))
        #expect(linked.status == .verified)
        #expect(linked.tourId == "T4M9R-2")
        #expect(linked.totalCents == 2950)
        #expect(linked.invoices.count == 2)
        #expect(linked.invoices[1].role == "fee")
        #expect(linked.invoices[1].vatRate == "19%")
        #expect(linked.invoices[1].totalCents == 150)

        // Inline service fee line must not promote a passenger invoice to role "fee".
        let inlineFee = RidePdf.parsePage(index: 0, text: "Linden Taxi GmbH\nService fee: 1.50 EUR\nTotal 28.00 EUR")
        #expect(inlineFee.role != "fee")
    }

    @Test func shopLookTermsIncludeRideAndFoodAndRouteKeepsNumberlessFoodAndRide() {
        for word in ["ride", "taxi", "fahrt", "uber", "bolt", "food", "meal"] {
            #expect(ShopLook.terms.contains(word))
        }
        let rideText = "HopRide receipt\nRide to Uferweg 7\nPaid 29.50 EUR\nGoogle Pay\nTour ID: T4M9R-2"
        var rideAnswer = OrderRead.Answer()
        rideAnswer.kind = "payment"
        rideAnswer.booking = "ride"
        rideAnswer.shop = "HopRide"
        rideAnswer.paid = .init(amount: "29.50 EUR", method: "Google Pay")
        rideAnswer.route = .init(from: "Birkenallee 18", to: "Uferweg 7")
        rideAnswer.tip = "2.00 EUR"
        rideAnswer.serviceFee = "1.50 EUR"
        rideAnswer.tourId = "T4M9R-2"
        let fullText = rideText + "\nTip 2.00 EUR\nService fee 1.50 EUR\nBirkenallee 18"
        let acceptedRide = OrderRead.accept(text: fullText, sender: "receipts@hopride.example", sentAt: .now, answer: rideAnswer, mailId: 1)
        var fm = FolderMail(id: 1, box: 1, uid: 1, sender: "receipts@hopride.example", name: "HopRide", subject: "Your ride", at: .now, text: fullText)
        fm.place = .inside
        let routeRide = ShopLook.route(mail: fm, accepted: acceptedRide, answer: rideAnswer, existing: [])
        #expect(routeRide == .newOrder(shopName: "HopRide", shopDomain: "hopride.example", number: "", firstItem: ""))
        #expect(acceptedRide.kept.contains { $0.kind == .money && $0.label == "tip" && $0.value == "2.00 EUR" })
        #expect(acceptedRide.kept.contains { $0.kind == .money && $0.label == "service_fee" && $0.value == "1.50 EUR" })
        #expect(acceptedRide.kept.contains { $0.kind == .number && $0.label == "tour_id" && $0.value == "T4M9R-2" })

        // Numberless food delivery is also kept.
        var foodAnswer = OrderRead.Answer()
        foodAnswer.kind = "payment"
        foodAnswer.booking = "food"
        foodAnswer.shop = "Dashly Berlin"
        foodAnswer.items = [.init(name: "Soup Bowl", qty: 1, amount: "18.40 EUR")]
        foodAnswer.paid = .init(amount: "18.40 EUR", method: "Google Pay")
        let foodText = "Dashly Berlin\nSoup Bowl 18.40 EUR\nPaid 18.40 EUR Google Pay"
        let acceptedFood = OrderRead.accept(text: foodText, sender: "orders@dashly.example", sentAt: .now, answer: foodAnswer, mailId: 2)
        var foodMail = FolderMail(id: 2, box: 1, uid: 2, sender: "orders@dashly.example", name: "Dashly", subject: "Receipt", at: .now, text: foodText)
        foodMail.place = .inside
        let routeFood = ShopLook.route(mail: foodMail, accepted: acceptedFood, answer: foodAnswer, existing: [])
        #expect(routeFood == .newOrder(shopName: "Dashly Berlin", shopDomain: "dashly.example", number: "", firstItem: "Soup Bowl"))
    }
}
