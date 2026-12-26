import Foundation

/// One block of a recipe with its settings. Which settings a block takes is `Recipes.blocks`; none holds a colour, a size, text or markup.
nonisolated struct RecipeBlock: Equatable, Sendable {
    /// A field of a row kind moved towards less, see `RowKinds.lower`.
    struct Field: Equatable, Sendable { let name: String, seen: Seen }
    var block: String
    /// A fixed section, whose heading the app words.
    var of: String?
    /// A field whose value makes a heading each, such as the category of a bill.
    var by: String?
    var group: String?
    /// The row kind, see `RowKinds`.
    var rows: String?
    var sort: String?
    /// How many before Show all.
    var show: Int?
    var fields: [Field]?
    var date: String?
    var period: String?
    var rule: String?
    var keys: [String]?
    var actions: [String]?

    init(_ block: String, of: String? = nil, by: String? = nil, group: String? = nil, rows: String? = nil, sort: String? = nil, show: Int? = nil, fields: [Field]? = nil,
         date: String? = nil, period: String? = nil, rule: String? = nil, keys: [String]? = nil, actions: [String]? = nil) {
        self.block = block; self.of = of; self.by = by; self.group = group; self.rows = rows; self.sort = sort; self.show = show; self.fields = fields
        self.date = date; self.period = period; self.rule = rule; self.keys = keys; self.actions = actions
    }
}

/// Which blocks a folder has, in order. Data, checked by `Recipes.check`, kept with the folder and drawn by the app the same way on every visit.
nonisolated struct Recipe: Equatable, Sendable {
    var v = Recipes.version
    var blocks: [RecipeBlock]
}

