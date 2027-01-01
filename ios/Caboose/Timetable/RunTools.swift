import Foundation

/// The tools of a run. It may use those that its draft showed and no other.
enum RunTools {
    nonisolated static let web = ["web_search", "web_fetch"]
    /// What needs somebody in front of the screen: a card, the position, another app, the plan of research, a script, which iOS runs only while Caboose is open, a mail that is written or sent, the card of a folder, and
    /// sound that plays. A run has no file to read either.
    private static let attended: Set<String> = [Cards.name, WhereTool.name, MapLink.name, DocRead.name, Research.name, CodeRun.name, "bill_read", LetterTool.name, ShopTool.name, WatchTool.name, MailTools.draft, MailTools.send, MailTools.folder, Clip.name, ReadOut.name, SelfHelp.changeName]

    static func may(_ t: Tool) -> Bool { !attended.contains(t.name) }
    /// A run never gets a tool that `only` does not name.
    static func hold(_ offered: [Tool], _ only: [String]?) -> [Tool] { offered.filter { may($0) && only?.contains($0.name) != false } }
    /// What a run can be given now, by the same rules as a chat.
    static func available(_ app: AppModel) async -> [Tool] {
        let others = app.caps.tools ? (try? await app.connections.offered("timetable").filter { app.settings.level($0) != .off }) ?? [] : []
        let cal = app.calendarOffer
        return hold(Tools.offered(app.caps, app.settings.level, mail: app.mail.offered, temporary: false, calendar: cal.read, calendarWrite: cal.write, contacts: app.contactsOffer) + app.mem.tools + others + (app.caps.tools ? ComputerTools.of("").filter { app.settings.level($0) != .off } : []), nil)
    }
    /// The tools a draft starts with: those that the model named and the run may have. A search gives titles and snippets only, so it brings
    /// the reading of a page along.
    nonisolated static func drafted(_ named: [String], _ known: Set<String>) -> Set<String> { Set(named + (named.contains("web_search") ? web : [])).intersection(known) }

    /// What a run does without a person and what it asks about, under the settings of now. Nil: no list was kept.
    static func access(_ tools: [Tool]?, _ level: (Tool) -> Permission, auto: Bool) -> String {
        let silent = " Auto mode is on, so nothing asks first."
        guard let tools else { return "Any tool it finds a use for." + (auto ? silent : " Actions ask first, except for tools you always allow.") }
        let saves: Set = ["memory_save", DocWrite.name], acts = tools.filter { $0.usual == .ask || !$0.server.isEmpty || $0.name == "image_generate" }
        if acts.isEmpty { return tools.contains { saves.contains($0.name) } ? "Reads, and saves to this iPhone." : "Read only. No sending." }
        let start = "May touch the iPhone or another service."
        if auto { return start + silent }
        let free = acts.filter { level($0) == .auto }, names = free.map(\.label).joined(separator: ", ")
        if free.isEmpty { return start + " Each action asks first." }
        return start + " Runs without asking: \(names)." + (free.count == acts.count ? "" : " Everything else asks first.")
    }
}
