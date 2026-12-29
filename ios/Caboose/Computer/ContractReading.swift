import Foundation

/// Reads what a computer says. The Android app has the same rules, held by `computer/works.json`.
nonisolated enum ContractReading {
    /// Nil when it cannot be read: then the phone takes the state again. The decoder's own error is dropped, because it quotes names of files.
    static func read<T: Decodable>(_ type: T.Type, _ text: String) -> T? {
        guard let all = JSON.parse(text) else { return nil }
        return try? JSONDecoder().decode(type, from: Data(known(all).encoded.utf8))
    }

    /// Every number is brought into its limits and every name is made fit to be shown, here and nowhere else. Ids and paths stay as they are,
    /// because the computer gets them back: see `RequestId.fits` and `shown`.
    ///
    /// The contract may get another word or another kind of thing without another number. One that this app does not know becomes the one that
    /// says least, which is the one that the computer itself puts there for an older phone. Otherwise one file with a new reason would make the
    /// whole state unreadable. A work of such a kind is left out. A question never is, because the computer waits for an answer: see `notKnown`.
    ///
    /// An AI is switched off only when the computer says `true`. Anything else there is the same as nothing.
    static func known(_ j: JSON) -> JSON {
        switch j {
        case .object(let fields):
            let service = j["service"] != nil
            let looked = j["type"]?.text == "looked"
            return .object(fields.map { f in
                if f.key == "computerSwitchedOff" { return .init(f.key, f.value.flag == true ? .bool(true) : .null) }
                if let n = number(f.key, f.value) { return .init(f.key, .int(n)) }
                if texts.contains(f.key), let text = cleaned(f.value, most(f.key, j)) { return .init(f.key, text) }
                if looked, f.key == "content", case .object(let content) = f.value { return .init(f.key, Self.looked(content)) }
                if f.key == "why", !service, j["at"] == nil, let why = f.value.text, ComputerWhy(rawValue: why) == nil { return .init(f.key, .string(ComputerWhy.failed.rawValue)) }
                if f.key == "works", let works = f.value.items { return .init(f.key, .array(works.map(known).filter { reads(ComputerWork.self, $0) })) }
                // A number that is left out here is one that nobody can press.
                if f.key == "things", let things = f.value.items { return .init(f.key, .array(things.map(known).filter { reads(ComputerWebThing.self, $0) })) }
                if let least = least(f.key, j) { let value = known(f.value); return .init(f.key, value == .null || least.fits(value) ? value : least.instead) }
                return .init(f.key, known(f.value))
            })
        case .array(let items): return .array(items.map(known))
        default: return j
        }
    }

    private static func reads<T: Decodable>(_ type: T.Type, _ j: JSON) -> Bool { (try? JSONDecoder().decode(type, from: Data(j.encoded.utf8))) != nil }

    /// Stands for a question of a kind that this app does not know: one about a service that has no id and no name, which no computer sends.
    static let notKnown = ComputerAskAbout.useService(.init(service: "", name: ""))

    private struct Least: Sendable { let fits: @Sendable (JSON) -> Bool, instead: JSON }
    private static let nobody = Least(fits: { reads(ComputerDoer.self, $0) }, instead: .obj(("type", .string("nobody"))))
    private static let everyone = Least(fits: { reads(ComputerWhose.self, $0) }, instead: .obj(("type", .string("everyone")), ("content", .object([]))))
    private static let question = Least(fits: { reads(ComputerAskAbout.self, $0) }, instead: .obj(("type", .string("useService")), ("content", .obj(("service", .string("")), ("name", .string(""))))))
    /// Some of these names have another meaning elsewhere, so it counts what stands beside them. No page shows why a service ended.
    private static func least(_ key: String, _ of: JSON) -> Least? {
        switch key {
        case "system": Least(fits: { reads(ComputerSystem.self, $0) }, instead: .string(ComputerSystem.linux.rawValue))
        case "may": Least(fits: { reads(ComputerMay.self, $0) }, instead: .obj(("type", .string("onlyAi"))))
        case "whose": everyone
        case "about": question
        case "answers", "photos", "voice", "aloud", "pictures", "decisions", "search": nobody
        case "state" where of["answers"] != nil: Least(fits: { reads(ComputerAiState.self, $0) }, instead: .obj(("type", .string("nobody"))))
        case "ended" where of["service"] != nil, "why" where of["service"] != nil: Least(fits: { reads(ComputerEnded.self, $0) }, instead: .string(ComputerEnded.noAnswer.rawValue))
        case "why" where of["at"] != nil: Least(fits: { reads(ComputerTerminalEnd.self, $0) }, instead: .string(ComputerTerminalEnd.byItself.rawValue))
        // Without a word for where it stands only its name is shown. Whatever was not searched, it says that something was not.
        case "runs": Least(fits: { reads(ComputerRuns.self, $0) }, instead: .null)
        case "notAll": Least(fits: { reads(ComputerNotAll.self, $0) }, instead: .string(ComputerNotAll.place.rawValue))
        default: nil
        }
    }

    /// What is only shown. `from` and `to` are texts where a file is moved.
    private static let texts: Set = ["name", "thing", "place", "inside", "title", "note", "by", "from", "to", "words", "app", "language", "host"]
    /// A file has a longer name than a person or a computer.
    private static func most(_ key: String, _ of: JSON) -> Int {
        ["thing", "by"].contains(key) || key == "name" && of["path"] == nil && of["sha256"] == nil && of["file"] == nil ? ComputerText.name : ComputerText.file
    }
    private static func cleaned(_ j: JSON, _ most: Int) -> JSON? {
        switch j {
        case .string(let s): .string(ComputerText.clean(s, most))
        case .array(let items): .array(items.map { cleaned($0, ComputerText.file) ?? known($0) })
        default: nil
        }
    }

    private static func number(_ key: String, _ j: JSON) -> Int? {
        let most = switch key {
        // The last second of the year 9999, seven days, and a place in a queue that nobody waits for.
        case "until", "undoUntil", "at", "started", "changed", "leaves", "from", "to", "signedIn", "asksAgain": 253_402_300_799
        case "seconds": 7 * 24 * 60 * 60
        case "place": 99
        case "bytes", "bytesBefore", "news", "n", "next": (1 << 53) - 1
        default: Int(Int32.max)
        }
        switch j {
        case .int(let n): return min(max(n, 0), most)
        case .number(let s): return Double(s).map { $0 >= Double(most) ? most : $0 > 0 ? Int($0) : 0 }
        default: return nil
        }
    }

    /// A look of a kind that this app does not know says nothing about its file, and the others still count.
    private static func looked(_ content: [JSON.Field]) -> JSON {
        .object(content.map { f in
            guard f.key == "files", let files = f.value.items else { return f }
            return .init(f.key, .array(files.map { ["willLose", "inTheWay", "notLookedAt"].contains($0["type"]?.text) ? known($0) : .obj(("type", .string("notLookedAt"))) }))
        })
    }
}