/// The block catalogue and the schema of a recipe, see docs/design/generated-folders.md. The model may propose a recipe; it never draws one.
/// Everything a recipe may say is a name from a fixed list here, so the look, the words, the largest text and the gates stay the app's. A recipe
/// that fails draws the general folder. The cases are in recipes.json, which both apps are held to. The same as `Recipes` of the Android app.
nonisolated enum Recipes {
    static let version = 1

    /// Each block with the settings a recipe may give it. The catalogue only grows.
    static let blocks: [(block: String, settings: [String])] = [
        ("summary", ["keys"]), ("turn", []), ("due", ["date", "show"]), ("section", ["of", "by", "group", "rows", "sort", "show", "fields"]),
        ("row", ["rows", "fields"]), ("group", ["rule"]), ("totals", ["period"]), ("steps", []), ("details", ["fields"]),
        ("timeline", ["show"]), ("papers", []), ("mails", []), ("status", []), ("actions", ["actions"]),
    ]

    /// Buttons a recipe may ask for. Each maps to its own gate in code, which no recipe can restyle or skip.
    static let actions = ["pay", "paid", "track", "order", "reply", "cancel", "add", "ask"]
    /// The rules that may join items into one, each explainable and tested.
    static let groups = ["case", "order", "visit", "same_number", "same_thread", "sum_adds_up", "same_day_and_name"]
    static let sorts = ["pay_by", "next_charge", "order_by", "day", "when", "newest", "name"]
    static let dates = ["pay_by", "next_charge", "order_by", "return_by", "day", "when"]
    static let periods = ["month", "year"]
    static let by = ["category", "day", "state"]
    static let sections = ["bills", "medical", "subscriptions", "one_off", "fines", "taxes", "medicines", "appointments", "results", "diagnoses", "people", "orders", "watches", "notes", "coming_up"]

    private static let repeats: Set<String> = ["section", "row", "group"]
    private static let mostBlocks = 20, mostShown = 20, mostDue = 3

    /// What `check` made of a text: the recipe, or nil and the code of the first fault.
    struct Checked: Equatable { var recipe: Recipe?, fault = "" }

    /// The recipe in `text` when it passes the schema, else the first fault: the codes are those of recipes.json.
    static func check(_ text: String) -> Checked {
        guard let root = JSON.parse(text), let top = root.fields else { return Checked(recipe: nil, fault: "not_json") }
        if top.contains(where: { $0.key != "v" && $0.key != "blocks" }) { return Checked(recipe: nil, fault: "setting") }
        guard case .int(version) = root["v"] else { return Checked(recipe: nil, fault: "version") }
        guard let list = root["blocks"]?.items, !list.isEmpty else { return Checked(recipe: nil, fault: "empty") }
        if list.count > mostBlocks { return Checked(recipe: nil, fault: "number") }
        var seen = Set<String>(), out: [RecipeBlock] = []
        for b in list {
            guard let o = b.fields else { return Checked(recipe: nil, fault: "block") }
            let fault = block(o)
            if !fault.isEmpty { return Checked(recipe: nil, fault: fault) }
            let name = b["block"]?.text ?? ""
            if !repeats.contains(name), !seen.insert(name).inserted { return Checked(recipe: nil, fault: "twice") }
            out.append(made(b))
        }
        return Checked(recipe: Recipe(v: version, blocks: out))
    }

    /// The first fault of one block, or "" when it passes.
    private static func block(_ fields: [JSON.Field]) -> String {
        let o = JSON.object(fields)
        guard let name = o["block"]?.text, let settings = blocks.first(where: { $0.block == name })?.settings else { return "block" }
        if fields.contains(where: { $0.key != "block" && !settings.contains($0.key) }) { return "setting" }
        func word(_ k: String, _ list: [String], _ fault: String) -> String? { o[k].map { v in v.text.map(list.contains) == true ? nil : fault } ?? nil }
        var rows: String?
        if let r = o["rows"] {
            guard let k = r.text, RowKinds.all.contains(where: { $0.kind == k }) else { return "kind" }
            rows = k
        }
        if let f = o["fields"] {
            guard let rows else { return "kind" }
            guard let m = f.fields else { return "field" }
            for x in m {
                if RowKinds.seen(rows, x.key) == nil { return "field" }
                guard let level = x.value.text.flatMap(Seen.init(rawValue:)) else { return "field" }
                if !RowKinds.lower(rows, x.key, to: level) { return "raised" }
            }
        }
        for (k, list, fault) in [("group", groups, "group"), ("rule", groups, "group"), ("sort", sorts, "sort"), ("of", sections, "section"), ("by", by, "section"),
                                 ("date", dates, "date"), ("period", periods, "period")] {
            if let f = word(k, list, fault) { return f }
        }
        if let v = o["show"] {
            guard case .int(let n) = v else { return "number" }
            if n < 1 || n > (name == "due" ? mostDue : mostShown) { return "number" }
        }
        if let a = o["actions"], a.items?.allSatisfy({ $0.text.map(actions.contains) == true }) != true { return "action" }
        if let a = o["keys"], a.items?.allSatisfy({ $0.text.map { RowKinds.seen("note", $0) == .row } == true }) != true { return "field" }
        return ""
    }

    /// A block that passed `block`.
    private static func made(_ o: JSON) -> RecipeBlock {
        RecipeBlock(o["block"]?.text ?? "", of: o["of"]?.text, by: o["by"]?.text, group: o["group"]?.text, rows: o["rows"]?.text, sort: o["sort"]?.text, show: o["show"]?.count,
              fields: o["fields"]?.fields?.compactMap { f in f.value.text.flatMap(Seen.init(rawValue:)).map { RecipeBlock.Field(name: f.key, seen: $0) } },
              date: o["date"]?.text, period: o["period"]?.text, rule: o["rule"]?.text, keys: o["keys"]?.items?.compactMap(\.text), actions: o["actions"]?.items?.compactMap(\.text))
    }

    /// The text a recipe is kept as: the same bytes as the Android app keeps, settings in the order of `RecipeBlock`, none that is not set.
    static func text(_ r: Recipe) -> String {
        func block(_ b: RecipeBlock) -> JSON {
            var f: [JSON.Field] = [.init("block", .string(b.block))]
            func put(_ k: String, _ v: String?) { if let v { f.append(.init(k, .string(v))) } }
            func put(_ k: String, _ v: [String]?) { if let v { f.append(.init(k, .array(v.map(JSON.string)))) } }
            put("of", b.of); put("by", b.by); put("group", b.group); put("rows", b.rows); put("sort", b.sort)
            if let n = b.show { f.append(.init("show", .int(n))) }
            if let m = b.fields { f.append(.init("fields", .object(m.map { .init($0.name, .string($0.seen.rawValue)) }))) }
            put("date", b.date); put("period", b.period); put("rule", b.rule); put("keys", b.keys); put("actions", b.actions)
            return .object(f)
        }
        return JSON.obj(("v", .int(r.v)), ("blocks", .array(r.blocks.map(block)))).encoded
    }

    /// The recipe that is kept with a folder, or nil when it has none or it no longer passes: then the general folder is drawn.
    static func of(_ kept: String) -> Recipe? { kept.isBlank ? nil : check(kept).recipe }

    /// The recipe of a built-in kind, or nil for the general folder.
    static func builtin(_ kind: String) -> Recipe? { kind == Folder.bills ? bills : kind == Folder.people ? people : nil }

    /// Your people: what comes in the next days, then everybody from A to Z.
    private static let people = Recipe(blocks: [
        RecipeBlock("section", of: "coming_up", rows: "person", sort: "when"),
        RecipeBlock("section", of: "people", rows: "person", sort: "name"),
    ])

    /// Your bills: to pay next, the month's total, the cases by category, subscriptions, then the proof.
    private static let bills = Recipe(blocks: [
        RecipeBlock("due", show: 3, date: "pay_by"),
        RecipeBlock("totals", period: "month"),
        RecipeBlock("section", by: "category", group: "case", rows: "bill", sort: "pay_by", show: 5),
        RecipeBlock("section", of: "subscriptions", rows: "subscription", sort: "next_charge", show: 5),
        RecipeBlock("papers"),
        RecipeBlock("mails"),
    ])
}
