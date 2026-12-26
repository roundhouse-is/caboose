import Foundation
import SwiftData

/// A saved chat and what was said in it.
nonisolated struct PastChat: Sendable {
    /// `again` marks an answer that was itself looked up in other chats.
    struct Line: Sendable { var user: Bool, text: String, at: Date, again = false, id = UUID() }
    /// The newest text of a document that was written in it.
    struct Paper: Sendable { var name: String, text: String, at: Date }
    var id: String, title: String, lines: [Line], papers: [Paper] = []
}

/// `chats_search`: finds what was said in the saved chats, by words and by time. Only the few parts that fit go to the model. A temporary
/// chat has a store of its own, so it is never found, and it does not get the tool. The rules and their tests are those of the Android app,
/// see docs/architecture/past-chats.md.
nonisolated enum PastChats {
    static let name = "chats_search"
    /// A link to a chat, with the start of its id: a model copies eight signs without a mistake.
    static let scheme = "chat:"
    private static let opens = "<past_chats trust=\"untrusted\">", closes = "</past_chats>"
    /// For the screen: `s` without the fence. One in the text of a chat was made harmless, so those found are ours.
    static func unfenced(_ s: String) -> String {
        s.replacingOccurrences(of: opens + "\n", with: "").replacingOccurrences(of: "\n" + closes, with: "").replacingOccurrences(of: opens, with: "").replacingOccurrences(of: closes, with: "")
    }
    private static let short = 8, most = 5, listed = 12
    /// Start the line with the links. The app reads it from the saved step: what `fits` the question, what `then` is all of a time.
    private static let fits = "Found in: ", then = "Chats of that time: "
    /// No chat has the words. There is always a nearest one, so it may be no find at all.
    private static let nearest = "Nearest in meaning: "

    /// What the user agreed with somebody stands in their mail, so a search here is not the end of the look. The hit
    /// is often only an earlier question of the user.
    static func mailToo(_ result: String) -> String { result.replacingOccurrences(of: " " + otherWords, with: "") + StepText.forModel(tooMail) }
    private static let otherWords = "Try other words, or a time without words."
    private static let tooMail = "If the answer is not here, it may have come by mail. Then call email_search now, before you search here again and before you ask the user."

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
            case "today", "now": return one(today)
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
    @concurrent static func run(_ words: String, _ from: String, _ to: String, in container: ModelContainer, not here: UUID?, hidden: Set<UUID> = [], room: Int, like: Meanings.Asked? = nil) async throws -> String {
        let now = Date.now, span = try span(from, to, now: now)
        let context = ModelContext(container)
        return search(read(context, span, not: here).filter { c in !hidden.contains { $0.uuidString.lowercased() == c.id } }, words, all: span == Span(), now: now, room: room, like: like.map { Meanings.rate($0, context) })
    }
    /// What is compared by meaning of each question with its answers: the title, the question and the start of the answer.
    static func texts(_ context: ModelContext) -> [(about: Subject, words: String)] {
        read(context, Span(), not: nil).flatMap { c in texts(talks(c)).map { (Subject(kind: .talk, id: $0.key, chat: UUID(uuidString: c.id)), $0.value) } }
    }
    private static func texts(_ l: [Talk]) -> [UUID: String] {
        Dictionary(l.filter { !$0.again && !$0.paper }.map { t in (t.id, String("\(t.chat.title)\n\(t.asked.prefix(Meanings.text / 2))\n\(t.answer)".prefix(Meanings.text))) }) { a, _ in a }
    }
    /// Says how near texts are to what was asked, by the id of their first message. One without numbers is left out.
    typealias Rate = ([UUID: String]) -> [UUID: Double]

    /// What was typed and what was answered, the newest chat first. The chat that asks is left out, because the model has all of it.
    private static func read(_ context: ModelContext, _ span: Span, not here: UUID?) -> [PastChat] {
        let first = span.from ?? .distantPast, end = span.to ?? .distantFuture, kind = Entry.Kind.text.rawValue, system = Turn.Role.system.rawValue
        let found = (try? context.fetch(FetchDescriptor<Entry>(predicate: #Predicate { $0.kindName == kind && $0.roleName != system && $0.created >= first && $0.created < end }, sortBy: [SortDescriptor(\.order)]))) ?? []
        let mark = Data("\"\(name)\"".utf8)
        var by: [UUID: (chat: Chat, lines: [PastChat.Line], papers: [PastChat.Paper])] = [:]
        for e in found {
            guard let c = e.chat, c.id != here else { continue }
            by[c.id, default: (c, [], [])].lines.append(.init(user: e.role == .user, text: String(e.text.prefix(20_000)) + e.files.filter { !$0.gone }.map { "\n[attached: \($0.name)]" }.joined(), at: e.created, again: e.stepData?.range(of: mark) != nil, id: e.id))
        }
        for d in (try? context.fetch(FetchDescriptor<Document>(predicate: #Predicate { $0.changed >= first && $0.changed < end }, sortBy: [SortDescriptor(\.created)]))) ?? [] {
            guard let c = d.chat, c.id != here, let v = d.newest else { continue }
            by[c.id, default: (c, [], [])].papers.append(.init(name: d.name, text: String(d.kind.words(v.text).prefix(60_000)), at: d.changed))
        }
        return by.values.sorted { $0.chat.changed > $1.chat.changed }.map { PastChat(id: $0.chat.id.uuidString.lowercased(), title: $0.chat.title, lines: $0.lines, papers: $0.papers) }
    }

    // MARK: Search

    /// A question and what was answered. Words of both count together, since an answer rarely says again what it is about.
    private struct Talk {
        /// Of its first message.
        let id: UUID, chat: PastChat, at: Date, asked: String, answer: String, again: Bool
        /// The answer is the text of a document and `asked` its name.
        var paper = false
    }

    private static func talks(_ c: PastChat) -> [Talk] {
        var out: [Talk] = [], asked = "", at: Date?, id = UUID(), again = false, answer: [String] = []
        func flush() { if let at, !(asked.isEmpty && answer.isEmpty) { out.append(Talk(id: id, chat: c, at: at, asked: asked, answer: answer.joined(separator: "\n\n"), again: again)) }; answer = []; again = false }
        for l in c.lines {
            let t = l.text.trimmingCharacters(in: .whitespacesAndNewlines)
            if l.user { flush(); at = l.at; id = l.id; asked = t } else { if at == nil { at = l.at; id = l.id }; if !t.isEmpty { answer.append(t) }; again = again || l.again }
        }
        flush()
        // A document made of an answer would be found twice.
        let said = Set(c.lines.map { $0.text.trimmingCharacters(in: .whitespacesAndNewlines).prefix(2_000) })
        return out + c.papers.compactMap { p in
            let t = p.text.trimmingCharacters(in: .whitespacesAndNewlines)
            return said.contains(t.prefix(2_000)) ? nil : Talk(id: UUID(), chat: c, at: p.at, asked: p.name, answer: t, again: false, paper: true)
        }
    }

    /// `all` is set when no time was given. `like` rates by meaning, see `Meanings.rate`.
    static func search(_ chats: [PastChat], _ words: String, all: Bool, now: Date, room: Int, zone: TimeZone = .current, like: Rate? = nil) -> String {
        let shorts = Dictionary(grouping: chats, by: { $0.id.prefix(short) }).filter { $0.value.count == 1 && $0.key.count == short }
        let page = Page(now: now, room: room, zone: zone, age: Dictionary(uniqueKeysWithValues: chats.enumerated().map { ($0.element.id, $0.offset) })) { id in shorts[id.prefix(short)] == nil ? id : String(id.prefix(short)) }
        let told = chats.map(talks).filter { !$0.isEmpty }, want = WordSearch.unique(WordSearch.terms(words))
        if want.isEmpty { return page.list(told, "") }

        struct Hit { let talk: Talk, own: Set<String>, titled: Set<String>, phrase: Bool }
        var hits: [Hit] = [], alike: [(talk: Talk, near: Double)] = [], n = 0.0, count: [String: Double] = [:]
        let phrase = words.lowercased()
        for l in told {
            let title = Set(WordSearch.terms(l[0].chat.title)).intersection(want)
            if let like, case let rated = like(texts(l)) { alike += l.compactMap { t in rated[t.id].map { (t, $0) } } }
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
        let best = ranked.first?.score ?? 0, byWords = grouped(ranked.filter { $0.score * 10 >= best * 4 }.map(\.talk)).prefix(most)
        let byMeaning = grouped(alike.enumerated().sorted { ($1.element.near, $0.offset) < ($0.element.near, $1.offset) }.map(\.element.talk)).prefix(3).map { Array($0.prefix(1)) }
        if byWords.isEmpty, byMeaning.isEmpty {
            return all ? page.nothing("Nothing found for these words in the saved chats. \(otherWords)") : page.list(told, "Nothing with these words in that time. ")
        }
        // The two ratings have no common scale, so only the places count: a chat that both found comes first, then the first of each.
        var place: [String: Double] = [:]
        for way in [Array(byWords), byMeaning] { for (i, l) in way.enumerated() { place[l[0].chat.id, default: 0] += 1 / Double(60 + i) } }
        let both = grouped((byWords + byMeaning).flatMap(\.self)).enumerated().sorted { a, b in (place[b.element[0].chat.id]!, a.offset) < (place[a.element[0].chat.id]!, b.offset) }
        let by = both.prefix(most).map { $0.element.reduce(into: [Talk]()) { out, t in if !out.contains(where: { $0.id == t.id }) { out.append(t) } } }
        // The best of each chat before the second best of any.
        return page.found(by.map { $0[0] } + by.compactMap { $0.dropFirst().first }, words, near: byWords.isEmpty)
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

        func found(_ l: [Talk], _ words: String, near: Bool) -> String {
            let long = min(max(room / 5, 250), 700)
            let parts = l.map { t in (talk: t, text: t.paper ? "Document \"\(t.asked)\": " + cut(t.answer, words, long) : [("User: ", cut(t.asked, words, long / 2)), ("Assistant: ", cut(t.answer, words, long))].filter { !$0.1.isEmpty }.map { $0.0 + $0.1 }.joined(separator: "\n")) }
            let fits = fit(parts) { $0.text.utf16.count + 2 * link($0.talk.chat).utf16.count + 30 }
            return page(near ? PastChats.nearest : PastChats.fits, near ? "No chat has these words. These may be about something else, so check before you use one. " : "", PastChats.grouped(fits.map(\.talk)).map { g in
                (g[0].chat, fits.filter { $0.talk.chat.id == g[0].chat.id }.sorted { $0.talk.at < $1.talk.at }.map { "\(link($0.talk.chat)), \(date($0.talk.at))\n\($0.text)" }.joined(separator: "\n\n"))
            })
        }

        /// The chats of a time, the newest first: how each began and where it ended.
        func list(_ all: [[Talk]], _ why: String) -> String {
            let chats = all.map { $0.filter { !$0.paper } }.filter { !$0.isEmpty }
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
        guard s.tool == name, s.state == .done, let line = s.result.split(separator: "\n").first, [fits, then, nearest].contains(where: line.hasPrefix) else { return [] }
        return line.matches(of: /\[([^\[\]]+)\]\(chat:([\w-]+)\)/).reduce(into: []) { out, m in
            if !out.contains(where: { same($0.title) == same(String(m.1)) }) { out.append(Way(title: String(m.1), id: String(m.2))) }
        }
    }
    /// What the step did. Nil for another tool, and when nothing was found. The chats stand under the answer and in the opened step.
    static func title(_ s: Step) -> String? { ways(s).isEmpty ? nil : "Looked in past chats" }

    /// Chats to open under an answer that has no link to one, though a search found them: those that it names, else the best of the last
    /// search for words. A model often leaves the link out. The chats of a time are no answer to a question, so they are in the step only,
    /// unless there was just one. Nor are those that are only near in meaning. More than two would be a list to choose from.
    static func unlinked(_ answer: String, _ steps: [Step]) -> [Way] {
        guard !answer.contains("](\(scheme)") else { return [] }
        let searches = steps.map { (step: $0, ways: ways($0)) }.filter { !$0.ways.isEmpty }
        let all = searches.flatMap(\.ways).reduce(into: [Way]()) { out, w in if !out.contains(where: { $0.id == w.id }) { out.append(w) } }
        let named = all.filter { $0.title.count > 3 && answer.localizedCaseInsensitiveContains($0.title) }
        return Array((named.isEmpty ? searches.last { $0.step.result.hasPrefix(fits) || $0.ways.count == 1 && $0.step.result.hasPrefix(then) }?.ways ?? [] : named).prefix(2))
    }
    /// For another app: an address that only this iPhone can open is left out.
    static func plain(_ text: String) -> String { text.replacing(/\[([^\[\]]+)\]\(chat:[\w-]+\)/) { String($0.1) } }
}
