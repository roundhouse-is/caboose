import Foundation

/// The words a spoken Live turn adds, the same bytes on both apps (`live.json`).
nonisolated enum LiveText {
    /// The fixed line at the tail of the loop's spoken user message.
    static let tail = "[Live: the person said this by voice in Live on their phone, and speech recognition wrote it down, so a word that looks wrong may be misheard. First do what it asks with the tools, as in a written chat. For a calendar entry ask only for a day or a time that is missing, never for a place, a name, an end or notes. The words you say after that are spoken aloud: keep them brief, as in a spoken conversation. Never say you cannot hear the person.]"
    /// A look-up of a voice model ends here, about nine minutes of speech: a model that goes round in circles kept the person waiting for two and
    /// a half minutes.
    static let askMost = 6_000
    static let tooLong = "The model did not come to an answer. Nothing was done after its last step."
    /// The line in the instructions of a realtime session, which hears the person's audio directly.
    static let instructions = "The person is talking to you by voice in Live on their phone. Their words are heard through the microphone, and your answer is spoken aloud. Answer as in a spoken conversation, briefly. Never say you cannot hear them; a word that looks wrong may be misheard. For any request that needs reasoning, calculation, planning, general knowledge, current facts, tools or actions, call ask once with the whole request, even if you think you know the answer. Answer only greetings, thanks, short social replies and simple clarifications yourself."
    /// A realtime turn whose transcript was not written down.
    static let noTranscript = "[Spoken]"
    /// How that turn reads to the model, so it knows the person spoke in Live.
    static let spokenTurn = "[The person spoke in Live, and speech recognition did not write down their words.]"

    private static let made = "The voice model that talks with them made this of it: \""
    private static let said = "[That is what the person said, written down by speech recognition. "
    /// After a pause the voice model asked "What time?" of an order that had one in its second half, and the chat model asked it too.
    private static let goesOnFrom = "It goes on from their message before, so take both as one. "
    private static let wrong = "\". It often gets times, days, numbers and names wrong and adds what nobody said, so take those from the person's words. Where those make no sense or only answer a question, go by the other.]"
    /// How the line of a reminder begins in what was done.
    static let reminder = "Reminder "
    private static let reminds = " When they now say what the reminder is for, call reminder_add with that and with the day and time above, and ask nothing. It takes the place of the reminder above, and it is no event."
    private static let did = "[Your answer before this did:\n", didThat = "\nWhen they go on about it or correct it, call calendar_change for that one and add no second one. It is changed only once that call has run.]"
    /// What the chat model gets with the `question` of a voice model, which makes 4:30 of "quarter past eight". The person's words come first:
    /// behind the question they were not believed. `done`: see `EventPlan.did`. A model that did not have the name of the event made one up, or added
    /// a second one.
    static func asked(_ question: String, _ heard: String, goesOn: Bool = false, done: String = "") -> String {
        let h = String(heard.trimmingCharacters(in: .whitespacesAndNewlines).prefix(1_500))
        return (h.isEmpty || h == noTranscript || h == question ? question : "\(h)\n\n\(said)\(goesOn ? goesOnFrom : "")\(made)\(question)\(wrong)") + (done.isEmpty ? "" : "\n\n\(did)\(done)\(done.contains("- " + reminder) ? didThat.replacingOccurrences(of: "]", with: reminds + "]") : didThat)")
    }
    /// In a turn of `ask`, what the person said. The question stays the message, for all that reads it; only the chat model is sent both, see `asked`.
    @TaskLocal static var own = ""

    /// In a turn of `ask`: its answer goes to a voice model.
    @TaskLocal static var retold = false

    /// What Live says while the server still loads the model of the session, or the one that answers.
    static let loadsVoice = "Your server is loading the voice model. This can take a minute.", loadsChat = "Your server is loading the chat model. This can take a minute."

    static func shown(_ text: String) -> String { text == noTranscript ? spokenTurn : text }
    /// The instructions of a realtime session: the prompt of the chat and that line. A server that hears no turns gets it without the tools, see `Prompt.withoutTools`.
    static func inSession(_ system: String) -> String { system + "\n\n" + instructions }

    /// The line before `earlier`.
    static let before = "What was said in this chat before, oldest first. \"You\" is you:"
    /// The most of `earlier` and of one turn in it, in code points.
    static let earlierMost = 6_000, earlierTurn = 800

    /// The turns of the chat as a part of the instructions, for a realtime server that takes no answers as items. Only what the session would
    /// send as items: the newest that fit, each on one line.
    static func earlier(_ history: [(role: String, text: String)]) -> String {
        var room = earlierMost, lines: [String] = []
        for h in history.reversed() {
            // By scalars: a line end of two signs is one character in Swift.
            let words = h.text.unicodeScalars.split { " \n\r\t".unicodeScalars.contains($0) }.map(String.init)
            guard !words.isEmpty else { continue }
            let text = words.joined(separator: " ").unicodeScalars
            let line = (h.role == "user" ? "User: " : "You: ") + (text.count <= earlierTurn ? String(text) : String(String.UnicodeScalarView(text.prefix(earlierTurn))) + "…")
            room -= line.unicodeScalars.count
            guard room >= 0 else { break }
            lines.append(line)
        }
        return lines.isEmpty ? "" : "\n\n\(before)\n" + lines.reversed().joined(separator: "\n")
    }
}
