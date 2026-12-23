import Foundation

/// One thing that a letter says, with the sentence it stands in. The names of the fields and their values are those of the Android app, so that
/// a backup opens on both.
nonisolated struct LetterItem: Codable, Hashable, Sendable {
    /// Something the reader has to do, something they may do until a day, such as object, a place to be, money, a way to reach the sender, and a
    /// day that stands on the letter and that the model did not speak of.
    enum Kind: String, Codable { case todo = "do", may, appointment, money, contact, day }
    /// `compare` when it does not agree with the words that were read on the phone, `missing` when its sentence is not among them, `new` for a
    /// contact that the sender did not have before.
    enum Doubt: String, Codable { case none = "", compare, missing, new }
    static let account = "account"

    var kind: Kind, words = ""
    /// A day as 2027-01-09 or 2027-01-09T10:30, an amount as 84.30 EUR, or the number or address itself.
    var value = "", quote = ""
    /// pay, answer, send, visit or other for a step, asked, refund or other for money, phone, mail, link or account for a contact.
    var label = "", place = ""
    /// What stands in place of a day, such as "1 month", and what it runs from: letter, receipt or other.
    var period = "", from = ""
    /// The app counted `value` from `period`.
    var counted = false
    var doubt = Doubt.none
    /// The person looked at it and said that it is right.
    var confirmed = false
    /// The contact of this kind that the sender had before.
    var before = ""
    /// The day on which the person was done with it.
    var doneOn: String?
    /// The amounts a sentence prints when it is not sure, each with its currency.
    var choices: [String] = []

    var sure: Bool { doubt == .none || confirmed }
    /// Something with an end: to do, free to do, or a place to be.
    var step: Bool { [.todo, .may, .appointment].contains(kind) }
    var open: Bool { step && doneOn == nil }
    var day: Day? { step || kind == .day ? FolderCheck.date(value) : nil }
}

/// What a letter says, after the checks.
nonisolated struct Letter: Codable, Equatable, Sendable {
    static let paper = "paper", phone = "phone", person = "person"
    var sender = ""
    /// The date on the letter. Empty when none was found for sure.
    var date = ""
    /// As DE or GB, and who says it. Empty when nothing does.
    var country = "", countryBy = ""
    /// One sentence of the model on what the letter is about.
    var says = ""
    var items: [LetterItem] = []
    /// A part of it speaks to assistants and was left out.
    var talks = false
    /// Only its start was read.
    var cut = false

    private func of(_ k: LetterItem.Kind) -> [LetterItem] { items.filter { $0.kind == k } }
    var todo: [LetterItem] { of(.todo) }
    var asked: [LetterItem] { of(.money).filter { $0.label == "asked" } }
    /// The one sum that is asked for and sure, also when the letter names it twice. Nil for two sums.
    var confirmed: String? {
        let all = asked, sums = Set(all.map(\.value))
        return sums.count == 1 && all.allSatisfy { $0.sure && !$0.value.isBlank } ? sums.first : nil
    }
    var contacts: [LetterItem] { of(.contact) }
    /// It wants something of the reader, also when that is in doubt.
    var wants: Bool { !todo.isEmpty || !of(.appointment).isEmpty || !asked.isEmpty }

    /// The steps that are open, in the order of the card: what is due first, also when it is a right. What has no sure day comes after that, and
    /// what is over comes last.
    func steps(_ today: Day) -> [LetterItem] {
        func key(_ n: Int, _ i: LetterItem) -> (Int, String, Int, Int) {
            (i.sure ? i.day.map { $0 < today ? 2 : 0 } ?? 1 : 1, i.day?.iso ?? "9999", [.todo, .appointment, .may].firstIndex(of: i.kind) ?? 3, n)
        }
        return items.filter(\.open).enumerated().sorted { key($0.offset, $0.element) < key($1.offset, $1.element) }.map(\.element)
    }
    /// What stands on top of the card. A letter that wants nothing says so there, and what the person may do follows.
    func main(_ today: Day) -> LetterItem? { wants ? steps(today).first : nil }
    func rest(_ today: Day) -> [LetterItem] { Array(steps(today).dropFirst(wants ? 1 : 0)) }
    var done: [LetterItem] { items.filter { $0.step && $0.doneOn != nil } }
    /// The money is asked for or an open step says to pay, and nothing says that it was paid.
    var owes: Bool { let pay = todo.filter { $0.label == "pay" }; return (!asked.isEmpty && (pay.isEmpty || pay.contains(where: \.open))) || pay.contains(where: \.open) }
    /// The days that can go into a calendar.
    var days: [LetterItem] { items.filter { $0.open && $0.sure && $0.day != nil } }
    /// Money is all it wants, so the card of a bill says more.
    var onlyPay: Bool { (!asked.isEmpty || todo.contains { $0.label == "pay" && $0.open }) && todo.allSatisfy { $0.label == "pay" } && of(.appointment).isEmpty && of(.may).isEmpty }
    /// Pay it: money is owed and the bill can pay it, from an open pay step or a sure asked sum with no pay step.
    func canPay(_ notePays: Bool) -> Bool {
        let pay = todo.filter { $0.label == "pay" }
        let openPay = pay.contains { $0.open && $0.doubt != .missing }
        let askedOnly = pay.isEmpty && asked.contains { $0.sure && !$0.value.isEmpty }
        return notePays && owes && (openPay || askedOnly)
    }

    /// With `new` in the place of `item`.
    func with(_ item: LetterItem, _ new: LetterItem) -> Letter { var l = self; l.items = items.map { $0 == item ? new : $0 }; return l }
}

// A field that the other app left out has its usual value.
extension KeyedDecodingContainer {
    nonisolated func get<T: Decodable>(_ k: Key, _ usual: T) throws -> T { try decodeIfPresent(T.self, forKey: k) ?? usual }
}
nonisolated extension LetterItem {
    init(from d: any Decoder) throws {
        let c = try d.container(keyedBy: CodingKeys.self)
        self.init(kind: try c.decode(Kind.self, forKey: .kind), words: try c.get(.words, ""), value: try c.get(.value, ""), quote: try c.get(.quote, ""), label: try c.get(.label, ""), place: try c.get(.place, ""), period: try c.get(.period, ""), from: try c.get(.from, ""),
                  counted: try c.get(.counted, false), doubt: try c.get(.doubt, .none), confirmed: try c.get(.confirmed, false), before: try c.get(.before, ""), doneOn: try c.decodeIfPresent(String.self, forKey: .doneOn), choices: try c.get(.choices, []))
    }
}
nonisolated extension Letter {
    init(from d: any Decoder) throws {
        let c = try d.container(keyedBy: CodingKeys.self)
        self.init(sender: try c.get(.sender, ""), date: try c.get(.date, ""), country: try c.get(.country, ""), countryBy: try c.get(.countryBy, ""), says: try c.get(.says, ""), items: try c.get(.items, []), talks: try c.get(.talks, false), cut: try c.get(.cut, false))
    }
}
