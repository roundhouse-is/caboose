import Foundation

/// The way a chat model gets a tool of a server its chat does not carry yet. The names of all of them stand in the description, and asking
/// for one adds it from the next round on. The text depends only on what is on offer and on the window, not on what was added, so it is
/// the same bytes for the whole chat.
enum MoreTools {
    nonisolated static let name = "more_tools"
    /// A server with more tools than this is added by name and not as a whole.
    static let wholeGroup = 8
    /// Under which name a tool is listed. The app's own are there only when a small window has no room for all of them.
    static func group(_ t: Tool) -> String { t.server.isEmpty ? "Caboose" : t.server }

    /// The tool for `rest`: with their names where they fit in its text, else with their groups and how many each has. See `ToolShape`.
    static func spec(_ rest: [Tool], _ tier: Budget.Tier, named: Bool) -> JSON {
        let most = tier == .minimal ? 900 : 2_000
        var used = 0, groups: [String] = []
        for t in rest where !groups.contains(group(t)) { groups.append(group(t)) }
        // A long list is shortened to its server: asking for the server then tells the names.
        let list = groups.map { g in
            let l = rest.filter { group($0) == g }, names = "\(g): " + l.map(\.name).joined(separator: ", ")
            guard named else { return "\(g) (\(l.count))" }
            guard used + names.count <= most else { return "\(g): \(l.count) tools, ask for \"\(g)\"" }
            used += names.count
            return names
        }
        let what = named ? "These can be added: \(list.joined(separator: "; "))." : "Ask for a group to see its tools: \(list.joined(separator: ", "))."
        let names = JSON.object([.init("type", .string("array")), .init("items", .obj(("type", .string("string"))))] + (tier == .minimal ? [] : [.init("description", .string("Names from the list"))]))
        return .obj(("type", .string("function")), ("function", .obj(
            ("name", .string(name)),
            ("description", .string("Get tools you do not have yet. Call it before you tell the user that something cannot be done. \(what)")),
            ("parameters", .obj(("type", .string("object")), ("properties", .obj(("names", names))), ("required", .array([.string("names")])))))))
    }

    /// The line of a group's answer that names one tool.
    static func line(_ t: Tool) -> String { "\(t.name): \(ToolShort.of(t.name) ?? ToolShort.cut(t.description, 80))" }

    /// The answer to a question for a group, in pages of at most `most` characters, so that the cap on a result never cuts the list in the
    /// middle. Each page but the last says how to ask for the next one. `mark` is the length of a prefix added to every line afterwards.
    static func pages(_ group: String, _ lines: [String], _ most: Int, _ mark: Int = 0) -> [String] {
        let head = "\(group) has these, ask for the ones you need by name:"
        let room = most - head.count - mark - "\nPage 999 of 999. For more, ask for \"\(group) page 999\".".count - mark
        var out: [[String]] = [], used = 0
        for l in lines {
            if out.isEmpty || !out[out.count - 1].isEmpty && used + 1 + mark + l.count > room { out.append([]); used = 0 }
            out[out.count - 1].append(l); used += 1 + mark + l.count
        }
        return out.enumerated().map { i, p in
            head + "\n" + p.joined(separator: "\n") + (out.count == 1 ? "" : "\nPage \(i + 1) of \(out.count)." + (i + 1 < out.count ? " For more, ask for \"\(group) page \(i + 2)\"." : ""))
        }
    }

    /// "Tracker page 2" as the group and the page; anything else is page 1 of what was asked.
    static func page(_ asked: String) -> (String, Int) {
        let t = asked.trimmingCharacters(in: .whitespaces)
        if let m = t.wholeMatch(of: /(?i)(.+?) page (\d+)/), let n = Int(m.2) { return (String(m.1), n) }
        return (t, 1)
    }

    /// The names in a call. Small models also send one string or a list with commas.
    static func asked(_ arguments: String) -> [String] {
        (JSON.parse(arguments)?.fields ?? []).flatMap { $0.value.items ?? [$0.value] }.compactMap(\.text)
            .flatMap { $0.split(separator: ",") }.map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
    }
}