/// Text of the computer as it may be shown: one line, nothing that turns the direction or cannot be seen, and not without end.
nonisolated enum ComputerText {
    static let name = 80
    /// The longest name of a file on most systems.
    static let file = 255

    static func clean(_ text: String, _ most: Int) -> String {
        var out = String.UnicodeScalarView()
        for u in text.unicodeScalars {
            switch u.properties.generalCategory {
            case _ where (9...13).contains(u.value) || u.value == 0x85, .spaceSeparator, .lineSeparator, .paragraphSeparator:
                if let last = out.last, last != " " { out.append(" ") }
            // Emoji and some languages need the two joiners.
            case .control, .format: if u.value == 0x200C || u.value == 0x200D { out.append(u) }
            default: out.append(u)
            }
        }
        func ended(_ s: Substring.UnicodeScalarView) -> String { String(s.last == " " ? s.dropLast() : s) }
        let line = ended(out[...]).unicodeScalars
        return line.count <= most ? String(line) : ended(line.prefix(most - 1)) + "\u{2026}"
    }
}

/// For the eye. The computer gets `path` back as it came.
nonisolated extension ComputerPick { var shown: String { ComputerText.clean(path, ComputerText.file) } }
nonisolated extension ComputerItem { var shown: String { ComputerText.clean(path, ComputerText.file) } }

/// What a phone may ask this computer for. A word that this app does not know is left out.
nonisolated enum ComputerCan: String, CaseIterable, Sendable {
    case chat, services, folders, fetch, jobs, sort, lookInto
    /// Sorting a folder inside a shared one, or in Caboose's own.
    case sortInside
    /// Reading the websites that somebody added there.
    case websites
    /// Typing and pressing on them.
    case actOnWebsites
    /// Saying on which of them somebody signed in, and which asked for a password since.
    case signIns
    /// Showing the links to browsers there. Only a tap of the person asks for it, see `BrowserLinks`.
    case showBrowsers

    /// What this app can use, said to each computer. A new word stands here only once the app does it.
    static let uses = allCases.map(\.rawValue)
    static func read(_ words: [String]) -> Set<ComputerCan> { Set(words.compactMap(Self.init)) }
    /// What the app shows. The phone has an AI of its own, so that of a computer, with the services there, is left out until the person has turned
    /// it on. A computer that gets one later changes nothing here by itself.
    static func offered(_ words: [String], aiTurnedOn: Bool = false) -> Set<ComputerCan> { aiTurnedOn ? read(words) : read(words).subtracting([.chat, .services]) }
}

/// What an old file had and the new one has not.
nonisolated enum LeftBehind: String, CaseIterable, Sendable {
    case chapters, attachments, formFields, readingMarks, signatures, media
    /// More full pictures in the file of one photo.
    case otherPictures
    /// The short film in a moving photo.
    case motion
    /// Something that this app has no word for. Leaving it out would say that nothing is lost.
    case somethingElse

    /// Always in the same order.
    static func read(_ words: [String]?) -> [LeftBehind] {
        let all = Set((words ?? []).map { Self(rawValue: $0) ?? .somethingElse })
        return allCases.filter(all.contains)
    }
}
