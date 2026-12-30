import Foundation

/// Pure folder-boundary helpers between `Your bills` and `Your shopping` (#465, Decisions 1 & 5).
/// Keeps two folders only: food deliveries, rides, and shipped retail receipts stay out of `Your bills`;
/// subscription receipts from Shopping mailboxes hand off to `Your bills`; and a shipped order with an
/// unpaid invoice is stored ONCE in `Orders` with a quiet link in `Your bills -> One-off` only while unpaid.
nonisolated enum BillBoundary {
    enum Bucket: String, Equatable, Sendable {
        case bills
        case orders
        case foodRides
        case ordersWithBillsLink
    }

    struct OrderInvoiceLink: Equatable, Identifiable, Sendable {
        let folderId: UUID
        let title: String
        let shop: String
        let orderNumber: String
        let line: String
        var id: UUID { folderId }
    }

    /// Structural classification for routing matrix clarity:
    /// 1. Subscription/contract -> `Your bills`
    /// 2. Same-day food or ride -> `Your shopping -> Food and rides`
    /// 3. Shipped parcel/order with unpaid invoice -> `Orders` + quiet link in `Your bills` while unpaid
    /// 4. Shipped parcel/order paid (or with return window) -> `Orders` only
    static func classify(
        booking: String,
        hasParcel: Bool,
        hasReturnWindow: Bool,
        hasUnpaidInvoice: Bool,
        isSameDaySpend: Bool
    ) -> Bucket {
        let b = booking.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if b == "subscription" { return .bills }
        if (b == Spend.food || b == Spend.ride || isSameDaySpend) && !hasParcel && !hasReturnWindow {
            return .foodRides
        }
        if hasUnpaidInvoice { return .ordersWithBillsLink }
        return .orders
    }

    /// Returns a quiet link for `Your bills -> One-off` when a parcel order has an unpaid invoice.
    /// Never copies the order into `Your bills` and never counts it in bill monthly totals.
    static func unpaidOrderLink(
        folderId: UUID,
        name: String,
        shop: String,
        orderNumber: String,
        entries: [FolderEntry],
        isSpend: Bool
    ) -> OrderInvoiceLink? {
        guard !isSpend else { return nil }
        let live = entries.filter { !$0.gone }
        let hasPaid = live.contains { $0.kind == .money && $0.label == "paid" }
        guard !hasPaid else { return nil }
        let hasInvoice = live.contains { $0.kind == .invoice }
            || live.contains { $0.kind == .act && $0.value == "customs" }
        guard hasInvoice else { return nil }
        let cleanTitle = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let subParts = [shop, orderNumber.isEmpty ? "" : "Order \(orderNumber)", "Unpaid invoice · stored in Orders"]
            .filter { !$0.isEmpty }
        return OrderInvoiceLink(
            folderId: folderId,
            title: cleanTitle.isEmpty ? "Order invoice" : cleanTitle,
            shop: shop,
            orderNumber: orderNumber,
            line: subParts.joined(separator: " · ")
        )
    }

    @MainActor static func unpaidOrderLinks(store: Store) -> [OrderInvoiceLink] {
        guard let (shopping, _) = store.shoppingFolder() else { return [] }
        return store.parcelPages(parent: shopping.id).compactMap { folder, page in
            let live = FolderPapers.counted(folder.mails, folder.entries)
            return unpaidOrderLink(
                folderId: folder.id,
                name: folder.shown,
                shop: ShopName.inName(folder.name).isEmpty ? ShopName.of(page.shop) : ShopName.inName(folder.name),
                orderNumber: page.number,
                entries: live,
                isSpend: page.isSpend
            )
        }
    }
}
