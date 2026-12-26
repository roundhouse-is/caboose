import Foundation

extension FolderAsk {
    /// The start of the fence around the card or the page of `w`.
    static func opens(_ w: FolderWhole) -> String { "<email_data id=\"\(tag(w))\"" }

    /// The short form for the tail of a message: where it stands, the next step, the numbers and the last change, in at most `room` characters
    /// with the fence. Nothing in it changes by itself, so that the same entries give the same card.
    static func card(_ w: FolderWhole, room: Int, /** Whose page the chat was begun on, in Your people. */ person: Int = 0, /** The question, for the same. */ asked: String = "") -> String {
        if w.folder.isPeople { return people(w, room: room, first: person, asked: asked) }
        let s = w.state
        // All bookings and not what is next, which would change by itself.
        let stops = ((w.folder.kindName == Folder.tripKind ? s.dayTrip : s.trip)?.stops ?? []).sorted { $0.start < $1.start }.map(\.entry)
        let booked = stops.map { FolderAsk.line(w, $0, quotes: false) }, head = stops.isEmpty ? top(w) : top(w).filter { !$0.hasPrefix(stands) }
        let last = s.timeline.first { e in e.current && e.kind != .step && !stops.contains { $0.id == e.id } }
        let change = s.timeline.first { $0.sure && s.changed($0) != nil && $0.kind != .step }.flatMap { old in s.changed(old).map { (old: old, new: $0) } }
        // The other entries that hold now, the newest first, such as a price or a visit.
        let rest = s.timeline.filter { e in e.current && e.sure && e.kind != .step && e.id != last?.id && e.id != change?.new.id && !stops.contains { $0.id == e.id } }
        let numbers = s.numbers.filter(\.sure).prefix(6).map { e in MailText.header([e.label.isEmpty ? e.words : e.label, FolderState.shown(e)].filter { !$0.isEmpty }.joined(separator: " ")) + (w.held.contains(e.id) ? " (\(BillsPage.waits))" : "") }.joined(separator: "; ")
        let unsure = (s.timeline + s.numbers + s.asks).count { !$0.sure }
        let lines = head + HealthFacts.lines(w, room: room * 2 / 3) + booked + plannedLines(w) + termCardLines(w) + [
            w.folder.isHealth ? HealthPeople.cardLine(w.entries) : nil,
            numbers.isEmpty ? nil : "Numbers and people: \(numbers)",
            change.map { "Last change: \(MailText.header($0.new.words)): \(MailText.header(FolderState.shown($0.new))), before \(MailText.header(FolderState.shown($0.old))) [\(source(w, $0.new))]" },
            last.flatMap { e in e.id == change?.new.id ? nil : "Newest: " + MailText.header([e.words, FolderState.shown(e)].filter { !$0.isEmpty }.joined(separator: ": ")) + " [\(source(w, e))]" },
        ].compactMap(\.self) + rest.map { FolderAsk.line(w, $0, quotes: false) } + [
            unsure == 0 ? nil : unsure == 1 ? "1 entry is not confirmed and not in here" : "\(unsure) entries are not confirmed and not in here",
        ].compactMap(\.self)
        func fenced(_ b: String) -> String { fence(tag(w), from: "The folder of the user, made from mails", w.folder.shown, b) }
        var left = room - fenced("").count - (stops.isEmpty ? 0 : more.count), fit: Set<String> = []
        // A line that does not fit is left out whole, so that no day or number is cut. Whose turn it is comes before all else.
        for l in lines.filter({ $0.hasPrefix("Whose turn") }) + lines.filter({ !$0.hasPrefix("Whose turn") }) where l.count + 1 <= left { fit.insert(l); left -= l.count + 1 }
        return fenced(lines.filter(fit.contains).joined(separator: "\n")) + (booked.allSatisfy(fit.contains) ? "" : more)
    }

