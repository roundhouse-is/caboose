import Foundation

/// One thing of About me, free of the store.
nonisolated struct AboutThing: Sendable, Equatable, Identifiable {
    var id = UUID(), text = "", learned = true, pinned = false, never = false, neverAt: Date?
    var topic = "", chat: UUID?, said = false, saved = false, created = Date.distantPast
    /// Of a thing that was counted, see `Insights`.
    var key = "", counted = "", fresh = false, found = false
}

/// The rules of About me: what goes along with a chat, what may be kept and how a thing says where it comes from. Pure, and the same as on
/// Android: both run the cases of `about-me.json`. See docs/design/about-me.md.
nonisolated enum AboutMe {
    static let title = "About me", other = "other"
    /// The parts of the page in their order. A thing that nobody sorted stands under the last.
    static let topics = [("travel", "Travel"), ("food", "Food"), ("shopping", "Shopping"), ("home", "Home"), (other, "Other")]
    static func name(_ topic: String) -> String { topics.first { $0.0 == topic }?.1 ?? "Other" }
    static let topicParam = "travel, food, shopping, home or other"
    /// The topic of the things of Always pack. They are on the packing list of each trip and never in the fixed start of a chat, so they stand on
    /// a page of their own and not among `topics`.
    static let pack = "pack", alwaysPack = "Always pack"
    static func packs(_ m: AboutThing) -> Bool { topic(m.topic) == pack }
    static func topic(_ t: String) -> String {
        let t = t.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return t == pack || topics.contains { $0.0 == t } ? t : ""
    }

    enum Lever: String, CaseIterable, Identifiable { case always = "Always", fits = "When it fits", never = "Never"; var id: String { rawValue } }
    static func lever(_ m: AboutThing) -> Lever { m.never ? .never : m.pinned ? .always : .fits }
    /// `now`: when it was turned down. A thing keeps its day while it stays under Not for me.
    static func set(_ m: AboutThing, _ l: Lever, _ now: Date) -> AboutThing {
        var m = m
        m.neverAt = l != .never ? nil : m.never ? m.neverAt : now
        m.pinned = l == .always; m.never = l == .never; m.fresh = false
        return m
    }

    /// How much of a thing goes along: in the fixed start of a chat, and at the end of a message.
    private static let start = 200, end = 160, known = "\nKnown about the user:\n"
    private static func dotless(_ s: String) -> String { var s = s; while s.hasSuffix(".") { s.removeLast() }; return s }
    static func atEnd(_ t: String) -> String { dotless(t.replacingOccurrences(of: "\n", with: " ").prefix(end).trimmingCharacters(in: .whitespaces)) }

    /// The words that go along. What was counted says its numbers too, as an answer needs them.
    static func words(_ m: AboutThing) -> String {
        guard m.found else { return m.text }
        let c = Insights.counted(m)
        return (c.map { $0.until.isEmpty ? "" : "Until \($0.day): " } ?? "") + [m.text, c?.line].compactMap(\.self).joined(separator: ". ")
    }
    /// Whether `told` is what was counted in `m`, maybe with older numbers.
    private static func same(_ m: AboutThing, _ told: String) -> Bool { m.found && (told == m.text || told.hasPrefix(m.text + ". ")) }
    /// What the person said goes before what was counted.
    private static func ownFirst(_ l: [AboutThing]) -> [AboutThing] { l.filter { !$0.found } + l.filter(\.found) }

    // MARK: What goes along

    private static func newest(_ a: AboutThing, _ b: AboutThing) -> Bool { a.created > b.created }
    /// What the fixed start of a new chat holds, newest first and at most `room`: what counts always. `tells` is false where no decision
    /// model can say when a thing fits. Then what counts when it fits goes in as well, as every memory did before there was a choice.
    static func start(_ all: [AboutThing], room: Int, tells: Bool) -> [AboutThing] {
        let live = all.filter { !$0.never && !packs($0) }.sorted(by: newest), first = live.filter(\.pinned)
        return Array((tells ? first : first + ownFirst(live.filter { !$0.pinned })).prefix(room))
    }
    /// What a chat was told and what was taken back, in order, read from the `ends` of its messages. The things stand between "; ", also the
    /// first and the last, so that "Likes tea" is not found in "Likes tea with milk".
    private static func heard(_ ends: String) -> [(told: Bool, things: String)] {
        ends.matches(of: /(Also known|No longer counts for the user, do not use it): (.*?)\.(?= No longer counts for the user, do not use it: | The user turned (?:off|on again) what you know| Write the reply, cards|\]|\n|$)/)
            .map { ($0.output.1 == "Also known", "; \($0.output.2); ") }
    }
    /// What a message may still bring. The model reads the fixed start and the `ends` of the earlier messages again, so what it was told there
    /// is not told twice. The last word counts: what was taken back and counts again is told again.
    static func waiting(_ all: [AboutThing], start s: String, ends: String) -> [AboutThing] {
        let h = heard(ends), all = all.filter { !$0.never }, first = (s + "\n").range(of: known, options: .backwards).map { "\n" + (s + "\n")[$0.upperBound...] } ?? ""
        return all.filter { m in !(h.last { $0.things.contains("; \(atEnd(words(m))); ") }?.told ?? first.contains("\n- \(words(m).prefix(start))\n")) }.sorted(by: newest)
    }

    private static let fitAt = 0.5
    /// Goes along with every message. A thing to pack goes along when the question is about packing.
    private static func always(_ m: AboutThing) -> Bool { m.pinned && !packs(m) }
    /// One question for each topic that has something. A thing gets its own when it is under no topic, or when its topic has more than the `room`.
    static func questions(_ waiting: [AboutThing], room: Int) -> [Question] {
        let fits = waiting.filter { !always($0) }, count = Dictionary(grouping: fits, by: \.topic).mapValues(\.count)
        return (topics.map(\.0) + [pack]).compactMap { t in asks[t].flatMap { ask in fits.contains { $0.topic == t } ? Question(name: "topic:\(t)", words: ask) : nil } }
            + fits.filter { asks[$0.topic] == nil || count[$0.topic, default: 0] > room }.map { Question(name: "thing:\($0.id)", words: "Would a good answer to this message take into account that this is true of the user: \"\(words($0).prefix(end))\"?") }
    }
    private static let asks = [
        "travel": "Is this message about a trip, getting somewhere, a ticket, a place to stay or a place to go to?",
        "food": "Is this message about food, drink, cooking or a place to eat?",
        "shopping": "Is this message about something to buy, wear or give?",
        "home": "Is this message about where the user lives, their home, their area or things in it?",
        pack: "Is this message about packing, or about what to take along on a trip?"]
    /// Which of `waiting` the decision model finds fitting, by itself or by its topic, and how well. Nil when it said nothing that can be read.
    static func fitting(_ waiting: [AboutThing], _ said: Scored) -> [UUID: Double]? {
        guard case .of = said else { return nil }
        return waiting.reduce(into: [:]) { all, m in
            let own = said.chance("thing:\(m.id)"), topic = said.chance("topic:\(m.topic)")
            if !always(m), max(own ?? 0, topic ?? 0) >= fitAt { all[m.id] = own ?? topic }
        }
    }
    /// What goes with this message. What counts always goes without a question. Of the rest go those that share a word with it and those in
    /// `fit`, at most as many as the start of a chat takes, what fits best first. When nobody could say what fits, `fit` is nil and the newest go
    /// along too, so that a thing is rather once too often there than missing.
    static func along(_ waiting: [AboutThing], _ text: String, fit: [UUID: Double]?, room: Int) -> [AboutThing] {
        let rest = ownFirst(waiting.filter { !always($0) }), said = Prompt.words(text)
        func shares(_ m: AboutThing) -> Bool { let w = Prompt.words(m.text); return !(m.found ? w.subtracting(usual) : w).isDisjoint(with: said) }
        let near = rest.filter(shares), others = rest.filter { !shares($0) }, first = waiting.filter(always).prefix(room)
        guard let fit else { return Array(first) + (near + others.filter { !packs($0) }).prefix(room) }
        let ranked = near.map { ($0, max(fit[$0.id] ?? 0, fitAt)) } + others.compactMap { m in fit[m.id].map { (m, $0) } }
        // The first of two that fit as well stays first.
        return Array(first) + ranked.enumerated().sorted { ($1.element.1, $0.offset) < ($0.element.1, $1.offset) }.prefix(room).map(\.element.0)
    }

    /// Words of the sentences in `Insights` that say nothing about the subject.
    private static let usual: Set<String> = ["cost", "costs", "less", "when", "early", "more", "month", "since", "after", "before", "start", "pay", "until"]

    /// What the fixed start or an earlier message names and what no longer counts, because it was turned down, changed or deleted. What was counted
    /// and still holds with new numbers counts. The start itself never changes.
    static func gone(_ all: [AboutThing], start s: String, ends: String) -> [String] {
        var rest = s + "\n"
        if rest.contains(known) { for l in all.filter({ !$0.never }).map({ "- \(words($0).prefix(start))\n" }).sorted(by: { $0.count > $1.count }) { rest = rest.replacingOccurrences(of: l, with: "") } }
        let after = rest.range(of: known, options: .backwards).map { String(rest[$0.upperBound...]) } ?? ""
        let named = (after.range(of: "\n\n").map { String(after[..<$0.lowerBound]) } ?? after).components(separatedBy: "\n").filter { $0.hasPrefix("- ") }.map { String($0.dropFirst(2)) }
        let live = Set(all.filter { !$0.never }.map { atEnd(words($0)) }), holds = all.filter { !$0.never && Insights.counted($0)?.until.isEmpty == true }
        let told = heard(ends).filter(\.told).flatMap { h in live.reduce(h.things) { $0.replacingOccurrences(of: "; \($1); ", with: "; ") }.components(separatedBy: "; ") }
        return (named + told).map(atEnd).filter { t in !t.isEmpty && !live.contains(t) && !holds.contains { same($0, t) } }
            .reduce(into: []) { if !$0.contains($1) { $0.append($1) } }
    }
    static func goneLine(_ gone: [String]) -> String { gone.isEmpty ? "" : "No longer counts for the user, do not use it: \(gone.joined(separator: "; "))." }
    static let offLine = "The user turned off what you know about them: do not use what is listed as known about the user."
    static let onLine = "The user turned on again what you know about them: what is listed as known about the user counts again."
    /// Said once when it is on again and the last word was `offLine`.
    static func onLine(ends: String) -> String {
        guard let off = ends.range(of: offLine, options: .backwards) else { return "" }
        return ends[off.upperBound...].contains(onLine) ? "" : onLine
    }
    static func offLine(start: String, ends: String) -> String { (start + "\n").contains(known) || ends.contains("Also known: ") ? offLine : "" }

    /// The things of `all` that went along with one message, read from its `end`.
    static func sent(_ all: [AboutThing], _ end: String) -> [AboutThing] {
        let told = heard(end).filter(\.told).map(\.things).joined()
        return told.isEmpty ? [] : all.filter { m in told.contains("; \(atEnd(words(m))); ") || told.components(separatedBy: "; ").contains { same(m, $0) } }
    }
    static func sentLine(_ n: Int) -> String { "From About me: \(n) \(n == 1 ? "thing" : "things")" }

    // MARK: What may be kept

    enum Same: String { case yes = "Yes", no = "No", unsure = "Unsure", silent = "Silent" }
    enum Verdict: String { case keep = "Keep", back = "Back", refuse = "Refuse" }
    static func same(_ p: Double?) -> Same { p.map { $0 >= 0.5 ? .yes : $0 <= 0.2 ? .no : .unsure } ?? .silent }
    /// Whether a fact from a chat is kept. `asked`: the person asked to remember it, which always wins and brings a thing back that says the
    /// same. `forgot`: something from this chat was deleted. Its words are gone, so nothing can be compared with them, and the chat keeps
    /// nothing more by itself. `none`: nothing was turned down. `near`: it was turned down in this chat, or shares a word, for when no model
    /// could say whether it is the `same`.
    static func verdict(_ same: Same, asked: Bool, forgot: Bool, none: Bool, near: Bool) -> Verdict {
        if asked { return !none && same == .yes ? .back : .keep }
        if forgot { return .refuse }
        if none || same == .no { return .keep }
        return same == .silent && !near ? .keep : .refuse
    }
    static func near(_ fact: String, chat: UUID?, _ turned: [AboutThing]) -> Bool {
        let w = facts(fact)
        return turned.contains { chat != nil && $0.chat == chat || !facts($0.text).isDisjoint(with: w) }
    }
    static func flat(_ s: String) -> String {
        s.trimmingCharacters(in: .whitespacesAndNewlines).replacing(/[.!]+$/, with: "").split(whereSeparator: \.isWhitespace).joined(separator: " ").lowercased()
    }
    /// Words that a model puts around a fact, which say nothing about where it comes from.
    private static let around: Set<String> = ["user", "users", "their", "they", "likes", "prefers", "wants", "always", "usually", "that", "with", "this", "when", "from", "have", "does"]
    private static func facts(_ s: String) -> Set<String> { Prompt.words(s).subtracting(around) }
    /// Without a model that can say it: at least half of the words of `fact` stand in what the person wrote.
    static func saidIn(_ fact: String, _ message: String) -> Bool {
        let w = facts(fact)
        return !w.isEmpty && w.intersection(Prompt.words(message)).count * 2 >= w.count
    }

    static let refused = "Not kept: the user turned this down before. Do not save it again unless they ask to remember it."
    static let forgot = "Not kept: the user deleted something from About me in this chat. Save something from it only when they ask to remember it."
    static let secret = "Not kept: this chat is about private notes, and About me goes with every chat."
    static let off = "Not kept: About me is turned off. The user can turn it on in About me."
    /// The fact is not the person's, see `Outside`. It is no error: the app asks them under the answer.
    static func offered(_ from: String) -> String { "\(unkeptWord) yet: it is from \(from), and the user did not say it here or ask to remember it. The app asks them under your answer whether to keep it. Do not say that it is kept, noted or saved, and do not ask about it." }
    private static let unkeptWord = "Not kept"
    /// Whether a call of `tool` ended without anything kept, so that an answer that says otherwise is wrong. `told` is what the model or the step got.
    static func unkept(_ tool: String, _ told: String) -> Bool { tool == "memory_save" && told.hasPrefix(unkeptWord) }
    static let already = "Already in About me: ", kept = "Kept in About me on this phone: "

    // MARK: Words on the page

    static func day(_ at: Date) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_GB"); f.dateFormat = Calendar.current.isDate(at, equalTo: .now, toGranularity: .year) ? "d MMM" : "d MMM yyyy"
        return f.string(from: at).replacingOccurrences(of: " ", with: "\u{00A0}")
    }
    /// Where a thing comes from. Only what goes back to words of the person is called said.
    static func proof(_ m: AboutThing, day: String? = nil) -> String {
        if m.found { return Insights.counted(m).map { $0.until.isEmpty ? $0.proof : "Counted until \($0.day)" } ?? "Counted on this phone" }
        let day = day ?? Self.day(m.created)
        if !m.learned { return m.saved ? "Saved from an answer on \(day)" : "You added this on \(day)" }
        return m.said ? "You said this on \(day)" : "From a chat on \(day)"
    }
    /// What a lever really does. `tells`: a decision model can say when a thing fits. `room`: how many things the fixed start of a chat takes.
    /// `out`: this one is not among them, see `start`.
    static func does(_ l: Lever, tells: Bool, room: Int = 0, out: Bool = false) -> String {
        let s = switch l {
        case .always: "Goes along in every new chat, and in an open one with your next message."
        case .never: "Caboose leaves it out and does not bring it up again."
        case .fits: tells ? "Goes along when your question is about it, or when Caboose cannot tell." : "Goes along in every new chat, because your server has no model that can tell when it fits."
        }
        return s + (out && l != .never && (l == .always || !tells) ? " But your chat model has room for \(room) things at the start of a chat, and this one is older. It goes along when your question shares a word with it." : "")
    }
    static func notForMe(things: Int, places: Int) -> String {
        [things > 0 ? "\(things) \(things == 1 ? "thing" : "things")" : nil, places > 0 ? "\(places) \(places == 1 ? "place" : "places")" : nil].compactMap(\.self).joined(separator: ", ")
    }
    /// The things of a topic in the order of the page: what counts always first, then the newest.
    static func parts(_ all: [AboutThing]) -> [(topic: String, things: [AboutThing])] {
        let live = all.filter { !$0.never }.sorted(by: newest), by = Dictionary(grouping: live.filter(\.pinned) + live.filter { !$0.pinned }) { let t = topic($0.topic); return t.isEmpty ? other : t }
        return topics.compactMap { t in by[t.0].map { (t.0, $0) } }
    }
    /// What is under Always pack: what is on every list first, then in the order in which it came.
    static func packing(_ all: [AboutThing]) -> [AboutThing] {
        let l = all.filter { !$0.never && packs($0) }.sorted { $0.created < $1.created }
        return l.filter(\.pinned) + l.filter { !$0.pinned }
    }
    /// What a lever says of a thing of Always pack.
    static func packs(_ l: Lever) -> String {
        switch l {
        case .always: "On the list of every trip."
        case .never: "On no list."
        case .fits: "On the list of each trip under Maybe for this trip. You decide each time."
        }
    }
    /// All of it as plain text, for Save as a file.
    static func file(_ all: [AboutThing], day: (Date) -> String = AboutMe.day) -> String {
        func line(_ m: AboutThing) -> String { "- \(words(m)) (\(m.pinned ? "\(Lever.always.rawValue). " : "")\(proof(m, day: day(m.created))))\n" }
        var out = title + "\n"
        for p in parts(all) { out += "\n\(name(p.topic))\n" + p.things.map(line).joined() }
        let packing = packing(all)
        if !packing.isEmpty { out += "\n\(alwaysPack)\n" + packing.map(line).joined() }
        let never = all.filter(\.never).sorted(by: newest)
        if !never.isEmpty { out += "\nNot for me\n" + never.map(line).joined() }
        return out.replacingOccurrences(of: "\u{00A0}", with: " ")
    }
}
