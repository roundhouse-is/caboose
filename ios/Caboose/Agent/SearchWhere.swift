import Foundation

/// Where a search leans: `country` as ISO 3166 alpha-2 in capitals, empty when unknown, and `language` as an ISO 639-1 code. By default
/// the iPhone's region and the person's language, so a doctor near a postcode is looked for in the person's country. No position is read
/// for it. The Android app does the same, see search-where.json and docs/architecture/search.md.
nonisolated struct SearchWhere: Equatable, Sendable {
    var country = ""
    var language = "en"

    /// The country the search tool resolved for this one search. Unset elsewhere, which leans to the iPhone's region.
    @TaskLocal static var asked: String?

    private static let english = Locale(identifier: "en")

    /// The English name of the country, empty when there is none.
    var countryName: String {
        guard !country.isEmpty, let n = Self.english.localizedString(forRegionCode: country), n != country else { return "" }
        return n
    }

    /// The iPhone's region and the person's language: `setting`, else the iPhone's.
    static func phone(_ setting: String = "", region: String? = Locale.current.region?.identifier, phoneLanguage: String? = Locale.current.language.languageCode?.identifier) -> SearchWhere {
        SearchWhere(country: code(region ?? ""), language: Web.wikiLanguage(setting, phone: phoneLanguage))
    }

    /// The iPhone's, with the country the search tool asked for when it asked for one.
    static func now(_ setting: String) -> SearchWhere {
        var w = phone(setting)
        if let c = asked.map(code), !c.isEmpty { w.country = c }
        return w
    }

    /// A two-letter country code in capitals, or empty. "UK" is the common name of GB.
    static func code(_ c: String) -> String {
        let u = c.trimmingCharacters(in: .whitespaces).uppercased()
        let v = u == "UK" ? "GB" : u
        return v.count == 2 && v.allSatisfy({ ("A"..."Z").contains($0) }) ? v : ""
    }

    /// For the tail of the newest user message, never the system prompt: the person may travel or change it. Empty when the iPhone has no
    /// region. A bare postcode is read in this country, since five digits are a postcode in many.
    static func line(_ w: SearchWhere) -> String {
        let name = w.countryName
        guard !name.isEmpty else { return "" }
        let lang = PersonLanguage.of(w.language) ?? "English"
        return "The person's phone is set to \(name), \(lang). A place named in the message comes first; a postcode without a country is in \(name)."
    }
}

/// A place the iPhone's geocoder found: its town, empty when it gave none, and its country code.
nonisolated struct FoundPlace: Equatable, Sendable {
    var town: String
    var country: String
}

/// The place a search is about, resolved on the iPhone in one step behind the search tool. `lookup` is the geocoder: nil when it could
/// not look, empty when it knows no such place.
nonisolated enum SearchPlace {
    /// Fixed, with no country in it: the iPhone's is in the tail of each message. The Android app sends the same.
    static let text = "Search the web. Returns titles, links and snippets. Results lean to the country of the user's phone, named in the background of their message. "
        + "A place or postcode in the message comes first: put it in place as written, and give country when the message names one. "
        + "When the user asks for a local service and names no place, search in the phone's country or ask where; never search the national services of another country. "
        + "For a person's address, phone, email or birthday, check contacts_read before searching the web."
    static let placeText = "Town, address or postcode the search is about, as written in the message"
    static let countryText = "Two-letter country code, only when the message names a country"

    /// `place` is what the model copied from the message, `country` a code it gave when the message names a country. A place found in the
    /// asked country, else the iPhone's, wins over a namesake elsewhere. The town goes into the query when it is not there yet.
    static func resolve(_ query: String, place: String, country: String, phone: SearchWhere, lookup: (String) async -> [FoundPlace]?) async -> (query: String, where: SearchWhere) {
        let asked = SearchWhere.code(country).isEmpty ? phone.country : SearchWhere.code(country)
        var base = phone
        base.country = asked
        let p = place.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !p.isEmpty else { return (query, base) }
        let found = (await lookup(p) ?? []).map { FoundPlace(town: $0.town, country: SearchWhere.code($0.country)) }
        guard let pick = found.first(where: { !asked.isEmpty && $0.country == asked }) ?? found.first else { return (query, base) }
        let town = pick.town.trimmingCharacters(in: .whitespaces)
        let q = town.isEmpty || query.range(of: town, options: .caseInsensitive) != nil ? query : "\(query) \(town)"
        base.country = pick.country.isEmpty ? asked : pick.country
        return (q, base)
    }
}

