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
    static func inSession(_ system: String) -> String { system + "\n\n" + instructions }
}
