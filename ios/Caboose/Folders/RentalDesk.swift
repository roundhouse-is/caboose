import Foundation

/// The phone's side of `RentalBranch`: the web search, polite page reads, the folder's model and Apple Maps.
struct RentalDesk: RentalBranch.Web {
    let app: AppModel, work: FolderWork

    /// After a trip folder was read. Only when the server's chats can search the web, and quiet when the look fails: it is tried again later.
    static func look(_ app: AppModel, _ w: FolderWork, _ id: UUID) async {
        guard app.store.folder(id)?.kindName == Folder.tripKind, DoctorTool.searchOn(app) else { return }
        await w.branches(id, RentalDesk(app: app, work: w))
    }

    func search(_ q: String) async -> [RentalBranch.Hit] { ((try? await Web.find(q).hits) ?? []).map { RentalBranch.Hit(url: $0.url, title: $0.title) } }
    func page(_ url: String) async -> String? {
        guard let u = URL(string: url), ["http", "https"].contains(u.scheme?.lowercased() ?? "") else { return nil }
        let got = await HealthPage.fetch(url, nil, conditional: false)
        if got.fault == HealthPage.robots || !(200..<300).contains(got.status) { return nil }
        let text = Web.facts(html: got.body, at: URL(string: got.url.isEmpty ? url : got.url) ?? u).text
        return text.isBlank ? nil : text
    }
    func ask(_ system: String, _ user: String) async -> String? { try? await work.model().ask(system, user) }
    func country(_ town: String) async -> String? { await app.position.country(town) }
    func listings(_ q: String) async -> [RentalBranch.Listing] { await app.position.listings(q) }
    func coords(_ address: String) async -> (lat: Double, lon: Double)? { await app.position.coords(address).map { ($0.spot.lat, $0.spot.lon) } }
}
