import Foundation

/// The one language that Caboose writes in for the person, whatever language a mail or paper is in. The setting holds a language code, empty
/// for the iPhone's own. Its English name goes at the end of the prompts, so a prompt stays the same bytes until the person changes it. The
/// texts are those of the Android app, see person-language.json.
nonisolated enum PersonLanguage {
    private static let lineText = "Write every word for the person in {name}, also when the mails, papers or facts are in another language. "
        + "Copy names, case numbers, addresses and quoted words as they are written."
    private static let chatText = "The user's language is {name}. Write in {name}, also when mails, papers, sources or tool results are in another language, "
        + "unless the user writes to you in another language or asks for one. Copy names, case numbers, addresses and quoted words as they are written."
    private static let english = Locale(identifier: "en")

    /// The English name of the person's language: the setting, else the iPhone's first language, else English.
    static func name(_ setting: String, phone: String? = Locale.preferredLanguages.first) -> String {
        let own = setting.trimmingCharacters(in: .whitespaces)
        return of(own.isEmpty ? phone ?? "" : own) ?? "English"
    }

    /// The English name of the language of `code`, without its region. Nil when there is none.
    static func of(_ code: String) -> String? {
        let bare = Locale(identifier: code).language.languageCode?.identifier ?? ""
        guard !bare.isEmpty, let n = english.localizedString(forLanguageCode: bare), n.lowercased() != bare.lowercased() else { return nil }
        return n
    }

    /// For a request without a chat that makes text for the person. It goes at the end of the system prompt.
    static func line(_ name: String) -> String { lineText.replacingOccurrences(of: "{name}", with: name) }
    /// For the frozen system prompt of a chat, which Live and scheduled runs use too. The person's own words still win, see context-engine.md.
    static func chat(_ name: String) -> String { chatText.replacingOccurrences(of: "{name}", with: name) }

    /// The codes to choose from: those of the iPhone first, then all others by their English name. iOS gives two codes one name, such as
    /// Akan for ak and tw, and the list shows each name once.
    static func choices(phone: [String] = Locale.preferredLanguages) -> [String] {
        var seen = Set<String>()
        let own = phone.compactMap { Locale(identifier: $0).language.languageCode?.identifier }.filter { of($0).map { seen.insert($0).inserted } ?? false }
        let rest = Locale.LanguageCode.isoLanguageCodes.map(\.identifier).filter { $0.count == 2 }.compactMap { c in of(c).map { (c, $0) } }.sorted { $0.1 < $1.1 }
        return own + rest.filter { seen.insert($0.1).inserted }.map(\.0)
    }
}

nonisolated extension Settings {
    /// The English name of the language Caboose writes in for the person.
    var spoken: String { PersonLanguage.name(language) }
}