    /// Your people in at most `room` characters: whole lines. Whose page the chat was begun on, `first`, comes before those that `asked` is about, and
    /// they before the others.
    static func people(_ w: FolderWhole, room: Int, first: Int = 0, asked: String = "") -> String {
        let book = People.Book(w.entries, today: Day(.now, w.state.zone), zone: w.state.zone), whose = book.person(first).flatMap { $0.away ? nil : $0 }, more = "[The folder has more than this]"
        func put(_ l: [String]) -> String { fence(tag(w), from: "The people of the user, written down by the user", w.folder.shown, l.joined(separator: "\n")) }
        let all = [whose.map { "The user asks from the page of \(MailText.header($0.name))." }].compactMap(\.self) + book.told([first] + book.asked(asked)).map(MailText.header)
        var left = room - put([]).count - more.count, n = 0
        for l in all { left -= l.count + 1; if left < 0 { break }; n += 1 }
        return n == all.count ? put(all) : put(all.prefix(n) + [more])
    }

    /// The folders that `text` is about, by the whole name, by a number in them or by who writes to them. True for a name or a number. A
    /// sender counts when only one open folder has it. No part of a name is guessed from.
    static func meant(_ text: String, _ all: [FolderWhole]) -> [UUID: Bool] {
        func words(_ s: String) -> String { " " + word.groups(s.lowercased()).compactMap { $0[0] }.joined(separator: " ") + " " }
        let t = words(text)
        func says(_ s: String) -> Bool { s.count { $0.isLetter || $0.isNumber } >= 4 && t.contains(words(s)) }
        func numbered(_ w: FolderWhole) -> Bool {
            let numbers: [String] = w.state.numbers.filter { $0.kind == .number && $0.sure }.map(\.value) + w.state.inside.map(\.number)
            return numbers.contains { n in n.count(where: \.isNumber) >= 4 && says(n) }
        }
        let sure: [UUID] = all.filter { says($0.folder.shown) || says($0.folder.name) || (!$0.folder.isHealth && numbered($0)) }.map(\.folder.id)
        func senders(_ w: FolderWhole) -> [String] {
            w.state.inside.filter { !$0.own }.flatMap { m -> [String] in
                let d = FolderFit.sender(m.sender)
                let parts: [String] = d.split(separator: ".").dropLast().map(String.init)
                let longest: String? = parts.max { $0.count < $1.count }
                return [m.name] + (d.contains("@") ? [] : longest.map { [$0] } ?? [])
            }
        }
        let by = all.filter { $0.folder.state == .kept && !$0.folder.apart && senders($0).contains(where: says) }.map(\.folder.id)
        var out = Dictionary(uniqueKeysWithValues: sure.map { ($0, true) })
        if by.count == 1, !sure.contains(by[0]) { out[by[0]] = false }
        return out
    }
    private static let word = Finder(#"[\p{L}\p{N}]+"#)
}

/// The cards of the folders that a message is about, for the tail of that message. So a question about a folder is answered without a call
/// first, also by a model that calls no tools. Nothing of it is ever in front of the prompt.
struct FolderTail {
    /// Why a folder is meant. `shown`: only an earlier message of the chat had its card.
    enum Why: Int { case chat, named, sender, shown }
    /// `body` is all that decides whether the folder changed. `head` has the time of the last look, which moves by itself.
    struct Card { let w: FolderWhole, why: Why, head: String, body: String }
    let cards: [Card]
    var active: String? = nil
    /// The chat is a question from the box of the folder page, see docs/design/folder-work.md.
    var exchange = false
    /// The name of the folder about the user's own health, where the chat can read it.
    var health: String? = nil
    static let none = FolderTail(cards: [])
    private static let most = 2
    /// Fixed guidance at the tail for every folder: name the source, never show an email, and never turn a missing fact into a "no".
    static let termsRule = "Use the merged terms from all its papers, naming the source and date for each rule. Never show an email address. Only say not included or 0 when a term entry carries a verbatim quote printing it; if no entry exists, say it was not found, list the checked sources, and offer to read the paper again. Name any failed read with the paper, what cannot be confirmed from it, and offer to try again. Separate general knowledge from facts in the papers."

