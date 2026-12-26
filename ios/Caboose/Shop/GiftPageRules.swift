import Foundation

/// One product a shop page gave for a gift idea. Its `name` is a stranger's text and is only ever shown, see `GiftPage.clean`. `cents` is
/// -1 when the page gave no price, and the times are milliseconds, as on Android.
nonisolated struct GiftProduct: Codable, Equatable, Sendable {
    var name = "", host = "", url = ""
    var cents = -1, delivery = -1
    var currency = "EUR", source = "page"
    var at = 0
    var doubt = false
    var total: Int { cents + max(0, delivery) }
}
nonisolated extension GiftProduct {
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        host = try c.decodeIfPresent(String.self, forKey: .host) ?? ""
        url = try c.decodeIfPresent(String.self, forKey: .url) ?? ""
        cents = try c.decodeIfPresent(Int.self, forKey: .cents) ?? -1
        delivery = try c.decodeIfPresent(Int.self, forKey: .delivery) ?? -1
        currency = try c.decodeIfPresent(String.self, forKey: .currency) ?? "EUR"
        source = try c.decodeIfPresent(String.self, forKey: .source) ?? "page"
        at = try c.decodeIfPresent(Int.self, forKey: .at) ?? 0
        doubt = try c.decodeIfPresent(Bool.self, forKey: .doubt) ?? false
    }
}

/// What the looks in shops left with a gift idea, kept as JSON in `ShopGift.look`, the same on both phones. `tried` is the last look and
/// `at` the last one that found something: a look that failed says so in `fault` and leaves `found` and its day alone.
nonisolated struct GiftLook: Codable, Equatable, Sendable {
    var words = ""
    var at = 0
    var found: [GiftProduct] = []
    /// Shop pages read by the last look.
    var read = 0
    /// 0: nobody opened the idea's page yet, so nothing was looked up.
    var tried = 0
    var fault = ""
    /// The page behind the idea's own link.
    var kept: GiftProduct?
    /// Why the page behind the link gave no price, in the words of `ShopCheck.PageFault.word`, or empty.
    var keptFault = ""
    var bought: GiftProduct?
    var boughtAt = 0
    /// The watch of the idea was started from its page. False: the person started it themselves, or nothing says who.
    var own = false
    /// The person typed the idea's link. False: the assistant gave it. Nil: an idea from before this was kept, until `settleGifts` has told.
    var byHand: Bool?

    /// The words name only a wide kind of gift, so nothing was looked up.
    static let broad = "broad"
    static let nothing = "nothing"
    /// No web search answered.
    static let silent = "silent"
    /// Written when a look starts and replaced when it ends: what a look leaves that the phone cut short.
    static let stopped = "stopped"
    private static let most = 20
}
nonisolated extension GiftLook {
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        words = try c.decodeIfPresent(String.self, forKey: .words) ?? ""
        at = try c.decodeIfPresent(Int.self, forKey: .at) ?? 0
        found = try c.decodeIfPresent([GiftProduct].self, forKey: .found) ?? []
        read = try c.decodeIfPresent(Int.self, forKey: .read) ?? 0
        tried = try c.decodeIfPresent(Int.self, forKey: .tried) ?? 0
        fault = try c.decodeIfPresent(String.self, forKey: .fault) ?? ""
        kept = try c.decodeIfPresent(GiftProduct.self, forKey: .kept)
        keptFault = try c.decodeIfPresent(String.self, forKey: .keptFault) ?? ""
        bought = try c.decodeIfPresent(GiftProduct.self, forKey: .bought)
        boughtAt = try c.decodeIfPresent(Int.self, forKey: .boughtAt) ?? 0
        own = try c.decodeIfPresent(Bool.self, forKey: .own) ?? false
        byHand = try c.decodeIfPresent(Bool.self, forKey: .byHand)
    }

    func encode() -> String {
        let e = JSONEncoder(); e.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
        return (try? e.encode(self)).map { String(decoding: $0, as: UTF8.self) } ?? ""
    }

    static func of(_ text: String) -> GiftLook {
        guard !text.isEmpty, var l = try? JSONDecoder().decode(GiftLook.self, from: Data(text.utf8)) else { return GiftLook() }
        // A restored backup is a file: what it holds is checked as what a shop sent.
        func safe(_ p: GiftProduct?) -> GiftProduct? {
            guard var p, p.url.isEmpty || GiftPage.web(p.url) else { return nil }
            p.name = GiftPage.clean(p.name); p.host = GiftPage.clean(p.host)
            return p
        }
        l.words = GiftPage.clean(l.words)
        l.found = Array(l.found.filter { !$0.url.isEmpty }.compactMap(safe).prefix(most))
        l.kept = safe(l.kept).flatMap { $0.url.isEmpty ? nil : $0 }
        l.bought = safe(l.bought)
        return l
    }
}

