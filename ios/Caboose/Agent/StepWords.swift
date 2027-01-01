import Foundation

/// What one step of an answer did, in a sentence. The Android app has the same table, and `step-words.json` holds the cases of both.
///
/// A tool, or a tool and the kind of its call, has lines to try in turn. "Added|Add" at the start is the word for a step that is done and
/// the one for any other. "{x}" is a value of the call, and a line counts only when all of them are there. A part in "[...]" is left out
/// when its value is missing, and a line made only of such parts needs one of them. A tool with no line that fits says nothing more than
/// its name does.
nonisolated enum StepWords {
    private static let server = "Used|Use a tool of a server you added", other = "Used|Use a tool"
    private static let span = "[ from {from}][ to {to}]"

    private static let table: [String: [String]] = [
        "web_search": ["Searched|Search the web for \"{query}\"[ near {place}]"],
        "web_fetch": ["Looked|Look for \"{search}\" on {url}", "Read|Read a page on {url}[, parts {parts}]"],
        "code_run": ["Ran|Run a program on \"{file}\""],
        "not_for_me": ["Marked|Mark {name} as not for you"],
        "not_for_me:again": ["Allowed|Allow {name} in suggestions again"],
        "memory_save": ["Remembered|Remember \"{text}\""],
        "memory_search": ["Looked|Look for \"{query}\" in About me"],
        "image_generate": ["Drew|Draw {count_n} pictures of \"{prompt}\"", "Drew|Draw \"{prompt}\""],
        "calendar_change": ["Prepared|Prepare a change in the calendar"],
        "calendar_add": ["Prepared|Prepare {events} for the calendar"],
        "calendar_read": ["Looked|Look for \"{words}\" in the calendar\(span)", "Looked|Look at the calendar\(span)"],
        "alarm_set": ["Alarm for {clock}[, \"{label}\"]"],
        "timer_set": ["Timer of {length}[, \"{label}\"]"],
        "reminder_add": ["Reminder \"{title}\"[ for {due}]"],
        "message_draft": ["Drafted|Draft a text to {to}[: \"{body}\"]"],
        "open_url": ["Offered|Offer a link to {url}"],
        "research": ["Looked|Look into \"{question}\""],
        "clip_make": ["Made|Make a clip of \"{text}\""],
        "read_out": ["Read|Read out {source}"],
        "document_read": ["Looked|Look for \"{search}\" in \"{file}\"[, pages {pages}]", "Looked|Look for \"{search}\"[ on pages {pages}]", "Read|Read \"{file}\"[, pages {pages}]", "Read|Read pages {pages}"],
        "document_write": ["Wrote|Write \"{name}\""],
        "bill_read": ["Read|Read \"{file}\""],
        "letter_read": ["Read|Read \"{attachment}\""],
        "contacts_read": ["Looked|Look for \"{query}\" in your contacts"],
        "location_read": ["Checked|Check how far it is[ from {from}] to {to}"],
        "maps_open": ["Opened|Open the way to {to}[ {by}]", "Opened|Open a search for \"{search}\" near you"],
        "trip_follow": ["Followed|Follow the way to {to}"],
        "trip_follow:stop": ["Stopped|Stop following the trip"],
        "weather": ["Checked|Check the weather in {place}"],
        "set_up_from_link": ["Read|Read the page on {url}"],
        "skill": ["Used|Use the skill \"{name}\""],
        "email_search": ["Searched|Search mail[ for \"{text}\"][ with \"{subject}\" in the subject][ from {from}][ to {to}][ after {after}][ before {before}][, only unread{unread}][, only with an attachment{has_attachment}]"],
        "email_read": ["Opened|Open \"{attachment}\" from {id}", "Opened|Open \"{attachment}\" from a mail", "Read|Read {id}"],
        "email_verification_code": ["Looked|Look for a sign-in code from {sender_hint}"],
        "email_draft": ["Drafted|Draft \"{subject}\" to {to}"],
        "email_send": ["Sent|Send \"{subject}\" to {to}"],
        "email_watch:add": ["Added|Add the mail rule \"{rule}\"", "Added|Add a mail rule"],
        "email_watch:list": ["Looked|Look at your mail rules"],
        "email_watch:remove": ["Removed|Remove a mail rule"],
        "folder:read": ["Searched|Search the mails of \"{name}\" for \"{search}\"", "Searched|Search the mails of the folder for \"{search}\"", "Read|Read the folder \"{name}\"", "Looked|Look into your folders"],
        "folder:note": ["Noted|Note \"{words}\"[ in \"{name}\"]"],
        "folder:add": ["Added|Add {mail} to \"{name}\"", "Added|Add {mail} to the folder", "Added|Add \"{paper}\" to \"{name}\"", "Added|Add \"{paper}\" to the folder", "Added|Add a mail or a paper to the folder"],
        "folder:change": ["Changed|Change \"{entry}\" to \"{words}\"", "Changed|Change an entry to \"{words}\"", "Changed|Change an entry of the folder"],
        "folder:remove": ["Took|Take {mail} out of the folder", "Took|Take \"{entry}\" out of the folder", "Took|Take something out of the folder"],
        "folder:move": ["Moved|Move {mail} to \"{to}\"", "Moved|Move \"{entry}\" to \"{to}\"", "Moved|Move something to \"{to}\""],
        "folder:move new": ["Moved|Move {mail} to a new folder", "Moved|Move \"{entry}\" to a new folder", "Moved|Move something to a new folder"],
        "folder:move none": ["Took|Take {mail} out of every folder", "Took|Take \"{entry}\" out of every folder", "Took|Take something out of every folder"],
        "folder:tidy": ["Read|Read all open folders again{all}", "Read|Read the folder \"{name}\" again", "Read|Read the folder again"],
        // It only shows an offer, and the person makes the folder with a tap.
        "folder:start": ["Looked|Look for mails for a folder \"{name}\"", "Looked|Look for mails for a new folder"],
        "folder:plan": ["Planned|Plan a day of \"{name}\"", "Planned|Plan a day of the trip"],
        "folder:undo": ["Took|Take back the last change"],
        "folder:doctor": ["Saved|Save a doctor in your health folder"],
        "shop:watch": ["Drafted|Draft a price watch for \"{name}\"", "Drafted|Draft a price watch for a page on {link}", "Drafted|Draft a price watch"],
        "shop:check": ["Checked|Check a listing on {link}", "Checked|Check a listing"],
        "shop:ideas": ["Gathered|Gather gift ideas for {for}", "Gathered|Gather gift ideas"],
        "shop:track": ["Changed|Change the parcel number of \"{order}\"", "Changed|Change a parcel number"],
        "watch": ["Drafted|Draft a watch for \"{title}\"", "Drafted|Draft a watch"],
        "computer_files": ["Looked|Look for \"{find}\" in {folder} on your computer", "Looked|Look into {folder} on your computer", "Looked|Look at the folders of your computer"],
        "computer_job:smaller": ["Made|Make photos smaller on your computer"],
        "computer_job:turn": ["Turned|Turn photos on your computer"],
        "computer_job:jpeg": ["Turned|Turn photos into JPEG on your computer"],
        "computer_job:png": ["Turned|Turn photos into PNG on your computer"],
        "computer_job:join": ["Joined|Join PDFs on your computer"],
        "computer_job:split": ["Split|Split a PDF on your computer"],
        "computer_job:zip": ["Packed|Pack files on your computer"],
        "computer_job:unzip": ["Unpacked|Unpack a zip on your computer"],
        "computer_job:put": ["Put|Put files into {folder} on your computer"],
        "computer_sort": ["Sorted|Sort {folder} on your computer by {by}"],
        "computer_website:open": ["Opened|Open {address} on your computer"],
        "computer_website:look": ["Read|Read the page on your computer"],
        "computer_website:follow": ["Opened|Open a link on your computer"],
        "computer_website:back": ["Went|Go back a page on your computer"],
        "computer_website:close": ["Closed|Close the page on your computer"],
        "computer_act:type": ["Typed|Type \"{text}\" on the page"],
        "computer_act:choose": ["Chose|Choose \"{text}\" on the page"],
        "computer_act:tick": ["Ticked|Tick something on the page"],
        "computer_act:secret": ["Asked|Ask you for a password or a code"],
        "computer_act:press": ["Pressed|Press something on the page"],
        "doctors": ["Looked|Look for {kind}[ near {place}]"],
        "messages_read": ["Read|Read the chat with {chat}"],
        "messages_draft": ["Drafted|Draft a reply to {chat}"],
        "browser_open": ["Opened|Open {url}"],
        "nowledge_mem__search": ["Looked|Look for \"{query}\" in Nowledge Mem"],
        "nowledge_mem__save": ["Saved|Save \"{content}\" to Nowledge Mem"],
        "chats_search": ["Looked|Look for \"{words}\" in past chats\(span)", "Looked|Look at past chats\(span)"],
    ]
    /// Calls that change or make something, and that can end well without doing it: the tool then says in words why not.
    private static let changes: Set = ["folder:note", "folder:add", "folder:change", "folder:remove", "folder:move", "folder:move new", "folder:move none", "folder:undo", "folder:doctor",
        "shop:watch", "shop:ideas", "shop:track", "watch", "trip_follow", "trip_follow:stop",
        "computer_job:smaller", "computer_job:turn", "computer_job:jpeg", "computer_job:png", "computer_job:join", "computer_job:split", "computer_job:zip", "computer_job:unzip", "computer_job:put", "computer_sort", "computer_act:press"]
    /// Tools whose name says it all, or whose values are only for the model: a place on a page, the name of a tool, a setting.
    private static let silent: Set = ["device_info", "delegate", "ui_show", "more_tools", "app_status", "app_change", "browser_read", "browser_click", "browser_type", "screen"]
    private static let own: Set = silent.union(table.keys.map { String($0.prefix { $0 != ":" }) })

    private static func name(_ tool: String) -> String {
        let n = tool.replacingOccurrences(of: ".", with: "_")
        return own.contains(n) ? n : tool
    }
    static func known(_ tool: String) -> Bool { own.contains(name(tool)) }

    /// Whether the call changes or makes something, so that a step has to know if it did.
    static func change(_ tool: String, _ arguments: String) -> Bool {
        let name = name(tool), full = "\(name):\(kind(name, JSON.parse(arguments) ?? .object([])))"
        return changes.contains(table[full] == nil ? name : full)
    }

    /// `names` gives the words for ids, see `IdWords`. `acted`: the call did what it was made for, see `Step.acted`.
    static func say(_ tool: String, _ arguments: String, done: Bool, names: [String: String] = [:], acted: Bool = false) -> String {
        let name = name(tool)
        guard own.contains(name) else { return verb(tool.contains("/") || tool.contains("__") ? server : other, done) + "." }
        guard !silent.contains(name) else { return "" }
        let a = JSON.parse(arguments) ?? .object([])
        let full = "\(name):\(kind(name, a))", key = table[full] == nil ? name : full
        for l in table[key] ?? [] {
            guard let t = fill(l, name, a, names) else { continue }
            guard done, !acted, changes.contains(key) || key == "memory_save" else { return verb(t, done) }
            let asked = verb(t, false)
            return "Asked to " + asked.prefix(1).lowercased() + asked.dropFirst()
        }
        return ""
    }

    private static func plain(_ a: JSON, _ key: String) -> String { (a[key]?.word ?? "").trimmingCharacters(in: .whitespacesAndNewlines) }
    private static func kind(_ name: String, _ a: JSON) -> String {
        let action = plain(a, "action"), to = plain(a, "to").lowercased()
        switch name {
        case "not_for_me": return ["yes", "true"].contains(plain(a, "again").lowercased()) ? "again" : ""
        case "trip_follow": return ["stop", "end", "cancel"].contains(to) ? "stop" : ""
        case "folder": return action + (action == "move" && ["new", "none"].contains(to) ? " \(to)" : "")
        case "computer_job", "computer_website", "computer_act": return plain(a, "do")
        default: return action
        }
    }

    private static func verb(_ line: String, _ done: Bool) -> String {
        guard let m = line.prefixMatch(of: /(\w+)\|(\w+)/) else { return line }
        return String(done ? m.1 : m.2) + String(line[m.range.upperBound...])
    }

    private static func fill(_ line: String, _ tool: String, _ a: JSON, _ names: [String: String]) -> String? {
        /// The text with its values, nil when one is missing.
        func put(_ s: Substring) -> String? {
            var out = "", rest = s
            while let m = rest.firstMatch(of: /\{(\w+)\}/) {
                guard let v = value(tool, String(m.1), a, names) else { return nil }
                out += rest[..<m.range.lowerBound] + v
                rest = rest[m.range.upperBound...]
            }
            return out + rest
        }
        var out = "", rest = line[...], must = false, some = false, parts = false
        while let m = rest.firstMatch(of: /\[([^\]]*)\]/) {
            let before = rest[..<m.range.lowerBound]
            guard let t = put(before) else { return nil }
            must = must || before.contains("{"); parts = true
            out += t
            if let p = put(m.1) { some = true; out += p }
            rest = rest[m.range.upperBound...]
        }
        guard let t = put(rest) else { return nil }
        return parts && !some && !must && !rest.contains("{") ? nil : out + t
    }

    private static let ways = ["walk": "on foot", "bike": "by bike", "transit": "by public transport", "drive": "by car"]

    /// A value of the call for a person, or nil when it is missing or only the model can read it.
    private static func value(_ tool: String, _ key: String, _ a: JSON, _ names: [String: String]) -> String? {
        let v = a[key]
        switch key {
        case "clock": return a["hour_n"]?.count.map { When.clock($0, a["minute_n"]?.count ?? 0) }
        case "length":
            guard let s = a["seconds_n"]?.count, s > 0 else { return nil }
            let t = When.length(s)
            return t.hasPrefix("1 ") ? t : t + "s"
        case "count_n": return v?.count.flatMap { $0 > 1 ? String($0) : nil }
        case "events":
            let l = list(v) ?? [words(a["title"], names)].compactMap { $0 }
            return l.isEmpty ? nil : l.map { "\"\($0)\"" }.joined(separator: ", ")
        case "rule": return words(v?["label"], names)
        case "folder" where tool.hasPrefix("computer_"): return words(v, names).map(JobArgs.shown)
        case "id", "mail":
            let l = plain(a, key).split(separator: ",").compactMap { names[$0.trimmingCharacters(in: .whitespaces).lowercased()] }
            return l.isEmpty ? nil : (l.count == 1 ? "the mail " : "the mails ") + l.map { "\"\($0)\"" }.joined(separator: ", ")
        case "by":
            let by = plain(a, key).lowercased()
            return tool == "computer_sort" ? (by.isEmpty ? nil : by) : ways[by]
        case "attachment": return words(v, names).flatMap { $0.allSatisfy(\.isNumber) ? nil : $0 }
        case "source": return words(v, names).flatMap { $0.hasPrefix("$") || $0 == "answer" ? nil : $0 }
        // A switch, which a model may also send as text.
        case "unread", "has_attachment", "all":
            let t = plain(a, key).lowercased()
            return t == "true" || key == "all" && t == "yes" ? "" : nil
        // An entry, a folder or a mail of a folder. An id that has no name yet is still an id. Only the folder tool is given one, and not in
        // its words: "B12" in a search is a word.
        case "name", "entry", "to": return words(v, names).flatMap { tool == "folder" && $0.wholeMatch(of: /[efmEFM]\d{1,9}/) != nil ? nil : $0 }
        default:
            guard v?.items != nil else { return words(v, names) }
            return list(v).flatMap { $0.isEmpty ? nil : $0.joined(separator: ", ") }
        }
    }
    private static func list(_ v: JSON?) -> [String]? { v?.items?.compactMap { words($0["title"] ?? $0, [:]) } }

    private static func words(_ v: JSON?, _ names: [String: String]) -> String? {
        guard let v, !v.nested else { return nil }
        if let b = v.flag { return b ? "" : nil }
        guard let raw = v.text else { return v.word }
        let t = raw.split(whereSeparator: \.isWhitespace).joined(separator: " ")
        if t.isEmpty || t.hasPrefix("mailref:") { return nil }
        let low = t.lowercased()
        if low.hasPrefix("http://") || low.hasPrefix("https://") { return t.contains(" ") ? nil : host(t) }
        let said = IdWords.plain(t, names)
        if IdWords.any(t) && ["the mail", "The mail"].contains(said) { return nil }
        let shown = said.wholeMatch(of: /\d{4}-\d\d-\d\d(T\d\d:\d\d(:\d\d)?)?/) == nil ? said : When.words(said)
        return shown.count > 160 ? shown.prefix(160) + "…" : shown
    }
    /// The site of an address. A number, a name without a dot or a name of the home network is a server, not a site.
    private static func host(_ url: String) -> String? {
        guard var h = URL(string: url)?.host()?.lowercased() else { return nil }
        if h.hasPrefix("www.") { h = String(h.dropFirst(4)) }
        guard h.contains("."), !h.contains(":"), let last = h.split(separator: ".").last, last.contains(where: \.isLetter), !["local", "lan", "internal", "localhost"].contains(last) else { return nil }
        return h
    }
}
