import Foundation
import SwiftData

/// Owns the shopping folder lifecycle, orders, watches, deals, and background look hooks.
@Observable final class ShopDesk {
    static let shoppingName = "Your shopping"

    @ObservationIgnored unowned let app: AppModel
    var revision = 0

    init(_ app: AppModel) {
        self.app = app
    }

    func bump() { revision += 1 }

    var hasMailbox: Bool {
        !app.mail.all.filter(\.read).isEmpty
    }

    /// True when a mailbox is connected and the server's model list is either not loaded yet or has a chat model.
    var canFindOrders: Bool {
        guard hasMailbox else { return false }
        guard let list = app.list else { return true }
        return !list.models(for: .chat).isEmpty
    }

    var shoppingFolder: (folder: Folder, page: ShopPage)? {
        app.store.shoppingFolder()
    }

    /// Returns the existing Your shopping folder, or creates it kept with no guided steps.
    @discardableResult
    func openOrCreateShopping() -> Folder {
        if let existing = app.store.shoppingFolder() {
            return existing.0
        }
        let f = Folder(name: Self.shoppingName, at: .now)
        f.state = .kept
        app.store.context.insert(f)
        app.store.number(f)
        let page = ShopPage(folderId: f.id, role: "shopping")
        app.store.context.insert(page)
        try? app.store.context.save()
        bump()
        return f
    }

    func dismissFindOrders() {
        guard let (_, page) = app.store.shoppingFolder() else { return }
        page.findAsked = 2
        try? app.store.context.save()
        bump()
    }
}
