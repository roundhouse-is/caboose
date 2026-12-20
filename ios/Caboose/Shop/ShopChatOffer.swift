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
    @Environment(\.openURL) private var openURL
    @Environment(\.dynamicTypeSize) private var type
    @State private var undoAction: (() -> Void)?
    @State private var copied = false

    private func cardData(_ offer: ShopOrderOffers.Offer) -> (step: OrderStep.Result, parcel: String, track: String) {
        let stages: [OrderStep.Stage] = offer.entries.filter { $0.kind == .stage && !$0.gone }.map { e in
            let m = offer.mails.first { $0.id == e.mail }
            let dom = m.map { Providers.domain($0.sender).lowercased() } ?? ""
            let isCarrier = !offer.shopDomain.isEmpty && !dom.isEmpty && !TrackLink.hostMatches(dom, domain: offer.shopDomain)
            return OrderStep.Stage(step: e.value, at: e.at, from: isCarrier ? "carrier" : "shop", words: e.quote, mailId: e.mail)
        }
        let tracking = offer.entries.filter { $0.kind == .number && $0.label == "tracking" && !$0.gone }.max { ($0.at, $0.id) < ($1.at, $1.id) }
        let parcel = tracking?.value ?? ""
        let carrier = tracking?.who ?? ""
        let step = OrderStep.of(stages: stages, receivedAt: nil, shop: offer.shopName, carrier: carrier)
        let senders = Array(Set(([offer.shopDomain] + offer.mails.filter { !$0.own && !$0.failed }.map { Providers.domain($0.sender) }).filter { !$0.isEmpty }))
        let links = offer.mails.filter { !$0.own && !$0.failed }.flatMap { MailOrderLinks.extract(from: $0.text) }
        let track = TrackLink.of(links: links, senderDomains: senders, carrier: carrier, parcel: parcel, order: offer.orderNumber).url
        return (step, parcel, track)
    }

    var body: some View {
        let shoppingExists = app.store.shoppingFolder() != nil
        let data = cardData(offer)
        VStack(alignment: .leading, spacing: 8) {
            Text(offer.shopName)
                .voice(.small, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)
            if !offer.firstItem.isEmpty {
                Text(offer.firstItem)
                    .voice(.strong)
                    .fixedSize(horizontal: false, vertical: true)
            }
            VStack(alignment: .leading, spacing: 2) {
                Text(data.step.label).voice(.strong)
                if !data.step.words.isEmpty {
                    Text("\u{201C}\(data.step.words)\u{201D}")
                        .voice(.body)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            if !data.parcel.isEmpty {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Parcel number").voice(.small, Ink.soft)
                    Text(data.parcel)
                        .voice(.body)
                        .fixedSize(horizontal: false, vertical: true)
                    Button(copied ? "Copied" : "Copy") {
                        UIPasteboard.general.string = data.parcel
                        copied = true
                        AccessibilityNotification.Announcement("Copied").post()
                    }
                    .buttonStyle(WordButton(color: Ink.redText))
                    .frame(minHeight: 44)
                    .accessibilityLabel("Copy parcel number")
                }
            }
            Wrap(gap: 12) {
                if !data.track.isEmpty, let url = URL(string: data.track) {
                    Button("Track the parcel") { openURL(url) }.buttonStyle(OutlineButton())
                }
                if let fid = offer.keptFolderId ?? offer.existingFolderId {
                    Button("Open the order") { router.path.append(.folder(fid)) }.buttonStyle(OutlineButton())
                }
            }
            Rule()
            if offer.existingFolderId != nil {
                Text("In Your shopping").voice(.small, Ink.soft)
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
                }
            } else {
                Text("Keep this order in Your shopping?")
                    .voice(.body)
                    .fixedSize(horizontal: false, vertical: true)
                if type.isAccessibilitySize {
                    Button("Keep it") {
                        undoAction = app.shop.keepChatOffer(chatId: chatId)
                    }
                    .buttonStyle(OutlineButton())
                    Button("No") {
                        app.shop.chatOffers.dismiss(chatId: chatId)
                    }
                    .buttonStyle(OutlineButton())
                } else {
                    Pair {
                        Button("No") {
                            app.shop.chatOffers.dismiss(chatId: chatId)
                        }
                        .buttonStyle(OutlineButton())
                        Button("Keep it") {
                            undoAction = app.shop.keepChatOffer(chatId: chatId)
                        }
                        .buttonStyle(OutlineButton())
                    }
                }
                if !shoppingExists {
                    Text("Caboose copies order and shipping mails from these mailboxes to this phone, and your server reads them. It looks for new ones until you close Your shopping.")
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
