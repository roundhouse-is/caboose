import Foundation
import Testing
@testable import Caboose

/// Tests for Slice 4 (#465, Decisions 1, 2, 5): folder boundaries, routing matrix,
/// BillMail triage exclusions, subscription handoff from Shopping to Your bills with Undo,
/// and dual-purpose purchase quiet link while unpaid.
@MainActor struct BillBoundaryTests {
    private func makeApp() throws -> AppModel {
        AppModel(store: try Store.temporary(), defaults: UserDefaults(suiteName: "boundary-\(UUID().uuidString)")!, secrets: Secrets(saved: false))
    }

    @Test func routingMatrixMatchesApprovedBoundaries() {
        // Dashly food delivery -> Food and rides.
        #expect(BillBoundary.classify(booking: "food", hasParcel: false, hasReturnWindow: false, hasUnpaidInvoice: false, isSameDaySpend: true) == .foodRides)
        // Bistro Linden restaurant -> Food and rides.
        #expect(BillBoundary.classify(booking: "", hasParcel: false, hasReturnWindow: false, hasUnpaidInvoice: false, isSameDaySpend: true) == .foodRides)
        // Toolforge Pro subscription -> Your bills.
        #expect(BillBoundary.classify(booking: "subscription", hasParcel: false, hasReturnWindow: false, hasUnpaidInvoice: false, isSameDaySpend: false) == .bills)
        // Shipped PC with unpaid invoice -> Orders + quiet link in Your bills while unpaid.
        #expect(BillBoundary.classify(booking: "none", hasParcel: true, hasReturnWindow: true, hasUnpaidInvoice: true, isSameDaySpend: false) == .ordersWithBillsLink)
        // Shipped PC already paid -> Orders only.
        #expect(BillBoundary.classify(booking: "none", hasParcel: true, hasReturnWindow: true, hasUnpaidInvoice: false, isSameDaySpend: false) == .orders)
    }

    @Test func billMailTriageExcludesFoodRidesAndShippedRetail() {
        let other = BillMail.question.options.first { $0.0 == BillMail.triageOther }?.1 ?? ""
        #expect(other.localizedCaseInsensitiveContains("food delivery"))
        #expect(other.localizedCaseInsensitiveContains("taxi"))
        #expect(other.localizedCaseInsensitiveContains("shipped retail"))
        #expect(BillMail.word.localizedCaseInsensitiveContains("food delivery"))
        #expect(BillMail.word.localizedCaseInsensitiveContains("ride-hailing"))
    }

    @Test func dualPurposePurchaseLinksOnlyWhileUnpaid() {
        let id = UUID()
        let inv = FolderEntry(id: 1, kind: .invoice, label: "link", value: "https://voltwerk.example/inv", quote: "inv", mail: 1, at: .now)
        let unpaid = BillBoundary.unpaidOrderLink(folderId: id, name: "BoxMini N100 PC", shop: "Voltwerk", orderNumber: "VW-420017", entries: [inv], isSpend: false)
        #expect(unpaid != nil)
        #expect(unpaid?.line.contains("Unpaid invoice") == true)
        #expect(unpaid?.line.contains("Orders") == true)

        let paid = FolderEntry(id: 2, kind: .money, label: "paid", words: "SEPA", value: "449.00 EUR", quote: "449.00 EUR", mail: 1, at: .now)
        let settled = BillBoundary.unpaidOrderLink(folderId: id, name: "BoxMini N100 PC", shop: "Voltwerk", orderNumber: "VW-420017", entries: [inv, paid], isSpend: false)
        #expect(settled == nil)

        // Food/rides never produce an order-invoice link.
        let spend = BillBoundary.unpaidOrderLink(folderId: id, name: "HopRide", shop: "HopRide", orderNumber: "", entries: [inv], isSpend: true)
        #expect(spend == nil)
    }

    @Test func subscriptionHandoffCopiesOnceAndUndoesCleanly() async throws {
        let app = try makeApp()
        let bills = app.folders.work.startBills()
        var fm = FolderMail(id: 1, box: 1, uid: 42, sender: "billing@toolforge.example", name: "Toolforge", subject: "Your Toolforge Pro receipt", at: .now, text: "Toolforge Pro 19.00 EUR monthly")
        fm.messageId = "<tf-42@toolforge.example>"
        var answer = OrderRead.Answer()
        answer.kind = "none"
        answer.booking = "subscription"
        answer.shop = "Toolforge"
        answer.items = [.init(name: "Toolforge Pro", qty: 1, amount: "19.00 EUR")]

        #expect(app.shop.handoffSubscription(fm, answer: answer) == true)
        #expect(bills.mails.count == 1)
        #expect(bills.mails[0].read == false)
        #expect(app.shop.movedSubscription?.message == "Toolforge Pro moved to Your bills (Software & cloud).")

        // Duplicate mail is not copied twice.
        #expect(app.shop.handoffSubscription(fm, answer: answer) == true)
        #expect(bills.mails.count == 1)

        // Undo removes the handed-off mail cleanly.
        app.shop.movedSubscription?.undo()
        #expect(bills.mails.isEmpty)
        #expect(app.shop.movedSubscription == nil)
        await app.folders.settled(bills.id)
    }
}