/// The tools that gave way to others in a chat with a window below 128k. They are kept in the saved order of the chat, each as its name behind
/// a minus, so that every later turn starts with the same block. One that was asked for again stands there by its name as well.
nonisolated enum GaveWay {
    static func mark(_ name: String) -> String { "-" + name }
    static func of(_ order: [String]) -> Set<String> { Set(order.filter { $0.hasPrefix("-") }.map { String($0.dropFirst()) }) }
    /// The chat with the saved `order` carries `name`, or did before it gave way.
    static func had(_ name: String, _ order: [String]) -> Bool { order.contains(name) || order.contains(mark(name)) }
    /// What every chat gets its room for at the start, as on Android: whether a message is about a mail, a day or a folder is not to be seen in its words.
    static let given: [String] = ["email_search", "email_read", "email_verification_code", MailTools.folder, CalendarRead.name]
    /// The tools of the phone, which are asked for more often than the others and are short.
    static let phone: Set<String> = ["calendar_add", "calendar_change", "alarm_set", "timer_set", "message_draft", "open_url", "location_read", "maps_open", "trip_follow", "reminder_add", "bill_read", "letter_read", "messages_read", "messages_draft", "contacts_read",
        "email_draft", "email_send", "email_watch"]
}

/// The tools of one turn. A tool can be called only once the model has seen its parameters, so `find` answers from the block that was sent
/// last. The app's own tools are at its front, see `ToolShape`. They grow between two rounds. From 128k on they never shrink in a turn. Below, a
/// tool that was asked for and finds no room takes that of tools nobody used: the block changes then in any case, so the prefix is read anew
/// no more often.
final class ToolKit {
    private let all: [Tool], budget: Budget, shape: ToolShape, rest: [Tool], whole: Bool
    /// It names what gave way too, from the saved order, so it is the same bytes in the next turn.
    private var more: JSON?
    /// Whether tools may give way: below 128k, and not where the prompt describes them in words, which stay.
    private let yields: Bool
    /// Tools that the last answer used: a card of it may still be open. They never give way.
    private let needed: Set<String>
    /// Called or asked for in this turn.
    private var inUse: Set<String> = []
    /// What gave way in this turn, for the words of an answer.
    private var gaveWay: [String] = []
    /// The shape of a new chat, which `fits` asks for each tool of a group, so it is made once. It does not depend on the tool.
    private lazy var fresh: ToolShape = whole ? ToolShape.of(all, budget) : shape
    /// What the template adds, learned or the margin, see `ToolRoom`. Kept whole for the overflow estimate.
    private let reserve: Int
    /// The reserve used for planning; at 128k and up it is bounded to the margin on the block.
    private let roomReserve: Int
    /// What the chat carried before this turn. It keeps its place whatever was learned since, so the block only grows.
    private var kept: Set<String>
    /// The saved order of what the chat carries, oldest first.
    private var saved: [String]
    /// Tools the decision model picked for this message, which making room never drops.
    private let picked: [String], pickedSet: Set<String>
    /// Tools asked for or called in any turn, which making room never drops.
    private var marked: Set<String>
    /// The order of the block of this turn; unlike `saved` a new asked tool goes after what was there.
    private var turnOrder: [String] = []
    private let incoming: [String], initialSaved: [String], initialMarked: Set<String>
    private var retired: Set<String> = []
    private let baseNames: Set<String>, ownNames: Set<String>
    private var sent: [Tool] = []
    private(set) var tools: [Tool] = []
    /// What the chat model added in this turn.
    private(set) var added: [String] = []
    /// Guesses evicted at the start of this turn to make room for pending tools, oldest first.
    private(set) var evicted: [String] = []
    private var pendingOut: [String] = []
    /// How many calls it has answered in this turn.
    private(set) var answers = 0

