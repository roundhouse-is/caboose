import Foundation

/// Separate model requests without tools for round 1b. Fixed system texts, the mail or page as data inside its markers.
nonisolated enum ShopReads {
    static func parseObject(_ raw: String) -> JSON? {
        guard let start = raw.firstIndex(of: "{"), let end = raw.lastIndex(of: "}") else { return nil }
        return JSON.parse(String(raw[start...end]))
    }

    @MainActor static func ask(_ app: AppModel, system: String, input: String, session: String) async -> String? {
        let modelName = app.list?.helper ?? app.model(.chat)
        do { try await app.startModel(modelName) { _ in } } catch { return nil }
        let server = app.server
        let budget = app.budget(of: modelName)
        let maxOut = max(budget.maxOut, min(4_096, budget.window / 2))
        let raw = try? await server.once(modelName, system, input, session: session, maxOut: maxOut, intent: "background").text
        return raw.flatMap { $0.isEmpty ? nil : $0 }
    }

    @MainActor static func pageRead(_ app: AppModel, text: String) async -> String? {
        await ask(app, system: PageRead.ask, input: PageRead.input(text), session: "shop-page")
    }
    @MainActor static func listingRead(_ app: AppModel, title: String, text: String) async -> ListingRead.Fields? {
        guard let raw = await ask(app, system: ListingRead.ask, input: ListingRead.input(title: title, text: text), session: "shop-listing"),
              let obj = parseObject(raw) else { return nil }
        return ListingRead.accept(text: [title, text].filter { !$0.isEmpty }.joined(separator: "\n"), answer: obj)
    }
    @MainActor static func alertRead(_ app: AppModel, text: String) async -> AlertRead.Result? {
        guard let raw = await ask(app, system: AlertRead.ask, input: AlertRead.input(text), session: "shop-alert"),
              let obj = parseObject(raw) else { return nil }
        return AlertRead.accept(text: text, answer: obj)
    }
}
