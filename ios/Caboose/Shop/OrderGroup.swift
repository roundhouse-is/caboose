import Foundation

/// Which mails, and which kept orders, are one order. Mails about one order, its confirmation, payment, packing, shipping and delivery, are
/// one order that shows its latest state. Shared cases are in `shopping.json`, `orderGroups`.
nonisolated enum OrderGroup {
    /// What one mail says, or what one kept order holds. `day` is YYYY-MM-DD. A `delivery` piece is a carrier's notice. `received`: the day the
    /// person has it, or empty.
    struct Piece: Equatable, Sendable {
        var id: String, shop: String, number: String, item: String, day: String, parcel = "", delivery = false, doubt = false, received = ""
    }
    /// One order: its pieces oldest first, the first shop, number and item named, and its first day.
    struct Group: Equatable, Sendable {
        var ids: [String], shop: String, number: String, item: String, day: String, doubt: Bool
    }
    /// `left` are the delivery pieces that match no order.
    struct Result: Equatable, Sendable {
        var groups: [Group], left: [String]
    }

    /// A close day: mails about one order without its number come within this many days of each other.
    private static let closeDays = 21

    private static func key(_ s: String) -> String { String(s.lowercased().filter { $0.isLetter || $0.isNumber }) }
    private static func near(_ a: String, _ b: String) -> Bool {
        let x = key(a), y = key(b)
        return !x.isEmpty && !y.isEmpty && (x == y || y.contains(x) || x.contains(y))
    }
    private static func shopsAgree(_ a: String, _ b: String) -> Bool { key(a).isEmpty || key(b).isEmpty || near(a, b) }
    private static func close(_ a: String, _ b: String) -> Bool {
        guard let x = Day(String(a.prefix(10))), let y = Day(String(b.prefix(10))) else { return false }
        return abs(x.days(to: y)) <= closeDays
    }

    private static func after(_ a: Piece, _ b: Piece) -> Bool { !a.received.isEmpty && String(b.day.prefix(10)) > a.received }

    /// Two pieces of one order: the same number at the same shop, else one parcel, else the same shop and item on close days.
    static func same(_ a: Piece, _ b: Piece) -> Bool {
        if !a.number.isBlank, !b.number.isBlank { return key(a.number) == key(b.number) && shopsAgree(a.shop, b.shop) }
        if !a.parcel.isBlank, key(a.parcel) == key(b.parcel) { return true }
        // Who has the first and buys the same again has a new order. A mail without a number says too little for one: it stays with the first.
        if after(a, b) && !b.number.isBlank || after(b, a) && !a.number.isBlank { return false }
        return near(a.shop, b.shop) && near(a.item, b.item) && close(a.day, b.day)
    }

    private static func joins(_ members: [Piece], _ p: Piece) -> Bool {
        let number = members.first { !$0.number.isBlank }?.number ?? ""
        if p.delivery {
            if !p.number.isBlank, key(p.number) == key(number) { return true }
            return !p.parcel.isBlank && members.contains { key($0.parcel) == key(p.parcel) }
        }
        if !number.isBlank, !p.number.isBlank, key(number) != key(p.number) { return false }
        return members.contains { same($0, p) }
    }

    static func group(_ pieces: [Piece]) -> Result {
        let sorted = pieces.enumerated().sorted { ($0.element.day, $0.offset) < ($1.element.day, $1.offset) }.map(\.element)
        var groups: [[Piece]] = []
        for p in sorted where !p.delivery {
            // An order that is still on its way comes before one that the person had by then.
            let fits = groups.indices.filter { joins(groups[$0], p) }
            if let i = fits.first(where: { i in !groups[i].contains { after($0, p) } }) ?? fits.first { groups[i].append(p) } else { groups.append([p]) }
        }
        var left: [String] = []
        for p in sorted where p.delivery {
            if let i = groups.firstIndex(where: { joins($0, p) }) { groups[i].append(p) } else { left.append(p.id) }
        }
        let out = groups.map { g in
            let number = g.first { !$0.number.isBlank }?.number ?? ""
            return Group(ids: g.map(\.id), shop: g.first { !$0.delivery && !$0.shop.isBlank }?.shop ?? "", number: number,
                         item: g.first { !$0.item.isBlank }?.item ?? "", day: g[0].day, doubt: number.isBlank || g.contains(where: \.doubt))
        }
        return Result(groups: out, left: left)
    }
}

/// The card of found orders. Every row has a tick the person can change; the count line counts the rows shown. Shared cases are in `shopping.json`, `findCard`.
nonisolated enum FindCard {
    struct Row: Equatable, Sendable {
        var id: String, doubt: Bool
    }

    static func heading(_ rows: [Row]) -> String {
        let n = rows.count
        return "\(n == 1 ? "1 order" : "\(n) orders") found in your mail"
    }

    /// The keep button says how many orders it keeps.
    static func keepLabel(_ n: Int) -> String { n == 0 ? "Keep these" : n == 1 ? "Keep 1 order" : "Keep \(n) orders" }

    /// Sure rows start ticked, the ones under Not sure about do not.
    static func ticked(_ rows: [Row]) -> Set<String> { Set(rows.filter { !$0.doubt }.map(\.id)) }
}