    /// With `whole` the chat has the tools of all servers from the start, see `fits`. `reserve` is nil until the overhead is learned.
    init(_ all: [Tool], _ budget: Budget, extra: [String] = [], whole: Bool = false, reserve: Int? = nil, kept: [String]? = nil, shape given: ToolShape? = nil,
         picked: [String] = [], marked: Set<String> = [], pending: [String] = [], needed: Set<String> = [], gives: Bool = true) {
        let servers = all.filter { !$0.server.isEmpty }
        self.all = all; self.budget = budget; self.whole = whole
        shape = given ?? ToolShape.of(all, budget, leaving: whole ? Set(servers.map(\.name)) : [])
        let always = Set(shape.core.map(\.name))
        rest = all.filter { !always.contains($0.name) && !(whole && !$0.server.isEmpty) }
        let start = extra + (whole ? servers.map(\.name).filter { !GaveWay.had($0, extra) } : [])
        self.needed = needed; yields = gives && budget.window < 128_000 && shape.more != nil
        saved = start
        initialSaved = extra
        let p = Self.unique(picked)
        self.picked = p; self.pickedSet = Set(p)
        self.marked = marked; initialMarked = marked
        incoming = Self.unique(pending)
        self.kept = Set((kept ?? extra) + (whole ? servers.map(\.name) : [])).union(p)
        baseNames = Set(shape.core.map(\.name))
        ownNames = Set(all.filter { $0.server.isEmpty }.map(\.name))
        let block = shape.coreCost + shape.moreCost
        let baseReserve = reserve ?? ToolRoom.margin(block, budget)
        self.reserve = baseReserve
        roomReserve = ToolRoom.limited(baseReserve, block, all: ToolRoom.all(budget), window: budget.window)
        // The servers of a whole chat were sized with the margin when they came, see `fits`.
        more = shape.more
        startPlan()
        if budget.window < 128_000 { more = shape.without(GaveWay.of(saved), all, budget).more }
        // At 32k and below the few tools of the base are all there is room for, as on Android.
        if yields, budget.allBuiltIn, budget.window > 32_768 {
            let away = GaveWay.of(saved), names = Set(all.map(\.name))
            for n in GaveWay.given where names.contains(n) && !away.contains(n) && !tools.contains(where: { $0.name == n }) { self.kept.insert(n); makeRoom(n, Set(GaveWay.given)) }
        }
        if whole { added = servers.map(\.name).filter { !GaveWay.had($0, extra) && !always.contains($0) } }
    }

    private func startPlan() {
        let protected = marked.union(pickedSet).union(baseNames).union(ownNames)
        func order(_ front: [String], _ drop: Set<String> = []) -> [String] {
            var out: [String] = [], seen = Set<String>()
            func add(_ n: String) { if !drop.contains(n) && seen.insert(n).inserted { out.append(n) } }
            front.forEach(add)
            if budget.window >= 128_000 { picked.forEach(add) }
            saved.forEach(add)
            return out
        }
        let baseOrder = order([]), baseDefs = plan(baseOrder, kept)
        var startOrder = baseOrder, startDefs = baseDefs
        if budget.window >= 128_000, !incoming.isEmpty {
            let possible = incoming.filter { fits($0) }, possibleSet = Set(possible)
            retired.formUnion(incoming.filter { !possibleSet.contains($0) })
            let need = possible.filter { !baseNames.contains($0) }
            let keepNow = Set(baseDefs.map(\.name))
            func allFit(_ drop: Set<String>, _ list: [Tool]) -> Bool {
                let names = Set(list.map(\.name))
                return keepNow.allSatisfy { drop.contains($0) || names.contains($0) } && need.allSatisfy { names.contains($0) }
            }
            startOrder = order(need)
            startDefs = plan(startOrder, kept)
            if !allFit([], startDefs) {
                let guesses = saved.filter { !protected.contains($0) }
                var drop = Set<String>(), dropList: [String] = [], found = false
                for g in guesses {
                    drop.insert(g); dropList.append(g)
                    let trial = plan(order(need, drop), kept.subtracting(drop))
                    if allFit(drop, trial) { found = true; startOrder = order(need, drop); startDefs = trial; break }
                }
                if !found {
                    // One try only: keep no pending record and evict nothing; tools that did not fit are refused with main's words.
                    retired.formUnion(incoming)
                    startOrder = baseOrder; startDefs = baseDefs; dropList = []
                } else {
                    evicted = dropList
                    saved.removeAll { drop.contains($0) }
                    kept.subtract(drop)
                }
            }
            let got = need.filter { n in startDefs.contains { $0.name == n } }
            retired.formUnion(need.filter { !got.contains($0) })
            for n in got where !saved.contains(n) { saved.append(n) }
            marked.formUnion(got)
        } else {
            retired.formUnion(incoming)
        }
        turnOrder = startOrder
        tools = startDefs
    }

