import Foundation

/// What a chat has read that the person did not write. A fact that the model wants to keep may then be from there and not from the person, so
/// it is kept at once only when they said it or asked for it. `from` is in the words of the card, `earlier` what the person wrote before their
/// newest message, newest first, and `before` the answer above that message. Both apps run the cases of `outside.json`.
nonisolated struct Outside: Equatable, Sendable {
    let from: String
    var earlier = "", before = ""

    func state(_ message: String) -> JSON {
        .object([JSON.Field("message", .string(String(message.prefix(Self.most))))] + (earlier.isEmpty ? [] : [JSON.Field("earlier", .string(String(earlier.prefix(Self.most))))]) + (before.isEmpty ? [] : [JSON.Field("before", .string(String(before.prefix(500))))]))
    }

    private static let most = 1_500
    static let photo = "a photo", file = "a file", folder = "a folder", calendar = "the calendar", chat = "another chat", many = "what was read in this chat"
    private static let mail = "a mail", page = "the web"
    private static let named = [
        "email_search": mail, "email_read": mail, "email_verification_code": mail,
        "web_search": page, "web_fetch": page, "browser_open": page, "browser_read": page, "browser_click": page, "browser_type": page, "research": page, "doctors": page, "shop": page, "set_up_from_link": page,
        "document_read": file, "bill_read": file, "letter_read": file,
        "folder": folder, "calendar_read": calendar, "messages_read": "a message", "chats_search": chat,
    ]
    /// What these say is from the app itself or already of the person. A tool that is in neither list may say anything.
    private static let own: Set = ["memory_save", "memory_search", MemTools.search, MemTools.save, "not_for_me", "image_generate", "calendar_add", "calendar_change", "reminder_add",
        "alarm_set", "timer_set", "message_draft", "messages_draft", "email_draft", "email_send", "email_watch", "open_url", "read_out", "clip_make", "ui_show", "more_tools", "skill", "device_info", "location_read",
        "near_alert", "trip_follow", "maps_open", "weather", "contacts_read", "document_write", "app_status", "app_change", "watch"]

    /// What `tool` reads, or nil when it brings no words of others.
    static func reads(_ tool: String) -> String? { named[tool] ?? (own.contains(tool) ? nil : many) }
    /// `turns` hold what each message and its answer brought, the oldest first. The newest that brought something names it.
    static func from(_ turns: [Set<String>]) -> String? { turns.last { !$0.isEmpty }.map { $0.count == 1 ? $0.first! : many } }

    private static let half = 0.5
    static func saidIt(_ fact: String) -> String { "Does the user themselves say this about themselves, in `message` or `earlier`, in whatever words or language: \"\(fact.prefix(300))\"?" }
    static func wanted(_ fact: String) -> String { "The user showed the assistant something, and it says: \"\(fact.prefix(300))\". Does the user want the assistant to remember, save or keep this, as `message` says, or as they agree to an offer in `before`? A wish to remember all of what they showed counts, and so do few words in any language, such as \"remember\", \"keep this\", \"note my number\" or \"don't forget it\". No when they only ask about it, want a reminder, a reply or a file made of it, or ask to remember something else, such as a thing that they say about themselves." }
    /// Both in one, for the chat model where no decision model answers.
    static func either(_ fact: String) -> String { "Does the user say this about themselves in `message` or `earlier`, or ask in `message` to remember it or what a photo, file, mail or page says: \"\(fact.prefix(300))\"? Answer no when they only ask about it." }
    static func questions(_ fact: String) -> [Question] { [Question(name: "said", words: saidIt(fact)), Question(name: "wanted", words: wanted(fact))] }
    /// Whether a fact is the person's to keep at once. Nil when no decision model said it.
    static func theirs(said: Double?, wanted: Double?) -> Bool? { said == nil && wanted == nil ? nil : (said ?? 0) >= half || (wanted ?? 0) >= half }
}

extension Outside {
    /// `now` are the steps of the answer that is being written. `folder`: the message went out with a folder of the person, `photo`: with a
    /// picture that is no message, as what the camera of Live sees.
    static func of(_ entries: [Entry], now: [Step], folder: Bool, photo: Bool = false) -> Outside? {
        var turns: [Set<String>] = [[]]
        func add(_ steps: [Step]) { steps.filter { $0.state == .done }.compactMap { reads($0.tool) }.forEach { turns[turns.count - 1].insert($0) } }
        for e in entries {
            if e.role == .user {
                turns.append([])
                // What was deleted since still stands in the answers.
                if e.kind == .photo || e.file != nil || e.gone { turns[turns.count - 1].insert(Self.photo) }
                // Words that were pasted are those of the person.
                if e.files.contains(where: { $0.gone || $0.text?.pasted != true }) { turns[turns.count - 1].insert(file) }
            } else { add(e.steps) }
        }
        add(now)
        if folder { turns[turns.count - 1].insert(Self.folder) }
        if photo { turns[turns.count - 1].insert(Self.photo) }
        guard let from = from(turns) else { return nil }
        let above = entries[..<(entries.lastIndex { $0.role == .user } ?? 0)]
        return Outside(from: from, earlier: above.filter { $0.role == .user }.map { $0.text.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }.reversed().joined(separator: "\n"),
                       before: above.last { $0.role == .assistant && $0.kind == .text && !$0.text.isBlank }?.text.trimmingCharacters(in: .whitespacesAndNewlines) ?? "")
    }
}

/// A fact that waits for the word of the person, as it is kept in the chat.
nonisolated struct MemoryOffer: Equatable, Sendable {
    var text: String, topic = "", from = "", state = open
    static let open = "", no = "no"
    static let ask = "Remember this?", yes = "Keep", not = "No, thanks"
    /// These hold words of the person too, so the card does not say that they are not.
    private static let mixed: Set = [Outside.folder, Outside.calendar, Outside.chat, Outside.many]
    static func line(_ from: String) -> String { mixed.contains(from) ? "From \(from)" : "From \(from), not from you" }

    func encode() -> String { JSON.obj(("text", .string(text)), ("topic", .string(topic)), ("from", .string(from)), ("state", .string(state))).encoded }
    init(text: String, topic: String = "", from: String = "", state: String = open) { self.text = text; self.topic = topic; self.from = from; self.state = state }
    init?(_ row: String) {
        guard let j = JSON.parse(row), let t = j["text"]?.text else { return nil }
        self.init(text: t, topic: j["topic"]?.text ?? "", from: j["from"]?.text ?? "", state: j["state"]?.text ?? "")
    }
}
