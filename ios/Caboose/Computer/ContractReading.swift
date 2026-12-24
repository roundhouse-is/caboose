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
            return .object(fields.map { f in
                if f.key == "why", !service, let why = f.value.text, ComputerWhy(rawValue: why) == nil { return .init(f.key, .string(ComputerWhy.failed.rawValue)) }
                return .init(f.key, known(f.value))
            })
        case .array(let items): return .array(items.map(known))
        default: return j
        }
    }
}

/// What a phone may ask this computer for. A word that this app does not know is left out.
nonisolated enum ComputerCan: String, CaseIterable, Sendable {
    case chat, services, folders, fetch, jobs, sort
    // `lookInto`, the look into PDFs before a job, gets its place here once the desktop project has it.

    static func read(_ words: [String]) -> Set<ComputerCan> { Set(words.compactMap(Self.init)) }
}

/// What an old file had and the new one has not. A word that this app does not know is left out.
nonisolated enum LeftBehind: String, CaseIterable, Sendable {
    case chapters, attachments, formFields, readingMarks, signatures, media

    /// Always in the same order.
    static func read(_ words: [String]?) -> [LeftBehind] { allCases.filter { (words ?? []).contains($0.rawValue) } }
}
