import Foundation

/// The words a spoken Live turn adds, the same bytes on both apps (`live.json`).
nonisolated enum LiveText {
    /// The fixed line at the tail of the loop's spoken user message.
    static let tail = "[Live: the person is talking to you by voice in Live on their phone. Their words were heard through the microphone and written down by speech recognition, and your answer will be spoken aloud. Answer as in a spoken conversation, briefly. Never say you cannot hear them; a word that looks wrong may be misheard.]"
    /// The line in the instructions of a realtime session, which hears the person's audio directly.
    static let instructions = "The person is talking to you by voice in Live on their phone. Their words are heard through the microphone, and your answer is spoken aloud. Answer as in a spoken conversation, briefly. Never say you cannot hear them; a word that looks wrong may be misheard."
    /// A realtime turn whose transcript was not written down.
    static let noTranscript = "[Spoken]"
    /// How that turn reads to the model, so it knows the person spoke in Live.
    static let spokenTurn = "[The person spoke in Live, and speech recognition did not write down their words.]"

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
