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
    static func state(_ text: String) -> JSON { .obj(("message", .string(String(text.prefix(1_500))))) }
    static let missingMail = "missing:mail"
    static let missingMailQuestion = Question(name: missingMail, words: "Is the user asking about their own email, inbox or messages, which requires connecting a mail account?")
    static func questions(_ tools: [(name: String, about: String)]) -> [Question] {
        questions(tools, checkMissingMail: false)
    }
    static func questions(_ tools: [(name: String, about: String)], checkMissingMail: Bool) -> [Question] {
        [Question(name: needs, words: "Does answering this message require an action or fresh information that only a tool can provide? A greeting, an opinion, a rewrite or general knowledge needs no tool.")]
            + (checkMissingMail ? [missingMailQuestion] : [])
            + tools.map { Question(name: name($0.name), words: "Is the tool \"\($0.name)\" needed to answer this message? The tool: \($0.about.prefix(160))") }
    }
    /// The tools to add. An answer that is missing, broken or low is a no.
    static func wanted(_ said: Scored, _ tools: [String]) -> [String] {
        if let any = said.chance(needs), any < needsAt { return [] }
        return tools.filter { (said.chance(name($0)) ?? 0) >= addAt }
    }
    static let places = "places"
    /// Asked only when the person has said some places are not for them, so their list rides in the tail when it can matter.
    static let placesQuestion = Question(name: places, words: "Could the answer to this message suggest places, businesses or people to go to, such as doctors, shops, restaurants or services?")
    /// Whether the decision model says the answer could suggest places to go to.
    static func wantsPlaces(_ said: Scored) -> Bool { (said.chance(places) ?? 0) >= addAt }
    /// Whether the decision model says answering needs a mail connection that is missing.
    static func wantsMailOffer(_ said: Scored) -> Bool {
        if let any = said.chance(needs), any < needsAt { return false }
        return (said.chance(missingMail) ?? 0) >= addAt
    }
}
