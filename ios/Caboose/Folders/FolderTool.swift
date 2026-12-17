import Foundation

/// The folders in a chat: asking one, telling it something, and starting one. The text is that of the Android app, it is fixed and names no
/// folder, so the front of the prompt stays the same. What a folder holds comes only as a result, and what the person says is taken from their
/// own message, not from the call.
enum FolderTool {
    private static func field(_ words: String, of: [String] = []) -> JSON {
        .object([.init("type", .string("string"))] + (of.isEmpty ? [] : [.init("enum", .array(of.map { .string($0) }))]) + [.init("description", .string(words))])
    }
    private static let schema = JSON.obj(
        ("type", .string("object")),
        ("properties", .obj(
            ("action", field("read: what a folder says. For every question, also about a day, an amount, a number or a booking in it. note: the user tells what happened, what was promised or what they did or decided, also when you do not know whether there is a folder for it. Never for a question. start: only when the user asks to keep track of a new matter, not when they tell what happened: that is note. It finds the mails itself and shows a card on which the user decides. undo: the user takes back what was noted last", of: ["read", "note", "start", "undo"])),
            ("name", field("The folder: its name, its id or a case number. Leave it out to get all their names. For start a short name in the user's words, like Laptop repair")),
            ("search", field("For start: words to find its mails by, up to 4, with commas between them: sender, product or number, in the language of the mails. For read: words to find in its mails, when the folder itself does not say it")),
            ("words", field("For note: the sentence of the user, copied sign by sign")))),
        ("required", .array([.string("action")])))

    static let tool = Tool(name: MailTools.folder, label: "Use a folder", icon: "tray.full",
        description: "The user's folders, one for each matter that goes on for a while, like a repair, a claim or a trip. Use it when they ask where a matter stands or about a day, a number or a booking in it, such as when their flight leaves, when they tell what happened in it, and when they want to keep track of one, also before any search in their mails. A folder holds what the mails about the matter and the user's own words say, also when the mailbox cannot be reached.",
        usual: .auto, parameters: [], schema: schema) { a, c in try await c.folder(a, c.call) }

    /// What a call can reach: the messages of the chat, how much it may say, and the cards of this answer. `cards` are those of the whole
    /// chat, the newest last. `voice`: the chat is in Live, where the cards are in the chat and not on the screen.
    struct Chat {
        let lines: [ChatLine], keeps: Bool, room: Int, call: String
        let shown: () -> [FolderSlip], show: (FolderSlip) -> Void
        var cards: () -> [FolderSlip] = { [] }
        var voice = false
        /// Where a card is. Live shows what was noted, and a way to the rest.
        var at: String { voice ? "in the chat" : "on the screen" }
    }
    private static let recent = 10

    /// The messages of a chat as a folder may read them: without files, and without the part of an answer that a message quotes.
    static func lines(_ l: [Entry]) -> [ChatLine] {
        l.filter { ($0.kind == .text || $0.kind == .photo) && ($0.role == .user || $0.role == .assistant) && !$0.text.isBlank }.map { .init(id: $0.id, at: $0.created, text: $0.text, mine: $0.role == .user) }
    }

    static func run(_ a: Arguments, _ c: Chat, _ desk: FolderDesk) async throws -> String {
        func s(_ k: String) -> String { a.text(k).trimmingCharacters(in: .whitespacesAndNewlines) }
        // A small model leaves the action out now and then. The other fields say which it is.
        switch s("action").lowercased() {
        case "start": return try await start(s("name"), s("search"), c, desk)
        case "note": return try await note(s("name"), s("words"), c, desk)
        case "read": return try await read(s("name"), s("search"), c, desk)
        case "undo": return undo(c, desk)
        default: return s("words").isEmpty ? try await read(s("name"), s("search"), c, desk) : try await note(s("name"), s("words"), c, desk)
        }
    }

    /// The folder that is meant, or what the model gets to find it out.
    private static func choose(_ name: String, _ all: [FolderWhole]) -> (hit: FolderWhole?, ask: String) {
        if all.isEmpty { return (nil, "The user has no folder yet. To keep track of a matter, call this with action start.") }
        let hit = FolderAsk.pick(name, all)
        if hit.count == 1 { return (hit[0], "") }
        if !hit.isEmpty { return (nil, "\(hit.count) folders fit. Ask the user which one is meant, and then call this again with its id.\n" + FolderAsk.names(hit)) }
        return (nil, (name.isBlank ? "These are the user's folders." : "No folder has exactly this name.") + " If one of these is clearly meant, call this again with its id as name. If two could be meant, ask the user which one. If none fits, say that there is no folder for it.\n" + FolderAsk.names(all))
    }
    static let gone = ToolFault("The folder is no longer there.")

    private static func read(_ name: String, _ search: String, _ c: Chat, _ desk: FolderDesk) async throws -> String {
        let (hit, ask) = choose(name, desk.work.all)
        guard let hit else { return ask }
        let id = hit.folder.id, news = await desk.fresh(id)
        try Task.checkCancellation()
        guard let f = desk.folder(id) else { throw gone }
        let w = FolderWhole(f), card = FolderSlip(id)
        // One card for a folder in one answer, however often it is read.
        if !c.shown().contains(where: { $0.folder == id }) { c.show(card) }
        let head = FolderAsk.about(w, news: news, checked: FolderWords.checked(f.checked)) + "\n"
        let foot = "\nAnswer from this alone, in one or two sentences. Name where it comes from: the sender and the day of the mail, or that the user said it. Say so when an entry is not confirmed, not checked or undecided. If the answer is not in here, say that"
            + (search.isEmpty ? ", or call this again with words to search for in its mails" : "") + ". The folder is \(c.at) and opens with a tap."
        let left = c.room - head.count - foot.count
        let found = search.isEmpty ? "" : FolderAsk.found(w, search.split { ",; ".contains($0) }.map(String.init), room: left / 2)
        let page = FolderAsk.page(w, room: left - found.count - 1)
        desk.saw(page + found)
        return head + page + (found.isEmpty ? search.isEmpty ? "" : "\nNo mail in the folder has these words." : "\n" + found) + foot
    }

