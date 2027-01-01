import Foundation

/// What a chat gets from a folder about health besides its entries: the medicines, what its papers say about allergies, and the diagnoses. They
/// have their own places on the page of the folder and are no entries there. The Android app has the same lines, and both read health-facts.json.
@MainActor enum HealthFacts {
    /// An allergy is no entry of the folder. Its papers say it in these words, in the languages that the app reads.
    private static let allergy = ["allerg", "alerg", "unverträglich", "unvertraglich", "intoleran", "anaphyla", "anafila"]
    private static let most = 8, line = 300
    static let cut = "[More about the user's health is left out here]"
    static let noAllergy = "Allergies: nothing in here says that there is one, or that there is none."

    /// The open folder about the user's own health, once it holds something. The folder of somebody else is not it.
    static func own(_ all: [FolderWhole]) -> FolderWhole? { all.first { $0.folder.isHealth && $0.folder.state == .kept && $0.state.patient.isBlank && !($0.entries.isEmpty && $0.folder.mails.isEmpty) } }
    /// Whether the user asks about their own health, by explicit own-health wording: only where the decision model did not say it.
    static func asked(_ text: String) -> Bool {
        func has(_ p: String) -> Bool { text.range(of: p, options: [.regularExpression, .caseInsensitive]) != nil }
        return has(may) || has(ownPoss) || has(firstPerson)
    }
    /// Whether the user may eat, drink or take something.
    private static let may = #"\b(?:may|can|could|should) i (?:\w+ )?(?:eat|drink|take)\b|\bam i allowed to (?:eat|drink|have|take)\b|\b(?:ok|okay|safe|all right|fine) for me\b|\b(?:darf|kann|soll|sollte) ich\b.*(?:essen|trinken|nehmen)\b|\bvertrage? ich\b|f[üu]r mich (?:ok|in ordnung|sicher|unbedenklich)|\bpuis-je (?:manger|boire|prendre)\b|\bpuedo (?:comer|beber|tomar)\b|\bposso (?:mangiare|bere|prendere|comer|beber|tomar)\b|\bmag ik\b.*(?:eten|drinken|nemen)\b"#
    private static let poss = #"my|mine|meine?[mnrs]?|mes|mon|ma|mis?|mio|mia|miei|mijn|meus?|minhas?"#
    private static let relation = #"mother|father|mom|dad|mum|parent|sister|brother|sibling|partner|wife|husband|spouse|girlfriend|boyfriend|child|children|kid|kids|son|daughter|baby|toddler|grandma|grandpa|grandmother|grandfather|aunt|uncle|cousin|niece|nephew|friend|neighbour|neighbor|colleague|coworker|boss|roommate|flatmate|dog|cat|pet|mutter|vater|mama|papa|eltern|schwester|bruder|geschwister|ehefrau|ehemann|kind|kinder|sohn|tochter|oma|opa|tante|onkel|freund|freundin|nachbar|nachbarin|kollege|kollegin|chef|chefin|hund|katze|haustier|m[èe]re|p[èe]re|s(?:œ|oe)ur|fr[èe]re|fils|fille|ami|amie|chien|chat|madre|padre|hermana|hermano|hijo|hija|amigo|amiga|perro|gato|sorella|fratello|figlio|figlia|amico|amica|cane|gatto|moeder|vader|zus|broer|zoon|dochter|vriend|vriendin|hond|kat|m[ãa]e|pai|irm[ãa]|irm[ãa]o|filho|filha|c[ãa]o"#
    private static let healthNoun = #"health|gesundheit|sant[ée]|salud|salute|gezondheid|sa[úu]de|medic\p{L}*|pills?\b|diagnos\p{L}*|doctor\p{L}*|appointment\p{L}*|termin\b|prescri\p{L}*|dos(?:is|e|es|age)\b|m[ée]dicament\p{L}*|pastill\p{L}*|cita\b|farmac\p{L}*|medicijn\p{L}*|blood\s+test|\p{L}*(?:allerg|alerg|unvertr[äa]g|intoleran|medik|tablet|pillen|arzt|[äa]rzt|rezept|dosis|bluttest)\p{L}*"#
    private static let ownPoss = #"\b(?:\#(poss))\s+(?:(?!(?:\#(relation))\b)\p{L}+\s+)?(?:\#(healthNoun))"#
    private static let firstPerson = #"\b(?:am i|i am|i['\u2019]m|bin ich|ich bin|suis[- ]je|je suis|soy|estoy|sono|ben ik|ik ben|sou)\s+(?:\p{L}+\s+)?(?:allerg\p{L}*|alerg\p{L}*|al[ée]rg\p{L}*|unvertr[äa]g\p{L}*|intoleran\p{L}*|intol[ée]ran\p{L}*|n[üu]chtern\b)|\bi\s+(?:have|got)\s+(?:an?\s+|any\s+)?(?:(?!(?:\#(relation))\b)\p{L}+\s+)?(?:allerg\p{L}*|intoleran\p{L}*|diagnos\p{L}*|prescri\p{L}*)|\b(?:do|should|can)\s+i\s+(?:have|take|need)\s+(?:an?\s+|any\s+)?(?:(?!(?:\#(relation))\b)\p{L}+\s+)?(?:allerg\p{L}*|medic\p{L}*|pills?\b|tablet\p{L}*|dos(?:e|age)\b)|\b(?:what|which)\s+(?:medic\p{L}*|pills?\b|tablet\p{L}*|dos(?:e|age)\b|allerg\p{L}*)\s+(?:do|should)\s+i\b|\b(?:ich\s+habe|hab\s+ich|habe\s+ich)\s+(?:eine?\s+)?(?:(?!(?:\#(relation))\b)\p{L}+\s+)?(?:\p{L}*(?:allerg|unvertr[äa]g|intoleran|rezept)\p{L}*|diagnos\p{L}*)|\b(?:tablet\p{L}*|pillen|medik\p{L}*|dosis)\s+(?:nehme|brauche|muss)\s+ich\b|\bmuss\s+ich\b.*\bn[üu]chtern\b"#
    /// A medicine of the folder `w` stands in the message.
    static func names(_ w: FolderWhole, _ text: String) -> Bool {
        func words(_ s: String) -> [Substring] { s.lowercased().split { !$0.isLetter && !$0.isNumber } }
        let said = Set(words(text))
        return w.state.medicines.contains { e in !e.gone && e.replaced == nil && words(e.value).first.map { $0.count >= 4 && said.contains($0) } == true }
    }
    /// For the tail of the first message of a chat: where the health of the user stands, in their folder `name`. The question says seldom that a folder has the answer.
    static func hint(_ name: String) -> String { "\n\n[The user keeps their own medicines, allergies, diagnoses and doctor's appointments in their folder \(MailText.header(name)). When the answer depends on them, also for what the user may eat, drink or take, read that folder with the folder tool before you answer. For anything else leave it closed.]" }