    /// The tools that a chat starts its turn with.
    static func of(_ all: [Tool], _ budget: Budget, extra: [String], reserve: Int? = nil, picked: [String] = [], marked: Set<String> = [], pending: [String] = [], needed: Set<String> = [], gives: Bool = true) -> ToolKit {
        ToolKit(all, budget, extra: extra, whole: fits(all, budget), reserve: reserve, picked: picked, marked: marked, pending: pending, needed: needed, gives: gives)
    }
    /// About what the block takes of the window, with what the template adds. The full learned value is used, as on main.
    var tokens: Int { next().reduce(0) { $0 + Budget.tokens($1.encoded) } + reserve }
    /// The saved order of what the chat carries, oldest first, with evicted guesses removed.
    var order: [String] { saved }
    var markedNames: Set<String> { marked }
    var pendingNames: [String] { pendingOut }
    /// Whether the start of this turn evicted guesses or consumed a pending record.
    var changedAtStart: Bool { saved != initialSaved || marked != initialMarked || pendingOut != incoming || !evicted.isEmpty || !added.isEmpty }
    /// Whether this turn changed what the chat carries, its marks or its pending tools.
    var changed: Bool { !added.isEmpty || saved != initialSaved || marked != initialMarked || pendingOut != incoming || !evicted.isEmpty }

    /// The tools of the servers take no more than half of the room there is, beside the app's own and the margin. A model often leaves a tool
    /// alone that it has to ask for first, so a chat carries them all when that is cheap.
    static func fits(_ all: [Tool], _ budget: Budget) -> Bool {
        if !budget.allBuiltIn || budget.emptyBase { return false }
        let servers = all.filter { !$0.server.isEmpty }
        guard !servers.isEmpty else { return true }
        let s = ToolShape.of(all, budget, leaving: Set(servers.map(\.name)))
        let coreNames = Set(s.core.map(\.name)), add = servers.filter { !coreNames.contains($0.name) }
        guard !add.isEmpty else { return true }
        guard add.count <= budget.serverTools else { return false }
        let cost = ToolShape.cost(add, budget), used = s.coreCost + s.moreCost + cost
        return cost <= min(budget.toolTokens / 2, budget.toolTokens - (s.coreCost + s.moreCost) - ToolRoom.margin(used, budget))
    }

    /// What is not in the chat from the start, or gave way.
    private var lacking: [Tool] { let away = GaveWay.of(saved), names = Set(rest.map(\.name)); return all.filter { names.contains($0.name) || away.contains($0.name) } }
    /// The tools the chat does not carry and has room for, so that a full chat is not asked about.
    var missing: [Tool] {
        let shape = budget.window < 128_000 ? shape.without(GaveWay.of(saved), all, budget) : shape
        let has = Set(tools.map(\.name)), room = budget.toolTokens - shape.coreCost - shape.moreCost - ToolShape.cost(tools.filter { t in !shape.core.contains { $0.name == t.name } }, budget) - roomReserve
        if !budget.emptyBase && tools.count - self.shape.core.count >= budget.serverTools { return [] }
        return lacking.filter { !has.contains($0.name) && ToolShape.cost([$0], budget) <= room }
    }
    /// Adds tools before the model is asked, and returns those that found room.
    func add(_ names: [String]) -> [String] {
        let had = Set(tools.map(\.name))
        for n in Self.unique(names) where !saved.contains(n) { saved.append(n) }
        for n in names where !turnOrder.contains(n) { turnOrder.append(n) }
        tools = plan(turnOrder, kept)
        return tools.map(\.name).filter { !had.contains($0) }
    }
    /// A tool the model called in this turn is marked asked or called, so making room never drops it. True when newly marked.
    @discardableResult func called(_ name: String) -> Bool {
        guard all.contains(where: { $0.name == name }) else { return false }
        inUse.insert(name)
        return marked.insert(name).inserted
    }

