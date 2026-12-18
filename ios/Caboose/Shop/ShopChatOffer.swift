import SwiftUI

/// Holds per-chat order offers drawn under an answer that read an order mail. Never sent to the model.
@Observable final class ShopOrderOffers {
    struct Offer: Equatable, Sendable {
        var answerId: UUID
        var shopName: String
        var shopDomain: String
        var orderNumber: String
        var firstItem: String
        var mails: [FolderMail]
        var entries: [FolderEntry]
        var existingFolderId: UUID?
        var keptFolderId: UUID?
        var undone = false
    }

    private(set) var offers: [UUID: Offer] = [:]
    private(set) var dismissed: Set<UUID> = []

    func put(
        chatId: UUID,
        answerId: UUID,
        shopName: String,
        shopDomain: String,
        orderNumber: String,
        firstItem: String,
        mails: [FolderMail],
        entries: [FolderEntry],
        existingFolderId: UUID?
    ) {
        guard !dismissed.contains(chatId) else { return }
        offers[chatId] = Offer(
            answerId: answerId,
            shopName: shopName,
            shopDomain: shopDomain,
            orderNumber: orderNumber,
            firstItem: firstItem,
            mails: mails,
            entries: entries,
            existingFolderId: existingFolderId
        )
    }

    func offer(for chatId: UUID, answerId: UUID) -> Offer? {
        guard !dismissed.contains(chatId), let o = offers[chatId], o.answerId == answerId else { return nil }
        return o
    }

    func hasOffer(for chatId: UUID, answerId: UUID) -> Bool {
        offer(for: chatId, answerId: answerId) != nil
    }

    func markKept(chatId: UUID, folderId: UUID) {
        offers[chatId]?.keptFolderId = folderId
        offers[chatId]?.undone = false
    }

    func markUndone(chatId: UUID) {
        offers[chatId]?.undone = true
        offers[chatId]?.keptFolderId = nil
    }

    func dismiss(chatId: UUID) {
        dismissed.insert(chatId)
        offers.removeValue(forKey: chatId)
    }
}

extension ShopDesk {
    @discardableResult
    func keepChatOffer(chatId: UUID) -> (() -> Void) {
        guard let offer = chatOffers.offers[chatId] else { return {} }
        let shopping = openOrCreateShopping()
        let folder = createOrderFolder(
            shoppingId: shopping.id,
            shopName: offer.shopName,
            shopDomain: offer.shopDomain,
            orderNumber: offer.orderNumber,
            firstItem: offer.firstItem,
            mails: offer.mails,
            entries: offer.entries,
            foundAt: nil
        )
        chatOffers.markKept(chatId: chatId, folderId: folder.id)
        return { [weak self] in
            guard let self else { return }
            _ = removeOrder(folder)
            chatOffers.markUndone(chatId: chatId)
        }
    }
}

/// Inline line under a chat answer that read an order mail. Replaces the generic folder offer.
struct ShopOrderOfferLine: View {
    let chatId: UUID
    let offer: ShopOrderOffers.Offer

    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @State private var undoAction: (() -> Void)?

    var body: some View {
        let shoppingExists = app.store.shoppingFolder() != nil
        VStack(alignment: .leading, spacing: 8) {
            if let existingId = offer.existingFolderId {
                HStack(spacing: 12) {
                    Text("In Your shopping").voice(.small, Ink.soft)
                    Spacer()
                    Button("Open the order") { router.path.append(.folder(existingId)) }
                        .buttonStyle(WordButton(color: Ink.redText))
                }
            } else if offer.keptFolderId != nil, !offer.undone {
                HStack(spacing: 12) {
                    Text("Kept in Your shopping").voice(.small, Ink.soft)
                    Spacer()
                    if let undoAction {
                        Button("Undo") {
                            undoAction()
                            self.undoAction = nil
                        }
                        .buttonStyle(WordButton(color: Ink.text))
                    }
                    if let fid = offer.keptFolderId {
                        Button("Open the order") { router.path.append(.folder(fid)) }
                            .buttonStyle(WordButton(color: Ink.redText))
                    }
                }
            } else {
                Text("Keep this order in Your shopping?")
                    .voice(.body)
                    .fixedSize(horizontal: false, vertical: true)
                Pair {
                    Button("Keep it") {
                        undoAction = app.shop.keepChatOffer(chatId: chatId)
                    }
                    .buttonStyle(OutlineButton())
                    Button("No") {
                        app.shop.chatOffers.dismiss(chatId: chatId)
                    }
                    .buttonStyle(OutlineButton())
                }
                if !shoppingExists {
                    Text("New order and shipping mails are read by your server until you close Your shopping.")
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(Ink.edge)
    }
}
