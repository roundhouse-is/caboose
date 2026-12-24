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
    /// The contract may get another reason without another number, and one that this app does not know means `failed`. Otherwise one file
    /// with a new reason would make the whole state unreadable. The end of a service has reasons of its own under the same name.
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
                if f.key == "why", !service, let why = f.value.text, ComputerWhy(rawValue: why) == nil { return .init(f.key, .string(ComputerWhy.failed.rawValue)) }
                return .init(f.key, known(f.value))
            })
        case .array(let items): return .array(items.map(known))
        default: return j
        }
    }

    /// What is only shown. `from` and `to` are texts where a file is moved.
    private static let texts: Set = ["name", "thing", "place", "inside", "title", "note", "by", "from", "to", "words", "app", "language"]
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
        case "until", "undoUntil", "at", "started", "changed", "leaves", "from", "to": 253_402_300_799
        case "seconds": 7 * 24 * 60 * 60
        case "place": 99
        case "bytes", "bytesBefore", "news", "n": (1 << 53) - 1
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