    /// Puts `n` in the block in the place of tools that nobody used, as few as it takes. First go tools that were only guessed, then the app's
    /// own, the longest first and those of the phone last, then what every chat is given, what earlier turns used, and what was picked for this
    /// message. The few that every chat needs, those in use now and `hold` stay. False, and nothing is changed, when that is not enough.
    @discardableResult private func makeRoom(_ n: String, _ hold: Set<String>) -> Bool {
        let stay = hold.union(inUse).union(needed).union([n]).union(ToolShape.safeCore)
        func place(_ t: Tool) -> Int {
            if pickedSet.contains(t.name) { return 5 }
            if marked.contains(t.name) { return 4 }
            if GaveWay.given.contains(t.name) { return 3 }
            if baseNames.contains(t.name) { return GaveWay.phone.contains(t.name) ? 2 : 1 }
            return 0
        }
        var units: [[Tool]] = []
        // The four of the browser are of no use alone.
        for t in tools { if BrowserTools.names.contains(t.name), let i = units.firstIndex(where: { BrowserTools.names.contains($0[0].name) }) { units[i].append(t) } else { units.append([t]) } }
        let sorted = units.filter { u in !u.contains { stay.contains($0.name) } }.enumerated().map { i, u in
            let own = u.contains { baseNames.contains($0.name) }
            return (u, u.map(place).max() ?? 0, own ? -ToolShape.cost(u, budget) : saved.firstIndex(of: u[0].name) ?? 0, i)
        }.sorted { ($0.1, $0.2, $0.3) < ($1.1, $1.2, $1.3) }.map(\.0)
        let had = tools.map(\.name)
        func without(_ drop: [[Tool]]) -> [Tool]? {
            let away = Set(drop.joined().map(\.name))
            let list = plan(turnOrder.filter { !away.contains($0) } + away.map(GaveWay.mark) + [n], kept.subtracting(away)), names = Set(list.map(\.name))
            return names.contains(n) && had.allSatisfy { away.contains($0) || names.contains($0) } ? list : nil
        }
        var drop: [[Tool]] = []
        for u in sorted { if without(drop) != nil { break }; drop.append(u) }
        guard without(drop) != nil else { return false }
        for u in drop { let less = drop.filter { $0[0].name != u[0].name }; if without(less) != nil { drop = less } }
        guard let list = without(drop) else { return false }
        tools = list
        let away = drop.joined().map(\.name)
        func settle(_ l: inout [String]) {
            l.removeAll { away.contains($0) }
            for x in away.map(GaveWay.mark) + [n] where !l.contains(x) { l.append(x) }
        }
        settle(&saved); settle(&turnOrder)
        kept.subtract(away)
        gaveWay = gaveWay.filter { $0 != n } + away
        more = shape.without(GaveWay.of(saved), all, budget).more
        return true
    }