    /// At most `room` characters, whole lines. The sentences of the papers go first when it is short of room.
    static func lines(_ w: FolderWhole, room: Int) -> [String] {
        guard w.folder.isHealth else { return [] }
        func size(_ l: [String]) -> Int { l.reduce(0) { $0 + $1.count + 1 } }
        let full = all(w, quotes: true)
        if size(full) <= room { return full }
        let bare = all(w, quotes: false)
        if size(bare) <= room { return bare }
        var out: [String] = [], left = room - cut.count - 1
        for l in bare { left -= l.count + 1; if left < 0 { break }; out.append(l) }
        return out + [cut]
    }

    private static func all(_ w: FolderWhole, quotes: Bool) -> [String] {
        let s = w.state, found = allergies(w)
        func kept(_ l: [FolderEntry]) -> [FolderEntry] { l.filter { !$0.gone && $0.replaced == nil } }
        return (s.patient.isBlank ? [] : ["This folder is about \(MailText.header(s.patient))."]) + kept(s.medicines).map { medicine(w, $0, quotes) }
            + (found.isEmpty && !kept(s.diagnoses).contains(where: says) ? [noAllergy] : found) + kept(s.diagnoses).map { diagnosis(w, $0, quotes) }
    }

    private static func medicine(_ w: FolderWhole, _ e: FolderEntry, _ quotes: Bool) -> String {
        let i = HealthOrders.parseInfo(e), day = i.perDay.map(HealthPhoto.shown), strength = MailText.header(e.words)
        let dose = i.asNeeded ? "only when needed" + (day.map { ", at most \($0) a day" } ?? "") : day.map { "\($0) a day" } ?? "how many a day is not known"
        return "- medicine: " + [MailText.header(e.value), strength.isBlank ? "strength not known" : strength, dose].joined(separator: ", ") + end(w, e, quotes)
    }