/// The country and language each search service takes, as its own docs spell them (read December 2026). A service whose list lacks the
/// value gets nothing rather than a value it refuses. Exa, Parallel and Kagi through MCP take none per search. The same as on Android.
nonisolated enum SearchParams {
    /// api-dashboard.search.brave.com, web search: fixed lists.
    private static let braveCountries = Set("AR AU AT BE BR CA CL DK FI FR DE GR HK IN ID IT JP KR MY MX NL NZ NO CN PL PT PH RU SA ZA ES SE CH TW TR GB US".split(separator: " ").map(String.init))
    private static let braveLanguages = Set("ar eu bn bg ca hr cs da nl en et fi fr gl de el gu he hi hu is it ja kn ko lv lt ms ml mr nb pl pa ro ru sr sk sl es sv ta te th tr uk vi".split(separator: " ").map(String.init))

    /// docs.tavily.com, search: the English name in small letters, from a fixed list.
    private static let tavilyCountries = Set(("afghanistan,albania,algeria,andorra,angola,argentina,armenia,australia,austria,azerbaijan,bahamas,bahrain,bangladesh,barbados,belarus,belgium,belize,benin,bhutan,bolivia,"
        + "bosnia and herzegovina,botswana,brazil,brunei,bulgaria,burkina faso,burundi,cambodia,cameroon,canada,cape verde,central african republic,chad,chile,china,colombia,comoros,congo,costa rica,croatia,cuba,cyprus,"
        + "czech republic,denmark,djibouti,dominican republic,ecuador,egypt,el salvador,equatorial guinea,eritrea,estonia,ethiopia,fiji,finland,france,gabon,gambia,georgia,germany,ghana,greece,guatemala,guinea,haiti,"
        + "honduras,hungary,iceland,india,indonesia,iran,iraq,ireland,israel,italy,jamaica,japan,jordan,kazakhstan,kenya,kuwait,kyrgyzstan,latvia,lebanon,lesotho,liberia,libya,liechtenstein,lithuania,luxembourg,"
        + "madagascar,malawi,malaysia,maldives,mali,malta,mauritania,mauritius,mexico,moldova,monaco,mongolia,montenegro,morocco,mozambique,myanmar,namibia,nepal,netherlands,new zealand,nicaragua,niger,nigeria,"
        + "north korea,north macedonia,norway,oman,pakistan,panama,papua new guinea,paraguay,peru,philippines,poland,portugal,qatar,romania,russia,rwanda,saudi arabia,senegal,serbia,singapore,slovakia,slovenia,"
        + "somalia,south africa,south korea,south sudan,spain,sri lanka,sudan,sweden,switzerland,syria,taiwan,tajikistan,tanzania,thailand,togo,trinidad and tobago,tunisia,turkey,turkmenistan,uganda,ukraine,"
        + "united arab emirates,united kingdom,united states,uruguay,uzbekistan,venezuela,vietnam,yemen,zambia,zimbabwe").split(separator: ",").map(String.init))

    /// duckduckgo.com/duckduckgo-help-pages/settings/params: region-language, the first of a country its usual one.
    private static let duckRegions = ("ar-es au-en at-de be-fr be-nl br-pt bg-bg ca-en ca-fr cl-es cn-zh co-es hr-hr cz-cs dk-da ee-et fi-fi fr-fr de-de gr-el hk-tzh hu-hu in-en id-id id-en ie-en il-he it-it jp-jp kr-kr "
        + "lv-lv lt-lt my-ms my-en mx-es nl-nl nz-en no-no pe-es ph-en ph-tl pl-pl pt-pt ro-ro ru-ru sg-en sk-sk sl-sl za-en es-es se-sv ch-de ch-fr ch-it tw-tzh th-th tr-tr ua-uk uk-en us-en ve-es vn-vi").split(separator: " ").map(String.init)

    /// docs.staan.ai, search: one market from a fixed list.
    private static let staanMarkets = "fr-fr de-de en-us en-gb en-fr en-ca en-au en-in en-ie en-nz en-sg en-za".split(separator: " ").map(String.init)

    static func brave(_ w: SearchWhere) -> [(String, String)] {
        (braveCountries.contains(w.country) ? [("country", w.country)] : []) + (braveLanguages.contains(w.language) ? [("search_lang", w.language)] : [])
    }

    static func tavilyCountry(_ w: SearchWhere) -> String {
        let n = w.countryName.lowercased()
        return tavilyCountries.contains(n) ? n : ""
    }

    /// DuckDuckGo writes the UK as uk, Slovenia as sl, and Chinese and Japanese and Korean by codes of its own.
    static func duck(_ w: SearchWhere) -> String {
        let cc = switch w.country { case "GB": "uk"; case "SI": "sl"; default: w.country.lowercased() }
        let all = duckRegions.filter { $0.split(separator: "-").first.map(String.init) == cc }
        let lang = switch w.language { case "zh": "tzh"; case "ja": "jp"; case "ko": "kr"; default: w.language }
        return all.first { $0.hasSuffix("-\(lang)") } ?? all.first ?? ""
    }

    /// The market of the country in the person's language, else its first, else by language alone.
    static func staan(_ w: SearchWhere) -> String {
        let cc = w.country.lowercased()
        if let m = staanMarkets.first(where: { $0 == "\(w.language)-\(cc)" }) ?? staanMarkets.first(where: { !cc.isEmpty && $0.hasSuffix("-\(cc)") }) { return m }
        switch w.language { case "de": return "de-de"; case "fr": return "fr-fr"; default: return "en-gb" }
    }

    /// docs.mojeek.com/request-parameters: boosts, at the strengths the docs advise.
    static func mojeek(_ w: SearchWhere) -> [(String, String)] {
        (w.country.isEmpty ? [] : [("rb", w.country), ("rbb", "10")]) + (w.language.isEmpty ? [] : [("lb", w.language.uppercased()), ("lbb", "100")])
    }

    /// docs.searxng.org: a locale; which it knows is up to the instance.
    static func searxng(_ w: SearchWhere) -> String { w.country.isEmpty ? w.language : "\(w.language)-\(w.country)" }
}
