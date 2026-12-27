import Foundation

/// The parcel number the person gives an order, by hand on its page or in a chat through the shop tool. Both go through
/// `ShopDesk.setTracking` and `removeTracking`. It is a `number` entry labelled `tracking`, the person's own, so no mail read later changes it.
/// Track then follows the rules of `TrackLink`: a carrier link the person pasted counts only on the carrier's own domain and with the number
/// in it, and is kept in the entry's words.
nonisolated enum ShopTracking {
    /// The choice for a carrier the person does not know.
    static let notSure = "Not sure"

    /// The parcel numbers an order goes by, of its counted `entries`, oldest first: the one the person typed, else those of the mails, each once.
    static func numbers(_ entries: [FolderEntry]) -> [FolderEntry] {
        if let typed = given(entries) { return [typed] }
        var seen: Set<String> = []
        return entries.filter { $0.kind == .number && $0.label == "tracking" && !$0.gone }.sorted { ($0.at, $0.id) > ($1.at, $1.id) }
            .filter { seen.insert(ParcelNumber.flat($0.value)).inserted }.reversed()
    }

    /// The parcel number the person gave, the newest; it stands in place of those of the mails.
    static func given(_ entries: [FolderEntry]) -> FolderEntry? {
        entries.filter { $0.kind == .number && $0.label == "tracking" && $0.added && !$0.gone }.max { $0.at < $1.at }
    }

    /// A carrier from the app's table by the name the person or model gave, else by the number's format, else by the link's host.
    static func carrier(named: String, number: String, link: String = "") -> String {
        let n = named.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if !n.isEmpty, let c = Tracking.carriers.first(where: { $0.name.lowercased() == n || $0.aliases.contains(n) }) { return c.name }
        let g = Tracking.guess(number)
        if !g.isEmpty { return g }
        return Tracking.carrier(host: host(link))?.name ?? ""
    }

    /// A pasted link kept for Track: http or https, on a carrier's own domain, and holding the number without its spaces. Else empty.
    static func link(_ raw: String, parcel: String) -> String {
        let l = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let scheme = URLComponents(string: l)?.scheme?.lowercased(), scheme == "https" || scheme == "http" else { return "" }
        let own = Tracking.carrier(host: host(l)) != nil
        let flat = parcel.filter { !$0.isWhitespace }
        return own && !flat.isEmpty && l.filter({ !$0.isWhitespace }).localizedCaseInsensitiveContains(flat) ? l : ""
    }

    private static func host(_ link: String) -> String {
        URLComponents(string: link.trimmingCharacters(in: .whitespacesAndNewlines))?.host?.lowercased() ?? ""
    }

    /// The kept orders the words of a chat name: by folder id, else by words in the order's name. Each with its name.
    static func find(_ words: String, in orders: [(Folder, ShopPage)]) -> [Folder] {
        let all = orders.filter { $0.0.state == .kept }.map(\.0)
        let w = words.trimmingCharacters(in: .whitespacesAndNewlines)
        if let id = UUID(uuidString: w), let f = all.first(where: { $0.id == id }) { return [f] }
        if w.isEmpty { return all }
        let tokens = w.lowercased().split { !($0.isLetter || $0.isNumber) }.map(String.init).filter { $0.count >= 2 }
        if tokens.isEmpty { return all }
        let scored = all.map { f in (f, tokens.count { f.shown.lowercased().contains($0) }) }.filter { $0.1 > 0 }
        guard let best = scored.map(\.1).max() else { return [] }
        return scored.filter { $0.1 == best }.map(\.0)
    }
}

extension ShopDesk {
    /// Sets or changes the person's parcel number of the order `f`. A `link` is kept only on the carrier's own site, see `ShopTracking.link`.
    /// Gives the entry as kept.
    @discardableResult
    func setTracking(_ f: Folder, number: String, carrier: String, link: String = "") -> FolderEntry {
        let value = number.trimmingCharacters(in: .whitespacesAndNewlines)
        let c = carrier.trimmingCharacters(in: .whitespacesAndNewlines)
        var entry = FolderEntry(kind: .number, label: "tracking", words: ShopTracking.link(link, parcel: value), value: value, quote: value, mail: 0, at: .now)
        entry.who = c.isEmpty ? nil : c
        let old = ShopTracking.given(f.entries)
        // What the person typed needs no reading, so the folder is not read again.
        let work = app.folders.work
        if let old { work.dropTyped(f, [old.id]) }
        let kept = work.addTyped(f, entry)
        bump()
        return kept
    }

    /// Takes out the parcel number the person gave. False when there was none.
    @discardableResult
    func removeTracking(_ f: Folder) -> Bool {
        guard let old = ShopTracking.given(f.entries) else { return false }
        app.folders.work.dropTyped(f, [old.id])
        bump()
        return true
    }
}