    /// Each tool is taken or left by what came before it, so a later one never pushes out one that is already carried. The result keeps the
    /// order of `all`. `more_tools` and what the template adds count too; what the chat carried already needs no reserve, since it found room
    /// under an earlier one. From 128k on the reserve is bounded to the margin on the block.
    private func plan(_ list: [String]? = nil, _ stay: Set<String>? = nil) -> [Tool] {
        let given = list ?? saved, now = budget.window < 128_000 ? shape.without(GaveWay.of(given), all, budget) : shape
        var keep = Set(now.core.map(\.name)), room = budget.toolTokens - now.coreCost - now.moreCost, left = budget.serverTools + shape.core.count - now.core.count
        let keptNow = stay ?? kept
        var seen = Set<String>()
        let ordered = given.compactMap { n in all.first { $0.name == n } }.filter { !keep.contains($0.name) && seen.insert($0.name).inserted }
        for t in ordered {
            guard left > 0 else { break }
            let c = ToolShape.cost([t], budget)
            if c + (keptNow.contains(t.name) ? 0 : roomReserve) <= room { keep.insert(t.name); room -= c; left -= 1 }
        }
        return all.filter { keep.contains($0.name) }
    }

    /// The block for the next request.
    func next() -> [JSON] { sent = tools; return tools.map { $0.spec(budget.tier) } + (more.map { [$0] } ?? []) }
    func find(_ name: String) -> Tool? { sent.first { $0.name == name } }
    /// This call is for the kit: it asks for tools, or calls one by name that the model only knows from the list.
    func takes(_ name: String) -> Bool { more != nil && find(name) == nil && (name == MoreTools.name || all.contains { $0.name == name }) }
    /// Whether a new chat, with its own tools and this one alone, has room for it.
    private func fits(_ n: String) -> Bool { ToolKit(all, budget, extra: [n], reserve: reserve, kept: [], shape: fresh, picked: [], marked: [], pending: [], gives: false).tools.contains { $0.name == n } }
    private static func unique(_ l: [String]) -> [String] { var seen = Set<String>(); return l.filter { seen.insert($0).inserted } }

    /// Adds what a call asked for and returns the text for the model.
    func answer(_ name: String, _ arguments: String) -> String {
        answers += 1
        let direct = name != MoreTools.name
        var want: [String] = [], tell: [String] = []
        func same(_ a: String, _ b: String) -> Bool { a.caseInsensitiveCompare(b) == .orderedSame }
        for a in direct ? [name] : MoreTools.asked(arguments) {
            let (g, page) = MoreTools.page(a)
            let ends = all.filter { $0.name.lowercased().hasSuffix("__\(a.lowercased())") }, group = lacking.filter { same(MoreTools.group($0), g) }
            if let one = all.first(where: { same($0.name, a) }) ?? (ends.count == 1 ? ends[0] : nil) { want.append(one.name) }
            else if (1...MoreTools.wholeGroup).contains(group.count), page == 1 { want += group.map(\.name) }
            else if !group.isEmpty {
                let lines = group.filter { fits($0.name) }.map(MoreTools.line)
                // Room for the line that may follow it, so that the cap on a result never cuts the page.
                let pages = MoreTools.pages(MoreTools.group(group[0]), lines, budget.resultChars - 120, StepText.modelMark.count)
                tell.append(lines.isEmpty ? "\(g) has no tool that fits this model's window." : pages[min(page, pages.count) - 1])
            }
            else { tell.append("There is no tool \"\(a.prefix(60))\".") }
        }
        let had = Set(tools.map(\.name))
        let requested = Self.unique(want)
        inUse.formUnion(want); gaveWay = []
        // Within a turn the block never loses a tool: a new asked tool only joins where it fits, as on main.
        for n in requested { if !saved.contains(n) { saved.append(n) }; if !turnOrder.contains(n) { turnOrder.append(n) } }
        tools = plan(turnOrder, kept)
        if yields {
            for n in requested where !tools.contains(where: { $0.name == n }) { saved.removeAll { $0 == n }; turnOrder.removeAll { $0 == n }; makeRoom(n, Set(requested)) }
        }
        let has = Set(tools.map(\.name))
        added += tools.map(\.name).filter { !had.contains($0) }
        marked.formUnion(want.filter { has.contains($0) })
        // What found no room is not kept, so that it cannot turn up in a later turn.
        let missed = requested.filter { !has.contains($0) }
        saved.removeAll { missed.contains($0) }; turnOrder.removeAll { missed.contains($0) }
        let ready = want.filter { has.contains($0) }, full = want.filter { !has.contains($0) }
        if !ready.isEmpty { tell.insert(direct ? "\(name) is added now. Call it again, with its parameters." : "Ready: \(ready.joined(separator: ", ")). Call what you need now.", at: 0) }
        if !gaveWay.isEmpty { tell.append("These made room for it: \(gaveWay.joined(separator: ", ")). Ask for one again when you need it.") }
        // A new chat has its own tools and this one, nothing else the chat has gathered.
        let later = full.filter(fits), big = full.filter { !later.contains($0) }
        if !later.isEmpty {
            if budget.window >= 128_000 {
                let promised = later.filter { !retired.contains($0) }, plain = later.filter { retired.contains($0) }
                if !promised.isEmpty {
                    for n in promised where !pendingOut.contains(n) { pendingOut.append(n) }
                    marked.formUnion(promised)
                    tell.append("No room in this chat for: \(promised.joined(separator: ", ")). Caboose will make room for it from the next message on.")
                }
                if !plain.isEmpty { tell.append("No room in this chat for: \(plain.joined(separator: ", ")). Tell the user that a new chat has room for it.") }
            } else {
                tell.append("No room in this chat for: \(later.joined(separator: ", ")). Tell the user that a new chat has room for it.")
            }
        }
        if !big.isEmpty { tell.append("\(big.joined(separator: ", ")) is too big for this model's window, in any chat. Tell the user that, and that a model with a larger window could carry it.") }
        if tell.isEmpty { tell.append("Name the tools you need, from the list in the description of \(MoreTools.name).") }
        else if ready.isEmpty, full.isEmpty { tell.append("Use names from the list in the description of \(MoreTools.name). If none fits, tell the user.") }
        // All of it is for the model: a step on the screen shows none of it, see `StepText.modelMark`.
        return StepText.forModelAll(tell.joined(separator: "\n"))
    }
}