    private static func diagnosis(_ w: FolderWhole, _ e: FolderEntry, _ quotes: Bool) -> String {
        let said = MailText.header(e.value.isBlank ? e.words : e.value), plain = MailText.header(e.words), sure = HealthRead.certaintyText(HealthRead.parseInfo(e).certainty).lowercased()
        return "- diagnosis: " + said + (plain.isBlank || plain == said ? "" : " (\(plain))") + (sure.isEmpty ? "" : ", \(sure)") + end(w, e, quotes)
    }

    private static func end(_ w: FolderWhole, _ e: FolderEntry, _ quotes: Bool) -> String {
        " [\(FolderAsk.source(w, e))]" + (e.sure ? "" : " NOT CONFIRMED: read from a paper, and the user has not checked it.")
            + (quotes && !e.quote.isBlank && e.quote != HealthWords.addedByYou ? " Sentence: \"\(MailText.header(e.quote))\"" : "")
    }

    private static func says(_ e: FolderEntry) -> Bool { allergic("\(e.words) \(e.value)") }
    private static func allergic(_ t: String) -> Bool { let t = t.lowercased(); return allergy.contains { t.contains($0) } }

    /// What the user said or typed, and then the lines of the papers and mails that say something of an allergy, newest first. A line that ends with a colon brings the next one along.
    private static func allergies(_ w: FolderWhole) -> [String] {
        var seen: Set<Int> = [], out: [String] = []
        for e in w.entries.sorted(by: { ($0.at, $0.id) > ($1.at, $1.id) }) where !e.gone && e.replaced == nil && !FolderState.health(e) && says(e) {
            let t = [e.words, e.value].filter { !$0.isBlank }.reduce(into: [String]()) { if !$0.contains($1) { $0.append($1) } }.joined(separator: ": ")
            if !MailText.suspicious(t) { out.append("- about allergies: \"\(MailText.header(String(t.prefix(line))))\" [\(FolderAsk.source(w, e))]" + (e.sure ? "" : " NOT CONFIRMED")) }
        }
        let all = (w.state.inside + w.state.papers).map { $0.isPaper ? FolderPapers.speaker($0, w.state.mails) : $0 }.filter { seen.insert($0.id).inserted }
        for m in all.sorted(by: { ($0.at, $0.id) > ($1.at, $1.id) }) where !m.isPaper || PhotoLook.usesWords(m.photoKind) {
            let l = FolderRead.fresh(m.text).split(whereSeparator: \.isNewline).map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
            for (i, s) in l.enumerated() where allergic(s) {
                let whole = s.hasSuffix(":") && i + 1 < l.count ? "\(s) \(l[i + 1])" : s
                if MailText.suspicious(whole) { continue }
                let t = "- about allergies: \"\(MailText.header(String(whole.prefix(line))))\" [\(SourceLabel.of(m, zone: w.state.zone))]"
                if !out.contains(t) { out.append(t) }
            }
        }
        return Array(out.prefix(most))
    }
}
