import Foundation

/// Reads what a computer says. The Android app has the same rules, held by `computer/works.json`.
nonisolated enum ContractReading {
    /// Nil when it cannot be read: then the phone takes the state again. The decoder's own error is dropped, because it quotes names of files.
    static func read<T: Decodable>(_ type: T.Type, _ text: String) -> T? {
        guard let all = JSON.parse(text) else { return nil }
        return try? JSONDecoder().decode(type, from: Data(known(all).encoded.utf8))
    }

    /// The contract may get another reason without another number, and one that this app does not know means `failed`. Otherwise one file
    /// with a new reason would make the whole state unreadable. The end of a service has reasons of its own under the same name.
    private static func known(_ j: JSON) -> JSON {
        switch j {
        case .object(let fields):
            let service = j["service"] != nil
            let looked = j["type"]?.text == "looked"
            return .object(fields.map { f in
                if looked, f.key == "content", case .object(let content) = f.value { return .init(f.key, Self.looked(content)) }
                if f.key == "why", !service, let why = f.value.text, ComputerWhy(rawValue: why) == nil { return .init(f.key, .string(ComputerWhy.failed.rawValue)) }
                return .init(f.key, known(f.value))
            })
        case .array(let items): return .array(items.map(known))
        default: return j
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

/// What a phone may ask this computer for. A word that this app does not know is left out.
nonisolated enum ComputerCan: String, CaseIterable, Sendable {
    case chat, services, folders, fetch, jobs, sort, lookInto

    static func read(_ words: [String]) -> Set<ComputerCan> { Set(words.compactMap(Self.init)) }
}

/// What an old file had and the new one has not. A word that this app does not know is left out.
nonisolated enum LeftBehind: String, CaseIterable, Sendable {
    case chapters, attachments, formFields, readingMarks, signatures, media

    /// Always in the same order.
    static func read(_ words: [String]?) -> [LeftBehind] { allCases.filter { (words ?? []).contains($0.rawValue) } }
}
