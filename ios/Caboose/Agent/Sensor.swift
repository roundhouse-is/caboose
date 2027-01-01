import Foundation

/// Which tools a new message needs that its chat does not carry yet, asked of the decision model before the first round. A chat model seldom
/// asks for a tool by itself, see "Measurements" in docs/architecture/context-engine.md. The questions and the limits are those of `Sensor`
/// on Android. It only ever adds, and what it adds stays in the chat, so the tools of a chat change when one comes and at no other time.
nonisolated enum Sensor {
    /// A yes needs p 0.8 (confidence 0.6): it kept every needed tool at 8k and 32k and cut the others by half or more, see
    /// "Option 3 and the decision model" in docs/design/small-windows.md.
    static let addAt = 0.8
    /// Below this the message is plain chat and nothing is added.
    static let needsAt = 0.1
    static let seconds = 3.0
    private static let least = 4, needs = "needs_tools"
    private static func name(_ tool: String) -> String { "tool:" + tool }

    static func worth(_ text: String, gated: Bool = false) -> Bool {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        return gated ? !trimmed.isEmpty : trimmed.count >= least
    }
    /// Characters of a message that the decision model gets.
    static let reads = 1_500
    static func state(_ text: String) -> JSON { .obj(("message", .string(String(text.prefix(reads))))) }
    static let missingMail = "missing:mail"
    static let missingMailQuestion = Question(name: missingMail, words: "Is the user asking about their own email, inbox or messages, which requires connecting a mail account?")
    static func questions(_ tools: [(name: String, about: String)]) -> [Question] {
        questions(tools, checkMissingMail: false)
    }
    static func questions(_ tools: [(name: String, about: String)], checkMissingMail: Bool, services: [String] = []) -> [Question] {
        [Question(name: needs, words: "Does answering this message require an action or fresh information that only a tool can provide? A greeting, an opinion, a rewrite or general knowledge needs no tool.")]
            + (checkMissingMail ? [missingMailQuestion] : [])
            + tools.map { Question(name: name($0.name), words: "Is the tool \"\($0.name)\" needed to answer this message? The tool: \($0.about.prefix(160))") }
            + services.map { Question(name: "service:" + $0, words: "Does the message name or ask to use the service \"\($0)\"?") }
    }
    /// Connected services among the missing tools, in order, to ask whether the message names one.
    static func services(_ tools: [Tool]) -> [String] {
        var seen = Set<String>()
        return tools.map(\.server).filter { !$0.isEmpty && seen.insert($0).inserted }
    }
    /// Services the decision model said the message names.
    static func named(_ said: Scored, _ services: [String]) -> Set<String> {
        if let any = said.chance(needs), any < needsAt { return [] }
        return Set(services.filter { (said.chance("service:" + $0) ?? 0) >= addAt })
    }
    /// The tools to add. An answer that is missing, broken or low is a no.
    static func wanted(_ said: Scored, _ tools: [String]) -> [String] {
        if let any = said.chance(needs), any < needsAt { return [] }
        return tools.filter { (said.chance(name($0)) ?? 0) >= addAt }
    }
    /// The tools to add in order: a named service's picked tools first, then other picks, then the rest of a small named service.
    static func ordered(_ said: Scored, _ missing: [Tool], all: [Tool] = []) -> [String] {
        if let any = said.chance(needs), any < needsAt { return [] }
        let services = services(missing), named = named(said, services)
        func score(_ t: Tool) -> Double { said.chance(name(t.name)) ?? 0 }
        let picked = missing.filter { score($0) >= addAt }, pickedNames = Set(picked.map(\.name))
        let namedPicked = picked.filter { named.contains($0.server) }.sorted { score($0) > score($1) }
        let other = picked.filter { !named.contains($0.server) }.sorted { score($0) > score($1) }
        let every = all.isEmpty ? missing : all
        let rest = missing.filter { t in
            named.contains(t.server) && !pickedNames.contains(t.name) && (1...2).contains(every.filter { $0.server == t.server }.count)
        }.sorted { score($0) > score($1) }
        return (namedPicked + other + rest).map(\.name)
    }
    /// What a chat that starts with no tools gets for a message without a decision. None of them changes anything.
    static let undecided = ["web_search", WebPages.name, "memory_search"]
    static let places = "places"
    /// Asked only when the person has said some places are not for them, so their list rides in the tail when it can matter.
    static let placesQuestion = Question(name: places, words: "Could the answer to this message suggest places, businesses or people to go to, such as doctors, shops, restaurants or services?")
    /// Lower than for a tool: a card too many costs little, one that is missing may leave out an allergy. No near miss of the tried ones came above 0.4.
    static let healthAt = 0.6
    static let healthQuestion = Question(name: "own_health", words: "Is the writer asking whether they themselves can have, eat, drink or take a certain food, drink or medicine, or asking about their own medicines, allergies, diagnoses, symptoms or doctor's appointments? Asking whether a place allows eating or drinking does not count.")
    /// Small decision models say yes to `healthQuestion` for anybody's health. The card then gave the allergies of the user to a friend, so it comes only when that is likelier than this, or in a close mixed first-person message.
    static let healthOther = Question(name: "other_health", words: "Is it another person, and not the writer, who would eat, drink or take what this message is about, or whose health it is about?")
    /// On a mixed first-person message (such as "Ada and I are both allergic"), `other_health` may tie or slightly exceed `own_health`.
    static let healthMixedSlack = 0.15
    private static let allCapsUs = Finder(#"(?<![\p{L}])US(?![\p{L}])"#)
    private static let firstPerson = Finder(#"(?<![\p{L}])(?i:i|me|myself|we|us|ourselves|ich|mir|mich|wir|uns|je|moi|nous|yo|mí|nosotros|nosotras|io|noi|ik|mij|wij|eu|mim|nós)(?![\p{L}])"#)
    static func hasFirstPerson(_ text: String) -> Bool { firstPerson.hit(allCapsUs.replacing(text) { _ in "" }) }
    /// Whether the decision model says the message is about the user's own health.
    static func wantsHealth(_ said: Scored, text: String = "") -> Bool {
        let own = said.chance(healthQuestion.name) ?? 0
        let other = said.chance(healthOther.name) ?? 0
        return own >= healthAt && (own > other || other <= own + healthMixedSlack + 1e-9 && hasFirstPerson(text))
    }
    /// Of the tried ones no question for a fact came above 0.42 and no question for notes below 0.83.
    static let notedAt = 0.6
    static let notedQuestion = Question(name: "own_notes", words: "Does the writer ask what they themselves noted, wrote down or saved about somebody, or for their notes or private notes?")
    /// Whether the user asks for their own notes about somebody, nil when nobody said.
    static func wantsNotes(_ said: Scored) -> Bool? { said.chance(notedQuestion.name).map { $0 >= notedAt } }
    /// Whether the decision model says the answer could suggest places to go to.
    static func wantsPlaces(_ said: Scored) -> Bool { (said.chance(places) ?? 0) >= addAt }
    /// Whether the decision model says answering needs a mail connection that is missing.
    static func wantsMailOffer(_ said: Scored) -> Bool {
        if let any = said.chance(needs), any < needsAt { return false }
        return (said.chance(missingMail) ?? 0) >= addAt
    }
}