    /// What goes out with the newest message. `tails` are those of the messages before it, as the model still sees them, and a card that stands
    /// there unchanged is not sent again.
    func of(_ tails: [String]) -> String {
        let joined = cards.compactMap { c -> String? in
            let last = tails.last { $0.contains(FolderAsk.opens(c.w)) }
            if last == nil && c.why == .shown || last?.contains(c.body) == true { return nil }
            let say = last != nil ? "This folder of the user has changed since its card above." : c.why == .chat ? "The user is asking about this folder of theirs." : "The message may be about this folder of the user."
            return "\n\n[\(say) \(c.head)]\n\(c.body)"
        }.joined()
        // No id: the folder tool takes this folder by itself, and an id the model has is an id it may write into the answer.
        if active != nil {
            return joined + (exchange ? "\n\n[The user is asking from the page of this folder. This trip, this folder and here mean it.]"
                : "\n\n[The user is in a chat about this folder. This trip, this folder and here mean it.]")
        }
        // Once in what the model sees, and not beside the folder itself.
        guard let h = health.map(HealthFacts.hint), !cards.contains(where: { $0.why != .shown && $0.w.folder.isHealth }), !tails.contains(where: { $0.contains(h) }) else { return joined }
        return joined + h
    }

    /// Characters of one card in a window of `window` tokens.
    static func room(_ window: Int) -> Int { window > 8_192 ? 1_200 : 600 }

    /// The person's standing notes, newest first: what they said in a chat and still holds.
    static func notes(_ w: FolderWhole) -> [String] {
        w.entries.filter { $0.said && $0.current }.sorted { $0.at > $1.at }.map { e in
            let v = FolderState.shown(e)
            return "You said: " + MailText.header([e.words, v].filter { !$0.isEmpty }.joined(separator: ": "))
        }
    }

    /// `tool`: the chat can ask the folder for more. `extras` are the standing notes and the work line, which go after the card, whole, in
    /// its room, so that the card is sent again when they change.
    static func card(_ w: FolderWhole, _ why: Why, news: String, window: Int, tool: Bool, extras: [String] = [], person: Int = 0, asked: String = "") -> Card {
        // The answer is mostly given from the card alone, so all medicines and allergies should fit.
        let r = room(window) * (w.folder.isHealth ? 2 : 1), more = Exchanges.extras(extras, room: r)
        let used = more.reduce(0) { $0 + $1.count + 1 }
        return Card(w: w, why: why,
             head: FolderAsk.about(w, news: news, checked: FolderWords.checked(w.folder.checked)) + (w.folder.isHealth ? " \(HealthWords.fromHere) Name where it comes from. " : " If the answer is in here, give it from this alone and name where it comes from. ")
                + (w.folder.isPeople ? "" : termsRule + " ")
                + (!tool ? "If it is not, say so." : why == .chat ? "This is only a part of what the folder holds. For anything that is not in here call \(MailTools.folder) with no name, before you say that it was not found."
                    : "This is only a part of what the folder holds. For anything that is not in here call \(MailTools.folder) with the name \(MailText.header(w.folder.shown)), before you say that it was not found."),
             // Blanked as it would be when it is kept, so that the message has the same bytes in every later turn.
             body: Kept.result(MailTools.folder, FolderAsk.card(w, room: r - used) + more.map { "\n" + $0 }.joined()))
    }

    /// The folder that the chat is about, `own`, and those that `text` names, at most two of them, and after them the others, which go out only
    /// when an earlier message had their card. `health`: the folder about the user's own health, when the message is about it.
    static func meant(_ text: String, _ all: [FolderWhole], own: UUID?, health: UUID? = nil) -> [(w: FolderWhole, why: Why)] {
        let named = FolderAsk.meant(text, all)
        let why = all.map { w in (w: w, why: w.folder.id == own ? Why.chat : named[w.folder.id].map { $0 ? .named : .sender } ?? (w.folder.id == health ? .named : .shown)) }
        return Array(why.filter { $0.why != .shown }.sorted { $0.why.rawValue < $1.why.rawValue }.prefix(most)) + why.filter { $0.why == .shown }
    }
}
