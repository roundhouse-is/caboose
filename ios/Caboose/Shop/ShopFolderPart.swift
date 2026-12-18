import SwiftUI

/// The top body of the Your shopping folder page.
struct ShopFolderPart: View {
    let folder: Folder
    let page: ShopPage
    let open: Bool
    var onFindOrders: () -> Void = {}
    var onAddWatch: () -> Void = {}

    @Environment(AppModel.self) private var app

    private var hasMailbox: Bool { app.shop.hasMailbox }
    private var canFind: Bool { app.shop.canFindOrders }
    private var orders: [(Folder, ShopPage)] { app.store.orderPages(parent: folder.id) }
    private var watches: [ShopWatch] { app.store.shopWatches(for: folder.id).filter(\.isOn) }

    var body: some View {
        let _ = app.shop.revision
        VStack(alignment: .leading, spacing: 14) {
            if hasMailbox {
                Text("New order and shipping mails are read by your server until you close Your shopping.")
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }

            if orders.isEmpty && watches.isEmpty && open {
                if hasMailbox && canFind && page.findAsked == 0 {
                    VStack(alignment: .leading, spacing: 12) {
                        Text("Find your orders in your mail?")
                            .voice(.lead)
                            .fixedSize(horizontal: false, vertical: true)
                        Pair {
                            Button("Find them", action: onFindOrders)
                                .buttonStyle(MainButton())
                            Button("No") { app.shop.dismissFindOrders() }
                                .buttonStyle(OutlineButton())
                        }
                    }
                    .padding(14)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .card()
                } else if !hasMailbox {
                    VStack(alignment: .leading, spacing: 12) {
                        Text("Add a watch to hear when a price drops.")
                            .voice(.body)
                            .fixedSize(horizontal: false, vertical: true)
                        Button("Add a watch", action: onAddWatch)
                            .buttonStyle(OutlineButton())
                    }
                    .padding(14)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .card()
                }
            }
        }
    }
}
