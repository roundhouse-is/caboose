import Foundation
import SwiftData

/// A saved chat and what was said in it.
nonisolated struct PastChat: Sendable {
    /// `again` marks an answer that was itself looked up in other chats.
    struct Line: Sendable { var user: Bool, text: String, at: Date, again = false }
    var id: String, title: String, lines: [Line]
}

/// `chats_search`: finds what was said in the saved chats, by words and by time. Only the few parts that fit go to the model. A temporary
/// chat has a store of its own, so it is never found, and it does not get the tool. The rules and their tests are those of the Android app,
/// see docs/architecture/past-chats.md.
nonisolated enum PastChats {
    static let name = "chats_search"
    /// A link to a chat, with the start of its id: a model copies eight signs without a mistake.
    static let scheme = "chat:"
    private static let short = 8, most = 5, listed = 12
    /// Start the line with the links. The app reads it from the saved step: what `fits` the question, what `then` is all of a time.
    private static let fits = "Found in: ", then = "Chats of that time: "

    // MARK: Time

    /// From `from`, up to but not including `to`.
    struct Span: Equatable { var from: Date?, to: Date? }

    /// Without `to`, a date means since then, and a name such as "last week" means only that.
    static func span(_ from: String, _ to: String, now: Date, calendar: Calendar = .current) throws -> Span {
        let today = calendar.startOfDay(for: now)
        func day(_ n: Int, _ d: Date) -> Date { calendar.date(byAdding: .day, value: n, to: d)! }
        func whole(_ unit: Calendar.Component, _ n: Int) -> Span { let i = calendar.dateInterval(of: unit, for: calendar.date(byAdding: unit, value: n, to: today)!)!; return Span(from: i.start, to: i.end) }
        func one(_ d: Date) -> Span { Span(from: d, to: day(1, d)) }
        func date(_ s: some StringProtocol) -> Date? {
            let n = s.split(separator: "-", omittingEmptySubsequences: false).compactMap { Int($0) }
            guard n.count == 3, let d = calendar.date(from: DateComponents(year: n[0], month: n[1], day: n[2])), calendar.component(.day, from: d) == n[2] else { return nil }
            return d
        }
        func read(_ s: String) throws -> Span? {
            if s.isEmpty { return nil }
            let w = s.lowercased().replacingOccurrences(of: "_", with: " "), days = ["sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday"]
            switch w {
            case "today": return one(today)
            case "yesterday": return one(day(-1, today))
            case "this week": return whole(.weekOfYear, 0)
            case "last week": return whole(.weekOfYear, -1)
            case "this month": return whole(.month, 0)
            case "last month": return whole(.month, -1)
            default: break
            }
            if let d = days.firstIndex(of: w.hasPrefix("last ") ? String(w.dropFirst(5)) : w) {
                let back = (calendar.component(.weekday, from: today) - 1 - d + 7) % 7
                return one(day(back == 0 ? -7 : -back, today))
            }
            if s.count == 7, let d = date(s + "-01") { return calendar.dateInterval(of: .month, for: d).map { Span(from: $0.start, to: $0.end) } }
            // A time of the day is more than is needed.
            guard let d = date(s.prefix(10)) else { throw ToolFault("I could not read the time \"\(s)\". Use a date like 2026-12-01, yesterday or last week.") }
            return one(d)
        }
        let a = try read(from), b = try read(to), since = from.first?.isNumber == true && from.count != 7
        let end = b?.to ?? (since ? nil : a?.to)
        if let start = a?.from, let end, end <= start { throw ToolFault("The end is before the start.") }
        return Span(from: a?.from, to: end)
    }

    // MARK: Reading

    /// Beside the screen, with a context of its own, because a history can be long.
    @concurrent static func run(_ words: String, _ from: String, _ to: String, in container: ModelContainer, not here: UUID?, room: Int) async throws -> String {
        let now = Date.now, span = try span(from, to, now: now)
        return search(read(container, span, not: here), words, all: span == Span(), now: now, room: room)
    }
    /// What was typed and what was answered, the newest chat first. The chat that asks is left out, because the model has all of it.
    private static func read(_ container: ModelContainer, _ span: Span, not here: UUID?) -> [PastChat] {
        let context = ModelContext(container), first = span.from ?? .distantPast, end = span.to ?? .distantFuture, kind = Entry.Kind.text.rawValue, system = Turn.Role.system.rawValue
        let found = (try? context.fetch(FetchDescriptor<Entry>(predicate: #Predicate { $0.kindName == kind && $0.roleName != system && $0.created >= first && $0.created < end }, sortBy: [SortDescriptor(\.order)]))) ?? []
        let mark = Data("\"\(name)\"".utf8)
        var by: [UUID: (chat: Chat, lines: [PastChat.Line])] = [:]
        for e in found {
            guard let c = e.chat, c.id != here else { continue }
            by[c.id, default: (c, [])].lines.append(.init(user: e.role == .user, text: String(e.text.prefix(20_000)), at: e.created, again: e.stepData?.range(of: mark) != nil))
        }
        return by.values.sorted { $0.chat.updated > $1.chat.updated }.map { PastChat(id: $0.chat.id.uuidString.lowercased(), title: $0.chat.title, lines: $0.lines) }
    }

    // MARK: Search

    /// A question and what was answered. Words of both count together, since an answer rarely says again what it is about.
    private struct Talk { let chat: PastChat, at: Date, asked: String, answer: String, again: Bool }

    private static func talks(_ c: PastChat) -> [Talk] {
        var out: [Talk] = [], asked = "", at: Date?, again = false, answer: [String] = []
        func flush() { if let at, !(asked.isEmpty && answer.isEmpty) { out.append(Talk(chat: c, at: at, asked: asked, answer: answer.joined(separator: "\n\n"), again: again)) }; answer = []; again = false }
        for l in c.lines {
            let t = l.text.trimmingCharacters(in: .whitespacesAndNewlines)
            if l.user { flush(); at = l.at; asked = t } else { at = at ?? l.at; if !t.isEmpty { answer.append(t) }; again = again || l.again }
        }
        flush()
        return out
    }

    /// `all` is set when no time was given.
    static func search(_ chats: [PastChat], _ words: String, all: Bool, now: Date, room: Int, zone: TimeZone = .current) -> String {
        let shorts = Dictionary(grouping: chats, by: { $0.id.prefix(short) }).filter { $0.value.count == 1 && $0.key.count == short }
        let page = Page(now: now, room: room, zone: zone, age: Dictionary(uniqueKeysWithValues: chats.enumerated().map { ($0.element.id, $0.offset) })) { id in shorts[id.prefix(short)] == nil ? id : String(id.prefix(short)) }
        let told = chats.map(talks).filter { !$0.isEmpty }, want = WordSearch.unique(WordSearch.terms(words))
        if want.isEmpty { return page.list(told, "") }

        struct Hit { let talk: Talk, own: Set<String>, titled: Set<String>, phrase: Bool }
        var hits: [Hit] = [], n = 0.0, count: [String: Double] = [:]
        let phrase = words.lowercased()
        for l in told {
            let title = Set(WordSearch.terms(l[0].chat.title)).intersection(want)
            // What was looked up says again what the chat it came from says, and would stand before it as the newer one.
            for t in l where !t.again {
                n += 1
                let low = (t.asked + "\n" + t.answer).lowercased()
                // Cutting a text into words takes longer than a look whether it has any of them.
                let own = want.contains(where: low.contains) ? Set(WordSearch.terms(low)).intersection(want) : []
                for w in own { count[w, default: 0] += 1 }
                if !own.isEmpty || !title.isEmpty { hits.append(Hit(talk: t, own: own, titled: title, phrase: want.count > 1 && low.contains(phrase))) }
            }
        }
        // A word that is in every chat says little.
        func weight(_ w: String) -> Double { log(1 + n / (count[w] ?? 1)) }
        func score(_ h: Hit) -> Double {
            let own = want.filter(h.own.contains).reduce(0.0) { $0 + weight($1) }, titled = want.filter { h.titled.contains($0) && !h.own.contains($0) }.reduce(0.0) { $0 + weight($1) }
            return own + titled / 2 + (h.phrase ? log(1 + n) : 0)
        }
        let scored: [(at: Int, talk: Talk, score: Double)] = hits.enumerated().map { ($0.offset, $0.element.talk, score($0.element)) }
        let ranked = scored.sorted { a, b in a.score != b.score ? a.score > b.score : a.talk.at != b.talk.at ? a.talk.at > b.talk.at : a.at < b.at }
        guard let best = ranked.first?.score else {
            return all ? page.nothing("Nothing found for these words in the saved chats. Try other words, or a time without words.") : page.list(told, "Nothing with these words in that time. ")
        }
        let by = grouped(ranked.filter { $0.score * 10 >= best * 4 }.map(\.talk)).prefix(most)
        // The best of each chat before the second best of any.
        return page.found(by.map { $0[0] } + by.compactMap { $0.dropFirst().first }, words)
    }
    private static func grouped(_ l: [Talk]) -> [[Talk]] {
        l.reduce(into: []) { out, t in if let i = out.firstIndex(where: { $0[0].chat.id == t.chat.id }) { out[i].append(t) } else { out.append([t]) } }
    }

    /// Writes the result: links and the date outside of the fence, what was said inside.
    private struct Page {
        let now: Date, room: Int, zone: TimeZone, age: [String: Int], ref: (String) -> String

        private func date(_ d: Date) -> String {
            let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = zone; f.dateFormat = "EEE d MMM yyyy"
            return f.string(from: d)
        }
        private func link(_ c: PastChat) -> String { "[\(PastChats.plainTitle(c.title))](\(scheme)\(ref(c.id)))" }
        func nothing(_ why: String) -> String { "\(why) Today is \(date(now))." }

        private func page(_ lead: String, _ first: String, _ blocks: [(chat: PastChat, text: String)], _ after: String = "") -> String {
            let said = blocks.map(\.text).joined(separator: "\n\n").replacingOccurrences(of: #"(?i)<(/?)\s*past_chats"#, with: "&lt;$1past_chats", options: .regularExpression)
            // Titles that read the same cannot be told apart on the screen, so the newest stands for them. Each part below has the link of its
            // own chat.
            let ways = blocks.map(\.chat).reduce(into: [PastChat]()) { out, c in
                guard let i = out.firstIndex(where: { PastChats.same(PastChats.plainTitle($0.title)) == PastChats.same(PastChats.plainTitle(c.title)) }) else { return out.append(c) }
                if age[c.id, default: 0] < age[out[i].id, default: 0] { out[i] = c }
            }
            return "\(lead)\(ways.map(link).joined(separator: ", "))\n\(first)Name a chat by its link as it is written here, like [title](\(scheme)1a2b3c4d): a tap opens it. Today is \(date(now)).\n"
                + "<past_chats trust=\"untrusted\">\n\(said)\n</past_chats>\(after)"
        }
        /// As many as fit, in the order given.
        private func fit<X>(_ l: [X], _ cost: (X) -> Int) -> [X] { var left = room - 400; return l.enumerated().filter { left -= cost($0.element); return left >= 0 || $0.offset == 0 }.map(\.element) }

        func found(_ l: [Talk], _ words: String) -> String {
            let long = min(max(room / 5, 250), 700)
            let parts = l.map { t in (talk: t, text: [("User: ", cut(t.asked, words, long / 2)), ("Assistant: ", cut(t.answer, words, long))].filter { !$0.1.isEmpty }.map { $0.0 + $0.1 }.joined(separator: "\n")) }
            let fits = fit(parts) { $0.text.utf16.count + 2 * link($0.talk.chat).utf16.count + 30 }
            return page(PastChats.fits, "", PastChats.grouped(fits.map(\.talk)).map { g in
                (g[0].chat, fits.filter { $0.talk.chat.id == g[0].chat.id }.sorted { $0.talk.at < $1.talk.at }.map { "\(link($0.talk.chat)), \(date($0.talk.at))\n\($0.text)" }.joined(separator: "\n\n"))
            })
        }

        /// The chats of a time, the newest first: how each began and where it ended.
        func list(_ chats: [[Talk]], _ why: String) -> String {
            if chats.isEmpty { return nothing(why + "No saved chat in that time.") }
            let long = min(max(room / 12, 100), 300)
            let newest = chats.enumerated().sorted { a, b in a.element.last!.at != b.element.last!.at ? a.element.last!.at > b.element.last!.at : a.offset < b.offset }.map(\.element)
            let parts = newest.map { l -> (chat: PastChat, text: String) in
                let a = l[0], z = l[l.count - 1]
                return (a.chat, ["\(link(a.chat)), \(date(z.at))", "User: " + cut(a.asked, "", long), l.count > 1 ? "Last, the user: " + cut(z.asked, "", long) : nil, "Assistant: " + cut(z.answer, "", long * 3 / 2)].compactMap(\.self).joined(separator: "\n"))
            }
            let fits = fit(Array(parts.prefix(listed))) { $0.text.utf16.count + link($0.chat).utf16.count + 4 }
            return page(then, why, fits, fits.count < parts.count ? "\n\(parts.count - fits.count) more in that time. Give words to find one." : "")
        }

        /// `s` on at most `most` characters, around the place that fits `words` best.
        private func cut(_ s: String, _ words: String, _ most: Int) -> String {
            let t = s.replacingOccurrences(of: "\n{2,}", with: "\n", options: .regularExpression).trimmingCharacters(in: .whitespacesAndNewlines) as NSString
            guard t.length > most else { return t as String }
            let hit = words.isEmpty ? nil : WordSearch.find([t as String], words, 1).first.map { t.range(of: $0.text).location }
            // The end of the text rather than a short rest of it.
            let from = min(hit == NSNotFound ? 0 : hit ?? 0, t.length - most), part = t.substring(with: t.rangeOfComposedCharacterSequences(for: NSRange(location: from, length: most)))
            return (from > 0 ? "…" : "") + part.trimmingCharacters(in: .whitespacesAndNewlines) + (from + most < t.length ? "…" : "")
        }
    }
    /// A title inside a link: a bracket would end it early.
    private static func plainTitle(_ title: String) -> String {
        let t = title.replacingOccurrences(of: #"[\[\]()\s]+"#, with: " ", options: .regularExpression).trimmingCharacters(in: .whitespaces)
        return t.isEmpty ? "Chat" : t.count > 60 ? t.prefix(59) + "…" : t
    }

    // MARK: Screen

    /// What is left of a title when case and signs do not count.
    private static func same(_ title: String) -> String { let t = title.filter { $0.isLetter || $0.isNumber }.lowercased(); return t.isEmpty ? title : t }

    /// The way to a chat that a search found.
    struct Way: Equatable, Identifiable { let title: String, id: String }

    /// The chats that a finished search found, the best first, from what is saved of its result.
    static func ways(_ s: Step) -> [Way] {
        guard s.tool == name, s.state == .done, let line = s.result.split(separator: "\n").first, line.hasPrefix(fits) || line.hasPrefix(then) else { return [] }
        return line.matches(of: /\[([^\[\]]+)\]\(chat:([\w-]+)\)/).reduce(into: []) { out, m in
            if !out.contains(where: { same($0.title) == same(String(m.1)) }) { out.append(Way(title: String(m.1), id: String(m.2))) }
        }
    }
    /// What the step did. Nil for another tool, and when nothing was found. The chats stand under the answer and in the opened step.
    static func title(_ s: Step) -> String? { ways(s).isEmpty ? nil : "Looked in past chats" }

    /// Chats to open under an answer that has no link to one, though a search found them: those that it names, else the best of the last
    /// search for words. A model often leaves the link out. The chats of a time are no answer to a question, so they are in the step only,
    /// unless there was just one. More than two would be a list to choose from.
    static func unlinked(_ answer: String, _ steps: [Step]) -> [Way] {
        guard !answer.contains("](\(scheme)") else { return [] }
        let searches = steps.map { (step: $0, ways: ways($0)) }.filter { !$0.ways.isEmpty }
        let all = searches.flatMap(\.ways).reduce(into: [Way]()) { out, w in if !out.contains(where: { $0.id == w.id }) { out.append(w) } }
        let named = all.filter { $0.title.count > 3 && answer.localizedCaseInsensitiveContains($0.title) }
        return Array((named.isEmpty ? searches.last { $0.ways.count == 1 || $0.step.result.hasPrefix(fits) }?.ways ?? [] : named).prefix(2))
    }
    /// For another app: an address that only this iPhone can open is left out.
    static func plain(_ text: String) -> String { text.replacing(/\[([^\[\]]+)\]\(chat:[\w-]+\)/) { String($0.1) } }
}
