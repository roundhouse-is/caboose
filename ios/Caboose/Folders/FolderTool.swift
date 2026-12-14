import Foundation

/// Starts a folder from a chat. It only searches and shows a card, and the button on the card is the consent to keep and read the mails. Its
/// text is fixed, and no mail text goes back to the chat.
enum FolderTool {
    static let tool = Tool(name: MailTools.folder, label: "Start a folder", icon: "tray.full",
        description: "Keep track of a matter in the user's mail, like a repair or a claim. It finds the mails and shows a card on which the user decides. Use it when they ask to keep track of something or to keep a folder for it.", usual: .auto,
        parameters: [("name", "Short name of the matter in the user's words, like Laptop repair", true), ("search", "Words to find its mails by, up to 4, with commas between them: sender, product or number, in the language of the mails", true)],
        ask: { "Look for mails about \($0.text("name"))" }) { a, c in try await c.folder(a) }

    static let none = "No mail about this was found, and no folder was made. Ask the user for the sender or a number, or try other words."
    static func found(_ n: Int) -> String {
        "A card with \(n == 1 ? "1 mail" : "\(n) mails") is on the screen. Nothing is kept yet: the user looks at it and taps Keep this folder. Say no more than that in one short sentence."
    }
    /// The model gives the name it was told, so the person hears which folder this is.
    static func there(_ f: Folder) -> String {
        "The user already has a folder for this matter, called \(f.name), so no second one was made. "
            + (f.state == .closed ? "It is closed, and Open again on its page makes it look for new mails. " : "It looks for new mails when it is opened. ") + "It is on the screen and opens with a tap. Say no more than that in one short sentence."
    }
}
