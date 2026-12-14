import Foundation

/// Lets a chat ask for the card of a letter that is in it or came with a mail. The card is the app's: the model learns that it is there, and
/// cannot change a day on it. The words are those of the Android app.
enum LetterTool {
    nonisolated static let name = "letter_read"
    /// A typed message as long as this can be a letter itself.
    static let long = 300
    /// How many messages it goes back.
    static let back = 12
    static let shown = "The app read the letter and shows a card under your answer: what it wants, by when, and the next steps as buttons. The app checked each day against the letter and counted where only a period is given. You do not see the card and cannot change it. Say in one or two sentences what the letter is about and point to the card. Name no day and count none, never say that the letter is genuine, and give no legal advice."
    static let none = "No letter was found in the files and messages of this chat, and no card is shown. Ask the user for a photo in good light or the PDF, or to pick Scan a bill or letter in the plus menu."
    static let tool = Tool(name: name, label: "Read a letter", icon: "envelope.open", description: "Show the user a card that says what a letter wants from them, by when, and what to do next. Use it when the user asks that about a letter, a notice, a form or another paper that is in this chat as a photo, a PDF or text, or that came with a mail. The app reads the paper itself and counts the days, so do not count them yourself.",
                           usual: .auto, levels: [.auto, .off], parameters: [("attachment", "Only for a file of a mail, after email_read opened it: its name", false)], ask: { $0.text("attachment") }) { a, c in try await c.letter(a.text("attachment").trimmingCharacters(in: .whitespacesAndNewlines)) }
}
