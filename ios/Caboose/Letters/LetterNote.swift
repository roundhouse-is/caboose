import Foundation

/// One notice: its number on the card, when it was planned for, and the `items` of the letter that it is about, by their place in the list.
nonisolated struct LetterTime: Codable, Equatable, Sendable {
    var id = 0
    var at: String
    var items: [Int]
    /// The person deleted it in the Timetable of the Android app, so it does not come back.
    var off: Bool?
    var time: Moment? { Moment(at) }
}

/// The card of one letter: what it says, and how far the person has come with it. Only the app writes it and no model reads it. The fields are
/// those of the Android app.
nonisolated struct LetterNote: Codable, Equatable, Sendable {
    var letter: Letter
    /// The letter as it came and its words, in the media folder.
    var files: [String] = []
    var words = ""
    /// Its payment codes.
    var codes: [String] = []
    /// An account or a payment code is on it, so that the card of a bill can take over.
    var pays = false
    /// The letter is in a message of this chat, so an answer needs no copy of it.
    var here = false
    /// What Android calls the folder that has a number of this letter. Here it is `home`, and `kept` says whether the letter was put there.
    var folder = 0
    var home: UUID?
    var kept = false
    /// When the person asked to be reminded, as 2026-12-14T10:00. Empty when they did not.
    var since = ""
    var reminders: [LetterTime] = []
    var doneOn: String?
    /// As `Bill.medical`.
    var medical: Bool?

    /// The person looked at `i` and it is right, or typed or picked another `value`. A typed day takes the place of a period.
    func right(_ i: LetterItem, _ value: String? = nil) -> LetterNote {
        var new = i
        new.confirmed = true
        if let value, value != i.value { new.value = value; new.counted = false; new.period = ""; new.from = "" }
        return with { $0 = $0.with(i, new) }
    }
    /// The person took back a confirmation of `i`; a picked choice is offered again.
    func unsure(_ i: LetterItem) -> LetterNote {
        var new = i
        new.confirmed = false
        if !i.choices.isEmpty { new.value = "" }
        return with { $0 = $0.with(i, new) }
    }
    func from(_ country: String) -> LetterNote { with { $0.country = country; $0.countryBy = Letter.person; $0 = LetterCheck.counted($0) } }
    func dated(_ day: String) -> LetterNote { with { $0.date = day; $0 = LetterCheck.counted($0) } }

    /// The steps `which` are done, and so is the letter when nothing of it is left.
    func did(_ which: [Int], _ today: Day) -> LetterNote {
        var n = with { l in for i in which where l.items.indices.contains(i) && l.items[i].open { l.items[i].doneOn = today.iso } }
        if n.doneOn == nil, !n.letter.items.contains(where: \.open), !n.letter.owes { n.doneOn = today.iso }
        return n
    }
    func did(_ i: LetterItem, _ today: Day) -> LetterNote { did(letter.items.firstIndex(of: i).map { [$0] } ?? [], today) }
    func undid(_ i: LetterItem) -> LetterNote { var new = i; new.doneOn = nil; return with { $0 = $0.with(i, new) } }
    /// The letter is open again, and so is what ended it.
    func undone() -> LetterNote {
        let day = doneOn
        var n = letter.items.contains(where: \.open) ? self : with { l in for i in l.items.indices where l.items[i].doneOn == day { l.items[i].doneOn = nil } }
        n.doneOn = nil
        return n
    }
    private func with(_ f: (inout Letter) -> Void) -> LetterNote { var n = self; f(&n.letter); return n }

    /// The notices that are still to come.
    func ahead(_ now: Moment) -> [LetterTime] { doneOn == nil ? reminders.filter { $0.off != true && $0.time.map { $0 > now } ?? false } : [] }
    /// Everything that goes with the card.
    var media: [String] { files + (words.isEmpty ? [] : [words]) }
}
nonisolated extension LetterNote {
    init(from d: any Decoder) throws {
        let c = try d.container(keyedBy: CodingKeys.self)
        self.init(letter: try c.decode(Letter.self, forKey: .letter), files: try c.get(.files, []), words: try c.get(.words, ""), codes: try c.get(.codes, []), pays: try c.get(.pays, false), here: try c.get(.here, false),
                  folder: try c.get(.folder, 0), home: try c.decodeIfPresent(UUID.self, forKey: .home), kept: try c.get(.kept, false), since: try c.get(.since, ""), reminders: try c.get(.reminders, []), doneOn: try c.decodeIfPresent(String.self, forKey: .doneOn), medical: try c.decodeIfPresent(Bool.self, forKey: .medical))
    }
    /// As its card keeps it.
    init?(_ text: String) { guard let n = try? JSONDecoder().decode(LetterNote.self, from: Data(text.utf8)) else { return nil }; self = n }
    var text: String {
        let e = JSONEncoder()
        e.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
        return (try? e.encode(self)).map { String(decoding: $0, as: UTF8.self) } ?? ""
    }
}