nonisolated extension ShopCheck.PageFault {
    /// As it is kept with a gift idea, the same words as on Android.
    var word: String {
        switch self {
        case .noPrice: "noprice"
        case .gone: "gone"
        case .robots: "robots"
        case .server: "server"
        case .many: "many"
        case .failed, .search: "noanswer"
        }
    }
    init(word: String) {
        self = switch word { case "noprice": .noPrice; case "gone": .gone; case "robots": .robots; case "server": .server; case "many": .many; default: .failed }
    }
}

/// The rules of a gift idea's row and page. Pure, and tested on both phones against `gift-idea.json`.
nonisolated enum GiftPage {
    /// Asked once, on the first look. Also in GiftLook.kt.
    static let broadQuestion = "Do the words name only a wide kind of gift, so that shops would show many quite different things for them and a person would first pick a more exact idea? " +
        "Something for the garden is wide. A glass teapot with a warmer is not. Answer yes or no."
    static let broad = 0.6

    static func web(_ url: String) -> Bool { url.utf16.count <= 2_000 && (url.hasPrefix("https://") || url.hasPrefix("http://")) }

    /// Whether the person typed the link of an idea from before that was kept with it. One that a card of ideas names came from the
    /// assistant. The link has to be that of the card too: the person can have given the idea another one. The words tell it where a backup
    /// gave it a new id.
    static func typedBefore(id: String, idea: String, link: String, cards: [ShopIdeasNote.Idea]) -> Bool {
        !cards.contains { !$0.giftId.isEmpty && $0.link.trimmingCharacters(in: .whitespacesAndNewlines) == link && ($0.giftId == id || $0.idea.trimmingCharacters(in: .whitespacesAndNewlines) == idea) }
    }

    /// The page behind the idea's link that may be read, or empty. One from the assistant that is a page of search results is none.
    @MainActor static func link(_ g: ShopGift) -> String { web(g.link) && (GiftLook.of(g.look).byHand != false || !ShopLinks.isSearch(g.link, priced: true)) ? g.link : "" }

    /// The page behind the idea's link as a product. The person's own stands also when it gave no price: it is the page they kept, and it
    /// opens. One from the assistant is a product with a price or nothing.
    @MainActor private static func kept(_ g: ShopGift, _ l: GiftLook) -> GiftProduct? {
        if l.byHand == false { return l.kept.flatMap { $0.cents >= 0 && !ShopLinks.isSearch($0.url, priced: true) && !ShopLinks.isSearch(g.link, priced: true) ? $0 : nil } }
        return l.kept ?? (web(g.link) && !l.keptFault.isEmpty ? GiftProduct(name: clean(g.idea), host: URL(string: g.link)?.host?.lowercased() ?? "", url: g.link) : nil)
    }

    /// A stranger's words on one line: no control or direction signs, and not longer than a row can hold.
    static func clean(_ text: String, max most: Int = 120) -> String {
        var plain = String.UnicodeScalarView()
        for u in text.unicodeScalars.prefix(most * 4) {
            switch u.properties.generalCategory {
            case .format: continue
            case .control, .lineSeparator, .paragraphSeparator: plain.append(" ")
            default: plain.append(u)
            }
        }
        let flat = String(plain).split(whereSeparator: \.isWhitespace).joined(separator: " ")
        guard flat.utf16.count > most else { return flat }
        var cut = String.UnicodeScalarView(), room = most
        for u in flat.unicodeScalars {
            room -= UTF16.width(u)
            if room < 0 { break }
            cut.append(u)
        }
        return String(cut).trimmingCharacters(in: .whitespaces)
    }

    /// The title of a list that nobody gave a name.
    static let list = "Gift list"

    /// The names an idea may hold: the person's, and the name of a list made by hand. A birthday whose title does not say which word is the
    /// name gives all its words, and "Mias Geburtstag" also gives "Mia".
    @MainActor static func names(_ g: ShopGift) -> [String] {
        let known = GiftStop.person(g.title)
        var words: [String] = []
        if g.occasion == GiftWord.birthday, known.isEmpty {
            words = beside.replacing(g.title) { _ in "\n" }.split(separator: "\n").map { $0.trimmingCharacters(in: CharacterSet(charactersIn: "-")) }.filter { $0.count > 1 && $0.contains(where: \.isLetter) }
        }
        let genitives = words.dropLast().filter { $0.count > 2 && $0.lowercased().hasSuffix("s") }.map { String($0.dropLast()) }
        return ([g.person, known, g.occasion == GiftWord.other ? g.title : ""] + words + genitives).map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .reduce(into: [String]()) { if !$1.isEmpty, $1 != list, !$0.contains($1) { $0.append($1) } }
    }

    /// Where a script writes no spaces, or puts small words right on a name, a name has no edge to look for.
    private static let unspaced = Finder(#"[\p{Han}\p{Hiragana}\p{Katakana}\p{Thai}\p{Hangul}\p{Arabic}\p{Hebrew}]"#)
    private static let between = Finder(#"[\s,&+/'’]+"#)
    private static let beside = Finder(#"[^\p{L}\p{M}\p{N}-]+"#)

    /// The words that go to the web search: those of the idea, without a name in `names`, whole or one part of it. A part in small letters
    /// counts only in a name that has no capital at all. Empty when nothing else is left.
    static func words(_ idea: String, _ names: [String]) -> String {
        var out = clean(idea, max: 200)
        var all: [String] = []
        for n in names {
            let parts = between.replacing(n) { _ in "\n" }.split(separator: "\n").map(String.init)
            for p in [n] + parts.filter({ $0.count > 1 && $0.contains(where: \.isLetter) && ($0.first?.isLowercase == false || !n.contains(where: \.isUppercase)) }) where !all.contains(p) { all.append(p) }
        }
        for n in all.sorted(by: { $0.utf16.count > $1.utf16.count }) {
            let name = NSRegularExpression.escapedPattern(for: n)
            let shape = unspaced.hit(n) ? name : #"(?<![\p{L}\p{N}])"# + name + #"(?:['’]?s|['’])?(?![\p{L}\p{N}])"#
            out = Finder("(?i)" + shape).replacing(out) { _ in " " }
        }
        // An emoji stays, a comma or a dash that is left over at an end does not.
        func loose(_ c: Character) -> Bool { !c.isLetter && !c.isNumber && !"()\"".contains(c) && c.unicodeScalars.allSatisfy { $0.value < 0x10000 } }
        var left = Substring(clean(out, max: 200))
        while let c = left.first, loose(c) { left.removeFirst() }
        while let c = left.last, loose(c) { left.removeLast() }
        return left.contains { $0.isLetter || $0.isNumber } ? String(left) : ""
    }

    static func day(_ at: Int) -> Day { Day(Date(milliseconds: at), .current) }
    /// "today", or "Sat 19 Dec".
    static func dayText(_ at: Int, _ today: Day) -> String { day(at) == today ? "today" : ActionRules.dayText(day(at)) }
    static func time(_ at: Int, _ today: Day) -> String { "\(dayText(at, today)), \(ActionRules.timeText(Moment(Date(milliseconds: at)).minute))" }

    /// The price the idea came with, when it starts with a number: "30 to 70 EUR". Else empty.
    @MainActor static func estimate(_ g: ShopGift) -> String {
        let p = clean(g.price, max: 60)
        return p.first?.isNumber == true ? p : ""
    }

    static func price(_ p: GiftProduct) -> String { FoodRides.money(p.cents, p.currency) }
    static func shop(_ p: GiftProduct) -> String { ShopName.of(p.host) }
    static func name(_ p: GiftProduct) -> String { p.name.isEmpty ? shop(p) : p.name }
    static func delivery(_ p: GiftProduct) -> String {
        p.delivery == 0 ? "Free delivery" : p.delivery > 0 ? "Delivery \(FoodRides.money(p.delivery, p.currency))" : "Delivery not stated"
    }
    /// The line under the big price of the first product: "Teehaus Nord, free delivery".
    static func shopLine(_ p: GiftProduct) -> String {
        let d = delivery(p)
        return "\(shop(p)), \(d.prefix(1).lowercased())\(d.dropFirst())"
    }
    static func priceAt(_ p: GiftProduct) -> String { "\(price(p)) at \(shop(p))" }

    enum Lamp: String { case none, amber, green }
    struct Row: Equatable { var line: String, lamp = Lamp.none }

    /// What the running watch of an idea watches.
    struct Watched: Equatable { var kind: String, count: Int }

    /// The second line of an idea's row. `watched` is its running watch, or nil.
    @MainActor static func row(_ g: ShopGift, _ watched: Watched?, _ today: Day) -> Row {
        if g.state == GiftWord.bought { return Row(line: "Bought", lamp: .green) }
        if g.state == GiftWord.given { return Row(line: "Given", lamp: .green) }
        if let watched { return Row(line: watched.count > 0 ? "Watching \(WatchRules.many(watched.kind, watched.count))" : "Watching, no shop yet", lamp: .amber) }
        let l = GiftLook.of(g.look)
        if let low = sure(l, kept(g, l)).min(by: { $0.total < $1.total }) {
            return Row(line: "From \(priceAt(low))" + (day(low.at) == today ? "" : ", \(ActionRules.dayText(day(low.at)))"))
        }
        let about = estimate(g)
        return Row(line: about.isEmpty ? "" : "About \(about)")
    }

    private static func once(_ list: [GiftProduct]) -> [GiftProduct] { list.reduce(into: []) { out, p in if !out.contains(where: { $0.url == p.url }) { out.append(p) } } }
    /// The products that fit and have a price, the kept page among them.
    private static func sure(_ l: GiftLook, _ kept: GiftProduct?) -> [GiftProduct] { once(([kept].compactMap(\.self) + l.found.filter { !$0.doubt }).filter { $0.cents >= 0 }) }

    enum Kind: String { case new, off, broad, nothing, silent, stopped, products, done }
    enum First: String { case none, kept, cheapest }

    /// What the page shows. `first` is the card; `others` and `doubts` are rows, cheapest first.
    struct Shown: Equatable {
        var kind: Kind
        var firstIs = First.none
        var first: GiftProduct?
        var others: [GiftProduct] = [], doubts: [GiftProduct] = []
        /// What Which one did you buy offers.
        var choices: [GiftProduct] { [first].compactMap(\.self) + others + doubts }
    }

    /// While the idea is watched, its page shows the watch in place of this.
    @MainActor static func view(_ g: ShopGift, searchOn: Bool) -> Shown {
        if g.state == GiftWord.bought || g.state == GiftWord.given { return Shown(kind: .done) }
        let l = GiftLook.of(g.look), kept = kept(g, l)
        let fits = sure(l, kept).sorted { $0.total < $1.total }
        let (which, first): (First, GiftProduct?) = kept != nil ? (.kept, kept) : fits.isEmpty ? (.none, nil) : (.cheapest, fits[0])
        let others = once(fits + [kept].compactMap(\.self)).filter { $0.url != first?.url }
        let doubts = l.found.filter { $0.doubt && $0.cents >= 0 && $0.url != first?.url }.sorted { $0.total < $1.total }
        if first != nil || !doubts.isEmpty { return Shown(kind: .products, firstIs: which, first: first, others: others, doubts: doubts) }
        guard searchOn else { return Shown(kind: .off) }
        let kind: Kind = switch l.fault {
        case GiftLook.broad: .broad
        case GiftLook.nothing: .nothing
        case GiftLook.silent: .silent
        case GiftLook.stopped: .stopped
        // A look that ended has read only the page behind the link.
        default: l.tried == 0 && l.keptFault.isEmpty ? .new : .nothing
        }
        return Shown(kind: kind)
    }

    /// The line under the products: when they were looked up, or that the last look brought nothing and from when they are.
    static func lookedUp(_ l: GiftLook, _ today: Day) -> String {
        let from = l.at > 0 ? "These prices are from \(time(l.at, today))." : ""
        let parts = switch l.fault {
        case GiftLook.silent: ["The web search did not answer \(time(l.tried, today)).", from]
        case GiftLook.nothing: ["No other shop with a price found \(time(l.tried, today)).", from]
        case GiftLook.stopped: ["The last look was cut short.", from]
        default: [l.at > 0 ? "Looked up \(time(l.at, today))" : ""]
        }
        return parts.filter { !$0.isEmpty }.joined(separator: " ")
    }

    /// The own day of `p`'s price, where the page does not say it: `said` is when the page says the prices are from, 0 when it says nothing.
    static func ownDay(_ p: GiftProduct, _ said: Int, _ today: Day) -> String {
        p.at <= 0 || day(p.at) == (said > 0 ? day(said) : today) ? "" : "Price from \(time(p.at, today))"
    }

    /// "For Mia's birthday, Sat 16 Jan", "For Jonas".
    @MainActor static func forWhom(_ g: ShopGift) -> String {
        let what = g.occasion == GiftWord.christmas ? "the end of the year" : g.title.isEmpty ? g.person : g.title
        guard !what.isEmpty else { return "" }
        return "For \(what)" + (Day(g.day).map { ", \(ActionRules.dayText($0))" } ?? "")
    }

    /// The state line: "Not bought yet", "Bought today", "Given".
    @MainActor static func stateLine(_ g: ShopGift, _ today: Day) -> String {
        guard g.state == GiftWord.bought || g.state == GiftWord.given else { return "Not bought yet" }
        let at = GiftLook.of(g.look).boughtAt, word = GiftListRules.stateLabel(g.state)
        return g.state == GiftWord.bought && at > 0 ? "\(word) \(dayText(at, today))" : word
    }
}