/// What a person reads for the tool of a server.
nonisolated enum ToolWords {
    /// "read_wiki_structure" and "readWikiStructure" as "Read wiki structure".
    static func plain(_ name: String) -> String { let w = split(name); return w.isEmpty ? name : w.prefix(1).uppercased() + w.dropFirst() }
    /// One short line: an approval shows it, so it must not be able to push the server's name or the values out of sight.
    static func title(_ t: MCPTool) -> String {
        let own = line(t.title).prefix(60)
        return own.isEmpty ? plain(t.name) : String(own)
    }
    /// One line for each value of a call.
    static func values(_ a: JSON) -> String {
        given(a).map { f in
            let v = f.value.text.map { time(line($0)) } ?? f.value.encoded, k = split(f.key)
            return "\(k.prefix(1).uppercased() + k.dropFirst()): \(v.count > 200 ? v.prefix(200) + "…" : v)"
        }.joined(separator: "\n")
    }
    /// The values that say something: an empty text, an empty list and a switch left off are what the call does without them.
    static func given(_ a: JSON) -> [JSON.Field] {
        (a.fields ?? []).filter { f in
            switch f.value {
            case .null: false
            case .bool(let b): b
            case .string(let s): !s.allSatisfy(\.isWhitespace)
            case .array(let l): !l.isEmpty
            case .object(let o): !o.isEmpty
            default: true
            }
        }
    }
    private static func time(_ s: String) -> String { s.wholeMatch(of: /\d{4}-\d\d-\d\d(T\d\d:\d\d(:\d\d)?)?/) == nil ? s : When.words(s) }
    private static func line(_ s: String) -> String { s.split(whereSeparator: \.isWhitespace).joined(separator: " ") }
    private static func split(_ name: String) -> String {
        name.replacing(/[_-]+/, with: " ").replacing(/([a-z0-9])([A-Z])(?=[a-z])/) { "\($0.1) \($0.2.lowercased())" }.trimmingCharacters(in: .whitespaces)
    }
}