    private static func note(_ name: String, _ words: String, _ c: Chat, _ desk: FolderDesk) async throws -> String {
        guard c.keeps else { throw ToolFault("This chat keeps nothing, so nothing can be noted from it.") }
        let mine = c.lines.filter(\.mine)
        // Only a message of the person counts, whatever the call says. They may have written it before they were asked which folder they mean.
        guard let said = mine.suffix(recent).last(where: { !words.isEmpty && FolderCheck.find($0.text, words) != nil }) ?? mine.last else { throw ToolFault("There is no message of the user to note.") }
        let (hit, ask) = choose(name, desk.work.all)
        guard let f = hit?.folder else { return ask }
        let id = f.id, title = MailText.header(f.shown)
        if f.state == .closed {
            c.show(FolderSlip(id))
            return "Nothing was noted: the folder \(title) is closed. It is \(c.at), and Open again on its page lets it take things in. Tell the user that."
        }
        guard let told = try await desk.work.tell(id, said) else { throw gone }
        return noted(id, told, c, desk) ?? "Nothing was noted: the user's message states nothing about \(title). If they said it in an earlier message, call this again and copy that sentence into words."
    }
    /// Shows what was told on a card with Undo, and gives the model its words. Nil when nothing was.
    private static func noted(_ id: UUID, _ told: FolderRead.Told, _ c: Chat, _ desk: FolderDesk) -> String? {
        guard !told.entries.isEmpty, let f = desk.folder(id) else { return nil }
        let unclear = told.unclear ? " No day was noted, because the user's words do not name one for sure. Ask them for the date." : ""
        c.show(FolderSlip(id, told.entries.map(\.id), call: c.call))
        // The sentences on top of the page follow on their own.
        desk.word(f) { _ in }
        return "Noted in the folder \(MailText.header(f.shown)): \(words(told.entries)). A card with Undo is on the screen. Say in one short sentence what was noted.\(unclear)"
    }
    private static func words(_ l: [FolderEntry]) -> String {
        l.map { e in
            let value = e.kind == .step ? FolderCheck.date(e.due).map { "by \($0.full)" } ?? "" : FolderState.shown(e)
            return [MailText.header(e.words), value].filter { !$0.isBlank }.joined(separator: ": ")
        }.joined(separator: "; ")
    }

    /// Takes back what the newest card of the chat noted, as Undo on it does.
    private static func undo(_ c: Chat, _ desk: FolderDesk) -> String {
        for s in c.cards().reversed() where !s.noted.isEmpty {
            guard let f = desk.folder(s.folder) else { continue }
            let said = f.entries.filter { $0.said && s.noted.contains($0.id) }
            if said.isEmpty { continue }
            desk.word(f) { $0.untell(f, s.noted) }
            return "Taken back from the folder \(MailText.header(f.shown)): \(words(said)). It is not in the folder any more. Say so in one short sentence."
        }
        return "Nothing was taken back: nothing that this chat noted is in a folder now."
    }

    /// It only searches and shows a card, and the button on the card is the consent to keep and read the mails. No mail text goes back to the
    /// chat.
    private static func start(_ given: String, _ search: String, _ c: Chat, _ desk: FolderDesk) async throws -> String {
        let name = String(MailText.header(given).prefix(60)), chat = c.keeps ? c.lines : [], work = desk.work
        guard !name.isBlank else { throw ToolFault("Give the folder a name.") }
        var found: Folder?
        // Without a mailbox the name is all there is to find the folder by that the user may mean.
        do { found = try await work.find(name, search.split { ",;".contains($0) }.map(String.init), chat: chat) } catch let e where e is MailFault || e is ToolFault {
            found = work.named(name)
            if found == nil { throw e }
        }
        guard let id = (found ?? work.named(name))?.id else { return none }
        // Models start a folder now and then when the person only tells what happened in one. What they said must not get lost.
        if desk.folder(id)?.state == .kept, let last = chat.last(where: \.mine), let told = try await work.tell(id, last), let said = noted(id, told, c, desk) { return said }
        guard let f = desk.folder(id) else { throw gone }
        c.show(FolderSlip(id))
        return f.state == .offer ? offered(f.inside, said: !f.entries.isEmpty, voice: c.voice) : there(f, c.at)
    }

    static let none = "No mail about this was found, and no folder was made. Ask the user for the sender or a number, or try other words."
    static func offered(_ n: Int, said: Bool, voice: Bool = false) -> String {
        "A card with \(n == 0 && said ? "what the user said, and no mail," : n == 1 ? "1 mail" : "\(n) mails") is \(voice ? "in the chat, where the user picks the mails. That cannot be done by voice" : "on the screen"). Nothing is kept yet: the user looks at it and taps Keep this folder. Say no more than that in one short sentence."
    }
    /// The model gives the name it was told, so the person hears which folder this is.
    static func there(_ f: Folder, _ at: String = "on the screen") -> String {
        "The user already has a folder for this matter, called \(f.shown), so no second one was made. "
            + (f.state == .closed ? "It is closed, and Open again on its page makes it look for new mails. " : "It looks for new mails when it is opened. ") + "It is \(at) and opens with a tap. Say no more than that in one short sentence."
    }
    /// What a later turn reads in place of what was noted.
    static let undone = "The user took this back with Undo. It is not in the folder."
}
