import Foundation

/// What each tool does with an address that the model writes into a call, so that none is taken without a decision. A test goes over all
/// tools and fails for one that stands nowhere here. The tools of connected servers are not in it: their address goes to a server that the
/// person added, and what comes back counts as `FoundLinks.From.tool`. The Android app has the same table.
enum LinkFields {
    enum Rule {
        /// The page is opened and read. The address counts once the page answered, see `FoundLinks`.
        case tried
        /// Taken only when a real source gave it.
        case given
        /// Only its site is used, and only one that a source gave.
        case site
        /// Words that stay. An address in them that no source gave is written without its link.
        case plain
    }

    static let all: [String: [String: Rule]] = [
        "web_fetch": ["url": .tried],
        "browser_open": ["url": .tried],
        "read_out": ["source": .tried],
        "delegate": ["tasks": .tried],
        "shop": ["link": .given, "name": .given, "ideas.link": .given],
        "watch": ["url": .given],
        "set_up_from_link": ["url": .given, "services": .given],
        "ui_show": ["link": .given],
        "computer_website": ["address": .tried],
        "not_for_me": ["site": .site],
        "folder": ["doctor": .given, "words": .plain],
        "document_write": ["text": .plain, "change.put": .plain],
        "research": ["question": .plain],
        "memory_save": ["text": .plain],
        "nowledge_mem__save": ["content": .plain],
        "calendar_change": ["changes.title": .plain, "changes.location": .plain, "changes.notes": .plain],
        "calendar_add": ["title": .plain, "location": .plain, "notes": .plain, "events.title": .plain, "events.location": .plain, "events.notes": .plain],
        "reminder_add": ["title": .plain],
        "message_draft": ["body": .plain],
        "email_draft": ["subject": .plain, "body": .plain],
        "email_send": ["subject": .plain, "body": .plain],
        "skill": ["description": .plain, "body": .plain],
    ]
    /// Looked at: nothing that they take leads to an address.
    static let none: Set<String> = ["web_search", "code_run", "memory_search", "nowledge_mem__search", "image_generate", "alarm_set", "timer_set", "calendar_read", "location_read", "maps_open", "trip_follow",
        "document_read", "chats_search", "browser_type", "clip_make", "letter_read", "bill_read", "app_change", "contacts_read", "weather", "email_search", "email_read", "email_watch", "doctors",
        "computer_files", "computer_job", "computer_sort", "computer_act"]

    /// A document judges its text by itself, since what stood in it before stays.
    private static let own: Set<String> = ["document_write"]

    /// The arguments of a call as they are used and shown to the person.
    static func plain(_ tool: String, _ a: JSON, _ known: @escaping () async -> FoundLinks.Known) async -> JSON {
        let fields = Set((all[tool] ?? [:]).filter { $0.value == .plain }.keys)
        return fields.isEmpty || own.contains(tool) ? a : await at(a, "", fields, known)
    }
    private static func at(_ e: JSON, _ path: String, _ fields: Set<String>, _ known: @escaping () async -> FoundLinks.Known) async -> JSON {
        switch e {
        case .string(let s): return fields.contains(path) ? .string(await AnswerLinks.of(s, known)) : e
        case .array(let l):
            var out: [JSON] = []
            for x in l { out.append(await at(x, path, fields, known)) }
            return .array(out)
        case .object(let l):
            var out: [JSON.Field] = []
            for f in l { out.append(.init(f.key, await at(f.value, path.isEmpty ? f.key : "\(path).\(f.key)", fields, known))) }
            return .object(out)
        default: return e
        }
    }

    /// For the model, after a call whose words were changed.
    static let note = " An address in it that no search, page or message of this chat gave was written as plain text, without a link."
}