/// What the buttons of the card do. The rules and the words are those of the Android app.
nonisolated enum LetterSteps {
    /// At most two notices: one while there is time, and one on the last day. An appointment has one, the evening before. Nothing that is over.
    static func notices(_ i: LetterItem, _ now: Moment) -> [Moment] {
        guard i.sure, let day = i.day else { return [] }
        let left = now.day.days(to: day), early = left >= 10 ? 7 : left >= 4 ? 2 : left >= 2 ? 1 : nil
        return (i.kind == .appointment ? [Moment(day.plus(days: -1), 18 * 60)] : (early.map { [day.plus(days: -$0)] } ?? []).map { Moment($0, 9 * 60) } + [Moment(day, 9 * 60)]).filter { $0 > now }
    }

    /// The notices of every open step since `since`, without a number yet. What falls on one day is one notice, at the earlier time.
    static func plan(_ l: Letter, _ since: Moment) -> [LetterTime] {
        let all = l.items.enumerated().flatMap { n, i in i.open ? notices(i, since).map { ($0, n) } : [] }
        return Dictionary(grouping: all) { $0.0.day }.sorted { $0.key < $1.key }.map { LetterTime(at: $0.value.map(\.0).min()!.iso, items: $0.value.map(\.1)) }
    }

    /// The notices that `n` has from `now` on, after something on the card has changed. Those that the person deleted do not come back. One that
    /// has come already stays while any of its steps is open, and its day gets no other. A new one has the number 0.
    static func follow(_ n: LetterNote, _ now: Moment, was: Letter? = nil) -> [LetterTime] {
        guard let since = Moment(n.since), n.doneOn == nil else { return [] }
        func words(_ l: Letter, _ t: LetterTime) -> String { notice(t.items.map { l.items[$0] }, t.time ?? now) }
        let stay = n.reminders.filter { t in (t.off == true || t.time.map { $0 <= now } ?? true) && t.items.contains { n.letter.items[$0].open } }, taken = stay.compactMap { $0.time?.day }
        let ahead = plan(n.letter, since).filter { p in p.time.map { $0 > now && !taken.contains($0.day) } ?? false }
        return stay + ahead.map { p in n.reminders.first { $0.at == p.at && $0.items == p.items && words(n.letter, p) == words(was ?? n.letter, p) } ?? p }
    }

    /// The steps that end with **Done** on the notice `id`. One that is about several ends only those that get no later notice, so no day is lost.
    static func ends(_ n: LetterNote, _ id: Int) -> [Int] {
        guard let t = n.reminders.first(where: { $0.id == id }), t.items.count > 1 else { return n.reminders.first { $0.id == id }?.items ?? [] }
        return t.items.filter { i in !n.reminders.contains { $0.at > t.at && $0.items.contains(i) } }
    }

    /// Without a name and what it is about, because a locked screen may show it.
    static func notice(_ l: [LetterItem], _ at: Moment) -> String {
        func over(_ i: LetterItem) -> Bool { i.kind != .appointment && i.day == at.day }
        let last = l.count(where: over), today = last == 0 ? [] : [last == 1 ? "Last day today: something in a letter." : "Last day today: \(last) things in a letter."]
        let ahead = l.filter { !over($0) }.map { i in
            i.kind == .appointment ? "An appointment from a letter is tomorrow" + (LetterSay.time(i.value).map { " at \($0)." } ?? ".") : "A letter has a last day: \(i.day.map { LetterSay.day($0, at.day) } ?? "")."
        }
        return (today + ahead).reduce(into: [String]()) { if !$0.contains($1) { $0.append($1) } }.joined(separator: " ")
    }

    /// The sure days that are not over.
    static func ahead(_ l: Letter, _ today: Day) -> [LetterItem] { l.days.filter { $0.day.map { $0 >= today } ?? false } }
    /// The call of the calendar tool for all `days`.
    static func events(_ l: Letter, _ days: [LetterItem]) -> JSON {
        .obj(("events", .array(days.map { i in
            let what = i.words.isEmpty ? "Appointment" : i.words
            return .object([.init("title", .string((i.kind == .appointment ? "" : "Last day: ") + what + (l.sender.isEmpty ? "" : " (\(l.sender))"))), .init("start", .string(i.value))] + (i.place.isEmpty ? [] : [.init("location", .string(i.place))])
                + [.init("notes", .string(i.counted ? "\(i.quote)\n\(LetterSay.rule(l, i))" : i.quote))])
        })))
    }

    private static let clock = Finder(#"(?<![\d.,:])([01]?\d|2[0-3])[.:]([0-5]\d)(?![\d.:])"#)
    /// What the sentence of a doubtful `i` itself offers in place of its value, so that nobody has to type it. Empty when the sentence does not say.
    static func options(_ i: LetterItem) -> [String] {
        guard i.doubt == .compare else { return [] }
        func once(_ l: [String]) -> [String] { l.reduce(into: []) { if !$0.contains($1) { $0.append($1) } } }
        if i.kind == .money {
            if !i.choices.isEmpty { return i.choices.filter { $0 != i.value } }
            let unit = LetterSay.unit(i.value) ?? LetterSums.of(i.quote).first?.currency ?? ""
            return once(LetterSums.of(i.quote).map { "\($0.text) \($0.currency)".trimmingCharacters(in: .whitespaces) }).filter { $0 != i.value }
        }
        guard let day = i.day, case let seen = FolderDates.find(i.quote).filter({ $0.names(day) }), seen.count == 1 else { return [] }
        // A weekday that does not fit its date leaves two days, and the person knows which.
        if let want = seen[0].weekday, want != day.weekday {
            let other = (1...3).flatMap { [day.plus(days: -$0), day.plus(days: $0)] }.first { $0.weekday == want }
            return [day, other].compactMap { $0 }.map { $0.iso + i.value.dropFirst(10) }
        }
        guard let t = FolderCheck.time(i.value) else { return [] }
        return once(clock.groups(i.quote).compactMap { g in g[1].flatMap { Int($0) }.flatMap { h in g[2].flatMap { Int($0) }.map { 60 * h + $0 } } }.filter { $0 != 60 * t.hour + t.minute }.map { Moment(day, $0).iso })
    }

    /// True when an answer in writing is a next step. Paying and turning up are none.
    static func answers(_ l: Letter) -> Bool { l.items.contains { $0.open && $0.kind != .appointment && $0.label != "pay" && $0.label != "visit" } }

    /// The days that the card has a notice for or that are done on it, as `FolderRemind.day` writes them.
    static func told(_ n: LetterNote) -> [String] {
        n.letter.items.enumerated().filter { x, i in i.step && i.day != nil && (n.doneOn != nil || !i.open || n.reminders.contains { $0.off != true && $0.items.contains(x) }) }
            .map { day($0.element) }
    }
    /// Those of `told` that are done.
    static func ended(_ n: LetterNote) -> [String] { n.letter.items.filter { $0.step && $0.day != nil && (n.doneOn != nil || !$0.open) }.map(day) }
    private static func day(_ i: LetterItem) -> String { i.kind == .appointment ? FolderRemind.day(.appointment, i.value) : FolderRemind.day(.step, i.day?.iso ?? "") }
    /// What the folder gets to know of the steps that are done, so that it asks for them no more.
    static func did(_ n: LetterNote, now: Date) -> [FolderEntry] {
        n.letter.items.filter { $0.kind == .todo && $0.sure && (n.doneOn != nil || $0.doneOn != nil) }
            .map { FolderEntry(kind: .event, label: FolderEntry.done, words: FolderState.did($0.words), quote: $0.quote, mail: 0, at: now) }.grouped { [$0.words, $0.quote] }.map { $0.all[0] }
    }

    /// What a folder gets from the letter. `mail` stands in the place of the number of a mail.
    static func entries(_ l: Letter, mail: Int, now: Date, zone: TimeZone = .current) -> [FolderEntry] {
        let at = min(FolderCheck.date(l.date).map { Moment($0, 12 * 60).date(zone) } ?? now, now)
        func of(_ kind: FolderEntry.Kind, _ i: LetterItem, value: String = "", due: String = "") -> FolderEntry { FolderEntry(kind: kind, label: i.label, words: i.words, value: value, yours: kind == .step, due: due, quote: i.quote, mail: mail, at: at) }
        let came = FolderEntry(kind: .event, words: (l.sender.isEmpty ? "A letter came" : "A letter came from \(l.sender)") + (l.says.isEmpty ? "" : ". \(l.says)"), quote: l.says, mail: mail, at: at)
        return [came] + l.items.filter(\.sure).compactMap { i in
            switch i.kind {
            case .todo: of(.step, i, due: i.day?.iso ?? "")
            case .appointment: of(.appointment, i, value: i.value)
            case .money: of(.money, i, value: i.value)
            default: nil
            }
        }
    }
}

/// The words on the card.
nonisolated enum LetterSay {
    private static let english = Locale(identifier: "en_US_POSIX")
    /// "9 January", with the year when that is not clear.
    static func date(_ d: Day, _ today: Day) -> String { d.year == today.year || d > today && d < today.plus(months: 6) ? d.short : d.long }
    static func day(_ d: Day, _ today: Day) -> String { d.full.prefix { $0 != " " } + " " + date(d, today) }
    static func time(_ value: String) -> String? { FolderCheck.time(value).map { String(format: "%02d:%02d", $0.hour, $0.minute) } }
    private static func left(_ d: Day, _ today: Day) -> String { switch today.days(to: d) { case 0: "today"; case 1: "tomorrow"; case let n: "in \(n) days" } }

    /// What "Write an answer" asks. The day is the one of the phone, and a line for what is not known is left out.
    static func answer(above: Bool, _ today: Day) -> String {
        "Write my answer to \(above ? "the letter above" : "this letter"), in the language of the letter. Date it \(today.long). "
            + "Use the full name or the office of the sender and do not guess Mr or Ms. The letter is in this chat, so look for no attachment. "
            + "What the letter asks for and I did not tell you is named in square brackets, for me to fill in; never make it up. There are no brackets for my name or address: when you do not know them, look for them nowhere, and the letter ends with its closing words and has nothing below them. Only write it, do not send it."
    }
    /// `text` of an answer to `asked` as a letter that can go out: a line that holds nothing but gaps, such as a name that is not known, is left out. A gap in a sentence or after a colon stays, so that nobody sends what is not known.
    static func whole(_ asked: String, _ text: String) -> String {
        guard ["the letter above", "this letter"].contains(where: { asked.hasPrefix("Write my answer to \($0), in the language") }) else { return text }
        let gap = #/[ \t*_]*(?:\[[^\[\]\n]*[\p{L}\d][^\[\]\n]*\](?!\()[ \t,.;*_\\]*)+/#
        let lines = text.split(separator: "\n", omittingEmptySubsequences: false)
        var before = ""
        let kept = lines.filter { l in
            guard l.wholeMatch(of: gap) == nil || before.hasSuffix(":") else { return false }
            if !l.allSatisfy(\.isWhitespace) { before = l.trimmingCharacters(in: CharacterSet(charactersIn: " \t*_")) }
            return true
        }
        guard kept.count < lines.count else { return text }
        var out = kept.joined(separator: "\n").replacing(#/\n{3,}/#, with: "\n\n")
        while out.last?.isWhitespace == true { out.removeLast() }
        return out
    }
    static func title(_ l: Letter, _ today: Day) -> String { l.main(today).map(name) ?? (l.asked.isEmpty ? "This letter wants nothing from you." : "It asks for money") }
    /// What was done, on top of a card that is done. Its steps may have been ended one by one.
    static func ended(_ l: Letter, _ today: Day) -> String { l.main(today) != nil || l.done.isEmpty ? title(l, today) : list(l.done.map(what)) }
    /// "1, 2 and 3".
    static func list(_ l: [String]) -> String { l.count < 2 ? l.joined() : l.dropLast().joined(separator: ", ") + " and " + l.last! }
    static func what(_ i: LetterItem) -> String { i.words.isEmpty ? "An appointment" : i.words }
    static func name(_ i: LetterItem) -> String { (i.kind == .may ? "You can: " : "") + what(i) }

    /// "By Saturday 9 January, in 26 days", or that the day is over.
    static func by(_ i: LetterItem, _ today: Day) -> String? {
        guard let d = i.day else { return nil }
        let on = day(d, today)
        if i.kind == .appointment || i.kind == .day { let at = on + (time(i.value).map { " at \($0)" } ?? ""); return d < today ? "This was on \(at)." : "\(at), \(left(d, today))" }
        return d < today ? "The last day was \(on)." : "By \(on), \(left(d, today))"
    }

    /// How a day was counted, with the rule and the country.
    static func rule(_ l: Letter, _ i: LetterItem) -> String {
        guard let r = LetterDays.rule(l.country), let d = FolderCheck.date(l.date) else { return "" }
        return (l.countryBy == Letter.phone ? "The letter names no country, so the region of your phone counts. " : "")
            + "Counted for \(r.name): \(i.period) from the date of the letter, \(d.short). \(r.how) Days in the post are not added, so the real last day may be later, not earlier."
    }

    /// Why a period has no last day. Nil when it has one, and when only the country is missing, which the card asks for.
    static func open(_ l: Letter, _ i: LetterItem) -> String? {
        guard !i.period.isEmpty, i.value.isEmpty, i.sure else { return nil }
        if Period(i.period)?.unit == .workday { return "It gives \(i.period). Caboose does not count those, because holidays differ by place." }
        if !LetterCheck.runsFrom.contains(i.from) { return "It gives \(i.period), and not clearly from when. Look at the letter." }
        if l.country.isEmpty { return nil }
        if LetterDays.rule(l.country) == nil { return "It gives \(i.period) and no day. Caboose has no rule for counting in \(land(l.country)), so it names none." }
        return l.date.isEmpty ? "It gives \(i.period) and no day, and I found no date on the letter." : nil
    }
    /// The country is all that is missing for a last day.
    static func asksLand(_ l: Letter) -> Bool { l.country.isEmpty && l.items.contains { !$0.period.isEmpty && $0.value.isEmpty && $0.sure && LetterCheck.runsFrom.contains($0.from) && Period($0.period)?.unit != .workday } }
    static func land(_ code: String) -> String { Locale(identifier: "en").localizedString(forRegionCode: code) ?? code }

    private static let coin = Finder("[A-Z]{3}")
    static func unit(_ value: String) -> String? { coin.groups(value).first?[0] }
    static func amount(_ i: LetterItem) -> String {
        let n = FolderCheck.amount(i.value).map { a -> String in
            let n = a.formatted(.number.precision(.fractionLength(2)).grouping(.automatic).locale(Locale(identifier: "en_US")))
            return switch unit(i.value.uppercased()) { case nil: n; case "EUR": "€\(n)"; case "GBP": "£\(n)"; case "USD": "$\(n)"; case let c?: "\(c) \(n)" }
        } ?? i.value
        return switch i.label { case "asked": "It asks for \(n)."; case "refund": "You get \(n)."; default: "\(i.words.isEmpty ? "Amount" : i.words): \(n)" }
    }
    private static func spaced(_ account: String) -> String { account.enumerated().map { ($0.offset > 0 && $0.offset % 4 == 0 ? " " : "") + String($0.element) }.joined() }
    static func contact(_ i: LetterItem) -> String { switch i.label { case "phone": "Phone: \(i.value)"; case "mail": "Mail: \(i.value)"; case "link": "Link: \(i.value)"; default: "Account: \(spaced(i.value))" } }
    static func fresh(_ i: LetterItem) -> String {
        i.before.isEmpty ? "New. Check it. Anybody can print this in a letter." : "New. Check it. Last time it was \(i.label == LetterItem.account ? spaced(i.before) : i.before). Use that one to ask."
    }

    static func doubt(_ i: LetterItem) -> String {
        if i.doubt == .missing { return "I did not find this sentence among the words that I read: \"\(i.quote)\" Compare it with your letter." }
        if i.kind == .money, i.value.isEmpty, LetterSteps.options(i).count == 1 { return "Confirm this amount with your letter. It says: \"\(i.quote)\"" }
        return "Compare this with your letter. It says: \"\(i.quote)\""
    }
    /// A value that the sentence offers.
    static func option(_ i: LetterItem, _ v: String, _ today: Day) -> String {
        if i.kind == .money { return String(amount(LetterItem(kind: .money, value: v)).dropFirst("Amount: ".count)) }
        return (FolderCheck.date(v).map { day($0, today) } ?? v) + (time(v).map { " at \($0)" } ?? "")
    }
    static let care = "Caboose can misread a letter and does not know whether it is genuine. This is no legal advice."
    static let talks = "A part of this letter speaks to AI assistants. It was left out."
    static let cut = "The letter is long. Only its start was read."
    static let noServer = "Your server is needed to read this paper, and it does not answer. Try again later."
    /// There is no server that could answer later.
    static let notSetUp = "An AI server is needed to read this paper, and none is set up."
    /// Before one of the two, for a paper that nobody named and on which the phone alone found no bill.
    static let noBill = "I found nothing to pay on it."
    static let nothing = "I could not read any words. Take the photo again in good light, or share the PDF."
    static let poor = "This iPhone could not read the picture well, so its words are not used. Take the photo again, flat and in good light, or share the PDF."
    static let unread = "The letter could not be read. Try again."

    /// What the card tells about its reading.
    static func how(_ l: Letter) -> String {
        func typed(_ d: Day) -> String { String(format: "%02d.%02d.%d", d.day, d.month, d.year) }
        return "The words were read on this phone. Your server said what they mean, and Caboose looked for every day, amount and number in the words of the letter."
            + (FolderCheck.date(l.date).map { " The letter is dated \(typed($0))." } ?? "") + (l.countryBy == Letter.paper ? " It is from \(land(l.country))." : "")
    }

    /// For the list of chats, which a model may search. So it names nobody.
    static func chat(_ l: Letter, _ today: Day) -> String {
        guard let i = l.steps(today).first, i.sure, let d = i.day else { return "Letter" }
        return "Letter, \(i.kind == .appointment ? "for" : "by") \(date(d, today))"
    }
}
